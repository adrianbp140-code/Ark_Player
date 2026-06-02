package com.arkplayer.playback

import android.media.AudioDeviceInfo
import androidx.media3.common.AudioAttributes
import androidx.media3.common.AuxEffectInfo
import androidx.media3.common.Format
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import java.nio.ByteBuffer





@UnstableApi
class SpectrumAudioSinkWrapper(private val delegate: AudioSink) : AudioSink {
    private var currentAudioFormat: AudioFormat = AudioFormat.NOT_SET

    private var lastLatencyCheckTime = 0L
    private var cachedLatencyMs = 0
    private var audioTrackField: java.lang.reflect.Field? = null
    private var getLatencyMethod: java.lang.reflect.Method? = null
    private var reflectionFailed = false

    private fun getAudioTrackLatencyMs(): Int {
        if (reflectionFailed) return 0
        val now = System.currentTimeMillis()
        if (now - lastLatencyCheckTime < 500L) {
            return cachedLatencyMs
        }
        lastLatencyCheckTime = now
        try {
            if (audioTrackField == null) {
                var clazz: Class<*>? = delegate.javaClass
                while (clazz != null) {
                    try {
                        audioTrackField = clazz.getDeclaredField("audioTrack")
                        break
                    } catch (_: NoSuchFieldException) {
                        clazz = clazz.superclass
                    }
                }
                audioTrackField?.isAccessible = true
            }
            val audioTrack = audioTrackField?.get(delegate) as? android.media.AudioTrack
            if (audioTrack != null) {
                if (getLatencyMethod == null) {
                    getLatencyMethod = android.media.AudioTrack::class.java.getMethod("getLatency")
                }
                val latency = getLatencyMethod?.invoke(audioTrack) as? Int ?: 0
                cachedLatencyMs = latency
                return latency
            }
        } catch (e: Exception) {
            android.util.Log.e("SpectrumAudioSink", "Error reflecting AudioTrack latency: ${e.message}")
            reflectionFailed = true
        }
        return 0
    }

    override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
        currentAudioFormat =
            try {
                AudioFormat(
                    inputFormat.sampleRate,
                    inputFormat.channelCount,
                    inputFormat.pcmEncoding
                )
            } catch (_: Exception) {
                AudioFormat.NOT_SET
            }

        delegate.configure(inputFormat, specifiedBufferSize, outputChannels)
    }

    override fun handleBuffer(
        buffer: ByteBuffer,
        presentationTimeUs: Long,
        encodedAccessUnitCount: Int
    ): Boolean {
        if (SpectrumPcmTap.isEnabled() && currentAudioFormat != AudioFormat.NOT_SET) {
            val latencyMs = getAudioTrackLatencyMs()
            SpectrumPcmTap.setAudioTrackLatencyMs(latencyMs)
            SpectrumPcmTap.offer(buffer, currentAudioFormat, presentationTimeUs)
        }
        return delegate.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
    }

    override fun flush() {
        SpectrumPcmTap.reset()
        delegate.flush()
    }

    override fun reset() {
        currentAudioFormat = AudioFormat.NOT_SET
        delegate.reset()
    }

    override fun setListener(listener: AudioSink.Listener) = delegate.setListener(listener)
    override fun supportsFormat(format: Format) = delegate.supportsFormat(format)
    override fun getFormatSupport(format: Format) = delegate.getFormatSupport(format)
    override fun getCurrentPositionUs(sourceEnded: Boolean) = delegate.getCurrentPositionUs(sourceEnded)
    override fun play() = delegate.play()
    override fun playToEndOfStream() = delegate.playToEndOfStream()
    override fun isEnded() = delegate.isEnded()
    override fun hasPendingData() = delegate.hasPendingData()
    override fun setPlaybackParameters(playbackParameters: PlaybackParameters) =
        delegate.setPlaybackParameters(playbackParameters)
    override fun getPlaybackParameters() = delegate.getPlaybackParameters()
    override fun setSkipSilenceEnabled(skipSilenceEnabled: Boolean) =
        delegate.setSkipSilenceEnabled(skipSilenceEnabled)
    override fun getSkipSilenceEnabled() = delegate.getSkipSilenceEnabled()
    override fun setVolume(volume: Float) = delegate.setVolume(volume)
    override fun pause() = delegate.pause()
    override fun setAudioAttributes(audioAttributes: AudioAttributes) =
        delegate.setAudioAttributes(audioAttributes)
    override fun getAudioAttributes(): AudioAttributes? = delegate.getAudioAttributes()
    override fun setAudioSessionId(audioSessionId: Int) = delegate.setAudioSessionId(audioSessionId)
    override fun setAuxEffectInfo(auxEffectInfo: AuxEffectInfo) = delegate.setAuxEffectInfo(auxEffectInfo)
    override fun enableTunnelingV21() = delegate.enableTunnelingV21()
    override fun disableTunneling() = delegate.disableTunneling()
    override fun handleDiscontinuity() {
        SpectrumPcmTap.onAudioDiscontinuity()
        delegate.handleDiscontinuity()
    }
    override fun getAudioTrackBufferSizeUs(): Long = delegate.getAudioTrackBufferSizeUs()
    override fun setPreferredDevice(audioDeviceInfo: AudioDeviceInfo?) =
        delegate.setPreferredDevice(audioDeviceInfo)
}
