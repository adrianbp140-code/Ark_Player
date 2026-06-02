package com.arkplayer.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class StereoPcmSnapshot(
    val sampleRate: Int,
    val left: FloatArray,
    val right: FloatArray
)

object SpectrumPcmTap {
    private const val BUFFER_SIZE = 1_048_576
    private const val MAX_HISTORY_US = 15_000_000L
    private const val MAX_VISUAL_SAMPLE_RATE = 48_000
    private const val STARTUP_SYNC_TOLERANCE_US = 500_000L

    private data class OfferRecord(
        val startTimeUs: Long,
        val endTimeUs: Long,
        val startWriteIndex: Int,
        val endWriteIndex: Int,
        val visualFrameCount: Int,
        val visualSampleRate: Int,
        val startTotalFrame: Long,
        val endTotalFrame: Long
    )

    private val lock = Any()
    private val left = FloatArray(BUFFER_SIZE)
    private val right = FloatArray(BUFFER_SIZE)
    private val offerHistory = ArrayDeque<OfferRecord>()

    private var writeIndex = 0
    private var framesWritten = 0
    private var totalVisualFrames = 0L
    private var sampleRate = 44_100
    private var lastPresentationTimeUs = -1L
    private var lastEncoding = -1
    private var positionToPresentationOffsetUs: Long? = null

    @Volatile
    private var dynamicFloatScale = 1.0f

    @Volatile
    private var enabled = false

    @Volatile
    private var audioTrackLatencyMs = 0

    fun setAudioTrackLatencyMs(latencyMs: Int) {
        audioTrackLatencyMs = latencyMs
    }

    fun getAudioTrackLatencyMs(): Int = audioTrackLatencyMs

    fun reset() {
        synchronized(lock) {
            writeIndex = 0
            framesWritten = 0
            totalVisualFrames = 0L
            lastPresentationTimeUs = -1L
            dynamicFloatScale = 1.0f
            lastEncoding = -1
            positionToPresentationOffsetUs = null
            audioTrackLatencyMs = 0
            offerHistory.clear()
        }
    }

    fun invalidateOffset() {
        synchronized(lock) {
            positionToPresentationOffsetUs = null
        }
    }

    fun onAudioDiscontinuity() {
        synchronized(lock) {
            offerHistory.clear()
        }
    }

    fun setEnabled(value: Boolean) {
        enabled = value
    }

    fun isEnabled(): Boolean = enabled

    fun offer(input: ByteBuffer, format: AudioFormat, presentationTimeUs: Long) {
        if (!enabled) return

        val sourceSampleRate = format.sampleRate.takeIf { it > 0 } ?: sampleRate
        val channels = format.channelCount
        val encoding = format.encoding
        val bytesPerSample = bytesPerSample(encoding)

        if (sourceSampleRate <= 0 || channels <= 0 || bytesPerSample <= 0) return

        val source = input.asReadOnlyBuffer().order(ByteOrder.nativeOrder())
        val bytesPerFrame = channels * bytesPerSample
        val frameCount = source.remaining() / bytesPerFrame
        if (frameCount <= 0) return

        val visualStride =
            if (sourceSampleRate > MAX_VISUAL_SAMPLE_RATE) {
                ((sourceSampleRate + MAX_VISUAL_SAMPLE_RATE - 1) / MAX_VISUAL_SAMPLE_RATE)
                    .coerceAtLeast(1)
            } else {
                1
            }
        val visualSampleRate = (sourceSampleRate / visualStride).coerceAtLeast(1)

        val startTimeUs =
            if (presentationTimeUs >= 0L) {
                presentationTimeUs
            } else {
                lastPresentationTimeUs.coerceAtLeast(0L)
            }
        val endTimeUs = startTimeUs + ((frameCount.toLong() * 1_000_000L) / sourceSampleRate)
        val basePosition = source.position()

        val maxWriteFrames = (frameCount + visualStride - 1) / visualStride
        val tempLeft = FloatArray(maxWriteFrames)
        val tempRight = FloatArray(maxWriteFrames)
        var written = 0
        var frame = 0
        var localScale = dynamicFloatScale

        while (frame < frameCount && written < maxWriteFrames) {
            val frameOffset = basePosition + (frame * bytesPerFrame)
            val rawL = readRawSample(source, frameOffset, encoding, bytesPerSample)
            val absL = abs(rawL)
            localScale = max(absL, localScale * 0.9997f).coerceAtLeast(0.01f)
            val scaledL = rawL / localScale
            tempLeft[written] = (scaledL / (1f + abs(scaledL))).coerceIn(-1f, 1f)

            val rawR = if (channels > 1) {
                readRawSample(source, frameOffset + bytesPerSample, encoding, bytesPerSample)
            } else {
                rawL
            }
            val absR = abs(rawR)
            localScale = max(absR, localScale * 0.9997f).coerceAtLeast(0.01f)
            val scaledR = rawR / localScale
            tempRight[written] = (scaledR / (1f + abs(scaledR))).coerceIn(-1f, 1f)

            written++
            frame += visualStride
        }

        dynamicFloatScale = localScale

        if (written <= 0) return

        synchronized(lock) {
            sampleRate = visualSampleRate

            if (lastEncoding != -1 && lastEncoding != encoding) {
                dynamicFloatScale = 1.0f
            }
            lastEncoding = encoding

            val startWriteIndex = writeIndex
            val startTotalFrame = totalVisualFrames

            for (i in 0 until written) {
                left[writeIndex] = tempLeft[i]
                right[writeIndex] = tempRight[i]
                writeIndex = (writeIndex + 1) % BUFFER_SIZE
            }

            framesWritten = min(framesWritten + written, BUFFER_SIZE)
            totalVisualFrames += written.toLong()
            lastPresentationTimeUs = endTimeUs

            val record = OfferRecord(
                startTimeUs = startTimeUs,
                endTimeUs = endTimeUs.coerceAtLeast(startTimeUs),
                startWriteIndex = startWriteIndex,
                endWriteIndex = writeIndex,
                visualFrameCount = written,
                visualSampleRate = visualSampleRate,
                startTotalFrame = startTotalFrame,
                endTotalFrame = totalVisualFrames
            )

            offerHistory.addLast(record)
            val pruneTime = record.endTimeUs - MAX_HISTORY_US
            while (offerHistory.size > 1 && offerHistory.first().endTimeUs < pruneTime) {
                offerHistory.removeFirst()
            }
        }
    }

