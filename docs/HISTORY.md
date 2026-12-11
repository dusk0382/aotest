# Historia del proyecto (crónica de rondas)

> Este documento es la CRONOLOGÍA completa del desarrollo (v0.1 → presente):
> cada ronda, qué se hizo, qué se rompió y cómo se arregló. Se mantiene como
> registro histórico y banco de lecciones — para trabajar hoy, empezar por
> [README.md](../README.md), [ARCHITECTURE.md](ARCHITECTURE.md) y
> [READER_SCREEN.md](READER_SCREEN.md).
>
> Las rondas v0.7.25-v0.7.28 se desarrollaron en una copia de trabajo
> paralela (`AO3_extracted/test/AO3`, repo git propio) y se portearon a este
> repo. Ambas copias se eliminaron el 2026-10-06: desde la v0.7.29 se trabaja y
> commitea directamente aquí.

---

# HANDOFF — AO3 Lector (`net.spin.ao3`)

> Documento de contexto para que otro agente (o humano) retome el proyecto sin
> tener que reconstruir la historia. Última actualización: 17 de agosto de 2026.

---

## 1. Qué es

App Android **nativa (Kotlin + Jetpack Compose + Material 3)** para leer fanfic de
**archiveofourown.org (AO3)** de forma cómoda en el móvil/tablet, con:

- Búsqueda en AO3 (por texto libre) con ordenación (kudos, hits, palabras, actualizadas…)
- Pantalla de detalle de obra: rating, warnings, categorías, stats, tags con colores, resumen, capítulos
- Lector con WebView: 4 temas (claro/sepia/oscuro/negro), tamaño de letra, serif/sans, progreso guardado, lista de capítulos
- Biblioteca local: historial de lectura (con % de scroll), favoritos, **descargas para leer sin conexión**
- **Modo offline real probado**: obras descargadas se leen con la red apagada

Personal-use, sin cuenta ni login (AO3 es público). El contenido pertenece a sus autores.

---

## 2. Ubicación y comandos

| Concepto | Valor |
|---|---|
| Directorio del proyecto | `/home/spin/Documentos/AO3` |
| APK debug | `app/build/outputs/apk/debug/app-debug.apk` (~21 MB) |
| Build | `cd /home/spin/Documentos/AO3 && ./gradlew :app:assembleDebug` (~10-30 s en frío tras caché) |
| Instalar en dispositivo | `adb install -r app/build/outputs/apk/debug/app-debug.apk` |
| Lanzar | `adb shell am start -n net.spin.ao3/.MainActivity` |
| Reiniciar limpio + lanzar | `adb shell am force-stop net.spin.ao3 && adb shell am start -n net.spin.ao3/.MainActivity` |

> **Nota sobre el entorno:** la advertencia antigua de que `write_file`/`read_files`
> anclaban a otro proyecto (tachiyomi-legacy) era específica de la sesión original y
> **ya no aplica**; el proyecto se edita directamente con las herramientas normales.

---

## 3. Stack técnico (versiones exactas — no cambiar sin motivo)

Reutiliza la caché de Gradle de tachiyomi-legacy en esta misma máquina (por eso el
primer build fue rápido). Versiones en `gradle/libs.versions.toml`:

| Componente | Versión | Notas |
|---|---|---|
| Gradle wrapper | 9.6.1 | copiado del proyecto tachiyomi-legacy |
| AGP | 9.2.1 | `com.android.application` |
| Kotlin | 2.4.0 | **integrado en AGP 9** (NO existe plugin `kotlin-android` separado); solo se usa `org.jetbrains.kotlin.plugin.compose` |
| Compose BOM | 2026.06.01 | `androidx.compose:compose-bom-alpha` |
| compileSdk / targetSdk / minSdk | 37 / 36 / **23** | minSdk 23 es obligatorio: el dispositivo de prueba es Android 6.0.1 |
| JVM target | 17 | `sourceCompatibility/targetCompatibility = VERSION_17` + `jvmTarget = JVM_17` |
| core library desugaring | `desugar_jdk_libs:2.1.5` | **IMPORTANTE**: `isCoreLibraryDesugaringEnabled = true` + `coreLibraryDesugaring(...)`. Sin esto la app crashea en Android 6 (`NoClassDefFoundError ExternalSyntheticLambda`, java.util.function no existe en API 23) |
| Jsoup | 1.22.2 | parser HTML |
| OkHttp | 5.4.0 | cliente HTTP |
| Coroutines | 1.11.0 | `kotlinx-coroutines-android` |
| Icons | `material-icons-core` + `material-icons-extended` | `extended` SÍ se usa (Description, Layers, TrendingUp, MenuBook, DarkMode, Translate… no están en core) |

- Kotlin de AGP 9: las `dependencies` del módulo van con `alias(libs.plugins...)` y `kotlin { compilerOptions { jvmTarget = ... } }`
- Release config existe (`isMinifyEnabled = true` + proguard) pero **nunca se ha probado**; el flujo usado es debug.

---

## 4. Estructura del proyecto (39 archivos Kotlin, ~10.100 LOC en main)

```
app/src/main/java/net/spin/ao3/
├── Ao3App.kt                 # Application; crea AppContainer; AvatarImages.init; reanuda cola
├── MainActivity.kt           # Activity; enableEdgeToEdge; AppRoot: 3 tabs + stack full-screen
├── data/
│   ├── AppContainer.kt       # store + client + connectivity + translator (singleton)
│   ├── Ao3Client.kt          # OkHttp: mutex serializa peticiones, reintentos+backoff,
│   │                         #   Cloudflare/age-gate, 429+Retry-After, LRU + DiskCache,
│   │                         #   refreshWork() (salta cachés), caches de tags acotadas
│   ├── Ao3Parser.kt          # Jsoup: search/detail/chapter/comments/facets/author, 2 plantillas
│   ├── Store.kt              # JSON local; thread-safe; escritura atómica + single-writer
│   ├── DiskCache.kt          # caché HTML en disco (TTL por instancia, getStale para offline)
│   ├── ConnectivityMonitor.kt# NetworkCallback -> StateFlow (banner offline)
│   ├── DownloadQueueService.kt # cola FIFO foreground con notificación + reanudable
│   ├── Translator.kt         # traducción de capítulos (endpoint gtx) con caché en disco
│   └── model/Models.kt       # WorkSummary, WorkDetail, ChapterInfo, SearchFilters, etc.
├── ui/
│   ├── AppNav.kt             # Route sellada + NavController (serialización URL-safe)
│   ├── components/           # BottomBar, WorkCard, TagChip, EmptyState
│   ├── screens/
│   │   ├── HomeScreen.kt     # buscador, chips, Continuar leyendo
│   │   ├── SearchScreen.kt   # resultados + filtros + ordenación + paginación
│   │   ├── WorkDetailScreen.kt # metadatos, kudos, comentarios, descargas, pull-to-refresh
│   │   ├── ReaderScreen.kt   # WebView scroll + paginado, temas, traducción, buscar, links
│   │   ├── LibraryScreen.kt  # Favoritos / Historial / Descargas
│   │   ├── SettingsScreen.kt # tema app + defaults lector + identidad comentarios
│   │   └── AuthorScreen.kt   # perfil de autor + obras paginadas
│   └── theme/Theme.kt        # Material 3 "Cacao & Salvia", dynamic color opt-in
└── util/                     # Format, HtmlText, ReaderPaging, ChapterExporter,
                              #   AuthorUrl, AvatarImages (caché en disco)
```

Recursos: `res/values` (strings/colors/themes), `res/values-night/themes.xml`,
icono launcher vectorial en `res/mipmap/ic_launcher.xml` (API 23-25) y
`res/mipmap-anydpi-v26/ic_launcher.xml`.

### Modelos clave

- `WorkSummary`: id, título, autor, fandoms, rating+ratingKey, warnings, categories, summary, words, chapterCount/chapterTotal, hits, kudos, comments, bookmarks, published, updated, url. `isCompleted` = chapterCount >= chapterTotal.
- `ChapterInfo(index, title, url?, content?)` — content es HTML **sanitizado**; `null` = no cargado.
- `WorkDetail(summary, descriptionHtml, notesHtml, relationships, characters, additionalTags, chapters)`.

---

## 5. Estado actual — TODO VERIFICADO EN EL DISPOSITIVO (9 ago 2026)

Flujo completo probado en el tablet real:

1. ✅ App instala y arranca sin crash en **ALCATEL POP 7 LTE, Android 6.0.1 (API 23), ARMv7**
2. ✅ Búsqueda "naruto" → resultados parseados con rating, categoría, fandom, palabras, caps, visitas, kudos, fecha
3. ✅ Detalle de obra: stats (palabras/capítulos/visitas/kudos), fechas, relaciones, personajes, fandoms, warnings, **Capítulos (N)** con lista navegable
4. ✅ Lector: abre capítulo, renderiza contenido real en el WebView (verificado por píxeles y por accesibilidad)
5. ✅ Historial: al leer se guarda; el detalle cambia a "Continuar · Cap. X" y el Home muestra "Continuar leyendo" con la obra
6. ✅ Descarga: botón "Descargar" → "Descargado", contenido persistido en `ao3_library.json` (verificado)
7. ✅ **LECTURA OFFLINE PROBADA**: con el dispositivo en modo avión (`adb shell settings put global airplane_mode_on 1` + broadcast), se abrió la obra descargada desde la sección "Descargas" del Home y el capítulo se renderizó completo desde caché
8. ✅ Manejo de errores: página de error con "Reintentar" cuando AO3 falla (no crashea)

Build actual: `BUILD SUCCESSFUL`, solo 2 warnings de deprecación
(`rememberModalBottomSheetState`, inofensivos).

---

## 6. Arquitectura y decisiones clave

- **Navegación propia** (sin navigation-compose): `Route` sellada + `NavController` con pila, `rememberSaveable` para sobrevivir rotación. `AnimatedContent` en MainActivity.
- **Datos**: `Ao3Client` serializa TODAS las peticiones con un `Mutex` + `delay(400ms)` mínimo por cortesía al sitio. 5 reintentos con backoff `1200ms * intento`.
- **Store**: un único JSON `filesDir/ao3_library.json` (`saved`, `history`, `downloads`, `prefs`). Escritura asíncrona. `prefs` = fontSizeSp (18), theme (DARK), serif (true).
- **Lector**: `AndroidView(WebView)` con `loadDataWithBaseURL(BASE_URL, html, ...)`. El HTML se construye localmente: cabecera (obra + capítulo) + contenido sanitizado + CSS del tema. `evaluateJavascript` para capturar/restaurar el ratio de scroll. El progreso se guarda cada 3,5 s y al salir.
- **Descarga offline**: el lector comprueba `store.download(workId)` ANTES de tocar la red; si existe, usa capítulos con `content` incrustado. La sección "Descargas" del Home lista `store.downloads()` y abre el lector directo.
- **ratingKey** se usa para colorear el rating (general-audiences=verde, teen=ámbar, mature=naranja, explicit=rojo, not-rated=gris).

---

## 7. Peculiaridades de AO3 (¡críticas!)

AO3 está detrás de Cloudflare y cambia plantillas. El cliente/parser ya maneja esto,
pero **cualquier cambio debe preservar estas protecciones**:

1. **Errores Cloudflare con HTTP 200**: AO3 sirve a veces páginas de error
   (520/521/522/525) o de challenge "Just a moment" con **status 200**. `Ao3Client`
   detecta marcadores (`cf-error-details`, `SSL handshake failed`, `challenge-form`,
   `challenge-running`, `cf-chl`, `jschl`, `error code: 5XX`) y los trata como error
   reintentable. Sin esto el parser daba "No se pudo interpretar la obra".
2. **Age-gate "Adult Content Warning"**: para obras con contenido adulto, AO3 muestra
   un intersticial con `<a href="/works/{id}?view_adult=true">Yes, Continue</a>`
   a visitantes sin la cookie `view_adult`. Se sirve con HTTP 200 y el `<title>` de la
   obra (¡por eso el parser fallaba sin título!). `get()` lo detecta y **re-pide la URL
   con `?view_adult=true`** como haría un navegador. `CookieJar` en memoria guarda
   cookies de CF y de AO3.
3. **Dos plantillas de página de obra**: la clásica (`div#chapters > div.chapter[id]`
   con todas los capítulos inline, tags en `div.tags.commas`) y la nueva (tags dentro
   de `dl.work.meta.group`, stats en un `dl.stats` anidado, `div#chapters` con el
   contenido directo en `div.userstuff` sin wrapper). `Ao3Parser` maneja ambas:
   - `parseWorkDetail` recolecta pares `dt→dd` de todos los `dl` candidatos, salta el
     contenedor "Stats:", y clasifica por etiqueta.
   - `parseChapters(doc, workId)`: 1) índice `ol.chapter li a[href*='/chapters/']`;
     2) template clásico (chapters inline con contenido); 3) template nuevo
     (un solo capítulo con contenido).
4. **Inestabilidad de red**: AO3/CF falla intermitentemente (525, timeouts).
   Reintentos + backoff son esenciales. Las pruebas en dispositivo a veces necesitan
   2-3 intentos; el botón "Reintentar" de cada pantalla re-lanza la carga.
5. **UA de la app**: `AO3-Lector/0.1 (personal reader app; okhttp)`. Funciona.

### Estructuras HTML confirmadas (última verificación 9 ago 2026)

- Blurb (resultado de búsqueda): `ol.work.index.group > li.work.blurb[id=work_NNN]`,
  `h4.heading a[href*='/works/']` (título), `a[rel=author]`, `h5.fandoms a.tag`,
  `ul.required-tags span.rating/warning/category` (el título en `attr title`),
  `dd.words/chapters/hits/kudos/comments/bookmarks`, `p.datetime`.
- Detalle: `h2.title.heading`, `a[rel=author]`, `div.summary.module div.userstuff`,
  `div.notes.module div.userstuff`, `dl.work.meta.group` (con `dl.stats` anidado).
- Capítulo: `div#chapters` → `div.chapter[id] div.userstuff` (clásica) o
  `div#chapters div.userstuff` directo (nueva).

---

## 8. Dispositivo de prueba

| | |
|---|---|
| Modelo | ALCATEL POP 7 LTE (TLS11?) |
| Android | 6.0.1 (API 23), ARMv7 |
| Conectividad | USB (adb) + WiFi (router MiRouter, IP 192.168.31.x) |
| Particularidades | `svc wifi disable` NO funciona (no corta la red); el modo avión SÍ (`settings put global airplane_mode_on 1` + broadcast `android.intent.action.AIRPLANE_MODE`). Para volver: `airplane_mode_on 0` + `svc wifi enable`. |
| uiautomator | funcional; el contenido del WebView SÍ aparece como nodos de texto en el dump |

**Prueba manual del flujo completo** (el dispositivo es lento; dar tiempo de sobra):

```bash
# Home: el buscador está aprox. en (300, 124) — verificar con uiautomator dump antes
adb shell uiautomator dump /sdcard/ui.xml && adb shell cat /sdcard/ui.xml > /tmp/ui.xml
adb shell input tap 300 124 && adb shell input text 'naruto' && adb shell input keyevent 66
sleep 22   # resultados (AO3 tarda)
adb shell input tap 150 132 && sleep 30   # primer resultado → detalle (puede tardar con reintentos)
# en el detalle: botón Leer (aprox. 183,360) / Descargar (aprox. 460,320) — verificar bounds
adb shell uiautomator dump /sdcard/ui.xml && adb shell cat /sdcard/ui.xml > /tmp/ui.xml
# ver texto del capítulo en el dump (WebView expone accesibilidad)
```

Para descargas verificadas offline: leer `ao3_library.json` con
`adb shell run-as net.spin.ao3 cat files/ao3_library.json`
(`adb pull` NO puede leer /data/data en este Android 6; usar `run-as`).

---

## 9. Problemas conocidos y limitaciones

1. ~~**`Store.persist()` carrera teórica**~~ — **ARREGLADO en v0.7.5**: snapshot
   capturado en el caller thread dentro de un lock, single-writer "last-wins"
   (nunca fuera de orden) y escritura atómica (temp + rename, no corrompe el JSON
   si se corta la corriente). El historial sigue reescribiendo el JSON completo
   cada 3,5 s (debounced a 300 ms); si la biblioteca crece mucho, separar el
   progreso del contenido descargado seguiría siendo una mejora.
