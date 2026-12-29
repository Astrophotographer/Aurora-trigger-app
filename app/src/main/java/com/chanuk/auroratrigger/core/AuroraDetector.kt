package com.chanuk.auroratrigger.core

import kotlin.math.max
import kotlin.math.sqrt

/**
 * Per-frame statistics sampled from a YUV_420_888 camera frame inside the sky ROI.
 *
 * RGB values are reconstructed from Y, Cb, Cr (full-range BT.601 approximation) only to compare
 * channel dominance — absolute colour accuracy is not required for aurora detection.
 */
data class FrameStats(
    val width: Int,
    val height: Int,
    val meanY: Float,          // mean luma, 0..255
    val p95Y: Float,           // 95th percentile luma, 0..255
    val brightFraction: Float, // fraction of samples with Y >= 100
    val meanR: Float,
    val meanG: Float,
    val meanB: Float,
    val greenRatio: Float,     // meanG / (meanR + meanG + meanB), 0..1
    val greenIndex: Float,     // (G - (R+B)/2) / G : >0 means green dominates (O I 557.7 nm)
    val violetIndex: Float,    // ((R+B)/2 - G) / ((R+B)/2) : >0 means violet/magenta dominates
) {
    companion object {
        /**
         * Samples the Y/U/V planes of a YUV_420_888 frame (stride-aware, semi-planar or planar).
         * At most ~40,000 samples are taken, whatever the source resolution.
         */
        fun fromYuvPlanes(
            y: ByteArray,
            u: ByteArray,
            v: ByteArray,
            width: Int,
            height: Int,
            yRowStride: Int,
            uvRowStride: Int,
            uvPixelStride: Int,
            roiTopPct: Int,
            roiBottomPct: Int,
        ): FrameStats {
            val topPct = roiTopPct.coerceIn(0, 95)
            val bottomPct = roiBottomPct.coerceIn(topPct + 5, 100)
            val yStart = (height * topPct / 100).coerceIn(0, height - 1)
            val yEnd = (height * bottomPct / 100).coerceIn(yStart + 1, height)
            val roiH = yEnd - yStart
            val area = width.toLong() * roiH.toLong()
            val step = max(1, sqrt(area / 40000.0).toInt())
            val uvStep = uvPixelStride.coerceAtLeast(1)

            var sumY = 0.0
            var sumR = 0.0
            var sumG = 0.0
            var sumB = 0.0
            var n = 0
            var bright = 0
            val hist = IntArray(256)

            var yy = yStart
            while (yy < yEnd) {
                val yRow = yy * yRowStride
                val uvRow = (yy / 2) * uvRowStride
                var xx = 0
                while (xx < width) {
                    val yIdx = yRow + xx
                    if (yIdx < y.size) {
                        val yVal = y[yIdx].toInt() and 0xFF
                        val uvIdx = uvRow + (xx / 2) * uvStep
                        if (uvIdx < u.size && uvIdx < v.size) {
                            val cb = (u[uvIdx].toInt() and 0xFF) - 128
                            val cr = (v[uvIdx].toInt() and 0xFF) - 128
                            val r = (yVal + 1.402f * cr).coerceIn(0f, 255f)
                            val g = (yVal - 0.344136f * cb - 0.714136f * cr).coerceIn(0f, 255f)
                            val b = (yVal + 1.772f * cb).coerceIn(0f, 255f)
                            sumY += yVal
                            sumR += r
                            sumG += g
                            sumB += b
                            hist[yVal] += 1
                            if (yVal >= 100) bright += 1
                            n += 1
                        }
                    }
                    xx += step
                }
                yy += step
            }

            if (n == 0) {
                return FrameStats(width, height, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)
            }

            val meanY = (sumY / n).toFloat()
            val meanR = (sumR / n).toFloat()
            val meanG = (sumG / n).toFloat()
            val meanB = (sumB / n).toFloat()
            val totalRgb = max(1f, meanR + meanG + meanB)
            val greenRatio = meanG / totalRgb
            val rbMean = (meanR + meanB) / 2f
            val greenIndex = (meanG - rbMean) / max(meanG, 1f)
            val violetIndex = (rbMean - meanG) / max(rbMean, 1f)

            val target = n * 0.95
            var acc = 0
            var p95 = 0
            for (v in 0..255) {
                acc += hist[v]
                if (acc >= target) {
                    p95 = v
                    break
                }
            }

            return FrameStats(
                width = width,
                height = height,
                meanY = meanY,
                p95Y = p95.toFloat(),
                brightFraction = bright.toFloat() / n,
                meanR = meanR,
                meanG = meanG,
                meanB = meanB,
                greenRatio = greenRatio,
                greenIndex = greenIndex,
                violetIndex = violetIndex,
            )
        }
    }
}

