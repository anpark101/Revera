/* SPDX-License-Identifier: GPL-3.0-only */
package app.myspoti.spotify

import app.myspoti.spotify.bridge.AdSchedule
import app.myspoti.spotify.bridge.Bridge
import app.myspoti.spotify.bridge.BridgeHost
import app.myspoti.spotify.bridge.PageDevice
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LostDeviceRecoveryTest {
    private val wasReported = PageDevice.reported
    private val wasJoined = PageDevice.joined.value
    private val wasLostAt = PageDevice.commandLostAt
    private val time = VirtualTime()
    private class Host : BridgeHost {
        override val messages = MutableSharedFlow<String>(extraBufferCapacity = 64)
        val calls = mutableListOf<Pair<String, String>>()
        override suspend fun evaluate(script: String) {
            val m = Regex("""Myspoti\.call\((\d+), "([^"]+)", (.*)\)\.catch""", RegexOption.DOT_MATCHES_ALL).find(script) ?: return
            calls += m.groupValues[2] to m.groupValues[3]
            messages.emit("""{"type":"result","id":${m.groupValues[1]},"ok":true,"value":null}""")
        }
    }
    private val host = Host()
    private val bridge = Bridge(host, time.scope, time::now)
    private val player = SpotifyPlayer(bridge, time.scope)
    private var reloads = 0

    @AfterEach fun cleanup() {
        PageDevice.pageGone()
        if (wasJoined) PageDevice.joined()
        PageDevice.reported = wasReported
        PageDevice.commandLostAt = wasLostAt
        AdSchedule.clear()
    }

    private suspend fun start(paused: Boolean = false) {
        AdSchedule.clear()
        host.messages.emit("""{"type":"ready"}""")
        time.waitFor("ready", 1_000) { bridge.ready.value }
        PageDevice.joined()
        host.messages.emit("""{"type":"state","state":{"track":{"kind":"track","uri":"spotify:track:A","name":"A","durationMs":200000},"contextUri":"spotify:playlist:C","isPaused":$paused,"isBuffering":false,"positionMs":42000,"timestamp":${time.now()},"restrictions":{}}}""")
        time.waitFor("state", 1_000) { player.state.value?.item != null }
        player.reloadHost = {
            reloads++
            bridge.pageGone()
            time.scope.launch {
                delay(300)
                PageDevice.joined()
                host.messages.emit("""{"type":"ready"}""")
                host.messages.emit("""{"type":"state","state":null}""")
            }
        }
    }

    @Test fun `lost live device reloads and restores the current song`() = time.test {
        start()
        PageDevice.commandLost(time.now())
        time.waitFor("reload", 5_000) { reloads == 1 }
        time.waitFor("restore", 10_000) { host.calls.any { it.first == "player.play" } }
        assertTrue("spotify:track:A" in host.calls.first { it.first == "player.play" }.second)
        // Another burst of 404s cannot cause a reload loop.
        repeat(5) { PageDevice.commandLost(time.now()); delay(1_500) }
        assertEquals(1, reloads)
    }

    @Test fun `registration arriving during grace avoids a reload`() = time.test {
        start()
        PageDevice.commandLost(time.now())
        assertTrue(!PageDevice.joined.value)
        delay(300)
        PageDevice.joined()
        delay(1_500)
        assertEquals(0, reloads)
    }

    @Test fun `pause during device recovery prevents automatic playback`() = time.test {
        start()
        PageDevice.commandLost(time.now())
        delay(200)
        player.pause()
        delay(2_000)
        assertEquals(0, reloads)
        assertTrue(host.calls.none { it.first == "player.play" })
    }

    @Test fun `pause during reload holds failed pick until explicit resume`() = time.test {
        start()
        player.play("spotify:playlist:C", "spotify:track:B")
        PageDevice.commandLost(time.now())
        time.waitFor("reload", 5_000) { reloads == 1 }
        player.pause()
        delay(3_000)
        assertEquals(1, host.calls.count { it.first == "player.play" })
        player.resume()
        time.waitFor("explicit resume", 10_000) { host.calls.count { it.first == "player.play" } == 2 }
        assertTrue("spotify:track:B" in host.calls.last { it.first == "player.play" }.second)
    }

    @Test fun `explicit remote playback and recovery holds prevent local restoration`() = time.test {
        start()
        player.remoteControl = true
        PageDevice.commandLost(time.now())
        delay(1_500)
        assertEquals(0, reloads)
        player.remoteControl = false
        player.recoveryHeld = { true }
        PageDevice.commandLost(time.now())
        delay(1_500)
        assertEquals(0, reloads)
    }

    @Test fun `failed resume repairs a device even when the last state was paused`() = time.test {
        start(paused = true)
        player.resume()
        PageDevice.commandLost(time.now())
        time.waitFor("reload", 5_000) { reloads == 1 }
        time.waitFor("restore", 10_000) { host.calls.any { it.first == "player.play" } }
        assertTrue("spotify:track:A" in host.calls.first { it.first == "player.play" }.second)
    }

    @Test fun `failed pick is restored instead of stale page track`() = time.test {
        start()
        player.play("spotify:playlist:C", "spotify:track:B")
        PageDevice.commandLost(time.now())
        time.waitFor("reload", 5_000) { reloads == 1 }
        time.waitFor("restore", 10_000) { host.calls.count { it.first == "player.play" } >= 2 }
        assertTrue("spotify:track:B" in host.calls.last { it.first == "player.play" }.second)
    }
}