2. ~~**`InMemoryCookieJar` sin sincronizar**~~ — **ARREGLADO en v0.7.5**: ahora es un
   `ConcurrentHashMap` (seguro aunque `getConcurrent` dispare dos peticiones en
   paralelo).
3. **Worst case de carga**: 7 intentos × hasta 90 s de `callTimeout` = la UI puede
   quedarse en "Cargando…" varios minutos si AO3 está caído de verdad. (Ahora se
   respeta `Retry-After` en 429, cap a 30 s.)
4. ~~**`AppNav.serialize()` con `\u0001`**~~ — **ARREGLADO en v0.7.5**: `Route` y
   `SearchFilters` URL-encoden cada campo; cualquier consulta hace round-trip.
5. **Doble recarga del WebView** al cambiar contenido/tema (guard en `update` +
   `LaunchedEffect(htmlToLoad)`). Inofensivo pero derrochador.
6. ~~**No hay tests unitarios del parser**~~ — **YA NO APLICA**: hay ~60 tests JVM
   (parser, comentarios, autores, DiskCache, Translator, paginación, búsqueda,
   ratio, **Store**, serialización) con snapshots HTML reales.
7. **Release build**: probado en CI (debug + release firmado + tests). La v0.7.4
   trae APK firmado verificado; el flujo diario sigue siendo debug.
8. La sección Descargas del Home no permite borrar descargas (solo desde el detalle).
9. ~~`rememberModalBottomSheetState` deprecado~~ — **ARREGLADO en v0.7.5**: migrado a
   `rememberBottomSheetState(initialValue = SheetValue.Hidden)` (WorkCard, SearchScreen,
   ReaderScreen).

---

## 10. Próximos pasos sugeridos

1. **Tests unitarios del parser** con muestras HTML de ambas plantillas (fijar
   `/tmp/w3.html`, `/tmp/w2.html`, `/tmp/dbg_work.html` como fixtures — AO3 cambia
   plantillas con frecuencia).
2. **Pantalla de Biblioteca** (lista de descargas con borrar, favoritos editables,
   historial con porcentaje) o al menos botón de borrar en la sección Descargas.
3. **Sincronizar historial/marcas con el servidor** (p.ej. guardar en el teléfono vía
   SimpleLogin/otro — fuera de alcance actual).
4. **Mejorar el lector**: notas del autor antes/después del capítulo, modo
   "solo contenido", pre-carga del siguiente capítulo.
5. Probar y pulir el **build release** (firma, R8, icono, versionName).
6. Considerar `androidx.navigation` si la pila crece (hoy la navegación propia basta).

---

## 11. Lecciones de la sesión (para no repetir errores)

- **Escribir SIEMPRE los archivos de AO3 con rutas absolutas vía terminal** (heredoc
  bash o python). `write_file`/`read_files` apuntan a tachiyomi-legacy.
- Verificar con `grep -n` los patches con backslashes: Kotlin no permite `\d` literal
  (usar `\\d`); las comillas anidadas rompen el parseo (usar comillas simples dentro).
- El `pidof` en este Android 6 imprime salidas raras; usar `ps | grep` en su lugar.
- `adb pull` de /data/data falla en Android 6 sin root → usar `run-as`.
- Cuando una pantalla falla "No se pudo interpretar", antes de tocar el parser,
  **verificar QUÉ página devolvió el servidor** (guardar el body y mirarlo) — casi
  siempre es Cloudflare o el age-gate, no el HTML.
- El dispositivo real es la única fuente de verdad para WebView (Android 6 es un
  WebKit antiguo; `color-scheme`, `overflow-wrap` etc. se ignoran sin romper).

---

## 12. Sistema de búsqueda y filtros (AO3) — cómo funciona de verdad

Investigado y verificado en vivo (ago 2026). AO3 tiene **dos superficies de búsqueda**
con comportamientos distintos:

### `/works/search` (búsqueda por texto libre)
- Respeta: `work_search[query]`, `work_search[sort_column]`, `work_search[complete]`,
  `work_search[date_from/date_to]`, `work_search[words_from/words_to]`, `work_search[crossover]`.
- **IGNORA** `include_work_search[]` y `exclude_work_search[]` (filtros de tags/ratings
  nunca se aplican aquí, da igual el formato).
- Endpoint correcto para la búsqueda por texto; `/works` con esos parámetros NO filtra
  (devuelve el listado por defecto de actualizadas — el bug original de la app).

### `/works` (páginas de tag + filtros del sidebar)
- Respeta los filtros del sidebar (`include_work_search[rating_ids][]`,
  `include_work_search[archive_warning_ids][]`, `include_work_search[category_ids][]`,
  `exclude_work_search[...][]`, `work_search[other_tag_names]`, `work_search[excluded_tag_names]`,
  `work_search[complete]`, `work_search[crossover]`, palabras, fechas, sort)
  **SOLO si hay `tag_id` canónico presente** (el input oculto `#tag_id` de la página de tag).
- IGNORA `work_search[query]` (la query no filtra dentro del tag).
- `tag_id` debe ser el **nombre canónico** del tag (ej: "Naruto (Anime *a* Manga)"),
  no el simplificado ("Naruto" o "One Piece" fallan / dan 525).

### Cómo lo resuelve la app (`Ao3Client.search`)
1. Si hay `filters.tag` o (query + filtros activos) → `resolveCanonicalTag(name)`:
   fetchea `/tags/{name}/works` y extrae el valor del input oculto `tag_id`.
   El resultado se cachea en `canonicalTagCache` (Map por nombre) para no re-fetchear
   en cada página de "Cargar más".
2. Si el tag canónico se resuelve → `buildTagFilterUrl`: `/works?tag_id=<canonical>&filtros&sort`.
3. Si no → `buildSearchUrl`: `/works/search?work_search[query]&...` (filtros se ignoran ahí).

`search()` devuelve `SearchResult(works, filtersApplied)`. Cuando los filtros no
pudieron aplicarse (la query no es un tag resolvible), `SearchScreen` muestra un
aviso "Los filtros no se aplicaron..." en errorContainer.`

### IDs de la taxonomía (ratings/warnings/categorías)
- Ratings: 9=Not Rated, 10=General, 11=Teen, 12=Mature, 13=Explicit.
- Warnings: 14=Creator Chose Not To Use, 16=No Archive Warnings, 17=Graphic Violence,
  18=Major Death, 19=Rape/Non-Con, 20=Underage.
- Categorías: 21=Gen, 22=F/M, 23=M/M, 24=Other, 116=F/F, 2246=Multi.
- Nombres de sort correctos (cambiaron): `kudos_count`, `revised_at`, `created_at`,
  `hits`, `comments_count`, `bookmarks_count`, `word_count`, `title_to_sort_on`, `authors_to_sort_on`.

### Pantallas
- `HomeScreen`: chips de sort reales (Tendencias=kudos, Lo nuevo=updated, etc.) +
  sección "Explorar fandoms" (chips → `SearchFilters(tag=...)`).
- `SearchScreen`: botón Filtros abre un sheet con Incluir/Excluir (ratings, warnings,
  categorías), tags a incluir/excluir, solo completadas, solo crossovers, rango de
  palabras, fechas, y reseteo. Dropdown de ordenación con las 10 opciones.
- `Models.kt`: `SearchFilters` serializable (navegación por estado) + `SortOption`.

### Notas de UI/UX
- `ModalBottomSheet` se cierra con un swipe hacia abajo que empiece dentro de la
  zona de drag; para scrollear el sheet usa swipes cortos en la parte baja.
- El sheet de filtros es largo; "Aplicar filtros" queda debajo del fold.
---

## 13. Ronda de fixes (ago 2026): búsqueda real, capítulos, lector fullscreen + CI

### Bugs encontrados y corregidos (verificados en vivo + tests JVM)
1. **Chips de fandom de Home daban error**: `resolveCanonicalTag` usaba
   `URLEncoder.encode()` que convierte espacios en `+` — `+` solo vale en query
   strings, en la *ruta* de la URL AO3 devuelve 404 (`/tags/Harry+Potter/works`
   → 404). Ahora se construye con `HttpUrl.Builder.addPathSegment` (`%20`).
   Verificado: chips Naruto/Harry Potter/Marvel/DCU/MHA/One Piece resuelven y
   muestran resultados.
2. **Sin descripción en los resultados**: el resumen del blurb está en
   `<blockquote class="userstuff summary">` (no `div.userstuff.summary`).
   Mismo bug en el detalle (`div.summary.module div.userstuff` → ahora
   `div.summary.module .userstuff`).
3. **Solo se veían un par de tags en resultados**: los tags del blurb viven en
   `<ul class="tags commas"><li class="relationships|characters|freeforms">`.
   `WorkSummary` ahora tiene `relationships` y `characters`, y `WorkCard` los
   muestra como chips (además de fandoms/categorías/warnings).
4. **Solo se accedía al capítulo 1**: el template nuevo de AO3 indexa los
   capítulos en `<select id="selected_id">` con `<option value="<chapterId>">N. Title</option>`
   (ya NO hay `<ol class="chapter">`). `parseChapters` ahora lee el select y
   construye la URL `/works/{id}/chapters/{chapterId}`. Verificado: obra de 29
   capítulos → los 29 listados y el capítulo 2 carga (la página de capítulo usa
   `div#chapters div.chapter[id] > div.userstuff` como contenido, saltándose
   notes/preface/afterword).
5. **Conteo de capítulos roto**: en el detalle la stat mostraba solo el número
   actual; ahora muestra `29/29` (y `N+` si es incompleta).
6. **Lector**: ahora el indicador de capítulo/barras **se ocultan con un toque**
   en el texto (JS `touchend` + `JavascriptInterface` → `chromeVisible`), lo que
   además activa **pantalla completa** (esconde las system bars vía
   `WindowInsetsControllerCompat`). El scroll NO alterna las barras (flag
   `moved` en touchmove) y los links se excluyen (`closest('a,...')`). Al salir
   se restauran las barras. Se muestra un hint "Toca el texto para mostrar los
   controles" unos segundos.

### Tests unitarios (JVM, se ejecutan en CI)
- `app/src/test/java/net/spin/ao3/data/Ao3ParserTest.kt` + snapshots de HTML
  real en `app/src/test/resources/ao3/` (`blurb.html`, `work.html`, `chap.html`).
- Cubren: resumen+tags del blurb, los 36 capítulos del select, contenido del
  capítulo sin notes, y `sanitize`.
- `./gradlew :app:testDebugUnitTest` (4/4 verdes).

### CI / GitHub Actions
- Repo: `github.com/dusk0382/aotest` (rama `main`).
- `.github/workflows/build.yml`: dispara en push a main/master + PR +
  workflow_dispatch. Corre `testDebugUnitTest` y `assembleDebug` con JDK 17
  (Temurin) y `gradle/actions/setup-gradle@v4`, y sube el APK como artefacto
  (`ao3-reader-debug`).
- El repo local `/home/spin/Documentos/AO3` está conectado a `origin`.

### Notas del dispositivo de prueba actual
- Redmi Note 9 (M2006C3LG), Android 10, MIUI.
- `uiautomator dump` da "null root node" (MIUI bloquea el bridge de accesibilidad
  sin "USB debugging (Security settings)"). Para verificar la UI se usa
  `screencap` + OCR (`rapidocr_onnxruntime` en `/tmp/ocrvenv`) y taps por
  coordenadas. La pantalla se duerme rápido: despertar con KEYCODE_POWER y
  verificar `mWakefulness=Awake` antes de screencap.
- Se detectó `com.bur.odaru.voicetouchlock` (overlay) robando el foco; si vuelve
  a pasar: `adb shell am force-stop com.bur.odaru.voicetouchlock`.
---

## 14. Ronda v0.2.0: release firmado en CI, filtros, chips, progreso, Android 16 y rediseño UI

### Rediseño de UI (tema cohesivo, sin arcoíris)
- `ui/theme/Theme.kt`: tema **fijo** con paleta unificada (ya NO usa dynamic color).
  Un solo color primario (burdeos AO3 `#990000`) y neutros. Fondo y superficies
  en grises cálidos, no blanco puro.
- `ui/components/TagChip.kt`: chip **neutral** (un solo tono de superficie) con un
  **punto de color** por categoría: fandom/marrón, personaje/azul, relación/rosa,
  adicional/verde, warning/gris-rojo. Así los tags no compiten entre sí con colores
  distintos.
- `ui/components/WorkCard.kt`: tarjeta limpia: título + autor, fila de rating/estado,
  chips de tags (fandom, personajes, relación), descripción, fila de stats
  (palabras · caps · visitas · kudos) y fecha de actualización.
- `ui/screens/HomeScreen.kt`: sin arcoíris; pestañas (Tendencias/Lo nuevo/Más
  leídas/Más largas), chips "Explorar fandoms" y sección "Continuar leyendo".

### Filtros de búsqueda nuevos (`SearchScreen.kt` + `Ao3Client.kt` + `Models.kt`)
- **Idioma**: select con códigos ISO (en, es, fr, de, pt, it, ru, ja, zh, ko, etc.)
  → `work_search[language_id]`.
- **Excluir crossovers**: checkbox → `work_search[crossover]=F`.
- **Parte de serie**: checkbox (solo obras que son parte de una serie) →
  `work_search[complete]=F` + `work_search[series_id]` no vacío.
- Filtros enviados como query params en la búsqueda de `/tags/<tag>/works` y la
  búsqueda general.

### Navegación por chips
- Cualquier chip de tag (fandom, personaje, relación, adicional) en resultados y en
  el detalle es clickeable → abre la exploración de ese tag (`onOpenTag` en
  `AppNav.kt`/`MainActivity.kt`).

### Marcador de progreso de lectura
- `data/Store.kt`: `progress: MutableMap<String, Float>` (workId → fracción leída
  del capítulo actual) persistido en SharedPreferences (JSON).
- `ReaderScreen.kt`: guarda progreso periódicamente (scroll del contenido ÷ alto
  total) y al salir.
- `WorkDetailScreen.kt`: sheet de capítulos con **barra de progreso** por capítulo
  leído; el capítulo en curso se marca. La Home muestra "Continuar leyendo" con el
  último capítulo.
- Indicador "Cap. X de Y" en el lector (el mismo que se oculta en fullscreen).

### Android 16
- `targetSdk = 36`, `compileSdk = 37` (SDK 36/API 36 instalado localmente).
- Predictive back: `android:enableOnBackInvokedCallback="true"` en el manifest.

### Release firmado en CI (solo en GitHub)
- `app/build.gradle.kts`: `signingConfigs.release` decodifica `KEYSTORE_BASE64` del
  entorno, escribe el `.jks` en `$buildDir/outputs/keystore/`, y aplica
  `storePassword`/`keyAlias`/`keyPassword` desde env. El buildType release usa ese
  signingConfig **solo si** `KEYSTORE_BASE64` está presente (localmente queda
  unsigned para evitar fallar sin secrets).
- `.github/workflows/build.yml`: el job `build` pasa las 4 secrets como env al paso
  `assembleRelease`, sube `ao3-reader-debug` y `ao3-reader-release`. El job
  `release` (solo en tags `v*`) publica un GitHub Release con el APK firmado
  (`softprops/action-gh-release`).
- **Secrets del repo** (Settings → Secrets and variables → Actions):
  `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`.

### ⚠️ ROTACIÓN DE CLAVE DE FIRMA (importante para el futuro)
- El keystore original se commiteó por error (`.gitignore` tenía `*.keystore` pero
  no `*.jks`; el commit `bd0e396` "Ignore keystore dir" incluyó
  `keystore/ao3-release.jks`). **Ese key quedó expuesto en el historial público.**
- Se rotó: commit `abbfa2f` lo elimina del repo, y un keystore NUEVO con password
  aleatoria (31 chars) se generó y subió a las secrets (22:44). El APK del release
  v0.2.0 está firmado con la key nueva (cert SHA256 `ab7ba84e...` verificado con
  apksigner contra el keystore local).
- **Copia de seguridad del keystore nuevo**: `/home/spin/Documentos/ao3-keys/`
  (`ao3-release.jks` + `keystore_pass.txt`), FUERA del repo. No perderla: sin ella
  no se puede firmar la siguiente versión (mismo APK → upgrade directo).
- **Importante**: NO se debe usar nunca el keystore del historial de git; si se
  necesita rebuildear una versión anterior firmada con la key vieja, no es posible
  con la key nueva (firma distinta → el usuario tendría que desinstalar).

