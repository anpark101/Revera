/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * shared/data/listentogether/{JamInvite,PartyModels,ServerClock,PartyPseudonyms,PartyQueueReading}.kt
 * and app/data/listentogether/{ListenTogether,PartySync}.kt (v1.12).
 * Implemented over Revera's OkHttp + kotlinx.serialization + SongPlayer runtime.
 */
package com.music.spotui.listentogether

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.music.spotui.di.Graph
import com.music.spotui.di.SongPlayer
import com.music.spotui.network.ProxyRouter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException
import java.net.URI
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.random.Random

data class JamInviteLink(
    val code: String,
    val serverOrigin: String? = null,
)

object JamInvite {
    const val HOST = "bitchord.kushagrasingh.in"
    const val ORIGIN = "https://$HOST"
    private const val PREFIX = "/invite/"
    private const val CODE_LENGTH = 6

    fun urlFor(code: String, baseUrl: String = ORIGIN): String {
        val origin = originOf(baseUrl) ?: ORIGIN
        return "$origin$PREFIX${code.trim().uppercase(Locale.ROOT)}"
    }

    fun normalizeCode(raw: String): String? {
        val cleaned = raw.trim().uppercase(Locale.ROOT)
        if (cleaned.length != CODE_LENGTH) return null
        if (!cleaned.all { it in 'A'..'Z' || it in '0'..'9' }) return null
        return cleaned
    }

    fun extractCode(input: String): String? {
        normalizeCode(input)?.let { return it }
        val trimmed = input.trim()
        val idx = trimmed.indexOf(PREFIX, ignoreCase = true)
        if (idx >= 0) {
            val after = trimmed.substring(idx + PREFIX.length)
                .takeWhile { it != '/' && it != '?' && it != '#' && !it.isWhitespace() }
            return normalizeCode(after)
        }
        return null
    }

    fun parseUri(uri: Uri?): JamInviteLink? {
        if (uri == null) return null
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme == "http" || scheme == "https") {
            val path = uri.encodedPath ?: return null
            if (!path.startsWith(PREFIX, ignoreCase = true)) return null
            val seg = path.substring(PREFIX.length).substringBefore('/')
            val code = normalizeCode(seg) ?: return null
            val host = uri.host?.lowercase(Locale.ROOT)
            val port = if (uri.port > 0) ":${uri.port}" else ""
            val customOrigin = if (host != null && host != HOST) "$scheme://$host$port" else null
            return JamInviteLink(code = code, serverOrigin = customOrigin)
        }
        return null
    }

    private fun originOf(raw: String): String? = runCatching {
        val u = URI(raw.trim())
        val scheme = u.scheme?.lowercase(Locale.ROOT) ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = u.host ?: return null
        val port = if (u.port > 0) ":${u.port}" else ""
        "$scheme://$host$port"
    }.getOrNull()
}

@Serializable
data class PartyTrack(
    val videoId: String,
    val title: String,
    val artist: String,
    val album: String? = null,
    val durationSec: Int = 0,
    val thumbnailUrl: String? = null,
    val addedBy: String? = null,
)

@Serializable
data class PartyMember(
    val id: String,
    val name: String,
    val isHost: Boolean = false,
    val connected: Boolean = true,
    val joinedAtMs: Long = 0L,
)

@Serializable
data class PartyPlayback(
    val seq: Long = 0L,
    val currentTrack: PartyTrack? = null,
    val isPlaying: Boolean = false,
    val anchorPositionMs: Long = 0L,
    val anchorServerMs: Long = 0L,
    val updatedBy: String = "",
)

@Serializable
data class PartyQueue(
    val seq: Long = 0L,
    val items: List<PartyTrack> = emptyList(),
    val currentIndex: Int = -1,
    val autoplay: Boolean = true,
)

@Serializable
data class PartySnapshot(
    val code: String,
    val hostId: String,
    val maxMembers: Int = 5,
    val hostOnlyControl: Boolean = false,
    val members: List<PartyMember> = emptyList(),
    val playback: PartyPlayback = PartyPlayback(),
    val queue: PartyQueue = PartyQueue(),
    val serverNowMs: Long = 0L,
)

