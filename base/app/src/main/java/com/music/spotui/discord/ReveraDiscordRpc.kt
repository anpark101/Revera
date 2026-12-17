/*
 * Clean-room Discord Gateway v10 Rich Presence integration for Revera, inspired by
 * BitChord's Discord presence settings & layout (GPL-3.0-or-later).
 */
package com.music.spotui.discord

import android.content.Context
import android.os.Build
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.music.spotui.data.preferences.EqualizerPref
import com.music.spotui.di.Graph
import com.music.spotui.di.LocalPlayer
import com.music.spotui.di.NerdStats
import com.music.spotui.di.SongPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

private const val DISCORD_PREF = "discord_rpc_prefs"

private fun discordPrefs(c: Context) = c.getSharedPreferences(DISCORD_PREF, Context.MODE_PRIVATE)
private fun safeDiscordPrefs() = runCatching { discordPrefs(Graph.app) }.getOrNull()

object DiscordPrefs {
    const val DEFAULT_APP_ID = "1543679166967193620"
    const val DEFAULT_BUTTON_1 = "Listen Along"
    const val DEFAULT_BUTTON_2 = "Get Revera"
    const val BUTTON_LABEL_MAX = 32

    var enabled by mutableStateOf(safeDiscordPrefs()?.getBoolean("rpc_enabled", false) ?: false)
        private set
    var token by mutableStateOf(safeDiscordPrefs()?.getString("discord_token", "").orEmpty())
        private set
    var username by mutableStateOf(safeDiscordPrefs()?.getString("discord_username", "").orEmpty())
        private set
    var displayName by mutableStateOf(safeDiscordPrefs()?.getString("discord_display_name", "").orEmpty())
        private set
    var useTrackAsStatus by mutableStateOf(safeDiscordPrefs()?.getBoolean("use_track_details", false) ?: false)
        private set
    var showAudioQuality by mutableStateOf(safeDiscordPrefs()?.getBoolean("show_audio_quality", true) ?: true)
        private set
    var status by mutableStateOf(safeDiscordPrefs()?.getString("presence_status", "online") ?: "online")
        private set
    var customActivityName by mutableStateOf(safeDiscordPrefs()?.getString("activity_name", "").orEmpty())
        private set
    var showButtons by mutableStateOf(safeDiscordPrefs()?.getBoolean("show_buttons", true) ?: true)
        private set
    var button1Text by mutableStateOf(safeDiscordPrefs()?.getString("button1_text", "").orEmpty())
        private set
    var button2Text by mutableStateOf(safeDiscordPrefs()?.getString("button2_text", "").orEmpty())
        private set

    var gatewayConnected by mutableStateOf(false)
        internal set

    val isSignedIn: Boolean get() = token.isNotBlank()

    fun setAccount(c: Context, rawToken: String, user: String, name: String) {
        token = rawToken.trim().removePrefix("Bearer ").trim()
        username = user.trim()
        displayName = name.trim()
        enabled = token.isNotBlank()
        discordPrefs(c).edit()
            .putString("discord_token", token)
            .putString("discord_username", username)
            .putString("discord_display_name", displayName)
            .putBoolean("rpc_enabled", enabled)
            .apply()
        DiscordPresenceManager.refreshNow()
    }

    fun disconnect(c: Context) {
        token = ""
        username = ""
        displayName = ""
        enabled = false
        discordPrefs(c).edit()
            .remove("discord_token")
            .remove("discord_username")
            .remove("discord_display_name")
            .putBoolean("rpc_enabled", false)
            .apply()
        DiscordPresenceManager.stopSession()
    }

    fun setEnabled(c: Context, on: Boolean) {
        enabled = on && token.isNotBlank()
        discordPrefs(c).edit().putBoolean("rpc_enabled", enabled).apply()
        if (enabled) DiscordPresenceManager.refreshNow() else DiscordPresenceManager.clearPresence()
    }

