/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * shared/playback/karaoke/{KaraokeFft,StemSeparator,StemCut}.kt and
 * app/playback/karaoke/{KaraokeDevice,TrackMasks,KaraokeMasks}.kt (v1.12).
 * Integrated for Revera.
 */
package com.music.spotui.karaoke

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.app.ActivityManager
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.util.Log
import com.music.spotui.data.preferences.BitChordAudioPrefs
import com.music.spotui.di.BitPerfectOutput
import com.music.spotui.di.Graph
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
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** BitChord v1.12 live Karaoke engine state surfaced on the Lyrics button and Settings. */
enum class KaraokeStatus {
    Off,
    Preparing,
    Singing,
    NotOnThisOutput,
    Failed,
}

/**
 * In-place 4096-point radix-2 FFT used by [StemSeparator] and [StemCut].
 * Trig and bit-reversal tables are shared and immutable.
 */
object KaraokeFft {
    const val SIZE = 4096

    private val COS = FloatArray(SIZE / 2) { cos(2.0 * PI * it / SIZE).toFloat() }
    private val SIN = FloatArray(SIZE / 2) { sin(2.0 * PI * it / SIZE).toFloat() }
    private val REVERSED = IntArray(SIZE).also { table ->
        var j = 0
        for (i in 1 until SIZE) {
            var bit = SIZE shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            table[i] = j
        }
    }

    fun transform(re: FloatArray, im: FloatArray, inverse: Boolean) {
        for (i in 0 until SIZE) {
            val j = REVERSED[i]
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        val sign = if (inverse) 1f else -1f
        var length = 2
        while (length <= SIZE) {
            val half = length / 2
            val stride = SIZE / length
            var start = 0
            while (start < SIZE) {
                for (k in 0 until half) {
                    val wr = COS[k * stride]
                    val wi = sign * SIN[k * stride]
                    val a = start + k
                    val b = a + half
                    val tr = re[b] * wr - im[b] * wi
                    val ti = re[b] * wi + im[b] * wr
                    re[b] = re[a] - tr
                    im[b] = im[a] - ti
                    re[a] += tr
                    im[a] += ti
                }
                start += length
            }
            length = length shl 1
        }
        if (inverse) {
            for (i in 0 until SIZE) {
                re[i] /= SIZE
                im[i] /= SIZE
            }
        }
    }
}

/**
 * SCNet int8 ONNX 4-stem separator (`stems_scnet_q8.onnx`), splitting a ~7.8 s stereo segment
 * at 44.1 kHz into Drums, Bass, Other, and Vocals bin-power shares.
 */
class StemSeparator(
    private val modelPath: () -> String?,
    private val threads: () -> Int = { KaraokeDevice.stemThreads },
) {
    /** Per-bin power share `[stem][channel][bin][frame]` quantized to `0..255`. */
    class Stems(val values: ByteArray, val frames: Int) {
        fun share(stem: Int, channel: Int, bin: Int, frame: Int): Int =
            values[((stem * CHANNELS + channel) * BINS + bin) * frames + frame].toInt() and 0xFF
    }

    class Result(val stems: Stems, val millis: Long, val threads: Int)

    @Volatile private var session: OrtSession? = null
    @Volatile private var sessionThreads = 0
    private val lock = Any()

    private fun session(wantThreads: Int): OrtSession? {
        session?.takeIf { sessionThreads == wantThreads }?.let { return it }
        synchronized(lock) {
            session?.takeIf { sessionThreads == wantThreads }?.let { return it }
            runCatching { session?.close() }
            session = null
            val rawPath = modelPath() ?: return null
            val f = File(rawPath)
            if (!f.isFile || f.length() <= 0L) return null
            return runCatching {
                runCatching { openSession(f.absolutePath, wantThreads, OrtSession.SessionOptions.OptLevel.ALL_OPT) }
                    .recoverCatching { openSession(f.absolutePath, wantThreads, OrtSession.SessionOptions.OptLevel.BASIC_OPT) }
                    .getOrThrow()
                    .also {
                        session = it
                        sessionThreads = wantThreads
                    }
            }.onFailure { Log.w(TAG, "Stem ONNX session open failed: ${it.message}") }.getOrNull()
        }
    }

    private fun openSession(path: String, numThreads: Int, level: OrtSession.SessionOptions.OptLevel): OrtSession {
        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(numThreads)
            setOptimizationLevel(level)
            setCPUArenaAllocator(false)
            setMemoryPatternOptimization(false)
        }
        return OrtEnvironment.getEnvironment().createSession(path, opts)
    }

