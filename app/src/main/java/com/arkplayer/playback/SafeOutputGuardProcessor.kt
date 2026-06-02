package com.arkplayer.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI






















class SafeOutputGuardProcessor : AudioProcessor {

    private var inputFormat = AudioFormat.NOT_SET
    private var buffer: ByteBuffer = AudioProcessor.EMPTY_BUFFER
    private var outputBuffer: ByteBuffer = AudioProcessor.EMPTY_BUFFER
    private var inputEnded = false
    var isBypass: Boolean = false
    var isExclusiveMode: Boolean = false



    private var dcAlpha = 0.9993
    private var dcPrevInput = DoubleArray(8)
    private var dcPrevOutput = DoubleArray(8)


    val currentSampleRate: Int
        get() = if (inputFormat != AudioFormat.NOT_SET) inputFormat.sampleRate else 0



    companion object {
        private const val LIMITER_THRESHOLD = 0.9441
        private const val LIMITER_CEILING = 1.0
        private const val LIMITER_KNEE_RANGE = LIMITER_CEILING - LIMITER_THRESHOLD
    }

    override fun configure(inputAudioFormat: AudioFormat): AudioFormat {


        if ((inputAudioFormat.encoding == C.ENCODING_PCM_16BIT ||
            inputAudioFormat.encoding == C.ENCODING_PCM_24BIT ||
            inputAudioFormat.encoding == C.ENCODING_PCM_32BIT ||
            inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT) &&
            inputAudioFormat.channelCount <= 8) {



            if (isExclusiveMode && inputAudioFormat.channelCount <= 2) {
                inputFormat = AudioFormat.NOT_SET
                return AudioFormat.NOT_SET
            }

            inputFormat = inputAudioFormat


            val sr = inputAudioFormat.sampleRate.toDouble()
            val fc = 5.0
            dcAlpha = 1.0 / (1.0 + 2.0 * PI * fc / sr)


            resetFilterState()

            return inputAudioFormat
        }

        inputFormat = AudioFormat.NOT_SET
        return AudioFormat.NOT_SET
    }

    override fun isActive(): Boolean = inputFormat != AudioFormat.NOT_SET

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return


        if (isBypass) {
            outputBuffer = inputBuffer
            return
        }

        val bytesPerFrame = inputFormat.bytesPerFrame
        if (bytesPerFrame <= 0) return

        val frames = inputBuffer.remaining() / bytesPerFrame
        val outputSize = frames * bytesPerFrame
        val channels = inputFormat.channelCount

        if (buffer.capacity() < outputSize) {
            buffer = ByteBuffer.allocateDirect(outputSize).order(ByteOrder.nativeOrder())
        } else {
            buffer.clear()
        }

        val encoding = inputFormat.encoding

        for (i in 0 until frames) {
            for (c in 0 until channels) {
                var sample = readSample(inputBuffer, encoding)




                if (!isExclusiveMode) {

                    if (channels <= 2 || c < 2) {
                        sample = applyDcBlocker(sample, c)
                    }


                    sample = applySoftLimiter(sample)
                }




                if (!isExclusiveMode) {
                    sample *= 0.89125
                }

                writeSample(buffer, sample, encoding)
            }
        }

        buffer.flip()
        outputBuffer = buffer
    }

    override fun queueEndOfStream() {
        inputEnded = true
    }

    override fun getOutput(): ByteBuffer {
        val output = outputBuffer
        outputBuffer = AudioProcessor.EMPTY_BUFFER
        return output
    }

    override fun isEnded(): Boolean = inputEnded && outputBuffer === AudioProcessor.EMPTY_BUFFER

    override fun flush() {
        outputBuffer = AudioProcessor.EMPTY_BUFFER
        inputEnded = false
        resetFilterState()
    }

    override fun reset() {
        flush()
        inputFormat = AudioFormat.NOT_SET
    }


    private fun applyDcBlocker(input: Double, channel: Int): Double {
        if (channel >= 8) return input
        val output = dcAlpha * (dcPrevOutput[channel] + input - dcPrevInput[channel])
        dcPrevInput[channel] = input
        dcPrevOutput[channel] = output
        return output
    }






    private fun applySoftLimiter(input: Double): Double {
        val absVal = kotlin.math.abs(input)
        val sign = if (input >= 0.0) 1.0 else -1.0

        return if (absVal <= LIMITER_THRESHOLD) {
            input
        } else {

            val excess = ((absVal - LIMITER_THRESHOLD) / LIMITER_KNEE_RANGE).coerceAtMost(1.0)

            val compressed = LIMITER_THRESHOLD + LIMITER_KNEE_RANGE * (1.0 - (1.0 - excess) * (1.0 - excess))
            sign * compressed.coerceAtMost(LIMITER_CEILING)
        }
    }

    private fun resetFilterState() {
        for (i in 0 until 8) {
            dcPrevInput[i] = 0.0
            dcPrevOutput[i] = 0.0
        }
    }


    private fun readSample(buffer: ByteBuffer, encoding: Int): Double {
        return when (encoding) {
            C.ENCODING_PCM_16BIT -> buffer.short.toDouble() / 32768.0
            C.ENCODING_PCM_24BIT -> {
                val b1 = buffer.get().toInt() and 0xFF
                val b2 = buffer.get().toInt() and 0xFF
                val b3 = buffer.get().toInt() and 0xFF
                val s = (b1 or (b2 shl 8) or (b3 shl 16)).let {
                    if (it > 0x7FFFFF) it - 0x1000000 else it
                }
                s.toDouble() / 8388608.0
            }
            C.ENCODING_PCM_32BIT -> buffer.int.toDouble() / 2147483648.0
            C.ENCODING_PCM_FLOAT -> buffer.float.toDouble()
            else -> 0.0
        }
    }

    private fun writeSample(buffer: ByteBuffer, value: Double, encoding: Int) {
        val clamped = value.coerceIn(-1.0, 1.0)
        when (encoding) {
            C.ENCODING_PCM_16BIT -> buffer.putShort((clamped * 32767.0).toInt().toShort())
            C.ENCODING_PCM_24BIT -> {
                val s = (clamped * 8388607.0).toInt()
                buffer.put((s and 0xFF).toByte())
                buffer.put(((s shr 8) and 0xFF).toByte())
                buffer.put(((s shr 16) and 0xFF).toByte())
            }
            C.ENCODING_PCM_32BIT -> buffer.putInt((clamped * 2147483647.0).toInt())
            C.ENCODING_PCM_FLOAT -> buffer.putFloat(clamped.toFloat())
        }
    }
}
