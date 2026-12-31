package app.myspoti.extensions

import org.junit.Assert.*
import org.junit.Test

class ArtworkTest {
    private fun host() = object : Host {
        override fun log(extensionId: String, message: String) {}
        override fun storage(extensionId: String): Storage = MemoryStorage()
        override fun setting(extensionId: String, key: String): String? = null
    }
    private val action = ActionRequest("artwork.provide", "Artist logos and header images")
    private fun manifest(host: String = "cdn.example.com") = Manifest(
        "org.example.art", "Artwork", "1.0", author = "Test",
        actions = listOf(action), media = Media(listOf(host)))

    @Test fun onlyPublicHttpsImagesAreAccepted() {
        assertEquals("https://cdn.example.com/logo.png", Artwork.parse("""{"url":"https://cdn.example.com/logo.png"}"""))
        assertNull(Artwork.parse("{}"))
        assertNull(Artwork.parse("""{"url":"  "}"""))
        for (url in listOf("file:///etc/passwd", "content://images/1", "http://cdn.example.com/a", "https://127.0.0.1/a", "https://0x7f000001/a", "https://user:pass@cdn.example.com/a")) {
            assertTrue(url, runCatching { Artwork.parse("""{"url":"$url"}""") }.isFailure)
        }
    }

    @Test fun artworkRefreshRequiresTheArtworkPermission() {
        var refreshed = ""
        val host = object : Host {
            override fun log(extensionId: String, message: String) {}
            override fun storage(extensionId: String): Storage = MemoryStorage()
            override fun setting(extensionId: String, key: String): String? = null
            override fun refresh(extensionId: String, surface: String) { refreshed = surface }
        }
        ExtensionRuntime(manifest(), "myspoti.ui.refresh('artwork');", host, setOf("artwork.provide")).use { it.start() }
        assertEquals("artwork", refreshed)
        assertTrue(runCatching {
            ExtensionRuntime(manifest(), "myspoti.ui.refresh('artwork');", host, emptySet()).use { it.start() }
        }.isFailure)
    }

    @Test fun permissionHostsAndProtectedSurfacesApplyToTheHook() {
        val script = "myspoti.provide('artwork', function(q) { return {url:'https://cdn.example.com/' + q.slot + '.png'}; });"
        val guard = SurfaceGuard()
        ExtensionRuntime(manifest(), script, host(), setOf("artwork.provide"), guard = guard).use { rt ->
            rt.start()
            val query = Artwork.request(Artwork.ARTIST_LOGO, "spotify:artist:1", "Artist")
            assertEquals("https://cdn.example.com/artist-logo.png", Artwork.parse(rt.call(Hook.ARTWORK, query, 1000)!!))
            guard.shown(ProtectedSurface.entries.first())
            assertNull(rt.call(Hook.ARTWORK, query, 1000))
            guard.hidden(ProtectedSurface.entries.first())
        }
        assertTrue(runCatching {
            ExtensionRuntime(manifest("other.example.com"), "myspoti.provide('artwork', function() { return {url:' https://cdn.example.com/logo.png '}; });", host(), setOf("artwork.provide")).use { rt ->
                rt.start(); rt.call(Hook.ARTWORK, "{}", 1000)
            }
        }.isFailure)
        assertTrue(runCatching {
            ExtensionRuntime(manifest("other.example.com"), script, host(), setOf("artwork.provide")).use { rt ->
                rt.start(); rt.call(Hook.ARTWORK, "{}", 1000)
            }
        }.isFailure)
        ExtensionRuntime(manifest(), script, host(), emptySet()).use { rt ->
            rt.start()
            assertFalse(rt.provides(Hook.ARTWORK))
            assertNull(rt.call(Hook.ARTWORK, "{}", 1000))
        }
    }
}