    fun close() {
        synchronized(lock) {
            runCatching { session?.close() }
            session = null
            sessionThreads = 0
        }
    }

    fun separate(left: FloatArray, right: FloatArray): Result? {
        if (left.size != right.size || left.size !in 1..SEGMENT_SAMPLES) return null
        val tCount = threads()
        val active = session(tCount) ?: return null
        val t0 = System.currentTimeMillis()
        return runCatching {
            val input = ByteBuffer.allocateDirect(4 * BINS * FRAMES * Float.SIZE_BYTES).order(ByteOrder.nativeOrder())
            val spectrum = input.asFloatBuffer()
            spectrumOf(left, 0, spectrum)
            spectrumOf(right, 1, spectrum)

            val count = 4 * BINS * FRAMES
            var sum = 0.0
            for (i in 0 until count) sum += spectrum.get(i)
            val mean = (sum / count).toFloat()
            var sq = 0.0
            for (i in 0 until count) {
                val d = spectrum.get(i) - mean
                sq += d * d
            }
            val std = sqrt(sq / (count - 1)).toFloat()
            val invStd = 1f / (1e-5f + std)
            for (i in 0 until count) spectrum.put(i, (spectrum.get(i) - mean) * invStd)

            val shape = longArrayOf(1L, 4L, BINS.toLong(), FRAMES.toLong())
            OnnxTensor.createTensor(OrtEnvironment.getEnvironment(), input.asFloatBuffer(), shape).use { tensor ->
                active.run(mapOf(active.inputNames.first() to tensor)).use { outputs ->
                    val out = (outputs.get(0) as OnnxTensor).floatBuffer
                    val realFrames = (left.size - 1) / HOP + 1
                    val stems = sharesOf(out, mean, std, realFrames)
                    Result(stems, System.currentTimeMillis() - t0, tCount)
                }
            }
        }.onFailure { Log.w(TAG, "Stem ONNX inference failed: ${it.message}") }.getOrNull()
    }

    private fun spectrumOf(samples: FloatArray, channel: Int, into: FloatBuffer) {
        val half = FFT / 2
        val padded = FloatArray(PADDED_SAMPLES + FFT)
        fun at(i: Int) = if (i in samples.indices) samples[i] else 0f
        for (i in 0 until PADDED_SAMPLES) padded[half + i] = at(i)
        for (i in 1..half) {
            padded[half - i] = at(i)
            padded[half + PADDED_SAMPLES - 1 + i] = at(PADDED_SAMPLES - 1 - i)
        }
        val re = FloatArray(FFT)
        val im = FloatArray(FFT)
        val norm = 1f / sqrt(FFT.toFloat())
        val realBase = (2 * channel) * BINS * FRAMES
        val imagBase = (2 * channel + 1) * BINS * FRAMES
        for (frame in 0 until FRAMES) {
            padded.copyInto(re, 0, frame * HOP, frame * HOP + FFT)
            im.fill(0f)
            KaraokeFft.transform(re, im, inverse = false)
            for (bin in 0 until BINS) {
                into.put(realBase + bin * FRAMES + frame, re[bin] * norm)
                into.put(imagBase + bin * FRAMES + frame, im[bin] * norm)
            }
        }
    }

