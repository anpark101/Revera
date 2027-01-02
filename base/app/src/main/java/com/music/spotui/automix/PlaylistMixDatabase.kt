/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.automix

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Entity(tableName = "playlist_mix_modes")
data class PlaylistMixModeEntity(
    @PrimaryKey val playlistId: String,
    val isMixModeEnabled: Boolean,
    val updatedAtMs: Long,
)

@Entity(
    tableName = "playlist_track_transitions",
    primaryKeys = ["playlistId", "fromTrackId", "toTrackId"],
)
data class TrackTransitionEntity(
    val playlistId: String,
    val fromTrackId: String,
    val toTrackId: String,
    val configJson: String,
    val updatedAtMs: Long,
)

@Entity(tableName = "beat_grid_cache")
data class BeatGridCacheEntity(
    @PrimaryKey val trackId: String,
    val bpm: Float,
    val firstDownbeatMs: Long,
    val durationMs: Long,
    val payloadJson: String,
    val updatedAtMs: Long,
)

@Serializable
data class PersistedBeatGridPayload(
    val beatTimestampsMs: List<Long>,
    val outroBars64: List<Float>,
    val introBars64: List<Float>,
    val camelotKey: String = "",
)

@Dao
interface PlaylistMixDao {
    @Query("SELECT * FROM playlist_mix_modes")
    suspend fun allMixModes(): List<PlaylistMixModeEntity>

    @Upsert
    suspend fun saveMixMode(entity: PlaylistMixModeEntity)

    @Query("SELECT * FROM playlist_track_transitions")
    suspend fun allTransitions(): List<TrackTransitionEntity>

    @Query("SELECT * FROM playlist_track_transitions WHERE playlistId = :playlistId")
    suspend fun transitionsForPlaylist(playlistId: String): List<TrackTransitionEntity>

    @Upsert
    suspend fun saveTransition(entity: TrackTransitionEntity)

    @Upsert
    suspend fun saveTransitions(entities: List<TrackTransitionEntity>)

    @Query(
        "DELETE FROM playlist_track_transitions " +
            "WHERE playlistId = :playlistId AND fromTrackId = :fromTrackId AND toTrackId = :toTrackId",
    )
    suspend fun deleteTransition(playlistId: String, fromTrackId: String, toTrackId: String)

    @Query("SELECT * FROM beat_grid_cache WHERE trackId = :trackId LIMIT 1")
    suspend fun beatGrid(trackId: String): BeatGridCacheEntity?

    @Query("SELECT * FROM beat_grid_cache ORDER BY updatedAtMs DESC LIMIT :limit")
    suspend fun recentBeatGrids(limit: Int = 256): List<BeatGridCacheEntity>

    @Upsert
    suspend fun saveBeatGrid(entity: BeatGridCacheEntity)
}

@Database(
    entities = [
        PlaylistMixModeEntity::class,
        TrackTransitionEntity::class,
        BeatGridCacheEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class PlaylistMixDatabase : RoomDatabase() {
    abstract fun dao(): PlaylistMixDao

    companion object {
        @Volatile
        private var instance: PlaylistMixDatabase? = null

        fun get(context: Context): PlaylistMixDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    PlaylistMixDatabase::class.java,
                    "playlist_mix.db",
                )
                    .fallbackToDestructiveMigration(true)
                    .build()
                    .also { instance = it }
            }
    }
}

/**
 * Reactive + synchronous-read repository backing Playlist Mix Mode toggles, custom per-pair
 * `TrackTransitionConfig` curves/stems, and persistent `BeatGridAnalyzer` results.
 */
