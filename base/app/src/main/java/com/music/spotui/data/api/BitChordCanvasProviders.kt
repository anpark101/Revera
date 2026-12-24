/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * app/data/canvas/{CanvasRepository,AppleMusicCanvas,CommunityCanvas,ArtistSignatures}.kt (v1.12).
 * Integrated with Revera's CanvasPlayer + OkHttp ProxyRouter.
 */
package com.music.spotui.data.api

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.music.spotui.di.Graph
import com.music.spotui.di.SongPlayer
import com.music.spotui.network.ProxyRouter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.Base64
import java.util.Locale
import java.util.concurrent.TimeUnit

enum class CanvasSource { APPLE, COMMUNITY, SPOTIFY }

data class ResolvedCanvas(
    val url: String,
    val source: CanvasSource,
    val fallbackUrl: String? = null,
)

data class ArtistSignature(
    val imageUrl: String,
    val aspect: Float,
    val format: String = "",
)

object BitChordCanvasPrefs {
    private const val PREFS = "bitchord_canvas_prefs"
    private fun sp(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun safeSp() = runCatching { sp(Graph.app) }.getOrNull()

    var multiProviderEnabled by mutableStateOf(safeSp()?.getBoolean("multi_provider", true) ?: true)
        private set
    var prioritizeSpotifyCanvas by mutableStateOf(safeSp()?.getBoolean("prioritize_spotify", true) ?: true)
        private set
    var disableSpotifyCanvas by mutableStateOf(safeSp()?.getBoolean("disable_spotify", false) ?: false)
        private set
    var artistSignaturesEnabled by mutableStateOf(safeSp()?.getBoolean("sig_enabled", false) ?: false)
        private set
    var artistSignaturesBaseUrl by mutableStateOf(safeSp()?.getString("sig_base_url", "").orEmpty())
        private set

    fun setMultiProvider(context: Context, v: Boolean) {
        multiProviderEnabled = v
        sp(context).edit().putBoolean("multi_provider", v).apply()
    }

    fun setPrioritizeSpotify(context: Context, v: Boolean) {
        prioritizeSpotifyCanvas = v
        sp(context).edit().putBoolean("prioritize_spotify", v).apply()
    }

    fun setDisableSpotify(context: Context, v: Boolean) {
        disableSpotifyCanvas = v
        sp(context).edit().putBoolean("disable_spotify", v).apply()
    }

    fun setArtistSignatures(context: Context, enabled: Boolean, baseUrl: String) {
        artistSignaturesEnabled = enabled
        artistSignaturesBaseUrl = ArtistSignatureRepository.normalizeBaseUrl(baseUrl)
        sp(context).edit()
            .putBoolean("sig_enabled", enabled)
            .putString("sig_base_url", artistSignaturesBaseUrl)
            .apply()
    }
}

object BitChordCanvasProviders {
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    internal val json = Json { ignoreUnknownKeys = true; isLenient = true }

    internal fun client(): OkHttpClient = ProxyRouter.configureBuilder(
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS),
    ).build()

    internal fun httpGet(url: String, headers: Map<String, String> = emptyMap()): String? = runCatching {
        val req = Request.Builder().url(url).apply {
            header("User-Agent", USER_AGENT)
            headers.forEach { (k, v) -> header(k, v) }
        }.build()
        client().newCall(req).execute().use { resp ->
            if (resp.isSuccessful) resp.body?.string() else null
        }
    }.getOrNull()