    private fun sharesOf(out: FloatBuffer, mean: Float, std: Float, frames: Int): Stems {
        val values = ByteArray(STEMS * CHANNELS * BINS * frames)
        val power = FloatArray(STEMS)
        for (channel in 0 until CHANNELS) {
            for (bin in 0 until BINS) {
                for (frame in 0 until frames) {
                    var total = 0f
                    for (stem in 0 until STEMS) {
                        val re = out.get(((stem * 4 + 2 * channel) * BINS + bin) * FRAMES + frame) * std + mean
                        val im = out.get(((stem * 4 + 2 * channel + 1) * BINS + bin) * FRAMES + frame) * std + mean
                        power[stem] = re * re + im * im
                        total += power[stem]
                    }
                    for (stem in 0 until STEMS) {
                        val share = if (total > 0f) power[stem] / total else 0.25f
                        values[((stem * CHANNELS + channel) * BINS + bin) * frames + frame] =
                            (share * 255f).roundToInt().coerceIn(0, 255).toByte()
                    }
                }
            }
        }
        return Stems(values, frames)
    }

    companion object {
        private const val TAG = "StemSeparator"
        const val RATE = 44_100.0
        const val SEGMENT_SAMPLES = 343_980
        const val SEGMENT_SECONDS = SEGMENT_SAMPLES / RATE
        const val FFT = KaraokeFft.SIZE
        const val HOP = 1024
        const val BINS = FFT / 2 + 1
        const val CHANNELS = 2
        private const val PADDED_SAMPLES = 345_088
        private const val FRAMES = PADDED_SAMPLES / HOP + 1

        const val STEMS = 4
        const val DRUMS = 0
        const val BASS = 1
        const val OTHER = 2
        const val VOCALS = 3
    }
}

/**
 * Overlap-add 4-stem STFT mixer with periodic Hann window (`OVERLAP = 1.5f`, `LATENCY = 4096`).
 * When all 4 stem sliders equal `1f` or no mask is present, outputs the exact delayed input bit-for-bit.
 */
class StemCut(private val channels: Int = 2) {
    val levels = FloatArray(StemSeparator.STEMS) { 1f }
    val applied = FloatArray(StemSeparator.STEMS) { 1f }

    private var position = 0L
    private var filled = 0
    private var cutFrames = 0
    private val history = Array(channels) { FloatArray(FFT) }
    private val sum = Array(channels) { FloatArray(FFT) }
    private val ready = Array(channels) { FloatArray(HOP) }
    private val re = FloatArray(FFT)
    private val im = FloatArray(FFT)
    private val shares = FloatArray(StemSeparator.STEMS * StemSeparator.BINS)

    fun reset(startSample: Long = 0L) {
        position = startSample
        filled = 0
        cutFrames = 0
        levels.copyInto(applied)
        for (c in 0 until channels) {
            history[c].fill(0f)
            sum[c].fill(0f)
            ready[c].fill(0f)
        }
    }

    fun process(
        input: FloatArray,
        frames: Int,
        output: FloatArray,
        sharesAt: (centreSample: Long, channel: Int, into: FloatArray) -> Boolean,
    ) {
        for (i in 0 until frames) {
            for (c in 0 until channels) {
                history[c][FFT - HOP + filled] = input[i * channels + c]
                output[i * channels + c] = ready[c][filled]
            }
            if (++filled == HOP) {
                filled = 0
                position += HOP
                processFrame(sharesAt)
            }
        }
    }

