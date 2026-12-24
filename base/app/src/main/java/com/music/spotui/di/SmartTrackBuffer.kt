/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * app/src/main/java/com/music/bitchord/playback/SmartBufferProtocol.kt,
 * SmartBufferHandover.kt, and SmartTrackBuffer.kt (v1.12).
 * Integrated for Revera.
 */
package com.music.spotui.di

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.music.spotui.data.preferences.BitChordAudioPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.coroutineContext

/**
 * Pure protocol helpers for BitChord v1.12 Smart Track Buffering.
 *
 * Kept free of Android framework state so every Content-Range edge case, adaptive chunk profile,
 * and completion transition can be verified deterministically in JVM unit tests.
 */
object SmartBufferProtocol {

    enum class BufferState {
        IDLE,
        BUFFERING,
        PARTIALLY_BUFFERED,
        FULLY_BUFFERED,
    }

    data class ContentRange(
        val start: Long,
        val end: Long,
        val total: Long,
    )

    data class BufferProfile(
        val bytesPerSecond: Long,
        val chunkBytes: Long,
        val seekAheadBytes: Long,
    )

    const val MIN_CHUNK_BYTES = 256L * 1024L
    const val DEFAULT_CHUNK_BYTES = 2L * 1024L * 1024L
    const val MAX_CHUNK_BYTES = 8L * 1024L * 1024L
    const val MIN_SEEK_AHEAD_BYTES = 256L * 1024L
    const val MAX_SEEK_AHEAD_BYTES = 4L * 1024L * 1024L
    const val HANDOVER_CHECK_EVERY_BYTES = 64L * 1024L

    private const val CHUNK_SECONDS = 12L
    private const val SEEK_AHEAD_SECONDS = 6L

    private val CONTENT_RANGE =
        Regex("""^bytes\s+(\d+)-(\d+)/(\d+|\*)\s*$""", RegexOption.IGNORE_CASE)
    private val UNSATISFIED_RANGE =
        Regex("""^bytes\s+\*/(\d+)\s*$""", RegexOption.IGNORE_CASE)
    private val CLEN_QUERY =
        Regex("""(?:[?&])clen=(\d+)(?:&|#|$)""", RegexOption.IGNORE_CASE)

    /** Extracts a positive `clen` total-bytes query parameter when present (e.g. YouTube / CDN URLs). */
    fun contentLengthFromQuery(url: String): Long? =
        CLEN_QUERY.find(url)?.groupValues?.getOrNull(1)?.toLongOrNull()?.takeIf { it > 0L }

    /**
     * Parses a verified `Content-Range: bytes start-end/total` header.
     * Returns `null` when malformed, inverted, or when total is unknown (`*`).
     */
    fun parseContentRange(header: String?): ContentRange? {
        if (header.isNullOrBlank()) return null
        val match = CONTENT_RANGE.matchEntire(header.trim()) ?: return null
        val start = match.groupValues[1].toLongOrNull() ?: return null
        val end = match.groupValues[2].toLongOrNull() ?: return null
        val totalToken = match.groupValues[3]
        if (totalToken == "*") return null
        val total = totalToken.toLongOrNull() ?: return null
        if (start < 0L || end < start || total <= end) return null
        return ContentRange(start = start, end = end, total = total)
    }

    /** Parses `Content-Range: bytes * / total` from an HTTP 416 response. */
    fun parseContentRangeTotal(header: String?): Long? {
        if (header.isNullOrBlank()) return null
        val match = UNSATISFIED_RANGE.matchEntire(header.trim()) ?: return null
        return match.groupValues[1].toLongOrNull()?.takeIf { it > 0L }
    }

    fun stateOf(writtenBytes: Long, totalBytes: Long, active: Boolean): BufferState = when {
        totalBytes > 0L && writtenBytes >= totalBytes -> BufferState.FULLY_BUFFERED
        active && writtenBytes >= 0L -> BufferState.BUFFERING
        writtenBytes > 0L -> BufferState.PARTIALLY_BUFFERED
        else -> BufferState.IDLE
    }

    /** Computes the inclusive `(start, end)` range header bounds for the next chunk from [position]. */
    fun nextChunk(position: Long, totalBytes: Long, chunkBytes: Long = DEFAULT_CHUNK_BYTES): Pair<Long, Long>? {
        if (position < 0L || totalBytes <= 0L || position >= totalBytes) return null
        val step = chunkBytes.coerceIn(MIN_CHUNK_BYTES, MAX_CHUNK_BYTES)
        val end = (position + step - 1L).coerceAtMost(totalBytes - 1L)
        return position to end
    }

