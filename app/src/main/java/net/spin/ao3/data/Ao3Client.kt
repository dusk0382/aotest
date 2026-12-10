package net.spin.ao3.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import net.spin.ao3.data.model.Ao3Comment
import net.spin.ao3.data.model.AuthorProfile
import net.spin.ao3.data.model.AuthorWorks
import net.spin.ao3.data.model.ChapterInfo
import net.spin.ao3.data.model.FilterFacets
import net.spin.ao3.data.model.AutocompleteType
import net.spin.ao3.data.model.SearchFilters
import net.spin.ao3.data.model.SortOption
import net.spin.ao3.data.model.TagSuggestion
import net.spin.ao3.data.model.WorkDetail
import net.spin.ao3.data.model.WorkFeedInfo
import net.spin.ao3.data.model.WorkSummary
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import android.util.Log
import okhttp3.Request
import okhttp3.RequestBody
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

/**
 * HTTP client for archiveofourown.org. Requests are serialized and slightly
 * delayed to stay respectful of the site (personal-use app).
 *
 * Resilience notes (AO3 is served behind Cloudflare):
 *  - 5xx / timeouts are retried with backoff;
 *  - Cloudflare error/challenge pages served with HTTP 200 are detected and
 *    treated as retryable failures;
 *  - the "Adult Content Warning" interstitial (served to visitors without the
 *    `view_adult` cookie) is followed like a browser would.
 *
 * Parsed results are cached in memory (LRU, small) so navigating back to a
 * screen already visited (search results, work detail, comments, author
 * profiles, chapters) is instant and does not hit AO3 again.
 *
 * When [cacheDir] is provided, raw HTML is also cached on disk (search pages
 * with a short TTL, everything else with a long one) so cold starts are fast:
 * pages visited in a previous session load from disk instead of the network.
 */
