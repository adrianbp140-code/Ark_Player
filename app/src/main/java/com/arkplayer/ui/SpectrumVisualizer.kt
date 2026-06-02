package com.arkplayer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import com.arkplayer.playback.SpectrumPcmTap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh

private const val SPECTRUM_BANDS = 600
private const val FFT_SIZE = 4096
private const val FRAME_DELAY_MS = 16L
private const val FRAME_INTERVAL_NANOS = FRAME_DELAY_MS * 1_000_000L
private const val VISUAL_SYNC_OFFSET_US = 40_000L
private const val SILENCE_THRESHOLD = 0.0005f
private const val BASS_SMOOTH_START = 0.74f
private const val BASS_SMOOTH_AMOUNT = 0.65f
private const val BASS_SMOOTH_PASSES = 2
private const val OUTER_TIP_TAPER_BANDS = 22
private const val OUTER_TIP_MIN_SCALE = 0.08f
private const val EXTREME_TREBLE_BOOST_START_HZ = 10000.0
private const val EXTREME_TREBLE_BOOST_MAX = 3.2f

private val SPECTRUM_GRADIENT = listOf(
    Color(0xFFFF0000),
    Color(0xFFFFFF00),
    Color(0xFF00FF00),
    Color(0xFF00FFFF),
    Color(0xFF0000FF),
    Color(0xFFFF00FF)
)

data class SpectrumBands(
    val left: FloatArray,
    val right: FloatArray
) {
    companion object {
        fun empty() = SpectrumBands(FloatArray(SPECTRUM_BANDS), FloatArray(SPECTRUM_BANDS))
    }
}

@Composable
fun SpectrumVisualizerPanel(
    mode: SpectrumVisualizationMode,
    isPlaying: Boolean,
    positionUs: () -> Long,
    modifier: Modifier = Modifier,
    isBluetooth: Boolean = false
) {
    var bands by remember { mutableStateOf(SpectrumBands.empty()) }
    val analyzer = remember { SpectrumBandAnalyzer() }

    val pathLeftFill = remember { Path() }
    val pathRightFill = remember { Path() }
    val pathLeftTop = remember { Path() }
    val pathLeftBottom = remember { Path() }
    val pathRightTop = remember { Path() }
    val pathRightBottom = remember { Path() }
    val xPoints = remember { FloatArray(SPECTRUM_BANDS) }
    val yDistances = remember { FloatArray(SPECTRUM_BANDS) }
    val yScratch = remember { FloatArray(SPECTRUM_BANDS) }

    LaunchedEffect(mode, isPlaying, isBluetooth) {
        if (mode == SpectrumVisualizationMode.Cover) {
            bands = analyzer.silenceBands()
            return@LaunchedEffect
        }

        if (!isPlaying) {
            while (isActive) {
                bands = analyzer.decayToSilence()

                if (analyzer.isSilent()) {
                    break
                }

                withFrameNanos { }
            }
            return@LaunchedEffect
        }

        var lastFrameTime = 0L
        while (isActive) {
            val frameTime = withFrameNanos { it }
            if (lastFrameTime != 0L && frameTime - lastFrameTime < FRAME_INTERVAL_NANOS) {
                continue
            }
            lastFrameTime = frameTime

            val latencyMs = SpectrumPcmTap.getAudioTrackLatencyMs()
            val additionalLatencyMs = if (isBluetooth) {
                val baseLatencyMs = 40
                if (latencyMs > baseLatencyMs) {
                    latencyMs - baseLatencyMs
                } else {
                    160
                }
            } else {
                latencyMs
            }

            val currentPosUs = positionUs() + VISUAL_SYNC_OFFSET_US - (additionalLatencyMs * 1000L)
            val newBands = withContext(Dispatchers.Default) {
                analyzer.analyze(currentPosUs)
            }
            bands = newBands
        }
    }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        if (mode != SpectrumVisualizationMode.Cover) {
            drawHorizontalSpectrum(
                bands,
                blackWaveFill = mode == SpectrumVisualizationMode.HorizontalOutline,
                pathLeftFill,
                pathRightFill,
                pathLeftTop,
                pathLeftBottom,
                pathRightTop,
                pathRightBottom,
                xPoints,
                yDistances,
                yScratch
            )
        }
    }
}