### Estado verificado (2026-08-09)
- CI: debug + release firmado + tests, todo verde (runs 31337021943, 31337247172,
  31337458658). El primer run salió unsigned porque las secrets se crearon ~40s
  DESPUÉS de arrancar el run (GitHub resuelve secrets al inicio del job) → siempre
  configurar secrets antes del primer run.
- GitHub Release **v0.2.0** publicado con `app-release.apk` firmado (~1.96 MB,
  minificado R8) + artefactos en la pestaña Actions.
- Dispositivo: el APK release firmado se instaló limpio y arranca; búsqueda con el
  nuevo card (tags, descripción, stats) y Home rediseñada verificadas por OCR.
---

## 15. Ronda v0.3.0: restructura con bottom nav, descargas selectivas + export .txt, comentarios, ajustes avanzados del lector y rediseño UI

### Restructura de navegación (barra inferior)
- `MainActivity.kt`: ahora hay 3 pestañas raíz con `NavigationBar` — **Inicio** (búsqueda + tendencias + continuar leyendo), **Biblioteca** y **Ajustes**. El stack (`AppNav`) se usa solo para Search/Detail/Reader (pantallas completas, la barra se oculta cuando `nav.stack.size > 1`). `BackHandler`: si hay stack → pop; si no y no estás en Inicio → vuelve a Inicio.
- `HomeScreen.kt` ya NO tiene secciones Favoritos/Descargas (movidas a Biblioteca).
- `LibraryScreen.kt` (nuevo): tabs **Favoritos / Historial / Descargas**. En Descargas cada obra se expande y cada capítulo tiene: abrir, **exportar .txt**, eliminar. Historial tiene "Borrar historial".
- `SettingsScreen.kt` (nuevo): **tema de la app** (Sistema/Claro/Oscuro → `AppThemeMode` en `Theme.kt`), **defaults del lector** (tema, tamaño, interlineado, márgenes, tipografía) e **identidad para comentarios** (nombre + email, guardados en prefs).

### Tema / UI (investigación de UI/UX aplicada)
- `Theme.kt`: `AppThemeMode` (SISTEMA/CLARO/OSCURO), `SemanticColors` (success/favorite/warning/info) expuesto por `LocalSemanticColors` para eliminar hexes sueltos (estrella dorada, checks verdes, etc. ahora vienen del token), y `Ao3Typography` con jerarquía ajustada (line-heights 1.4-1.5, títulos SemiBold).
- Se mantiene el acento único terracota (`#B03A2E`), fondos cálidos sin blanco puro, y los chips neutros con punto de color por categoría (fandom/personaje/relación).

### Descargas selectivas + export .txt
- `Store.kt`: `addDownloadedChapter(workId, title, chapter)` (fusiona con la descarga existente), `removeDownloadedChapter(workId, index)` (borra el registro si era el último). `ChapterInfo` ahora persiste `chapterId`.
- `WorkDetailScreen.kt`: cada fila de capítulo tiene **icono de descarga** (descarga SOLO ese capítulo; al estar descargado muestra check verde y tocarlo pregunta "¿Quitar de descargas?") e **icono de exportar .txt**. Botón principal "Descargar todo" (con %); si ya hay descargas muestra "Descargado (X)" y borra todo.
- `util/ChapterExporter.kt`: exporta `Capitulo_<N>_<Título>.txt` (título sanitizado, hasta 40 chars) con cabecera + texto plano + pie. **Estrategia**: API 30+ → `MediaStore.Downloads`; API 23-29 → pide `WRITE_EXTERNAL_STORAGE` y escribe directo a `Download/` (`requestLegacyExternalStorage="true"` en el manifest, permiso con `maxSdkVersion="29"`).
- ⚠️ **MIUI/Android 10**: `MediaStore.Downloads` rechaza los inserts con `MediaProvider: Ignoring mutation` (¡pero el archivo sí se crea!). Por eso en API 29 se intenta MediaStore y si devuelve null se cae al modo legacy con permiso. En el Redmi de prueba el export funciona (vía MediaStore y vía legacy).
- El contenido para exportar usa `Ao3Parser.htmlToPlainText` (walker de nodos que conserva párrafos y evita espacios antes de puntuación).

### Comentarios de AO3 (ver + publicar como invitado)
- **Importante (cambio de AO3 2023)**: `/works/{id}/comments` redirige a login, y la página de obra carga los comentarios por **AJAX** por capítulo: `/comments/show_comments?chapter_id=<id>` devuelve un fragmento JS cuyo HTML está en `$j("#comments_placeholder").append("...")`.
- `Ao3Parser.parseComments(js)`: extrae el HTML del `append("...")` (desescapa `\"` `\/` `\n`), parsea `ol.thread > li.comment.group` recursivo (`h4.heading.byline` → autor/fecha, `blockquote.userstuff` → contenido, hijos en `ol.comment.children`), devuelve lista plana con `depth`.
- `Ao3Client.getComments(chapterId)` y `postComment(workId, chapterId, name, email, content, replyTo)`: el POST de invitado usa el `authenticity_token` de la página + `comment[name]`, `comment[email]`, `comment[comment_content]` (los campos del formulario guest real de AO3). Devuelve el mensaje de error de AO3 si lo rechaza, o null en éxito.
- `WorkDetailScreen.kt`: sección **"Comentarios (N)"** al final del detalle con **selector de capítulo** (solo funciona si el capítulo tiene `chapterId`, es decir, template moderno con `select#selected_id`; en obras single-chapter antiguas muestra "no disponibles"), hilos con autor/fecha/contenido, botón **Responder** por comentario y formulario "Deja un comentario" (nombre/email precargados de Ajustes).
- Verificado en dispositivo con Evitative (29 caps, 9120 comentarios): hilos reales con fecha "Tue 11 Feb 2020 06:26PM UTC" y Responder + IDs. **No se probó publicar un comentario real** (para no ensuciar obras ajenas); el envío quedó implementado y listo para probar con datos propios.

### Lector: ajustes avanzados + AMOLED
- El tema **"Negro" ahora se llama "AMOLED"** (mismo `#000000` — ya era AMOLED de facto).
- Nuevos ajustes en el panel del lector y en Ajustes: **Interlineado** (1.2–2.4, default 1.75) y **Márgenes** (Estrechos/Normales/Amplios), además de tamaño de letra y Serif/Sans existentes. Se persisten en `Store.Prefs` (lineHeight, margins).

### Estado verificado (2026-08-09, Redmi/Android 10 + OCR)
- Tests 7/7 (Ao3ParserTest 4 + Ao3CommentsTest 3, con snapshot real `comments.js`).
- En dispositivo: barra inferior Inicio/Biblioteca/Ajustes ✓, Biblioteca con 3 tabs ✓, Ajustes completo ✓, descarga selectiva del capítulo 1 ✓ (aparece en Descargas "1 capítulo · sin conexión"), export `Capitulo_1_Oh, Naruto, Naruto.txt` con contenido correcto ✓, comentarios de Evitative cargados ✓, panel del lector con Interlineado/Márgenes/AMOLED ✓.
- Nota de pruebas: el teclado de MIUI tapa la barra inferior (cerrar con BACK antes de tocar la barra). Los iconos de las filas se localizan por píxeles (el OCR no ve iconos).

### Release publicado
- **v0.3.0** (versionCode 3): GitHub Release con `app-release.apk` firmado (2.05 MB, key rotada `ab7ba84e...`).
  Creado con `git tag v0.3.0` + push (el job `release` del workflow publica el APK automáticamente).
## 16. v0.4.0 — Lector paginado, cola de descargas + notificación, kudos y marcadores

### Lector paginado (activable, no sustituye al scroll)
- Nuevo pref `Store.Prefs.paged` (persistido). Toggle "Scroll continuo / Paginado" en el panel de
  ajustes del lector y en Ajustes → Lector (por defecto).
- `util/ReaderPaging.kt` (funciones puras JVM, probadas): `htmlToLines(html)` convierte el HTML del
  capítulo en bloques (`Line`/`Segment`) conservando párrafos, encabezados, citas, listas, código,
  `hr` y énfasis (b/i/u/a); `packPages(lines, targetChars)` los empaqueta en páginas **sin partir
  párrafos** (presupuesto ≈ 2300 chars, escala con el tamaño de letra).
- `ReaderScreen`: en modo paginado se muestra un `HorizontalPager` (beyondViewportPageCount=1) con
  una página por elemento; cada página es un `Text` con `AnnotatedString` (estilos inline) usando la
  paleta del tema del lector. El swipe horizontal cambia de página; el vertical desplaza dentro de la
  página. Cabecera (obra + capítulo) solo en la página 1; pie "· X de Y ·".
- Progreso: el ratio de lectura se guarda igual que el scroll (`scrollRatio` 0..1) — en paginado se
  deriva de `currentPage/(pages-1)` y se restaura al abrir/cambiar de capítulo. La barra inferior
  muestra "cap X de Y · pág P de Z". Tap en el texto sigue alternando chrome/full-screen.
- Tests: `ReaderPagingTest` (5 tests): párrafos/estilos/separadores, párrafos vacíos, presupuesto sin
  partir líneas, página única, entrada vacía.

### Cola de descargas + notificación
- `data/DownloadQueueService.kt` (nuevo): foreground service con cola FIFO. `WorkDetailScreen` →
  "Descargar todo" enqueuea el trabajo con `enqueueIntent(context, workId, title, chapters)`
  (capítulos serializados a JSON en los extras del Intent). El servicio descarga capítulo a capítulo
  vía `Ao3Client.getChapter` (politely: serializado con delays), guarda con
  `store.addDownloadedChapter` y actualiza la notificación de progreso ("Capítulo X de Y", barra).
  Al terminar: notificación "Descarga completada" que **persiste** (`stopForeground(STOP_FOREGROUND_DETACH)`
  + `stopSelf()` — ¡importante: sin el stopSelf el servicio queda en foreground para siempre!).
- Estado en vivo: `companion object state: MutableStateFlow<QueueState>` (active/workId/title/done/
  total/completedAt) que las pantallas observan con `collectAsState()`.
- `WorkDetailScreen`: el botón "Descargar todo" muestra "X/Y" + barra mientras corre (y pide
  `POST_NOTIFICATIONS` en API 33+). Al completarse, snackbar "Descarga completada: N capítulos".
- `LibraryScreen`: banner con progreso en la pestaña Descargas mientras hay cola activa, y **refresh
  en vivo** de la lista (observa `queueState` — sin esto la pestaña no muestra los capítulos nuevos
  hasta re-entrar).