    private fun processFrame(sharesAt: (Long, Int, FloatArray) -> Boolean) {
        var untouched = true
        for (s in 0 until StemSeparator.STEMS) {
            val step = levels[s] - applied[s]
            applied[s] = if (abs(step) < SETTLED) levels[s] else applied[s] + step * GLIDE
            if (applied[s] != 1f) untouched = false
        }
        val centre = position - FFT / 2
        var cut = false
        for (c in 0 until channels) {
            val x = history[c]
            val acc = sum[c]
            if (!untouched && sharesAt(centre, c, shares)) {
                cut = true
                for (t in 0 until FFT) {
                    re[t] = x[t] * WINDOW[t]
                    im[t] = 0f
                }
                KaraokeFft.transform(re, im, inverse = false)
                for (k in 0 until StemSeparator.BINS) {
                    var kept = 0f
                    var total = 0f
                    for (s in 0 until StemSeparator.STEMS) {
                        val sh = shares[s * StemSeparator.BINS + k]
                        kept += applied[s] * sh
                        total += sh
                    }
                    val keep = if (total > 0f) kept / total else 1f
                    re[k] *= keep
                    im[k] *= keep
                }
                for (k in 1 until FFT / 2) {
                    re[FFT - k] = re[k]
                    im[FFT - k] = -im[k]
                }
                KaraokeFft.transform(re, im, inverse = true)
                for (t in 0 until FFT) acc[t] += re[t] * WINDOW[t] / OVERLAP
            } else {
                for (t in 0 until FFT) acc[t] += x[t] * WINDOW[t] * WINDOW[t] / OVERLAP
            }
        }
        if (cut) cutFrames = FFT / HOP
        for (c in 0 until channels) {
            (if (cutFrames > 0) sum[c] else history[c]).copyInto(ready[c], 0, 0, HOP)
            sum[c].copyInto(sum[c], 0, HOP, FFT)
            sum[c].fill(0f, FFT - HOP, FFT)
            history[c].copyInto(history[c], 0, HOP, FFT)
        }
        if (cutFrames > 0) cutFrames--
    }

    companion object {
        const val FFT = StemSeparator.FFT
        const val HOP = StemSeparator.HOP
        const val LATENCY = FFT
        private const val OVERLAP = 1.5f
        private const val GLIDE = 0.5f
        private const val SETTLED = 0.01f
        private val WINDOW = FloatArray(FFT) { (0.5 - 0.5 * cos(2.0 * PI * it / FFT)).toFloat() }
    }
}

/**
 * Hardware capability & runtime speed benchmark for neural SCNet ONNX 4-stem separation.
 */
object KaraokeDevice {
    enum class Verdict { Unknown, Capable, TooSlow }

    private const val MIN_RAM_BYTES = 5_400_000_000L // ~5.4 GB RAM minimum for ~0.85 GB ONNX peak
    private const val MIN_CORES = 6
    private const val REQUIRED_REALTIME_SPEED = 1.65

    @Volatile var stemThreads: Int = 2
        private set

    private val _verdict = MutableStateFlow(Verdict.Unknown)
    val verdict: StateFlow<Verdict> = _verdict.asStateFlow()

    fun hardwareEligible(context: Context): Boolean {
        if (Runtime.getRuntime().availableProcessors() < MIN_CORES) return false
        val am = context.getSystemService(Context.AUDIO_SERVICE)?.let {
            context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        } ?: (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager) ?: return false
        val mem = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mem)
        return mem.totalMem >= MIN_RAM_BYTES
    }

    fun recordWindow(stepSeconds: Double, elapsedMillis: Long, usedThreads: Int): Verdict {
        if (elapsedMillis <= 0L) return _verdict.value
        val speed = (stepSeconds * 1000.0) / elapsedMillis.toDouble()
        return when {
            speed >= REQUIRED_REALTIME_SPEED -> {
                _verdict.value = Verdict.Capable
                Verdict.Capable
            }
            usedThreads < 4 -> {
                stemThreads = 4
                Verdict.Unknown
            }
            else -> {
                _verdict.value = Verdict.TooSlow
                Verdict.TooSlow
            }
        }
    }
}

/**
 * Downloads, SHA-256 verifies, and manages BitChord's `stems_scnet_q8.onnx` (26.8 MB) neural model.
 */
object KaraokeModelStore {
    const val FILE_NAME = "stems_scnet_q8.onnx"
    const val EXPECTED_BYTES = 26_844_182L
    const val EXPECTED_SHA256 = "2b7ea1b451dc18a4c51d25ffbd4e4b3d4570bd9a1798425ba421f05b29abede5"

    private val MIRRORS = listOf(
        "https://github.com/TeamBitChord/BitChord/releases/latest/download/model_$FILE_NAME",
        "https://github.com/kushagrasinghx/BitChord/releases/latest/download/model_$FILE_NAME",
    )

