/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * data/scrobbling/ScrobbleManager.kt, LastFM.kt, ListenBrainzManager.kt, and ScrobbleOutbox.kt.
 * Integrated for Revera using OkHttp & org.json, 2026-11.
 */
package com.music.spotui.scrobble

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.music.spotui.di.Graph
import com.music.spotui.di.LocalPlayer
import com.music.spotui.di.NerdStats
import com.music.spotui.di.SongPlayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.min
import kotlin.math.roundToLong

private const val SCROBBLE_PREF = "scrobble_prefs"

private fun scrobblePrefs(c: Context) = c.getSharedPreferences(SCROBBLE_PREF, Context.MODE_PRIVATE)
private fun safeScrobblePrefs() = runCatching { scrobblePrefs(Graph.app) }.getOrNull()

object ScrobblePrefs {
    const val DEFAULT_LASTFM_ENDPOINT = "https://ws.audioscrobbler.com/2.0/"
    const val LIBREFM_ENDPOINT = "https://libre.fm/2.0/"

    var lastfmEnabled by mutableStateOf(safeScrobblePrefs()?.getBoolean("lastfm_enabled", false) ?: false)
        private set
    var lastfmUsername by mutableStateOf(safeScrobblePrefs()?.getString("lastfm_username", "").orEmpty())
        private set
    var lastfmSessionKey by mutableStateOf(safeScrobblePrefs()?.getString("lastfm_session_key", "").orEmpty())
        private set
    var lastfmApiKey by mutableStateOf(safeScrobblePrefs()?.getString("lastfm_api_key", "").orEmpty())
        private set
    var lastfmSecret by mutableStateOf(safeScrobblePrefs()?.getString("lastfm_secret", "").orEmpty())
        private set
    var lastfmEndpoint by mutableStateOf(
        safeScrobblePrefs()?.getString("lastfm_endpoint", DEFAULT_LASTFM_ENDPOINT)
            ?.takeIf { it.isNotBlank() } ?: DEFAULT_LASTFM_ENDPOINT,
    )
        private set
    var lastfmNowPlaying by mutableStateOf(safeScrobblePrefs()?.getBoolean("lastfm_now_playing", true) ?: true)
        private set
    var lastfmPrimaryArtistOnly by mutableStateOf(safeScrobblePrefs()?.getBoolean("lastfm_primary_artist", false) ?: false)
        private set

    var listenBrainzEnabled by mutableStateOf(safeScrobblePrefs()?.getBoolean("lb_enabled", false) ?: false)
        private set
    var listenBrainzToken by mutableStateOf(safeScrobblePrefs()?.getString("listenbrainz_token", "").orEmpty())
        private set
    var listenBrainzUsername by mutableStateOf(safeScrobblePrefs()?.getString("lb_username", "").orEmpty())
        private set
    var listenBrainzPrimaryArtistOnly by mutableStateOf(safeScrobblePrefs()?.getBoolean("lb_primary_artist", false) ?: false)
        private set

    var minDurationSeconds by mutableIntStateOf(safeScrobblePrefs()?.getInt("min_duration_sec", 30) ?: 30)
        private set
    var delayPercent by mutableFloatStateOf(safeScrobblePrefs()?.getFloat("delay_percent", 0.50f) ?: 0.50f)
        private set
    var delayMaxSeconds by mutableIntStateOf(safeScrobblePrefs()?.getInt("delay_max_sec", 180) ?: 180)
        private set

    var pendingOutboxCount by mutableIntStateOf(0)
        internal set

    val isLastFmSignedIn: Boolean
        get() = lastfmSessionKey.isNotBlank() && lastfmApiKey.isNotBlank() && lastfmSecret.isNotBlank()

    val isListenBrainzConfigured: Boolean
        get() = listenBrainzToken.isNotBlank()

    val anyActive: Boolean
        get() = (lastfmEnabled && isLastFmSignedIn) || (listenBrainzEnabled && isListenBrainzConfigured)

    fun setLastFmEnabled(c: Context, on: Boolean) {
        lastfmEnabled = on
        scrobblePrefs(c).edit().putBoolean("lastfm_enabled", on).apply()
    }