    suspend fun resolveForCurrentIfMatched(
        trackId: String,
        spotifyFetch: suspend () -> String?,
    ): String? {
        val spotifyAllowed = !BitChordCanvasPrefs.disableSpotifyCanvas
        val multiAllowed = BitChordCanvasPrefs.multiProviderEnabled

        if (!multiAllowed) {
            return if (spotifyAllowed) spotifyFetch() else null
        }

        val state = runCatching { Graph.currentSongState }.getOrNull()
        val np = runCatching { SongPlayer.nowPlaying.value }.getOrNull()
        val isCurrent = np?.uri == "spotify:track:$trackId" || np?.uri?.endsWith(":$trackId") == true
        val isNext = np?.next?.spotifyTrackId == trackId

        val title = when {
            isCurrent -> state?.title?.value.orEmpty()
            isNext -> np?.next?.title.orEmpty()
            else -> ""
        }.cleanSearchNoise()

        val artist = when {
            isCurrent -> state?.singer?.value.orEmpty()
            isNext -> np?.next?.singer.orEmpty()
            else -> ""
        }.cleanSearchNoise()

        val album: String? = if (isCurrent) state?.album?.value?.takeIf { it.isNotBlank() } else null

        suspend fun askExternal(): String? {
            if (title.isBlank() || artist.isBlank()) return null
            return withContext(Dispatchers.IO) {
                runCatching { AppleMusicCanvasProvider.searchUrl(title, artist, album) }.getOrNull()
                    ?: runCatching { CommunityCanvasProvider.searchUrl(title, artist, album) }.getOrNull()
            }
        }

        return if (BitChordCanvasPrefs.prioritizeSpotifyCanvas && spotifyAllowed) {
            spotifyFetch() ?: askExternal()
        } else {
            askExternal() ?: if (spotifyAllowed) spotifyFetch() else null
        }
    }
}

internal object AppleMusicCanvasProvider {
    private const val AMP = "https://amp-api.music.apple.com/v1/catalog"
    private const val WEB_PLAYER = "https://music.apple.com/us/browse"
    private const val MIN_SCORE = 12
    private const val TOKEN_RETRY_MS = 30L * 60_000L

    private val storefront: String by lazy {
        Locale.getDefault().country.takeIf { it.length == 2 }?.lowercase(Locale.ROOT) ?: "us"
    }

    @Volatile private var cachedToken: String? = null
    @Volatile private var tokenExpiresAtMs = 0L
    @Volatile private var retryTokenAfterMs = 0L
    private val rejected = HashSet<String>()