    sealed interface State {
        data object NotDownloaded : State
        data class Downloading(val percent: Int) : State
        data object Ready : State
        data class Failed(val reason: String) : State
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var downloadJob: Job? = null

    private val _state = MutableStateFlow<State>(
        runCatching {
            val f = modelFile(Graph.app)
            if (f.isFile && f.length() == EXPECTED_BYTES) State.Ready else State.NotDownloaded
        }.getOrDefault(State.NotDownloaded),
    )
    val state: StateFlow<State> = _state.asStateFlow()

    fun modelFile(context: Context): File =
        File(File(context.filesDir, "karaoke_models").apply { mkdirs() }, FILE_NAME)

    fun isReady(context: Context): Boolean {
        val f = modelFile(context)
        val ok = f.isFile && f.length() == EXPECTED_BYTES
        if (ok && _state.value !is State.Ready) _state.value = State.Ready
        return ok
    }

    fun startDownload(context: Context) {
        val app = context.applicationContext
        if (isReady(app) || downloadJob?.isActive == true) return
        downloadJob = scope.launch {
            _state.value = State.Downloading(0)
            val dest = modelFile(app)
            val tmp = File(dest.parentFile, "$FILE_NAME.part")
            val client = OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(45, TimeUnit.SECONDS)
                .followRedirects(true)
                .build()

            var lastErr = "Download failed"
            for (url in MIRRORS) {
                val ok = runCatching {
                    val req = Request.Builder().url(url).build()
                    client.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                        val body = resp.body ?: throw IOException("Empty response")
                        val total = body.contentLength().takeIf { it > 0L } ?: EXPECTED_BYTES
                        val digest = MessageDigest.getInstance("SHA-256")
                        var written = 0L
                        body.byteStream().use { input ->
                            FileOutputStream(tmp, false).use { out ->
                                val buf = ByteArray(64 * 1024)
                                while (true) {
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    if (n == 0) continue
                                    out.write(buf, 0, n)
                                    digest.update(buf, 0, n)
                                    written += n
                                    val pct = ((written * 100L) / total).toInt().coerceIn(0, 99)
                                    _state.value = State.Downloading(pct)
                                }
                                out.flush()
                            }
                        }
                        val sha = digest.digest().joinToString("") { "%02x".format(it) }
                        if (written != EXPECTED_BYTES || !sha.equals(EXPECTED_SHA256, ignoreCase = true)) {
                            tmp.delete()
                            throw IOException("Model checksum mismatch ($written bytes)")
                        }
                        if (dest.exists()) dest.delete()
                        if (!tmp.renameTo(dest)) throw IOException("Could not finalize model file")
                    }
                    true
                }.onFailure { lastErr = it.message ?: "Network error" }.getOrDefault(false)

                if (ok) {
                    _state.value = State.Ready
                    return@launch
                }
            }
            tmp.delete()
            _state.value = State.Failed(lastErr)
        }
    }

    fun deleteModel(context: Context) {
        downloadJob?.cancel()
        downloadJob = null
        KaraokeNeuralCoordinator.stop()
        runCatching { modelFile(context).delete() }
        _state.value = State.NotDownloaded
    }
}

/**
 * Sliding ~7.8 s window cache of neural 4-stem masks ahead of the audio sink's playhead.
 */
class TrackMasks(private val computeWindow: (index: Int) -> Result) {
    class Window(val startSeconds: Double, val stems: StemSeparator.Stems) {
        val endSeconds: Double get() = startSeconds + stems.frames / MODEL_FPS
    }

    sealed interface Result {
        class Ready(val window: Window) : Result
        data object NotYet : Result
        data object PastEnd : Result
        data object Failed : Result
    }

    private val windows = ConcurrentHashMap<Int, Window>()
    @Volatile private var wantedSeconds = 0.0
    @Volatile private var lastIndex = Int.MAX_VALUE
    @Volatile private var computeSeconds = 0.0
    @Volatile var failed = false
        private set

    val readyAtPlayhead: Boolean get() = windowFor(wantedSeconds) != null

    fun updatePlayhead(seconds: Double) {
        wantedSeconds = seconds
    }