class Ao3Client(
    private val cacheDir: File? = null,
    /** Sin conexión no quemar reintentos: servir el stale de disco al instante.
     *  Lambda para que los tests JVM (sin Android) usen el default `true`. */
    private val isOnline: () -> Boolean = { true },
) {

    /** Hard cap on any single logical request (all retries + backoff included). */
    private companion object {

        // Regex precompiladas (antes se compilaban dentro de la función en
        // cada llamada). Mismos patrones ⇒ mismo comportamiento.
        private val RE_CF_5XX = Regex("error code: 5\\d\\d")
        private val RE_TAG_ID_A = Regex("""<input[^>]*name="tag_id"[^>]*value="([^"]*)"""")
        private val RE_TAG_ID_B = Regex("""<input[^>]*value="([^"]*)"[^>]*name="tag_id"""")
        private val RE_COMMENT_FORM = Regex("""<form[^>]*action="(/chapters/\d+/comments|/works/\d+/comments)"""")
        private val RE_COMMENT_ERROR = Regex("""(?:class="error"|error explanation|We couldn't submit|can't be blank|is invalid|are required)""")
        private val RE_ERROR_DIV = Regex("<div[^>]*class=\"error[^\"]*\"[^>]*>(.*?)</div>", RegexOption.DOT_MATCHES_ALL)
        private val RE_ERROR_DIV_PLAIN = Regex("""<div[^>]*class="error[^"]*"""")
        private val RE_AUTH_TOKEN_A = Regex("""name="authenticity_token"\s+value="([^"]+)"""")
        private val RE_AUTH_TOKEN_B = Regex("""value="([^"]+)"\s+name="authenticity_token"""")

        const val TAG = "Ao3Client"
        const val GLOBAL_DEADLINE_MS = 45_000L
        const val POST_DEADLINE_MS = 30_000L
        const val TOKEN_MAX_AGE_MS = 5 * 60 * 1000L

        // A REAL browser User-Agent. Cloudflare gives "AO3-Lector/0.1 (personal
        // reader app; okhttp)" a low bot-trust score and slow-stalls it
        // (measured: 14-16s vs ~1s for Chrome), which looks like an infinite
        // spinner. A normal Chrome UA (plus Accept-Language) passes like a
        // phone browser.
        const val BROWSER_UA =
            "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
        const val ACCEPT_LANGUAGE = "es-ES,es;q=0.9,en;q=0.8"
    }

    private val cookieJar = InMemoryCookieJar()

    private val client = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(true)
        // HTTP/1.1: Cloudflare tarpit/525 a OkHttp en HTTP/2 (medido: 1 de 5
        // requests cuelga ~58s con HTTP 525; con HTTP/1.1 5/5 completan).
        .protocols(listOf(Protocol.HTTP_1_1))
        .cookieJar(cookieJar)
        .build()

    /** First-attempt client: 8s read timeout so a Cloudflare tarpit (which
     *  stalls the response indefinitely) fails fast instead of eating 60s per
     *  retry. The WebView fallback then takes over; later retries use the full
     *  client for legitimately slow pages. */
    private val fastClient = client.newBuilder().readTimeout(8, TimeUnit.SECONDS).build()

    private val gate = Mutex()

    /** Refrescos stale-while-revalidate tras pintar lo cacheado. Scope propio:
     *  el refresco sigue aunque la pantalla que lo disparó desaparezca. */
    private val refreshScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + Dispatchers.IO,
    )
    private val refreshInFlight = mutableSetOf<String>()

    /** Lanza [block] una sola vez por [key] (single-flight de refrescos). */
    private fun launchRefresh(key: String, block: suspend () -> Unit) {
        synchronized(refreshInFlight) {
            if (!refreshInFlight.add(key)) return
        }
        refreshScope.launch {
            try {
                block()
            } catch (_: Exception) {
                // El stale ya está en pantalla; un refresco fallido se reintenta
                // en la próxima visita caducada.
            } finally {
                synchronized(refreshInFlight) { refreshInFlight.remove(key) }
            }
        }
    }

    /** Cloudflare explicitly blocked the request (its bot-detection codes). */
    private class CfBlockedException(val code: Int) : IOException("Cloudflare bloquea la petición (HTTP $code)")

    /**
     * A Cloudflare JS challenge page served with HTTP 200.
     *
     * IMPORTANT: only match the *active* challenge markers (`_cf_chl_opt`, the
     * Turnstile widget). `cdn-cgi/challenge-platform` alone is NOT a reliable
     * signal: Cloudflare injects that passive detector script (`jsd/main.js`)
     * into EVERY legitimate page it serves (verified on a real AO3 search
     * page), so matching it made the app throw away the good WebView HTML and
     * fall back to the doomed OkHttp retry loop -> endless spinner.
     */
    private fun isCfChallenge(body: String): Boolean =
        body.contains("_cf_chl_opt") ||
            body.contains("challenges.cloudflare.com") ||
            body.contains("turnstile")

    /** True when the error looks like Cloudflare bot-detection (tarpit/timeout
     *  or its block codes) and is worth retrying through the WebView. */
    private fun shouldFallbackToWebView(e: Exception): Boolean =
        e is CfBlockedException ||
            e is SocketTimeoutException ||
            e is InterruptedIOException ||
            e.message?.contains("timeout", ignoreCase = true) == true

    /** Si [html] es la página del age-gate, re-pide con `?view_adult=true`
     *  (regla dura 2: NUNCA deducir el gate por parámetros ni saltarlo: se
     *  vuelve a pedir). El body gateado ya trae la obra completa como banner,
     *  pero el parser no puede leerla: solo se cambia por la re-petición si
     *  esta tiene éxito — nunca se tira una buena respuesta porque la
     *  re-petición se topara con un 525/timeout.
     *
     *  Vivo fuera del bucle de reintentos porque el gate también llega por
     *  las rutas rápidas: el WebView del sistema NO hereda la cookie
     *  view_adult del jar de OkHttp, así que una ficha traída por WebView
     *  llega gateada aunque la app ya la hubiera aceptado antes. */
    private suspend fun adultOrRefetch(url: String, headers: Map<String, String>, html: String): String {
        if (!isAdultGate(html)) return html
        val adultUrl = if (url.contains('?')) "$url&view_adult=true" else "$url?view_adult=true"
        // 1) OkHttp: barato y basta cuando el muro de bots no está activo.
        runCatching {
            withContext(Dispatchers.IO) { okhttpGet(adultUrl, headers, client) }
        }.getOrNull()?.let { return it }
        // 2) WebView: cuando OkHttp está en el muro (429 medido en ~400 ms),
        //    el WebView — Chromium real — pasa, y el parámetro view_adult
        //    desbloquea la página en ESA misma carga. De paso AO3 suele
        //    sentar la cookie view_adult en la store del sistema, de modo
        //    que las siguientes fichas por WebView llegan sin gate.
        return WebViewFetcher.fetch(adultUrl, timeoutMs = 120_000L) ?: html
    }

    /** One blocking OkHttp GET against [client]. Throws on HTTP errors. */
    private fun okhttpGet(url: String, headers: Map<String, String>, client: OkHttpClient): String {
        val b = Request.Builder().url(url).header(
            "User-Agent",
            BROWSER_UA,
        ).header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", ACCEPT_LANGUAGE)
        headers.forEach { (k, v) -> b.header(k, v) }
        client.newCall(b.build()).execute().use { response ->
            if (response.code == 429) {
                // Rate-limited: honor Retry-After (default 5s) so the retry
                // loop backs off properly instead of hammering the site.
                val retryAfter = response.header("Retry-After")?.toLongOrNull()
                throw RateLimitedException((retryAfter ?: 5L).coerceAtLeast(1L) * 1000L)
            }
            if (response.code in WebViewFetcher.CF_CODES) {
                throw CfBlockedException(response.code)
            }
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code} al cargar $url")
            }
            val body = response.body?.string()
                ?: throw IOException("Respuesta vacía de AO3")
            if (isCloudflareErrorPage(body)) {
                throw IOException("AO3 respondió con un error temporal (Cloudflare)")
            }
            return body
        }
    }

    /** Serialized, polite GET: the whole app funnels through this gate so AO3
     *  only ever sees one in-flight request at a time (site-respect). */
    private suspend fun get(
        url: String,
        headers: Map<String, String> = emptyMap(),
        retries: Int = 7,
        disk: DiskCache? = contentDisk,
        allowStaleOnError: Boolean = false,
    ): String {
        disk?.get(url)?.let { return it }
        // Sin conexión no merece la pena ni el intento rápido ni el WebView:
        // el stale al instante (la pantalla se pinta; al reconectar, PTR).
        if (!isOnline()) disk?.getStale(url)?.let { return it }
        val body = try {
            gate.withLock {
                // Re-chequeo DENTRO del gate: un prefetch pudo llenar el disco
                // mientras esta llamada esperaba. Sin esto, cada carrera
                // tras el Mutex repetía la petición idéntica entera.
                disk?.get(url)?.let { return@withLock it }
                val fetched = getInternal(url, headers, retries)
                // put dentro del lock: cierra la ventana entre soltar el gate
                // y escribir, durante la que otro esperante no vería el hit.
                if (!isAdultGate(fetched)) disk?.put(url, fetched)
                fetched
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Offline or AO3 down: fall back to the stale disk copy instead of
            // failing, so recently read works/chapters stay openable.
            if (allowStaleOnError) disk?.getStale(url)?.let { return it }
            throw e
        }
        return body
    }

    /** Same retry/backoff logic as [get] but WITHOUT the global gate. Reserved
     *  for tiny bursts to the SAME host (author profile + works), where a
     *  browser would also fire two requests at once. Before this, the two
     *  author pages serialized behind the mutex, so the user waited the SUM of
     *  both requests instead of the slower one. */
    private suspend fun getConcurrent(
        url: String,
        headers: Map<String, String> = emptyMap(),
        retries: Int = 4,
        disk: DiskCache? = contentDisk,
        allowStaleOnError: Boolean = false,
    ): String {
        disk?.get(url)?.let { return it }
        if (!isOnline()) disk?.getStale(url)?.let { return it }
        val body = try {
            getInternal(url, headers, retries)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // See [get]: stale disk copy beats a dead screen when offline.
            if (allowStaleOnError) disk?.getStale(url)?.let { return it }
            throw e
        }
        if (!isAdultGate(body)) disk?.put(url, body)
        return body
    }

    /**
     * Fetches [url] with the Cloudflare-bypass strategy copied from the CO3
     * AO3 client (which works where OkHttp alone doesn't):
     *
     * 1) OkHttp with an 8s read timeout (fails fast when Cloudflare tarpits
     *    OkHttp's TLS fingerprint — measured: ~60s stalls or HTTP 525).
     *    Skipped entirely once CF mode is on.
     * 2) The system WebView = real Chromium: AO3 sees a browser fingerprint
     *    and JS/captcha challenges resolve themselves (the user solves a
     *    visible captcha if Cloudflare demands one). Runs with its OWN 120s
     *    timeout — the global 45s deadline used to kill the fetch while the
     *    challenge was still resolving (seen in production: page loaded in
     *    the WebView but the app had already given up).
     * 3) Plain-OkHttp retry loop (7 tries, backoff) under the global deadline,
     *    for legitimately slow pages + the adult-gate follow-up.
     */
    private suspend fun getInternal(url: String, headers: Map<String, String>, retries: Int): String {
        var lastError: Exception? = null

        // 1) Fast OkHttp attempt (unless Cloudflare blocked us recently; the
        //    latch re-probes every ~20 min instead of lasting the whole session).
        var quick: String? = null
        if (!WebViewFetcher.cloudflareBlocked || WebViewFetcher.cloudflareReprobeDue()) {
            quick = try {
                withContext(Dispatchers.IO) { okhttpGet(url, headers, fastClient) }
            } catch (e: Exception) {
                lastError = e
                Log.d(TAG, "OkHttp rápido falló para $url: ${e.message}")
                null
            }
        }
        if (quick != null && !isCfChallenge(quick)) {
            Log.d(TAG, "OkHttp rápido OK (${quick.length} chars): $url")
            WebViewFetcher.clearCloudflareBlocked()
            return adultOrRefetch(url, headers, quick)
        }

        // 2) WebView fallback, with its own long timeout (see KDoc).
        // El 429 del muro de bots («bot servers are currently overloaded»)
        // también va al WebView SIEMPRE: medido en real, ese muro se lo lleva
        // la huella okhttp/UA-mismatched (responde en ~400 ms) mientras el
        // WebView — Chromium de verdad — pasa y hasta gana el cf_clearance
        // que el puente de cookies le inyecta después a OkHttp.
        val needsWebView = quick != null && isCfChallenge(quick) ||
            (quick == null && (WebViewFetcher.cloudflareBlocked ||
                shouldFallbackToWebView(lastError!!) ||
                lastError is RateLimitedException))
        if (needsWebView) {
            val viaWeb = WebViewFetcher.fetch(url, timeoutMs = 120_000L)
            if (viaWeb != null && !isCfChallenge(viaWeb)) {
                Log.d(TAG, "WebView OK (${viaWeb.length} chars): $url")
                return adultOrRefetch(url, headers, viaWeb)
            }
            Log.w(TAG, "WebView devolvió ${if (viaWeb == null) "null" else "challenge (${viaWeb.length} chars)"} — cae al retry loop")
        }

        // 3) Retry loop with the global deadline (legit slow pages, adult gate).
        val body = withTimeoutOrNull(GLOBAL_DEADLINE_MS) {
            repeat(retries) { attempt ->
                // First attempt goes out right away; back off between retries.
                if (attempt > 0) delay(700L * attempt)
                try {
                    val fetched = withContext(Dispatchers.IO) { okhttpGet(url, headers, client) }
                    // AO3 shows an age gate to visitors without the view_adult cookie.
                    return@withTimeoutOrNull adultOrRefetch(url, headers, fetched)
                } catch (e: CancellationException) {
                    // Never swallow cancellation (incl. the deadline's timeout)
                    // as a retryable error: it would be rethrown as a "real"
                    // error and could cancel the caller's coroutine.
                    throw e
                } catch (e: Exception) {
                    if (e is RateLimitedException) {
                        // Honor Retry-After (capped so a misbehaving server can't
                        // stall the UI for minutes).
                        delay(e.retryAfterMillis.coerceAtMost(30_000L))
                    }
                    lastError = e
                }
            }
            // All retries failed: fall through to throw the real error below.
            null
        }
        // body == null means the deadline hit; prefer the real last error, else
        // a clear timeout message.
        return body ?: throw (lastError ?: IOException("AO3 tarda demasiado en responder. Inténtalo de nuevo."))
    }

    /**
     * POSTs a form and returns the final response body (after redirects).
     *
     * NO blind retries: comments and kudos are NOT idempotent — if the POST
     * already reached the server and the response is lost (read timeout,
     * connection cut mid-flight), retransmitting publishes the comment TWICE.
     * The only automatic retry is after an explicit 429 (the server returned
     * the request unprocessed), honoring Retry-After. Any other failure is
     * rethrown so the user can decide whether to resend after checking AO3.
     */
    private suspend fun post(url: String, fields: Map<String, String>): String = gate.withLock {
        var lastError: Exception? = null

        suspend fun transmit(): String {
            val form = FormBody.Builder().apply { fields.forEach { (k, v) -> add(k, v) } }.build()
            val posted = withContext(Dispatchers.IO) {
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", BROWSER_UA)
                    .header("Accept-Language", ACCEPT_LANGUAGE)
                    .header("Referer", url)
                    .post(form as RequestBody)
                    .build()
                client.newCall(request).execute().use { response ->
                    if (response.code == 429) {
                        val retryAfter = response.header("Retry-After")?.toLongOrNull()
                        throw RateLimitedException((retryAfter ?: 5L).coerceAtLeast(1L) * 1000L)
                    }
                    val b = response.body?.string() ?: ""
                    if (!response.isSuccessful && response.code != 302 && response.code != 303) {
                        // Token CSRF caducado/rechazado: el servidor NO procesó
                        // nada (422 de Rails), así que reintentar con un token
                        // fresco es seguro. Cualquier otro fallo no se reintenta:
                        // el POST pudo llegar y duplicaría la acción.
                        if (isInvalidAuthToken(b)) throw InvalidAuthenticityTokenException()
                        throw IOException("HTTP ${response.code} al enviar el formulario")
                    }
                    b
                }
            }
            if (isCloudflareErrorPage(posted)) {
                throw IOException("AO3 respondió con un error temporal (Cloudflare)")
            }
            return posted
        }

        val body = withTimeoutOrNull(POST_DEADLINE_MS) {
            try {
                transmit()
            } catch (e: CancellationException) {
                // Never swallow cancellation (incl. the deadline's timeout).
                throw e
            } catch (e: RateLimitedException) {
                // Single retry, only here: a 429 guarantees the first attempt
                // was never processed, so resending cannot duplicate anything.
                delay(e.retryAfterMillis.coerceAtMost(30_000L))
                transmit()
            } catch (e: Exception) {
                // Timeout/lost-response AFTER transmission: do NOT retry.
                lastError = e
                throw e
            }
        }
        // A null body means the deadline hit; prefer the real error, else a
        // clear timeout message.
        body ?: throw (lastError ?: IOException("AO3 tarda demasiado en responder. Inténtalo de nuevo."))
    }

    /** Thrown when AO3/Cloudflare rate-limits the app (HTTP 429) so retries honor Retry-After. */
    private class RateLimitedException(val retryAfterMillis: Long) :
        IOException("HTTP 429 (rate limit)")

    /** El POST llegó pero AO3 rechazó el token (422): nada se procesó, seguro
     *  de reintentar una vez con página fresca. Distinto de un timeout, donde
     *  el resultado es desconocido y reintentar duplicaría. */
    private class InvalidAuthenticityTokenException :
        IOException("Token de sesión caducado")

    internal fun isInvalidAuthToken(body: String): Boolean =
        body.contains("Invalid authenticity token", ignoreCase = true) ||
            body.contains("Can't verify authenticity token", ignoreCase = true) ||
            body.contains("invalid_authenticity_token", ignoreCase = true)

    /**
     * Cloudflare serves 520/521/522/525 error pages and "Just a moment"
     * challenge pages, sometimes with a 200 status.
     */
    private fun isCloudflareErrorPage(body: String): Boolean =
        body.contains("cf-error-details") ||
            body.contains("SSL handshake failed") ||
            body.contains("challenge-form") ||
            body.contains("challenge-running") ||
            body.contains("cf-chl") ||
            body.contains("jschl") ||
            RE_CF_5XX.containsMatchIn(body)

    /**
     * Detects AO3's real adult-content interstitial (a full-page notice that
     * replaces the content for visitors without the view_adult cookie).
     *
     * IMPORTANT: do NOT key on "view_adult=true". Once the view_adult cookie is
     * set, AO3 echoes that parameter URL-encoded into the login form's
     * return_to link on EVERY page, which made every request do a redundant
     * refetch (and routinely die on Cloudflare 525s) - the root cause of
     * author works lists coming back empty.
     */
    internal fun isAdultGate(body: String): Boolean =
        body.contains("This work could have adult content") ||
            body.contains("name=\"view_adult\"")

    /**
     * Keeps Cloudflare cookies (cf_clearance, view_adult, etc.) across requests.
     * Thread-safe: [getConcurrent] fires two requests in parallel (author
     * profile + works), so the jar must survive concurrent read/write.
     *
     * Merges instead of replacing: OkHttp calls saveFromResponse once PER
     * response — including every redirect hop — with only that response's
     * Set-Cookie headers. Assigning them wholesale wiped cookies accumulated
     * earlier (view_adult, __cf_bm), re-triggering the age gate and Cloudflare
     * challenges on a rotating schedule.
     */
    internal class InMemoryCookieJar : CookieJar {
        private val cookies = java.util.concurrent.ConcurrentHashMap<String, List<Cookie>>()

        override fun saveFromResponse(url: HttpUrl, cookieList: List<Cookie>) {
            // A response without Set-Cookie headers must not clear the jar.
            if (cookieList.isEmpty()) return
            cookies.compute(url.host) { _, existing -> merge(existing.orEmpty(), cookieList) }
            // Puente OkHttp -> WebView: la store del sistema es la que usan los
            // WebView frescos del fallback; sin esto re-presentan el age-gate
            // (view_adult) y re-piden challenges ya resueltos.
            runCatching {
                val header = cookieList.joinToString("; ") { "${it.name}=${it.value}" }
                WebViewFetcher.pushCookiesToWebView(url.toString(), header)
            }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val own = cookies[url.host].orEmpty().filter {
                // Purge on read too, not just on the next merge: sending an
                // expired __cf_bm/view_adult invites extra CF challenges.
                it.expiresAt > System.currentTimeMillis() && it.matches(url)
            }
            // Puente WebView -> OkHttp (ver WebViewFetcher.webviewCookieHeader).
            // runCatching: en los tests JVM el objeto WebViewFetcher no puede
            // inicializarse (android.os.Handler) y aquí simplemente no hay
            // cookies que puentear.
            val bridged = runCatching { webviewCookiesFor(url) }.getOrDefault(emptyList())
            if (bridged.isEmpty()) return own
            return (own + bridged).distinctBy { it.name to it.path }
        }

        /** Parsea el header de cookies capturado del WebView. El formato es el
         *  de un header Cookie de petición («k=v; k2=v2»): cada par se parsea
         *  por separado porque Cookie.parse espera un solo Set-Cookie. */
        private fun webviewCookiesFor(url: HttpUrl): List<Cookie> {
            val header = WebViewFetcher.webviewCookieHeader ?: return emptyList()
            val now = System.currentTimeMillis()
            return header.split(";").mapNotNull { part ->
                val seg = part.trim()
                if (seg.isEmpty()) null else runCatching { Cookie.parse(url, seg) }.getOrNull()
            }.filter { it.expiresAt > now && it.matches(url) }
        }

        companion object {
            /** Pure merge behind [saveFromResponse]: a fresh cookie replaces only
             *  its own (name, path) slot, everything else survives; a fresh
             *  EXPIRED cookie (Set-Cookie with a past date, e.g. Max-Age=0)
             *  deletes its slot instead of storing a dead cookie, and already-
             *  expired stored cookies drop out too. Visible for tests. */
            internal fun merge(
                existing: List<Cookie>,
                fresh: List<Cookie>,
                now: Long = System.currentTimeMillis(),
            ): List<Cookie> {
                val keyOf = { c: Cookie -> c.name to c.path }
                val live = fresh.filter { it.expiresAt > now }.associateBy(keyOf)
                val deleted = fresh.filter { it.expiresAt <= now }.mapTo(HashSet()) { keyOf(it) }
                val kept = existing.filter {
                    val k = keyOf(it)
                    k !in live && k !in deleted && it.expiresAt > now
                }
                return kept + live.values
            }
        }
    }

    /** Bounded map (access-order LRU): evicts the oldest entry past [maxSize].
     *  Exposes [get]/[set] operators so it reads like a regular map. */
    private class BoundedMap<K, V>(private val maxSize: Int) {
        private val map = object : LinkedHashMap<K, V>(maxSize, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean = size > maxSize
        }
        @Synchronized operator fun get(key: K): V? = map[key]
        @Synchronized operator fun set(key: K, value: V) {
            map[key] = value
        }
    }

    // Cache of tag name -> canonical tag_id (avoids a page fetch per pagination).
    private val canonicalTagCache = BoundedMap<String, String?>(200)
    private val facetsCache = BoundedMap<String, FilterFacets>(50)

    // ---- In-memory result caches (LRU) -------------------------------------
    // Bounded so memory stays small; keyed by the exact request so a back
    // navigation hits the cache instead of AO3.
    // TTL blando en memoria: caducada la entrada, get() devuelve null (se sirve
    // disco/red o el stale vía SWR), pero getStale() la sigue viendo para pintar
    // al instante mientras refresca. Capítulos: inmutables en la práctica, sin TTL.
    private val workCache = LruCache<Long, WorkDetail>(40, ttlMs = 5 * 60 * 1000L)
    private val searchCache = LruCache<String, SearchResult>(30, ttlMs = 10 * 60 * 1000L)
    private val chapterCache = LruCache<String, ChapterInfo>(120)
    private val commentsCache = LruCache<Long, List<Ao3Comment>>(30, ttlMs = 10 * 60 * 1000L)
    private val authorCache = LruCache<String, AuthorProfile>(30, ttlMs = 10 * 60 * 1000L)
    private val authorWorksCache = LruCache<String, AuthorWorks>(30, ttlMs = 10 * 60 * 1000L)

    // ---- On-disk HTML cache (survives process death) -----------------------
    private val searchDisk: DiskCache? = cacheDir?.let {
        DiskCache(File(it, "search"), ttlMs = 30 * 60 * 1000L, maxFiles = 120)
    }
    private val contentDisk: DiskCache? = cacheDir?.let {
        DiskCache(File(it, "content"), ttlMs = 7L * 24 * 60 * 60 * 1000, maxFiles = 300)
    }
    /** Work detail pages change whenever the author posts a new chapter, so
     *  they get a much shorter TTL than stable content (chapters/comments). */
    private val workDisk: DiskCache? = cacheDir?.let {
        DiskCache(File(it, "work"), ttlMs = 6L * 60 * 60 * 1000, maxFiles = 150)
    }
    /** Autocomplete suggestions per term: tag names change rarely, so a long
     *  TTL is safe, and the cap keeps the folder from growing with every
     *  keystroke. Keyed by URL, so it also serves as the response cache. */
    private val autocompleteDisk: DiskCache? = cacheDir?.let {
        DiskCache(File(it, "autocomplete"), ttlMs = 7L * 24 * 60 * 60 * 1000, maxFiles = 250)
    }

    /** Comentarios: mutables (llegan réplicas, publicas la tuya), así que NADA
     *  de compartir los 7 días de `contentDisk` con los capítulos. TTL corto
     *  + invalidación en disco al publicar (ver postComment). */
    private val commentsDisk: DiskCache? = cacheDir?.let {
        DiskCache(File(it, "comments"), ttlMs = 10 * 60 * 1000L, maxFiles = 100)
    }

    /** Simple thread-safe LRU map (insertion order -> evicts oldest) con TTL
     *  blando opcional: [get] devuelve null si caducó; [getStale] lo devuelve
     *  igualmente (para stale-while-revalidate). Visible para tests. */
    internal class LruCache<K, V>(
        private val maxSize: Int,
        private val ttlMs: Long = Long.MAX_VALUE,
    ) {
        private data class Timed<V>(val value: V, val at: Long)

        private val map = object : LinkedHashMap<K, Timed<V>>(maxSize, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, Timed<V>>?): Boolean =
                size > maxSize
        }

        @Synchronized fun get(key: K): V? =
            map[key]?.takeIf { System.currentTimeMillis() - it.at <= ttlMs }?.value

        /** Valor aunque haya caducado (o null si no está). No lo da por fresco. */
        @Synchronized fun getStale(key: K): V? = map[key]?.value

        @Synchronized fun put(key: K, value: V) {
            map[key] = Timed(value, System.currentTimeMillis())
        }
        @Synchronized fun invalidate(key: K) {
            map.remove(key)
        }
        @Synchronized fun invalidatePrefix(prefix: String) {
            val it = map.keys.iterator()
            while (it.hasNext()) {
                val k = it.next()
                if (k is String && k.startsWith(prefix)) it.remove()
            }
        }
        @Synchronized fun invalidateAll() = map.clear()
    }

    /**
     * Searches works.
     *
     * AO3 has two search surfaces with different behaviours (verified live):
     *  - /works/search honours work_search[query]/sort/complete/date/words but
     *    IGNORES include_work_search/exclude_work_search tag filters;
     *  - /works honours the include/exclude filters ONLY when a canonical
     *    tag_id is present (the tag page's hidden #tag_id field), and ignores
     *    free-text query.
     */
    suspend fun search(
        filters: SearchFilters,
        page: Int = 1,
        sort: SortOption = SortOption.BEST_MATCH,
        /** Pull-to-refresh / reenvío explícito: sin esto, resubmit siempre
         *  devolvía el hit de caché y "actualizar" no actualizaba nada. */
        forceRefresh: Boolean = false,
    ): SearchResult {
        val cacheKey = "${filters.serialize()}|$page|${sort.name}"
        if (forceRefresh) searchCache.invalidate(cacheKey)
        else searchCache.get(cacheKey)?.let { return it }
        val result = searchFresh(filters, page, sort, forceRefresh)
        searchCache.put(cacheKey, result)
        return result
    }

    /** Returns the raw works-listing HTML for a search (shared by results + facets). */
    private suspend fun fetchSearchPage(
        filters: SearchFilters,
        page: Int,
        sort: SortOption,
        forceRefresh: Boolean = false,
    ): String {
        val disk = if (forceRefresh) null else searchDisk
        val tag = filters.tag ?: filters.query.takeIf { filters.hasFilters && it.isNotBlank() }
        val url = if (tag != null && tag.isNotBlank()) {
            val canonical = resolveCanonicalTag(tag)
            if (canonical != null) buildTagFilterUrl(canonical, filters, page, sort)
            else buildSearchUrl(filters, page, sort)
        } else {
            buildSearchUrl(filters, page, sort)
        }
        val html = get(url, disk = disk, allowStaleOnError = !forceRefresh)
        // Al forzar, repoblar el disco con lo fresco (get(disk=null) no escribe).
        if (forceRefresh && !isAdultGate(html)) searchDisk?.put(url, html)
        return html
    }

    private suspend fun searchFresh(
        filters: SearchFilters,
        page: Int,
        sort: SortOption,
        forceRefresh: Boolean = false,
    ): SearchResult {
        val html = fetchSearchPage(filters, page, sort, forceRefresh)
        Log.d(TAG, "searchFresh: HTML ${html.length} chars (page $page)")
        // The listing is parsed ONCE (blurbs + facets + total) and always off
        // the main thread: JSoup parsing of a full results page is the heaviest
        // CPU work in the app and used to run on the caller's (main) dispatcher.
        val parsed = withContext(Dispatchers.IO) { Ao3Parser.parseSearchPage(html) }
        Log.d(TAG, "searchFresh: parseó ${parsed.works.size} obras (total ${parsed.total})")
        val tag = filters.tag ?: filters.query.takeIf { filters.hasFilters && it.isNotBlank() }
        val applied = if (tag != null && tag.isNotBlank()) {
            runCatching { resolveCanonicalTag(tag) }.getOrNull() != null
        } else {
            true
        }
        return SearchResult(parsed.works, applied, parsed.facets, parsed.total)
    }

    /**
     * Resolves a tag name to its canonical form used by /works?tag_id=...
     *
     * IMPORTANT: the name goes in the URL *path*, so it must be percent-encoded
     * (spaces -> %20). URLEncoder alone is NOT enough: it encodes spaces as '+'
     * which is only valid in query strings — /tags/Harry+Potter/works 404s.
     */
    /** Fetches (and caches) /tags/{name}/works — shared by tag resolution + facets. */
    private val tagPages = BoundedMap<String, String>(40)

    /** Pure URL builder so tests can pin the %20-vs-+ encoding. */
    internal fun tagWorksUrl(name: String): String =
        HttpUrl.Builder()
            .scheme("https")
            .host("archiveofourown.org")
            .addPathSegment("tags")
            .addPathSegment(name)
            .addPathSegment("works")
            .build()
            .toString()

    private suspend fun tagWorksPage(name: String): String? {
        tagPages[name]?.let { return it }
        return runCatching { get(tagWorksUrl(name), disk = searchDisk) }.getOrNull()?.also { tagPages[name] = it }
    }

    private suspend fun resolveCanonicalTag(name: String): String? {
        canonicalTagCache[name]?.let { return it }
        val resolved = tagWorksPage(name)?.let { html ->
            RE_TAG_ID_A.find(html)
                ?.groupValues?.get(1)
                ?: RE_TAG_ID_B.find(html)?.groupValues?.get(1)
        }
        canonicalTagCache[name] = resolved
        return resolved
    }

    /**
     * Canonical tag suggestions from AO3's native autocomplete endpoint
     * (GET /autocomplete/{type}?term=...). Returns [TagSuggestion]s whose
     * [TagSuggestion.name] is the canonical tag name — exactly what
     * [SearchFilters.fandomNames] & co. need, with no extra resolution step
     * (unlike a hand-typed name).
     *
     * Goes through the same [get] pipeline as everything else: the polite gate,
     * the Cloudflare WebView fallback, retries and the on-disk cache (7-day TTL
     * for autocomplete — tag names change rarely). Empty list on any failure so
     * the filter sheet degrades to free text instead of erroring.
     */
    suspend fun autocomplete(type: AutocompleteType, term: String): List<TagSuggestion> {
        val trimmed = term.trim()
        if (trimmed.length < 2) return emptyList()
        val url = HttpUrl.Builder()
            .scheme("https")
            .host("archiveofourown.org")
            .addPathSegment("autocomplete")
            .addPathSegment(type.path)
            .addQueryParameter("term", trimmed)
            .build()
            .toString()
        return runCatching {
            val body = get(url, retries = 3, disk = autocompleteDisk)
            withContext(Dispatchers.IO) { Ao3Parser.parseAutocomplete(body) }
        }.getOrDefault(emptyList())
    }

    /**
     * Suggested tags for a free-text query. AO3's /works search page has NO
     * filter sidebar, so we resolve the query to a canonical tag and read THAT
     * tag page's sidebar (characters, relationships, freeforms with counts).
     */
    suspend fun searchFacets(query: String): FilterFacets {
        if (query.isBlank()) return FilterFacets()
        facetsCache[query]?.let { return it }
        val facets = runCatching {
            val canonical = resolveCanonicalTag(query) ?: return@runCatching FilterFacets()
            val page = tagWorksPage(canonical) ?: return@runCatching FilterFacets()
            withContext(Dispatchers.IO) { Ao3Parser.parseFacets(page) }
        }.getOrDefault(FilterFacets())
        facetsCache[query] = facets
        return facets
    }

    /** Splits a comma-separated tag list, trimming and dropping empty parts. */
    private fun cleanTagList(input: String): String =
        input.split(',').map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ")

    /** Adds the shared work_search[...] params used by both endpoints. */
    private fun HttpUrl.Builder.addCommon(filters: SearchFilters, sort: SortOption, page: Int): HttpUrl.Builder {
        fun add(key: String, value: String) {
            if (value.isNotBlank()) addQueryParameter(key, value)
        }
        // The chip picker keeps a trailing comma after committed tags; AO3's
        // search splits on commas and would see an empty segment, so drop it.
        add("work_search[other_tag_names]", cleanTagList(filters.includeTags))
        add("work_search[excluded_tag_names]", cleanTagList(filters.excludeTags))
        // Canonical NAMES from the /autocomplete suggestions. Unlike the facet
        // ids (which only apply on a tag page), *_names work on the free-text
        // /works/search endpoint too — verified live (comma = AND).
        add("work_search[fandom_names]", filters.fandomNames.joinToString(","))
        add("work_search[character_names]", filters.characterNames.joinToString(","))
        add("work_search[relationship_names]", filters.relationshipNames.joinToString(","))
        add("work_search[freeform_names]", filters.freeformNames.joinToString(","))
        add("work_search[complete]", if (filters.completeOnly) "T" else "")
        add("work_search[crossover]", when {
            filters.excludeCrossover -> "F"
            filters.crossoverOnly -> "T"
            else -> ""
        })
        add("work_search[series_count]", if (filters.partOfSeries) "1" else "")
        add("work_search[language_id]", filters.language ?: "")
        add("work_search[words_from]", filters.wordsFrom)
        add("work_search[words_to]", filters.wordsTo)
        add("work_search[date_from]", filters.dateFrom)
        add("work_search[date_to]", filters.dateTo)
        sort.column?.let { addQueryParameter("work_search[sort_column]", it) }
        sort.column?.let { addQueryParameter("work_search[sort_order]", "desc") }
        if (page > 1) addQueryParameter("page", page.toString())
        return this
    }

    /** /works?tag_id=<canonical>&filters&sort — the only URL where AO3 applies tag filters. */
    private fun buildTagFilterUrl(tag: String, filters: SearchFilters, page: Int, sort: SortOption): String {
        val b = HttpUrl.Builder()
            .scheme("https")
            .host("archiveofourown.org")
            .addPathSegment("works")
        fun addIds(key: String, ids: Collection<Number>) {
            ids.forEach { b.addQueryParameter(key, it.toString()) }
        }
        b.addQueryParameter("tag_id", tag)
        addIds("include_work_search[rating_ids][]", filters.rating?.let { setOf(it) }.orEmpty())
        addIds("include_work_search[archive_warning_ids][]", filters.warnings)
        addIds("include_work_search[category_ids][]", filters.categories)
        addIds("exclude_work_search[rating_ids][]", filters.excludeRating?.let { setOf(it) }.orEmpty())
        addIds("exclude_work_search[archive_warning_ids][]", filters.excludeWarnings)
        addIds("exclude_work_search[category_ids][]", filters.excludeCategories)
        addIds("include_work_search[fandom_ids][]", filters.fandomIds)
        addIds("include_work_search[character_ids][]", filters.characterIds)
        addIds("include_work_search[relationship_ids][]", filters.relationshipIds)
        addIds("include_work_search[freeform_ids][]", filters.freeformIds)
        addIds("exclude_work_search[fandom_ids][]", filters.excludeFandomIds)
        addIds("exclude_work_search[character_ids][]", filters.excludeCharacterIds)
        addIds("exclude_work_search[relationship_ids][]", filters.excludeRelationshipIds)
        addIds("exclude_work_search[freeform_ids][]", filters.excludeFreeformIds)
        b.addCommon(filters, sort, page)
        return b.build().toString()
    }

    /** /works/search?work_search[query]&... — free-text search. */
    private fun buildSearchUrl(filters: SearchFilters, page: Int, sort: SortOption): String {
        val b = HttpUrl.Builder()
            .scheme("https")
            .host("archiveofourown.org")
            .addPathSegment("works")
            .addPathSegment("search")
        if (filters.query.isNotBlank()) b.addQueryParameter("work_search[query]", filters.query)
        fun addIds(key: String, ids: Collection<Number>) {
            ids.forEach { b.addQueryParameter(key, it.toString()) }
        }
        addIds("include_work_search[fandom_ids][]", filters.fandomIds)
        addIds("include_work_search[character_ids][]", filters.characterIds)
        addIds("include_work_search[relationship_ids][]", filters.relationshipIds)
        addIds("include_work_search[freeform_ids][]", filters.freeformIds)
        addIds("exclude_work_search[fandom_ids][]", filters.excludeFandomIds)
        addIds("exclude_work_search[character_ids][]", filters.excludeCharacterIds)
        addIds("exclude_work_search[relationship_ids][]", filters.excludeRelationshipIds)
        addIds("exclude_work_search[freeform_ids][]", filters.excludeFreeformIds)
        b.addCommon(filters, sort, page)
        return b.build().toString()
    }

    suspend fun getWork(id: Long): WorkDetail {
        workCache.get(id)?.let { return it }
        // Stale-while-revalidate: caducado (memoria o disco) se pinta al
        // instante y se refresca por el gate en background. Solo ficha/autor:
        // en búsqueda el refresco ocuparía el gate ante el siguiente tap.
        workCache.getStale(id)?.let { stale ->
            launchRefresh("work$id") { runCatching { refreshWork(id) } }
            return stale
        }
        val url = "https://archiveofourown.org/works/$id"
        workDisk?.getStale(url)?.let { html ->
            val parsed = runCatching {
                withContext(Dispatchers.IO) { Ao3Parser.parseWorkDetail(html, id) }
            }.getOrNull()
            if (parsed != null) {
                launchRefresh("work$id") { runCatching { refreshWork(id) } }
                return parsed
            }
        }
        val html = get(url, disk = workDisk, allowStaleOnError = true)
        captureToken(url, html)
        val detail = withContext(Dispatchers.IO) { Ao3Parser.parseWorkDetail(html, id) }
            ?: throw IOException("No se pudo interpretar la obra $id")
        workCache.put(id, detail)
        return detail
    }

    /**
     * Re-fetches a work detail from the network, bypassing BOTH the in-memory
     * and on-disk caches (used by pull-to-refresh). The fresh result replaces
     * the cached copies — memory AND disk — so the screen stays fast on the
     * next visit while the user gets current data (and fresh offline fallback)
     * on demand.
     */
    suspend fun refreshWork(id: Long): WorkDetail {
        workCache.invalidate(id)
        // La estructura puede haber cambiado (capítulo insertado): las
        // entradas en memoria de esta obra ya no son de confianza.
        chapterCache.invalidatePrefix("$id#")
        val url = "https://archiveofourown.org/works/$id"
        val html = get(url, disk = null, allowStaleOnError = true)
        captureToken(url, html)
        val detail = withContext(Dispatchers.IO) { Ao3Parser.parseWorkDetail(html, id) }
            ?: throw IOException("No se pudo interpretar la obra $id")
        workCache.put(id, detail)
        // Refresh the offline copy too (guard: never cache an adult-gate page).
        if (!isAdultGate(html)) workDisk?.put(url, html)
        return detail
    }

    /**
     * Fetches and parses a work's Atom feed (published chapter count + last
     * update date) WITHOUT touching the HTML — used by "check for updates".
     * Returns null when the feed is unavailable. Bypasses the disk cache so a
     * tap always reflects the live site.
     */
    suspend fun getWorkFeed(id: Long): WorkFeedInfo? {
        val url = "https://archiveofourown.org/works/$id.atom"
        val xml = runCatching { get(url, disk = null, retries = 3) }.getOrNull() ?: return null
        return parseWorkFeed(xml)
    }

    /** Parses a work Atom feed; null on malformed/empty XML. (Pure: unit-testable.) */
    internal fun parseWorkFeed(xml: String): WorkFeedInfo? {
        return runCatching {
            val doc = Jsoup.parse(xml, "", Parser.xmlParser())
            val entries = doc.select("entry")
            if (entries.isEmpty()) return null
            val updated = doc.select("feed > updated").firstOrNull()?.text()?.ifBlank { null }
                ?: entries.firstOrNull()?.select("updated")?.firstOrNull()?.text()
            WorkFeedInfo(chapterCount = entries.size, updated = updated)
        }.getOrNull()
    }

    /**
     * Loads a user's profile (bio, join date, pseuds) plus their works list.
     *
     * Both pages are fetched; Cloudflare occasionally fails one of the two
     * with a transient 5xx, so a partial profile (works without bio, or bio
     * without works) is still returned — only a double failure throws.
     */
    /**
     * Builds a user page URL (profile | works | ...) FRESH on every call.
     *
     * Never reuse one HttpUrl.Builder for two URLs: addPathSegment mutates the
     * builder in place, so the second build() would inherit the first page's
     * segment (e.g. /users/X/profile/works -> HTTP 404). This bug kept author
     * works lists empty for a long time.
     */
    internal fun authorPageUrl(username: String, page: String): String =
        HttpUrl.Builder()
            .scheme("https")
            .host("archiveofourown.org")
            .addPathSegment("users")
            .addPathSegment(username)
            .addPathSegment(page)
            .build()
            .toString()

    /**
     * Loads ONLY the author header (profile page, ~20 KB) — fast, cached.
     * The works list is loaded separately via [getAuthorWorks] so the header
     * renders as soon as it arrives instead of waiting for the heavier works
     * page (108 KB+).
     */
    suspend fun getAuthorProfile(username: String): AuthorProfile {
        authorCache.get(username)?.let { return it }
        val url = authorPageUrl(username, "profile")
        // SWR como en getWork: caducado se pinta y refresca en background.
        authorCache.getStale(username)?.let { stale ->
            launchRefresh("author$username") { runCatching { fetchAuthorProfile(username, url) } }
            return stale
        }
        contentDisk?.getStale(url)?.let { html ->
            val parsed = runCatching {
                withContext(Dispatchers.IO) { Ao3Parser.parseAuthorProfile(html, username) }
            }.getOrNull()
            if (parsed != null) {
                launchRefresh("author$username") { runCatching { fetchAuthorProfile(username, url) } }
                return parsed
            }
        }
        return fetchAuthorProfile(username, url)
    }

    private suspend fun fetchAuthorProfile(username: String, url: String): AuthorProfile {
        // Runs outside the gate: profile + works may be in flight at the same
        // time (like a browser opening both tabs), so the user waits for the
        // slower of the two, not the sum.
        val html = getConcurrent(url, retries = 4, allowStaleOnError = true)
        val profile = runCatching {
            withContext(Dispatchers.IO) { Ao3Parser.parseAuthorProfile(html, username) }
        }.getOrNull() ?: AuthorProfile(username = username, displayName = username)
        android.util.Log.i(
            "AO3Lector",
            "AuthorProfile username=$username display=${profile.displayName} joined=${profile.joined} pseuds=${profile.pseuds} bio=${profile.bio.length}ch",
        )
        authorCache.put(username, profile)
        return profile
    }

    /** Loads the author's works list page (/users/{name}/works), cached per session. */
    /** Works of an author, paged (AO3 shows 20 per page). Page 1 is the URL
     *  without the query param; later pages use ?page=N. */
    suspend fun getAuthorWorks(username: String, page: Int = 1): AuthorWorks {
        val cacheKey = "$username|$page"
        authorWorksCache.get(cacheKey)?.let { return it }
        val base = authorPageUrl(username, "works")
        val url = if (page > 1) "$base?page=$page" else base
        authorWorksCache.getStale(cacheKey)?.let { stale ->
            launchRefresh("authorWorks$cacheKey") { runCatching { fetchAuthorWorks(username, page, cacheKey, url) } }
            return stale
        }
        contentDisk?.getStale(url)?.let { html ->
            val (count, works) = withContext(Dispatchers.IO) { Ao3Parser.parseAuthorWorks(html) }
            launchRefresh("authorWorks$cacheKey") { runCatching { fetchAuthorWorks(username, page, cacheKey, url) } }
            return AuthorWorks(count = count, works = works)
        }
        return fetchAuthorWorks(username, page, cacheKey, url)
    }

    private suspend fun fetchAuthorWorks(
        username: String,
        page: Int,
        cacheKey: String,
        url: String,
    ): AuthorWorks {
        val html = getConcurrent(url, retries = 4, allowStaleOnError = true)
        val (count, works) = withContext(Dispatchers.IO) { Ao3Parser.parseAuthorWorks(html) }
        val result = AuthorWorks(count = count, works = works)
        android.util.Log.i("AO3Lector", "AuthorWorks username=$username page=$page count=$count parsed=${works.size}")
        authorWorksCache.put(cacheKey, result)
        return result
    }

    /** Fetches a chapter's content; falls back to the work page when no chapter URL is known. */
    suspend fun getChapter(workId: Long, chapter: ChapterInfo): ChapterInfo {
        val url = chapter.url ?: "https://archiveofourown.org/works/$workId"
        // Clave por identidad del capítulo, no por índice: si el autor inserta
        // un capítulo a mitad de obra, los índices se desplazan y la clave por
        // índice servía el contenido del capítulo equivocado en sesión.
        val cacheKey = "$workId#${chapter.chapterId ?: chapter.url ?: chapter.index}"
        chapterCache.get(cacheKey)?.let { return it }
        val html = get(url, allowStaleOnError = true)
        captureToken(url, html)
        val (content, title) = withContext(Dispatchers.IO) { Ao3Parser.parseChapter(html) }
        val ready = chapter.copy(
            title = title ?: chapter.title,
            content = content ?: chapter.content ?: "",
        )
        chapterCache.put(cacheKey, ready)
        return ready
    }

    // ---- Comments -----------------------------------------------------------

    /** Loads a chapter's comment thread via AO3's AJAX endpoint. */
    suspend fun getComments(chapterId: Long): List<Ao3Comment> {
        commentsCache.get(chapterId)?.let { return it }
        val url = "https://archiveofourown.org/comments/show_comments?chapter_id=$chapterId"
        val js = get(
            url,
            mapOf("X-Requested-With" to "XMLHttpRequest", "Accept" to "text/javascript, */*"),
            disk = commentsDisk,
            allowStaleOnError = true,
        )
        val comments = withContext(Dispatchers.IO) { Ao3Parser.parseComments(js) }
        android.util.Log.i(
            "AO3Lector",
            "Comments chapter=$chapterId count=${comments.size} maxDepth=${comments.maxOfOrNull { it.depth } ?: -1} authors=${comments.map { it.author }.distinct().take(5)}",
        )
        commentsCache.put(chapterId, comments)
        return comments
    }

    /**
     * Posts a comment as a guest (name + email). Returns the text of any AO3
     * error message, or null on success.
     */
    suspend fun postComment(
        workId: Long,
        chapterId: Long?,
        name: String,
        email: String,
        content: String,
        replyTo: Long? = null,
    ): String? {
        // Grab a fresh authenticity token + form action from the page.
        val pageUrl = if (chapterId != null) {
            "https://archiveofourown.org/works/$workId/chapters/$chapterId"
        } else {
            "https://archiveofourown.org/works/$workId"
        }
        suspend fun submit(token: String, action: String): String? {
            val fields = linkedMapOf<String, String>()
            fields["authenticity_token"] = token
            fields["comment[name]"] = name
            fields["comment[email]"] = email
            fields["comment[comment_content]"] = content
            fields["comment[anonymous]"] = "0"
            if (replyTo != null) fields["comment[reply_to]"] = replyTo.toString()
            fields["commit"] = "Comment"

            val body = post("https://archiveofourown.org$action", fields)
            // A new comment invalidates the cached thread for that chapter —
            // memory AND disk: sin borrar el disco, el reload de la ficha servía
            // el hilo anterior durante todo el TTL y tu comentario no aparecía.
            val error = RE_COMMENT_ERROR.find(body)
            if (error == null && chapterId != null) {
                commentsCache.invalidate(chapterId)
                commentsDisk?.invalidate(
                    "https://archiveofourown.org/comments/show_comments?chapter_id=$chapterId",
                )
            }
            return error?.let {
                RE_ERROR_DIV
                    .find(body)?.groupValues?.get(1)?.let { m -> JsoupText(m) }
                    ?: "AO3 rechazó el comentario. Revisa que nombre y email sean válidos."
            }
        }

        // Token capturado en la descarga normal de la página (reciente): el
        // POST va directo. Solo si AO3 lo rechaza EXPLÍCITAMENTE (422: nada
        // procesado) se reintenta una vez con página fresca; ante timeout u
        // otro error el POST no se repite jamás (duplicaría el comentario).
        // Sin token capturado: página fresca (disk=null), como siempre — el
        // token va ligado a la sesión y un HTML de disco de días puede traerlo
        // caducado.
        val captured = capturedToken(pageUrl)
        if (captured != null) {
            try {
                return submit(captured.token, captured.action ?: "/works/$workId/comments")
            } catch (e: InvalidAuthenticityTokenException) {
                // Sigue al camino fresco de abajo (una sola vez).
            }
        }
        val page = get(pageUrl, disk = null)
        captureToken(pageUrl, page)
        val token = extractAuthToken(page)
        val action = RE_COMMENT_FORM.find(page)
            ?.groupValues?.get(1)
            ?: "/works/$workId/comments"
        return submit(token, action)
    }

    private fun JsoupText(html: String): String = org.jsoup.Jsoup.parse(html).text().trim()

    // ---- Kudos --------------------------------------------------------------

    /**
     * Posts an anonymous guest kudo to a work (AO3 has no name/email for kudos).
     * Returns null on success, or a human-readable AO3 message otherwise
     * (e.g. "already left kudos" which is not really an error).
     */
    suspend fun postKudos(workId: Long): String? {
        val url = "https://archiveofourown.org/works/$workId"

        suspend fun submitKudos(token: String): String? {
            val fields = linkedMapOf(
                "authenticity_token" to token,
                "kudo[commentable_id]" to workId.toString(),
                "kudo[commentable_type]" to "Work",
                "commit" to "Kudos ♥",
            )
            val body = post("https://archiveofourown.org/kudos", fields)
            val result = when {
                body.contains("You have already left kudos") -> "Ya habías dejado kudos en esta obra ❤"
                body.contains("doesn't exist") -> "La obra ya no existe"
                RE_ERROR_DIV_PLAIN.containsMatchIn(body) ->
                    RE_ERROR_DIV
                        .find(body)?.groupValues?.get(1)?.let { JsoupText(it) }
                        ?: "AO3 no pudo registrar el kudo"
                else -> null
            }
            if (result == null) {
                // El contador cacheado quedó viejo: fuera memoria y disco.
                workCache.invalidate(workId)
                workDisk?.invalidate(url)
            }
            return result
        }

        // Token capturado al descargar la ficha (reciente): directo al POST,
        // con el mismo reintento único ante rechazo explícito que en comentarios.
        val captured = capturedToken(url)
        if (captured != null) {
            try {
                return submitKudos(captured.token)
            } catch (e: InvalidAuthenticityTokenException) {
                // Sigue al camino fresco de abajo (una sola vez).
            }
        }
        // Página FRESCA (disk = null): el token CSRF de una copia cacheada
        // puede estar caducado frente a la sesión actual.
        val page = get(url, disk = null)
        captureToken(url, page)
        // No tirar la página fresca: pasa a ser la copia offline vigente.
        if (!isAdultGate(page)) workDisk?.put(url, page)
        // Guest kudos are tracked with a cookie; if the form is already gone the
        // visitor has left kudos before.
        if (page.contains("You have already left kudos")) {
            return "Ya habías dejado kudos en esta obra ❤"
        }
        return submitKudos(extractAuthToken(page))
    }

    private fun extractAuthToken(page: String): String =
        extractAuthTokenOrNull(page)
            ?: throw IOException("No se pudo obtener el token de sesión de AO3")

    private fun extractAuthTokenOrNull(page: String): String? =
        RE_AUTH_TOKEN_A.find(page)?.groupValues?.get(1)
            ?: RE_AUTH_TOKEN_B.find(page)?.groupValues?.get(1)

    // ---- Token CSRF capturado en fetches normales ---------------------------
    // Kudos/comentarios pedían antes una SEGUNDA petición serializada solo
    // para sacar el token de una página que la app ya había descargado.
    // Capturar token+acción al bajar ficha/capítulo ahorra esa petición
    // cuando es reciente (<5 min). Si AO3 lo rechaza explícitamente
    // (InvalidAuthenticityTokenException) se reintenta con página fresca;
    // ante cualquier otro error NO hay reintento (el POST no es idempotente).
    private data class CapturedToken(val token: String, val action: String?, val at: Long)

    private val tokenCache = mutableMapOf<String, CapturedToken>()

    private fun captureToken(pageUrl: String, html: String) {
        val token = extractAuthTokenOrNull(html) ?: return
        val captured = CapturedToken(
            token = token,
            action = RE_COMMENT_FORM.find(html)?.groupValues?.get(1),
            at = System.currentTimeMillis(),
        )
        synchronized(tokenCache) { tokenCache[pageUrl] = captured }
    }

    private fun capturedToken(pageUrl: String): CapturedToken? =
        synchronized(tokenCache) { tokenCache[pageUrl] }
            ?.takeIf { System.currentTimeMillis() - it.at <= TOKEN_MAX_AGE_MS }
}

/** Search outcome: results + whether tag filters were actually applied by AO3. */
data class SearchResult(
    val works: List<WorkSummary>,
    val filtersApplied: Boolean,
    /** The "Filters" sidebar (suggested tags) of the listing, when present. */
    val facets: FilterFacets? = null,
    /** Total number of works matching ("N Works found"), when AO3 shows it. */
    val total: Int? = null,
)
