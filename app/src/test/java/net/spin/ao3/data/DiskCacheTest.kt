package net.spin.ao3.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DiskCacheTest {

    private fun tempDir(): File = File.createTempFile("diskcache", "").apply {
        delete()
        mkdirs()
    }

    @Test
    fun `roundtrip stores and returns the body`() {
        runBlocking {
            val dir = tempDir()
            val cache = DiskCache(dir, ttlMs = 60_000)
            cache.put("https://a.example/x", "<html>hola</html>")
            assertEquals("<html>hola</html>", cache.get("https://a.example/x"))
            dir.deleteRecursively()
        }
    }

    @Test
    fun `expired entries are a miss`() {
        runBlocking {
            val dir = tempDir()
            val cache = DiskCache(dir, ttlMs = -1) // already expired on write
            cache.put("https://a.example/x", "body")
            assertNull(cache.get("https://a.example/x"))
            dir.deleteRecursively()
        }
    }

    @Test
    fun `getStale returns the body even past its ttl`() {
        runBlocking {
            val dir = tempDir()
            val cache = DiskCache(dir, ttlMs = -1) // expired on write
            cache.put("https://a.example/x", "cuerpo viejo")
            // get() drops it; getStale() is the offline fallback and must keep it.
            assertNull(cache.get("https://a.example/x"))
            assertEquals("cuerpo viejo", cache.getStale("https://a.example/x"))
            dir.deleteRecursively()
        }
    }

    @Test
    fun `getStale misses unknown keys`() {
        runBlocking {
            val dir = tempDir()
            val cache = DiskCache(dir, ttlMs = 60_000)
            assertNull(cache.getStale("https://a.example/nope"))
            dir.deleteRecursively()
        }
    }

    @Test
    fun `unknown keys are a miss`() {
        runBlocking {
            val dir = tempDir()
            val cache = DiskCache(dir, ttlMs = 60_000)
            assertNull(cache.get("https://a.example/nope"))
            dir.deleteRecursively()
        }
    }

    @Test
    fun `eviction drops the oldest file over the cap`() {
        runBlocking {
            val dir = tempDir()
            val cache = DiskCache(dir, ttlMs = 60_000, maxFiles = 2)
            cache.put("k1", "1")
            Thread.sleep(10)
            cache.put("k2", "2")
            Thread.sleep(10)
            cache.put("k3", "3")
            // k1 was evicted; k2/k3 survive.
            assertNull(cache.get("k1"))
            assertEquals("2", cache.get("k2"))
            assertEquals("3", cache.get("k3"))
            dir.deleteRecursively()
        }
    }

    @Test
    fun `invalidate removes fresh and stale copies`() {
        runBlocking {
            val dir = tempDir()
            val cache = DiskCache(dir, ttlMs = 60_000)
            cache.put("https://a.example/x", "body")
            cache.invalidate("https://a.example/x")
            // Sin esto, publicar un comentario servía el hilo anterior desde
            // disco durante todo el TTL (el comentario nuevo no aparecía).
            assertNull(cache.get("https://a.example/x"))
            assertNull(cache.getStale("https://a.example/x"))
            dir.deleteRecursively()
        }
    }

    @Test
    fun `in-memory LRU expires lazily but keeps the stale copy for SWR`() {
        val cache = Ao3Client.LruCache<String, String>(4, ttlMs = 30)
        cache.put("k", "v")
        assertEquals("v", cache.get("k"))
        Thread.sleep(45)
        assertNull(cache.get("k"))
        assertEquals("v", cache.getStale("k"))
    }

    @Test
    fun `only an explicit token rejection counts as retryable`() {
        val client = Ao3Client()
        assertTrue(client.isInvalidAuthToken("<title>Invalid authenticity token</title>"))
        assertTrue(client.isInvalidAuthToken("Can't verify authenticity token"))
        // Un 5xx/timeout genérico NO es token: reintentar el POST duplicaría.
        assertTrue(client.isInvalidAuthToken("HTTP 500").not())
        assertTrue(client.isInvalidAuthToken("").not())
    }

    @Test
    fun `author works page url appends page param only for later pages`() {
        val client = Ao3Client()
        val page1 = client.authorPageUrl("Sable_Scribe", "works")
        assertEquals("https://archiveofourown.org/users/Sable_Scribe/works", page1)
        assertTrue(page1.contains("?page=").not())
    }
}