    /** Computes an adaptive chunk and seek-ahead byte budget from stream bitrate / PCM format. */
    fun profileFor(
        bitrateKbps: Int = 0,
        bitDepth: Int = 0,
        sampleRateHz: Int = 0,
        channels: Int = 2,
        durationSeconds: Int = 0,
        totalBytes: Long = 0L,
    ): BufferProfile {
        val bps = when {
            bitrateKbps > 0 -> (bitrateKbps * 1000L) / 8L
            totalBytes > 0L && durationSeconds > 0 -> totalBytes / durationSeconds
            bitDepth > 0 && sampleRateHz > 0 && channels > 0 ->
                ((sampleRateHz.toLong() * (bitDepth / 8).coerceAtLeast(2) * channels) * 6L) / 10L
            else -> 40_000L // ~320 kbps fallback
        }.coerceAtLeast(8_000L)

        val chunk = roundUp64K((bps * CHUNK_SECONDS).coerceIn(MIN_CHUNK_BYTES, MAX_CHUNK_BYTES))
        val seekAhead = roundUp64K((bps * SEEK_AHEAD_SECONDS).coerceIn(MIN_SEEK_AHEAD_BYTES, MAX_SEEK_AHEAD_BYTES))
        return BufferProfile(
            bytesPerSecond = bps,
            chunkBytes = chunk,
            seekAheadBytes = seekAhead,
        )
    }

    private fun roundUp64K(bytes: Long): Long {
        val unit = 64L * 1024L
        return ((bytes + unit - 1L) / unit) * unit
    }
}

/**
 * Random-access view of locally buffered bytes for a single track.
 * [readAt] never advances a shared file pointer, so concurrent opens and rapid seeks are race-free.
 */
internal interface BufferedPlayback {
    val totalBytes: Long
    val availablePrefix: Long
    val complete: Boolean
    fun availableFrom(position: Long): Long
    fun readAt(position: Long, buffer: ByteArray, offset: Int, length: Int): Int
    fun close()
}

internal interface HandoverChannel<T> {
    fun open(payload: T, position: Long, length: Long): Long
    fun read(buffer: ByteArray, offset: Int, length: Int): Int
    fun close()
}

internal data class HandoverRequest<T>(
    val playbackUri: String,
    val position: Long,
    val length: Long,
    val payload: T,
)

/**
 * Platform-independent handover engine that serves bytes from a [BufferedPlayback] whenever
 * the requested offset is present on disk, falls back to upstream on undownloaded seek-ahead gaps,
 * and seamlessly switches back to disk at the next checkpoint without rebuilding MediaSource.
 */