    fun searchUrl(title: String, artist: String, album: String?): String? {
        val bearer = token() ?: return null
        val term = buildString {
            if (!title.contains(artist, ignoreCase = true)) append(artist).append(' ')
            append(title)
            if (!album.isNullOrBlank() && !title.contains(album, ignoreCase = true)) {
                append(' ').append(album)
            }
        }
        val url = "$AMP/$storefront/search".toHttpUrl().newBuilder()
            .addQueryParameter("term", term)
            .addQueryParameter("types", "songs")
            .addQueryParameter("limit", "8")
            .addQueryParameter("extend", "editorialVideo")
            .addQueryParameter("include", "albums")
            .build()
            .toString()

        val body = catalogGet(url, bearer) ?: return null
        val root = runCatching { BitChordCanvasProviders.json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val hits = root["results"]?.jsonObject?.get("songs")?.jsonObject?.get("data")?.jsonArray ?: return null

        val ranked = hits.mapNotNull { el ->
            val song = el as? JsonObject ?: return@mapNotNull null
            val s = score(song, title, artist, album) ?: return@mapNotNull null
            s to song
        }.sortedByDescending { it.first }

        for ((sc, song) in ranked) {
            if (sc < MIN_SCORE) break
            val attrs = song["attributes"]?.jsonObject ?: continue
            attrs["editorialVideo"]?.jsonObject?.let { video ->
                pickVideoUrl(video)?.let { return it }
            }
            val albId = albumId(song) ?: continue
            fetchAlbumMotionUrl(albId, bearer)?.let { return it }
        }
        return null
    }

    private fun fetchAlbumMotionUrl(albumId: String, bearer: String): String? {
        val url = "$AMP/$storefront/albums/$albumId".toHttpUrl().newBuilder()
            .addQueryParameter("extend", "editorialVideo")
            .build()
            .toString()
        val body = catalogGet(url, bearer) ?: return null
        val album = runCatching {
            BitChordCanvasProviders.json.parseToJsonElement(body).jsonObject["data"]?.jsonArray?.firstOrNull()?.jsonObject
        }.getOrNull() ?: return null
        val attrs = album["attributes"]?.jsonObject ?: return null
        val name = attrs["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if (isCompilation(name)) return null
        val video = attrs["editorialVideo"]?.jsonObject ?: return null
        return pickVideoUrl(video)
    }

    private fun pickVideoUrl(video: JsonObject): String? {
        fun link(key: String): String? = video[key]?.jsonObject?.let { asset ->
            asset["video"]?.jsonPrimitive?.contentOrNull
                ?: asset["videoUrl"]?.jsonPrimitive?.contentOrNull
                ?: asset["hlsUrl"]?.jsonPrimitive?.contentOrNull
                ?: asset["url"]?.jsonPrimitive?.contentOrNull
        }?.takeIf { it.isNotBlank() }

        return link("motionDetailTall")
            ?: link("motionTallVideo3x4")
            ?: link("motionDetailSquare")
            ?: link("motionSquareVideo1x1")
            ?: link("motionDetailRaw")
    }

    private fun albumId(song: JsonObject): String? {
        val rel = song["relationships"]?.jsonObject
            ?.get("albums")?.jsonObject
            ?.get("data")?.jsonArray?.firstOrNull()
            ?.jsonObject?.get("id")?.jsonPrimitive?.contentOrNull
        if (rel != null) return rel.takeUnless { it.startsWith("pl.") }
        val url = song["attributes"]?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull ?: return null
        return url.substringAfter("/album/", "")
            .substringBefore("?")
            .substringAfterLast("/")
            .takeIf { it.isNotBlank() && it.all(Char::isDigit) }
    }

    private fun score(song: JsonObject, title: String, artist: String, album: String?): Int? {
        val attrs = song["attributes"]?.jsonObject ?: return null
        val hitName = attrs["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val hitArtist = attrs["artistName"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val hitAlbum = attrs["albumName"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if (isCompilation(hitName) || isCompilation(hitAlbum)) return null

        val wantedArtists = splitArtists(artist)
        val creditedArtists = splitArtists(hitArtist)
        if (wantedArtists.isEmpty() || creditedArtists.isEmpty()) return null
        if (!wantedArtists.all { want -> creditedArtists.any { it == want } }) return null

        var sc = 10
        val wTitle = title.normalizeMatch()
        val hTitle = hitName.normalizeMatch()
        sc += when {
            hTitle == wTitle -> 15
            hTitle.contains(wTitle) || wTitle.contains(hTitle) -> 7
            else -> -10
        }
        if (!album.isNullOrBlank() && hitAlbum.isNotBlank()) {
            val wAlb = album.normalizeMatch()
            val hAlb = hitAlbum.normalizeMatch()
            sc += when {
                hAlb == wAlb -> 20
                hAlb.contains(wAlb) || wAlb.contains(hAlb) -> 10
                else -> 0
            }
        }
        return sc
    }

    private fun isCompilation(name: String): Boolean {
        val lower = name.lowercase(Locale.ROOT)
        return listOf("playlist", "set list", "essentials", "dj mix", "apple music", "today's hits").any { lower.contains(it) }
    }

    @Synchronized
    private fun token(): String? {
        val now = System.currentTimeMillis()
        cachedToken?.let { if (now < tokenExpiresAtMs - 60_000L) return it }
        if (now < retryTokenAfterMs) return null

        val html = BitChordCanvasProviders.httpGet(WEB_PLAYER)
        val scripts = html?.let {
            Regex("""/assets/index(?:-legacy)?[~-][A-Za-z0-9_-]+\.js""")
                .findAll(it).map(MatchResult::value).distinct().toList()
        }.orEmpty()

        for (path in scripts) {
            val script = BitChordCanvasProviders.httpGet("https://music.apple.com$path") ?: continue
            val candidates = Regex("""ey[A-Za-z0-9_-]+\.ey[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+""")
                .findAll(script)
                .map(MatchResult::value)
                .distinct()
                .filter { it !in rejected }
                .mapNotNull { jwt -> jwtExpiryMs(jwt)?.let { jwt to it } }
                .filter { it.second > now }
                .toList()
            if (candidates.isEmpty()) continue
            val (jwt, exp) = candidates.firstOrNull { isWebPlayerJwt(it.first) } ?: candidates.first()
            cachedToken = jwt
            tokenExpiresAtMs = exp
            return jwt
        }
        retryTokenAfterMs = now + TOKEN_RETRY_MS
        return null
    }

    private fun catalogGet(url: String, bearer: String): String? = runCatching {
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $bearer")
            .header("Origin", "https://music.apple.com")
            .header("Referer", "https://music.apple.com/")
            .build()
        BitChordCanvasProviders.client().newCall(req).execute().use { resp ->
            when {
                resp.isSuccessful -> resp.body?.string()
                resp.code == 401 -> {
                    synchronized(this) {
                        rejected += bearer
                        if (cachedToken == bearer) {
                            cachedToken = null
                            tokenExpiresAtMs = 0L
                        }
                    }
                    null
                }
                else -> null
            }
        }
    }.getOrNull()

    private fun isWebPlayerJwt(jwt: String): Boolean = runCatching {
        val parts = jwt.split(".")
        val header = String(Base64.getUrlDecoder().decode(parts[0]), Charsets.UTF_8)
        val payload = String(Base64.getUrlDecoder().decode(parts[1]), Charsets.UTF_8)
        header.contains("WebPlayKid") || payload.contains("AMPWebPlay")
    }.getOrDefault(false)

    private fun jwtExpiryMs(jwt: String): Long? = runCatching {
        val payload = String(Base64.getUrlDecoder().decode(jwt.split(".")[1]), Charsets.UTF_8)
        Regex("\"exp\"\\s*:\\s*(\\d+)").find(payload)?.groupValues?.get(1)?.toLong()?.times(1000L)
    }.getOrDefault(null)
}

internal object CommunityCanvasProvider {
    private const val MANIFEST = "https://vivimusicanvas.mkmdevilmi.workers.dev/canvas.json"
    private const val TTL_MS = 30L * 60_000L

    private data class Item(val song: String, val artist: String, val album: String, val url: String)

    @Volatile private var items: List<Item> = emptyList()
    @Volatile private var fetchedAtMs = 0L

    fun searchUrl(title: String, artist: String, album: String?): String? {
        val list = manifest().ifEmpty { return null }
        val wTitle = title.normalizeMatch()
        val wArtist = artist.normalizeMatch()
        val wAlbum = album?.normalizeMatch()
        return list.firstOrNull { entry ->
            val s = entry.song.normalizeMatch()
            val a = entry.artist.normalizeMatch()
            val alb = entry.album.normalizeMatch()
            val titleOk = s.isNotBlank() && (wTitle.contains(s) || s.contains(wTitle))
            val artistOk = a.isNotBlank() && (wArtist.contains(a) || a.contains(wArtist))
            val albumOk = alb.isBlank() || wAlbum.isNullOrBlank() || alb == wAlbum
            titleOk && artistOk && albumOk
        }?.url
    }

    @Synchronized
    private fun manifest(): List<Item> {
        val now = System.currentTimeMillis()
        if (items.isNotEmpty() && now - fetchedAtMs < TTL_MS) return items
        val body = BitChordCanvasProviders.httpGet(MANIFEST)
        if (body == null) {
            fetchedAtMs = now
            return items
        }
        val parsed = runCatching {
            BitChordCanvasProviders.json.parseToJsonElement(body).jsonObject["items"]?.jsonArray
                ?.mapNotNull { el ->
                    val o = el.jsonObject
                    Item(
                        song = o["song"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null,
                        artist = o["artist"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null,
                        album = o["album"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        url = o["url"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null,
                    )
                }
        }.getOrNull().orEmpty()
        if (parsed.isNotEmpty()) items = parsed
        fetchedAtMs = now
        return items
    }
}

object ArtistSignatureRepository {
    const val MAX_BASE_URL_LENGTH = 500
    private const val CACHE_SIZE = 64

    private class Entry(val signature: ArtistSignature?)

    private val cache = object : LinkedHashMap<String, Entry>(CACHE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>) = size > CACHE_SIZE
    }

    private val _updates = MutableStateFlow(0)
    val updates: StateFlow<Int> = _updates

    fun normalizeBaseUrl(raw: String): String =
        raw.trim().trimEnd('/').take(MAX_BASE_URL_LENGTH)

    fun isValidBaseUrl(baseUrl: String): Boolean {
        val b = normalizeBaseUrl(baseUrl)
        return b.startsWith("http://") || b.startsWith("https://")
    }

    fun effectiveBaseUrl(enabled: Boolean, baseUrl: String): String? {
        if (!enabled) return null
        val b = normalizeBaseUrl(baseUrl)
        return b.takeIf { isValidBaseUrl(it) }
    }

    suspend fun lookup(artistName: String): ArtistSignature? {
        val base = effectiveBaseUrl(
            BitChordCanvasPrefs.artistSignaturesEnabled,
            BitChordCanvasPrefs.artistSignaturesBaseUrl,
        ) ?: return null
        val cleanName = artistName.trim()
        if (cleanName.isEmpty()) return null
        val key = "$base|${cleanName.lowercase(Locale.ROOT)}"
        synchronized(cache) {
            cache[key]?.let { return it.signature }
        }
        val fetched = withContext(Dispatchers.IO) {
            runCatching {
                val q = URLEncoder.encode(cleanName, "UTF-8")
                val body = BitChordCanvasProviders.httpGet("$base/signature?artist=$q") ?: return@runCatching null
                val obj = BitChordCanvasProviders.json.parseToJsonElement(body).jsonObject
                val url = obj["url"]?.jsonPrimitive?.contentOrNull
                    ?: obj["original_url"]?.jsonPrimitive?.contentOrNull
                    ?: return@runCatching null
                val aspect = obj["aspect"]?.jsonPrimitive?.floatOrNull ?: 3.2f
                val fmt = obj["format"]?.jsonPrimitive?.contentOrNull?.lowercase(Locale.ROOT).orEmpty()
                ArtistSignature(imageUrl = url, aspect = aspect.coerceIn(0.5f, 12f), format = fmt)
            }.getOrNull()
        }
        synchronized(cache) {
            cache[key] = Entry(fetched)
        }
        _updates.value++
        return fetched
    }
}

private val SEARCH_NOISE = Regex(
    """\((?:from|official|lyrical|video|audio)[^)]*\)|\[[^]]*]|""" +
        """\b(?:official (?:video|audio|music video)|lyrical|full song|4k video)\b""",
    RegexOption.IGNORE_CASE,
)

private fun String.cleanSearchNoise(): String = replace(SEARCH_NOISE, " ")
    .substringBefore(" | ")
    .replace(Regex("\\s+"), " ")
    .trim()
    .ifBlank { this }

private fun String.normalizeMatch(): String = lowercase(Locale.ROOT)
    .replace(Regex("[^a-z0-9]+"), " ")
    .trim()

private fun splitArtists(raw: String): List<String> =
    raw.split(Regex("[,&/]|\\b(?:feat\\.?|ft\\.?|with)\\b", RegexOption.IGNORE_CASE))
        .map { it.normalizeMatch() }
        .filter { it.isNotEmpty() }
