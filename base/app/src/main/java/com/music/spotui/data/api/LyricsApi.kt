package com.music.spotui.data.api

import android.util.Log
import com.music.spotui.data.entity.LyricLine
import com.music.spotui.data.entity.LyricWord
import com.music.spotui.data.entity.Lyrics
import com.music.spotui.data.entity.LyricsColors
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Lyrics resolver, in the order of the spec (SPEC-V1 §5), with the provider map of
 * LiriQo / Syncanto (MIT, AlFarrizi-Studio / alfzcore) as reference:
 *
 * 1. Spotify's own color-lyrics, by track id: exactly what the official app shows,
 *    with its colours and credits.
 * 2. LRCLIB (lrclib.net, open API for third-party apps), line-synced or plain.
 * 3. Opt-in ("sources supplémentaires"): NetEase Cloud Music (line-synced LRC) and
 *    Genius (plain text). Off by default.
 *
 * Fallback results are only kept when title, artist and length match the track.
 * A provider failing in a row is set aside and a "no lyrics" answer is kept for a while
 * ([LyricsHealth]); [sources] and [fetchFrom] let the user pick one by hand.
 * LRCLIB asks clients to send a descriptive User-Agent; we oblige.
 */
object LyricsApi {
    private const val LRCLIB = "https://lrclib.net/api"
    private const val UA = "Revera (https://github.com/caruno-git/Revera)"

    /** What the resolver needs to know about a track. */
    data class Track(
        val trackId: String,
        val title: String,
        val artist: String,
        val album: String,
        val durationMs: Long,
        val coverUrl: String = "",
    ) {
        val key: String get() = trackId.ifBlank {
            listOf(title, artist, album).joinToString(prefix = "metadata:", postfix = ":$durationMs") {
                val value = it.trim().lowercase()
                "${value.length}:$value"
            }
        }
    }