    fun setLastFmSession(
        c: Context,
        username: String,
        sessionKey: String,
        apiKey: String,
        secret: String,
        endpoint: String,
    ) {
        lastfmUsername = username.trim()
        lastfmSessionKey = sessionKey.trim()
        lastfmApiKey = apiKey.trim()
        lastfmSecret = secret.trim()
        lastfmEndpoint = endpoint.trim().ifBlank { DEFAULT_LASTFM_ENDPOINT }
        lastfmEnabled = sessionKey.isNotBlank()
        scrobblePrefs(c).edit()
            .putString("lastfm_username", lastfmUsername)
            .putString("lastfm_session_key", lastfmSessionKey)
            .putString("lastfm_api_key", lastfmApiKey)
            .putString("lastfm_secret", lastfmSecret)
            .putString("lastfm_endpoint", lastfmEndpoint)
            .putBoolean("lastfm_enabled", lastfmEnabled)
            .apply()
    }

    fun signOutLastFm(c: Context) {
        lastfmSessionKey = ""
        lastfmUsername = ""
        lastfmEnabled = false
        scrobblePrefs(c).edit()
            .remove("lastfm_session_key")
            .remove("lastfm_username")
            .putBoolean("lastfm_enabled", false)
            .apply()
    }

    fun setLastFmNowPlaying(c: Context, on: Boolean) {
        lastfmNowPlaying = on
        scrobblePrefs(c).edit().putBoolean("lastfm_now_playing", on).apply()
    }

    fun setLastFmPrimaryArtistOnly(c: Context, on: Boolean) {
        lastfmPrimaryArtistOnly = on
        scrobblePrefs(c).edit().putBoolean("lastfm_primary_artist", on).apply()
    }

    fun setListenBrainz(c: Context, token: String, username: String, enabled: Boolean) {
        listenBrainzToken = token.trim()
        listenBrainzUsername = username.trim()
        listenBrainzEnabled = enabled && listenBrainzToken.isNotBlank()
        scrobblePrefs(c).edit()
            .putString("listenbrainz_token", listenBrainzToken)
            .putString("lb_username", listenBrainzUsername)
            .putBoolean("lb_enabled", listenBrainzEnabled)
            .apply()
    }

    fun setListenBrainzEnabled(c: Context, on: Boolean) {
        listenBrainzEnabled = on && listenBrainzToken.isNotBlank()
        scrobblePrefs(c).edit().putBoolean("lb_enabled", listenBrainzEnabled).apply()
    }

    fun setListenBrainzPrimaryArtistOnly(c: Context, on: Boolean) {
        listenBrainzPrimaryArtistOnly = on
        scrobblePrefs(c).edit().putBoolean("lb_primary_artist", on).apply()
    }

    fun setRules(c: Context, minDuration: Int, percent: Float, maxSeconds: Int) {
        minDurationSeconds = minDuration.coerceIn(10, 120)
        delayPercent = percent.coerceIn(0.25f, 0.90f)
        delayMaxSeconds = maxSeconds.coerceIn(60, 300)
        scrobblePrefs(c).edit()
            .putInt("min_duration_sec", minDurationSeconds)
            .putFloat("delay_percent", delayPercent)
            .putInt("delay_max_sec", delayMaxSeconds)
            .apply()
    }
}

private val scrobbleHttp: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()
}

internal fun String.primaryScrobbleArtist(): String =
    split(Regex("\\s*(?:,|;|&|\\bfeat\\.?\\b|\\bft\\.?\\b)\\s*", RegexOption.IGNORE_CASE))
        .firstOrNull { it.isNotBlank() }
        ?.trim()
        ?: trim()

object LastFmScrobbleClient {
    internal fun md5Sig(params: Map<String, String>, secret: String): String {
        val concat = params.toSortedMap().entries.joinToString("") { it.key + it.value } + secret
        val digest = MessageDigest.getInstance("MD5").digest(concat.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(Locale.ROOT, it) }
    }