    fun step(): Boolean {
        if (failed) return false
        val curIdx = indexAt(wantedSeconds)
        windows.keys.filter { it < curIdx - 1 }.forEach(windows::remove)
        val nextIdx = neededIndices().firstOrNull { it <= lastIndex && !windows.containsKey(it) } ?: return false
        val t0 = System.nanoTime()
        return when (val r = computeWindow(nextIdx)) {
            is Result.Ready -> {
                windows[nextIdx] = r.window
                computeSeconds = (System.nanoTime() - t0) / 1e9
                true
            }
            Result.NotYet -> false
            Result.PastEnd -> {
                lastIndex = nextIdx - 1
                false
            }
            Result.Failed -> {
                failed = true
                false
            }
        }
    }

    fun sharesAt(trackSample: Long, sampleRate: Int, channel: Int, into: FloatArray): Boolean {
        if (sampleRate <= 0) return false
        val seconds = trackSample.toDouble() / sampleRate.toDouble()
        wantedSeconds = seconds
        val win = windowFor(seconds) ?: return false
        val stems = win.stems
        val frame = ((seconds - win.startSeconds) * MODEL_FPS).roundToInt()
        if (frame !in 0 until stems.frames) return false
        val scale = sampleRate.toDouble() / MODEL_RATE
        val bins = StemSeparator.BINS
        val ch = channel.coerceIn(0, StemSeparator.CHANNELS - 1)
        for (bin in 0 until bins) {
            val srcBin = (bin * scale + 0.5).toInt().coerceAtMost(bins - 1)
            for (stem in 0 until StemSeparator.STEMS) {
                into[stem * bins + bin] = stems.share(stem, ch, srcBin, frame) / 255f
            }
        }
        return true
    }

    private fun neededIndices(): IntRange {
        val ahead = if (windowFor(wantedSeconds) != null) 0.0 else computeSeconds
        val first = indexAt(wantedSeconds + ahead)
        return first..(first + 2)
    }

    private fun indexAt(seconds: Double): Int = floor(seconds / STEP_SECONDS).toInt().let { k ->
        if (k > 0 && seconds - k * STEP_SECONDS < EDGE_SECONDS) k - 1 else k
    }

    private fun windowFor(seconds: Double): Window? {
        val k = floor(seconds / STEP_SECONDS).toInt()
        val own = windows[k]?.takeIf { seconds >= it.startSeconds && seconds < it.endSeconds }
        val prev = windows[k - 1]?.takeIf { seconds >= it.startSeconds && seconds < it.endSeconds - EDGE_SECONDS }
        return if (own != null && (seconds - own.startSeconds >= EDGE_SECONDS || prev == null)) own else prev ?: own
    }

    companion object {
        const val STEP_SECONDS = 7.3
        const val EDGE_SECONDS = 0.25
        const val MODEL_RATE = StemSeparator.RATE
        const val MODEL_FPS = MODEL_RATE / StemSeparator.HOP
    }
}

/**
 * Coordinates background neural 4-stem separation for the active local/downloaded file and
 * publishes live [KaraokeStatus]. Falls back gracefully to instant DSP separation whenever the
 * neural model is not downloaded or the stream is remote/uncached.
 */
object KaraokeNeuralCoordinator {
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    private val separator = StemSeparator(
        modelPath = {
            runCatching {
                val app = Graph.app
                if (KaraokeModelStore.isReady(app)) KaraokeModelStore.modelFile(app).absolutePath else null
            }.getOrNull()
        },
    )

    @Volatile var activeMasks: TrackMasks? = null
        private set
    private var activeUri: String = ""
    private var workerJob: Job? = null

    private val _status = MutableStateFlow(KaraokeStatus.Off)
    val status: StateFlow<KaraokeStatus> = _status.asStateFlow()

