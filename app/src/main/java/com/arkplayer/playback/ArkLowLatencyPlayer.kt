package com.arkplayer.playback

import android.content.Context
import android.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import com.arkplayer.usb.UsbDacDetector
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer
import androidx.media3.decoder.ffmpeg.FfmpegAudioDecoder

@UnstableApi
class ArkLowLatencyPlayer(private val context: Context) {

    var exoPlayer: ExoPlayer
    val standardProcessor = StandardDownmixProcessor()

    init {

        FfmpegAudioDecoder.bypassDownsample = false

        val audioCapabilities = androidx.media3.exoplayer.audio.AudioCapabilities(
            intArrayOf(
                android.media.AudioFormat.ENCODING_PCM_16BIT,
                android.media.AudioFormat.ENCODING_PCM_24BIT_PACKED,
                android.media.AudioFormat.ENCODING_PCM_32BIT,
                android.media.AudioFormat.ENCODING_PCM_FLOAT
            ),
            24
        )




        val customChain = object : DefaultAudioSink.AudioProcessorChain {
            override fun getAudioProcessors(): Array<androidx.media3.common.audio.AudioProcessor> {
                return emptyArray()
            }

            override fun applyPlaybackParameters(playbackParameters: androidx.media3.common.PlaybackParameters): androidx.media3.common.PlaybackParameters {
                return androidx.media3.common.PlaybackParameters.DEFAULT
            }

            override fun applySkipSilenceEnabled(skipSilenceEnabled: Boolean): Boolean {
                return false
            }

            override fun getMediaDuration(playoutDuration: Long): Long {
                return playoutDuration
            }

            override fun getSkippedOutputFrameCount(): Long {
                return 0L
            }
        }


        val baseSink = DefaultAudioSink.Builder(context)
            .setAudioCapabilities(audioCapabilities)
            .setAudioProcessorChain(customChain)
            .setEnableFloatOutput(true)
            .setEnableAudioTrackPlaybackParams(true)
            .build()

        val standardAudioSink = SpectrumAudioSinkWrapper(baseSink)

        val renderersFactory = object : DefaultRenderersFactory(context) {
            override fun buildAudioRenderers(
                context: Context,
                extensionRendererMode: Int,
                mediaCodecSelector: androidx.media3.exoplayer.mediacodec.MediaCodecSelector,
                enableDecoderFallback: Boolean,
                audioSink: AudioSink,
                eventHandler: android.os.Handler,
                eventListener: AudioRendererEventListener,
                out: ArrayList<Renderer>
            ) {


                super.buildAudioRenderers(
                    context, extensionRendererMode, mediaCodecSelector,
                    enableDecoderFallback, audioSink, eventHandler, eventListener, out
                )
            }

            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink {
                return standardAudioSink
            }
        }.setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)


        val defaultHttpFactory = DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(15000)
            .setAllowCrossProtocolRedirects(true)

        val dataSourceFactory = DefaultDataSource.Factory(context, defaultHttpFactory)


        val extractorsFactory = androidx.media3.extractor.ExtractorsFactory {

            val defaultExtractors = DefaultExtractorsFactory()
                .setConstantBitrateSeekingEnabled(true)
                .createExtractors()


            val extractors = ArrayList<androidx.media3.extractor.Extractor>()
            extractors.add(com.arkplayer.extractor.DsfExtractor())
            extractors.add(com.arkplayer.extractor.AiffExtractor())
            extractors.addAll(defaultExtractors)

            extractors.toTypedArray()
        }


        exoPlayer = ExoPlayer.Builder(context, renderersFactory)
            .setMediaSourceFactory(DefaultMediaSourceFactory(context, extractorsFactory)
                .setDataSourceFactory(dataSourceFactory))
            .setLoadControl(DefaultLoadControl.Builder()

                .setAllocator(androidx.media3.exoplayer.upstream.DefaultAllocator(true, 65536))

                .setTargetBufferBytes(64 * 1024 * 1024)
                .setBufferDurationsMs(
                    10000,
                    30000,
                    500,
                    1000
                )
                .setPrioritizeTimeOverSizeThresholds(false)
                .build())
            .setAudioAttributes(androidx.media3.common.AudioAttributes.Builder()
                .setUsage(androidx.media3.common.C.USAGE_MEDIA)
                .setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_MUSIC)
                .setSpatializationBehavior(androidx.media3.common.C.SPATIALIZATION_BEHAVIOR_NEVER)
                .build(), true)
            .setHandleAudioBecomingNoisy(true)
            .build()


        val offloadPrefs = TrackSelectionParameters.AudioOffloadPreferences.Builder()
            .setAudioOffloadMode(TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED)
            .build()

        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters.buildUpon()
            .setAudioOffloadPreferences(offloadPrefs)
            .build()


        exoPlayer.addListener(object : androidx.media3.common.Player.Listener {
            override fun onMediaMetadataChanged(mediaMetadata: androidx.media3.common.MediaMetadata) {
                val artworkData = mediaMetadata.artworkData
                if (artworkData != null) {
                }
            }
        })

    }

    fun release() {
        exoPlayer.release()
    }

    companion object {
        private const val TAG = "ArkLowLatencyPlayer"
    }
}