    suspend fun authenticateMobileSession(
        username: String,
        password: String,
        apiKey: String,
        secret: String,
        endpoint: String = ScrobblePrefs.DEFAULT_LASTFM_ENDPOINT,
    ): Result<Pair<String, String>> = withContext(Dispatchers.IO) {
        runCatching {
            require(username.isNotBlank() && password.isNotBlank()) { "Username and password are required" }
            require(apiKey.isNotBlank() && secret.isNotBlank()) { "API key and shared secret are required" }
            val params = mapOf(
                "method" to "auth.getMobileSession",
                "api_key" to apiKey.trim(),
                "username" to username.trim(),
                "password" to password,
            )
            val body = FormBody.Builder().apply {
                params.forEach { (k, v) -> add(k, v) }
                add("api_sig", md5Sig(params, secret.trim()))
                add("format", "json")
            }.build()
            val req = Request.Builder()
                .url(endpoint.trim().ifBlank { ScrobblePrefs.DEFAULT_LASTFM_ENDPOINT })
                .header("User-Agent", "Revera/1.0")
                .post(body)
                .build()
            scrobbleHttp.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                val json = JSONObject(text)
                if (json.has("error")) {
                    error(json.optString("message", "Last.fm error ${json.optInt("error")}"))
                }
                val session = json.getJSONObject("session")
                session.getString("name") to session.getString("key")
            }
        }
    }

    suspend fun updateNowPlaying(
        artist: String,
        track: String,
        album: String?,
        durationSec: Int?,
    ): Boolean = postSigned(
        method = "track.updateNowPlaying",
        extra = buildMap {
            put("artist", artist)
            put("track", track)
            if (!album.isNullOrBlank()) put("album", album)
            if (durationSec != null && durationSec > 0) put("duration", durationSec.toString())
        },
    ) in 200..299

    suspend fun submitScrobble(
        artist: String,
        track: String,
        album: String?,
        durationSec: Int?,
        timestampSec: Long,
    ): Int = postSigned(
        method = "track.scrobble",
        extra = buildMap {
            put("artist", artist)
            put("track", track)
            put("timestamp", timestampSec.toString())
            if (!album.isNullOrBlank()) put("album", album)
            if (durationSec != null && durationSec > 0) put("duration", durationSec.toString())
        },
    )

    private suspend fun postSigned(method: String, extra: Map<String, String>): Int = withContext(Dispatchers.IO) {
        if (!ScrobblePrefs.isLastFmSignedIn) return@withContext 401
        runCatching {
            val params = buildMap {
                put("method", method)
                put("api_key", ScrobblePrefs.lastfmApiKey)
                put("sk", ScrobblePrefs.lastfmSessionKey)
                putAll(extra)
            }
            val body = FormBody.Builder().apply {
                params.forEach { (k, v) -> add(k, v) }
                add("api_sig", md5Sig(params, ScrobblePrefs.lastfmSecret))
                add("format", "json")
            }.build()
            val req = Request.Builder()
                .url(ScrobblePrefs.lastfmEndpoint)
                .header("User-Agent", "Revera/1.0")
                .post(body)
                .build()
            scrobbleHttp.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                val err = runCatching { JSONObject(text).optInt("error", 0) }.getOrDefault(0)
                if (err == 9) 401 else resp.code
            }
        }.getOrDefault(-1)
    }
}

object ListenBrainzScrobbleClient {
    private const val SUBMIT_URL = "https://api.listenbrainz.org/1/submit-listens"
    private const val VALIDATE_URL = "https://api.listenbrainz.org/1/validate-token"

    suspend fun validateToken(token: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(token.isNotBlank()) { "ListenBrainz user token is required" }
            val req = Request.Builder()
                .url(VALIDATE_URL)
                .header("Authorization", "Token ${token.trim()}")
                .header("User-Agent", "Revera/1.0")
                .get()
                .build()
            scrobbleHttp.newCall(req).execute().use { resp ->
                val json = JSONObject(resp.body?.string().orEmpty())
                if (!json.optBoolean("valid", false)) {
                    error(json.optString("message", "Invalid ListenBrainz token"))
                }
                json.optString("user_name", "Connected")
            }
        }
    }

    suspend fun submitPlayingNow(
        token: String,
        artist: String,
        track: String,
        album: String?,
        durationSec: Int?,
    ): Boolean {
        if (token.isBlank()) return false
        val payload = JSONObject().apply {
            put("listen_type", "playing_now")
            put("payload", JSONArray().put(JSONObject().put("track_metadata", buildMetadata(artist, track, album, durationSec))))
        }
        return postJson(token, payload.toString()) in 200..299
    }

    suspend fun submitListen(
        token: String,
        artist: String,
        track: String,
        album: String?,
        durationSec: Int?,
        timestampSec: Long,
    ): Int {
        if (token.isBlank()) return 401
        val item = JSONObject()
            .put("listened_at", timestampSec.coerceAtLeast(1_033_430_400L))
            .put("track_metadata", buildMetadata(artist, track, album, durationSec))
        val payload = JSONObject()
            .put("listen_type", "single")
            .put("payload", JSONArray().put(item))
        return postJson(token, payload.toString())
    }

    private fun buildMetadata(artist: String, track: String, album: String?, durationSec: Int?): JSONObject =
        JSONObject().apply {
            put("artist_name", artist)
            put("track_name", track)
            if (!album.isNullOrBlank()) put("release_name", album)
            put("additional_info", JSONObject().apply {
                put("submission_client", "Revera")
                if (durationSec != null && durationSec > 0) put("duration_ms", durationSec * 1000L)
            })
        }

    private suspend fun postJson(token: String, jsonBody: String): Int = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url(SUBMIT_URL)
                .header("Authorization", "Token ${token.trim()}")
                .header("Content-Type", "application/json")
                .header("User-Agent", "Revera/1.0")
                .post(jsonBody.toRequestBody("application/json".toMediaType()))
                .build()
            scrobbleHttp.newCall(req).execute().use { it.code }
        }.getOrDefault(-1)
    }
}