    fun refreshStatus() {
        if (!BitChordAudioPrefs.karaokeEnabledVolatile) {
            _status.value = KaraokeStatus.Off
            return
        }
        if (BitPerfectOutput.status.value.active) {
            _status.value = KaraokeStatus.NotOnThisOutput
            return
        }
        val masks = activeMasks
        _status.value = when {
            BitChordAudioPrefs.karaokeNeuralEngine &&
                KaraokeModelStore.state.value is KaraokeModelStore.State.Downloading -> KaraokeStatus.Preparing
            masks != null && masks.readyAtPlayhead -> KaraokeStatus.Singing
            else -> KaraokeStatus.Singing
        }
    }

    @Synchronized
    fun attachTrack(context: Context, uri: Uri?, durationMs: Long) {
        if (!BitChordAudioPrefs.karaokeEnabledVolatile || !BitChordAudioPrefs.karaokeNeuralEngine) {
            stop()
            refreshStatus()
            return
        }
        val app = context.applicationContext
        if (!KaraokeDevice.hardwareEligible(app) || KaraokeDevice.verdict.value == KaraokeDevice.Verdict.TooSlow) {
            stop()
            refreshStatus()
            return
        }
        if (!KaraokeModelStore.isReady(app)) {
            KaraokeModelStore.startDownload(app)
            refreshStatus()
            return
        }
        val s = uri?.toString().orEmpty()
        if (s.isBlank() || (uri?.scheme != "file" && uri?.scheme != "content")) {
            activeMasks = null
            activeUri = ""
            refreshStatus()
            return
        }
        if (s == activeUri && activeMasks != null) return
        activeUri = s
        val durSec = if (durationMs > 0L) durationMs / 1000.0 else 0.0
        val masks = TrackMasks { idx -> computeSegment(app, uri!!, durSec, idx) }
        activeMasks = masks
        workerJob?.cancel()
        workerJob = scope.launch {
            while (isActive && BitChordAudioPrefs.karaokeEnabledVolatile) {
                val stepped = masks.step()
                refreshStatus()
                if (!stepped) delay(250L)
            }
        }
    }

    @Synchronized
    fun stop() {
        workerJob?.cancel()
        workerJob = null
        activeMasks = null
        activeUri = ""
        scope.launch { separator.close() }
        refreshStatus()
    }

    private fun computeSegment(context: Context, uri: Uri, durationSec: Double, index: Int): TrackMasks.Result {
        val startSec = index * TrackMasks.STEP_SECONDS
        if (durationSec > 0.0 && startSec >= durationSec) return TrackMasks.Result.PastEnd
        val t0 = System.currentTimeMillis()
        val decoded = decodeStereoWindow44k(context, uri, startSec, StemSeparator.SEGMENT_SECONDS)
            ?: return if (index > 0) TrackMasks.Result.PastEnd else TrackMasks.Result.Failed
        val (left, right, realStart) = decoded
        val samples = minOf(left.size, StemSeparator.SEGMENT_SAMPLES)
        if (samples <= 0) return if (index > 0) TrackMasks.Result.PastEnd else TrackMasks.Result.Failed
        val prepMs = System.currentTimeMillis() - t0
        val res = separator.separate(left.copyOf(samples), right.copyOf(samples))
            ?: return TrackMasks.Result.Failed
        if (samples >= (StemSeparator.SEGMENT_SAMPLES * 0.9).toInt()) {
            if (KaraokeDevice.recordWindow(TrackMasks.STEP_SECONDS, prepMs + res.millis, res.threads) ==
                KaraokeDevice.Verdict.TooSlow
            ) {
                separator.close()
            }
        }
        return TrackMasks.Result.Ready(TrackMasks.Window(realStart, res.stems))
    }

    private fun decodeStereoWindow44k(
        context: Context,
        uri: Uri,
        startSec: Double,
        windowSec: Double,
    ): Triple<FloatArray, FloatArray, Double>? = runCatching {
        val extractor = MediaExtractor()
        try {
            if (uri.scheme == "file") {
                extractor.setDataSource(uri.path ?: return null)
            } else {
                extractor.setDataSource(context, uri, null)
            }
            var audioTrack = -1
            var fmt: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                    audioTrack = i
                    fmt = f
                    break
                }
            }
            if (audioTrack < 0 || fmt == null) return null
            extractor.selectTrack(audioTrack)
            val startUs = (startSec * 1_000_000.0).toLong().coerceAtLeast(0L)
            val endUs = ((startSec + windowSec) * 1_000_000.0).toLong()
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