    fun setUseTrackAsStatus(c: Context, on: Boolean) {
        useTrackAsStatus = on
        discordPrefs(c).edit().putBoolean("use_track_details", on).apply()
        DiscordPresenceManager.refreshNow()
    }

    fun setShowAudioQuality(c: Context, on: Boolean) {
        showAudioQuality = on
        discordPrefs(c).edit().putBoolean("show_audio_quality", on).apply()
        DiscordPresenceManager.refreshNow()
    }

    fun setStatus(c: Context, value: String) {
        status = value
        discordPrefs(c).edit().putString("presence_status", value).apply()
        DiscordPresenceManager.refreshNow()
    }

    fun setCustomActivityName(c: Context, value: String) {
        customActivityName = value.trim()
        discordPrefs(c).edit().putString("activity_name", customActivityName).apply()
        DiscordPresenceManager.refreshNow()
    }

    fun setShowButtons(c: Context, on: Boolean) {
        showButtons = on
        discordPrefs(c).edit().putBoolean("show_buttons", on).apply()
        DiscordPresenceManager.refreshNow()
    }

    fun setButton1Text(c: Context, value: String) {
        button1Text = value
        discordPrefs(c).edit().putString("button1_text", value).apply()
        DiscordPresenceManager.refreshNow()
    }

    fun setButton2Text(c: Context, value: String) {
        button2Text = value
        discordPrefs(c).edit().putString("button2_text", value).apply()
        DiscordPresenceManager.refreshNow()
    }

    /**
     * BitChord v1.11 Discord button label formatter: expands `{song_name}`, `{artist_name}`,
     * `{album_name}`, falls back when empty, and truncates by Unicode code point to 32 chars
     * so surrogate-pair emoji are never split and Discord never drops the entire Rich Presence card.
     */
    fun buttonLabel(
        template: String,
        songTitle: String,
        artistName: String,
        albumName: String,
    ): String? {
        if (template.isBlank()) return null
        return buttonLabel(template, "", songTitle, artistName, albumName).takeIf { it.isNotBlank() }
    }

    fun buttonLabel(
        template: String,
        fallback: String,
        songTitle: String,
        artistName: String,
        albumName: String,
    ): String {
        val resolved = template.ifEmpty { fallback }
            .replace("{song_name}", songTitle)
            .replace("{artist_name}", artistName)
            .replace("{album_name}", albumName)
            .trim()
        if (resolved.isEmpty()) return fallback
        if (resolved.codePointCount(0, resolved.length) <= BUTTON_LABEL_MAX) return resolved
        val end = resolved.offsetByCodePoints(0, BUTTON_LABEL_MAX - 1)
        return resolved.substring(0, end).trimEnd() + "…"
    }
}

private val discordHttp: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .pingInterval(25, TimeUnit.SECONDS)
        .build()
}

object DiscordApiHelper {
    private const val USER_AGENT = "Discord-Android/314013;RNA"
    private val assetCache = LruCache<String, String>(96)

    data class DiscordProfile(val username: String, val globalName: String)

    suspend fun verifyToken(rawToken: String): Result<DiscordProfile> = withContext(Dispatchers.IO) {
        runCatching {
            val clean = rawToken.trim().removePrefix("Bearer ").trim()
            require(clean.isNotBlank()) { "Discord token is empty" }
            val req = Request.Builder()
                .url("https://discord.com/api/v9/users/@me")
                .header("Authorization", clean)
                .header("User-Agent", USER_AGENT)
                .get()
                .build()
            discordHttp.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Discord rejected token (HTTP ${resp.code})")
                val json = JSONObject(resp.body?.string().orEmpty())
                val user = json.getString("username")
                val global = json.optString("global_name", user).ifBlank { user }
                DiscordProfile(username = user, globalName = global)
            }
        }
    }

    suspend fun resolveExternalAsset(token: String, imageUrl: String): String? = withContext(Dispatchers.IO) {
        if (imageUrl.isBlank() || !imageUrl.startsWith("http")) return@withContext null
        assetCache.get(imageUrl)?.let { return@withContext it }
        runCatching {
            val payload = JSONObject().put("urls", JSONArray().put(imageUrl)).toString()
            val req = Request.Builder()
                .url("https://discord.com/api/v9/applications/${DiscordPrefs.DEFAULT_APP_ID}/external-assets")
                .header("Authorization", token)
                .header("User-Agent", USER_AGENT)
                .header("Content-Type", "application/json")
                .post(payload.toRequestBody("application/json".toMediaType()))
                .build()
            discordHttp.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val arr = JSONArray(resp.body?.string().orEmpty())
                val path = arr.optJSONObject(0)?.optString("external_asset_path").orEmpty()
                if (path.isNotBlank()) {
                    val mp = "mp:$path"
                    assetCache.put(imageUrl, mp)
                    mp
                } else null
            }
        }.getOrNull()
    }
}