internal class HandoverEngine<T>(
    private val createUpstream: (T) -> HandoverChannel<T>,
    private val acquirePlayback: (String) -> BufferedPlayback?,
    private val checkEveryBytes: Long = SmartBufferProtocol.HANDOVER_CHECK_EVERY_BYTES,
) {
    var readingFromBuffer: Boolean = false
        private set

    private var activeUpstream: HandoverChannel<T>? = null
    private var local: BufferedPlayback? = null
    private var request: HandoverRequest<T>? = null
    private var position = 0L
    private var bytesSinceCheck = 0L

    fun open(req: HandoverRequest<T>): Long {
        close()
        if (req.position < 0L) throw IOException("Negative position: ${req.position}")
        request = req
        position = req.position
        bytesSinceCheck = 0L

        val buf = runCatching { acquirePlayback(req.playbackUri) }.getOrNull()
        local = buf
        if (buf != null && canServe(buf, position)) {
            readingFromBuffer = true
            return localLength(req, buf, position)
        }

        return try {
            val upstream = createUpstream(req.payload)
            activeUpstream = upstream
            readingFromBuffer = false
            upstream.open(req.payload, req.position, req.length)
        } catch (e: Throwable) {
            if (buf != null && canServe(buf, position)) {
                readingFromBuffer = true
                return localLength(req, buf, position)
            }
            close()
            throw e
        }
    }

    fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val req = request ?: return C.RESULT_END_OF_INPUT
        if (length == 0) return 0
        val endBound = if (req.length >= 0L) req.position + req.length else Long.MAX_VALUE

        repeat(4) {
            val remaining = endBound - position
            if (remaining <= 0L) return C.RESULT_END_OF_INPUT
            val want = minOf(length.toLong(), remaining).toInt()

            if (readingFromBuffer) {
                val buf = local ?: return C.RESULT_END_OF_INPUT
                val n = buf.readAt(position, buffer, offset, want)
                if (n > 0) {
                    position += n
                    return n
                }
                if (n < 0) return C.RESULT_END_OF_INPUT
                // Reached end of currently downloaded prefix: switch cleanly to upstream at exact byte.
                readingFromBuffer = false
                val upstream = createUpstream(req.payload)
                val remLen = if (req.length >= 0L) endBound - position else C.LENGTH_UNSET.toLong()
                upstream.open(req.payload, position, remLen)
                activeUpstream = upstream
                bytesSinceCheck = 0L
            } else {
                val buf = local
                if (buf != null && bytesSinceCheck >= checkEveryBytes && canServe(buf, position)) {
                    runCatching { activeUpstream?.close() }
                    activeUpstream = null
                    readingFromBuffer = true
                    bytesSinceCheck = 0L
                    return@repeat
                }
                val upstream = activeUpstream ?: return C.RESULT_END_OF_INPUT
                val n = try {
                    upstream.read(buffer, offset, want)
                } catch (e: IOException) {
                    if (buf != null && canServe(buf, position)) {
                        runCatching { activeUpstream?.close() }
                        activeUpstream = null
                        readingFromBuffer = true
                        return@repeat
                    }
                    throw e
                }
                if (n <= 0) return C.RESULT_END_OF_INPUT
                position += n
                bytesSinceCheck += n
                return n
            }
        }
        return C.RESULT_END_OF_INPUT
    }

    fun close() {
        readingFromBuffer = false
        runCatching { activeUpstream?.close() }
        activeUpstream = null
        runCatching { local?.close() }
        local = null
        request = null
    }

    private fun canServe(buf: BufferedPlayback, pos: Long): Boolean =
        (buf.complete && buf.totalBytes > 0L && pos <= buf.totalBytes) || buf.availableFrom(pos) > 0L

    private fun localLength(req: HandoverRequest<T>, buf: BufferedPlayback, pos: Long): Long {
        if (req.length >= 0L) return req.length
        return if (buf.totalBytes > 0L) (buf.totalBytes - pos).coerceAtLeast(0L) else C.LENGTH_UNSET.toLong()
    }
}

/**
 * BitChord v1.12 Smart Track Buffering coordinator for Revera.
 *
 * Disabled by default ([BitChordAudioPrefs.smartTrackBuffer] = `false`). When enabled:
 * 1. Extension streams (`myspoti-ext://`) pre-buffer the entire current and upcoming track into
 *    [com.music.spotui.data.offline.ExtStreamCache] without the half-cache cap.
 * 2. Direct HTTP/HTTPS progressive streams copy the whole track in the background into a bounded
 *    disk cache (`cacheDir/smart_buffer`, 192 MB LRU) via verified HTTP 206 Range chunks and hand
 *    random-access reads over to disk via [HandoverEngine].
 */
object SmartTrackBuffer {
    private const val DIR_NAME = "smart_buffer"
    private const val MAX_DISK_BYTES = 192L * 1024L * 1024L
    private const val MIN_HANDOVER_PREFIX = 128L * 1024L

