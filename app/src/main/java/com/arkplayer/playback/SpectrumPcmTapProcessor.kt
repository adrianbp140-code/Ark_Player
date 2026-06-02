package com.arkplayer.playback

import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import java.nio.ByteBuffer
import java.nio.ByteOrder

class SpectrumPcmTapProcessor : AudioProcessor {
    private var currentFormat = AudioFormat.NOT_SET
    private var isActive = false
    private var buffer: ByteBuffer = AudioProcessor.EMPTY_BUFFER
    private var outputBuffer: ByteBuffer = AudioProcessor.EMPTY_BUFFER
    private var inputEnded = false

    override fun configure(inputAudioFormat: AudioFormat): AudioFormat {
        val encoding = inputAudioFormat.encoding



        currentFormat = inputAudioFormat
        return currentFormat
    }

    override fun isActive(): Boolean {
        val active = currentFormat != AudioFormat.NOT_SET
        if (!active) {



        }
        return active
    }

    private var queueInputCallCount = 0

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return


        if (++queueInputCallCount <= 5 || queueInputCallCount % 500 == 0) {
        }





        if (buffer.capacity() < remaining) {
            buffer = ByteBuffer.allocateDirect(remaining).order(ByteOrder.nativeOrder())
        } else {
            buffer.clear()
        }


        buffer.put(inputBuffer)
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
        SpectrumPcmTap.reset()
    }

    override fun reset() {
        flush()
        currentFormat = AudioFormat.NOT_SET
        isActive = false
    }
}