@Serializable
data class PartyMembership(
    val code: String,
    val memberId: String,
    val token: String,
    val isHost: Boolean,
    val snapshot: PartySnapshot,
)

data class PartyActivity(
    val id: Long,
    val actorName: String,
    val summary: String,
    val atElapsedMs: Long,
)

enum class PartyStatus {
    IDLE,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    ERROR,
}

/**
 * Monotonic NTP min-RTT sliding-window clock estimator.
 */
class ServerClock(
    private val localElapsedMs: () -> Long = { SystemClock.elapsedRealtime() },
) {
    private data class Sample(val offsetMs: Long, val rttMs: Long, val recordedAtElapsedMs: Long)

    private val lock = Any()
    private val samples = ArrayDeque<Sample>()

    var bestOffsetMs: Long = 0L
        private set
    var bestRttMs: Long = -1L
        private set
    val hasSync: Boolean
        get() = synchronized(lock) { samples.isNotEmpty() }

    fun recordPong(sentLocalElapsedMs: Long, serverMs: Long, receivedLocalElapsedMs: Long = localElapsedMs()) {
        val rtt = (receivedLocalElapsedMs - sentLocalElapsedMs).coerceAtLeast(0L)
        if (rtt > MAX_ACCEPTABLE_RTT_MS) return
        val midpoint = sentLocalElapsedMs + rtt / 2L
        val offset = serverMs - midpoint
        synchronized(lock) {
            val cutoff = receivedLocalElapsedMs - SAMPLE_TTL_MS
            while (samples.isNotEmpty() && samples.first().recordedAtElapsedMs < cutoff) {
                samples.removeFirst()
            }
            if (samples.size >= WINDOW_SIZE) samples.removeFirst()
            samples.addLast(Sample(offsetMs = offset, rttMs = rtt, recordedAtElapsedMs = receivedLocalElapsedMs))
            val best = samples.minBy { it.rttMs }
            bestOffsetMs = best.offsetMs
            bestRttMs = best.rttMs
        }
    }

    fun serverNowMs(nowElapsedMs: Long = localElapsedMs()): Long =
        nowElapsedMs + bestOffsetMs

    fun partyPositionMs(playback: PartyPlayback, nowElapsedMs: Long = localElapsedMs()): Long {
        if (!playback.isPlaying) return playback.anchorPositionMs.coerceAtLeast(0L)
        if (!hasSync || playback.anchorServerMs <= 0L) return playback.anchorPositionMs.coerceAtLeast(0L)
        val elapsedSinceAnchor = (serverNowMs(nowElapsedMs) - playback.anchorServerMs).coerceAtLeast(0L)
        val raw = (playback.anchorPositionMs + elapsedSinceAnchor).coerceAtLeast(0L)
        val capMs = playback.currentTrack?.durationSec?.takeIf { it > 0 }?.let { it * 1000L }
        return if (capMs != null) raw.coerceAtMost(capMs) else raw
    }

    fun reset() {
        synchronized(lock) {
            samples.clear()
            bestOffsetMs = 0L
            bestRttMs = -1L
        }
    }

    companion object {
        private const val WINDOW_SIZE = 12
        private const val SAMPLE_TTL_MS = 120_000L
        private const val MAX_ACCEPTABLE_RTT_MS = 10_000L
    }
}

object PartyPseudonyms {
    private val ADJECTIVES = listOf(
        "Velvet", "Midnight", "Amber", "Silver", "Golden", "Crimson", "Lunar", "Solar",
        "Cosmic", "Crystal", "Mellow", "Electric", "Neon", "Quiet", "Warm", "Lucid",
    )
    private val NOUNS = listOf(
        "Chord", "Vinyl", "Synth", "Cadence", "Echo", "Groove", "Octave", "Tempo",
        "Harmony", "Fader", "Chorus", "Riff", "Melody", "Pulse", "Timbre", "Resonance",
    )

    fun random(): String = "${ADJECTIVES.random()} ${NOUNS.random()}"
}

object ListenTogether {
    const val DEFAULT_SERVER_URL = "https://bitchord.kushagrasingh.in"
    private const val PREFS = "bitchord_listen_together"
    private const val DRIFT_TOLERANCE_MS = 1_400L

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val clock = ServerClock()