/**
 * Maintains a single resilient WebSocket connection to Discord Gateway v10 and publishes
 * Revera's live Rich Presence whenever the playing track or play/pause state changes.
 */
object DiscordPresenceManager {
    private const val DEFAULT_GATEWAY = "wss://gateway.discord.gg/?v=10&encoding=json"

    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + kotlinx.coroutines.CoroutineExceptionHandler { _, t ->
            app.myspoti.host.android.AppLog.d("discord: coroutine error ${t.javaClass.simpleName}: ${t.message}")
        },
    )
    private var started = false

    @Volatile private var socket: WebSocket? = null
    @Volatile private var sessionReady = false
    @Volatile private var sessionId: String? = null
    @Volatile private var resumeUrl: String? = null
    private val lastSeq = AtomicInteger(-1)
    private val awaitingAck = AtomicBoolean(false)
    private val connecting = AtomicBoolean(false)
    private var heartbeatJob: Job? = null
    private var reconnectJob: Job? = null
    @Volatile private var lastPresencePayload: String? = null

    private data class PresenceTrack(
        val uri: String,
        val title: String,
        val artist: String,
        val album: String,
        val coverUrl: String,
        val playing: Boolean,
    )

    fun start() {
        if (started) return
        started = true
        scope.launch(Dispatchers.Main.immediate) {
            snapshotFlow {
                val st = Graph.currentSongState
                PresenceTrack(
                    uri = SongPlayer.nowPlaying.value.uri,
                    title = st.title.value,
                    artist = st.singer.value,
                    album = st.album.value,
                    coverUrl = st.coverUri.value,
                    playing = st.playingState.value,
                )
            }
                .distinctUntilChanged()
                .collect { frame ->
                    pushTrack(frame)
                }
        }
    }

    fun refreshNow() {
        val st = runCatching { Graph.currentSongState }.getOrNull() ?: return
        pushTrack(
            PresenceTrack(
                uri = SongPlayer.nowPlaying.value.uri,
                title = st.title.value,
                artist = st.singer.value,
                album = st.album.value,
                coverUrl = st.coverUri.value,
                playing = st.playingState.value,
            ),
        )
    }

    fun clearPresence() {
        val emptyPresence = JSONObject()
            .put("op", 3)
            .put(
                "d",
                JSONObject()
                    .put("since", JSONObject.NULL)
                    .put("activities", JSONArray())
                    .put("status", DiscordPrefs.status)
                    .put("afk", false),
            )
            .toString()
        lastPresencePayload = emptyPresence
        socket?.send(emptyPresence)
    }

    fun stopSession() {
        clearPresence()
        heartbeatJob?.cancel()
        reconnectJob?.cancel()
        sessionReady = false
        sessionId = null
        resumeUrl = null
        socket?.close(1000, "Signed out")
        socket = null
        setUiConnected(false)
    }

    private fun pushTrack(frame: PresenceTrack) {
        if (!DiscordPrefs.enabled || !DiscordPrefs.isSignedIn) return
        if (!frame.playing || frame.title.isBlank()) {
            clearPresence()
            return
        }
        scope.launch {
            ensureConnected()
            val token = DiscordPrefs.token
            if (token.isBlank()) return@launch
            val mpImage = DiscordApiHelper.resolveExternalAsset(token, frame.coverUrl)
            val nowMs = System.currentTimeMillis()
            val posMs = SongPlayer.getCurrentPosition().coerceAtLeast(0L)
            val durMs = SongPlayer.getDuration().coerceAtLeast(0L)
            val speed = if (LocalPlayer.active.value) EqualizerPref.speed.coerceAtLeast(0.5f) else 1.0f
            val startMs = nowMs - (posMs / speed).toLong()
            val endMs = if (durMs > posMs) nowMs + ((durMs - posMs) / speed).toLong() else 0L

            val activityName = DiscordPrefs.buttonLabel(
                DiscordPrefs.customActivityName,
                "Revera",
                frame.title,
                frame.artist,
                frame.album,
            )
            val titleText = if (speed != 1.0f) {
                "${frame.title} [${String.format(Locale.US, "%.2fx", speed)}]"
            } else {
                frame.title
            }
            val stats = NerdStats.current.value
            val largeText = when {
                DiscordPrefs.showAudioQuality && stats.qualityBadge != null -> stats.compactLine()
                frame.album.isNotBlank() -> frame.album
                else -> "Revera"
            }

            val listenUrl = when {
                frame.uri.startsWith("spotify:track:") -> "https://open.spotify.com/track/${frame.uri.removePrefix("spotify:track:")}"
                frame.uri.startsWith("ytm:video:") -> "https://music.youtube.com/watch?v=${frame.uri.removePrefix("ytm:video:")}"
                else -> "https://github.com/anpark101/Revera"
            }

            val activity = JSONObject().apply {
                put("name", activityName)
                put("type", 2) // 2 = Listening
                put("application_id", DiscordPrefs.DEFAULT_APP_ID)
                put("details", titleText)
                put("state", frame.artist.ifBlank { "Unknown Artist" })
                put("status_display_type", if (DiscordPrefs.useTrackAsStatus) 2 else 1)
                put("timestamps", JSONObject().apply {
                    put("start", startMs)
                    if (endMs > startMs) put("end", endMs)
                })
                put("assets", JSONObject().apply {
                    if (mpImage != null) put("large_image", mpImage)
                    put("large_text", largeText)
                })
                if (DiscordPrefs.showButtons) {
                    val label1 = DiscordPrefs.buttonLabel(
                        DiscordPrefs.button1Text,
                        DiscordPrefs.DEFAULT_BUTTON_1,
                        frame.title,
                        frame.artist,
                        frame.album,
                    )
                    val label2 = DiscordPrefs.buttonLabel(
                        DiscordPrefs.button2Text,
                        DiscordPrefs.DEFAULT_BUTTON_2,
                        frame.title,
                        frame.artist,
                        frame.album,
                    )
                    put("buttons", JSONArray().put(label1).put(label2))
                    put(
                        "metadata",
                        JSONObject().put(
                            "button_urls",
                            JSONArray().put(listenUrl).put("https://github.com/anpark101/Revera"),
                        ),
                    )
                }
            }

            val payload = JSONObject()
                .put("op", 3)
                .put(
                    "d",
                    JSONObject()
                        .put("since", nowMs)
                        .put("activities", JSONArray().put(activity))
                        .put("status", DiscordPrefs.status)
                        .put("afk", false),
                )
                .toString()

            lastPresencePayload = payload
            if (sessionReady) {
                socket?.send(payload)
            }
        }
    }

    private fun ensureConnected() {
        if (socket != null || !DiscordPrefs.enabled || !DiscordPrefs.isSignedIn) return
        if (!connecting.compareAndSet(false, true)) return
        val url = resumeUrl?.let { if (it.contains("?")) it else "$it/?v=10&encoding=json" } ?: DEFAULT_GATEWAY
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Discord-Android/314013;RNA")
            .build()
        socket = discordHttp.newWebSocket(
            req,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    connecting.set(false)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    handleGatewayFrame(webSocket, text)
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(code, reason)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    onDisconnected(code)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    onDisconnected(-1)
                }
            },
        )
    }

    private fun handleGatewayFrame(ws: WebSocket, raw: String) {
        val frame = runCatching { JSONObject(raw) }.getOrNull() ?: return
        if (!frame.isNull("s")) lastSeq.set(frame.optInt("s", -1))
        when (frame.optInt("op", -1)) {
            10 -> { // HELLO
                val intervalMs = frame.optJSONObject("d")?.optLong("heartbeat_interval", 41_250L) ?: 41_250L
                startHeartbeats(ws, intervalMs)
                sendIdentifyOrResume(ws)
            }
            11 -> awaitingAck.set(false) // HEARTBEAT_ACK
            1 -> sendHeartbeatFrame(ws)
            7 -> ws.close(4000, "Gateway requested reconnect")
            9 -> { // INVALID_SESSION
                val resumable = frame.optBoolean("d", false)
                if (!resumable) {
                    sessionId = null
                    resumeUrl = null
                }
                ws.close(4000, "Invalid session")
            }
            0 -> { // DISPATCH
                when (frame.optString("t")) {
                    "READY" -> {
                        val d = frame.optJSONObject("d")
                        sessionId = d?.optString("session_id")?.takeIf { it.isNotBlank() }
                        resumeUrl = d?.optString("resume_gateway_url")?.takeIf { it.isNotBlank() }
                        sessionReady = true
                        setUiConnected(true)
                        lastPresencePayload?.let { ws.send(it) }
                    }
                    "RESUMED" -> {
                        sessionReady = true
                        setUiConnected(true)
                        lastPresencePayload?.let { ws.send(it) }
                    }
                }
            }
        }
    }

    private fun sendIdentifyOrResume(ws: WebSocket) {
        val token = DiscordPrefs.token
        if (token.isBlank()) return
        val sid = sessionId
        val seq = lastSeq.get()
        if (!sid.isNullOrBlank() && seq >= 0) {
            val resume = JSONObject()
                .put("op", 6)
                .put(
                    "d",
                    JSONObject()
                        .put("token", token)
                        .put("session_id", sid)
                        .put("seq", seq),
                )
            ws.send(resume.toString())
        } else {
            val identify = JSONObject()
                .put("op", 2)
                .put(
                    "d",
                    JSONObject()
                        .put("token", token)
                        .put("capabilities", 65)
                        .put(
                            "properties",
                            JSONObject()
                                .put("os", "Android")
                                .put("browser", "Discord Android")
                                .put("device", Build.MODEL.orEmpty().ifBlank { "Android" }),
                        ),
                )
            ws.send(identify.toString())
        }
    }

    private fun startHeartbeats(ws: WebSocket, intervalMs: Long) {
        heartbeatJob?.cancel()
        awaitingAck.set(false)
        heartbeatJob = scope.launch {
            delay((intervalMs * 0.25).toLong().coerceAtLeast(1_000L))
            while (isActive && socket === ws) {
                if (awaitingAck.getAndSet(true)) {
                    ws.close(4000, "Heartbeat ACK timeout")
                    break
                }
                sendHeartbeatFrame(ws)
                delay(intervalMs)
            }
        }
    }

    private fun sendHeartbeatFrame(ws: WebSocket) {
        val seq = lastSeq.get()
        val d: Any = if (seq >= 0) seq else JSONObject.NULL
        ws.send(JSONObject().put("op", 1).put("d", d).toString())
    }

    private fun onDisconnected(code: Int) {
        connecting.set(false)
        heartbeatJob?.cancel()
        sessionReady = false
        socket = null
        setUiConnected(false)
        if (code == 4004) {
            // Authentication failed: stop retrying bad token.
            return
        }
        if (DiscordPrefs.enabled && DiscordPrefs.isSignedIn) {
            reconnectJob?.cancel()
            reconnectJob = scope.launch {
                delay(5_000L)
                ensureConnected()
            }
        }
    }

    private fun setUiConnected(on: Boolean) {
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            DiscordPrefs.gatewayConnected = on
        }
    }
}