/**
 * Durable offline scrobble queue persisted under `filesDir/scrobble_outbox.json` so offline
 * listens are never lost and automatically deliver when connectivity returns.
 */
object ScrobbleOutbox {
    private const val MAX_ITEMS = 500
    private val mutex = Mutex()

    data class QueuedListen(
        val target: String, // "lastfm" | "listenbrainz"
        val artist: String,
        val track: String,
        val album: String,
        val durationSec: Int,
        val timestampSec: Long,
    )

    private fun outboxFile(context: Context): File = File(context.filesDir, "scrobble_outbox.json")

    suspend fun enqueueAndFlush(context: Context, item: QueuedListen) {
        mutex.withLock {
            val list = loadUnlocked(context).toMutableList()
            val duplicate = list.any {
                it.target == item.target &&
                    it.timestampSec == item.timestampSec &&
                    it.track.equals(item.track, ignoreCase = true) &&
                    it.artist.equals(item.artist, ignoreCase = true)
            }
            if (!duplicate) {
                list.add(item)
                while (list.size > MAX_ITEMS) list.removeAt(0)
                saveUnlocked(context, list)
            }
        }
        flush(context)
    }

    suspend fun flush(context: Context) {
        val snapshot = mutex.withLock { loadUnlocked(context) }
        if (snapshot.isEmpty()) {
            withContext(Dispatchers.Main) { ScrobblePrefs.pendingOutboxCount = 0 }
            return
        }
        val remaining = mutableListOf<QueuedListen>()
        for (item in snapshot) {
            val status = when (item.target) {
                "lastfm" -> {
                    if (!ScrobblePrefs.lastfmEnabled || !ScrobblePrefs.isLastFmSignedIn) 200
                    else LastFmScrobbleClient.submitScrobble(
                        artist = item.artist,
                        track = item.track,
                        album = item.album.ifBlank { null },
                        durationSec = item.durationSec.takeIf { it > 0 },
                        timestampSec = item.timestampSec,
                    )
                }
                "listenbrainz" -> {
                    if (!ScrobblePrefs.listenBrainzEnabled || !ScrobblePrefs.isListenBrainzConfigured) 200
                    else ListenBrainzScrobbleClient.submitListen(
                        token = ScrobblePrefs.listenBrainzToken,
                        artist = item.artist,
                        track = item.track,
                        album = item.album.ifBlank { null },
                        durationSec = item.durationSec.takeIf { it > 0 },
                        timestampSec = item.timestampSec,
                    )
                }
                else -> 200
            }
            // Retry on network transport failure (-1), rate-limit (429), or 5xx server error.
            if (status == -1 || status == 429 || status >= 500) {
                remaining.add(item)
            }
        }
        mutex.withLock {
            saveUnlocked(context, remaining)
        }
    }

    suspend fun clear(context: Context) {
        mutex.withLock { saveUnlocked(context, emptyList()) }
    }

    suspend fun refreshCount(context: Context) {
        val n = mutex.withLock { loadUnlocked(context).size }
        withContext(Dispatchers.Main) { ScrobblePrefs.pendingOutboxCount = n }
    }