/** Result of one detection frame, including the rolling-baseline comparison and the score parts. */
data class DetectionResult(
    val stats: FrameStats,
    val baselineY: Float,
    val baselineGreenIndex: Float,
    val baselineVioletIndex: Float,
    val glowExcess: Float,     // (meanY - baselineY) / 255
    val greenExcess: Float,    // greenIndex - baselineGreenIndex
    val violetExcess: Float,   // violetIndex - baselineVioletIndex
    val greenScore: Float,
    val glowScore: Float,
    val violetScore: Float,
    val score: Float,          // 0..100
    val threshold: Float,
    val isAurora: Boolean,
    val warmupFramesLeft: Int,
    val timeMs: Long,
)

/**
 * Aurora detection engine.
 *
 * Working principle (all on-device, no model):
 *  - A rolling baseline (exponential moving average) learns the "quiet sky" brightness and colour
 *    balance at the start and keeps following slow changes (moonrise, twilight, drifting cloud).
 *  - Green dominance rise over the baseline is weighted most (aurora green, O I 557.7 nm):
 *      greenScore = clamp(greenExcess * 220, 0..70)
 *  - Total sky-glow rise over the baseline adds up to 40:
 *      glowScore  = clamp(glowExcess * 400, 0..40)   where glowExcess = (meanY - baselineY) / 255
 *  - Optional violet/magenta rise (N2+ / red mixing) adds up to 30:
 *      violetScore = clamp(violetExcess * 140, 0..30)
 *  - score = clamp((greenScore + glowScore + violetScore) * sensitivity, 0..100)
 *  - The first WARMUP_FRAMES frames only build the baseline (never trigger), and while the score
 *    is above threshold the baseline adapts 15x slower so an aurora does not become the "normal sky".
 */
class AuroraDetector {

    private var baselineY = -1f
    private var baselineGreen = 0f
    private var baselineViolet = 0f
    private var frames = 0

    fun reset() {
        baselineY = -1f
        baselineGreen = 0f
        baselineViolet = 0f
        frames = 0
    }

    fun analyze(stats: FrameStats, settings: AppSettings, nowMs: Long = System.currentTimeMillis()): DetectionResult {
        val alpha = settings.baselineAlpha.coerceIn(0.005f, 0.5f)
        if (baselineY < 0f) {
            baselineY = stats.meanY
            baselineGreen = stats.greenIndex
            baselineViolet = stats.violetIndex
        }
        frames += 1
        val warmupLeft = (WARMUP_FRAMES - frames).coerceAtLeast(0)

        val glowExcess = (stats.meanY - baselineY) / 255f
        val greenExcess = stats.greenIndex - baselineGreen
        val violetExcess = stats.violetIndex - baselineViolet

        val greenScore = (greenExcess.coerceAtLeast(0f) * 220f).coerceAtMost(70f)
        val glowScore = (glowExcess.coerceAtLeast(0f) * 400f).coerceAtMost(40f)
        val violetScore = if (settings.useViolet) (violetExcess.coerceAtLeast(0f) * 140f).coerceAtMost(30f) else 0f
        val raw = (greenScore + glowScore + violetScore) * settings.sensitivity.coerceIn(0.25f, 4f)
        val score = raw.coerceIn(0f, 100f)

        val isAurora = warmupLeft == 0 && score >= settings.threshold

        // Rolling baseline follows slowly; while above threshold it adapts even more slowly.
        val adapt = if (score >= settings.threshold) alpha * 0.15f else alpha
        baselineY += adapt * (stats.meanY - baselineY)
        baselineGreen += adapt * (stats.greenIndex - baselineGreen)
        baselineViolet += adapt * (stats.violetIndex - baselineViolet)

        return DetectionResult(
            stats = stats,
            baselineY = baselineY,
            baselineGreenIndex = baselineGreen,
            baselineVioletIndex = baselineViolet,
            glowExcess = glowExcess,
            greenExcess = greenExcess,
            violetExcess = violetExcess,
            greenScore = greenScore,
            glowScore = glowScore,
            violetScore = violetScore,
            score = score,
            threshold = settings.threshold,
            isAurora = isAurora,
            warmupFramesLeft = warmupLeft,
            timeMs = nowMs,
        )
    }

    companion object {
        const val WARMUP_FRAMES = 4
    }
}