    fun snapshot(windowSize: Int, positionUs: Long): StereoPcmSnapshot? {
        val outLeft = FloatArray(windowSize)
        val outRight = FloatArray(windowSize)
        val sr = snapshot(windowSize, positionUs, outLeft, outRight)
        return if (sr > 0) StereoPcmSnapshot(sr, outLeft, outRight) else null
    }

    fun snapshot(
        windowSize: Int,
        positionUs: Long,
        outLeft: FloatArray,
        outRight: FloatArray
    ): Int {
        if (windowSize <= 0 || outLeft.size < windowSize || outRight.size < windowSize) {
            return 0
        }

        synchronized(lock) {
            if (offerHistory.isEmpty() || framesWritten <= 0) {
                return 0
            }

            val targetTimeUs = mapPositionToPresentationTime(positionUs)
            val record = findBestRecord(targetTimeUs) ?: return 0
            val frameOffset = frameOffsetFor(record, targetTimeUs)
            val endIndex = positiveMod(record.startWriteIndex + frameOffset, BUFFER_SIZE)
            val availableAtTarget = min(
                min(frameOffset.toLong() + record.startTotalFrame, totalVisualFrames),
                BUFFER_SIZE.toLong()
            ).toInt()
            val availableFrames = min(windowSize, availableAtTarget)

            readWindowInto(endIndex, windowSize, availableFrames, outLeft, outRight)
            return record.visualSampleRate
        }
    }

    private fun findBestRecord(positionUs: Long): OfferRecord? {
        var bestRecord: OfferRecord? = null
        var minDiff = Long.MAX_VALUE

        for (i in offerHistory.indices.reversed()) {
            val record = offerHistory[i]

            if (positionUs >= record.startTimeUs && positionUs <= record.endTimeUs) {
                return record
            }

            val diff =
                if (positionUs < record.startTimeUs) {
                    record.startTimeUs - positionUs
                } else {
                    positionUs - record.endTimeUs
                }

            if (diff <= minDiff) {
                minDiff = diff
                bestRecord = record
            } else if (record.endTimeUs < positionUs - 1_000_000L) {
                break
            }
        }

        if (minDiff > 500_000L) {
            return null
        }

        return bestRecord
    }

    private fun mapPositionToPresentationTime(positionUs: Long): Long {
        val existingOffset = positionToPresentationOffsetUs
        if (existingOffset != null) {
            return positionUs + existingOffset
        }

        val firstRecord = offerHistory.firstOrNull() ?: return positionUs
        val offset =
            if (positionUs < firstRecord.startTimeUs - STARTUP_SYNC_TOLERANCE_US) {
                firstRecord.startTimeUs - positionUs
            } else {
                0L
            }

        positionToPresentationOffsetUs = offset
        return positionUs + offset
    }

