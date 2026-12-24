package com.music.spotui.network

import com.music.spotui.data.api.ArtistSignatureRepository
import com.music.spotui.listentogether.JamInvite
import com.music.spotui.listentogether.PartyPlayback
import com.music.spotui.listentogether.PartyTrack
import com.music.spotui.listentogether.ServerClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Proxy

class NetworkAndListenTogetherTest {

    @Test
    fun proxyConfig_validatesHostsPortsAndRedactsCredentials() {
        val disabled = ProxyConfig(enabled = false, host = "", port = 0)
        assertNull(disabled.validationError())
        assertFalse(disabled.isUsable)

        val missingHost = ProxyConfig(enabled = true, host = "  ", port = 1080)
        assertEquals(ProxyValidationError.HOST_REQUIRED, missingHost.validationError())

        val badIpv4 = ProxyConfig(enabled = true, host = "999.1.2.3", port = 1080)
        assertEquals(ProxyValidationError.HOST_INVALID, badIpv4.validationError())

        val badPort = ProxyConfig(enabled = true, host = "proxy.example.com", port = 70000)
        assertEquals(ProxyValidationError.PORT_INVALID, badPort.validationError())

        val validSocks = ProxyConfig(
            enabled = true,
            protocol = ProxyProtocol.SOCKS5,
            host = "[::1]",
            port = 1080,
            username = "alice",
            password = "secretPassword123",
        )
        assertNull(validSocks.validationError())
        assertTrue(validSocks.isUsable)
        assertEquals(Proxy.Type.SOCKS, validSocks.toJavaProxy().type())
        assertFalse(validSocks.toString().contains("secretPassword123"))
        assertFalse(validSocks.toString().contains("alice"))
    }

    @Test
    fun webDavConfig_normalizesUrlsAndParsesMultiStatusXml() {
        assertEquals("https://nas.local/music", WebDavConfig.normalizeUrl("nas.local/music/"))
        assertTrue(WebDavConfig.isConfigured("https://cloud.example.com/remote.php/dav/files/u/Music"))
        assertTrue(WebDavConfig.isAudioFile("01 - Track.FLAC"))
        assertFalse(WebDavConfig.isAudioFile("notes.txt"))

        val xml = """<?xml version="1.0" encoding="utf-8"?>
<d:multistatus xmlns:d="DAV:">
  <d:response>
    <d:href>/music/</d:href>
    <d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat>
  </d:response>
  <d:response>
    <d:href>/music/Artist%20-%20Song.flac</d:href>
    <d:propstat><d:prop><d:displayname>Artist - Song.flac</d:displayname><d:resourcetype/></d:prop></d:propstat>
  </d:response>
  <d:response>
    <d:href>/music/Subfolder/</d:href>
    <d:propstat><d:prop><d:displayname>Subfolder</d:displayname><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat>
  </d:response>
</d:multistatus>""".toByteArray(Charsets.UTF_8)

        val entries = WebDavClient.parsePropfindXml("https://nas.example.com/music", xml)
        assertEquals(2, entries.size)
        val audio = entries.first { !it.isCollection }
        assertEquals("https://nas.example.com/music/Artist%20-%20Song.flac", audio.url)
        assertEquals("Artist - Song.flac", audio.displayName)
        val sub = entries.first { it.isCollection }
        assertTrue(sub.isCollection)
    }

    @Test
    fun jamInvite_extractsAndFormatsSixCharCodes() {
        assertEquals("AB12CD", JamInvite.extractCode("  ab12cd "))
        assertEquals(
            "ZX98QP",
            JamInvite.extractCode("Join my room: https://bitchord.kushagrasingh.in/invite/zx98qp?from=share"),
        )
        assertNull(JamInvite.extractCode("too-long-code"))
        assertEquals(
            "https://bitchord.kushagrasingh.in/invite/K7M4P2",
            JamInvite.urlFor("k7m4p2"),
        )
    }

    @Test
    fun serverClock_picksMinRttSampleAndAdvancesPartyPosition() {
        var now = 1_000L
        val clock = ServerClock { now }
        // Noisy high-RTT sample (RTT = 400ms)
        clock.recordPong(sentLocalElapsedMs = 1_000L, serverMs = 50_500L, receivedLocalElapsedMs = 1_400L)
        // Clean low-RTT sample (RTT = 40ms -> midpoint = 2_020, server = 51_020 -> offset = +49_000)
        clock.recordPong(sentLocalElapsedMs = 2_000L, serverMs = 51_020L, receivedLocalElapsedMs = 2_040L)

        assertEquals(40L, clock.bestRttMs)
        assertEquals(49_000L, clock.bestOffsetMs)

        now = 5_000L // serverNow = 54_000
        val playing = PartyPlayback(
            seq = 3,
            currentTrack = PartyTrack(videoId = "abc", title = "Song", artist = "Artist", durationSec = 180),
            isPlaying = true,
            anchorPositionMs = 10_000L,
            anchorServerMs = 52_000L,
        )
        // 2_000ms elapsed since anchor -> 12_000ms
        assertEquals(12_000L, clock.partyPositionMs(playing, now))

        val paused = playing.copy(isPlaying = false)
        assertEquals(10_000L, clock.partyPositionMs(paused, now))
    }

    @Test
    fun artistSignatureRepository_validatesBaseUrls() {
        assertEquals("https://sig.example.com", ArtistSignatureRepository.normalizeBaseUrl(" https://sig.example.com/ "))
        assertTrue(ArtistSignatureRepository.isValidBaseUrl("https://sig.example.com"))
        assertFalse(ArtistSignatureRepository.isValidBaseUrl("ftp://sig.example.com"))
        assertNull(ArtistSignatureRepository.effectiveBaseUrl(enabled = false, baseUrl = "https://sig.example.com"))
    }
}
