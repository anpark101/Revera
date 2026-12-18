package app.myspoti.spotify.gql

import app.myspoti.spotify.bridge.Bridge
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows

class GqlErrorsTest {
    private fun json(s: String) = Bridge.json.parseToJsonElement(s)

    @Test fun `writes are told from reads`() {
        assertTrue(isMutation("addToPlaylist"))
        assertTrue(isMutation("unfollowUsers"))
        assertTrue(isMutation("removeRecentSearches"))
        assertTrue(isMutation("SetItemsStateInWhatsNewFeed"))
        assertFalse(isMutation("fetchPlaylist"))
        assertFalse(isMutation("searchTracks"))
        assertFalse(isMutation("address"))
    }

    @Test fun `a refused write with partial data fails`() {
        assertThrows<GqlException> {
            checkErrors("addToPlaylist", json("""{"data":{"addToPlaylist":null},"errors":[{"message":"Forbidden"}]}"""))
        }
        assertThrows<GqlException> { checkErrors("addToPlaylist", json("""{"data":null}""")) }
    }

    @Test fun `a done write passes`() = assertDoesNotThrow {
        checkErrors("addToPlaylist", json("""{"data":{"addToPlaylist":{"__typename":"AddToPlaylistResponse"}}}"""))
    }

    @Test fun `a read keeps partial data`() {
        assertDoesNotThrow { checkErrors("home", json("""{"data":{"home":{}},"errors":[{"message":"one shelf failed"}]}""")) }
        assertThrows<GqlException> { checkErrors("home", json("""{"data":null,"errors":[{"message":"boom"}]}""")) }
    }

    @Test fun `HttpGql falls back to bridge on PersistedQueryNotFound for reads only`() = kotlinx.coroutines.runBlocking {
        val ops = GqlOps(mapOf("getTrack" to "stale_hash", "addToPlaylist" to "stale_mut_hash"))
        val source = object : OpsSource { override val ops = ops }
        var fallbackCalls = 0
        val fallback = object : Gql {
            override suspend fun query(name: String, variables: kotlinx.serialization.json.JsonObject): kotlinx.serialization.json.JsonElement {
                fallbackCalls++
                return json("""{"data":{"trackUnion":{"uri":"spotify:track:1"}}}""")
            }
        }
        val mockHttp = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val body = if (req.url.host == "clienttoken.spotify.com") {
                """{"granted_token":{"token":"ct","expires_after_seconds":86400}}"""
            } else {
                """{"errors":[{"message":"PersistedQueryNotFound"}]}"""
            }
            okhttp3.Response.Builder()
                .request(req)
                .protocol(okhttp3.Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(body.toResponseBody())
                .build()
        }.build()
        val host = object : app.myspoti.spotify.bridge.BridgeHost {
            override val messages = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 16)
            override suspend fun evaluate(script: String) {
                val m = Regex("""Myspoti\.call\((\d+),""").find(script) ?: return
                messages.emit("""{"type":"result","id":${m.groupValues[1]},"ok":true,"value":{"accessToken":"at","expiresAtMs":${System.currentTimeMillis() + 3_600_000},"clientId":"cid","appVersion":"1.0"}}""")
            }
        }
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val bridge = Bridge(host, scope)
        val spHttp = SpotifyHttp(mockHttp, bridge)
        val gql = HttpGql(spHttp, source, fallback)

        val res = gql.query("getTrack", kotlinx.serialization.json.JsonObject(emptyMap()))
        assertTrue(res.toString().contains("spotify:track:1"))
        assertEquals(1, fallbackCalls)
        assertEquals(1, gql.fellBack.get())

        assertThrows<GqlException> {
            gql.query("addToPlaylist", kotlinx.serialization.json.JsonObject(emptyMap()))
        }
        assertEquals(1, fallbackCalls)
    }
}