private class SpectrumBandAnalyzer {
    private val lastLeftBands = FloatArray(SPECTRUM_BANDS)
    private val lastRightBands = FloatArray(SPECTRUM_BANDS)
    private var maxPeakObserved = 0.5f

    private val sampleLeft = FloatArray(FFT_SIZE)
    private val sampleRight = FloatArray(FFT_SIZE)
    private val rawLeftBands = FloatArray(SPECTRUM_BANDS)
    private val rawRightBands = FloatArray(SPECTRUM_BANDS)
    private val real = FloatArray(FFT_SIZE)
    private val imag = FloatArray(FFT_SIZE)
    private val magnitudes = FloatArray(FFT_SIZE / 2)
    private val outputLeftA = FloatArray(SPECTRUM_BANDS)
    private val outputRightA = FloatArray(SPECTRUM_BANDS)
    private val outputLeftB = FloatArray(SPECTRUM_BANDS)
    private val outputRightB = FloatArray(SPECTRUM_BANDS)
    private var useFirstOutput = true

    private var cachedSampleRate = -1
    private val cachedBinIndices = IntArray(SPECTRUM_BANDS)
    private val cachedFractions = FloatArray(SPECTRUM_BANDS)
    private val cachedWeights = FloatArray(SPECTRUM_BANDS)
    private val cachedGains = FloatArray(SPECTRUM_BANDS)

    fun analyze(positionUs: Long): SpectrumBands {
        val sampleRate = SpectrumPcmTap.snapshot(FFT_SIZE, positionUs, sampleLeft, sampleRight)
        if (sampleRate <= 0) {
            return decayToSilence()
        }

        analyzeChannel(sampleLeft, sampleRate, rawLeftBands)
        analyzeChannel(sampleRight, sampleRate, rawRightBands)

        for (i in 0 until SPECTRUM_BANDS) {
            val leftClean =
                if (rawLeftBands[i].isNaN() || rawLeftBands[i].isInfinite()) 0f else rawLeftBands[i]
            val rightClean =
                if (rawRightBands[i].isNaN() || rawRightBands[i].isInfinite()) 0f else rawRightBands[i]

            lastLeftBands[i] = smoothValue(lastLeftBands[i], leftClean)
            lastRightBands[i] = smoothValue(lastRightBands[i], rightClean)
        }

        return publishBands()
    }

    fun decayToSilence(): SpectrumBands {
        for (i in 0 until SPECTRUM_BANDS) {
            lastLeftBands[i] *= 0.82f
            lastRightBands[i] *= 0.82f
        }
        maxPeakObserved = max(0.5f, maxPeakObserved * 0.92f)
        return publishBands()
    }

    fun isSilent(): Boolean {
        for (i in 0 until SPECTRUM_BANDS) {
            if (lastLeftBands[i] > SILENCE_THRESHOLD || lastRightBands[i] > SILENCE_THRESHOLD) {
                return false
            }
        }
        return true
    }

    fun silenceBands(): SpectrumBands {
        lastLeftBands.fill(0f)
        lastRightBands.fill(0f)
        rawLeftBands.fill(0f)
        rawRightBands.fill(0f)
        outputLeftA.fill(0f)
        outputRightA.fill(0f)
        outputLeftB.fill(0f)
        outputRightB.fill(0f)
        maxPeakObserved = 0.5f
        return publishBands()
    }

    private fun publishBands(): SpectrumBands {
        val outLeft = if (useFirstOutput) outputLeftA else outputLeftB
        val outRight = if (useFirstOutput) outputRightA else outputRightB
        useFirstOutput = !useFirstOutput

        for (i in 0 until SPECTRUM_BANDS) {
            outLeft[i] = lastLeftBands[i]
            outRight[i] = lastRightBands[i]
        }

        return SpectrumBands(outLeft, outRight)
    }