    private fun sp(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun safeSp() = runCatching { sp(Graph.app) }.getOrNull()

    var displayName by mutableStateOf(
        safeSp()?.getString("display_name", null)?.takeIf { it.isNotBlank() } ?: PartyPseudonyms.random(),
    )
        private set
    var customServerUrl by mutableStateOf(safeSp()?.getString("custom_server", "").orEmpty())
        private set

    private val _status = MutableStateFlow(PartyStatus.IDLE)
    val status: StateFlow<PartyStatus> = _status.asStateFlow()

    private val _snapshot = MutableStateFlow<PartySnapshot?>(null)
    val snapshot: StateFlow<PartySnapshot?> = _snapshot.asStateFlow()

    private val _memberId = MutableStateFlow<String?>(null)
    val memberId: StateFlow<String?> = _memberId.asStateFlow()

    private val _isHost = MutableStateFlow(false)
    val isHost: StateFlow<Boolean> = _isHost.asStateFlow()

    private val _activities = MutableStateFlow<List<PartyActivity>>(emptyList())
    val activities: StateFlow<List<PartyActivity>> = _activities.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private var activeToken: String? = null
    private var activeBaseUrl: String = DEFAULT_SERVER_URL
    private var ws: WebSocket? = null
    private var wsLoopJob: Job? = null
    private var localObserverJob: Job? = null
    private var nextActivityId = 1L
    @Volatile private var applyingRemoteState = false

    val inParty: Boolean
        get() = _snapshot.value != null && _status.value != PartyStatus.IDLE

    val canControl: Boolean
        get() {
            val snap = _snapshot.value ?: return false
            return _isHost.value || !snap.hostOnlyControl
        }

    fun setUserDisplayName(context: Context, name: String) {
        val clean = name.trim().take(32).ifBlank { PartyPseudonyms.random() }
        displayName = clean
        sp(context).edit().putString("display_name", clean).apply()
    }

    fun setServerUrl(context: Context, rawUrl: String) {
        val clean = normalizeServerBase(rawUrl).orEmpty()
        customServerUrl = if (rawUrl.isBlank()) "" else clean
        sp(context).edit().putString("custom_server", customServerUrl).apply()
    }

    fun normalizeServerBase(raw: String): String? {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isEmpty()) return null
        if ("?" in trimmed || "#" in trimmed || ".." in trimmed) return null
        val withScheme = if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "https://$trimmed"
        }
        return runCatching {
            val uri = URI(withScheme)
            val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
            if (scheme != "http" && scheme != "https") return null
            if (uri.host.isNullOrBlank()) return null
            withScheme
        }.getOrNull()
    }

    private fun httpClient(): OkHttpClient = ProxyRouter.configureBuilder(
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS),
    ).build()

    suspend fun probeServer(baseUrl: String): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val norm = normalizeServerBase(baseUrl) ?: throw IllegalArgumentException("Invalid server URL")
            val t0 = SystemClock.elapsedRealtime()
            httpClient().newCall(Request.Builder().url("$norm/healthz").get().build()).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("Server health check returned HTTP ${resp.code}")
                val body = resp.body?.string().orEmpty()
                if (!body.contains("ok", ignoreCase = true)) {
                    throw IOException("Unexpected /healthz payload")
                }
            }
            (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L)
        }
    }

    private suspend fun resolveActiveBaseUrl(preferredOrigin: String? = null): String {
        val candidate = preferredOrigin?.let(::normalizeServerBase)
            ?: customServerUrl.takeIf { it.isNotBlank() }?.let(::normalizeServerBase)
        if (candidate != null && probeServer(candidate).isSuccess) {
            return candidate
        }
        return DEFAULT_SERVER_URL
    }

    suspend fun createParty(context: Context): Result<PartyMembership> {
        leaveParty(context)
        _status.value = PartyStatus.CONNECTING
        _lastError.value = null
        return withContext(Dispatchers.IO) {
            runCatching {
                val base = resolveActiveBaseUrl()
                val curTrack = currentPlayerPartyTrack()
                val payload = buildJsonObject {
                    put("name", displayName)
                    put("maxMembers", 5)
                    if (curTrack != null) {
                        put("initialTrack", json.encodeToJsonElement(PartyTrack.serializer(), curTrack))
                    }
                }.toString()
                val req = Request.Builder()
                    .url("$base/api/parties")
                    .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
                val membership = httpClient().newCall(req).execute().use { resp ->
                    val txt = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) throw IOException("Create room failed (HTTP ${resp.code}): ${txt.take(120)}")
                    json.decodeFromString(PartyMembership.serializer(), txt)
                }
                withContext(Dispatchers.Main.immediate) {
                    activateMembership(context, base, membership)
                }
                membership
            }.onFailure { e ->
                withContext(Dispatchers.Main.immediate) {
                    _status.value = PartyStatus.ERROR
                    _lastError.value = e.message ?: "Could not create Jam room"
                }
            }
        }
    }

    suspend fun joinParty(context: Context, rawCodeOrLink: String, serverOrigin: String? = null): Result<PartyMembership> {
        val code = JamInvite.extractCode(rawCodeOrLink)
            ?: return Result.failure(IllegalArgumentException("Enter a 6-character invite code or Jam URL"))
        leaveParty(context)
        _status.value = PartyStatus.CONNECTING
        _lastError.value = null
        return withContext(Dispatchers.IO) {
            runCatching {
                val base = resolveActiveBaseUrl(serverOrigin)
                val storedToken = sp(context).getString("tok_$code", null)
                val payload = buildJsonObject {
                    put("name", displayName)
                }.toString()
                val reqBuilder = Request.Builder()
                    .url("$base/api/parties/$code/join")
                    .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                if (!storedToken.isNullOrBlank()) {
                    reqBuilder.header("Authorization", "Bearer $storedToken")
                }
                val membership = httpClient().newCall(reqBuilder.build()).execute().use { resp ->
                    val txt = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) throw IOException("Join room failed (HTTP ${resp.code}): ${txt.take(120)}")
                    json.decodeFromString(PartyMembership.serializer(), txt)
                }
                withContext(Dispatchers.Main.immediate) {
                    activateMembership(context, base, membership)
                }
                membership
            }.onFailure { e ->
                withContext(Dispatchers.Main.immediate) {
                    _status.value = PartyStatus.ERROR
                    _lastError.value = e.message ?: "Could not join Jam room"
                }
            }
        }
    }

    fun leaveParty(context: Context? = null) {
        val code = _snapshot.value?.code
        val tok = activeToken
        val base = activeBaseUrl
        wsLoopJob?.cancel()
        wsLoopJob = null
        localObserverJob?.cancel()
        localObserverJob = null
        runCatching { ws?.close(1000, "leave") }
        ws = null
        activeToken = null
        clock.reset()
        _snapshot.value = null
        _memberId.value = null
        _isHost.value = false
        _activities.value = emptyList()
        _status.value = PartyStatus.IDLE

        if (!code.isNullOrBlank() && !tok.isNullOrBlank()) {
            context?.let { sp(it).edit().remove("tok_$code").apply() }
            scope.launch(Dispatchers.IO) {
                runCatching {
                    val req = Request.Builder()
                        .url("$base/api/parties/$code/leave")
                        .header("Authorization", "Bearer $tok")
                        .post("{}".toRequestBody("application/json".toMediaType()))
                        .build()
                    httpClient().newCall(req).execute().close()
                }
            }
        }
    }

    fun inviteUrl(): String? {
        val code = _snapshot.value?.code ?: return null
        return JamInvite.urlFor(code, activeBaseUrl)
    }

    private fun activateMembership(context: Context, baseUrl: String, membership: PartyMembership) {
        activeBaseUrl = baseUrl
        activeToken = membership.token
        _memberId.value = membership.memberId
        _isHost.value = membership.isHost
        _snapshot.value = membership.snapshot
        _activities.value = emptyList()
        clock.reset()
        sp(context).edit().putString("tok_${membership.code}", membership.token).apply()
        recordActivity("Room", "Joined room ${membership.code}")
        startWebSocketLoop(membership.code, membership.token)
        startLocalPlaybackMirror()
        applyRemotePlayback(membership.snapshot.playback)
    }

    private fun startWebSocketLoop(code: String, token: String) {
        wsLoopJob?.cancel()
        wsLoopJob = scope.launch {
            var attempt = 0
            while (isActive && activeToken == token) {
                _status.value = if (attempt == 0) PartyStatus.CONNECTING else PartyStatus.RECONNECTING
                val terminal = connectOnce(code, token)
                if (terminal || activeToken != token) break
                val delayMs = (1_000L shl attempt.coerceAtMost(4)).coerceAtMost(15_000L) + Random.nextLong(0, 400)
                attempt++
                delay(delayMs)
            }
        }
    }

    private suspend fun connectOnce(code: String, token: String): Boolean =
        suspendCancellableCoroutine { cont ->
            val wsBase = when {
                activeBaseUrl.startsWith("https://", true) -> "wss://" + activeBaseUrl.substring(8)
                activeBaseUrl.startsWith("http://", true) -> "ws://" + activeBaseUrl.substring(7)
                else -> "wss://$activeBaseUrl"
            }
            val req = Request.Builder()
                .url("$wsBase/ws/parties/$code")
                .header("Authorization", "Bearer $token")
                .build()

            var heartbeatJob: Job? = null
            var finished = false
            fun finish(terminal: Boolean) {
                if (finished) return
                finished = true
                heartbeatJob?.cancel()
                if (cont.isActive) cont.resume(terminal)
            }

            val socket = httpClient().newWebSocket(
                req,
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        scope.launch {
                            _status.value = PartyStatus.CONNECTED
                            _lastError.value = null
                            sendPing(webSocket)
                        }
                        heartbeatJob = scope.launch {
                            var tick = 0
                            while (isActive) {
                                delay(5_000L)
                                sendPing(webSocket)
                                if (tick % 2 == 0) sendReport(webSocket)
                                tick++
                            }
                        }
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        scope.launch {
                            val terminal = handleWsMessage(text)
                            if (terminal) {
                                webSocket.close(1000, "terminal")
                                finish(true)
                            }
                        }
                    }

                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                        webSocket.close(code, reason)
                    }

                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                        finish(code == 4001 || code == 4003 || code == 4004)
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        scope.launch {
                            _lastError.value = t.message
                        }
                        finish(false)
                    }
                },
            )
            ws = socket
            cont.invokeOnCancellation {
                heartbeatJob?.cancel()
                runCatching { socket.close(1000, "cancelled") }
            }
        }

    private fun sendPing(socket: WebSocket) {
        val now = SystemClock.elapsedRealtime()
        val msg = buildJsonObject {
            put("type", "ping")
            put("clientMs", now)
        }.toString()
        socket.send(msg)
    }

    private fun sendReport(socket: WebSocket) {
        val np = SongPlayer.nowPlaying.value
        val playing = Graph.currentSongState.playingState.value
        val msg = buildJsonObject {
            put("type", "report")
            put("positionMs", np.positionMs)
            put("isPlaying", playing)
        }.toString()
        socket.send(msg)
    }

    private fun handleWsMessage(raw: String): Boolean {
        val obj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return false
        val type = obj["type"]?.jsonPrimitive?.contentOrNull ?: return false
        when (type) {
            "welcome" -> {
                obj["snapshot"]?.let { el ->
                    runCatching { json.decodeFromJsonElement(PartySnapshot.serializer(), el) }.getOrNull()?.let { snap ->
                        _snapshot.value = snap
                        updateHostStatus(snap)
                        applyRemotePlayback(snap.playback)
                    }
                }
            }
            "pong" -> {
                val sent = obj["clientMs"]?.jsonPrimitive?.longOrNull ?: return false
                val serverMs = obj["serverMs"]?.jsonPrimitive?.longOrNull ?: return false
                clock.recordPong(sentLocalElapsedMs = sent, serverMs = serverMs)
            }
            "state" -> {
                val pbEl = obj["playback"] ?: return false
                val pb = runCatching { json.decodeFromJsonElement(PartyPlayback.serializer(), pbEl) }.getOrNull() ?: return false
                val cur = _snapshot.value ?: return false
                if (pb.seq >= cur.playback.seq) {
                    _snapshot.value = cur.copy(playback = pb)
                    if (pb.updatedBy != _memberId.value) {
                        applyRemotePlayback(pb)
                    }
                }
            }
            "queue" -> {
                val qEl = obj["queue"] ?: return false
                val q = runCatching { json.decodeFromJsonElement(PartyQueue.serializer(), qEl) }.getOrNull() ?: return false
                val cur = _snapshot.value ?: return false
                if (q.seq >= cur.queue.seq) {
                    _snapshot.value = cur.copy(queue = q)
                }
            }
            "members" -> {
                val cur = _snapshot.value ?: return false
                val list = obj["members"]?.jsonArray?.mapNotNull { el ->
                    runCatching { json.decodeFromJsonElement(PartyMember.serializer(), el) }.getOrNull()
                } ?: cur.members
                val hostId = obj["hostId"]?.jsonPrimitive?.contentOrNull ?: cur.hostId
                val hostOnly = obj["hostOnlyControl"]?.jsonPrimitive?.booleanOrNull ?: cur.hostOnlyControl
                val next = cur.copy(members = list, hostId = hostId, hostOnlyControl = hostOnly)
                _snapshot.value = next
                updateHostStatus(next)
            }
            "activity" -> {
                val actor = obj["actorName"]?.jsonPrimitive?.contentOrNull ?: "Member"
                val summary = obj["summary"]?.jsonPrimitive?.contentOrNull
                    ?: obj["action"]?.jsonPrimitive?.contentOrNull
                    ?: "updated playback"
                recordActivity(actor, summary)
            }
            "error" -> {
                val code = obj["code"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val message = obj["message"]?.jsonPrimitive?.contentOrNull ?: code
                _lastError.value = message
                if (code == "bad_token" || code == "no_such_party") {
                    leaveParty()
                    _status.value = PartyStatus.ERROR
                    return true
                }
            }
            "bye" -> {
                val reason = obj["reason"]?.jsonPrimitive?.contentOrNull.orEmpty()
                leaveParty()
                if (reason == "kicked") {
                    _lastError.value = "You were removed from the Jam room by the host."
                    _status.value = PartyStatus.ERROR
                }
                return true
            }
        }
        return false
    }

    private fun updateHostStatus(snap: PartySnapshot) {
        val me = _memberId.value
        _isHost.value = me != null && snap.hostId == me
    }

    private fun recordActivity(actor: String, summary: String) {
        val entry = PartyActivity(
            id = nextActivityId++,
            actorName = actor,
            summary = summary,
            atElapsedMs = SystemClock.elapsedRealtime(),
        )
        _activities.value = (listOf(entry) + _activities.value).take(30)
    }

    private fun startLocalPlaybackMirror() {
        localObserverJob?.cancel()
        localObserverJob = scope.launch {
            var lastTrackId = Graph.currentSongState.songId.value
            var lastPlaying = Graph.currentSongState.playingState.value
            while (isActive && inParty) {
                delay(650L)
                if (applyingRemoteState || !canControl) continue
                val curTrack = currentPlayerPartyTrack()
                val curPlaying = Graph.currentSongState.playingState.value
                if (curTrack != null && curTrack.videoId != lastTrackId && curTrack.videoId.isNotBlank()) {
                    lastTrackId = curTrack.videoId
                    sendSetTrack(curTrack, SongPlayer.nowPlaying.value.positionMs, curPlaying)
                } else if (curPlaying != lastPlaying) {
                    lastPlaying = curPlaying
                    if (curPlaying) {
                        sendPlay(SongPlayer.nowPlaying.value.positionMs)
                    } else {
                        sendPause(SongPlayer.nowPlaying.value.positionMs)
                    }
                }
            }
        }
    }

    private fun applyRemotePlayback(playback: PartyPlayback) {
        applyingRemoteState = true
        try {
            val remoteTrack = playback.currentTrack
            val localId = Graph.currentSongState.songId.value
            val targetPos = clock.partyPositionMs(playback)
            var startedNewTrack = false
            if (remoteTrack != null && remoteTrack.videoId.isNotBlank() && remoteTrack.videoId != localId) {
                val uri = when {
                    remoteTrack.videoId.startsWith("spotify:") -> remoteTrack.videoId
                    remoteTrack.videoId.length == 22 && remoteTrack.videoId.all { it.isLetterOrDigit() } ->
                        "spotify:track:${remoteTrack.videoId}"
                    else -> null
                }
                if (uri != null) {
                    SongPlayer.playSong(
                        song = uri,
                        positionMs = targetPos.takeIf { it > 0L },
                        alone = true,
                    )
                    startedNewTrack = true
                }
            }
            if (!startedNewTrack) {
                val localPos = SongPlayer.nowPlaying.value.positionMs
                if (abs(targetPos - localPos) > DRIFT_TOLERANCE_MS && targetPos >= 0L) {
                    SongPlayer.seekTo(targetPos)
                }
            }
            val localPlaying = Graph.currentSongState.playingState.value
            if (playback.isPlaying != localPlaying) {
                if (playback.isPlaying) {
                    SongPlayer.play(by = "listen together")
                } else {
                    SongPlayer.pause(by = "listen together")
                }
            }
        } finally {
            scope.launch {
                delay(800L)
                applyingRemoteState = false
            }
        }
    }

    fun currentPlayerPartyTrack(): PartyTrack? {
        val state = Graph.currentSongState
        val title = state.title.value.trim()
        if (title.isBlank()) return null
        val np = SongPlayer.nowPlaying.value
        val id = state.songId.value.ifBlank { np.uri.substringAfterLast(':') }
        if (id.isBlank()) return null
        return PartyTrack(
            videoId = id,
            title = title,
            artist = state.singer.value,
            album = np.albumName.takeIf { it.isNotBlank() },
            durationSec = (np.durationMs / 1000L).toInt().coerceAtLeast(0),
            thumbnailUrl = state.coverUri.value.takeIf { it.isNotBlank() },
            addedBy = displayName,
        )
    }

    // --- Control actions ---

    private fun sendControl(action: String, extra: (MutableMap<String, JsonElement>) -> Unit = {}) {
        val socket = ws ?: return
        val map = LinkedHashMap<String, JsonElement>()
        map["type"] = JsonPrimitive("control")
        map["action"] = JsonPrimitive(action)
        extra(map)
        socket.send(JsonObject(map).toString())
    }

    fun sendPlay(positionMs: Long = SongPlayer.nowPlaying.value.positionMs) {
        if (!canControl) return
        sendControl("play") { it["positionMs"] = JsonPrimitive(positionMs.coerceAtLeast(0L)) }
    }

    fun sendPause(positionMs: Long = SongPlayer.nowPlaying.value.positionMs) {
        if (!canControl) return
        sendControl("pause") { it["positionMs"] = JsonPrimitive(positionMs.coerceAtLeast(0L)) }
    }

    fun sendSeek(positionMs: Long) {
        if (!canControl) return
        sendControl("seek") { it["positionMs"] = JsonPrimitive(positionMs.coerceAtLeast(0L)) }
    }

    fun sendNext() {
        if (!canControl) return
        sendControl("next")
    }

    fun sendPrevious() {
        if (!canControl) return
        sendControl("previous")
    }

    fun sendSetTrack(track: PartyTrack, positionMs: Long = 0L, isPlaying: Boolean = true) {
        if (!canControl) return
        sendControl("setTrack") {
            it["track"] = json.encodeToJsonElement(PartyTrack.serializer(), track)
            it["positionMs"] = JsonPrimitive(positionMs.coerceAtLeast(0L))
            it["isPlaying"] = JsonPrimitive(isPlaying)
        }
    }

    fun sendQueueAdd(track: PartyTrack, playNext: Boolean = false) {
        if (!canControl) return
        sendControl("queueAdd") {
            it["track"] = json.encodeToJsonElement(PartyTrack.serializer(), track)
            it["playNext"] = JsonPrimitive(playNext)
        }
    }

    fun sendSetHostOnlyControl(enabled: Boolean) {
        if (!_isHost.value) return
        sendControl("setHostOnlyControl") {
            it["hostOnlyControl"] = JsonPrimitive(enabled)
        }
    }

    fun sendKick(targetMemberId: String) {
        if (!_isHost.value) return
        sendControl("kick") {
            it["memberId"] = JsonPrimitive(targetMemberId)
        }
    }
}