    // Cache by track: re-opening the lyrics (card + full screen ask for the same
    // track) is instant. A miss is cached too, but only for MISS_RETRY_MS — a
    // "not found" is often just a timeout, not a fact.
    private class Miss(val at: Long = System.currentTimeMillis())
    private const val MISS_RETRY_MS = 120_000L
    // The lyrics found while an extension had still not answered (cut short behind its other calls):
    // shown, not stored, and the song asked again after MISS_RETRY_MS, when it may answer.
    private class Partial(val lyrics: Lyrics, val at: Long = System.currentTimeMillis())
    // Newest MEMORY_MAX tracks only; the older ones are on storage (LyricsDisk) or asked for again.
    private const val MEMORY_MAX = 100
    private val cache: MutableMap<String, Any> = java.util.Collections.synchronizedMap( // Lyrics | Partial | Miss
        object : LinkedHashMap<String, Any>(128, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Any>) = size > MEMORY_MAX
        }
    )
    private val inFlight = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Deferred<Lyrics?>>()
    private val health = LyricsHealth()
    // Set while one provider is asked by hand ([fetchFrom]): it is asked even when set aside.
    private val bypass = ThreadLocal<Boolean>()
    private val scope =
        kotlinx.coroutines.CoroutineScope(
            kotlinx.coroutines.SupervisorJob() +
                kotlinx.coroutines.Dispatchers.IO +
                kotlinx.coroutines.CoroutineExceptionHandler { _, t ->
                    Log.w("LyricsApi", "coroutine error: ${t.javaClass.simpleName}: ${t.message}")
                },
        )

    /** Set by the settings: also ask NetEase and Genius when nothing better is found. */
    @Volatile var extraSources: Boolean = false

    /**
     * Set by the settings: the user turned the extra sources off by hand. Until then Genius is still
     * asked as the last resort, when no other source (extensions included) has any lyrics.
     */
    @Volatile var extraSourcesOff: Boolean = false

    /** Genius on in the settings ([com.music.spotui.data.preferences.GeniusPref]): off, it is never asked. */
    private val geniusOn get() = com.music.spotui.data.preferences.GeniusPref.on

    /** Set by the settings: lyrics timed word by word first (karaoke), line by line otherwise. */
    @Volatile var wordSync: Boolean = true

    /** How long a word-synced source is waited for before the line-synced ones answer instead. */
    private const val WORD_WAIT_MS = 4_000L

    /**
     * The last lyrics shown while better ones are looked for (track key → the app's own lines); read
     * a song's own with [earlyFor]: the next song's prefetch publishes its own a moment later.
     */
    val early = kotlinx.coroutines.flow.MutableStateFlow<Pair<String, Lyrics>?>(null)
    private val earlyByKey = java.util.concurrent.ConcurrentHashMap<String, Lyrics>()

    /** What [track] can show while its lyrics are still looked for, or null. */
    fun earlyFor(track: Track): Lyrics? = earlyByKey[track.key]

    /** Lyrics of song [key] that got romanizations from an extension after they were shown: [before] became [after]. */
    data class Romanized(val key: String, val before: Lyrics, val after: Lyrics)

    /** The last [Romanized]: an open lyrics view still showing [Romanized.before] swaps it for [Romanized.after]. */
    val romanized = kotlinx.coroutines.flow.MutableStateFlow<Romanized?>(null)


    private fun showEarly(track: Track, lyrics: Lyrics) {
        earlyByKey[track.key] = lyrics
        early.value = track.key to lyrics
    }

    fun cached(track: Track): Lyrics? = when (val c = cache[track.key]) {
        is Lyrics -> c
        is Partial -> c.lyrics
        else -> null
    }

    /** Whether [track]'s lyrics were found with every source's answer: nothing better is to come. */
    fun settled(track: Track): Boolean = cache[track.key] is Lyrics

    private fun wanted(track: Track): Boolean {
        if (track.title.isBlank() && track.trackId.isBlank()) return false
        return when (val c = cache[track.key]) {
            is Lyrics -> false
            is Miss -> System.currentTimeMillis() - c.at >= MISS_RETRY_MS
            is Partial -> System.currentTimeMillis() - c.at >= MISS_RETRY_MS
            else -> true
        }
    }

    // The song to warm once a song's lyrics are found ([prefetch]'s `then`), by that song's key.
    private val after = java.util.concurrent.ConcurrentHashMap<String, Track>()

    /**
     * Warm the cache in the background: [track] (the current one), then [then] (the next one) once
     * [track]'s are found. An extension answers one call at a time: the next song's asked together
     * with the playing one's went first at times, and the playing one's were cut short.
     */
    fun prefetch(track: Track, then: Track? = null) {
        if (!wanted(track)) { after.remove(track.key); then?.let { prefetch(it) }; return }
        if (then != null) after[track.key] = then
        if (inFlight.containsKey(track.key)) return
        scope.launch { runCatching { fetch(track) }; after.remove(track.key)?.let { prefetch(it) } }
    }

    fun forget(track: Track) { cache.remove(track.key); health.forgetTrack(track.key); scope.launch { LyricsDisk.drop(track.key) } }

    /** A setting changed what is looked for: every song is read again when next shown. */
    fun forgetAll() { cache.clear(); health.forgetAll(); scope.launch { LyricsDisk.clear() } }

    /** Bumped when the lyrics extensions changed and the cache was dropped: an open lyrics view reads its song again. */
    val sourcesTick = kotlinx.coroutines.flow.MutableStateFlow(0L)

    /**
     * The lyrics extensions changed (one installed, turned on or off, updated, removed): the songs
     * not found are asked again, and, but for [keepFound] (the ones on at launch just loaded), the
     * lyrics found too, from memory and storage, so the new set of sources answers. Off the main thread.
     */
    fun sourcesChanged(keepFound: Boolean) {
        if (keepFound) synchronized(cache) { cache.values.removeAll { it is Miss || it is Partial } }
        else { cache.clear(); LyricsDisk.clear() }
        health.forgetAll()
        sourcesTick.value++
    }

    /** What is already here for [track], from memory or storage, whole: asks no one. */
    fun known(track: Track): Lyrics? {
        val found = when (val c = cache[track.key]) {
            is Lyrics -> c
            is Partial -> null
            is Miss -> null
            else -> LyricsDisk.read(track.key)
        }
        return found?.takeIf { it.synced && it.uncapped && !it.isEmpty }
    }

    suspend fun fetch(track: Track): Lyrics? {
        when (val c = cache[track.key]) {
            is Lyrics -> return c
            is Partial -> if (System.currentTimeMillis() - c.at < MISS_RETRY_MS) return c.lyrics
            is Miss -> if (System.currentTimeMillis() - c.at < MISS_RETRY_MS) return null
        }
        // One request per track even when the card and the full screen ask together.
        val job = synchronized(inFlight) {
            inFlight[track.key] ?: scope.async(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                // Read on an earlier run: from storage, not asked for again. A downloaded song's own
                // (see [keepForOffline]) when there is no connection, or when nothing else had any.
                (LyricsDisk.read(track.key)?.also { cache[track.key] = it }
                    ?: (if (online()) null else kept(track))
                    ?: resolve(track)
                    ?: kept(track))?.also { romanizeLater(track, it) }
            }.also { created ->
                inFlight[track.key] = created
                created.invokeOnCompletion {
                    inFlight.remove(track.key, created)
                    after.remove(track.key)?.let { prefetch(it) }
                }
                created.start()
            }
        }
        // A cancelled card only stops waiting; the shared request owns cleanup.
        return job.await()
    }

    /**
     * A provider that can be asked for a song by hand ("Try another source"). [id] goes to
     * [fetchFrom]; [name] is shown as it is (a brand, not translated); [words]: it can time the
     * words; [setAside]: why it is not asked by itself for now (a run of failures), null when it is.
     */
    data class Source(val id: String, val name: String, val words: Boolean = false, val setAside: String? = null)

    private fun allSetAside(vararg ids: String): String? = ids.map { health.reason(it) }.takeIf { r -> r.all { it != null } }?.first()

    private val WORD_SOURCES = setOf("amll", "betterlyrics", "binilyrics", "lyricsplus", "lrcred", "netease", "kugou")

    /** The providers that can be tried for [track], in the order the resolver prefers them; the extensions giving lyrics come last (`ext:<id>`). */
    fun sources(track: Track): List<Source> = buildList {
        if (track.trackId.isNotBlank()) add(Source("spotify", "Spotify", words = true))
        if (track.trackId.isNotBlank()) add(Source("amll", "AMLL TTML DB", true, allSetAside("amll")))
        add(Source("betterlyrics", "BetterLyrics", true, allSetAside("betterlyrics")))
        add(Source("binilyrics", "BiniLyrics", true, allSetAside("binilyrics")))
        add(Source("lyricsplus", "LyricsPlus", true, allSetAside(*LYRICS_PLUS.toTypedArray())))
        add(Source("lrcred", "lrc.red", true, allSetAside("lrcred")))
        add(Source("kugou", "Kugou", true, allSetAside("kugou")))
        add(Source("lrclib", "LRCLIB", true, allSetAside("lrclib")))
        if (ytmVideoId(track.trackId) != null) add(Source("simpmusic", "SimpMusic", false, allSetAside("simpmusic")))
        add(Source("netease", "NetEase", true, allSetAside("netease")))
        if (geniusOn) add(Source("genius", "Genius", false, allSetAside("genius")))
        runCatching { com.music.spotui.extensions.Extensions.lyricsSources() }.getOrDefault(emptyList())
            .forEach { (id, name) -> add(Source("ext:$id", name)) }
    }

    /** The [Source.id] the shown [lyrics] came from, or null when it cannot tell (an extension's own provider name). */
    fun sourceOf(lyrics: Lyrics): String? {
        val p = lyrics.provider.orEmpty().lowercase()
        return when {
            "amll" in p -> "amll"
            "betterlyrics" in p -> "betterlyrics"
            "binilyrics" in p -> "binilyrics"
            "lyricsplus" in p -> "lyricsplus"
            "lrc.red" in p -> "lrcred"
            "kugou" in p -> "kugou"
            "simpmusic" in p -> "simpmusic"
            "lrclib" in p -> "lrclib"
            "netease" in p -> "netease"
            "genius" in p -> "genius"
            lyrics.colors != null -> "spotify"
            else -> null
        }
    }

    /**
     * The lyrics of [track] from the provider [sourceId] alone ([Source.id]), asked at once (a
     * set-aside provider, a cached "no lyrics" and the cache of the song do not count). What it gives
     * replaces the song's lyrics in memory and storage; null (nothing changes) when it has none.
     */
    suspend fun fetchFrom(track: Track, sourceId: String): Lyrics? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val asked = track.title.trim()
        val title = cleanTitle(track.title)
        val artist = track.artist.substringBefore(",").trim()
        val durationMs = track.durationMs
        val durationSec = (durationMs / 1000).toInt()
        suspend fun <T> byHand(block: suspend () -> T): T { bypass.set(true); try { return block() } finally { bypass.remove() } }
        val spotify = if (sourceId in WORD_SOURCES) runCatching { fromSpotify(track) }.getOrNull() else null
        val found = try {
            when {
                sourceId == "spotify" -> fromSpotify(track)
                sourceId.startsWith("ext:") -> com.music.spotui.extensions.Extensions.lyricsFromExtension(
                    sourceId.removePrefix("ext:"), track.trackId, track.title, track.artist, track.album, durationMs, track.coverUrl)
                sourceId == "amll" -> byHand { fromAmll(track.trackId) }
                sourceId == "betterlyrics" -> byHand { fromBetterLyrics(asked, artist, durationMs, track.album) }
                sourceId == "binilyrics" -> byHand { fromBiniLyrics(asked, title, artist, track.album, durationMs) }
                sourceId == "lyricsplus" -> byHand { fromLyricsPlus(asked, title, artist, durationMs, track.album, forceBypass = true) }
                sourceId == "lrcred" -> byHand { fromLrcRed(asked, title, artist, durationMs) }
                sourceId == "kugou" -> byHand { fromKugou(title, artist, durationMs) }
                sourceId == "lrclib" -> byHand {
                    lrclibGet(title, artist, track.album, durationSec)
                        ?: lrclibSearch("$LRCLIB/search?track_name=${enc(title)}&artist_name=${enc(artist)}", title, artist, durationSec)
                        ?: lrclibSearch("$LRCLIB/search?track_name=${enc(title)}", title, artist, durationSec)
                }
                sourceId == "simpmusic" -> byHand { ytmVideoId(track.trackId)?.let { fromSimpMusic(it, durationSec) } }
                sourceId == "netease" -> byHand { fromNetEaseWords(title, artist, durationMs) ?: fromNetEase(title, artist, durationSec) }
                sourceId == "genius" -> byHand { fromGenius(title, artist) }
                else -> null
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { Log.d("LyricsApi", "$sourceId by hand: ${e.javaClass.simpleName}"); null }
        val lyrics = found?.takeIf { !it.isEmpty } ?: return@withContext null
        // Words from another recording follow Spotify's own timing when that can be checked, and keep its colours.
        val chosen = if (lyrics.wordSynced && spotify != null) (alignTo(lyrics, spotify) ?: lyrics).copy(colors = spotify.colors) else lyrics
        cache[track.key] = chosen
        LyricsDisk.write(track.key, chosen)
        Log.d("LyricsApi", "${track.title}: ${chosen.lines.size} lines from ${chosen.provider} (chosen: $sourceId)")
        romanizeLater(track, chosen)
        chosen
    }

    /**
     * Asks the romanizing extensions, off the caller's path, for the lines of [lyrics] (just found
     * or read from storage) that their source left in another script than Latin without a
     * romanization: the lyrics show at once and the romanizations follow ([romanized]). They are
     * kept, in memory and storage, only while [lyrics] are still the song's.
     */
    private fun romanizeLater(track: Track, lyrics: Lyrics) {
        val wanted = LyricsRomanize.wanted(lyrics)
        if (wanted.isEmpty() || !runCatching { com.music.spotui.extensions.Extensions.hasRomanizer() }.getOrDefault(false)) return
        scope.launch {
            val found = runCatching {
                com.music.spotui.extensions.Extensions.romanizeFor(
                    track.trackId, track.title, track.artist, track.album, track.durationMs, track.coverUrl, lyrics.language, wanted)
            }.getOrDefault(emptyMap())
            val updated = LyricsRomanize.apply(lyrics, found)
            if (updated === lyrics) return@launch
            // Another source picked or the song forgotten meanwhile: these were for lyrics no longer shown.
            if (!cache.replace(track.key, lyrics, updated)) return@launch
            LyricsDisk.write(track.key, updated)
            romanized.value = Romanized(track.key, lyrics, updated)
        }
    }

    private suspend fun resolve(track: Track): Lyrics? = try { coroutineScope {
        // Extensions that provide lyrics are asked at the same time as the app's own sources
        // (each within its time limit); the better answer is kept (LyricsMerge), Spotify's own
        // complete lyrics first at the same level. Only when those have backing vocals too are
        // the extensions not waited for. A failure: they did not answer in time (null: none had lyrics).
        val ext = if (extensionsAsked()) async {
            runCatching {
                com.music.spotui.extensions.Extensions.lyricsFor(track.trackId, track.title, track.artist, track.album, track.durationMs, track.coverUrl)
            }
        } else null
        val own = if (wordSync) wordFirst(track) else fromSpotify(track) ?: lineFallbacks(track)
        val answer = when {
            ext == null -> null
            own != null && com.music.spotui.extensions.LyricsMerge.level(own) == 3 && hasRealWordDurations(own) &&
                com.music.spotui.extensions.LyricsMerge.isSpotifyComplete(own) &&
                LyricsExtras.hasBacks(own) -> { ext.cancel(); null }
            else -> {
                // An extension's time counts from when its call runs, which can be a while behind its
                // other calls: the app's own lines are shown meanwhile (reported: lyrics only after a refresh).
                own?.let { showEarly(track, it) }
                ext.await()
            }
        }
        var result = com.music.spotui.extensions.LyricsMerge.choose(own, answer?.getOrNull())
        // Nothing anywhere: Genius's plain text, unless the user turned the extra sources off.
        if (result == null && !extraSources && !extraSourcesOff && geniusOn)
            result = asking("genius", track) { fromGenius(cleanTitle(track.title), track.artist.substringBefore(",").trim()) }
        val pending = answer?.isFailure == true
        cache[track.key] = when {
            result == null -> Miss()
            pending -> Partial(result)
            else -> result
        }
        if (!pending) result?.let { LyricsDisk.write(track.key, it); keepIfDownloaded(track, it) }
        Log.d("LyricsApi", "${track.title}: ${result?.let { "${it.lines.size} lines from ${it.provider}, synced=${it.synced}, words=${it.wordSynced}" } ?: "none"}" +
            if (pending) " (the extensions did not answer in time)" else "")
        result
    } } finally {
        earlyByKey.remove(track.key)
    }

    /**
     * The lyrics of the last [MAX_FILES] tracks, one file each in private storage, so a song heard
     * before is not looked up again after a restart. Only line- or word-synced lyrics are kept (a
     * plain text or a Free-cap preview may just be a fallback of the moment), for [MAX_AGE_MS].
     * The oldest file by last use goes first. Every call copes with there being no app (unit tests).
     */
    private object LyricsDisk {
        private const val MAX_FILES = 300
        private const val MAX_AGE_MS = 14 * 24 * 3_600_000L
        private val dir: java.io.File? by lazy {
            runCatching {
                val files = com.music.spotui.di.Graph.app.filesDir
                // Drop older cache generations missing syllable / sungUntilMs / TTML span / Spotify zero-duration fixes.
                java.io.File(files, "lyrics_cache1").takeIf { it.exists() }?.deleteRecursively()
                java.io.File(files, "lyrics_cache2").takeIf { it.exists() }?.deleteRecursively()
                java.io.File(files, "lyrics_cache3").takeIf { it.exists() }?.deleteRecursively()
                java.io.File(files, "lyrics_cache4").takeIf { it.exists() }?.deleteRecursively()
                java.io.File(files, "lyrics_cache5").also { it.mkdirs() }
            }.getOrNull()
        }
        private var writes = 0

        private fun file(key: String): java.io.File? {
            val sha = java.security.MessageDigest.getInstance("SHA-1").digest(key.toByteArray())
            return dir?.let { java.io.File(it, sha.joinToString("") { b -> "%02x".format(b) } + ".json") }
        }

        fun read(key: String): Lyrics? = runCatching {
            val f = file(key)?.takeIf { it.exists() } ?: return null
            val o = JSONObject(f.readText())
            if (o.getString("key") != key) return null
            if (System.currentTimeMillis() - o.getLong("at") > MAX_AGE_MS) { f.delete(); return null }
            f.setLastModified(System.currentTimeMillis()) // used just now: it stays
            decode(o)
        }.onFailure { Log.w("LyricsApi", "unreadable lyrics file: ${it.javaClass.simpleName}") }.getOrNull()

        fun write(key: String, lyrics: Lyrics) {
            if (!lyrics.synced || !lyrics.uncapped || lyrics.isEmpty) return
            runCatching {
                val f = file(key) ?: return
                val o = encode(lyrics).put("key", key).put("at", System.currentTimeMillis())
                com.music.spotui.data.writeTextSafely(f, o.toString(), sync = false)
                if (++writes % 20 == 0) prune()
            }.onFailure { Log.w("LyricsApi", "could not keep lyrics: ${it.javaClass.simpleName}") }
        }

        fun drop(key: String) { runCatching { file(key)?.delete() } }

        fun clear() { runCatching { dir?.listFiles()?.forEach { it.delete() } } }

        private fun prune() {
            dir?.listFiles { f -> f.name.endsWith(".json") }
                ?.sortedByDescending { it.lastModified() }?.drop(MAX_FILES)?.forEach { it.delete() }
        }

        fun encode(l: Lyrics) = JSONObject()
            .put("synced", l.synced).put("language", l.language).put("provider", l.provider)
            .put("trl", l.translationLanguage)
            .put("colors", l.colors?.let { JSONArray(listOf(it.background, it.text, it.highlight)) })
            .put("lines", JSONArray().also { arr ->
                l.lines.forEach { line ->
                    arr.put(JSONObject().put("t", line.timeMs).put("x", line.text).also { lo ->
                        line.words?.let { ws -> lo.put("w", wordsJson(ws)) }
                        line.translation?.let { lo.put("tr", it) }
                        line.romanization?.let { lo.put("ro", it) }
                        line.voice?.let { lo.put("v", it) }
                        line.background?.let { lo.put("bg", it) }
                        line.backgroundWords?.let { lo.put("bw", wordsJson(it)) }
                        line.sungUntilMs?.let { lo.put("u", it) }
                    })
                }
            })

        private fun wordsJson(ws: List<LyricWord>) = JSONArray().also { wa -> ws.forEach { w -> wa.put(JSONArray(listOf(w.startMs, w.endMs, w.text))) } }

        private fun wordsOf(wa: JSONArray?) = wa?.let { List(it.length()) { j -> it.getJSONArray(j).let { w -> LyricWord(w.getLong(0), w.getLong(1), w.getString(2)) } } }

        // Entries written before translations, voices and backing vocals existed lack their keys: they read as none.
        fun decode(o: JSONObject): Lyrics {
            val colors = o.optJSONArray("colors")?.let { LyricsColors(it.getInt(0), it.getInt(1), it.getInt(2)) }
            val lines = o.getJSONArray("lines").let { arr ->
                List(arr.length()) { i ->
                    val lo = arr.getJSONObject(i)
                    LyricLine(lo.getLong("t"), lo.getString("x"), wordsOf(lo.optJSONArray("w")),
                        translation = lo.optString("tr").ifEmpty { null }, romanization = lo.optString("ro").ifEmpty { null },
                        voice = if (lo.has("v")) lo.optInt("v") else null, background = lo.optString("bg").ifEmpty { null },
                        backgroundWords = wordsOf(lo.optJSONArray("bw")),
                        sungUntilMs = if (lo.has("u")) lo.optLong("u").takeIf { it > 0L } else null)
                }
            }
            return Lyrics(lines, o.getBoolean("synced"), o.optString("language").takeIf { it.isNotEmpty() && it != "null" },
                o.optString("provider").takeIf { it.isNotEmpty() && it != "null" }, colors,
                translationLanguage = o.optString("trl").takeIf { it.isNotEmpty() && it != "null" })
        }
    }

    /**
     * The lyrics kept with a downloaded song (OfflineStore.lyricsFile), for as long as the song is:
     * read when there is no connection or no source had any, and written again when found anew.
     * Shown as a [Partial]: the song is looked up again a while later, when there may be a connection.
     */
    private fun kept(track: Track): Lyrics? = runCatching {
        val f = com.music.spotui.data.offline.OfflineStore.lyricsFile(track.trackId)?.takeIf { it.isFile } ?: return null
        LyricsDisk.decode(JSONObject(f.readText()))
    }.getOrNull()?.takeUnless { it.isEmpty }?.also {
        cache[track.key] = Partial(it)
        Log.d("LyricsApi", "${track.title}: ${it.lines.size} lines kept with the download")
    }

    /** What can be kept with a download: lyrics with lines, not a Free account's cut-short preview. */
    internal fun keepable(lyrics: Lyrics): Boolean = !lyrics.isEmpty && lyrics.uncapped

    private fun keep(track: Track, lyrics: Lyrics) {
        if (!keepable(lyrics)) return
        runCatching {
            val f = com.music.spotui.data.offline.OfflineStore.lyricsFile(track.trackId) ?: return
            f.parentFile?.mkdirs()
            com.music.spotui.data.writeTextSafely(f, LyricsDisk.encode(lyrics).toString(), sync = false)
        }.onFailure { Log.w("LyricsApi", "could not keep lyrics with the download: ${it.javaClass.simpleName}") }
    }

    /** Lyrics found for a downloaded song replace the ones kept with it (the setting on). */
    private fun keepIfDownloaded(track: Track, lyrics: Lyrics) {
        if (!runCatching { com.music.spotui.data.preferences.LyricsOfflinePref.on &&
                com.music.spotui.data.offline.OfflineStore.isDownloaded(track.trackId) }.getOrDefault(false)) return
        keep(track, lyrics)
    }

    // Downloads ask for their lyrics one song at a time, behind what is shown: an extension answers one call at a time.
    private val keeping = kotlinx.coroutines.sync.Mutex()

    /**
     * A song was just downloaded ("Download lyrics with songs" on): its lyrics are looked up the usual
     * way ([fetch], the lyrics extensions included) and kept with the download, for playing offline.
     */
    fun keepForOffline(track: Track) {
        if (track.trackId.isBlank()) return
        scope.launch {
            keeping.lock()
            try {
                val lyrics = runCatching { fetch(track) }.getOrNull() ?: return@launch
                keep(track, lyrics)
            } finally { keeping.unlock() }
        }
    }

    private fun online(): Boolean =
        runCatching { com.music.spotui.data.offline.OfflineStore.isOnline(com.music.spotui.di.Graph.app) }.getOrDefault(true)

    /** Whether lyrics extensions are installed and running (false in unit tests: no app). */
    private fun extensionsAsked(): Boolean = runCatching { com.music.spotui.extensions.Extensions.hasLyrics() }.getOrDefault(false)

    /**
     * [block] (blocking requests) waited for [ms] at most: a request going on past it is left to end
     * on its own, its answer unused. A time limit around the request itself never cut it (nothing
     * in it suspends), so a slow source held the lines of the next ones for up to 20 s.
     */
    private suspend fun <T> within(ms: Long, block: suspend () -> T?): T? =
        kotlinx.coroutines.withTimeoutOrNull(ms) { scope.async { block() }.await() }

    /**
     * [to] with the backing vocals (and the singers) of the first of [asked] that has them, put on
     * the same lines, when [to] has none: Spotify never times them apart, LyricsPlus and lrc.red
     * (Apple Music's) do, and they are asked anyway.
     */
    internal suspend fun withBacks(to: Lyrics, vararg asked: kotlinx.coroutines.Deferred<Lyrics?>): Lyrics {
        var enriched = to
        for (source in asked) {
            enriched = LyricsExtras.carry(enriched, source.await())
        }
        return enriched
    }

    /** True when at least one word carries a real sung duration (`endMs > startMs`), unlike Spotify's start-only stamps. */
    internal fun hasRealWordDurations(lyrics: Lyrics): Boolean =
        lyrics.lines.any { line -> line.words?.any { w -> w.endMs > w.startMs } == true }

    /**
     * "Word by word" (the setting): resolves ISRC up front via BiniLyrics (matching BitChord's
     * LyricsRepository), races Apple Music / Musixmatch TTML & syllable providers with real word
     * durations (lrc.red, BetterLyrics, LyricsPlus, BiniLyrics, AMLL, SimpMusic, NetEase, Kugou),
     * and never lets zero-duration Spotify syllable stamps (`startMs == endMs`) preempt real
     * duration-timed syllables. Spotify's `LyricsColors` are preserved whichever provider wins.
     */
    private suspend fun wordFirst(track: Track): Lyrics? = coroutineScope {
        val asked = track.title.trim()
        val title = cleanTitle(track.title)
        val artist = track.artist.substringBefore(",").trim()
        val durationMs = track.durationMs
        val durationSec = (durationMs / 1000).toInt()
        val spotify = async { fromSpotify(track) }
        val biniHitDeferred = async {
            within(2_500L) { biniIdentify(asked, title, artist, track.album, durationMs) }
        }
        val better = async { within(WORD_WAIT_MS) { asking("betterlyrics", track) { fromBetterLyrics(asked, artist, durationMs, track.album) } } }
        val amll = async { within(WORD_WAIT_MS) { asking("amll", track) { fromAmll(track.trackId) } } }
        val simp = async {
            val vid = ytmVideoId(track.trackId) ?: return@async null
            within(WORD_WAIT_MS) { asking("simpmusic", track) { fromSimpMusic(vid, durationSec) } }
        }
        val kugou = async { within(WORD_WAIT_MS) { asking("kugou", track) { fromKugou(title, artist, durationMs) } } }
        val netease = async { within(WORD_WAIT_MS) { asking("netease", track) { fromNetEaseWords(title, artist, durationMs) } } }

        val biniHit = biniHitDeferred.await()
        val isrc = biniHit?.isrc
        if (!isrc.isNullOrBlank()) {
            runCatching { com.music.spotui.extensions.Extensions.rememberIsrc(track.trackId, isrc) }
        }
        val red = async {
            within(WORD_WAIT_MS) { asking("lrcred", track) { fromLrcRed(asked, title, artist, durationMs, isrc) } }
        }
        val plus = async {
            within(WORD_WAIT_MS) {
                asking("lyricsplus", track) {
                    fromLyricsPlus(asked, title, artist, durationMs, track.album, isrc)
                }
            }
        }
        val bini = async {
            within(WORD_WAIT_MS) {
                asking("binilyrics", track) {
                    fromBiniLyricsHit(biniHit, asked, title, artist, track.album, durationMs)
                }
            }
        }

        val sp = spotify.await()
        // Only publish Spotify immediately when it actually carries real syllable end durations;
        // Spotify's standard `syllables` array omits `endTimeMs` (`startMs == endMs`), which
        // forced SweptLyricModel to guess 700ms caps and made words sweep far too fast.
        if (sp != null && sp.wordSynced && sp.uncapped && hasRealWordDurations(sp)) {
            showEarly(track, sp)
            kugou.cancel(); netease.cancel(); simp.cancel()
            return@coroutineScope withBacks(sp, red, better, plus, bini, amll)
        }

        val candidates = listOf(red, better, plus, bini, amll, simp, netease, kugou)
        var firstZeroDurWord: Lyrics? = null
        var timedWords: Lyrics? = null
        for (deferred in candidates) {
            val cand = deferred.await()?.takeIf { it.wordSynced } ?: continue
            if (hasRealWordDurations(cand)) {
                timedWords = cand
                break
            } else if (firstZeroDurWord == null) {
                firstZeroDurWord = cand
            }
        }
        val words = timedWords ?: sp?.takeIf { it.wordSynced && it.uncapped } ?: firstZeroDurWord
        when {
            words != null && words !== sp -> {
                kugou.cancel(); netease.cancel(); simp.cancel()
                alignTo(words, sp).copy(colors = sp?.colors).let { withBacks(it, red, better, plus, bini, amll) }
            }
            words != null -> {
                kugou.cancel(); netease.cancel(); simp.cancel()
                withBacks(words, red, better, plus, bini, amll)
            }
            sp != null -> sp
            else -> simp.await() ?: lineFallbacks(track)
        }
    }

    /**
     * Preserves exact syllable timings from duration-verified TTML/QRC sources (BetterLyrics,
     * BiniLyrics, AMLL, LyricsPlus, lrc.red) instead of shifting or discarding them against
     * coarse Musixmatch line timestamps; only shifts when a genuine intro-cut offset (>= 900 ms)
     * is unanimously confirmed across at least 80% of unique lines.
     */
    private fun alignTo(words: Lyrics, spotify: Lyrics?): Lyrics {
        if (spotify == null || !spotify.synced) return words
        fun uniqueKeys(lines: List<com.music.spotui.data.entity.LyricLine>) =
            lines.map { matchKey(it.text) }.filter { it.length >= 6 }.groupingBy { it }.eachCount().filterValues { it == 1 }.keys
        val theirs = spotify.lines.filter { it.timeMs > 0 && matchKey(it.text).length >= 6 }
        val shared = uniqueKeys(theirs) intersect uniqueKeys(words.lines)
        val theirAt = theirs.associateBy { matchKey(it.text) }
        val gaps = words.lines.mapNotNull { l -> theirAt[matchKey(l.text)]?.takeIf { matchKey(l.text) in shared }?.let { it.timeMs - l.timeMs } }
        if (gaps.size < 4) return words
        val shift = gaps.sorted()[gaps.size / 2]
        // Within 900 ms, TTML syllable timings are far more accurate than Musixmatch line stamps; keep TTML untouched.
        if (kotlin.math.abs(shift) < 900L || kotlin.math.abs(shift) > MAX_ALIGN_SHIFT_MS) return words
        val agreeing = gaps.count { kotlin.math.abs(it - shift) <= 600L }
        if (agreeing < maxOf(4, (gaps.size * 0.80).toInt())) return words
        Log.d("LyricsApi", "${words.provider}: moved by $shift ms for alternate intro cut ($agreeing of ${gaps.size} lines)")
        return words.copy(lines = words.lines.map { l ->
            l.copy(timeMs = (l.timeMs + shift).coerceAtLeast(0), words = l.words?.map { w ->
                w.copy(startMs = (w.startMs + shift).coerceAtLeast(0), endMs = if (w.endMs > 0) (w.endMs + shift).coerceAtLeast(0) else 0)
            })
        })
    }

    /** How far a paired line may sit from the usual gap and still agree with it. */
    private const val ALIGN_TOLERANCE_MS = 1_500L

    /** The most two recordings' intros are taken to differ by; more is another cut or a wrong pairing. */
    private const val MAX_ALIGN_SHIFT_MS = 20_000L

    /** Nothing from Spotify: LRCLIB, then (opt-in) NetEase and Genius, then Kugou. */
    private suspend fun lineFallbacks(track: Track): Lyrics? = coroutineScope {
            val title = cleanTitle(track.title)
            val artist = track.artist.substringBefore(",").trim()
            val durationSec = (track.durationMs / 1000).toInt()
            val netease = if (extraSources) async { asking("netease", track) { fromNetEase(title, artist, durationSec) } } else null
            val simp = ytmVideoId(track.trackId)?.let { vid -> async { asking("simpmusic", track) { fromSimpMusic(vid, durationSec) } } }
            val genius = if (extraSources && geniusOn) async { asking("genius", track) { fromGenius(title, artist) } } else null
            val lrclib = asking("lrclib", track) {
                val exact = async { lrclibGet(title, artist, track.album, durationSec) }
                val fuzzy = async { lrclibSearch("$LRCLIB/search?track_name=${enc(title)}&artist_name=${enc(artist)}", title, artist, durationSec) }
                exact.await() ?: fuzzy.await()
                    ?: lrclibSearch("$LRCLIB/search?track_name=${enc(title)}", title, artist, durationSec)
            }
            val sm = simp?.await()
            val ne = netease?.await()
            // Synced beats plain; NetEase's translation and romanization follow the lines of LRCLIB when it wins.
            when {
                sm != null && sm.synced -> LyricsExtras.carry(sm, ne)
                lrclib != null && lrclib.synced -> LyricsExtras.carry(lrclib, ne)
                ne != null && ne.synced -> ne
                else -> asking("kugou", track) { fromKugou(title, artist, track.durationMs) } ?: sm ?: lrclib ?: ne ?: genius?.await()
            }
    }

    // ── 1. Spotify color-lyrics ──
    private suspend fun fromSpotify(track: Track): Lyrics? {
        if (track.trackId.isBlank()) return null
        val sp = runCatching { app.myspoti.host.android.MyspotiRuntime.api.extras.lyrics("spotify:track:${track.trackId}") }
            .onFailure { Log.d("LyricsApi", "spotify lyrics miss for ${track.trackId}: ${it.message}") }
            .getOrNull() ?: return null
        return mapSpotifyLyrics(sp)
    }

    internal fun mapSpotifyLyrics(sp: app.myspoti.api.Lyrics): Lyrics? {
        if (sp.lines.isEmpty()) return null
        val bg = sp.background
        val text = sp.text
        val hi = sp.highlight
        return Lyrics(
            lines = sp.lines.map { l ->
                LyricLine(
                    timeMs = l.startMs,
                    text = l.text,
                    words = l.words?.map { w ->
                        LyricWord(w.startMs, (w.endMs ?: w.startMs).coerceAtLeast(w.startMs), w.text)
                    },
                    sungUntilMs = l.endMs?.takeIf { it > l.startMs },
                )
            },
            synced = sp.synced,
            language = sp.language,
            provider = sp.provider ?: "Spotify",
            colors = if (bg != null && text != null && hi != null) LyricsColors(bg, text, hi) else null,
        )
    }

    // ── 4. NetEase Cloud Music (line-synced LRC) ──
    private fun fromNetEase(title: String, artist: String, durationSec: Int): Lyrics? {
        val search = httpGet("https://music.163.com/api/search/get?s=${enc("$title $artist")}&type=1&limit=6", timeoutMs = 6000, provider = "netease")
            ?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
        val songs = search.optJSONObject("result")?.optJSONArray("songs") ?: return null
        for (i in 0 until songs.length()) {
            val song = songs.optJSONObject(i) ?: continue
            val songArtist = song.optJSONArray("artists")?.optJSONObject(0)?.optString("name").orEmpty()
            if (!isPlausibleMatch(song.optString("name"), songArtist, (song.optLong("duration") / 1000).toInt(), title, artist, durationSec)) continue
            // tlyric: a translation (in Chinese), romalrc: the romanization, both timed like the lyrics (rv=-1 asks for the latter).
            val o = httpGet("https://music.163.com/api/song/lyric?id=${song.optLong("id")}&lv=1&kv=1&tv=-1&rv=-1", timeoutMs = 6000, provider = "netease")
                ?.let { runCatching { JSONObject(it) }.getOrNull() } ?: continue
            val lrc = o.optJSONObject("lrc")?.optString("lyric").orEmpty()
            // Credit lines ("作词 : …") come first in NetEase LRC.
            val plain = parseLrc(lrc).filter { it.text.isNotBlank() && !it.text.contains(" : ") }
            if (plain.isEmpty()) continue
            val lines = LyricsExtras.attach(plain,
                parseLrc(o.optJSONObject("tlyric")?.optString("lyric").orEmpty()),
                parseLrc(o.optJSONObject("romalrc")?.optString("lyric").orEmpty()))
            return Lyrics(lines = lines, synced = lines.any { it.timeMs > 0 }, provider = "NetEase Cloud Music",
                translationLanguage = if (lines.any { it.translation != null }) "zh" else null)
        }
        return null
    }

    // ── Word by word: AMLL TTML DB (community-made syllable timings, CC0, on GitHub) ──
    private const val AMLL = "https://raw.githubusercontent.com/amll-dev/amll-ttml-db/main"

    /** The song's TTML in the AMLL database, by its Spotify id ([folder] "spotify-lyrics") or its NetEase id ("ncm-lyrics"). */
    private fun fromAmll(id: String, folder: String = "spotify-lyrics"): Lyrics? {
        if (id.isBlank() || !id.all { it.isLetterOrDigit() }) return null
        val ttml = httpGet("$AMLL/$folder/$id.ttml", timeoutMs = 5000, provider = "amll") ?: return null
        return parseTtml(ttml)?.copy(provider = "AMLL TTML DB")
    }

    // ── Word by word: NetEase Cloud Music (its YRC, else the AMLL file of the same NetEase song) ──
    private fun fromNetEaseWords(title: String, artist: String, durationMs: Long): Lyrics? {
        val search = httpGet("https://music.163.com/api/search/get?s=${enc("$title $artist")}&type=1&limit=6", timeoutMs = 6000, provider = "netease")
            ?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
        val songs = search.optJSONObject("result")?.optJSONArray("songs") ?: return null
        for (i in 0 until songs.length()) {
            val song = songs.optJSONObject(i) ?: continue
            val songArtist = song.optJSONArray("artists")?.optJSONObject(0)?.optString("name").orEmpty()
            if (!isPlausibleMatch(song.optString("name"), songArtist, (song.optLong("duration") / 1000).toInt(), title, artist, (durationMs / 1000).toInt())) continue
            val id = song.optLong("id")
            val o = httpGet("https://music.163.com/api/song/lyric/v1?id=$id&lv=-1&yv=-1&tv=-1&rv=-1", timeoutMs = 6000, provider = "netease")
                ?.let { runCatching { JSONObject(it) }.getOrNull() }
            val lines = o?.optJSONObject("yrc")?.optString("lyric")?.let(::parseYrc).orEmpty()
            if (lines.isNotEmpty()) {
                val all = LyricsExtras.attach(lines,
                    parseLrc(o?.optJSONObject("tlyric")?.optString("lyric").orEmpty()),
                    parseLrc(o?.optJSONObject("romalrc")?.optString("lyric").orEmpty()))
                return Lyrics(lines = all, synced = true, provider = "NetEase Cloud Music",
                    translationLanguage = if (all.any { it.translation != null }) "zh" else null)
            }
            return fromAmll(id.toString(), "ncm-lyrics")
        }
        return null
    }

    /**
     * NetEase's word-timed lyrics (YRC): a line per row, `[start,length]` in ms then each word as
     * `(start,length,0)text`. Rows of credits are JSON objects (`{"t":…}`) and are left out, as are
     * the "作词 : …" credit lines.
     */
    internal fun parseYrc(yrc: String): List<LyricLine> = yrc.lineSequence().mapNotNull { row ->
        val head = yrcLine.find(row) ?: return@mapNotNull null
        val words = yrcWord.findAll(row, head.range.last + 1).map { m ->
            val start = m.groupValues[1].toLong()
            LyricWord(start, start + m.groupValues[2].toLong(), m.groupValues[3])
        }.filter { it.text.isNotEmpty() }.toList()
        val text = words.joinToString("") { it.text }.replace(spaces, " ").trim()
        if (text.isEmpty() || text.contains(" : ")) null
        else LyricLine(head.groupValues[1].toLong(), text, words)
    }.toList()

    private val yrcLine = Regex("""^\[(\d+),(\d+)]""")
    private val yrcWord = Regex("""\((\d+),(\d+),\d+\)([^(]*)""")

    // ── 5. Genius (plain text from the song page) ──
    private fun fromGenius(title: String, artist: String): Lyrics? {
        // Turned off in the settings (also asked by hand, from an older menu): no request at all.
        if (!geniusOn) return null
        // Translation and romanization pages take some of the first hits.
        val search = httpGet("https://genius.com/api/search/song?per_page=10&q=${enc("$title $artist")}", timeoutMs = 6000, provider = "genius")
            ?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
        val hits = search.optJSONObject("response")?.optJSONArray("sections")?.optJSONObject(0)?.optJSONArray("hits") ?: return null
        for (i in 0 until hits.length()) {
            val r = hits.optJSONObject(i)?.optJSONObject("result") ?: continue
            val primary = r.optJSONObject("primary_artist")?.optString("name").orEmpty()
            if (!geniusMatch(r.optString("title"), r.optString("artist_names"), primary, title, artist)) continue
            val html = httpGet(r.optString("url"), timeoutMs = 8000, provider = "genius") ?: continue
            val text = geniusText(html) ?: continue
            val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() && !(it.startsWith("[") && it.endsWith("]")) }
            if (lines.isEmpty()) continue
            return Lyrics(lines = lines.map { LyricLine(0, it) }, synced = false, provider = "Genius")
        }
        return null
    }

    /**
     * A Genius hit is the song: one of its artists is ours and its title is ours, either without
     * what Genius adds in brackets ("Kendrick Lamar (Ft. Rihanna)", "IU (아이유)", a romanized title
     * "夜に駆ける (Yoru Ni Kakeru)") or co-artists ("Stromae & Pomme"). The titles must still be the
     * same ("Hello Again" is not "Hello"): Genius gives no length to tell two songs apart.
     */
    internal fun geniusMatch(candTitle: String, artistNames: String, primaryArtist: String, title: String, artist: String): Boolean {
        val names = artistNames.replace(geniusAside, "")
        val artists = names.split(',', '&', '/') + names + primaryArtist.replace(geniusAside, "")
        if (matchKey(artist).isEmpty() || artists.none { it.isNotBlank() && LyricsMatch.sameArtist(it.trim(), artist) }) return false
        fun bare(t: String) = cleanTitle(t).let { c -> matchKey(c.replace(lastAside, "")).ifEmpty { matchKey(c) } }
        return overlaps(bare(candTitle), bare(title))
    }

    private val geniusAside = Regex("""\s*\([^)]*\)""")
    private val lastAside = Regex("""\s*\([^)]*\)\s*$""")

    private val geniusContainer = Regex("<div[^>]*data-lyrics-container=\"true\"[^>]*>", RegexOption.IGNORE_CASE)
    // Above the lyrics, in the first container: the contributors, the translations and the song's description.
    private val geniusHeader = Regex("<div[^>]*data-exclude-from-selection=\"true\"[^>]*>", RegexOption.IGNORE_CASE)
    // Built once: tidy() runs on every line of a parsed song and every word of a word-synced one.
    private val spaces = Regex("\\s+")
    private val htmlBreak = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE)

    /** Where the div whose content starts at [from] closes (nested divs balanced), or -1. */
    private fun divEnd(html: String, from: Int): Int {
        var depth = 1
        var i = from
        while (i < html.length) {
            when {
                html.startsWith("<div", i, ignoreCase = true) -> depth++
                html.startsWith("</div", i, ignoreCase = true) -> { depth--; if (depth == 0) return i }
            }
            i++
        }
        return -1
    }

    /** [part] without Genius's header blocks (see [geniusHeader]). */
    internal fun withoutGeniusHeader(part: String): String {
        var out = part
        while (true) {
            val m = geniusHeader.find(out) ?: return out
            val end = divEnd(out, m.range.last + 1).takeIf { it >= 0 } ?: return out
            val close = out.indexOf('>', end).takeIf { it >= 0 } ?: return out
            out = out.removeRange(m.range.first, close + 1)
        }
    }

    /** The lyrics containers of a Genius song page, as plain text (nested divs balanced). */
    internal fun geniusText(html: String): String? {
        val parts = geniusContainer.findAll(html).mapNotNull { m ->
            val start = m.range.last + 1
            divEnd(html, start).takeIf { it >= 0 }?.let { html.substring(start, it) }
        }.toList()
        if (parts.isEmpty()) return null
        return parts.joinToString("\n") { part ->
            androidx.core.text.HtmlCompat.fromHtml(withoutGeniusHeader(part).replace(htmlBreak, "\n"), androidx.core.text.HtmlCompat.FROM_HTML_MODE_LEGACY)
                .toString()
        }.trim().takeIf { it.isNotEmpty() }
    }

    // ── 2. LRCLIB ──
    private fun lrclibGet(title: String, artist: String, album: String, durationSec: Int): Lyrics? {
        val url = buildString {
            append("$LRCLIB/get?track_name=").append(enc(title))
            append("&artist_name=").append(enc(artist))
            if (album.isNotBlank()) append("&album_name=").append(enc(album))
            if (durationSec > 0) append("&duration=").append(durationSec)
        }
        val o = httpGet(url, provider = "lrclib")?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
        if (!isPlausibleMatch(o.optString("trackName"), o.optString("artistName"), o.optInt("duration"), title, artist, durationSec)) return null
        return parseLrclib(o)
    }

    private fun lrclibSearch(url: String, title: String, artist: String, durationSec: Int): Lyrics? {
        val arr = httpGet(url, provider = "lrclib")?.let { runCatching { JSONArray(it) }.getOrNull() } ?: return null
        // Of the plausible candidates, prefer synced lyrics, then the closest duration.
        var best: JSONObject? = null
        var bestScore = Long.MAX_VALUE
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val dur = o.optInt("duration", 0)
            if (!isPlausibleMatch(o.optString("trackName"), o.optString("artistName"), dur, title, artist, durationSec)) continue
            val hasSynced = o.optString("syncedLyrics").isNotBlank() && !o.isNull("syncedLyrics")
            val diff = if (durationSec > 0 && dur > 0) kotlin.math.abs(dur - durationSec).toLong() else 0L
            val score = diff + (if (hasSynced) 0 else 100_000)
            if (score < bestScore) { bestScore = score; best = o }
        }
        return best?.let { parseLrclib(it) }
    }

    private fun parseLrclib(o: JSONObject): Lyrics? {
        val synced = o.optString("syncedLyrics").takeIf { it.isNotBlank() && !o.isNull("syncedLyrics") }
        if (synced != null) {
            val lines = parseLrc(synced)
            if (lines.isNotEmpty()) return Lyrics(lines, synced = true, provider = "LRCLIB")
        }
        val plain = o.optString("plainLyrics").takeIf { it.isNotBlank() && !o.isNull("plainLyrics") } ?: return null
        return Lyrics(plain.split("\n").map { LyricLine(0L, it) }, synced = false, provider = "LRCLIB")
    }

    // ── Word by word: LyricsPlus (Apple Music's timing, concurrent mirror race matching BitChord) ──
    private const val LYRICS_PLUS_ORDER = "apple,lyricsplus,musixmatch-word,qq,deezer,musixmatch"
    private val LYRICS_PLUS = listOf(
        "https://lyricsplus.prjktla.my.id",
        "https://lyricsplus.atomix.one",
        "https://lyricsplus.binimum.org",
        "https://lyricsplus-seven.vercel.app",
        "https://lyrics-plus-backend.vercel.app",
        "https://lyricsplus.onrender.com",
    )
    private val lastGoodLyricsPlus = java.util.concurrent.atomic.AtomicReference<String?>(null)

    private suspend fun fromLyricsPlus(
        asked: String,
        title: String,
        artist: String,
        durationMs: Long,
        album: String = "",
        isrc: String? = null,
        forceBypass: Boolean = bypass.get() == true,
    ): Lyrics? = kotlinx.coroutines.supervisorScope {
        val q = buildString {
            append("title=").append(enc(asked))
            append("&artist=").append(enc(artist))
            if (album.isNotBlank()) append("&album=").append(enc(album))
            if (durationMs > 0) append("&duration=").append(durationMs / 1000)
            if (!isrc.isNullOrBlank()) append("&isrc=").append(enc(isrc))
            append("&source=").append(LYRICS_PLUS_ORDER)
        }
        val ordered = lastGoodLyricsPlus.get()?.let { listOf(it) + (LYRICS_PLUS - it) } ?: LYRICS_PLUS
        val winner = kotlinx.coroutines.CompletableDeferred<Lyrics?>()
        val remaining = java.util.concurrent.atomic.AtomicInteger(ordered.size)
        val jobs = ordered.map { base ->
            launch(kotlinx.coroutines.Dispatchers.IO) {
                val parsed = runCatching {
                    if (forceBypass) bypass.set(true)
                    try {
                        val body = httpGet("$base/v2/lyrics/get?$q", timeoutMs = 4500, provider = base) ?: return@runCatching null
                        val o = JSONObject(body)
                        val meta = o.optJSONObject("metadata")
                        if (meta != null && !sameSong(
                                meta.optString("title"),
                                meta.optString("artist"),
                                parseClock(meta.optString("totalDuration")),
                                title,
                                artist,
                                durationMs,
                            )
                        ) {
                            return@runCatching null
                        }
                        lyricsPlusLines(o)?.also { lastGoodLyricsPlus.set(base) }
                    } finally {
                        if (forceBypass) bypass.remove()
                    }
                }.getOrNull()
                if (parsed != null) {
                    winner.complete(parsed)
                } else if (remaining.decrementAndGet() == 0) {
                    winner.complete(null)
                }
            }
        }
        val result = winner.await()
        jobs.forEach { it.cancel() }
        result
    }

    /**
     * LyricsPlus's answer as lyrics. A line's backing vocals (`isBackground` syllables) are kept
     * apart from its words, `element.singer` ("v1", "v2") or `element` array ("opposite"/"right")
     * says who sings, and `translation` / `transliteration` are taken when a line has them.
     */
    internal fun lyricsPlusLines(o: JSONObject): Lyrics? {
        val meta = o.optJSONObject("metadata")
        val agentsObj = meta?.optJSONObject("agents")
        val arr = o.optJSONArray("lyrics") ?: return null
        var translationLanguage: String? = null
        val lines = ArrayList<LyricLine>()
        fun mapSyllables(objs: List<JSONObject>, sylHasSpaces: Boolean, sylUsesPart: Boolean): List<LyricWord>? {
            if (objs.isEmpty()) return null
            return objs.mapIndexed { idx, w ->
                val t = w.optLong("time")
                val rawText = w.optString("text")
                val part = w.optBoolean("part", false)
                val lastCh = rawText.lastOrNull()
                val needsSpace = sylUsesPart && !sylHasSpaces && !part && idx < objs.lastIndex &&
                    lastCh != null && !lastCh.isWhitespace() &&
                    lastCh != '-' && lastCh != '–' && lastCh != '—' &&
                    rawText.none { ch ->
                        Character.UnicodeBlock.of(ch) in setOf(
                            Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS,
                            Character.UnicodeBlock.HIRAGANA,
                            Character.UnicodeBlock.KATAKANA,
                            Character.UnicodeBlock.HANGUL_SYLLABLES,
                        )
                    }
                LyricWord(t, t + w.optLong("duration"), if (needsSpace) "$rawText " else rawText)
            }.filter { it.text.isNotEmpty() }.takeIf { it.isNotEmpty() }
        }
        for (i in 0 until arr.length()) {
            val l = arr.optJSONObject(i) ?: continue
            val syl = l.optJSONArray("syllabus")
            val all = syl?.let { s -> (0 until s.length()).mapNotNull { j -> s.optJSONObject(j) } }.orEmpty()
            val sylHasSpaces = all.any { ' ' in it.optString("text") }
            val sylUsesPart = all.any { it.has("part") }
            var words = mapSyllables(all.filterNot { it.optBoolean("isBackground") }, sylHasSpaces, sylUsesPart)
            var back = mapSyllables(all.filter { it.optBoolean("isBackground") }, sylHasSpaces, sylUsesPart)
            // A line of backing vocals only is a line of its own.
            if (words == null && back != null) { words = back; back = null }
            val text = words?.joinToString("") { it.text }?.trim() ?: l.optString("text").trim()
            if (text.isEmpty()) continue
            val tr = l.opt("translation")
            val translation = textOf(tr)?.takeIf { LyricsMatch.key(it) != LyricsMatch.key(text) }
            if (translation != null && translationLanguage == null) translationLanguage = (tr as? JSONObject)?.optString("lang")?.ifBlank { null }
            val roman = textOf(l.opt("transliteration"))?.takeIf { LyricsMatch.key(it) != LyricsMatch.key(text) }
            val rawStart = l.optLong("time")
            val effectiveStart = if (words != null) minOf(rawStart, words.first().startMs) else rawStart
            val lineDur = l.optLong("duration", 0L)
            val sungUntil = if (lineDur > 0L) (rawStart + lineDur).takeIf { it > effectiveStart } else null
            val elem = l.opt("element")
            val voice = when (elem) {
                is JSONObject -> {
                    val singer = elem.optString("singer").takeIf { it.isNotBlank() }
                    val agentType = singer?.let { agentsObj?.optJSONObject(it)?.optString("type") }
                    if (agentType != null && !agentType.equals("person", ignoreCase = true)) 0 else voiceOf(singer)
                }
                is JSONArray -> {
                    val tags = (0 until elem.length()).map { idx -> elem.optString(idx).lowercase() }
                    if (tags.any { "opposite" in it || "right" in it }) 2 else 1
                }
                else -> null
            }
            lines += LyricLine(
                effectiveStart, text, words, translation, roman,
                voice = voice,
                background = back?.joinToString("") { it.text }?.let(::backingText),
                backgroundWords = back,
                sungUntilMs = sungUntil,
            )
        }
        if (lines.isEmpty()) return null
        lines.sortBy { it.timeMs }
        val source = meta?.optString("source").orEmpty()
        return Lyrics(lines, synced = true, language = meta?.optString("language")?.takeIf { it.isNotBlank() },
            provider = if (source.contains("apple", true)) "Apple Music · LyricsPlus" else "LyricsPlus",
            translationLanguage = translationLanguage.takeIf { lines.any { it.translation != null } })
    }

    /** A string, or the `text` of an object: what a source gives as a translation or a romanization. */
    private fun textOf(v: Any?): String? =
        when (v) { is String -> v; is JSONObject -> v.optString("text"); else -> null }?.trim()?.ifEmpty { null }

    /** "v1" → 1, "v2" → 2; Apple's "v1000" (everyone) → 0; anything else is unknown. */
    internal fun voiceOf(agent: String?): Int? =
        agent?.trim()?.removePrefix("v")?.toIntOrNull()?.takeIf { it >= 0 }?.let { if (it >= 1000) 0 else it }

    /** Backing vocals as plain text: "(Woo-hoo)" → "Woo-hoo". */
    private fun backingText(s: String): String? = s.replace(spaces, " ").trim().removeSurrounding("(", ")").trim().ifEmpty { null }

    internal fun parseBetterLyricsJson(
        body: String,
        newParser: () -> org.xmlpull.v1.XmlPullParser = { android.util.Xml.newPullParser() },
    ): Lyrics? {
        val content = unwrapProviderBody(body) ?: return null
        val unescaped = if (content.contains("&lt;tt", ignoreCase = true)) decodeEntitiesSinglePass(content) else content
        if (unescaped.contains(Regex("""<tt(?:\s|>)""", RegexOption.IGNORE_CASE)) ||
            unescaped.contains("http://www.w3.org/ns/ttml", ignoreCase = true)
        ) {
            return parseTtml(unescaped, newParser)?.copy(provider = "BetterLyrics")
        }
        if (looksLikeKaraokeQrc(unescaped)) {
            val qrcLines = parseKaraokeQrc(unescaped)
            if (qrcLines.isNotEmpty()) return Lyrics(qrcLines, synced = true, provider = "BetterLyrics")
        }
        if (!unescaped.trimStart().startsWith("<")) {
            val lrcLines = parseLrc(unescaped)
            if (lrcLines.isNotEmpty()) return Lyrics(lrcLines, synced = true, provider = "BetterLyrics")
        }
        return null
    }

    private val PROVIDER_CONTENT_KEYS = listOf(
        "ttml", "ttmlContent", "lyrics", "lrc", "content", "text",
        "syncedLyrics", "plainLyrics", "lyric", "data", "result", "response",
    )

    private fun unwrapProviderBody(raw: String): String? {
        val trimmed = raw.replace("\uFEFF", "").trim()
        if (trimmed.isEmpty()) return null
        val obj = runCatching { JSONObject(trimmed) }.getOrNull() ?: return trimmed
        if (obj.optBoolean("isError", false) || obj.optString("ok") == "false") return null
        for (key in PROVIDER_CONTENT_KEYS) {
            val v = obj.opt(key) ?: continue
            when (v) {
                is String -> v.trim().takeIf { it.isNotEmpty() && it != "null" }?.let { return it }
                is JSONObject -> unwrapProviderBody(v.toString())?.let { return it }
            }
        }
        return null
    }

    private val qrcLine = Regex("""^\[(\d{1,8}),(\d{1,8})](.*)$""")
    private val qrcPrefixWord = Regex("""\((\d{1,8}),(\d{1,8})(?:,\d{1,8})?\)([^()]*)""")
    private val qrcSuffixWord = Regex("""([^()]*)\((\d{1,8}),(\d{1,8})(?:,\d{1,8})?\)""")
    private val qrcWordStamp = Regex("""\(\d{1,8},\d{1,8}(?:,\d{1,8})?\)""")
    private val qrcContentAttr = Regex("""LyricContent\s*=\s*"([^"]*)"""", RegexOption.IGNORE_CASE)

    private fun extractQrcBody(raw: String): String =
        qrcContentAttr.find(raw)?.groupValues?.get(1) ?: raw

    private fun looksLikeKaraokeQrc(raw: String): Boolean =
        extractQrcBody(raw).lineSequence().any { line ->
            qrcLine.matchEntire(line.trim())?.groupValues?.get(3)?.let {
                qrcPrefixWord.containsMatchIn(it) || qrcSuffixWord.containsMatchIn(it)
            } == true
        }

    internal fun parseKaraokeQrc(raw: String): List<LyricLine> =
        extractQrcBody(raw).lineSequence().mapNotNull { source ->
            val m = qrcLine.matchEntire(source.trim()) ?: return@mapNotNull null
            val lineStart = m.groupValues[1].toLong()
            val lineDur = m.groupValues[2].toLong()
            val body = m.groupValues[3]
            val pref = qrcPrefixWord.findAll(body).map { w ->
                val s = w.groupValues[1].toLong()
                LyricWord(s, s + w.groupValues[2].toLong(), decodeEntitiesSinglePass(w.groupValues[3]))
            }.filter { it.text.isNotEmpty() }.toList()
            val suff = qrcSuffixWord.findAll(body).map { w ->
                val s = w.groupValues[2].toLong()
                LyricWord(s, s + w.groupValues[3].toLong(), decodeEntitiesSinglePass(w.groupValues[1]))
            }.filter { it.text.isNotEmpty() }.toList()
            val words = if (pref.sumOf { it.text.length } >= suff.sumOf { it.text.length }) pref else suff
            if (words.isEmpty()) return@mapNotNull null
            val text = decodeEntitiesSinglePass(body.replace(qrcWordStamp, "")).replace(spaces, " ").trim()
            val effStart = minOf(lineStart, words.first().startMs)
            val sungUntil = if (lineDur > 0L) (lineStart + lineDur).takeIf { it > effStart } else null
            if (text.isEmpty() || text.contains(" : ")) null
            else LyricLine(effStart, text, words, sungUntilMs = sungUntil)
        }.toList()

    private fun ytmVideoId(trackId: String): String? {
        val clean = trackId.removePrefix("ytm:video:").trim()
        return clean.takeIf { it.length == 11 && it.all { c -> c.isLetterOrDigit() || c == '-' || c == '_' } }
    }

    private fun fromSimpMusic(videoId: String, durationSec: Int): Lyrics? {
        val body = httpGet("https://api-lyrics.simpmusic.org/v1/$videoId", timeoutMs = 4500, provider = "simpmusic") ?: return null
        val root = runCatching { JSONObject(body) }.getOrNull() ?: return null
        if (!root.optBoolean("success", false)) return null
        val arr = root.optJSONArray("data") ?: return null
        var bestWord: List<LyricLine>? = null
        var bestWordDiff = Int.MAX_VALUE
        var bestSynced: List<LyricLine>? = null
        var bestPlain: List<LyricLine>? = null
        var bestDiff = Int.MAX_VALUE
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val itemDur = item.optInt("duration", 0)
            val diff = if (durationSec > 0 && itemDur > 0) kotlin.math.abs(itemDur - durationSec) else 0
            if (durationSec > 0 && itemDur > 0 && diff > 10) continue
            val rich = item.optString("richSyncLyrics").takeIf { it.isNotBlank() }?.let(::parseLrc)?.takeIf { lines -> lines.any { !it.words.isNullOrEmpty() } }
            if (rich != null && diff < bestWordDiff) {
                bestWord = rich
                bestWordDiff = diff
            }
            if (diff < bestDiff) {
                val synced = item.optString("syncedLyrics").takeIf { it.isNotBlank() }?.let(::parseLrc)?.takeIf { it.isNotEmpty() }
                if (synced != null) {
                    bestSynced = synced
                    bestDiff = diff
                } else if (bestPlain == null) {
                    bestPlain = item.optString("plainLyrics").takeIf { it.isNotBlank() }
                        ?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() }
                        ?.map { LyricLine(0L, it) }?.takeIf { it.isNotEmpty() }
                }
            }
        }
        return when {
            bestWord != null -> Lyrics(bestWord, synced = true, provider = "SimpMusic")
            bestSynced != null -> Lyrics(bestSynced, synced = true, provider = "SimpMusic")
            bestPlain != null -> Lyrics(bestPlain, synced = false, provider = "SimpMusic")
            else -> null
        }
    }

    private fun fromBetterLyrics(asked: String, artist: String, durationMs: Long, album: String = ""): Lyrics? {
        val dur = (durationMs / 1000).toInt()
        fun query(base: String): Lyrics? {
            val url = buildString {
                append(base).append("?s=").append(enc(asked))
                if (artist.isNotBlank()) append("&a=").append(enc(artist))
                if (dur > 0) append("&d=").append(dur)
                if (album.isNotBlank()) append("&al=").append(enc(album))
            }
            val body = httpGet(url, timeoutMs = 5000, provider = "betterlyrics") ?: return null
            return parseBetterLyricsJson(body)
        }
        return query("https://lyrics-api.boidu.dev/getLyrics")
            ?: query("https://lyrics-api.boidu.dev/qq/getLyrics")
    }

    // ── Word by word: BiniLyrics (Apple Music TTML + ISRC resolver from BitChord) ──
    private data class BiniHit(val isrc: String?, val lyricsUrl: String?)

    private fun biniIdentify(
        asked: String,
        title: String,
        artist: String,
        album: String,
        durationMs: Long,
    ): BiniHit? {
        val dur = (durationMs / 1000).toInt()
        val url = buildString {
            append("https://lyrics-api.binimum.org/?track=").append(enc(asked))
            if (artist.isNotBlank()) append("&artist=").append(enc(artist))
            if (album.isNotBlank()) append("&album=").append(enc(album))
            if (dur > 0) append("&duration=").append(dur)
        }
        val body = httpGet(url, timeoutMs = 4500, provider = "binilyrics") ?: return null
        val results = runCatching { JSONObject(body).optJSONArray("results") }.getOrNull() ?: return null
        val hit = (0 until results.length()).mapNotNull { results.optJSONObject(it) }.firstOrNull {
            sameSong(
                it.optString("track_name"),
                it.optString("artist_name"),
                it.optLong("duration", 0L) * 1000L,
                title,
                artist,
                durationMs,
            )
        } ?: return null
        return BiniHit(
            isrc = hit.optString("isrc").takeIf { it.isNotBlank() },
            lyricsUrl = hit.optString("lyricsUrl").takeIf { it.isNotBlank() },
        )
    }

    private fun fromBiniLyricsHit(
        preResolved: BiniHit?,
        asked: String,
        title: String,
        artist: String,
        album: String,
        durationMs: Long,
    ): Lyrics? {
        val hit = preResolved ?: biniIdentify(asked, title, artist, album, durationMs) ?: return null
        val lyricsUrl = hit.lyricsUrl ?: return null
        val ttml = httpGet(lyricsUrl, timeoutMs = 6000, provider = "binilyrics") ?: return null
        return parseTtml(ttml)?.copy(provider = "Apple Music · BiniLyrics")
    }

    private fun fromBiniLyrics(
        asked: String,
        title: String,
        artist: String,
        album: String,
        durationMs: Long,
        onIsrc: (String) -> Unit = {},
    ): Lyrics? {
        val hit = biniIdentify(asked, title, artist, album, durationMs) ?: return null
        hit.isrc?.let(onIsrc)
        return fromBiniLyricsHit(hit, asked, title, artist, album, durationMs)
    }

    // ── Word by word: lrc.red (Apple Music TTML, found by ISRC) ──
    private fun fromLrcRed(
        asked: String,
        title: String,
        artist: String,
        durationMs: Long,
        knownIsrc: String? = null,
    ): Lyrics? {
        val isrc = knownIsrc?.takeIf { it.isNotBlank() } ?: run {
            val search = httpGet("https://lrc.red/search.json?q=${enc("$asked $artist")}", timeoutMs = 5000, provider = "lrcred") ?: return null
            val hits = runCatching { JSONObject(search).optJSONArray("hits") }.getOrNull() ?: return null
            val hit = (0 until hits.length()).mapNotNull { hits.optJSONObject(it) }.firstOrNull {
                sameSong(it.optString("title"), it.optString("artist"), (it.optDouble("duration", 0.0) * 1000).toLong(), title, artist, durationMs)
            } ?: return null
            hit.optString("isrc").takeIf { it.isNotBlank() } ?: return null
        }
        val ttml = httpGet("https://lrc.red/s/${enc(isrc)}.ttml", timeoutMs = 6000, provider = "lrcred") ?: return null
        return parseTtml(ttml)?.copy(provider = "Apple Music · lrc.red")
    }

    /**
     * Apple Music's TTML: a <p> per line (its `ttm:agent` says who sings), a timed <span> per word,
     * backing vocals in a `ttm:role="x-bg"` span (kept apart from the line), and a translation and a
     * romanization either in the head (`translation` / `transliteration`, a `text for="L1"` per line,
     * the line's `*:key`) or inside the line (`x-translation` / `x-roman` spans). [newParser]: a pull
     * parser without namespace processing (tests bring their own).
     */
    internal fun parseTtml(xml: String, newParser: () -> org.xmlpull.v1.XmlPullParser = { android.util.Xml.newPullParser() }): Lyrics? = runCatching {
        val p = newParser()
        p.setFeature(org.xmlpull.v1.XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        p.setInput(java.io.StringReader(xml))
        fun attr(name: String): String? {
            p.getAttributeValue(null, name)?.let { return it }
            val local = name.substringAfterLast(':')
            for (i in 0 until p.attributeCount) {
                val n = p.getAttributeName(i) ?: continue
                if (n == name || n == local || n.endsWith(":$local")) return p.getAttributeValue(i)
            }
            return null
        }
        fun localTag(): String = p.name?.substringAfterLast(':').orEmpty()
        fun lineKey() = attr("itunes:key") ?: attr("key")
        fun tidy(sb: CharSequence) = sb.toString().replace(spaces, " ").trim()

        class TimedSpan(val start: Long, val end: Long, val buf: StringBuilder = StringBuilder(), var hasTimedChild: Boolean = false)

        // Head: <ttm:agent xml:id="..." type="person|group|other"/> + first translation & transliteration by line key.
        val agentIsPerson = LinkedHashMap<String, Boolean>()
        val headTranslation = HashMap<String, String>()
        val headRoman = HashMap<String, String>()
        var translationLanguage: String? = null
        var headKind = 0; var headSeenTr = false; var headSeenRo = false
        var headKey: String? = null; var headText = StringBuilder(); var headSkip = 0

        data class RawTtmlLine(
            val line: LyricLine,
            val rawAgent: String?,
        )

        // Body
        val rawLines = ArrayList<RawTtmlLine>()
        var lineStart = -1L
        var lineEnd = -1L
        var words: MutableList<LyricWord>? = null
        var plain = StringBuilder()
        val spanStack = ArrayDeque<TimedSpan>()
        var role: String? = null; var roleDepth = 0
        var key: String? = null; var rawAgent: String? = null
        var bgWords = ArrayList<LyricWord>(); var bgPlain = StringBuilder()
        val bgStack = ArrayDeque<TimedSpan>()
        var bgSpan = longArrayOf(-1, 0)
        var inTr = StringBuilder(); var inRo = StringBuilder()
        var inBody = false
        while (true) {
            when (p.next()) {
                org.xmlpull.v1.XmlPullParser.END_DOCUMENT -> break
                org.xmlpull.v1.XmlPullParser.START_TAG -> {
                    val tag = localTag()
                    when {
                        tag == "body" -> inBody = true
                        !inBody -> when {
                            tag == "agent" -> {
                                val id = attr("xml:id") ?: attr("id")
                                val type = attr("type")
                                if (!id.isNullOrBlank()) {
                                    agentIsPerson[id.trim()] = type.isNullOrBlank() || type.equals("person", ignoreCase = true)
                                }
                            }
                            headKey != null -> if (headSkip > 0) headSkip++ else if (attr("ttm:role")?.startsWith("x-") == true) headSkip = 1
                            tag == "translation" -> if (!headSeenTr) { headSeenTr = true; headKind = 1; translationLanguage = attr("xml:lang") } else headKind = -1
                            tag == "transliteration" -> if (!headSeenRo) { headSeenRo = true; headKind = 2 } else headKind = -1
                            tag == "text" && headKind > 0 -> { headKey = attr("for"); headText = StringBuilder(); headSkip = 0 }
                        }
                        role != null -> {
                            roleDepth++
                            if (role == "x-bg" && tag == "span") {
                                val bs = clock(attr("begin"))
                                val be = clock(attr("end"))
                                if (bs >= 0) bgStack.lastOrNull()?.hasTimedChild = true
                                bgStack.addLast(TimedSpan(bs, be))
                            }
                        }
                        attr("ttm:role")?.startsWith("x-") == true -> {
                            role = attr("ttm:role"); roleDepth = 1
                            if (role == "x-bg") {
                                bgSpan = longArrayOf(clock(attr("begin")), clock(attr("end")))
                                bgStack.clear()
                            }
                            if (role == "x-translation" && translationLanguage == null) translationLanguage = attr("xml:lang")
                        }
                        tag == "p" -> {
                            lineStart = clock(attr("begin"))
                            lineEnd = clock(attr("end"))
                            words = ArrayList()
                            plain = StringBuilder()
                            spanStack.clear()
                            key = lineKey()
                            rawAgent = attr("ttm:agent")?.trim()?.ifEmpty { null }
                            bgWords = ArrayList(); bgPlain = StringBuilder(); bgStack.clear()
                            inTr = StringBuilder(); inRo = StringBuilder()
                        }
                        tag == "span" && words != null -> {
                            val ws = clock(attr("begin"))
                            val we = clock(attr("end"))
                            if (ws >= 0) spanStack.lastOrNull()?.hasTimedChild = true
                            spanStack.addLast(TimedSpan(ws, we))
                        }
                    }
                }
                org.xmlpull.v1.XmlPullParser.TEXT -> {
                    val t = p.text
                    if (!inBody) {
                        if (headKey != null && headSkip == 0) headText.append(t)
                    } else if (words != null) when (role) {
                        null -> {
                            val activeTimed = spanStack.lastOrNull { it.start >= 0 && !it.hasTimedChild }
                            if (activeTimed != null) {
                                activeTimed.buf.append(t)
                            } else if (words!!.isNotEmpty()) {
                                val norm = t.replace(spaces, " ")
                                // Text between two words (e.g. a space or punctuation): attach to the preceding piece.
                                if (norm.isNotEmpty()) {
                                    words!![words!!.lastIndex] = words!!.last().let { it.copy(text = it.text + norm) }
                                }
                            }
                            plain.append(t)
                        }
                        "x-bg" -> {
                            bgPlain.append(t)
                            val activeBg = bgStack.lastOrNull { it.start >= 0 && !it.hasTimedChild }
                            if (activeBg != null) {
                                activeBg.buf.append(t)
                            } else if (bgWords.isNotEmpty()) {
                                val norm = t.replace(spaces, " ")
                                if (norm.isNotEmpty()) {
                                    bgWords[bgWords.lastIndex] = bgWords.last().let { it.copy(text = it.text + norm) }
                                }
                            }
                        }
                        "x-translation" -> inTr.append(t)
                        "x-roman" -> inRo.append(t)
                    }
                }
                org.xmlpull.v1.XmlPullParser.END_TAG -> {
                    val tag = localTag()
                    when {
                        !inBody -> when {
                            headKey != null && headSkip > 0 -> headSkip--
                            headKey != null && tag == "text" -> {
                                val text = tidy(headText).ifEmpty { null }
                                if (text != null) (if (headKind == 1) headTranslation else headRoman)[headKey!!] = text
                                headKey = null
                            }
                            tag == "translation" || tag == "transliteration" -> headKind = 0
                        }
                        role != null -> {
                            if (role == "x-bg" && tag == "span" && bgStack.isNotEmpty()) {
                                val closed = bgStack.removeLast()
                                if (closed.start >= 0 && !closed.hasTimedChild && closed.buf.isNotEmpty()) {
                                    bgWords.add(LyricWord(closed.start, maxOf(closed.start, closed.end), closed.buf.toString()))
                                }
                            }
                            roleDepth--
                            if (roleDepth == 0) {
                                // One span of backing vocals with no span of words inside: it is the one word.
                                if (role == "x-bg" && bgWords.isEmpty() && bgSpan[0] >= 0 && bgPlain.isNotBlank()) {
                                    bgWords.add(LyricWord(bgSpan[0], maxOf(bgSpan[0], bgSpan[1]), bgPlain.toString()))
                                }
                                role = null
                            }
                        }
                        tag == "span" && words != null && spanStack.isNotEmpty() -> {
                            val closed = spanStack.removeLast()
                            if (closed.start >= 0 && !closed.hasTimedChild && closed.buf.isNotEmpty()) {
                                words!!.add(LyricWord(closed.start, maxOf(closed.start, closed.end), closed.buf.toString()))
                            }
                        }
                        tag == "p" && words != null -> {
                            var text = tidy(plain)
                            if (words!!.isNotEmpty()) {
                                words!![0] = words!![0].let { it.copy(text = it.text.trimStart()) }
                                val lastIdx = words!!.lastIndex
                                words!![lastIdx] = words!![lastIdx].let { it.copy(text = it.text.trimEnd()) }
                            }
                            if (bgWords.isNotEmpty()) {
                                bgWords[0] = bgWords[0].let { it.copy(text = it.text.trimStart()) }
                                val lastBg = bgWords.lastIndex
                                bgWords[lastBg] = bgWords[lastBg].let { it.copy(text = it.text.trimEnd()) }
                            }
                            var foreground: List<LyricWord>? = words!!.filter { it.text.isNotEmpty() }.takeIf { it.isNotEmpty() }
                            var back: List<LyricWord>? = bgWords.filter { it.text.isNotEmpty() }.takeIf { it.isNotEmpty() }
                            var backText = backingText(tidy(bgPlain))
                            // A line of backing vocals only is a line of its own.
                            if (text.isEmpty() && backText != null) { text = backText; foreground = back; back = null; backText = null }
                            val fallbackStart = if (lineStart >= 0) lineStart else (foreground?.firstOrNull()?.startMs ?: -1L)
                            if (text.isNotEmpty() && fallbackStart >= 0) {
                                val effStart = if (foreground != null) minOf(fallbackStart, foreground.first().startMs) else fallbackStart
                                val sungUntil = if (lineEnd > effStart) lineEnd else null
                                val tr = tidy(inTr).ifEmpty { null } ?: key?.let(headTranslation::get)
                                val ro = tidy(inRo).ifEmpty { null } ?: key?.let(headRoman::get)
                                rawLines += RawTtmlLine(
                                    line = LyricLine(
                                        effStart, text, foreground,
                                        translation = tr?.takeIf { LyricsMatch.key(it) != LyricsMatch.key(text) },
                                        romanization = ro?.takeIf { LyricsMatch.key(it) != LyricsMatch.key(text) },
                                        voice = voiceOf(rawAgent),
                                        background = backText,
                                        backgroundWords = back,
                                        sungUntilMs = sungUntil,
                                    ),
                                    rawAgent = rawAgent,
                                )
                            }
                            words = null
                        }
                    }
                }
            }
        }
        if (rawLines.isEmpty()) return@runCatching null
        rawLines.sortBy { it.line.timeMs }
        // Resolve <ttm:agent> voices cleanly: group/other ("v1000") -> 0; named non-numeric agents or 3+ singers alternate sides like BitChord's LyricAlignments.
        val personIds = LinkedHashSet<String>()
        for (rl in rawLines) {
            val a = rl.rawAgent ?: continue
            val isPerson = agentIsPerson[a] ?: (voiceOf(a) != 0)
            if (isPerson) personIds.add(a)
        }
        val lines = rawLines.map { rl ->
            val a = rl.rawAgent
            val resolvedVoice = when {
                a == null -> null
                agentIsPerson[a] == false || voiceOf(a) == 0 -> 0
                voiceOf(a) != null && personIds.size <= 2 -> voiceOf(a)
                personIds.size >= 2 -> {
                    val idx = personIds.indexOf(a).coerceAtLeast(0)
                    (idx % 2) + 1
                }
                else -> voiceOf(a) ?: 1
            }
            rl.line.copy(voice = resolvedVoice)
        }
        Lyrics(lines, synced = true, translationLanguage = translationLanguage.takeIf { lines.any { it.translation != null } })
    }.getOrNull()

    /** TTML times: "11.859", "1:02.345" or "00:01:02.345" → ms. */
    private fun clock(v: String?): Long {
        if (v.isNullOrBlank()) return -1
        val parts = v.trim().removeSuffix("s").split(':')
        var ms = 0.0
        for (part in parts) ms = ms * 60 + (part.toDoubleOrNull() ?: return -1)
        return (ms * 1000).toLong()
    }
    private fun parseClock(v: String?): Long = clock(v).coerceAtLeast(0)

    // ── Word by word: Kugou (its own catalogue, strong in Asian music; KRC, encrypted) ──
    private val KRC_KEY = intArrayOf(64, 71, 97, 119, 94, 50, 116, 71, 81, 54, 49, 45, 206, 210, 110, 105)
    private val krcLine = Regex("""^\[(\d+),(\d+)](.*)$""")
    private val krcWord = Regex("""<(\d+),(\d+),\d+>([^<]*)""")

    private fun fromKugou(title: String, artist: String, durationMs: Long): Lyrics? {
        val search = httpGet("https://lyrics.kugou.com/search?ver=1&man=yes&client=pc&keyword=${enc("$artist - $title")}" +
            (if (durationMs > 0) "&duration=$durationMs" else ""), timeoutMs = 5000, provider = "kugou") ?: return null
        val cands = runCatching { JSONObject(search).optJSONArray("candidates") }.getOrNull() ?: return null
        val c = (0 until cands.length()).mapNotNull { cands.optJSONObject(it) }.firstOrNull {
            sameSong(it.optString("song"), it.optString("singer"), it.optLong("duration"), title, artist, durationMs)
        } ?: return null
        val dl = httpGet("https://lyrics.kugou.com/download?ver=1&client=pc&id=${c.optString("id")}&accesskey=${c.optString("accesskey")}&fmt=krc&charset=utf8", timeoutMs = 5000, provider = "kugou") ?: return null
        val content = runCatching { JSONObject(dl).optString("content") }.getOrNull()?.takeIf { it.isNotBlank() } ?: return null
        val krc = runCatching {
            val raw = android.util.Base64.decode(content, android.util.Base64.DEFAULT)
            val x = ByteArray(raw.size - 4) { i -> (raw[i + 4].toInt() xor KRC_KEY[i % KRC_KEY.size]).toByte() }
            java.util.zip.InflaterInputStream(x.inputStream()).readBytes().decodeToString()
        }.getOrNull() ?: return null
        val lines = krc.lines().mapNotNull { raw ->
            val m = krcLine.find(raw.trim()) ?: return@mapNotNull null
            val start = m.groupValues[1].toLong()
            val words = krcWord.findAll(m.groupValues[3]).map { w ->
                val s = start + w.groupValues[1].toLong(); LyricWord(s, s + w.groupValues[2].toLong(), w.groupValues[3])
            }.toList()
            val text = words.joinToString("") { it.text }.trim()
            // Kugou opens with credit lines ("作词：…"): not lyrics.
            if (text.isEmpty() || text.contains('：')) null else LyricLine(start, text, words.takeIf { it.isNotEmpty() })
        }
        if (lines.size < 3) return null
        return Lyrics(lines, synced = true, provider = "Kugou")
    }

    /**
     * The same song for the word-timed sources: one of its artists is ours, the title is ours
     * (asides left out, either may be longer), and the length is within 4 s when both are known.
     */
    internal fun sameSong(candTitle: String, candArtist: String, candDurationMs: Long, title: String, artist: String, durationMs: Long): Boolean {
        if (matchKey(artist).isEmpty() || (candArtist.split(',', '&', '、', '/') + candArtist).none { LyricsMatch.sameArtist(it, artist) }) return false
        val t = matchKey(title); val ct = matchKey(cleanTitle(candTitle))
        if (t.isEmpty() || !(ct == t || ct.startsWith(t) || t.startsWith(ct))) return false
        return durationMs <= 0 || candDurationMs <= 0 || kotlin.math.abs(candDurationMs - durationMs) <= 4_000
    }

    // ── Matching ──
    // Strip the noise Spotify puts in titles that other catalogues don't have:
    // "Song - 2011 Remaster", "Song (feat. X)", "Song [Bonus Track]".
    private val featTag = Regex("""\s*[(\[][^)\]]*(feat\.?|ft\.?|with )[^)\]]*[)\]]""", RegexOption.IGNORE_CASE)
    private val bracketTag = Regex("""\s*[(\[][^)\]]*(remaster|remastered|live|version|edit|mono|stereo|deluxe|bonus)[^)\]]*[)\]]""", RegexOption.IGNORE_CASE)
    private fun cleanTitle(title: String) =
        title.substringBefore(" - ").replace(featTag, "").replace(bracketTag, "").trim()

    // Letters and digits only, accents and case folded away ("Rosalía" is "rosalia").
    internal fun matchKey(s: String) = LyricsMatch.key(s)
    // Exact normalized identity is conservative: ambiguous fallbacks are rejected.
    private fun overlaps(a: String, b: String) = a.isNotEmpty() && a == b

    /**
     * Fallback hits are only used when they are the same song: same artist (accents and the
     * order of its words aside), same title (either may carry extras), and a similar length
     * when both are known.
     */
    internal fun isPlausibleMatch(
        candTitle: String, candArtist: String, candDurationSec: Int,
        title: String, artist: String, durationSec: Int,
    ): Boolean {
        if (!LyricsMatch.sameArtist(candArtist, artist)) return false
        if (!overlaps(matchKey(cleanTitle(candTitle)), matchKey(title))) return false
        return durationSec <= 0 || candDurationSec <= 0 || kotlin.math.abs(candDurationSec - durationSec) <= 3
    }

    // LRC & Enhanced LRC: "[mm:ss.xx] [v1:] [<mm:ss.xx>word ...]" with single-pass HTML/XML entity decoding.
    private val lrcTag = Regex("""\[(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val lrcVoiceTag = Regex("""^\s*(v\d+):\s*""", RegexOption.IGNORE_CASE)
    private val lrcWordStamp = Regex("""<(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?>""")
    private val entityToken = Regex("""&(?:#(\d+)|#x([0-9a-fA-F]+)|(amp|apos|quot|lt|gt));""")

    internal fun decodeEntitiesSinglePass(input: String): String {
        if ('&' !in input) return input
        return entityToken.replace(input) { m ->
            val dec = m.groupValues[1]
            val hex = m.groupValues[2]
            val named = m.groupValues[3]
            when {
                dec.isNotEmpty() -> dec.toIntOrNull()?.takeIf { it in 1..0x10FFFF }?.let { String(Character.toChars(it)) } ?: m.value
                hex.isNotEmpty() -> hex.toIntOrNull(16)?.takeIf { it in 1..0x10FFFF }?.let { String(Character.toChars(it)) } ?: m.value
                named == "amp" -> "&"
                named == "apos" -> "'"
                named == "quot" -> "\""
                named == "lt" -> "<"
                named == "gt" -> ">"
                else -> m.value
            }
        }
    }

    private fun stampPartsToMs(minStr: String, secStr: String, fracStr: String): Long {
        val ms = when (fracStr.length) {
            0 -> 0L
            1 -> fracStr.toLong() * 100
            2 -> fracStr.toLong() * 10
            else -> fracStr.take(3).toLong()
        }
        return minStr.toLong() * 60_000 + secStr.toLong() * 1_000 + ms
    }

    private fun parseEnhancedWords(rawBody: String, lineTimeMs: Long, nextLineTimeMs: Long? = null): List<LyricWord>? {
        val matches = lrcWordStamp.findAll(rawBody).toList()
        if (matches.isEmpty()) return null
        val runs = ArrayList<Pair<Long, String>>(matches.size)
        for (i in matches.indices) {
            val m = matches[i]
            val start = stampPartsToMs(m.groupValues[1], m.groupValues[2], m.groupValues[3])
            val segStart = m.range.last + 1
            val segEnd = if (i + 1 < matches.size) matches[i + 1].range.first else rawBody.length
            val segText = decodeEntitiesSinglePass(rawBody.substring(segStart, segEnd))
            runs.add(start to segText)
        }
        // Drop trailing closing stamps (`<mm:ss.xx>` with blank text) while preserving their start as the preceding word's end!
        val lastContentIdx = runs.indexOfLast { it.second.isNotBlank() }
        if (lastContentIdx < 0) return null
        val words = ArrayList<LyricWord>()
        for (i in 0..lastContentIdx) {
            val (start, txt) = runs[i]
            if (txt.isBlank()) continue
            val nextStart = runs.drop(i + 1).firstOrNull()?.first
                ?: nextLineTimeMs?.takeIf { it > start }
                ?: (start + 600L)
            words.add(LyricWord(start, maxOf(start, nextStart), txt))
        }
        return words.takeIf { it.isNotEmpty() }
    }

    private fun parseLrc(lrc: String): List<LyricLine> {
        data class PendingLrc(val timeMs: Long, val stripped: String, val body: String, val voice: Int?)
        val rawParsed = ArrayList<PendingLrc>()
        for (raw in lrc.split("\n")) {
            val tags = lrcTag.findAll(raw).toList()
            if (tags.isEmpty()) continue
            val afterStamps = raw.substring(tags.last().range.last + 1)
            val voiceMatch = lrcVoiceTag.find(afterStamps)
            val voice = voiceMatch?.groupValues?.get(1)?.let(::voiceOf)
            val body = voiceMatch?.let { afterStamps.substring(it.range.last + 1) } ?: afterStamps
            val stripped = decodeEntitiesSinglePass(body.replace(lrcWordStamp, "")).trim().ifEmpty { "♪" }
            for (m in tags) {
                val timeMs = stampPartsToMs(m.groupValues[1], m.groupValues[2], m.groupValues[3])
                rawParsed.add(PendingLrc(timeMs, stripped, body, voice))
            }
        }
        val sortedPending = rawParsed.sortedBy { it.timeMs }
        // Collapse runs of empty (instrumental) lines into one ♪.
        val deduped = sortedPending.filterIndexed { i, l -> !(l.stripped == "♪" && i > 0 && sortedPending[i - 1].stripped == "♪") }
        return deduped.mapIndexed { idx, item ->
            val nextTimeMs = deduped.getOrNull(idx + 1)?.timeMs
            val words = if (item.stripped == "♪") null else parseEnhancedWords(item.body, item.timeMs, nextTimeMs)
            val effTimeMs = if (words != null) minOf(item.timeMs, words.first().startMs) else item.timeMs
            LyricLine(effTimeMs, item.stripped, words = words, voice = item.voice)
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    /**
     * A GET, its body on a 200, else null. [provider] (the health id, see [LyricsHealth]): a 5xx, a
     * 429 or an exception counts against it, any other answer (a 404 too) is an answer; a provider
     * set aside is not asked at all, unless asked for by hand ([fetchFrom]).
     */
    private fun httpGet(spec: String, timeoutMs: Int = 5000, provider: String? = null): String? {
        if (provider != null && bypass.get() != true) health.reason(provider)?.let {
            Log.d("LyricsApi", "$provider set aside ($it)")
            health.skipped()
            return null
        }
        return runCatching {
            com.music.spotui.data.DataSaver.check()
            val conn = (URL(spec).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("User-Agent", UA)
                setRequestProperty("Accept", "application/json, text/html;q=0.9, */*;q=0.8")
            }
            try {
                val code = conn.responseCode
                if (code != 200) {
                    Log.d("LyricsApi", "HTTP $code for $spec")
                    if (provider == null) health.skipped()
                    else if (code >= 500 || code == 429 || code == 408) health.failed(provider)
                    else health.answered(provider)
                    return null
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                provider?.let(health::answered)
                body
            } finally {
                conn.disconnect()
            }
        }.getOrElse {
            Log.d("LyricsApi", "request failed: ${it.message}")
            if (provider == null || it is com.music.spotui.data.DataSaver.Blocked) health.skipped() else health.failed(provider)
            null
        }
    }

    /**
     * [provider]'s answer for [track]: not asked again for [LyricsHealth.MISSING_MS] after it had
     * no lyrics (a failed or skipped request is not "no lyrics": it is asked again).
     */
    private inline fun asking(provider: String, track: Track, block: () -> Lyrics?): Lyrics? {
        if (health.isMissing(track.key, provider)) return null
        val lostBefore = health.lostCount()
        val found = block()
        if (found == null && health.lostCount() == lostBefore) health.noteMissing(track.key, provider)
        return found
    }
}