object PlaylistMixRepository {
    private val json by lazy {
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }
    private val scope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.IO) }

    @Volatile
    private var initialized = false

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var liveTransitionActive = false

    @Volatile
    private var previewTransitionActive = false

    private val enabledSet = ConcurrentHashMap.newKeySet<String>()
    private val transitionMap = ConcurrentHashMap<String, TrackTransitionConfig>()

    private val _enabledPlaylists = MutableStateFlow<Set<String>>(emptySet())
    val enabledPlaylists: StateFlow<Set<String>> = _enabledPlaylists.asStateFlow()

    private val _transitions = MutableStateFlow<Map<String, TrackTransitionConfig>>(emptyMap())
    val transitions: StateFlow<Map<String, TrackTransitionConfig>> = _transitions.asStateFlow()

    /** Active context URI most recently started by user playback, normalized to playlist ID. */
    @Volatile
    var activePlaylistId: String? = null

    fun setLiveTransitionActive(active: Boolean) {
        liveTransitionActive = active
    }

    fun setPreviewActive(active: Boolean) {
        previewTransitionActive = active
    }

    private fun notifyEngineIfAttached(explicitContext: Context?) {
        if (explicitContext == null && appContext == null) return
        BassSwapTransitionEngine.onMixConfigChanged()
    }

    fun ensureInitialized(context: Context?) {
        if (context == null || initialized) return
        synchronized(this) {
            if (initialized) return
            appContext = context.applicationContext
            initialized = true
        }
        scope.launch {
            runCatching {
                val dao = PlaylistMixDatabase.get(context.applicationContext).dao()
                val modes = dao.allMixModes()
                for (m in modes) {
                    if (m.isMixModeEnabled) enabledSet.add(m.playlistId) else enabledSet.remove(m.playlistId)
                }
                _enabledPlaylists.value = enabledSet.toSet()

                val stored = dao.allTransitions()
                for (row in stored) {
                    runCatching {
                        json.decodeFromString(TrackTransitionConfig.serializer(), row.configJson)
                    }.getOrNull()?.let { cfg ->
                        val key = TrackTransitionConfig.pairKey(row.playlistId, row.fromTrackId, row.toTrackId)
                        transitionMap[key] = cfg.normalized()
                    }
                }
                _transitions.value = transitionMap.toMap()

                val cachedGrids = dao.recentBeatGrids(256)
                for (entry in cachedGrids) {
                    runCatching {
                        val payload = json.decodeFromString(PersistedBeatGridPayload.serializer(), entry.payloadJson)
                        BeatGridAnalyzer.primeFromDisk(
                            BeatGridResult(
                                trackId = entry.trackId,
                                bpm = entry.bpm,
                                firstDownbeatMs = entry.firstDownbeatMs,
                                durationMs = entry.durationMs,
                                beatTimestampsMs = payload.beatTimestampsMs,
                                outroWaveform64 = payload.outroBars64.toFloatArray(),
                                introWaveform64 = payload.introBars64.toFloatArray(),
                                fromRealPcm = true,
                                camelotKey = payload.camelotKey.ifBlank {
                                    CamelotWheel.fallbackForTrack(entry.trackId)
                                },
                            ),
                        )
                    }
                }
            }
        }
    }

    fun isMixEnabled(playlistUriOrId: String?): Boolean {
        if (playlistUriOrId.isNullOrBlank()) return false
        val id = TrackTransitionConfig.normalizePlaylistKey(playlistUriOrId)
        return enabledSet.contains(id)
    }

    fun isMixActiveNow(): Boolean {
        val activeId = activePlaylistId
        return (activeId != null && enabledSet.contains(activeId)) ||
            liveTransitionActive ||
            previewTransitionActive
    }

    fun shouldEngageNativeAudio(): Boolean = isMixActiveNow()

    fun onPlaybackContextChanged(contextUri: String?) {
        if (contextUri.isNullOrBlank()) return
        if (contextUri.contains("playlist") || contextUri.contains("collection") || contextUri.contains("liked")) {
            activePlaylistId = TrackTransitionConfig.normalizePlaylistKey(contextUri)
        } else if (contextUri.startsWith("spotify:album:") || contextUri.startsWith("spotify:artist:") || contextUri.startsWith("spotify:show:")) {
            activePlaylistId = null
        }
    }

    fun setMixEnabled(context: Context?, playlistUriOrId: String, enabled: Boolean) {
        ensureInitialized(context)
        val id = TrackTransitionConfig.normalizePlaylistKey(playlistUriOrId)
        if (id.isEmpty()) return
        if (enabled) {
            enabledSet.add(id)
            activePlaylistId = id
        } else {
            enabledSet.remove(id)
        }
        _enabledPlaylists.value = enabledSet.toSet()
        notifyEngineIfAttached(context)
        if (enabled && (context != null || appContext != null)) {
            runCatching { com.music.spotui.di.NativeAudio.adoptActiveWebSessionIfNeeded() }
        }
        val ctx = context?.applicationContext ?: appContext ?: return
        scope.launch {
            runCatching {
                PlaylistMixDatabase.get(ctx).dao().saveMixMode(
                    PlaylistMixModeEntity(
                        playlistId = id,
                        isMixModeEnabled = enabled,
                        updatedAtMs = System.currentTimeMillis(),
                    ),
                )
            }
        }
    }

    fun getCustomConfig(playlistUriOrId: String, fromTrackId: String, toTrackId: String): TrackTransitionConfig? {
        val key = TrackTransitionConfig.pairKey(playlistUriOrId, fromTrackId, toTrackId)
        return transitionMap[key]
    }

    fun getOrDefaultConfig(
        playlistUriOrId: String,
        fromTrackId: String,
        toTrackId: String,
        bpmA: Float? = null,
        bpmB: Float? = null,
    ): TrackTransitionConfig {
        val key = TrackTransitionConfig.pairKey(playlistUriOrId, fromTrackId, toTrackId)
        return transitionMap[key]?.normalized(bpmA, bpmB)
            ?: TrackTransitionConfig.defaultFor(playlistUriOrId, fromTrackId, toTrackId, bpmA, bpmB)
    }

    /**
     * Resolves the active transition config for playback:
     * 1) If playing a playlist with Mix Mode enabled, returns the pair's custom or default `TrackTransitionConfig`.
     * 2) Otherwise, if global AutoMix is enabled, builds an upgraded `TrackTransitionConfig` (`AUTO` -> `BASS_SWAP` / `SMOOTH_BLEND`).
     */
    fun resolvePlaybackTransition(
        contextUri: String?,
        fromTrackUriOrId: String,
        toTrackUriOrId: String,
        bpmA: Float?,
        bpmB: Float?,
    ): TrackTransitionConfig? {
        val fromId = TrackTransitionConfig.normalizeTrackKey(fromTrackUriOrId)
        val toId = TrackTransitionConfig.normalizeTrackKey(toTrackUriOrId)
        if (fromId.isEmpty() || toId.isEmpty() || fromId == toId) return null
        val playlistKey = contextUri?.takeIf { it.contains("playlist") || it.contains("collection") }
            ?.let(TrackTransitionConfig::normalizePlaylistKey)
            ?: activePlaylistId
        if (playlistKey != null && enabledSet.contains(playlistKey)) {
            return getOrDefaultConfig(playlistKey, fromId, toId, bpmA, bpmB)
        }
        if (AutoMix.on) {
            val settings = AutoMix.settings()
            val targetMs = (settings.smoothSec * 1000.0).toLong()
                .coerceIn(TrackTransitionConfig.MIN_OVERLAP_MS, TrackTransitionConfig.MAX_OVERLAP_MS)
            val (snappedMs, bars) = TransitionTimingMath.snapDurationToBarGridMs(targetMs, bpmA)
            val base = TrackTransitionConfig(
                playlistId = "__automix__",
                fromTrackId = fromId,
                toTrackId = toId,
                transitionStyle = TransitionStyle.AUTO,
                overlapDurationMs = snappedMs,
                overlapBars = bars,
                deckACueOutMs = snappedMs,
                deckBCueInMs = 0L,
                bpmSyncEnabled = true,
                bassSwapCrossoverPoint = 0.5f,
            )
            return TransitionPresets.applyStyle(base, TransitionStyle.AUTO, bpmA, bpmB)
        }
        return null
    }

    fun saveConfig(context: Context?, config: TrackTransitionConfig) {
        ensureInitialized(context)
        val pId = TrackTransitionConfig.normalizePlaylistKey(config.playlistId)
        val fId = TrackTransitionConfig.normalizeTrackKey(config.fromTrackId)
        val tId = TrackTransitionConfig.normalizeTrackKey(config.toTrackId)
        val normalized = config.copy(playlistId = pId, fromTrackId = fId, toTrackId = tId).normalized()
        val key = TrackTransitionConfig.pairKey(pId, fId, tId)
        transitionMap[key] = normalized
        _transitions.value = transitionMap.toMap()
        notifyEngineIfAttached(context)
        val ctx = context?.applicationContext ?: appContext ?: return
        val encoded = json.encodeToString(TrackTransitionConfig.serializer(), normalized)
        scope.launch {
            runCatching {
                PlaylistMixDatabase.get(ctx).dao().saveTransition(
                    TrackTransitionEntity(
                        playlistId = pId,
                        fromTrackId = fId,
                        toTrackId = tId,
                        configJson = encoded,
                        updatedAtMs = System.currentTimeMillis(),
                    ),
                )
            }
        }
    }

    fun resetConfig(context: Context?, playlistUriOrId: String, fromTrackId: String, toTrackId: String) {
        ensureInitialized(context)
        val pId = TrackTransitionConfig.normalizePlaylistKey(playlistUriOrId)
        val fId = TrackTransitionConfig.normalizeTrackKey(fromTrackId)
        val tId = TrackTransitionConfig.normalizeTrackKey(toTrackId)
        val key = TrackTransitionConfig.pairKey(pId, fId, tId)
        transitionMap.remove(key)
        _transitions.value = transitionMap.toMap()
        notifyEngineIfAttached(context)
        val ctx = context?.applicationContext ?: appContext ?: return
        scope.launch {
            runCatching {
                PlaylistMixDatabase.get(ctx).dao().deleteTransition(pId, fId, tId)
            }
        }
    }

    /** Applies `template` style, duration/bars, BPM sync, curves, and stem settings to all consecutive pairs in `trackIds`. */
    fun applyToAllPairs(context: Context?, playlistUriOrId: String, trackIds: List<String>, template: TrackTransitionConfig) {
        ensureInitialized(context)
        val pId = TrackTransitionConfig.normalizePlaylistKey(playlistUriOrId)
        if (pId.isEmpty() || trackIds.size < 2) return
        val now = System.currentTimeMillis()
        val entities = ArrayList<TrackTransitionEntity>(trackIds.size - 1)
        for (i in 0 until trackIds.size - 1) {
            val fId = TrackTransitionConfig.normalizeTrackKey(trackIds[i])
            val tId = TrackTransitionConfig.normalizeTrackKey(trackIds[i + 1])
            if (fId.isEmpty() || tId.isEmpty() || fId == tId) continue
            val pairCfg = template.copy(
                playlistId = pId,
                fromTrackId = fId,
                toTrackId = tId,
                deckACueOutMs = template.overlapDurationMs,
                deckBCueInMs = 0L,
            ).normalized()
            transitionMap[TrackTransitionConfig.pairKey(pId, fId, tId)] = pairCfg
            entities += TrackTransitionEntity(
                playlistId = pId,
                fromTrackId = fId,
                toTrackId = tId,
                configJson = json.encodeToString(TrackTransitionConfig.serializer(), pairCfg),
                updatedAtMs = now,
            )
        }
        _transitions.value = transitionMap.toMap()
        notifyEngineIfAttached(context)
        val ctx = context?.applicationContext ?: appContext ?: return
        if (entities.isNotEmpty()) {
            scope.launch {
                runCatching { PlaylistMixDatabase.get(ctx).dao().saveTransitions(entities) }
            }
        }
    }

    /** Computes harmonic + BPM-aware beat-aligned transitions across all pairs in `songs`. */
    fun autoMixAllPairs(
        context: Context?,
        playlistUriOrId: String,
        songs: List<com.music.spotui.data.entity.SongsModel>,
    ) {
        ensureInitialized(context)
        val pId = TrackTransitionConfig.normalizePlaylistKey(playlistUriOrId)
        if (pId.isEmpty() || songs.size < 2) return
        val now = System.currentTimeMillis()
        val entities = ArrayList<TrackTransitionEntity>(songs.size - 1)
        for (i in 0 until songs.size - 1) {
            val sA = songs[i]
            val sB = songs[i + 1]
            val fId = TrackTransitionConfig.normalizeTrackKey(sA.spotifyTrackId.ifEmpty { sA.id.toString() })
            val tId = TrackTransitionConfig.normalizeTrackKey(sB.spotifyTrackId.ifEmpty { sB.id.toString() })
            if (fId.isEmpty() || tId.isEmpty() || fId == tId) continue
            val durA = sA.durationMs.toLong().coerceAtLeast(30_000L)
            val durB = sB.durationMs.toLong().coerceAtLeast(30_000L)
            val gridA = BeatGridAnalyzer.getOrEstimate(fId, durA)
            val gridB = BeatGridAnalyzer.getOrEstimate(tId, durB)
            val smartStyle = TransitionPresets.recommendSmartStyle(
                gridA.bpm,
                gridB.bpm,
                gridA.camelotKey,
                gridB.camelotKey,
            )
            val bars = if (smartStyle == TransitionStyle.BASS_SWAP) 8 else 4
            val overlapMs = TransitionTimingMath.barsToDurationMs(bars, gridA.bpm)
            val cueInMs = BeatGridAnalyzer.alignCueInToDownbeat(
                requestedCueInMs = gridB.firstDownbeatMs,
                trackADurationMs = durA,
                deckACueOutMs = overlapMs,
                gridA = gridA,
                gridB = gridB,
            )
            val cfg = TransitionPresets.applyStyle(
                base = TrackTransitionConfig(
                    playlistId = pId,
                    fromTrackId = fId,
                    toTrackId = tId,
                    transitionStyle = smartStyle,
                    overlapDurationMs = overlapMs,
                    overlapBars = bars,
                    deckACueOutMs = overlapMs,
                    deckBCueInMs = cueInMs,
                    bpmSyncEnabled = true,
                    bassSwapCrossoverPoint = 0.5f,
                    customEdited = true,
                ),
                style = smartStyle,
                bpmA = gridA.bpm,
                bpmB = gridB.bpm,
            )
            transitionMap[TrackTransitionConfig.pairKey(pId, fId, tId)] = cfg
            entities += TrackTransitionEntity(
                playlistId = pId,
                fromTrackId = fId,
                toTrackId = tId,
                configJson = json.encodeToString(TrackTransitionConfig.serializer(), cfg),
                updatedAtMs = now,
            )
        }
        _transitions.value = transitionMap.toMap()
        notifyEngineIfAttached(context)
        val ctx = context?.applicationContext ?: appContext ?: return
        if (entities.isNotEmpty()) {
            scope.launch {
                runCatching { PlaylistMixDatabase.get(ctx).dao().saveTransitions(entities) }
            }
        }
    }

    fun persistBeatGrid(result: BeatGridResult) {
        val ctx = appContext ?: return
        val payload = PersistedBeatGridPayload(
            beatTimestampsMs = result.beatTimestampsMs,
            outroBars64 = result.outroWaveform64.toList(),
            introBars64 = result.introWaveform64.toList(),
            camelotKey = result.camelotKey,
        )
        val encoded = json.encodeToString(PersistedBeatGridPayload.serializer(), payload)
        scope.launch {
            runCatching {
                PlaylistMixDatabase.get(ctx).dao().saveBeatGrid(
                    BeatGridCacheEntity(
                        trackId = result.trackId,
                        bpm = result.bpm,
                        firstDownbeatMs = result.firstDownbeatMs,
                        durationMs = result.durationMs,
                        payloadJson = encoded,
                        updatedAtMs = System.currentTimeMillis(),
                    ),
                )
            }
        }
    }
}