    private fun analyzeChannel(samples: FloatArray, sampleRate: Int, outBands: FloatArray) {
        if (samples.isEmpty() || sampleRate <= 0) {
            outBands.fill(0f)
            return
        }

        val decimationFactor =
            if (sampleRate > 48000) ((sampleRate + 47999) / 48000).coerceAtLeast(1) else 1
        val virtualSampleRate = (sampleRate / decimationFactor).coerceAtLeast(1)

        real.fill(0f)
        imag.fill(0f)

        val requiredSamples = FFT_SIZE * decimationFactor
        val sourceOffset = max(0, samples.size - requiredSamples)
        val availableForDecimation = (samples.size - sourceOffset) / decimationFactor
        val copyCount = min(FFT_SIZE, availableForDecimation)

        for (i in 0 until copyCount) {
            val srcIdx = sourceOffset + (i * decimationFactor)
            if (srcIdx >= samples.size) break

            val windowProgress =
                if (copyCount < FFT_SIZE / 2) {
                    0.8f
                } else {
                    0.5f - 0.5f * cos((2.0 * PI * i.toDouble()) / (FFT_SIZE - 1).toDouble()).toFloat()
                }

            real[i] = samples[srcIdx] * windowProgress
        }

        fft(real, imag)

        magnitudes[0] = 0f
        for (i in 1 until magnitudes.size) {
            val mag = hypot(real[i], imag[i])
            magnitudes[i] = mag
        }

        mapToLinearBands(magnitudes, virtualSampleRate, outBands)
    }

    private fun mapToLinearBands(
        magnitudes: FloatArray,
        sampleRate: Int,
        outBands: FloatArray
    ) {
        if (sampleRate != cachedSampleRate) {
            precomputeMapping(sampleRate, magnitudes.size)
        }

        val normalization = FFT_SIZE / 4.0f

        for (i in 0 until SPECTRUM_BANDS) {
            val binIndex = cachedBinIndices[i]
            val fract = cachedFractions[i]
            val weight = cachedWeights[i]
            val globalGain = cachedGains[i]

            val mag = magnitudes[binIndex] * (1f - fract) + magnitudes[binIndex + 1] * fract
            val rawMagNormalized = mag / normalization
            val currentLevel = tanh((rawMagNormalized * weight * globalGain).toDouble()).toFloat()

            outBands[i] = currentLevel.coerceIn(0f, 1f)
        }
    }

    private fun precomputeMapping(sampleRate: Int, usableBins: Int) {
        cachedSampleRate = sampleRate
        for (i in 0 until SPECTRUM_BANDS) {
            val progress = i.toFloat() / SPECTRUM_BANDS
            val freq = 20.0 * (20000.0 / 20.0).pow(progress.toDouble())
            val binPos = freq * FFT_SIZE / sampleRate.toDouble()

            val binIndex = binPos.toInt().coerceIn(1, usableBins - 2)
            cachedBinIndices[i] = binIndex
            cachedFractions[i] = (binPos - binIndex).toFloat().coerceIn(0f, 1f)

            cachedWeights[i] = 1.0f

            val freqLog = log10(freq.coerceIn(20.0, 20000.0))
            val tiltProgress = (freqLog - log10(20.0)) / (log10(20000.0) - log10(20.0))
            val tilt = tiltProgress.toFloat().coerceIn(0f, 1f)
            val extremeTrebleBoost =
                if (freq > EXTREME_TREBLE_BOOST_START_HZ) {
                    val extremeProgress =
                        ((freq - EXTREME_TREBLE_BOOST_START_HZ) /
                            (20000.0 - EXTREME_TREBLE_BOOST_START_HZ))
                            .coerceIn(0.0, 1.0)
                            .toFloat()
                    1.0f + (extremeProgress * (EXTREME_TREBLE_BOOST_MAX - 1.0f))
                } else {
                    1.0f
                }
            cachedGains[i] = (0.85f + (tilt.pow(1.15f) * 6.2f)) * extremeTrebleBoost
        }
    }

    private fun fft(real: FloatArray, imag: FloatArray) {
        val n = real.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit

            if (i < j) {
                val tempReal = real[i]
                real[i] = real[j]
                real[j] = tempReal

                val tempImag = imag[i]
                imag[i] = imag[j]
                imag[j] = tempImag
            }
        }

