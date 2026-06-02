package com.arkplayer.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import android.util.Log






class StandardDownmixProcessor : BaseAudioProcessor() {

    companion object {
        private const val TAG = "StandardDownmixProcessor"
    }


    private var nativeHandle: Long = 0
    private var inFloatArray = FloatArray(0)
    private var outFloatArray = FloatArray(0)
    private var frameCounter = 0

    init {
        try {

            System.loadLibrary("avutil")
            System.loadLibrary("swresample")
            System.loadLibrary("avcodec")
            System.loadLibrary("avformat")
            System.loadLibrary("avfilter")

            System.loadLibrary("exojni")
        } catch (e: Throwable) {
            Log.w(TAG, "[INIT] Aviso: Falha ao carregar bibliotecas nativas customizadas: ${e.message}. O motor pode usar fallback se disponível.")
        }
    }

    override fun isActive(): Boolean {

        return nativeHandle != 0L
    }

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {

        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return

        val output = replaceOutputBuffer(inputBuffer.remaining())
        output.put(inputBuffer)
        output.flip()
    }

    private fun readPcmAsFloat(input: ByteBuffer, encoding: Int): Float {
        return when (encoding) {
            C.ENCODING_PCM_16BIT -> input.short.toFloat() / 32768.0f
            C.ENCODING_PCM_24BIT -> {
                val b1 = input.get().toInt() and 0xFF
                val b2 = input.get().toInt() and 0xFF
                val b3 = input.get().toInt() and 0xFF
                val val24 = (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
                val24.toFloat() / 2147483648.0f
            }
            C.ENCODING_PCM_32BIT -> input.int.toFloat() / 2147483648.0f
            C.ENCODING_PCM_FLOAT -> input.float
            else -> 0.0f
        }
    }

    private fun writeFloatAsPcm(output: ByteBuffer, value: Float, encoding: Int) {
        val clamped = value.coerceIn(-1.0f, 1.0f)
        if (encoding == C.ENCODING_PCM_FLOAT) {
            output.putFloat(clamped)
        } else if (encoding == C.ENCODING_PCM_32BIT) {
            output.putInt((clamped * 2147483647.0f).toInt())
        } else {
            output.putShort((clamped * 32767.0f).toInt().toShort())
        }
    }

    override fun onFlush() {
        if (nativeHandle != 0L) nativeResampleFlush(nativeHandle)
    }

    override fun onQueueEndOfStream() {
        if (nativeHandle != 0L) nativeResampleFlush(nativeHandle)

    }

    override fun onReset() {
        nativeHandle = 0L
        inFloatArray = FloatArray(0)
        outFloatArray = FloatArray(0)
    }


    private external fun nativeResampleInit(inRate: Int, outRate: Int, channels: Int): Long
    private external fun nativeResampleProcessBuffer(
        handle: Long,
        inputBuffer: ByteBuffer,
        offset: Int,
        length: Int,
        encoding: Int,
        outputBuffer: ByteBuffer
    ): Int
    private external fun nativeResampleFlush(handle: Long)
    private external fun nativeResampleClose(handle: Long)
}