            val mime = fmt.getString(MediaFormat.KEY_MIME) ?: return null
            val codec = MediaCodec.createDecoderByType(mime)
            var outRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var outCh = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val maxFrames = ((windowSec + 1.5) * outRate).toInt().coerceAtLeast(4096)
            var rawL = FloatArray(maxFrames)
            var rawR = FloatArray(maxFrames)
            var collected = 0
            var firstAcceptedUs = -1L

            try {
                codec.configure(fmt, null, null, 0)
                codec.start()
                val info = MediaCodec.BufferInfo()
                var inDone = false
                var outDone = false
                while (!outDone && collected < maxFrames) {
                    if (!inDone) {
                        val inIdx = codec.dequeueInputBuffer(5_000L)
                        if (inIdx >= 0) {
                            val buf = codec.getInputBuffer(inIdx)!!
                            val sampleSize = extractor.readSampleData(buf, 0)
                            if (sampleSize < 0 || extractor.sampleTime > endUs) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inDone = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                    val outIdx = codec.dequeueOutputBuffer(info, 5_000L)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val of = codec.outputFormat
                            outRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            outCh = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                        outIdx >= 0 -> {
                            val ob = codec.getOutputBuffer(outIdx)
                            if (ob != null && info.size > 0 && info.presentationTimeUs >= startUs - 50_000L) {
                                if (firstAcceptedUs < 0L) firstAcceptedUs = info.presentationTimeUs.coerceAtLeast(0L)
                                ob.position(info.offset)
                                ob.limit(info.offset + info.size)
                                ob.order(ByteOrder.LITTLE_ENDIAN)
                                val frames = info.size / (2 * outCh.coerceAtLeast(1))
                                if (collected + frames > rawL.size) {
                                    rawL = rawL.copyOf((collected + frames) * 2)
                                    rawR = rawR.copyOf((collected + frames) * 2)
                                }
                                for (f in 0 until frames) {
                                    val l = ob.short * (1f / 32768f)
                                    val r = if (outCh >= 2) ob.short * (1f / 32768f) else l
                                    for (extra in 2 until outCh) ob.short
                                    rawL[collected] = l
                                    rawR[collected] = r
                                    collected++
                                }
                            }
                            codec.releaseOutputBuffer(outIdx, false)
                            if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0 ||
                                info.presentationTimeUs >= endUs
                            ) {
                                outDone = true
                            }
                        }
                    }
                }
            } finally {
                runCatching { codec.stop() }
                runCatching { codec.release() }
            }

            if (collected <= 0) return null
            val trimmedL = rawL.copyOf(collected)
            val trimmedR = rawR.copyOf(collected)
            val realStart = if (firstAcceptedUs >= 0L) firstAcceptedUs / 1_000_000.0 else startSec
            if (outRate == 44_100) {
                Triple(trimmedL, trimmedR, realStart)
            } else {
                Triple(
                    resampleLinear(trimmedL, outRate, 44_100),
                    resampleLinear(trimmedR, outRate, 44_100),
                    realStart,
                )
            }
        } finally {
            runCatching { extractor.release() }
        }
    }.getOrNull()

    private fun resampleLinear(src: FloatArray, inRate: Int, outRate: Int): FloatArray {
        if (src.isEmpty() || inRate <= 0 || inRate == outRate) return src
        val outLen = ((src.size.toLong() * outRate) / inRate).toInt().coerceAtLeast(1)
        val ratio = inRate.toDouble() / outRate.toDouble()
        return FloatArray(outLen) { i ->
            val pos = i * ratio
            val idx = pos.toInt().coerceIn(0, src.lastIndex)
            val next = (idx + 1).coerceAtMost(src.lastIndex)
            val frac = (pos - idx).toFloat()
            src[idx] + (src[next] - src[idx]) * frac
        }
    }
}