        var length = 2
        while (length <= n) {
            val angle = -2.0 * PI / length
            val wLengthReal = cos(angle).toFloat()
            val wLengthImag = sin(angle).toFloat()

            var i = 0
            while (i < n) {
                var wReal = 1f
                var wImag = 0f
                val halfLength = length / 2

                for (k in 0 until halfLength) {
                    val evenIndex = i + k
                    val oddIndex = evenIndex + halfLength
                    val oddReal = real[oddIndex] * wReal - imag[oddIndex] * wImag
                    val oddImag = real[oddIndex] * wImag + imag[oddIndex] * wReal

                    real[oddIndex] = real[evenIndex] - oddReal
                    imag[oddIndex] = imag[evenIndex] - oddImag
                    real[evenIndex] += oddReal
                    imag[evenIndex] += oddImag

                    val nextReal = wReal * wLengthReal - wImag * wLengthImag
                    wImag = wReal * wLengthImag + wImag * wLengthReal
                    wReal = nextReal
                }

                i += length
            }

            length = length shl 1
        }
    }

    private fun smoothValue(current: Float, target: Float): Float {
        maxPeakObserved = max(maxPeakObserved * 0.92f, target)
        val agcFactor = if (maxPeakObserved > 0.8f) 0.8f / maxPeakObserved else 1.0f
        val adjustedTarget = (target * agcFactor).coerceIn(0f, 1f)
        val amount = 0.40f
        return current + (adjustedTarget - current) * amount
    }
}

private fun spectrumColor(frequencyPosition: Float): Color {
    val pos = frequencyPosition.coerceIn(0f, 1f)
    val segments = SPECTRUM_GRADIENT.size - 1
    val scaledPos = pos * segments
    val idx = scaledPos.toInt().coerceIn(0, segments - 1)
    val frac = scaledPos - idx

    val c1 = SPECTRUM_GRADIENT[idx]
    val c2 = SPECTRUM_GRADIENT[idx + 1]

    return Color(
        red = c1.red + (c2.red - c1.red) * frac,
        green = c1.green + (c2.green - c1.green) * frac,
        blue = c1.blue + (c2.blue - c1.blue) * frac,
        alpha = 1f
    )
}

private fun DrawScope.drawHorizontalSpectrum(
    bands: SpectrumBands,
    blackWaveFill: Boolean,
    pathLeftFill: Path,
    pathRightFill: Path,
    pathLeftTop: Path,
    pathLeftBottom: Path,
    pathRightTop: Path,
    pathRightBottom: Path,
    xPoints: FloatArray,
    yDistances: FloatArray,
    yScratch: FloatArray
) {
    val centerY = size.height / 2f
    val centerX = size.width / 2f
    val halfWidth = size.width * 0.48f
    val maxAmplitude = size.height * 0.25f

    drawHorizontalChannel(
        bands.left,
        centerX,
        centerY,
        halfWidth,
        maxAmplitude,
        -1f,
        blackWaveFill,
        pathLeftFill,
        pathLeftTop,
        pathLeftBottom,
        xPoints,
        yDistances,
        yScratch
    )
    drawHorizontalChannel(
        bands.right,
        centerX,
        centerY,
        halfWidth,
        maxAmplitude,
        1f,
        blackWaveFill,
        pathRightFill,
        pathRightTop,
        pathRightBottom,
        xPoints,
        yDistances,
        yScratch
    )
}