    data class Snapshot(
        val state: SmartBufferProtocol.BufferState = SmartBufferProtocol.BufferState.IDLE,
        val trackKey: String = "",
        val writtenBytes: Long = 0L,
        val totalBytes: Long = 0L,
        val readingLocal: Boolean = false,
    ) {
        val fraction: Float
            get() = if (totalBytes > 0L) (writtenBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f

        fun statusLabel(): String = when (state) {
            SmartBufferProtocol.BufferState.FULLY_BUFFERED -> "Whole Track Buffered (Disk)"
            SmartBufferProtocol.BufferState.BUFFERING -> {
                val pct = if (totalBytes > 0L) " ${(fraction * 100f).toInt()}%" else ""
                "Buffering Full Track$pct"
            }
            SmartBufferProtocol.BufferState.PARTIALLY_BUFFERED -> "Prefix Buffered"
            SmartBufferProtocol.BufferState.IDLE -> "Idle"
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val entries = ConcurrentHashMap<String, Entry>()
    private val _status = MutableStateFlow(Snapshot())
    val status: StateFlow<Snapshot> = _status.asStateFlow()

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private class Entry(
        val key: String,
        val file: File,
    ) {
        @Volatile var prefixBytes: Long = 0L
        @Volatile var totalBytes: Long = 0L
        @Volatile var complete: Boolean = false
        val pins = AtomicInteger(0)
        @Volatile var job: Job? = null
        @Volatile var touchedAtMs: Long = System.currentTimeMillis()
    }

    /** Reports progress from [com.music.spotui.data.offline.ExtStreamCache] for extension streams. */
    fun reportExtensionBuffer(trackKey: String, writtenBytes: Long, totalBytes: Long, active: Boolean) {
        if (!BitChordAudioPrefs.smartTrackBufferVolatile) return
        val state = SmartBufferProtocol.stateOf(writtenBytes, totalBytes, active)
        _status.value = Snapshot(
            state = state,
            trackKey = trackKey,
            writtenBytes = writtenBytes,
            totalBytes = totalBytes.coerceAtLeast(0L),
            readingLocal = writtenBytes > 0L,
        )
    }

    fun clearActive() {
        entries.values.forEach { entry ->
            entry.job?.cancel()
            entry.job = null
        }
        _status.value = Snapshot()
    }

    private fun dir(context: Context): File =
        File(context.cacheDir, DIR_NAME).apply { mkdirs() }

    private fun keyOf(url: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(url.toByteArray(Charsets.UTF_8))
        return buildString(32) {
            for (i in 0 until 16) append(String.format("%02x", digest[i]))
        }
    }

    private fun ensureCopy(context: Context, url: String, headers: Map<String, String>): Entry {
        val key = keyOf(url)
        val existing = entries[key]
        if (existing != null && existing.file.exists()) {
            existing.touchedAtMs = System.currentTimeMillis()
            if (!existing.complete && existing.job?.isActive != true) {
                startCopyJob(context, existing, url, headers)
            }
            return existing
        }
        val target = File(dir(context), "$key.bin")
        val entry = Entry(key, target)
        if (target.exists() && target.length() > 0L) {
            entry.prefixBytes = target.length()
        }
        entries[key] = entry
        startCopyJob(context, entry, url, headers)
        return entry
    }

    private fun startCopyJob(context: Context, entry: Entry, url: String, headers: Map<String, String>) {
        entry.job = scope.launch {
            runCatching {
                downloadProgressive(entry, url, headers)
                trimCache(context, preserveKey = entry.key)
            }.onFailure {
                val cur = _status.value
                if (cur.trackKey == entry.key) {
                    _status.value = cur.copy(
                        state = SmartBufferProtocol.stateOf(entry.prefixBytes, entry.totalBytes, active = false),
                    )
                }
            }
        }
    }

    private suspend fun downloadProgressive(entry: Entry, url: String, headers: Map<String, String>) {
        val hintedTotal = SmartBufferProtocol.contentLengthFromQuery(url) ?: 0L
        if (hintedTotal > 0L && entry.totalBytes <= 0L) entry.totalBytes = hintedTotal
        val profile = SmartBufferProtocol.profileFor(totalBytes = entry.totalBytes)

        var pos = if (entry.file.exists()) entry.file.length() else 0L
        entry.prefixBytes = pos
        publishEntry(entry, active = true)

        var emptyPasses = 0
        while (emptyPasses < 3) {
            coroutineContext.ensureActive()
            val endStr = if (entry.totalBytes > 0L) {
                val next = SmartBufferProtocol.nextChunk(pos, entry.totalBytes, profile.chunkBytes)
                    ?: break
                "bytes=${next.first}-${next.second}"
            } else {
                "bytes=$pos-${pos + profile.chunkBytes - 1L}"
            }

            val req = Request.Builder()
                .url(url)
                .apply { headers.forEach { (k, v) -> if (!k.equals("Range", true)) header(k, v) } }
                .header("Accept-Encoding", "identity")
                .header("Range", endStr)
                .build()

            httpClient.newCall(req).execute().use { resp ->
                when (resp.code) {
                    206 -> {
                        val cr = SmartBufferProtocol.parseContentRange(resp.header("Content-Range"))
                            ?: throw IOException("Invalid Content-Range")
                        if (cr.start != pos) throw IOException("Range mismatch: ${cr.start} != $pos")
                        entry.totalBytes = cr.total
                        val span = cr.end - cr.start + 1L
                        val body = resp.body?.byteStream() ?: throw IOException("Empty 206 body")
                        var appended = 0L
                        FileOutputStream(entry.file, pos > 0L).use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (appended < span) {
                                coroutineContext.ensureActive()
                                val want = minOf(buf.size.toLong(), span - appended).toInt()
                                val n = body.read(buf, 0, want)
                                if (n < 0) break
                                if (n == 0) continue
                                out.write(buf, 0, n)
                                appended += n
                                entry.prefixBytes = pos + appended
                                publishEntry(entry, active = true)
                            }
                            out.flush()
                        }
                        if (appended <= 0L) {
                            emptyPasses++
                        } else {
                            emptyPasses = 0
                            pos += appended
                        }
                    }
                    200 -> {
                        // Server ignored Range and returned whole body from byte 0.
                        if (pos > 0L) pos = 0L
                        val declared = resp.header("Content-Length")?.trim()?.toLongOrNull()?.takeIf { it > 0L }
                        val framed = resp.protocol == Protocol.HTTP_2 ||
                            resp.header("Transfer-Encoding")?.contains("chunked", ignoreCase = true) == true
                        if (declared == null && !framed) throw IOException("Unframed 200 response")
                        if (declared != null) entry.totalBytes = declared
                        val body = resp.body?.byteStream() ?: throw IOException("Empty 200 body")
                        var written = 0L
                        FileOutputStream(entry.file, false).use { out ->
                            entry.prefixBytes = 0L
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                coroutineContext.ensureActive()
                                val n = body.read(buf)
                                if (n < 0) break
                                if (n == 0) continue
                                out.write(buf, 0, n)
                                written += n
                                entry.prefixBytes = written
                                publishEntry(entry, active = true)
                            }
                            out.flush()
                        }
                        if (declared == null || written == declared) {
                            entry.totalBytes = written
                            entry.complete = written > 0L
                        }
                        publishEntry(entry, active = false)
                        return
                    }
                    416 -> {
                        val total = SmartBufferProtocol.parseContentRangeTotal(resp.header("Content-Range"))
                        if (total != null && pos == total) {
                            entry.totalBytes = total
                            entry.complete = true
                        }
                        publishEntry(entry, active = false)
                        return
                    }
                    else -> throw IOException("HTTP ${resp.code}")
                }
            }

            if (entry.totalBytes > 0L && pos >= entry.totalBytes && entry.file.length() == entry.totalBytes) {
                entry.complete = true
                publishEntry(entry, active = false)
                return
            }
        }
        publishEntry(entry, active = false)
    }

    private fun publishEntry(entry: Entry, active: Boolean) {
        _status.value = Snapshot(
            state = SmartBufferProtocol.stateOf(entry.prefixBytes, entry.totalBytes, active),
            trackKey = entry.key,
            writtenBytes = entry.prefixBytes,
            totalBytes = entry.totalBytes,
            readingLocal = entry.prefixBytes >= MIN_HANDOVER_PREFIX || entry.complete,
        )
    }

    private fun trimCache(context: Context, preserveKey: String) {
        val folder = dir(context)
        val files = folder.listFiles()?.toList().orEmpty()
        var total = files.sumOf { it.length() }
        if (total <= MAX_DISK_BYTES) return
        val victims = entries.values
            .filter { it.key != preserveKey && it.pins.get() == 0 }
            .sortedBy { it.touchedAtMs }
        for (v in victims) {
            if (total <= MAX_DISK_BYTES) break
            val len = v.file.length()
            if (v.file.delete()) {
                total -= len
                entries.remove(v.key)
            }
        }
    }

    internal fun acquireFor(context: Context, url: String, headers: Map<String, String>): BufferedPlayback? {
        if (!BitChordAudioPrefs.smartTrackBufferVolatile) return null
        val entry = ensureCopy(context, url, headers)
        if (!entry.complete && entry.prefixBytes < MIN_HANDOVER_PREFIX) return null
        entry.pins.incrementAndGet()
        return object : BufferedPlayback {
            override val totalBytes: Long get() = entry.totalBytes
            override val availablePrefix: Long get() = entry.prefixBytes
            override val complete: Boolean get() = entry.complete

            override fun availableFrom(position: Long): Long {
                val limit = if (entry.complete && entry.totalBytes > 0L) entry.totalBytes else entry.prefixBytes
                return (limit - position).coerceAtLeast(0L)
            }

            override fun readAt(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
                if (entry.complete && entry.totalBytes > 0L && position >= entry.totalBytes) return -1
                val avail = availableFrom(position)
                if (avail <= 0L) return 0
                val want = minOf(length.toLong(), avail).toInt()
                RandomAccessFile(entry.file, "r").use { raf ->
                    raf.seek(position)
                    return raf.read(buffer, offset, want)
                }
            }

            override fun close() {
                entry.pins.decrementAndGet()
            }
        }
    }

    /**
     * Media3 [DataSource.Factory] decorator that transparently activates Smart Track Buffering
     * for progressive HTTP/HTTPS streams when [BitChordAudioPrefs.smartTrackBuffer] is enabled,
     * while leaving all other schemes (`file://`, `content://`, `myspoti-ext://`, ICY live radio)
     * untouched.
     */
    @OptIn(UnstableApi::class)
    class Factory(
        private val context: Context,
        private val upstreamFactory: DataSource.Factory,
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            SmartDataSource(context.applicationContext, upstreamFactory)
    }

    @OptIn(UnstableApi::class)
    private class SmartDataSource(
        private val appContext: Context,
        private val upstreamFactory: DataSource.Factory,
    ) : BaseDataSource(/* isNetwork = */ true) {

        private var passthrough: DataSource? = null
        private var currentUri: Uri? = null
        private var headers: Map<String, List<String>> = emptyMap()

        private val handover = HandoverEngine<DataSpec>(
            createUpstream = {
                val ds = upstreamFactory.createDataSource()
                object : HandoverChannel<DataSpec> {
                    override fun open(payload: DataSpec, position: Long, length: Long): Long {
                        val sub = payload.buildUpon()
                            .setPosition(position)
                            .setLength(if (length >= 0L) length else C.LENGTH_UNSET.toLong())
                            .build()
                        val res = ds.open(sub)
                        currentUri = ds.uri ?: payload.uri
                        headers = ds.responseHeaders
                        return res
                    }

                    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                        ds.read(buffer, offset, length)

                    override fun close() {
                        ds.close()
                    }
                }
            },
            acquirePlayback = { url ->
                acquireFor(appContext, url, lastRequestHeaders)
            },
        )

        private var lastRequestHeaders: Map<String, String> = emptyMap()

        override fun open(dataSpec: DataSpec): Long {
            val scheme = dataSpec.uri.scheme?.lowercase()
            val url = dataSpec.uri.toString()
            val eligible = BitChordAudioPrefs.smartTrackBufferVolatile &&
                (scheme == "http" || scheme == "https") &&
                !url.endsWith(".m3u8", ignoreCase = true) &&
                !url.endsWith(".mpd", ignoreCase = true)

            if (!eligible) {
                val ds = upstreamFactory.createDataSource()
                passthrough = ds
                val len = ds.open(dataSpec)
                currentUri = ds.uri ?: dataSpec.uri
                headers = ds.responseHeaders
                return len
            }

            lastRequestHeaders = dataSpec.httpRequestHeaders
            currentUri = dataSpec.uri
            headers = emptyMap()
            transferInitializing(dataSpec)
            // Kick off background copy even if prefix isn't ready yet so handover catches up mid-stream.
            ensureCopy(appContext, url, lastRequestHeaders)
            val len = handover.open(
                HandoverRequest(
                    playbackUri = url,
                    position = dataSpec.position,
                    length = if (dataSpec.length == C.LENGTH_UNSET.toLong()) -1L else dataSpec.length,
                    payload = dataSpec,
                ),
            )
            transferStarted(dataSpec)
            return len
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            passthrough?.let { return it.read(buffer, offset, length) }
            val n = handover.read(buffer, offset, length)
            if (n > 0) bytesTransferred(n)
            return n
        }

        override fun getUri(): Uri? = passthrough?.uri ?: currentUri

        override fun getResponseHeaders(): Map<String, List<String>> =
            passthrough?.responseHeaders ?: headers

        override fun close() {
            passthrough?.let {
                passthrough = null
                it.close()
                return
            }
            val hadUri = currentUri != null
            currentUri = null
            headers = emptyMap()
            handover.close()
            if (hadUri) transferEnded()
        }
    }
}