    private fun frameOffsetFor(record: OfferRecord, positionUs: Long): Int {
        if (record.visualFrameCount <= 0) return 0

        val durationUs = record.endTimeUs - record.startTimeUs
        if (durationUs <= 0L) return record.visualFrameCount

        val clampedPosition = positionUs.coerceIn(record.startTimeUs, record.endTimeUs)
        val elapsedUs = clampedPosition - record.startTimeUs
        val offset = ((elapsedUs * record.visualFrameCount) / durationUs).toInt()

        return offset.coerceIn(1, record.visualFrameCount)
    }

    private fun readWindowInto(
        endIndex: Int,
        windowSize: Int,
        availableFrames: Int,
        outLeft: FloatArray,
        outRight: FloatArray
    ) {
        val readableFrames = availableFrames.coerceIn(0, windowSize)
        val leadingZeros = windowSize - readableFrames

        for (i in 0 until leadingZeros) {
            outLeft[i] = 0f
            outRight[i] = 0f
        }

        val start = positiveMod(endIndex - readableFrames, BUFFER_SIZE)
        for (i in 0 until readableFrames) {
            val idx = (start + i) % BUFFER_SIZE
            val outIdx = leadingZeros + i
            outLeft[outIdx] = left[idx]
            outRight[outIdx] = right[idx]
        }
    }

    private fun bytesPerSample(encoding: Int): Int =
        when {
            encoding == C.ENCODING_PCM_16BIT || encoding == 1 -> 2
            encoding == C.ENCODING_PCM_24BIT || encoding == 21 || encoding == 0x10000000 -> 3
            encoding == C.ENCODING_PCM_32BIT || encoding == 22 -> 4
            encoding == C.ENCODING_PCM_FLOAT || encoding == 4 || encoding == 5 -> 4
            else -> 0
        }

    private fun readSampleAt(
        buffer: ByteBuffer,
        offset: Int,
        encoding: Int,
        bytesPerSample: Int
    ): Float {
        if (offset < buffer.position() || offset + bytesPerSample > buffer.limit()) {
            return 0f
        }

        val sample =
            try {
                when {
                    encoding == C.ENCODING_PCM_16BIT || encoding == 1 ->
                        buffer.getShort(offset).toFloat() / 32768f

                    encoding == C.ENCODING_PCM_24BIT || encoding == 21 || encoding == 0x10000000 -> {
                        val b0 = buffer.get(offset).toInt() and 0xFF
                        val b1 = buffer.get(offset + 1).toInt() and 0xFF
                        val b2 = buffer.get(offset + 2).toInt()
                        ((b0 or (b1 shl 8) or (b2 shl 16)) shl 8).toFloat() / 2147483648f
                    }

                    encoding == C.ENCODING_PCM_32BIT || encoding == 22 ->
                        buffer.getInt(offset).toFloat() / 2147483648f

                    encoding == C.ENCODING_PCM_FLOAT || encoding == 4 || encoding == 5 ->
                        buffer.getFloat(offset)

                    else -> 0f
                }
            } catch (_: Exception) {
                0f
            }

        val absSample = abs(sample)
        dynamicFloatScale = max(absSample, dynamicFloatScale * 0.9997f).coerceAtLeast(0.01f)

        val scaled = sample / dynamicFloatScale
        return (scaled / (1f + abs(scaled))).coerceIn(-1f, 1f)
    }

    private fun readRawSample(
        buffer: ByteBuffer,
        offset: Int,
        encoding: Int,
        bytesPerSample: Int
    ): Float {
        if (offset < buffer.position() || offset + bytesPerSample > buffer.limit()) {
            return 0f
        }

        return try {
            when {
                encoding == C.ENCODING_PCM_16BIT || encoding == 1 ->
                    buffer.getShort(offset).toFloat() / 32768f

                encoding == C.ENCODING_PCM_24BIT || encoding == 21 || encoding == 0x10000000 -> {
                    val b0 = buffer.get(offset).toInt() and 0xFF
                    val b1 = buffer.get(offset + 1).toInt() and 0xFF
                    val b2 = buffer.get(offset + 2).toInt()
                    ((b0 or (b1 shl 8) or (b2 shl 16)) shl 8).toFloat() / 2147483648f
                }

                encoding == C.ENCODING_PCM_32BIT || encoding == 22 ->
                    buffer.getInt(offset).toFloat() / 2147483648f

                encoding == C.ENCODING_PCM_FLOAT || encoding == 4 || encoding == 5 ->
                    buffer.getFloat(offset)

                else -> 0f
            }
        } catch (_: Exception) {
            0f
        }
    }

    private fun positiveMod(value: Int, mod: Int): Int {
        val result = value % mod
        return if (result < 0) result + mod else result
    }
}