    private fun loadUnlocked(context: Context): List<QueuedListen> = runCatching {
        val file = outboxFile(context)
        if (!file.exists()) return emptyList()
        val arr = JSONArray(file.readText(Charsets.UTF_8))
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                add(
                    QueuedListen(
                        target = o.optString("target"),
                        artist = o.optString("artist"),
                        track = o.optString("track"),
                        album = o.optString("album"),
                        durationSec = o.optInt("durationSec", 0),
                        timestampSec = o.optLong("timestampSec", 0L),
                    ),
                )
            }
        }
    }.getOrDefault(emptyList())

    private fun saveUnlocked(context: Context, items: List<QueuedListen>) {
        runCatching {
            val arr = JSONArray()
            for (item in items) {
                arr.put(
                    JSONObject()
                        .put("target", item.target)
                        .put("artist", item.artist)
                        .put("track", item.track)
                        .put("album", item.album)
                        .put("durationSec", item.durationSec)
                        .put("timestampSec", item.timestampSec),
                )
            }
            outboxFile(context).writeText(arr.toString(), Charsets.UTF_8)
        }
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            ScrobblePrefs.pendingOutboxCount = items.size
        }
    }
}

/**
 * Observes Revera's unified playback state across Spotify, YouTube Music, JS Extensions,
 * Offline Downloads, and Local Files, updating Now Playing and queueing Scrobbles.
 */
