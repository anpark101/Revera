/* SPDX-License-Identifier: GPL-3.0-only */
package app.myspoti.spotify

import app.myspoti.api.ItemKind
import app.myspoti.api.NowPlaying
import app.myspoti.spotify.bridge.AdSchedule
import app.myspoti.spotify.bridge.Bridge
import app.myspoti.spotify.bridge.BridgeHost
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.concurrent.CopyOnWriteArrayList

class QueueAndSkipResilienceTest {
    private class ProgrammableHost(
        private val responder: (method: String, args: String) -> Pair<Boolean, String>,
    ) : BridgeHost {
        override val messages = MutableSharedFlow<String>(extraBufferCapacity = 64)
        val calls = CopyOnWriteArrayList<Pair<String, String>>()

        override suspend fun evaluate(script: String) {
            val m = Regex("""Myspoti\.call\((\d+), "([^"]+)", (.*)\)\.catch""", RegexOption.DOT_MATCHES_ALL)
                .find(script) ?: return
            val id = m.groupValues[1]
            val method = m.groupValues[2]
            val args = m.groupValues[3]
            calls += method to args
            val (ok, payload) = responder(method, args)
            if (ok) {
                messages.emit("""{"type":"result","id":$id,"ok":true,"value":$payload}""")
            } else {
                messages.emit("""{"type":"result","id":$id,"ok":false,"error":"$payload"}""")
            }
        }
    }

    private val time = VirtualTime()
    private lateinit var scope: CoroutineScope

    @BeforeEach
    fun up() {
        AdSchedule.clear()
        scope = time.scope
    }

    @AfterEach
    fun down() {
        AdSchedule.clear()
        scope.cancel()
    }

    private fun trackJson(name: String) =
        """{"kind":"track","uri":"spotify:track:$name","uid":"u$name","name":"$name","durationMs":200000}"""

    private fun item(name: String, uid: String? = "u$name", provider: String = "context") = NowPlaying(
        kind = ItemKind.TRACK,
        uri = "spotify:track:$name",
        uid = uid,
        name = name,
        artists = emptyList(),
        album = null,
        imageUrl = null,
        durationMs = 200_000L,
        provider = provider,
    )

    @Test
    fun `cancelling native play when selecting a second song never leaks fallback play to the web player`() = time.test {
        val host = ProgrammableHost { _, _ -> true to "null" }
        val bridge = Bridge(host, scope, time::now)
        val player = SpotifyPlayer(bridge, scope)
        host.messages.emit("""{"type":"ready"}""")
        time.waitFor("ready", 5_000) { bridge.ready.value }

        val startedFirst = CompletableDeferred<Unit>()
        player.audio = object : AccountAudio {
            override val on: Boolean = true
            override val deviceId: String = "native-dev"
            override suspend fun play(
                contextUri: String,
                trackUri: String?,
                index: Int?,
                positionMs: Long?,
                order: List<String>?,
                shuffle: Boolean?,
            ) {
                if (trackUri == "spotify:track:first") {
                    startedFirst.complete(Unit)
                    kotlinx.coroutines.awaitCancellation()
                }
            }
            override suspend fun pause() {}
            override suspend fun resume() {}
            override suspend fun seek(positionMs: Long) {}
            override suspend fun next() {}
            override suspend fun previous() {}
        }

        val firstJob = scope.launch {
            player.play("spotify:playlist:mix", trackUri = "spotify:track:first")
        }
        startedFirst.await()
        firstJob.cancel(CancellationException("user picked second song"))
        firstJob.join()

        player.play("spotify:playlist:mix", trackUri = "spotify:track:second")
        assertTrue(host.calls.none { it.first == "player.play" }, "cancelled native play must not fall through to web player: ${host.calls}")
    }

    @Test
    fun `addToQueue retries transient missing active device errors`() = time.test {
        var addAttempts = 0
        val host = ProgrammableHost { method, _ ->
            if (method == "queue.add" && ++addAttempts == 1) {
                false to "DEVICE_NOT_FOUND"
            } else {
                true to "null"
            }
        }
        val bridge = Bridge(host, scope, time::now)
        val player = SpotifyPlayer(bridge, scope)
        host.messages.emit("""{"type":"ready"}""")
        time.waitFor("ready", 5_000) { bridge.ready.value }

        player.addToQueue(listOf("spotify:track:queued1"))
        assertEquals(2, addAttempts)
    }

    @Test
    fun `playNext falls back to queue add when queue insert is rejected`() = time.test {
        val initialQueue = """{"current":null,"queued":[],"nextUp":[${trackJson("NextTrack")}]}"""
        val host = ProgrammableHost { method, _ ->
            when (method) {
                "player.queue" -> true to initialQueue
                "queue.insert" -> false to "Insert not supported in autoplay context"
                else -> true to "null"
            }
        }
        val bridge = Bridge(host, scope, time::now)
        val player = SpotifyPlayer(bridge, scope)
        host.messages.emit("""{"type":"ready"}""")
        time.waitFor("ready", 5_000) { bridge.ready.value }
        host.messages.emit("""{"type":"queue","queue":$initialQueue}""")
        time.waitFor("queue", 5_000) { player.queue.value?.nextUp?.isNotEmpty() == true }

        player.playNext(listOf("spotify:track:playNext1"))
        val methods = host.calls.map { it.first }
        assertTrue("queue.insert" in methods && "queue.add" in methods, "expected insert then fallback add: $methods")
    }

    @Test
    fun `skipTo falls back to direct play when queue skipTo rejects stale queue entry`() = time.test {
        val host = ProgrammableHost { method, _ ->
            when (method) {
                "queue.skipTo" -> false to "Track not found in queue"
                "media.state" -> true to """{"paused":false,"muted":false,"level":1,"own":1,"time":0,"active":true}"""
                else -> true to "null"
            }
        }
        val bridge = Bridge(host, scope, time::now)
        val player = SpotifyPlayer(bridge, scope)
        host.messages.emit("""{"type":"ready"}""")
        host.messages.emit(
            """{"type":"state","state":{"track":${trackJson("A")},"contextUri":"spotify:playlist:C","isPaused":true,"isBuffering":false,"repeat":0,"positionMs":0,"timestamp":${time.now()},"restrictions":{}}}""",
        )
        time.waitFor("state", 5_000) { player.state.value?.item?.uri == "spotify:track:A" }

        player.skipTo(item("TargetSong", uid = "stale-uid", provider = "queue"))
        val plays = host.calls.filter { it.first == "player.play" }
        assertEquals(1, plays.size, "expected direct play fallback: ${host.calls}")
        assertTrue("spotify:track:TargetSong" in plays.single().second)
    }
}