private fun DrawScope.drawHorizontalChannel(
    channelBands: FloatArray,
    centerX: Float,
    centerY: Float,
    halfWidth: Float,
    maxAmplitude: Float,
    direction: Float,
    blackWaveFill: Boolean,
    fillPath: Path,
    topPath: Path,
    bottomPath: Path,
    xPoints: FloatArray,
    yDistances: FloatArray,
    yScratch: FloatArray
) {
    val n = channelBands.size
    if (n < 2) return

    for (i in 0 until n) {
        val t = i.toFloat() / (n - 1)
        xPoints[i] = centerX + direction * t * halfWidth
        yDistances[i] = channelBands[n - 1 - i] * maxAmplitude
    }

    smoothBassDistances(yDistances, yScratch, n)
    taperOuterTip(yDistances, n)

    fillPath.reset()
    buildTopPath(fillPath, xPoints, yDistances, centerY, n)
    buildBottomPath(fillPath, xPoints, yDistances, centerY, n, moveToStart = false)
    fillPath.close()

    topPath.reset()
    buildTopPath(topPath, xPoints, yDistances, centerY, n)

    bottomPath.reset()
    buildBottomPath(bottomPath, xPoints, yDistances, centerY, n, moveToStart = true)

    val gradient = Brush.horizontalGradient(
        colors = SPECTRUM_GRADIENT.reversed(),
        startX = centerX,
        endX = centerX + direction * halfWidth
    )

    if (blackWaveFill) {
        drawPath(
            path = fillPath,
            color = Color.Black,
            style = Fill,
            alpha = 1f
        )
    } else {
        drawPath(
            path = fillPath,
            brush = gradient,
            style = Fill,
            alpha = 0.7f
        )
    }

    drawPath(
        path = topPath,
        brush = gradient,
        style = Stroke(width = 8f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        alpha = 0.16f,
        blendMode = BlendMode.Plus
    )

    drawPath(
        path = bottomPath,
        brush = gradient,
        style = Stroke(width = 8f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        alpha = 0.16f,
        blendMode = BlendMode.Plus
    )

    drawPath(
        path = topPath,
        brush = gradient,
        style = Stroke(width = 1.2f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        alpha = 0.9f
    )

    drawPath(
        path = bottomPath,
        brush = gradient,
        style = Stroke(width = 1.2f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        alpha = 0.9f
    )
}

private fun buildTopPath(
    path: Path,
    xPoints: FloatArray,
    yDistances: FloatArray,
    centerY: Float,
    count: Int
) {
    path.moveTo(xPoints[0], centerY - yDistances[0])
    for (i in 1 until count - 1) {
        val midX = (xPoints[i] + xPoints[i + 1]) * 0.5f
        val midY = centerY - ((yDistances[i] + yDistances[i + 1]) * 0.5f)
        path.quadraticBezierTo(xPoints[i], centerY - yDistances[i], midX, midY)
    }
    path.lineTo(xPoints[count - 1], centerY - yDistances[count - 1])
}

private fun buildBottomPath(
    path: Path,
    xPoints: FloatArray,
    yDistances: FloatArray,
    centerY: Float,
    count: Int,
    moveToStart: Boolean
) {
    if (moveToStart) {
        path.moveTo(xPoints[count - 1], centerY + yDistances[count - 1])
    } else {
        path.lineTo(xPoints[count - 1], centerY + yDistances[count - 1])
    }
    for (i in count - 2 downTo 1) {
        val midX = (xPoints[i] + xPoints[i - 1]) * 0.5f
        val midY = centerY + ((yDistances[i] + yDistances[i - 1]) * 0.5f)
        path.quadraticBezierTo(xPoints[i], centerY + yDistances[i], midX, midY)
    }
    path.lineTo(xPoints[0], centerY + yDistances[0])
}

private fun smoothBassDistances(
    yDistances: FloatArray,
    yScratch: FloatArray,
    count: Int
) {
    if (count < 3) return

    repeat(BASS_SMOOTH_PASSES) {
        yScratch[0] = yDistances[0]
        yScratch[count - 1] =
            yDistances[count - 1] + ((yDistances[count - 2] - yDistances[count - 1]) * 0.25f)

        for (i in 1 until count - 1) {
            val t = i.toFloat() / (count - 1)
            val amount = (((t - BASS_SMOOTH_START) / (1f - BASS_SMOOTH_START))
                .coerceIn(0f, 1f)) * BASS_SMOOTH_AMOUNT
            val smoothed = (yDistances[i - 1] * 0.25f) +
                (yDistances[i] * 0.5f) +
                (yDistances[i + 1] * 0.25f)
            yScratch[i] = yDistances[i] + ((smoothed - yDistances[i]) * amount)
        }

        for (i in 0 until count) {
            yDistances[i] = yScratch[i]
        }
    }
}

private fun taperOuterTip(yDistances: FloatArray, count: Int) {
    val taperCount = min(OUTER_TIP_TAPER_BANDS, count)
    if (taperCount < 2) return

    for (offset in 0 until taperCount) {
        val i = count - 1 - offset
        val progress = offset.toFloat() / (taperCount - 1)
        val scale = OUTER_TIP_MIN_SCALE + ((1f - OUTER_TIP_MIN_SCALE) * progress)
        yDistances[i] *= scale
    }
}