- Manifest: `POST_NOTIFICATIONS`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC` +
  `<service android:name=".data.DownloadQueueService" android:foregroundServiceType="dataSync">`.

### Kudos (invitado anónimo)
- AO3 no pide nombre/email para kudos: `POST /kudos` con `authenticity_token`,
  `kudo[commentable_id]`, `kudo[commentable_type]=Work`, `commit=Kudos ♥`. Verificado: el formulario
  real solo tiene esos campos; un POST a un work inexistente devuelve 404 (path de error).
- `Ao3Client.postKudos(workId)`: GET del work page (token + detección de "You have already left
  kudos"), POST, y parseo del resultado (éxito → null; ya dado → mensaje; errores → mensaje).
- UI: botón "Dar kudos" en el detalle (corazón), deshabilitado tras el envío ("Kudo enviado") y
  mientras procesa. Verificado en dispositivo con obra real (el kudo anónimo queda registrado).

### Marcadores (decisión del usuario: sin login)
- Los marcadores de AO3 **exigen cuenta** (`/bookmarks/new?work_id=X` → 302 a login para invitados).
  El usuario eligió NO implementar login: el botón "Marcar en AO3" abre la página de marcador en el
  navegador del sistema (`Intent.ACTION_VIEW` a `/bookmarks/new?work_id=X`). Verificado (abre el
  resolver de apps).
- Si algún día se quiere login: el formulario de AO3 es `POST /users/login` con `authenticity_token`,
  `user[login]`, `user[password]`, `user[remember_me]` (verificado); los marcadores se crean con
  `POST /bookmarks` (autenticado, necesita extraer los campos del form).

### Extras
- Bug fix: los "Lector (por defecto)" de Ajustes **no persistían** (cambiaban estado local sin
  guardar). Ahora cada control persiste al cambiar.
- Versión 0.4.0 (versionCode 4). Tests JVM 12/12 (3 comentarios + 4 parser + 5 paginación).

### Verificación en dispositivo (MIUI, Android 10)
- Paginado: lector → ajustes → "Paginado": "1/29 · 1/16", swipe horizontal → "2/16". ✓
- Cola: "Descargar todo" en obra con 4/29 capítulos publicados → notificación "Capítulo 2 de 4" →
  "Descarga completada" persistente → servicio detenido (dumpsys sin ServiceRecord) → Biblioteca →
  Descargas se actualiza sola ("4 capítulos · sin conexión"). ✓
- Kudos: botón → "Kudo enviado" (kudo real en obra ajena, como invitado). ✓
- Marcar: abre el navegador. ✓
- Nota: el work page de obras con "N/M" capítulos lista solo los N publicados — la cola descarga
  exactamente esos N (no es un bug).

### v0.4.1 (hotfix tras revisión)
- Servicio de cola: `onDestroy` resetea el estado si muere a mitad (evita banner/botón "activo" colgados);
  cola sincronizada (race entre hilo principal y corutina IO); notificación final cuenta éxitos
  ("N de M capítulos guardados" si hubo fallos); icono de notificación drawable vectorial (no mipmap).

---

## 17. Ronda v0.7.5: robustez de persistencia y red, pull-to-refresh y deuda técnica

### Robustez
1. **Store thread-safe + escritura atómica** (`data/Store.kt`): todos los métodos públicos
   sincronizan en un `lock` (main + servicio de descargas mutan el mismo JSON). El snapshot se
   captura en el caller thread (nunca un torn read) y un **single-writer "last-wins"** garantiza
   que el último persist es el que queda en disco (antes dos persists rápidos podían quedar en
   desorden). La escritura es **atómica**: temp file + rename, así un crash a mitad no corrompe
   `ao3_library.json`. `Store` ahora acepta un `File` (constructor `Context` se mantiene), lo que
   lo hace testeable en JVM.
2. **CookieJar thread-safe** (`Ao3Client.kt`): `InMemoryCookieJar` usa `ConcurrentHashMap`
   (seguro aunque `getConcurrent` dispare dos peticiones en paralelo).
3. **Cachés de tags acotadas** (`tagPages` 40, `canonicalTagCache` 200, `facetsCache` 50): nueva
   `BoundedMap` (LRU por acceso) en lugar de `ConcurrentHashMap` sin límite.
4. **429/Retry-After** (`Ao3Client.kt`): `fetch`/`post` detectan HTTP 429, leen `Retry-After` y
   esperan (cap 30 s) en vez de reintentar a ciegas.
5. **Serialización URL-safe** (`AppNav.kt` + `Models.kt`): `Route.serialize()` y
   `SearchFilters.serialize()` URL-encoden cada campo; una consulta con `\u0001`/`\u0002` (o
   cualquier carácter) ya no rompe el round-trip al rotar/navegar. Helpers `urlEncode`/`urlDecode`.

### Funcionalidad
6. **Pull-to-refresh en el detalle** (`WorkDetailScreen.kt`): `PullToRefreshBox` + nuevo
   `Ao3Client.refreshWork(id)` que salta cachés en memoria y disco para traer datos frescos
   (p.ej. capítulos nuevos) a demanda. La caché se mantiene para el acceso rápido a obras
   (re-seleccionar no re-parsea todo).
7. **Links del capítulo abren en el navegador** (`ReaderScreen.kt`): el WebView ya no traga los
   enlaces del texto; `shouldOverrideUrlLoading` los entrega al sistema con `ACTION_VIEW`.
8. **Buscar en el lector (modo scroll) arreglado** (`ReaderScreen.kt`): antes las flechas
   Anterior/Siguiente estaban muertas y el contador no avanzaba; ahora `findActive`/`findCount`
   guían la navegación por coincidencias vía `jsGoToMatch`.
9. **Export .txt espera al permiso** (`util/ChapterExporter.kt`): en API 23-29, si falta
   `WRITE_EXTERNAL_STORAGE`, se pide y la exportación real (y su confirmación) corre DESPUÉS de
   concederlo; si se deniega, avisa. Antes reportaba "Guardado" sin haber escrito nada.
10. **Avatares con caché en disco** (`util/AvatarImages.kt` + `Ao3App.kt`): `AvatarImages.init()`
    desde `Ao3App.onCreate`; bytes crudos por URL en `cacheDir/avatars` para no re-descargar en
    arranques en frío.

### Limpieza
11. **`rememberModalBottomSheetState` migrado** a `rememberBottomSheetState(initialValue =
    SheetValue.Hidden)` (WorkCard, SearchScreen, ReaderScreen) — se eliminan los 2 warnings de
    deprecación.
12. **Dependencia duplicada quitada** (`app/build.gradle.kts`): el `ui-tooling-preview`
    hardcodeado duplicaba el del catálogo. `material-icons-extended` SE MANTIENE (es necesario).

### Tests (JVM, ~60 verdes)
- **`StoreTest`** (nuevo, 8 tests): favoritos, historial (orden + progreso), descargas (merge +
  borrado), prefs, cola pendiente, round-trip a disco entre instancias y JSON corrupto.
- **`SearchFiltersSerializationTest`** (nuevo, 4 tests): round-trip con caracteres hostiles
  (`\u0001`, `\u0002`, comillas, `&`, `+`, `%`, acentos, emoji) y estabilidad de cache key.
- **`RouteSerializationTest`** (nuevo, 5 tests): round-trip de Search/Detail/Reader/Author con
  consultas y usernames hostiles.

> ✅ **Compilado y verificado el 17/08/2026**: SDK Android instalado en `/opt/android-sdk`
> (platform 37.0, build-tools 37.0.0, JDK 21), `local.properties` apunta a él. **67/67 tests
> JVM verdes** y `assembleDebug` + `assembleRelease` OK (R8). APK release firmado con la
> clave de debug (instalable): `releases/ao3-reader-v0.7.5.apk`.
> Para un release firmado con la clave real, alimentar `KEYSTORE_BASE64`/`KEYSTORE_PASSWORD`
> (como hace el CI) en el build.

---

## 18. Ronda v0.7.6: TTS, backup, feed de actualizaciones, escalado de Store y localización

Compilado y verificado el 17/08/2026. **75/75 tests JVM verdes** (se añadieron StoreTest +
Ao3FeedTest). APK release firmado con clave de debug: `releases/ao3-reader-v0.7.6.apk`.

### Funcionalidad
1. **Lectura en voz alta (TTS)** (`util/ReaderTts.kt` + `ReaderScreen.kt`): botón play/stop en la
   barra superior del lector, velocidad 0.5×–2× en el panel de ajustes (`prefs.ttsRate`),
   **auto-avance al siguiente capítulo** al terminar, y pausa al pasar la app a segundo plano.
2. **Copia de seguridad de la biblioteca** (`SettingsScreen.kt` + `Store.exportBackup`/
   `importBackup`): exporta/importa favoritos + historial + descargas + ajustes a un JSON
   (SAF), con diálogo de confirmación antes de restaurar (no reversible).
3. **Comprobar actualizaciones** (`WorkDetailScreen.kt` + `Ao3Client.getWorkFeed`): consulta el
   **Atom feed** de la obra (sin tocar el HTML) y avisa si hay capítulos nuevos o si estás al día,
   con la fecha de la última actualización.
4. **Timeout global de carga** (`Ao3Client`): cada petición lógica tiene deadline de 45 s
   (POST 30 s) sobre TODOS los reintentos + backoff, y el detalle de obra tiene botón **Cancelar**
   (carga en Job cancelable). El worst-case ya no es "varios minutos de spinner".

### Robustez / rendimiento
5. **Store con dos archivos** (`ao3_library.json` pequeño + `ao3_*_downloads.json` grande):
   el progreso de lectura (cada 3,5 s) ya no reescribe los MB de capítulos descargados. El
   archivo de descargas se deriva del nombre del raíz (cada instancia/test tiene el suyo).
   Migración automática de bibliotecas antiguas de un solo archivo.
6. **Carrera del single-writer arreglada**: un persist cancelado podía consumir el snapshot y
   dejar el archivo sin escribir. Ahora se lee el snapshot en el momento de escribir y solo se
   limpia si sigue siendo el más nuevo (last-wins garantizado).
7. **Doble recarga del WebView eliminada** (`ReaderScreen`): se guarda el último HTML cargado y
   solo se recarga cuando cambia de verdad (antes recargaba dos veces al abrir).

### Localización (parcial, coherente)
8. `res/values/strings.xml` + `res/values-en/strings.xml` con ~70 strings: pestañas inferiores,
   temas del lector, **Ajustes completo**, **Inicio**, **Biblioteca** y **WorkCard**.
   `BottomBarDestination`/`AppTab`/`ReaderTheme` ahora usan `@StringRes labelRes`. El lector,
   la búsqueda y el detalle siguen en español (siguiente paso).

### Tests
- `StoreTest` +6: descargas en su propio archivo, migración legacy, backup round-trip,
  import rechaza basura, persistencia de `ttsRate`.
- `Ao3FeedTest` +4: parsing del Atom feed (conteo de capítulos, fecha, malformados).

> La versión pasó de 0.7.5 → **0.7.6** (versionCode 39). APK **debug** verificado en
> `app/build/outputs/apk/debug/app-debug.apk` (22 MB, instalable). No se generó release
> (decidido en sesión); para la firma real, alimentar las env vars del keystore.

## Ronda 0.7.6b — Optimización de rendimiento (gama baja)

Enfocado en código más eficiente (sin recortar funciones ni animaciones).

### Lector
- **Paginación fuera del hilo principal**: `htmlToLines` (Jsoup) se ejecuta en
  `Dispatchers.Default` con overlay "Cargando capítulo…"; antes bloqueaba la UI
  al abrir cada capítulo en CPUs lentas (A53).
- **Caché de `packPagesToViewport`**: la medición de texto (búsqueda binaria con
  `TextMeasurer`) se memoiza por `(hash de líneas, tamaño, interlineado, serif,
  márgenes, ancho, alto)`. Rotar o recomponer ya no re-mide todo el capítulo.
- **WebView sin recargar al cambiar tema/tamaño**: el CSS usa variables CSS
  (`--bg`, `--fg`, `--font-size`…) y un helper JS `applyReaderPrefs()` los aplica
  en vivo. Antes cada toque en "A"/tema reconstruía y re-layouteaba el capítulo
  entero (~1 s de congelamiento en gama baja). Ahora solo recarga cuando cambia
  el contenido (capítulo/traducción).

### Memoria / listas
- **Avatares con downscale**: se decodifican con `inSampleSize` (máx. 256 px);
  antes un avatar 4K ocupaba ~33 MB en RAM. Se muestran a ≤84 dp.
- **Home lazy**: "Continuar leyendo" ahora vive en un `LazyColumn` (toda la
  pantalla es lazy); antes componía cada fila de historial al abrir.
- **WorkCard memoiza tags**: los grupos de tags y chips se calculan con
  `remember(work)`; antes se recomputaban en cada recomposición al hacer scroll.

### Verificación
- `compileDebugKotlin` OK, **75/75 tests JVM verdes**.
- APK debug v0.7.6 (versionCode 39) en `dist/ao3-reader-v0.7.6-debug.apk`
  (22 MB, instalable). Sin release.

## Ronda 0.7.7 — Fix de bugs reportados en 0.7.6

### 1. Progreso de lectura (barra % + capítulo off-by-one)
- **Causa raíz**: el guardado al salir dependía de un `readScrollRatio` asíncrono
  (evaluateJavascript) que podía fallar/races cuando el WebView se destruía → se
  perdía el % del capítulo y, al avanzar y salir rápido, quedaba el capítulo
  anterior (off-by-one, agravado por la precarga del siguiente).
- **Fix**: un scroll listener JS (`onScrollRatio`) reporta el ratio 0..1 en cada
  scroll al estado `currentRatio`; `saveProgressNow()` ahora guarda SÍNCRONO con
  ese valor (sin round-trip al WebView), así el guardado al salir siempre aterriza
  en el capítulo correcto con su % real. También arregla el orden de "Continuar
  leyendo" (el `at` se actualiza de forma fiable → la obra leída sube arriba).

### 2. Search bar del lector
- `android:windowSoftInputMode="adjustResize"` en el manifest: en modo inmersivo
  el teclado podía tapar/desplazar la barra de búsqueda (adjustPan la empujaba
  fuera). Ahora la ventana redimensiona y la búsqueda queda usable.
- El botón de búsqueda además ahora es alcanzable (ver top bar).

### 3. Top bar del lector saturada
- Rediseño: **Volver | Título | Buscar | TTS | Ajustes | ⋮** (Traducir + Tema
  claro/oscuro viven en el menú desplegable). Pasa de 6 botones a 4.

### 4. TTS no funcionaba
- **Causa**: los capítulos largos (>~4k chars) fallan/truncan en varios motores
  TTS → parecía muerto. Ahora el texto se divide en trozos ≤4000 chars (por
  límites de palabra) y se leen en secuencia.
- El parseo de texto (Jsoup) se movió fuera del hilo principal y se muestra un
  Toast si el dispositivo no tiene motor de voz.

### 5. Modo paginado (páginas medio vacías)
- Se eliminó la caché de paginación (key por `lines.hashCode()`), la única
  adición nueva a la paginación y sospechosa de devolver páginas incorrectas.
  El algoritmo de medición queda idéntico al de la versión que funcionaba.

### 6. Orden de "Continuar leyendo"
- Resuelto por el fix del guardado síncrono (el `at` se actualiza al salir), la
  obra seleccionada vuelve a subir al primer puesto.

### 7. Búsquedas
- Hygiene de corrutinas en `Ao3Client.getInternal`/`post`: ya no se traga la
  `CancellationException` (incl. el timeout del deadline) como error retryable,
  lo que podía cancelar corrutinas del caller y lanzar errores espurios.
- El round-trip de `SearchFilters.serialize/parse` ya estaba cubierto por tests
  y es correcto. Si la búsqueda principal sigue fallando, revisar AO3/Cloudflare
  (red).

### Verificación
- `compileDebugKotlin` OK, **75/75 tests JVM verdes**.
- APK **debug v0.7.7** (versionCode 40) en `dist/ao3-reader-v0.7.7-debug.apk`
  (22 MB, instalable). Sin release.

## Ronda 0.7.8/0.7.9 — Búsqueda rota: diagnóstico Cloudflare + UA

### Síntoma
- Búsqueda desde Inicio quedaba en **spinner infinito**; el navegador del
  teléfono iba bien pero la app no. No era regresión: v0.7.3/v0.7.4 funcionaban
  antes y dejaron de hacerlo → el entorno (AO3/Cloudflare) cambió.

### Diagnóstico (medido)
- **Cloudflare tarpit por fingerprint de OkHttp**: con el UA de la app (o uno
  de Chrome), ~1 de cada 5 requests se cuelga ~60s o muere con **HTTP 525**,
  mientras curl/OpenSSL y Chrome real pasan. El tarpit es a nivel **TLS
  fingerprint (JA3/JA4)**, no de headers ni protocolo.
- El UA propio `AO3-Lector/0.1…` además recibía slow-down (14-16s vs ~1s).
- Test de diagnóstico en CI (`SearchLiveTest`): 5 queries con HTTP/1.1 → 5/5
  OK pero lentas; con HTTP/2 → 1 de 5 falla con 525 tras 58s de stall.

### Fixes
- **v0.7.8**: UA de la app → UA real de Chrome (`BROWSER_UA`). No bastó (el
  tarpit es por fingerprint TLS, no UA).
- **v0.7.9**: forzar **HTTP/1.1** en OkHttp (`.protocols(listOf(Protocol.HTTP_1_1))`)
  — 5/5 completan pero sigue lento y el tarpit es probabilístico (~20-40%).

### Verificación
- CI verde en ambos; release firmado v0.7.8 (code 41) y v0.7.9 (code 42).

## Ronda 0.7.10 — Cronet: fingerprint de Chrome real

### Qué
- Nuevo `CronetBridge.kt`: interceptor OkHttp de red que ejecuta la petición a
  través de **Cronet** (la pila Chromium de Chrome). Cloudflare le da el mismo
  trato que a un navegador real (fingerprint TLS idéntico).
- Dependencia **`org.chromium.net:cronet-embedded:141.7340.3`** (catálogo +
  build.gradle). **No** `play-services-cronet` (trae `cronet-api` + `cronet-shared`,
  ambos con namespace `org.chromium.net`). Ojo: **cronet-embedded 141 también
  publica 5 AARs transitivos** (`httpengine-native-provider`, `cronet-common`,
  `cronet-api`, `cronet-shared`) **todos con el mismo namespace
  `org.chromium.net`** — y AGP 9 falla el manifest merger por defecto.
- **Fix documentado por JetBrains** (skill `kotlin-tooling-agp9-migration`):
  AGP 9 cambió el default de `android.uniquePackageNames` a `true` (en AGP 8
  era warning; en 9 es error duro). Se desactiva en `gradle.properties` con
  `android.uniquePackageNames=false` — el paquete duplicado es inofensivo en
  runtime (se funde en un solo APK).
- `abiFilters` = `arm64-v8a` + `armeabi-v7a` (cronet trae ~14MB de .so por
  ABI; los emuladores x86 no se usan en CI — solo se compila).
- `Ao3Client` recibe `context: Context?` opcional (los tests JVM lo omiten y
  caen al OkHttp normal); `AppContainer` pasa `applicationContext`.

### Detalles de implementación
- Engine construido con `CronetEngine.Builder(context).enableBrotli(true)`
  (la API 141 ya no tiene `CronetProvider.getInstalledProvider` ni
  `engine.getExecutor()` — se usa un `ExecutorService` propio). Si falla,
  `engine == null` → fallback a OkHttp puro.
- **OJO — application interceptor, NO network interceptor**: OkHttp 5 exige que
  los network interceptors llamen `chain.proceed()` exactamente una vez (si
  devuelves tu propia Response sin proceed, lanza
  `IllegalStateException: "network interceptor … must call proceed() exactly once"`,
  visto en producción). `addInterceptor` (application) sí puede cortocircuitar.
  Consecuencia: el `BridgeInterceptor` de OkHttp corre DESPUÉS, así que el
  bridge maneja el `CookieJar` manualmente (`loadForRequest` antes del request
  + `saveFromResponse` con los Set-Cookie finales y de redirects).
- **Headers filtrados** al reenviar a Cronet: `Accept-Encoding` (Cronet negocia
  y descomprime él mismo — evita doble descompresión), `Host`, `Connection`,
  `Content-Length`, `Transfer-Encoding`, `Cookie` (se agrega desde el jar).
- **Cookies de redirecciones**: Cronet internamente sigue redirects pero tira
  los `Set-Cookie` intermedios (clave en el login) → se capturan y se guardan
  en el jar. Los lookups de headers de `UrlResponseInfo` son case-insensitive
  (HTTP/1.1 pasa el casing del server).
- Upload de POST (login) vía `UploadDataProvider`; timeout global de 75s en el
  latch + cancel.

### Resultado
- **Cronet NO funcionó en el teléfono** (la búsqueda seguía colgada) y fue
  **descartado en v0.7.11** a favor de la estrategia WebView de CO3 (ver
  sección siguiente). El código de esta sección quedó como historia; el
  `CronetBridge.kt` fue eliminado.

---

## Ronda 0.7.11 — Búsqueda arreglada: fallback WebView (estrategia CO3)

### Qué
- **`WebViewFetcher.kt`** (nuevo): capa de red de respaldo que descarga páginas
  de AO3 a través del **WebView del sistema** (el mismo Chromium que Chrome)
  en lugar de OkHttp. Copia la estrategia probada de **CO3**
  (https://github.com/tbvns/CO3), un cliente AO3 que sí funciona.
- **Por qué**: Cloudflare tarpit al fingerprint TLS de OkHttp (medido:
  requests a AO3 que se cuelgan ~60s o mueren con HTTP 525, mientras
  curl/OpenSSL y Chrome pasan). El WebView ES Chromium → AO3 lo trata como
  navegador, y al ejecutar JS **resuelve los challenges de Cloudflare solos**
  (si hay captcha, se muestra al usuario para que lo resuelva).
- **`Ao3Client.fetch()`** reescrito:
  1. OkHttp con **readTimeout de 8s** (falla rápido ante el tarpit);
  2. si el error es de Cloudflare (códigos 403/525/418/520/522/503, timeout
     o página `_cf_chl_opt`/`challenge-platform` con HTTP 200) → **WebView**;
  3. reintentos posteriores usan OkHttp normal (páginas legítimamente lentas).
- **Cronet eliminado por completo**: `CronetBridge.kt` borrado, dependencia
  `cronet-embedded` y `abiFilters` fuera del build → el APK release vuelve de
  ~13,5 MB a ~2,2 MB.
- `WebViewFetcher` se registra en `AppContainer` vía
  `registerActivityLifecycleCallbacks` (rastrea la Activity actual); el WebView
  vive en un overlay 1x1 transparente sobre el decor view (no bloquea toques)
  y se hace visible solo mientras un captcha de Cloudflare requiere al usuario.

### Cómo funciona (flujo)
```
fetch(url)
  └─ OkHttp rápido (8s)
       ├─ OK y sin challenge → devuelve body
       ├─ challenge CF (_cf_chl_opt) → WebView.fetch(url)
       └─ error CF (403/525/418/520/522/503) o timeout → WebView.fetch(url)
             └─ WebView carga la URL (Chromium real)
                  ├─ JS detector: challenge? → muestra captcha al usuario
                  └─ success → extrae document.documentElement.outerHTML
