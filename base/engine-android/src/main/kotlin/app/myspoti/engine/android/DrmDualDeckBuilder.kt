/* SPDX-License-Identifier: GPL-3.0-only */
package app.myspoti.engine.android

import android.content.Context
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioOffloadSupport
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink

@OptIn(UnstableApi::class)
internal object DrmDualDeckBuilder {
    fun buildExo(
        context: Context,
        appLooper: Looper,
        sharedPlaybackLooper: Looper?,
        musicAttributes: AudioAttributes,
        processors: Array<AudioProcessor>,
        manageFocus: Boolean,
        customRenderers: DefaultRenderersFactory?,
        onAudioSessionId: (Int) -> Unit,
    ): ExoPlayer {
        val rf = customRenderers ?: object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(
                ctx: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink? {
                if (processors.isEmpty()) return super.buildAudioSink(ctx, enableFloatOutput, true)
                val sink = DefaultAudioSink.Builder(ctx)
                    .setEnableFloatOutput(false)
                    .setEnableAudioTrackPlaybackParams(true)
                    .setAudioProcessors(processors)
                    .build()
                return object : ForwardingAudioSink(sink) {
                    override fun supportsFormat(format: Format): Boolean =
                        getFormatSupport(format) != AudioSink.SINK_FORMAT_UNSUPPORTED

                    override fun getFormatSupport(format: Format): Int =
                        if (format.sampleMimeType == MimeTypes.AUDIO_RAW) super.getFormatSupport(format)
                        else AudioSink.SINK_FORMAT_UNSUPPORTED

                    override fun getFormatOffloadSupport(format: Format): AudioOffloadSupport =
                        AudioOffloadSupport.DEFAULT_UNSUPPORTED
                }
            }
        }
        val builder = ExoPlayer.Builder(context, rf)
            .setLooper(appLooper)
            .setAudioAttributes(musicAttributes, manageFocus)
            .setHandleAudioBecomingNoisy(manageFocus)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setLoadControl(
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(25_000, 60_000, 200, 500)
                    .setBackBuffer(15_000, true)
                    .build(),
            )
        sharedPlaybackLooper?.let { builder.setPlaybackLooper(it) }
        return builder.build().also { exo ->
            onAudioSessionId(exo.audioSessionId)
            exo.addListener(object : Player.Listener {
                override fun onAudioSessionIdChanged(audioSessionId: Int) {
                    onAudioSessionId(audioSessionId)
                }
            })
        }
    }
}