object PlaybackScrobbler {
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate + kotlinx.coroutines.CoroutineExceptionHandler { _, t ->
            app.myspoti.host.android.AppLog.d("scrobble: coroutine error ${t.javaClass.simpleName}: ${t.message}")
        },
    )
    private var started = false
    private var timerJob: Job? = null

    private var activeKey = ""
    private var activeStartedUnixSec = 0L
    private var lastSubmittedKey = ""
    private var lastSubmittedStartedSec = 0L
    private var accumulatedMs = 0L
    private var playSegmentStartedElapsed = 0L
    private var scrobbledCurrent = false
    private var sentNowPlayingCurrent = false

    private data class TrackFrame(
        val uri: String,
        val title: String,
        val artist: String,
        val album: String,
        val playing: Boolean,
        val provider: String,
    )

    fun start(context: Context) {
        if (started) return
        started = true
        scope.launch(Dispatchers.IO) {
            ScrobbleOutbox.refreshCount(context)
            if (ScrobblePrefs.anyActive) ScrobbleOutbox.flush(context)
        }
        scope.launch {
            snapshotFlow {
                val st = Graph.currentSongState
                val np = SongPlayer.nowPlaying.value
                TrackFrame(
                    uri = np.uri,
                    title = st.title.value,
                    artist = st.singer.value,
                    album = st.album.value,
                    playing = st.playingState.value,
                    provider = np.provider,
                )
            }
                .distinctUntilChanged()
                .collect { frame ->
                    onFrame(context, frame)
                }
        }
    }

    private fun onFrame(context: Context, frame: TrackFrame) {
        if (!LocalPlayer.active.value && frame.title.isNotBlank()) {
            val label = when {
                frame.provider.equals("ytmusic", true) -> "YouTube Music"
                frame.provider.isNotBlank() -> frame.provider.replaceFirstChar { it.uppercase() }
                else -> "Spotify"
            }
            NerdStats.updateWebEngine(label, frame.uri)
        }

        if (frame.title.isBlank() || frame.artist.isBlank()) {
            pauseAccumulation()
            activeKey = ""
            return
        }

        val key = "${frame.uri}|${frame.title.trim().lowercase()}|${frame.artist.trim().lowercase()}"
        if (key != activeKey) {
            pauseAccumulation()
            activeKey = key
            activeStartedUnixSec = System.currentTimeMillis() / 1000L
            accumulatedMs = 0L
            scrobbledCurrent = false
            sentNowPlayingCurrent = false
        }

        if (frame.playing) {
            if (playSegmentStartedElapsed == 0L) {
                playSegmentStartedElapsed = SystemClock.elapsedRealtime()
            }
            if (!sentNowPlayingCurrent && ScrobblePrefs.anyActive) {
                sentNowPlayingCurrent = true
                sendNowPlaying(frame)
            }
            scheduleScrobbleCheck(context, frame)
        } else {
            pauseAccumulation()
        }
    }

    private fun pauseAccumulation() {
        timerJob?.cancel()
        timerJob = null
        if (playSegmentStartedElapsed != 0L) {
            accumulatedMs += (SystemClock.elapsedRealtime() - playSegmentStartedElapsed).coerceAtLeast(0L)
            playSegmentStartedElapsed = 0L
        }
    }

    private fun sendNowPlaying(frame: TrackFrame) {
        val durationSec = (SongPlayer.getDuration() / 1000L).toInt().takeIf { it > 0 }
        scope.launch(Dispatchers.IO) {
            if (ScrobblePrefs.lastfmEnabled && ScrobblePrefs.lastfmNowPlaying && ScrobblePrefs.isLastFmSignedIn) {
                val artist = if (ScrobblePrefs.lastfmPrimaryArtistOnly) frame.artist.primaryScrobbleArtist() else frame.artist
                runCatching {
                    LastFmScrobbleClient.updateNowPlaying(artist, frame.trackTitleClean(), frame.album.ifBlank { null }, durationSec)
                }
            }
            if (ScrobblePrefs.listenBrainzEnabled && ScrobblePrefs.isListenBrainzConfigured) {
                val artist = if (ScrobblePrefs.listenBrainzPrimaryArtistOnly) frame.artist.primaryScrobbleArtist() else frame.artist
                runCatching {
                    ListenBrainzScrobbleClient.submitPlayingNow(
                        token = ScrobblePrefs.listenBrainzToken,
                        artist = artist,
                        track = frame.trackTitleClean(),
                        album = frame.album.ifBlank { null },
                        durationSec = durationSec,
                    )
                }
            }
        }
    }

    private fun scheduleScrobbleCheck(context: Context, frame: TrackFrame) {
        timerJob?.cancel()
        if (scrobbledCurrent) return
        timerJob = scope.launch {
            // Wait slightly if duration hasn't populated yet on track start.
            var durationMs = SongPlayer.getDuration()
            if (durationMs <= 0L) {
                delay(2_500L)
                durationMs = SongPlayer.getDuration()
            }
            val durationSec = if (durationMs > 0L) (durationMs / 1000L).toInt() else 180
            if (durationSec < ScrobblePrefs.minDurationSeconds) return@launch

            val thresholdMs = min(
                (durationSec * 1000L * ScrobblePrefs.delayPercent).roundToLong(),
                ScrobblePrefs.delayMaxSeconds * 1000L,
            )
            val playedSoFar = accumulatedMs +
                if (playSegmentStartedElapsed != 0L) (SystemClock.elapsedRealtime() - playSegmentStartedElapsed).coerceAtLeast(0L) else 0L
            val waitMs = (thresholdMs - playedSoFar).coerceAtLeast(0L)
            if (waitMs > 0L) delay(waitMs)
            if (scrobbledCurrent || !Graph.currentSongState.playingState.value) return@launch

            scrobbledCurrent = true
            if (!ScrobblePrefs.anyActive) return@launch
            val startedSec = activeStartedUnixSec.takeIf { it > 0L } ?: (System.currentTimeMillis() / 1000L)
            if (activeKey == lastSubmittedKey && startedSec == lastSubmittedStartedSec) return@launch
            lastSubmittedKey = activeKey
            lastSubmittedStartedSec = startedSec
            val cleanTitle = frame.trackTitleClean()
            launch(Dispatchers.IO) {
                try {
                    if (ScrobblePrefs.lastfmEnabled && ScrobblePrefs.isLastFmSignedIn) {
                        val artist = if (ScrobblePrefs.lastfmPrimaryArtistOnly) frame.artist.primaryScrobbleArtist() else frame.artist
                        ScrobbleOutbox.enqueueAndFlush(
                            context,
                            ScrobbleOutbox.QueuedListen("lastfm", artist, cleanTitle, frame.album, durationSec, startedSec),
                        )
                    }
                    if (ScrobblePrefs.listenBrainzEnabled && ScrobblePrefs.isListenBrainzConfigured) {
                        val artist = if (ScrobblePrefs.listenBrainzPrimaryArtistOnly) frame.artist.primaryScrobbleArtist() else frame.artist
                        ScrobbleOutbox.enqueueAndFlush(
                            context,
                            ScrobbleOutbox.QueuedListen("listenbrainz", artist, cleanTitle, frame.album, durationSec, startedSec),
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun TrackFrame.trackTitleClean(): String = title.trim()
}