```

### Notas de implementación
- El WebView usa su **User-Agent por defecto** (el de Chrome real) — no
  personalizar.
- `@JavascriptInterface` del puente queda cubierto por la regla proguard
  existente (`-keepclassmembers … @android.webkit.JavascriptInterface`).
- Los POST (login/kudos/comentarios) NO pasan por WebView (igual que CO3:
  durante CF mode esas funciones degradan).
- Timeout del fetch WebView: 90s (el captcha visible no tiene timeout — el
  usuario resuelve a su ritmo).

### Pendiente
- **Validar en el teléfono (release v0.7.11)**: la búsqueda debe completar,
  ahora sí, a través del WebView cuando OkHttp se cuelgue. Si aún fallara,
  logcat: buscar `WebViewFetcher` en acción y DNS/TCP de la app.

## Ronda 0.7.12 → 0.7.16 — El puente JS→Kotlin (canal console.log)

### Qué
- El canal `@JavascriptInterface` NO llegaba en release: R8 borraba la
  anotación y el WebView no exponía ningún método al JS → `onPageFinished`
  disparaba pero el HTML nunca volvía. Verificado en el dex del APK:
  `grep -c JavascriptInterface` = 0. Reglas proguard específicas
  (`-keepclasseswithmembers … @android.webkit.JavascriptInterface`) lo
  restauraron.
- Siguiente cambio: **canal `console.log`** (el equivalente Android-nativo del
  `window.ReactNativeWebView.postMessage` de CO3) — inmune a R8, sin
  anotaciones. Overlay del WebView a **pantalla completa INVISIBLE** (un
  WebView 1x1 puede negarse a ejecutar JS en MIUI).
- `getInternal()` reestructurado: el WebView corre con **timeout propio de
  120s FUERA del deadline global de 45s** (antes el challenge mataba el fetch
  justo cuando el WebView completaba).

### El bug que quedaba (v0.7.16, reportado por el usuario)
- El WebView SÍ devolvía el HTML completo (verificado en logcat:
  `HTML completo: 110000 chars` de la búsqueda) pero la UI se quedaba en
  spinner infinito.
- **Causa raíz**: `isCfChallenge()` buscaba `cdn-cgi/challenge-platform`
  como marcador de challenge — pero Cloudflare **inyecta ese script pasivo
  (`jsd/main.js`) en TODAS las páginas legítimas de AO3** (verificado:
  presente 1 vez en el HTML real de búsqueda descargado con urllib). El
  HTML bueno del WebView se descartaba como "challenge" → caía al retry
  loop de OkHttp (tarpit) → spinner infinito.
- **Fix (v0.7.17)**: `isCfChallenge()` ahora solo matchea challenges
  ACTIVOS: `_cf_chl_opt`, `challenges.cloudflare.com` y `turnstile`. El
  `DETECT_JS` del WebView usa el mismo criterio (añadido el iframe de
  `challenges.cloudflare.com`).
- Lección: nunca usar `challenge-platform`/`cdn-cgi/challenge-platform`
  como señal de bloqueo — es el detector pasivo que Cloudflare sirve en
  cada página.

## Ronda 0.7.18 — WebViewFetcher endurecido (spinner infinito definitivo)

### Qué pasaba (v0.7.17, reproducido de forma autónoma en el dispositivo)
- El WebView SÍ devolvía el HTML de la búsqueda (`HTML completo: 103733
  chars`) y el parseo ocurría (GC a los ~20s), pero la corrutina de búsqueda
  nunca terminaba: **spinner infinito durante 27+ minutos** y el hilo
  principal bloqueado (MIUI mostraba su overlay `retrievingView`, su versión
  del ANR).

### Causas raíz identificadas (estáticas + dumpsys)
1. **Timeout dependiente del hilo principal**: `withTimeoutOrNull` sobre
   `Dispatchers.Main` no puede dispararse si Main está ocupado → el fetch
   del WebView (y el gate global que lo envuelve) se quedaba bloqueado
   para SIEMPRE, colgando todas las peticiones posteriores.
2. **WebView compartido entre requests**: el WebView long-lived seguía
   ejecutando el JS de la página anterior; inyecciones retrasadas de
   `DETECT_JS` podían contaminar el `chunkBuffer` del request siguiente y
   el overlay podía quedar visible indefinidamente.
3. **Modo challenge sin salida**: si el challenge de Cloudflare no se
   auto-resolvía, el deferred nunca se completaba (solo lo cerraba el
   timeout… que a su vez dependía de Main).

### Fixes aplicados
1. **WebView FRESCO por fetch**: se crea, carga, y se destruye (`teardown`:
   removeView del overlay) al terminar. Cero estado compartido entre
   requests, cero inyecciones viejas.
2. **Timeout independiente de Main**: `fetch()` hace el `await` con
   `withContext(Dispatchers.Default)`, así el timeout dispara aunque Main
   esté ocupado. Además `fetch()` NUNCA lanza: devuelve null.
3. **Challenge acotado a 25s**: si el challenge no se auto-resuelve en
   25s, el fetch falla limpio (`settle(null)`) en vez de bloquear la app.
4. **Overlay siempre retirado**: `teardown()` lo quita del decorView tras
   cada fetch (visible o no).
5. **Logs de diagnóstico** en `WebViewFetcher` (fetch/enqueue/processNext/
   settle/challenge/chunks) y en `Ao3Client.getInternal` (OkHttp rápido
   OK/falló, WebView OK X chars, cae al retry loop) y `searchFresh` (HTML
   X chars, parseó N obras) y `SearchScreen.fetchFirst` (OK/falló en Xms).

### Estado
- v0.7.18 pusheado a GitHub; la CI compila el release firmado.

## Ronda 0.7.19 — Causa raíz REAL del spinner: scrollToItem colgado

### Qué pasó (v0.7.18 instalado, reproducido con logs nuevos)
- La búsqueda COMPLETÓ la red: `searchFresh: HTML 96567 chars` (cache de
  disco) → `parseó 20 obras` en ~2s. Pero la UI seguía con spinner y la
  corrutina nunca llegaba al `finally` (ni un solo log de SearchScreen).

### Causa raíz (verificada en el dex + lógica de Compose)
- En `fetchFirst()` el único punto suspendible entre el retorno de
  `search()` y el log final es `listState.scrollToItem(0)`. Y se llama
  CON `loading = true` todavía: la rama `loading ->` muestra el spinner y
  el `LazyColumn` NO está compuesto. `scrollToItem` sobre un
  `LazyListState` desacoplado **se suspende para siempre** (espera una
  confirmación de layout que nunca llega) → `finally { loading = false }`
  jamás se ejecuta → spinner infinito. Es el clásico pitfall de Compose.
- Por eso antes “funcionaba”: el reset de scroll (`scrollToItem(0)`) se
  añadió en una ronda reciente, coincidiendo con la rotura de la búsqueda.

### Fix
- `fetchFirst()`: primero `loading = false` (en `finally`), y el scroll se
  hace DESPUÉS con `withTimeoutOrNull(3s)` como red de seguridad — un
  scroll colgado ya no puede bloquear la corrutina.
- Lo mismo en el `LaunchedEffect(Unit)` de restauración de scroll
  (también acotado a 3s).

### Estado — ✅ VERIFICADO EN EL DISPOSITIVO (18:20, 17 ago 2026)
- v0.7.19 instalado (release firmado de CI) y **la búsqueda funciona de
  punta a punta**:
  - Búsqueda en vivo "sherlock": `OkHttp rápido OK (106302 chars)` →
    `parseó 20 obras` → `fetchFirst OK: 20 obras en 2369ms` →
    `fetchFirst terminó tras 2370ms`. La UI muestra los resultados
    (cards con título/autor/tags/stats).
  - Búsqueda desde caché "naruto": instantánea, 20 obras.
  - El camino OkHttp rápido funcionó en vivo (Cloudflare no tarpiteó en
    esa sesión); el fallback WebView (WebView fresco por fetch, timeout
    independiente de Main, challenge acotado a 25s) queda listo para
    cuando Cloudflare bloquee OkHttp.
- Pendiente menor: validar manualmente "Cargar más" (paginación) — los
  taps ciegos caen en la zona de gestos del sistema (el botón está al
  borde inferior), no es un bug del producto.

## Ronda v0.7.20 — rediseño UX del lector

### Objetivo
Reducir la carga visual del lector y garantizar que el texto nunca quede oculto
por las barras de controles.

### Cambios
- El área de lectura reserva dinámicamente la altura real del top bar y del
  bottom bar mediante medición Compose; esto se aplica tanto al WebView como al
  modo paginado.
- El paginado mide ahora el viewport útil, no la pantalla completa detrás de
  los overlays. Buscar, traducir y mostrar/ocultar controles ya no deberían
  tapar texto ni alterar el área de lectura de forma inesperada.
- El top bar deja visibles el contexto de la obra, búsqueda y menú. TTS y
  ajustes pasan al menú progresivo junto con traducción y tema.
- El indicador inferior muestra capítulo, página cuando corresponde y
  porcentaje aproximado de lectura, además de la barra visual.
- Los ajustes del lector usan un borrador coherente: todos los cambios se
  confirman con **Aplicar** o se descartan con **Cancelar**.
- Se eliminó el `WebviewFetcher.kt` antiguo que había quedado junto al nuevo
  `WebViewFetcher.kt` tras la migración a v0.7.19.

### Verificación
- `compileDebugKotlin` OK.
- 75 tests JVM no-live OK.
- `assembleDebug` OK.
- APK debug: `dist/ao3-reader-v0.7.20-debug.apk` (22 MB).
- No se generó release.

## Ronda v0.7.21 — revisión UI/UX integral

### Objetivo
Mejorar la jerarquía de acciones, reducir ruido visual y hacer más comprensibles
los estados offline, carga, error y eliminación sin cambiar la arquitectura de red.

### Cambios
- Inicio: aviso offline visible, búsqueda con accesibilidad explícita y acción de
  quitar de "Continuar leyendo" con Snackbar + **Deshacer**.
- Biblioteca: confirmación antes de borrar todo el historial o una descarga completa,
  y resumen visible de obras/capítulos disponibles sin conexión.
- Búsqueda: skeleton de resultados en vez de un spinner vacío, mensajes de error
  orientados al usuario y resumen de filtros activos dentro de la hoja avanzada.
- Tarjetas de obras: máximo de tres tags visibles antes de "+N más" para facilitar
  el escaneo en pantallas pequeñas.
- Detalle: "Leer/Continuar" pasa a ser la acción primaria a ancho completo; guardar
  sin conexión queda como acción secundaria. Las acciones de cada capítulo se
  agrupan en un menú contextual para evitar una fila saturada.
- Ajustes: los datos de comentarios ahora tienen botón de guardado explícito y una
  explicación de privacidad.
- Lector: el estado de TTS se muestra en la barra inferior con acción directa para
  detenerlo; se conserva el rediseño de insets y controles de v0.7.20.
- La búsqueda y el inicio comunican cuando no hay conexión y qué tipo de datos
  pueden mostrar desde caché.

### Verificación
- `compileDebugKotlin` OK.
- `testDebugUnitTest` OK: 76 tests, 0 fallos.
- Se generó únicamente APK debug v0.7.21; no se generó release.

## Ronda v0.7.22 — descargas, navegación offline, TTS y búsqueda del lector

### Descargas
- La cola foreground ahora avanza `done` únicamente después de guardar un capítulo
  correctamente; un timeout o falta de red pausa la cola en el capítulo fallido y no
  fabrica progreso.
- Se añadieron acciones **Detener** y **Reanudar** para la descarga completa desde
  Detalle y Biblioteca. La cola conserva los capítulos restantes en `pending`.
- Las descargas individuales de capítulos pueden cancelarse directamente desde la
  fila del capítulo en Detalle.
- El evento de "Descarga completada" se consume una sola vez en la UI; la notificación
  final sigue siendo la confirmación persistente del sistema.
- Si solo hay una descarga parcial, Detalle ofrece "Guardar restantes" en lugar de
  bloquearse en el estado "Descargado".

### Lector y capítulos
- El lector obtiene la lista completa de capítulos de la obra y superpone los cuerpos
  descargados localmente. Descargar 1–3 ya no convierte una obra de 30 capítulos en
  `Cap. 1/3`; el capítulo 4 puede abrirse y cargarse online.
- Offline conserva el fallback limitado a los capítulos realmente guardados.
- TTS lee la versión traducida cuando está activa, permite pausar/reanudar el fragmento
  actual sin reiniciar todo el capítulo y expone resaltado de la palabra/frase actual
  cuando el motor Android proporciona rangos de voz.
- La búsqueda del WebView se reescribió sin offsets mutables: soporta consultas de
  varias letras y múltiples coincidencias sin corromper el contenido.

### Verificación
- `compileDebugKotlin` OK.
- `testDebugUnitTest` OK.
- Versión debug de trabajo: `0.7.22` (versionCode 55).
- No se generó release.

## Ronda v0.7.22b — resaltado TTS, restauración de progreso, búsqueda y paginado

### Resaltado TTS estable
- El resaltado dejaba de saltar: ahora solo hace scroll cuando la palabra leída
  sale del viewport (margen superior/inferior), y el desplazamiento es instantáneo
  (`behavior auto`) en vez de animado. Antes `scrollIntoView({behavior:'smooth'})`
  se disparaba por cada palabra y el viewport rebotaba arriba/abajo constantemente.

### Restauración de progreso al volver a un capítulo
- Al navegar a un capítulo, `goToChapter` ahora restaura el % guardado de ESE
  capítulo (antes lo ponía a 0) y la restauración espera a que el layout del
  WebView se asiente (postDelayed 80ms) para que `scrollHeight` sea el real.

### Búsqueda del lector (scroll) reescrita
- `jsFindInPage` ahora borra los `mark` anteriores al inicio (búsquedas repetidas
  ya no encuentran coincidencias fantasma sobre un DOM ya marcado) y reconstruye
  cada nodo de texto una sola vez con un fragmento de texto+marks, sin `splitText`
  (que corrompía el texto con 2+ coincidencias en un mismo nodo).
- La búsqueda se ejecuta como una única llamada atómica y con debounce de 150ms
  para no re-buscar en cada tecla y evitar carreras entre llamadas async.

### Modo paginado no regresa a scroll
- El cuerpo del lector ahora decide por `paged`: si está activo, SIEMPRE muestra
  el pager (con overlay de carga mientras pagina), nunca cae al WebView aunque
  `lines` sea null o vacío.

### Verificación
- `compileDebugKotlin` OK · `testDebugUnitTest` OK (76 tests, 0 fallos).
- APK debug v0.7.22 (versionCode 55): `dist/ao3-reader-v0.7.22-debug.apk`.
- No se generó release.

## Ronda v0.7.22c — fixes de raíz tras revisión del código (TTS, %, búsqueda, paginado)

Revisión a fondo del código de la ronda anterior: los 4 síntomas persistían porque
los fixes eran parciales. Esta ronda corrige las CAUSAS RAÍZ.

### 1. Resaltado TTS saltaba arriba/abajo — CAUSA RAÍZ
- Antes `jsHighlightTtsWord` resaltaba la PRIMERA ocurrencia de la palabra en todo
  el documento: con palabras comunes ("de", "y", "el"…) saltaba al inicio del
  capítulo y volvía. Además envolvía cada palabra en un `<mark>`, moviendo el
  layout en cada callback.
- Ahora usa la CSS Custom Highlight API (un overlay de Ranges: el DOM no cambia,
  el layout no se mueve) y prefiere la ocurrencia en/después de la última posición
  leída (TTS lee en orden), con fallback a la ocurrencia más cercana al centro del
  viewport. El scroll solo ocurre si la palabra sale de la banda visible.

### 2. Progreso guardado pero al volver al capítulo caía a 0% — CAUSA RAÍZ
- El lector cargaba 3 documentos: placeholder → página intermedia con solo el
  título → capítulo real. El `onPageFinished` de la página intermedia consumía
  `pendingScroll` cuando `content != null` (obras descargadas), restauraba sobre un
  documento vacío, y el capítulo real ya no restauraba.
- Ahora `onPageFinished` solo notifica al lector cuando el documento cargado es el
  CONTENIDO actual (`loadedContentKey == currentContentKey`): las cargas
  placeholder/intermedias ya no pueden consumir la restauración.

### 3. Búsqueda del lector (2 letras máx) — CAUSA RAÍZ
- Modificar el DOM con `<mark>` corrompía los offsets al repetir búsquedas.
- Ahora los matches son Ranges pintados con la CSS Custom Highlight API (el texto
  del documento queda intacto → imposible corromper offsets para cualquier
  longitud de consulta), con fallback a `<mark>` idempotente si el motor no
  soporta la API. Añadido resaltado del match activo (`ao3findcurrent`).

### 4. Modo paginado volvía a scroll — CAUSA RAÍZ
- El switch a paginado dependía de un callback JS asíncrono (`applyPrefs`):
  si el callback se perdía/retrasaba, `paged` nunca se activaba y el lector se
  quedaba en scroll. Ahora `applyPrefs` aplica el cambio INMEDIATAMENTE y captura
  la posición por separado (best-effort).
- `htmlToLines` colapsaba capítulos envueltos en `<div>`/`<section>` en una sola
  línea gigante. Ahora recorre contenedores de forma recursiva para paginar
  párrafo a párrafo.
- El parseo de líneas tiene try/catch: un capítulo malformado ya no deja el lector
  en blanco para siempre.

### Verificación
- `compileDebugKotlin` OK · `testDebugUnitTest` OK (76 tests, 0 fallos) ·
  `assembleDebug` OK.
- APK debug v0.7.22 (versionCode 55): `dist/ao3-reader-v0.7.22-debug.apk`
  (SHA-256 `25136ed5d2d4a4a3666e90c49188ca91138664ef2ce6c98a002333a86d5427d0`).
- No se generó release.

## Ronda v0.7.23 — auditoría multiagente: bugs confirmados, endurecimiento y CI

Auditoría exhaustiva del código (6 lentes de búsqueda + verificación adversarial
de cada hallazgo crítico, luego una SEGUNDA revisión adversarial sobre los
propios fixes). Esta ronda corrige 8 bugs confirmados línea a línea, endurece
los que la revisión detectó como incompletos y arregla el pipeline de releases.

### 1. Foreground service: crash potencial al encolar justo tras terminar
- `foregroundStarted` nunca volvía a `false`: al terminar la cola el `finally`
  hacía `stopForeground(DETACH)+stopSelf()` sin resetearlo. Un ACTION_DOWNLOAD
  entregado a la instancia aún viva saltaba el early-return de
  `ensureForeground()` sin llamar `startForeground()` → en API 26+ el sistema
  mata la app (`ForegroundServiceDidNotTimeOutException`).
- Ahora el flag se resetea ANTES de publicar `processing = false` (orden
  corregido por la revisión: cualquier arranque nuevo que vea la cola libre
  también ve que debe llamar `startForeground`), ambos flags son `@Volatile`
  (escritos desde IO, leídos desde main) y el `stopSelf()` final es condicional
  (`if (!processing)`) para no matar una cola recién arrancada.

### 2. Búsqueda dentro del capítulo muerta en modo scroll
- El guard de `jsGoToMatch` usaba la variable JS inexistente `index` (solo
  `$index` estaba interpolado); lanzaba `ReferenceError`, el catch vacío lo
  silenciaba y Anterior/Siguiente solo movían el contador sin scrollear.
- Ahora `$index` está interpolado también en el guard.

### 3. CookieJar pisaba las cookies del host en cada respuesta
- `cookies[host] = lista` reemplazaba en bloque: cualquier respuesta con un
  Set-Cookie (Cloudflare rota `__cf_bm` constantemente; cada salto de
  redirección entrega uno) borraba `view_adult` etc., re-disparando el age gate
  y challenges repetidas.
- Ahora fusiona por `(name, path)` vía `ConcurrentHashMap.compute`: una cookie
  nueva sólo ocupa su slot, un Set-Cookie expirado (Max-Age=0) BORRA su slot,
  las expiradas almacenadas se purgan también al leer (`expiresAt > now &&
  matches(url)`), y una respuesta sin cookies nunca limpia el jar. La función
  pura `merge` es `internal` para tests.

### 4. Cancelar durante el guardado resucitaba el trabajo cancelado
- El guard `cancelRequested` sólo existía arriba del bucle: si ACTION_CANCEL
  corría mientras el worker guardaba, éste reinsertaba el resto como pending.
- Ahora la persistencia del resto está guardada por `!cancelRequested`, con
  rollback post-escritura (re-chequeo + removePendingJob) que cierra la ventana
  TOCTOU de la bandera volátil, tanto en el camino de éxito como en el de error.

### 5. WebViewFetcher entregaba HTML truncado como válido
- Los chunks fuera de orden (chunk perdido del canal console.log) se ignoraban
  silenciosamente y `done` settleaba el buffer parcial como página completa.
- Ahora un gap falla explícito (`settle(null)`), así el reintento del caller
  recarga la URL entera.

### 6. WebView huérfano podía contaminar la transferencia siguiente (pre-existente, agravado por #5)
- `teardown()` sólo descolgaba vistas: sin `stopLoading()/destroy()`. Tras un
  aborto, el WebView viejo seguía vivo y sus chunks tardíos caían en la
  PETICIÓN SIGUIENTE (un `chunk:0` huérfano coincidía con el buffer vacío
  nuevo; un `done` huérfano completaba el request nuevo con el HTML del
  anterior, que quedaba cacheado 7 días bajo la URL equivocada).
- Ahora cada Request lleva su WebView, `handleConsole` descarta mensajes cuya
  fuente no es el request en vuelo, `onPageFinished` no re-inyecta el detector
  en WebViews huérfanas, `cancelCurrent()` sólo actúa si SU request sigue en
  vuelo (mismo guard que ya tenía el timer del challenge), y teardown hace
  `stopLoading()+destroy()`.

### 7. Store: el fichero de descargas (MB) se parseaba en main thread en cada arranque
- `Store(context)` → inicializador de campo `loadDownloads()` corría dentro de
  `Application.onCreate`: cada inicio pagaba readText+JSONObject de megabytes.
- Ahora carga diferida: `ensureDownloadsLocked()` (bajo lock, idempotente) en
  TODOS los accesos (downloads/download/saveDownload/removeDownload/export/
  importBackup/migración legacy) + calentamiento en `Dispatchers.IO` justo tras
  construir. La migración legacy sigue siendo síncrona (evento único, y así el
  test de migración queda determinista). `importBackup` fuerza la carga antes
  de persistir: restaurar sólo librería ya no puede pisar las descargas reales
  con el placeholder vacío.

### 8. AuthorScreen: la paginación alcanzada se perdía al volver de una obra
- `worksPage` era `remember` plano mientras `listState` sí era saveable: al
  volver, el scroll se restauraba sobre la lista recortada a página 1 y el
  camino de resurrección (refill de páginas) nunca se activaba.
- Ahora `rememberSaveable`; el snapshot de primera composición captura la
  página real y el refill+scroll funcionan como diseñados.

### Endurecimiento adicional de la revisión adversarial
- Cola: al completar una obra se reconcilia `removePendingJob(workId)` — una
  entrada pendiente residual (p.ej. cancel corriendo el último guardado) ya no
  re-encola toda la descarga en cada arranque; y si el cancel llega tras el
  último capítulo, no se publica "Descarga completada".

### Cambio revertido por la revisión (lección)
- Se intentó hacer `currentIndex` del lector `rememberSaveable` (conservar el
  capítulo al rotar). Las ranuras de navegación usan la ruta serializada como
  clave y `removeState` no se llama nunca: re-abrir la MISMA ruta
  Reader(obra, cap) restauraba el capítulo último leído en vez del pedido
  (el tap explícito se ignoraba en silencio). Revertido a `remember` plano;
  el fix correcto exige identidad por-push en las claves de nav (pendiente).

### Documentado, no corregido a propósito
- Modo paginado: si se salta a un capítulo que requiere red y la carga demora,
  el efecto de paginación intermedio puede consumir `pendingScroll` sobre las
  páginas del capítulo saliente y aterrizar en página 0 al llegar el contenido
  real (sólo red lenta + salto de capítulo; con descarga o caché el solape se
  corresponde y la posición se restaura). Corregirlo exige etiquetar
  `pendingScroll` con su capítulo destino; se deja anotado para no tocar a
  ciegas la parte más delicada del lector.

### CI / releases
- build.yml: paso "Guard tag matches versionName" (falla el CI si un tag `v*`
  no coincide con versionName); mapping.txt de R8 ahora se sube como artefacto
  y se adjunta al GitHub Release (antes se perdía con el runner: crashes de
  builds firmadas indescifrables).
- `versionName` 0.7.22 → **0.7.23**, `versionCode` 55 → 56 (la ronda ya iba
  por 0.7.22c sin bump).

### Tests nuevos (103 total, eran 95)
- DiskCache: `getStale` devuelve el cuerpo vencido (vía única del modo offline)
  y falla en claves desconocidas.
- CookieJarMergeTest: fusión conserva el resto del jar, expirada borra slot,
  expiradas almacenadas se purgan, mismo nombre/path distinto son slots
  distintos, última duplicada gana; pin de `/tags/{name}/works` con `%20`
  (nunca `+`, que da 404).

### Verificación
- `compileDebugKotlin` OK · `testDebugUnitTest` OK (103 tests, 0 fallos) ·
  `assembleDebug` OK.
- Dos rondas de revisión adversarial sobre los propios cambios (10 agentes);
  2 hallazgos serios confirmados y corregidos (#6 arriba y la reversión de
  currentIndex), 1 refutado con traza completa.
- No se generó release.

## Ronda v0.7.26 — paginado arreglado, traducción Google+IA, export .txt completo, rendimiento y UI "Terracota & Serif"

Trabajo hecho en `/home/spin/Documentos/AO3_extracted/test/AO3` (repo git
propio, baseline `v0.7.25-baseline`; copia ya eliminada): un commit por bloque,
revert selectivo.

### 1. Modo paginado (el bug de "activarlo no hace nada")
- **Causa raíz**: `packPagesToViewport` corría EN COMPOSICIÓN (main thread) con una
  búsqueda binaria que media sublistas desde media obra: en un capítulo largo eran
  cientos de layout passes gigantes seguidos → congelaba el hilo de UI segundos o
  minutos → tocaba "Aplicar" y la pantalla quedaba idéntica (paginado nunca llegaba
  a renderizar). El código era idéntico desde 0.7.23; nunca se re-verificó en
  dispositivo tras el rediseño de insets de 0.7.20.
- **Fix**: (a) packing en `Dispatchers.Default` dentro de un `LaunchedEffect` (fallback
  a main si el TextMeasurer se negara; overlay de carga lo cubre); (b) techo de
  líneas por página (`2*heightPx/lineHeightPx+8`) — cada `fits()` mide ~una página en
  vez de media obra, RESULTADO idéntico; (c) guard de páginas vacías en
  `PagedReaderBody` (crash latente `pages[0]` con lista vacía); (d) `pendingScroll`
  etiquetado con capítulo destino (bug documentado en 0.7.23).
- Log de diagnóstico: `adb logcat -s ReaderPaged` muestra "pack: N páginas en X ms".

### 2. Traducción: Google arreglado + proveedor IA (OpenAI-compatible)
- **El "error de HTTP"**: el endpoint gtx recibía el UA `AO3-Lector/...okhttp` →
  Google lo trata como bot (403/429). Ahora UA/Accept de navegador (misma lección
  que Ao3Client/Cloudflare), 429 honra `Retry-After`, un 200 con HTML de
  consentimiento no revienta el parseo, y los errores son accionables ("...cambia a
  traducción con IA en Ajustes → Traducción").
- **IA**: `POST {baseUrl}/chat/completions` (OpenAI/OpenRouter/Groq/Ollama...),
  prompt que preserva los bloques, 2 reintentos (4xx de config no reintenta),
  errores con el mensaje real de la API. Caché con tag `proveedor|modelo@host`
  (cambiar proveedor no mezcla resultados).
- Config: `Store.Prefs` `translationProvider/aiBaseUrl/aiApiKey/aiModel`;
  Ajustes → Traducción (selector Google/IA, key oculta con toggle, Probar
  conexión); la hoja de traducción del lector tiene selector de proveedor y aviso
  si falta config. Tests: parseOpenAi, aiErrorFromBody, error accionable.

### 3. Export de obra completa a un solo .txt
- `ChapterExporter.rememberWorkExporter`: un .txt con cabecera (título, autor,
  fandoms, URL, fecha), índice y todos los capítulos; HTML→texto en
  Dispatchers.Default con progreso; `writeOut` unifica MediaStore/legacy (legacy ya
  no pisa archivos). Detalle: botón ⋮ junto a "Guardar sin conexión" → "Exportar
  obra completa (.txt)" (baja los capítulos que falten; si la red falla, aborta
  indicando el capítulo — nunca un .txt a medias). Biblioteca → Descargas: export
  por obra ya descargada, sin red.

### 4. Rendimiento
- `contentKey` del lector ya no concatena el capítulo por recomposición (hash);
  el ratio de scroll (1 evento JS/frame) se lee en subcomposables → el scroll
  recompone solo barra+etiqueta, no toda la pantalla.
- Comentarios del detalle: Jsoup con `remember` (antes re-parseaba por
  recomposición); `historyEntry(id)` O(1).
- `Store.persist`: serialización JSON en el writer (IO) con flag dirty; sección
  NonCancellable + snapshot bajo writeMutex — CIERRA la carrera
  writer-cancelado-entre-token-y-escritura (flake visto en StoreTest; 4 corridas
  seguidas de 113 tests verdes).
- Cola de descargas: `QueueCompletionEffect`/`DownloadActionsRow`/`QueueEventsEffect`
  colectan el estado en scopes propios; un tick por capítulo ya no recompone la
  pantalla de 1250 líneas ni el Scaffold de Biblioteca.
- Colores del lector precalculados (parseColor por frame fuera); key en el sheet
  de capítulos.

### 5. UI "Terracota & Serif" (commit `aa956bc`, revert limpio)
- Primary terracota #B03A2E/#FFB4A5 (el azul queda como semántico `info`).
- Serif del sistema en display/headline/titleLarge/titleMedium (títulos de obra y
  cabeceras; peso cero). Body/labels sans.
- Sin tints translúcidos de superficie: banners, chips, secciones y estados vacíos
  con tokens sólidos; TagChip TINTED = blend sólido 18%; ratings/warnings con
  escala sólida fija (ratingSolidColors/warningSolidColors/TagChipSolid).
- Splash/launcher al fondo cálido #1A1B18. `UI.txt` actualizado al inicio.

### Verificación y estado
- 113 tests JVM verdes (4 corridas); `assembleDebug` OK.
- APK debug: `dist/ao3-reader-v0.7.26-debug.apk` (sha256 980b0b11…).
- **Pendiente en dispositivo** (se desconectó el USB al terminar el build):
  activar Paginado en una obra larga (debe paginar al instante, "Cap. X · Pág 1/N"),
  traducir con Google (y con IA si hay key), exportar una obra a .txt desde
  Detalle/Biblioteca, y mirar la nueva UI (terracota + serif).
- El repo git activo para releases (`/home/spin/Documentos/AO3`, remote
  dusk0382/aotest) va POR DELANTE (v0.7.26 con otros fixes): portear estos cambios
  antes del próximo tag o resuelve diferencias a mano. *(Resuelto: los dos
  repos se fusionaron en uno solo el 2026-10-06.)*

## Ronda v0.7.28 — paginado: la verdadera causa del "no hace nada" + páginas llenas

- **Causa real del "activar paginado no hace nada"** (debug en vivo con logcat en
  el A55): el chip Paginado/Scroll de la hoja del lector SOLO actualizaba el
  borrador; el modo se aplicaba al pulsar "Aplicar", que queda debajo del fold de
  una hoja muy larga. El motor siempre estuvo bien: verificado en vivo
  (`ReaderPaged: pack: 34 páginas en 416 ms` justo al pulsar Aplicar). Fix UX: los
  chips de modo aplican AL INSTANTE (los demás ajustes siguen con Aplicar/Cancelar;
  un Cancelar posterior no deshace un cambio de modo ya aplicado).
- **Páginas que aprovechan toda la pantalla**: los bloques se parten en FILAS
  VISUALES medidas (`blockToRows`, cortes con `sliceSegments` conservando
  estilos) y el pack binario llena hasta la última línea que cabe; el párrafo
  continúa en la página siguiente (`Line.paragraphStart/End` controlan el join
  "\n" vs "\n\n", las comillas de cita y la viñeta de lista). Verificado en
  dispositivo: una página corta a media frase y continúa en la siguiente, sin
  huecos por límites de párrafo.
- **Zonas de toque 25/50/25**: solo los cuartos laterales cambian de página; la
  banda central (más ancha) solo alterna controles. Al ocultar/mostrar barras el
  lector re-empaqueta conservando la posición (28↔23 páginas según altura útil).
- **Notas de instalación**: el v0.7.27 del teléfono era el artefacto DEBUG de CI
  (firma del runner; cambió entre imágenes de runner) → no admitía update del
  release ni del debug nuevo. Datos preservados con `run-as` (backup de
  `files/ao3_library.json` → desinstalar → instalar v0.7.28 → restaurar).
- La UI azul en el teléfono era Material You (`dynamicColor` activado por el
  usuario), no un build viejo.

## Ronda v0.7.32 — revisión de diseño con la skill `android-design` (Material 3 Expressive)

Revisión visual real en dispositivo (`M2006C3LG`, Android 10 / MIUI 12, 720×1600
@320 dpi), temas claro y oscuro, fuente al 200 % y horizontal. Los hallazgos se
corrigieron en el código y se volvieron a medir con captura de pantalla + lectura
de luminancia por píxel (el modelo visual se equivoca con textos de 11-12 sp).

- **Tema en caliente (P0)**: cambiar de tema en Ajustes dejaba textos con los
  colores del esquema anterior — los estados vacíos quedaban blancos sobre
  blanco hasta reiniciar el proceso. Causa: los `CompositionLocal` de
  `MaterialTheme` son `static`, así que los composables que Compose **salta**
  conservan lecturas viejas. `key(themeMode, dynamicColor)` no bastó: ahora
  `MainActivity` **recrea la actividad** al cambiar de tema o de colores
  dinámicos (`reloadTheme()`), que es lo único fiable.
- **Barra inferior**: icono + etiqueta en una sola línea truncaban «Biblioteca».
  Se probó icono encima de la etiqueta, pero en este ROM las etiquetas pintadas
  **fuera** del `Surface` de la píldora se rasterizaban casi transparentes tras
  cambiar de pestaña (bug de render, se arreglaba rotando la pantalla). Se quedó
  la estructura original —`Box(weight)` → `Surface` (píldora) → `Row`— con
  paddings más ajustados (10 dp / 4 dp) y `labelMedium`, y la barra pasó a
  `heightIn(min = 72.dp)` con etiqueta a 2 líneas para no truncar al 200 %.
  Añadido `selectable` + `Role.Tab` + `selectableGroup` (TalkBack anunciaba los
  tres destinos igual, sin estado).
- **Selector de Biblioteca**: de icono+texto en 1/3 del ancho (dejaba
  «Descar…») a píldoras de solo texto dimensionadas por su contenido, con
  `horizontalScroll` y semántica de tab.
- **Estado vacío compacto**: la acción pasa **debajo** del texto (antes el botón
  se quedaba con 1.5× el ancho de la descripción y al 200 % el texto se partía
  letra por letra).
- **Ajustes → Traducción**: «Probar» y «Guardar» comparten `weight(1f)` y
  etiquetas cortas; antes eran 280×96 y 161×80 en la misma fila.
- **Home**: «Continuar leyendo» sube por delante de los accesos rápidos (era lo
  último, con cuatro píldoras `primaryContainer` idénticas compitiendo arriba);
  los atajos pasan a `surfaceContainerHigh` (superficie neutra) para que el
  acento quede para lo seleccionado.
- **Contraste**: fuera `copy(alpha = 0.7f/0.8f)` sobre `onSurfaceVariant` en
  pies y textos secundarios (Home, Autor, Búsqueda, `WorkCard`): a 11-12 sp no
  llegaba a 4.5:1. El separador de descargas usa `outlineVariant` sólido.
- **Semántica**: el corazón de favoritos anunciaba «Favorito» con estado o sin
  él; ahora «Añadir a favoritos» / «Quitar de favoritos». El contador de
  filtros de Búsqueda dejó de usar 9 sp.
- **Sin verificar visualmente**: detalle de obra, lector y pantalla de autor
  (AO3 llevaba una semana caído; revisión solo de código). Pendiente medirlas
  cuando el sitio vuelva.

## Ronda v0.7.32 (limpieza de texto)

Segunda pasada, esta vez contra la verbosidad: la app explicaba cosas que la
propia interfaz ya decía.

- **Se van párrafos explicativos**: pie de Home («AO3 Lector · app de uso
  personal / El contenido pertenece a sus autores…»), nota del tema de la app,
  nota de copia de seguridad, nota de comentarios (x2), nota del proveedor de
  traducción, nota de la API key y descripciones de los cuatro estados vacíos.
  El formulario de comentarios se explica solo con dos campos y «Guardar».
- **Etiquetas sin repetir la sección**: en Copia de seguridad, «Exportar
  biblioteca» / «Importar copia de seguridad» → «Exportar» / «Importar»; en
  Comentarios, «Guardar datos» → «Guardar».
- **Buscar**: el placeholder de Home pasa de «Busca por título, fandom, autor,
  tag…» a «Busca en AO3»; el banner de sin conexión pierde la coletilla de
  resultados guardados (Home y Búsqueda).
- **Home sin historial**: ya no aparece el bloque «Continuar leyendo / Nada que
  continuar / Explorar tendencias». Sin nada en curso la sección no existe y la
  pantalla empieza en «Descubrir».
- **Atajos de descubrimiento**: de una fila de cuatro píldoras que se cortaba en
  el borde a una rejilla 2×2 de tarjetas iguales (`surfaceContainerHigh`,
  `heightIn(min = 52.dp)`, texto centrado). Los fandoms siguen como fila
  desplazable, pero en píldoras neutras con borde en vez de acento secundario.
- **`EmptyState`**: la descripción pasa a opcional (`String? = null`); un estado
  vacío con título y acción ya se entiende.
- **Versión**: `versionCode 65`, `versionName 0.7.32`, y `buildConfig = true`
  para que «Acerca de» lea la versión real en vez de un literal congelado en
  `strings.xml` (decía v0.7.19).
- **Verificado en dispositivo** (M2006C3LG, Android 10): Home 100 % y 200 %,
  Biblioteca y Ajustes 100 %. Sin verificar: detalle de obra, lector y autor
  (AO3 sigue caído).

## Ronda v0.7.32 (chaparrón de UX)

- **Sin cabeceras redundantes**: fuera la top bar de Inicio («AO3 Lector») y los
  títulos «Biblioteca» y «Ajustes», que ya dice la barra inferior. Las pantallas
  empiezan directamente en su contenido, con el inset de la barra de estado.
- **Inicio**: se quedan el buscador y «Continuar leyendo». Fuera «Descubrir»,
  la rejilla de atajos y los chips de fandoms. Sin historial la sección enseña
  una línea, «Nada que continuar».
- **Ajustes como índice de categorías**: cinco filas (Apariencia, Lector,
  Comentarios, Traducción, Copia de seguridad), cada una con su valor actual
  resumido, y cada categoría en su propia pantalla con flecha de volver. El
  `BackHandler` de la pantalla devuelve al índice, no a Inicio. La versión vive
  al pie del índice.
- **Biblioteca**: las tres píldoras miden lo que mide su etiqueta, se centran
  cuando caben (`widthIn(min = maxWidth)` dentro de `BoxWithConstraints`) y se
  desplazan cuando no. Tres tramos iguales partían «Descargas» al 200 %.
- **Tipografía**: Google Sans Flex en toda la interfaz (400/500/600/700,
  instanciados del eje variable para que funcione desde API 23). Licencia OFL en
  `app/src/main/assets/license_google_sans_flex.txt`. El lector mantiene su
  propio ajuste serif/sans.
- **Índice de Ajustes sin resúmenes**: solo icono y título («Apariencia»,
  «Ajustes del Lector», «Comentarios», «Traducciones», «Copia de seguridad»).
  Se fueron los resúmenes de valor actual y la línea de versión del pie.
- **Iconos en las pantallas de categoría**: cada tarjeta de Ajustes → Apariencia
  y → Lector lleva su icono Material junto al título (tema, dinámicos, modo,
  tema de lectura, tamaño, interlineado, márgenes, tipografía). En Inicio la
  línea «Nada que continuar» lleva el mismo icono de libro que sus filas.
- **Limpieza**: fuera `QuickCard` (código muerto de los atajos retirados), los
  strings `home_trends`/`home_new`/`home_most_read`/`home_longest` y
  `home_explore_fandoms`. La acción de los estados vacíos de Biblioteca pasa a
  `library_explore` («Explorar obras»), que ya no lleva a una lista de atajos.
- **Verificado en dispositivo**: Inicio, Biblioteca (100 % y 200 %), índice de
  Ajustes (100 % y 200 %) y pantalla de Lector a 100 %. Volver con gesto/tecla
  comprobado por log.
- **Sin verificar**: detalle de obra, lector y autor siguen dependiendo de AO3.

---

## Ronda 2026-11-22 — rediseño Material 3 Expressive «azul tinta + hielo»

Ejecución del plan `docs/EXPRESSIVE_FLASH_PLAN.md` en la rama
`redesign/editorial-20261121-234543`. Informe técnico completo:
[IMPLEMENTACION_EXPRESSIVE_FLASH.md](IMPLEMENTACION_EXPRESSIVE_FLASH.md).

- **Decisión forzada**: MaterialKolor 5.0.1 arrastra una segunda familia Compose
  (`org.jetbrains.compose.*:1.12.0`) junto a `androidx.compose.material3:1.5.0-alpha23`.
  El gate de dependencias lo detectó; se retiró la librería y se generaron 36
  esquemas estáticos (TonalSpot + SPEC_2025, Light/Dark × contraste 0/0.5/1)
  en `ui/theme/ColorSchemes.kt`, sin subir BOM/Kotlin/AGP/SDK.
- **Tema**: `MaterialExpressiveTheme` con `MotionScheme.expressive()`, escala
  Fraunces en display/headline/titleLarge y Google Sans Flex en el resto,
  shapes Expressive, superficies sólidas y pares on-* generados.
- **Shell y pantallas**: rail en ≥600 dp, ShortNavigationBar en compacto,
  transiciones por MotionScheme; WorkCard/EmptyState rediseñados; Home con hero
  editorial; Biblioteca con ToggleButtons conectados y cuadrículas 2/3;
  Search con AppBarWithSearch; Author y Detail adaptativos; Ajustes con hub
  segmentado y dos paneles; chrome del lector con colores sólidos.
- **Menús/inputs**: seis DropdownMenu → DropdownMenuPopup; AutocompleteTagField
  y API key migrados a TextFieldState; `TagPalette.kt` con contraste testeado.
- **Gates**: `compileDebugKotlin`, `TagPaletteTest`, tests del lector,
  `testDebugUnitTest + assembleDebug` y `assembleRelease` en verde.
- **Sin verificar en dispositivo**: no había ningún dispositivo conectado;
  capturas, 200 % de fuente y viewports compact/expanded/large quedan como
  «calidad visual no verificada». Las capturas antiguas de `.design-review/`
  no son evidencia de esta ronda.
- **Pendiente para la próxima ronda**: reordenar `FilterSheet` en secciones
  colapsables, migrar el resto de formularios a TextFieldState, añadir
  `ReaderPreview` en Ajustes del Lector y ejecutar la verificación real cuando
  el dispositivo `DAWSAICMVKAQGQS8` vuelva a estar disponible.

### Ajuste visual tras revisión de capturas (2026-11-22, segunda ronda)

Con `android-design` y `unslop-ui` sobre las capturas reales del dispositivo:

- **Contraste**: `Ao3Theme` fija `LocalContentColor = colorScheme.onSurface`, de modo
  que ningún texto herede un tono claro sobre superficie clara. Se eliminó el
  crossfade por resorte entre pestañas de `AnimatedContent` (dejaba la pantalla
  saliente con alfa intermedio).
- **Jerarquía**: títulos de Home, Biblioteca y Ajustes bajados a `titleLarge`;
  estados vacíos con `titleLarge`; slider de tamaño de letra sin la «A» gigante.
- **unslop**: fuera «Tu biblioteca personal», «Lectura, datos y personalización»,
  «Empieza por lo más frecuente…», «Toca + para incluir o − para excluir» y
  «Guarda obras para leerlas sin conexión». Sin iconos decorativos en el índice
  de Ajustes ni en los encabezados de sección. Contador sin centros: 0 → 0.
- Los botones de Comentarios y Copia de seguridad dejaron de estirarse a todo
  el ancho (tope 320 dp); «Exportar» e «Importar» perdieron el icono duplicado.

### Expressive integral con verificación en dispositivo (2026-11-22, tercera ronda)

Con el dispositivo `DAWSAICMVKAQGQS8` conectado, cada decisión se midió con
`android layout` (720 px = 360 dp) y se revisó con capturas:

- **Motion**: cero `tween()` en la app; todo `MaterialTheme.motionScheme`
  (`fastSpatialSpec`/`fastEffectsSpec`). Cambio de pestañas: entrada con
  `fadeIn` + `scaleIn` desde 92 % y salida `snap()` — nunca dos pantallas a
  alfa intermedio (el fallo del crossfade: títulos grises sobre claro).
- **Indicadores**: 7 `CircularProgressIndicator` → `LoadingIndicator`; 5
  `LinearProgressIndicator` → `LinearWavyProgressIndicator` (descargas y
  exportación; el progreso de lectura sigue lineal a propósito).
- **Sin alfas**: los `copy(alpha=…)` sobre fondos se sustituyeron por mezclas
  sólidas con `lerp()` (`readerMuted` vive en `ReaderTheme.kt`).
- **Shell**: píldora flotante para la barra inferior (`Surface` circular sobre
  `surfaceContainer`); estados vacíos con sello orgánico `Cookie9Sided`;
  chips de Biblioteca a ancho completo con icono (16 dp, verificado que
  «Favoritos/Historial/Descargas» caben sin recortarse).
- **Top bars: lección aprendida dos veces**. El patrón flexible
  (`MediumFlexibleTopAppBar`) ancla el título al pie de la cabecera por
  diseño: el usuario lo rechazó dos veces («muy abajo», «fuera de lugar»).
  Decisión final: TODAS las barras son `TopAppBar` compactas con el título
  alineado a la flecha (y=92 px ≈ 46 dp). No reintroducir barras flexibles.
- **Ajustes rediseñado por completo**: tarjetas `surfaceContainerLow` con
  esquina `medium`, filas con círculo tonal + título + descripción + control,
  controles segmentados a ancho completo (tema, modo de lectura, tipografía,
  márgenes, proveedor de traducción), muestras reales de los 4 temas del
  lector (teselas que pintan su fondo y texto), deslizadores con valor en
  primario, y Exportar/Importar como filas de acción con divisor con sangría.
- **Gates**: `testDebugUnitTest` + `assembleDebug` en verde; verificación
  geométrica y visual en dispositivo de Inicio, Biblioteca, Ajustes (hub,
  Apariencia y Lector).
- **Pendiente**: recorrido con búsqueda real (ficha de obra y lector con
  contenido); Comentarios/Traducción/Copias usan los mismos bloques verificados
  pero sin inspección pantalla a pantalla.

## Ronda 2026-11-23 — red en calma y búsqueda sin ruido

Dos frentes cerrados sobre `main` (todo compilado y verificado en GitHub
Actions; artefactos `ao3-reader-debug`/`ao3-reader-release` de cada run):

- **Red: por qué la búsqueda nunca funcionó** (tres fallos encadenados,
  todos verificados en dispositivo con búsquedas reales):
  1. Cookies aisladas: el `cf_clearance` que ganaba el WebView al resolver
     el challenge de Cloudflare se quedaba en la store del sistema; OkHttp
     (cookie jar propio) volvía a comerse el muro de bots en la siguiente
     petición. Puente bidireccional WebView↔OkHttp (lo que CO3 consigue
     sin saberlo porque `fetch` de React Native comparte la store).
  2. El muro de bots (HTTP 429) renderizado en el WebView pasaba por
     «éxito» y moría en el parser («No se pudo interpretar»). Ahora
     `onReceivedHttpError` falla limpio con 429/525/etc. (403/503 quedan
     interinos por si es el challenge resolviéndose).
  3. El age-gate por WebView: el WebView no hereda la cookie `view_adult`
     de OkHttp, así que las fichas le llegaban gateadas. La re-petición
     con `?view_adult=true` (regla 2) funciona ahora en los tres caminos
     (OkHttp, WebView y bucle de reintentos).
  Cadena completa reparada: 429 → WebView → age-gate → `view_adult` →
  parser. Nota de campo: tras desinstalar, el challenge de CF puede no
  resolver en el primer intento (cookies del WebView vírgenes); el
  segundo «Reintentar» pasa.
- **Píldora flotante**: el Scaffold ya no reserva banda inferior; el
  contenido fluye por detrás de la píldora y cada lista deja su propio
  despeje (`LocalBottomBarClearance`). Verificado con contenido real
  pasando tras la píldora.
- **Búsqueda en calma** (skill android-design, 7 preguntas): la tarjeta
  de obra era una pared de hasta 12 pastillas con 4 colores de punto.
  Ahora: título serif manda, la valoración es el ÚNICO acento (ancla de
  seguridad), línea de metadatos «fandom · Completada», máximo 2 tags
  como enlaces + «+N más» (la hoja de tags conserva el mapa de colores
  porque ahí los tags son el contenido), resumen a 2 líneas y una sola
  línea tabular de estadísticas sin iconos. Cabecera fusionada: «N
  resultados · Ordenadas por X»; «Página N» fuera (ruido de dev).
  `WorkCard` también alimenta Autor, así que el calmo viaja allí gratis.
- **Proceso**: compilación local desterrada (RAM de 7 GiB no da para
  Gradle); a partir de ahora todo build sale de GitHub Actions.

## Ronda 2026-11-23 (noche) — búsqueda: jerarquía, compactación y paleta por roles

Iteración sobre la búsqueda tras el primer corte «en calma» (que el usuario
tumbó: «feo y con poca jerarquía», luego «chips gigantes, compacta»):

- **Tarjeta = mini-ficha** (orden pedido por el usuario): título → autor →
  chips de tags → bloque de estadísticas → descripción abajo. El bloque de
  stats es el MISMO componente que la ficha (`WorkStatsBlock`, extraído a
  `ui/components/StatBig.kt`): el medio de la tarjeta habla el idioma del
  detalle. Modo `dense` para tarjetas (8dp de aire, cifras en titleSmall).
- **Chips densos**: `TagChip(dense = true)` = 26dp con labelSmall y Surface
  clicable (el FilterChip de 48dp era el gigante). En hojas y filtros siguen
  los chips normales.
- **Título contenido**: Fraunces a 18sp dentro de la tarjeta; en la FICHA el
  título salió de la top bar (quedaba desalineado al scrollear frente al
  autor) y vive en el contenido con el autor justo debajo; la barra queda
  con volver + corazón solamente.
- **Paleta de chips por ROLES del esquema** (skill android-design): muertos
  los 7 hex sueltos (arcoíris discordante con la marca). Ahora: relaciones
  OUTLINED+punto `primary`, fandoms `secondaryContainer`, personajes
  `tertiaryContainer`, libres/categorías OUTLINED+punto `onSurfaceVariant`,
  advertencias sólido rojo, valoración escala sólida, estado TINTED success.
  Se adapta solo a claro/oscuro/contraste/Material You.
- **Header de resultados**: fuera el recuento «N resultados» (ruido); la
  cabecera solo aparece con filtros activos u orden != Mejor resultado.
- **Lector**: los 3 botones de la barra (volver, lupa, 3 puntos) llevan
  contenedor tonal SÓLIDO (lerp bg/fg 0.16, sin alpha — regla 13): ya no son
  iconos «transparentes» flotantes y funcionan en los 4 temas del lector.
- **Tarjeta y fondo**: lista sobre `surfaceContainerLowest`, tarjeta en
  `surfaceContainer` — cada resultado se lee como objeto en ambos modos
  (verificado en oscuro y claro en dispositivo).
- **Proceso**: el keystore DEBUG de CI rota entre imágenes del runner (dos
  veces hoy): para iterar en el dispositivo se instala el artefacto RELEASE
  (firma de secrets, estable). Ojo: release no es debuggable → `run-as`
  imposible → los datos de prueba se pierden al cambiar debug↔release.

## Ronda 2026-11-23 (madrugada) — capa Expressive visible

El usuario pidió más vida («faltan shapes, decoraciones») con la skill al
máximo. La base ya estaba (MotionScheme.expressive, wavy progress, botones
que morphean, sellos en vacíos); lo que faltaba era que se VIERA:

- **Héroe de Inicio**: el % de progreso vive dentro de una ráfaga
  `MaterialShapes.Sunny` en tinta (primary) con cifra en onPrimary; la forma
  abraza al texto (padding, no tamaño fijo) para sobrevivir a fuente 200%.
- **Portada editorial**: «AO3 Lector» sube a displaySmall (Fraunces) en el
  header de Inicio — la app arranca con voz, no con una etiqueta de barra.
- **Sello de marca recurrente**: los círculos de icono de Ajustes pasan a
  sellos Cookie9Sided (misma forma que los estados vacíos): un sistema de
  sellos, no decoración suelta.
- **Micro-motion con significado**: el corazón de favoritos de la ficha
  morphea al marcar (AnimatedContent, fadeIn+scaleIn 0.6 con specs
  fastEffects/fastSpatial del motionScheme, fadeOut snap). Verificado el
  toggle en dispositivo.
- **Estados vacíos**: el sello entra con escala 0.7→1 + fade del motionScheme.
- Notas de API alpha23: las specs de MotionScheme son GENÉRICAS
  (`<T> FiniteAnimationSpec<T>`) — sin contexto no infieren; resolverlas en
  un `val` exige tipo explícito (`defaultSpatialSpec<Float>()`) y fuera de
  lambdas no-composable (transitionSpec, animateTo).

## Ronda 2026-11-23 (madrugada II) — tres reglas del usuario

- **Píldora sobre las subpáginas de Ajustes (regresión real)**: la
  reescritura de Ajustes navega con estado interno (`page`), no empujando
  rutas, así que `nav.stack.size` seguía en 1 y la píldora flotaba encima de
  Apariencia/Lector, tapando los sliders de márgenes. Fix: SettingsScreen
  reporta `onSubpageChange` (DisposableEffect, se resetea al salir; en
  two-pane la píldora se queda) y MainActivity la esconde. Verificado: sin
  píldora en «Ajustes del Lector», Márgenes alcanzable; vuelve al índice.
- **Icono de Biblioteca**: la pestaña de la píldora pasa de
  `List` a `LibraryBooks` (AutoMirrored).
- **Pestañas de Biblioteca recortadas** («Favorito…», «Descarga…» con
  fuentes grandes): ToggleButton con `contentPadding` propio (6 dp),
  icono 14 dp y `labelMedium`. Verificado: las tres etiquetas completas.

## Ronda 2026-11-23 (madrugada III) — segunda capa Expressive

El usuario pidió MÁS vida: colores, shapes, decoraciones. Respuesta con la
skill al máximo (las 7 preguntas) y una idea unificadora: **sistema de
sellos** — la misma pieza (icono dentro de una forma de MaterialShapes con
rol tonal propio) repetida con significado en toda la app:

- **ShapeStamp** (componente nuevo): icono + forma + par de roles tonales.
  Ajustes ya usaba sellos Cookie9; ahora es un sistema, no un adorno.
- **Biblioteca**: los sellos por estado se DIBUJAN (el parámetro icon existía
  pero nunca se pintaba): Favoritos = Heart en primaryContainer, Historial =
  Cookie9Sided en secondaryContainer, Descargas = Pill en tertiaryContainer.
  Un rol tonal por estado: color con significado, no decoración.
- **Héroe de Inicio**: esquinas asimétricas 32/32/32/4 — la tensión
  redondo/cuadrado marca el héroe (táctica Expressive de forma).
- **Ficha**: el bloque de estadísticas pasa a secondaryContainer en la ficha
  (los números clave son el segundo acento de la pantalla); en las tarjetas
  de búsqueda se queda en superficie para no competir. Esquinas 20dp.
- **Tarjetas de obra** (búsqueda/autor): 16→20dp (largeIncreased).
- API note: el tipo de MaterialShapes es `androidx.graphics.shapes.RoundedPolygon`
  (graphics-shapes), NO `androidx.compose.ui.graphics.shapes`.

## Ronda 2026-12-10 — UI expresiva acotada sobre la rama perf

Cierre de la auditoría visual en dispositivo (Redmi 9A) de la sesión anterior,
con cambios pequeños y verificables en vez de un rediseño:

- **Progreso visible**: la onda de Inicio (héroe y filas) y de Biblioteca usaba
  los colores por defecto del indicador y desaparecía sobre los containers
  tonales (al 0 % solo se veía el punto final). Ahora lleva `color` del rol
  del acento y track sólido por blend opaco `lerp(container, tinta, 0.22)`
  (docs/UI.md §2: nada de `copy(alpha=…)` para fondos; el track se pinta solo
  sobre su tarjeta, así que el blend es el equivalente opaco exacto). La fila
  suma `onCard` a `WorkAccent` para tener la tinta de su propia tarjeta.
- **Héroe de Inicio tocable entero**: el `Surface` del héroe abre el capítulo
  (como ya hacía la fila), y el título pasa a `onPrimaryContainer` para no
  mezclar la tinta de `surface` sobre `primaryContainer`.
- **Motion de posición**: `animateItem()` en héroe/filas de Inicio y en las
  filas de Biblioteca (grids por chunked), para que el borrado/reordenado se
  lea como desplazamiento y no como salto.
- **Buscar en el mismo lienzo**: el Scaffold pasa de
  `surfaceContainerLowest` (casi negro en oscuro) a `surface`, como Inicio y
  la ficha; las tarjetas (`surfaceContainer`) quedan un paso por encima. El
  esqueleto de carga se centra (spinner + texto en fila) y adopta superficie
  y forma de `WorkCard` para no cambiar de paso al llegar resultados.
- **Biblioteca**: `LibraryRowCard` pasa de `medium` a `largeIncreased`, la
  misma forma que las tarjetas de obra.
- **Barra inferior**: colores explícitos del ítem seleccionado
  (`onPrimaryContainer` sobre indicador `primaryContainer`), en vez del
  defecto.
- Verificación: `:app:testDebugUnitTest` y `:app:assembleDebug` en verde.
  Verificado también en el Redmi 9A el mismo día: instalado el artefacto
  release de CI (`a961f7c`) con `adb install -r` —la firma release de
  secrets es estable y los datos se conservaron (la build instalada no es
  debuggable, así que el baile `run-as` de TESTING.md §5 no aplica ahí).
  En pantalla: track visible al 0 % en héroe y filas de Inicio, héroe
  tocable en todo su cuerpo (abre el lector), píldora de selección en la
  barra inferior, forma `largeIncreased` en Biblioteca, y en Buscar el
  lienzo `surface` con la carga centrada y el esqueleto del mismo paso que
  `WorkCard`. La animación `animateItem()` queda sin verificar visualmente
  (exigía borrar una entrada real del historial); el track de Biblioteca
  tampoco se ve con los datos actuales porque todo el historial está al
  0 % y `progress` es `null` por debajo del 2 % Lección de API: `javap` sobre la clase confirma que existe,
  pero los nombres de parámetros hay que confirmarlos en la firma —
  `ShortNavigationBarItemDefaults.colors` usa `selectedIndicatorColor`,
  no `indicatorColor` (error de compilación cazado por el test local).

## Ronda 2026-12-10 (tarde) — icono de la A en la app y en Inicio

Nueva identidad del launcher, a petición tras explorar tres conceptos SVG
(`design/icon/v2/`): la «A» serif en hielo dentro de la ráfaga-sello, con la
onda del progreso como travesaño y el marcapáginas ámbar como único acento
cálido. La A va centrada sobre el centro de la ráfaga (verificado midiendo
la caja de tinta del render, no a ojo).

- Adaptativo: fondo degradado azul tinta nuevo
  (`drawable/ic_launcher_background.xml`), foreground con degradados aapt
  (ráfaga y A), grupo al 88 % para respetar la zona segura de 66dp, y
  monocromo temático como silueta de la A + marcapáginas (sin escala).
- Legado (API 23–25) y logotipo de Inicio: versión plana del mismo SVG
  (los degradados no existen en VectorDrawable antes de API 24). En Inicio
  va solo el motivo, sin el fondo azul del icono de sistema: con fondo y al
  88 % de la zona segura quedaba diminuto en la cabecera.
- Inicio estrena logotipo: el motivo del icono sin fondo ni baldosa y sin
  tintar junto al nombre en la cabecera (44dp, decorativo; el nombre sigue
  siendo el encabezado).
- La A llega como texto en el SVG maestro y se embarca como trayecto
  (object-to-path de Inkscape): en la app no se dibuja fuente alguna.

## Ronda 2026-12-10 (noche) — héroe de Inicio: ráfaga sin estirar y sin «Cap» duplicado

- La ráfaga Sunny del % abrazaba al texto (padding 24×20dp): con 2-3 cifras
  la caja salía ~1,35× más ancha que alta y la forma se estiraba en
  horizontal (con 1 cifra, menos). Ahora tamaño mínimo casi cuadrado
  (92×84dp) y padding 18×22dp, con la cifra centrada: proporción ~1,1× para
  1, 2 y 100 %. A fuente al 200% la caja vuelve a estirarse (aceptado).
- El héroe ya no repite «Cap. N» junto al autor: lo dice el botón
  «Continuar capítulo N». Las filas de «Continuar leyendo» sí lo conservan
  (no tienen botón).

## Ronda 2026-12-10 (noche) — lector: pack paginado más barato, sin re-layout al asentar

Medición previa en el Redmi 9A (gfxinfo): el swipe paginado ya era suave
(0,3 % frames janky); el coste visible estaba en el primer pack paginado
(423 ms en un capítulo de 9 páginas, solo se ve el overlay) y en trabajo
repetido por recomposición.

- `packPagesToViewport`: los fragmentos estilizados de fila se construyen
  una sola vez y `fits()` une fragmentos + joins vía `pageAnnotated()`, en
  vez de re-aplicar estilos segmento a segmento en cada paso de la búsqueda
  binaria. Salida idéntica (test de equivalencia `ReaderPaginationTest`):
  se mantiene la invariante de medir exactamente lo que se renderiza.
- `PagedReaderBody`: el `AnnotatedString` y el `TextStyle` de cada página
  van memoizados (`remember`): al asentar el pager, las páginas ±1 ya no
  reconstruían ni re-layoutaban su texto.
- Descartado a propósito: pack progresivo (complejidad ≫ capítulos cortos),
  throttle rAF del listener de scroll (el puente ya va coalescido por
  vsync y el riesgo de perder la última posición no compensa), caché de
  filas por hash (regla dura nº 9) y empaquetar por suma de alturas de fila
  (rompería la invariante de medir el render exacto).
- Limpieza de copy del lector (unslop): ninguna; todos los textos restantes
  llevan estado real o enseñan un gesto no descubrible.
