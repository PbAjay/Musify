package com.ajayrajesh.musify.ui.theme

import android.graphics.Bitmap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Clean-room Perceptual OKLCH Cover-Art Theme Engine for Musify v1.6.0 ("Obsidian Glass 2.0").
 *
 * - Converts cover pixels into perceptual OKLCH `(L, C, H)` rather than HSV so yellow, cyan,
 *   red, and violet covers produce consistent perceived luminance and contrast.
 * - Uses a 2-pass circular hue histogram (strict vivid pass + relaxed fallback for dark,
 *   muted, or monochrome covers) and selects a secondary hue separated by a controlled arc.
 * - Binary-searches sRGB gamut chroma ceilings and applies **floor truncation** so emitted
 *   colors never escape sRGB gamut after rounding.
 * - Core pixel-array pipeline is 100% pure Kotlin and JVM-testable; [extractFromBitmap]
 *   provides the Android Bitmap entry point.
 */
data class OklchColor(
    val l: Double,
    val c: Double,
    val h: Double
)

data class OklchCoverSeed(
    val primaryArgb: Int,
    val secondaryArgb: Int,
    val deepArgb: Int,
    val surfaceDarkArgb: Int,
    val surfaceElevatedDarkArgb: Int,
    val surfaceLightArgb: Int,
    val huePrimaryDeg: Double,
    val hueSecondaryDeg: Double,
    val sourceChroma: Double,
    val isMonochromeFallback: Boolean
)

object OklchThemeEngine {
    private const val HUE_BUCKETS = 36
    private const val ARC_MIN_DEG = 32.0
    private const val ARC_MAX_DEG = 155.0
    private const val DEFAULT_ANALOGOUS_SPREAD_DEG = 36.0
    private const val FALLBACK_HUE_DEG = 268.0
    private const val GAMUT_EPS = 1e-4

    fun defaultObsidianSeed(): OklchCoverSeed = buildSeedFromAnalysis(
        huePrimary = FALLBACK_HUE_DEG,
        hueSecondary = (FALLBACK_HUE_DEG + DEFAULT_ANALOGOUS_SPREAD_DEG) % 360.0,
        meanChroma = 0.085,
        isMonochrome = true
    )

    /** Android entry point: samples a decoded cover [Bitmap] on an even grid (~28x28). */
    fun extractFromBitmap(bitmap: Bitmap): OklchCoverSeed {
        if (bitmap.isRecycled) return defaultObsidianSeed()
        val softBitmap = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
            bitmap.config == Bitmap.Config.HARDWARE
        ) {
            bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return defaultObsidianSeed()
        } else {
            bitmap
        }
        val ownsCopy = softBitmap !== bitmap
        return try {
            val w = softBitmap.width
            val h = softBitmap.height
            if (w <= 0 || h <= 0) return defaultObsidianSeed()
            val stepX = (w / 28).coerceAtLeast(1)
            val stepY = (h / 28).coerceAtLeast(1)
            val cols = (w + stepX - 1) / stepX
            val rows = (h + stepY - 1) / stepY
            val samples = IntArray(cols * rows)
            var count = 0
            var y = 0
            while (y < h) {
                var x = 0
                while (x < w) {
                    samples[count++] = softBitmap.getPixel(x, y)
                    x += stepX
                }
                y += stepY
            }
            extractFromArgbPixels(if (count == samples.size) samples else samples.copyOf(count))
        } finally {
            if (ownsCopy && !softBitmap.isRecycled) softBitmap.recycle()
        }
    }

    /** Pure-Kotlin entry point usable from JVM unit tests and off-UI threads. */
    fun extractFromArgbPixels(argbPixels: IntArray): OklchCoverSeed {
        if (argbPixels.isEmpty()) return defaultObsidianSeed()

        // Pass 1: strict vivid pass (excludes washed-out highlights, deep shadows, gray noise).
        val strict = buildHistogram(argbPixels, minChroma = 0.042, minL = 0.24, maxL = 0.90)
        if (strict != null) {
            return seedFromHistogram(strict, isMonochrome = false)
        }

        // Pass 2: relaxed pass for dark, moody, or pastel covers.
        val relaxed = buildHistogram(argbPixels, minChroma = 0.015, minL = 0.12, maxL = 0.96)
        if (relaxed != null) {
            return seedFromHistogram(relaxed, isMonochrome = false)
        }

        // Pass 3: genuine monochrome / B&W cover -> subtly tint obsidian with average tone.
        var sumR = 0.0
        var sumG = 0.0
        var sumB = 0.0
        var count = 0
        for (px in argbPixels) {
            val a = (px ushr 24) and 0xFF
            if (a < 180) continue
            sumR += (px ushr 16) and 0xFF
            sumG += (px ushr 8) and 0xFF
            sumB += px and 0xFF
            count++
        }
        if (count == 0) return defaultObsidianSeed()
        val avg = rgbToOklch(sumR / count, sumG / count, sumB / count)
        val hue = if (avg.c > 0.008 && avg.h.isFinite()) avg.h else FALLBACK_HUE_DEG
        return buildSeedFromAnalysis(
            huePrimary = hue,
            hueSecondary = (hue + 28.0) % 360.0,
            meanChroma = avg.c.coerceIn(0.01, 0.04),
            isMonochrome = true
        )
    }

    private class HueHistogram {
        val weight = DoubleArray(HUE_BUCKETS)
        val chromaSum = DoubleArray(HUE_BUCKETS)
        val sinSum = DoubleArray(HUE_BUCKETS)
        val cosSum = DoubleArray(HUE_BUCKETS)
        val count = IntArray(HUE_BUCKETS)

        fun meanHue(bucket: Int): Double {
            val w = weight[bucket]
            if (w <= 1e-9) return bucket * (360.0 / HUE_BUCKETS)
            val rad = atan2(sinSum[bucket], cosSum[bucket])
            return ((rad * 180.0 / PI) + 360.0) % 360.0
        }
    }

    private fun buildHistogram(
        argbPixels: IntArray,
        minChroma: Double,
        minL: Double,
        maxL: Double
    ): HueHistogram? {
        val hist = HueHistogram()
        var accepted = 0
        for (px in argbPixels) {
            val a = (px ushr 24) and 0xFF
            if (a < 180) continue
            val r = ((px ushr 16) and 0xFF).toDouble()
            val g = ((px ushr 8) and 0xFF).toDouble()
            val b = (px and 0xFF).toDouble()
            val lch = rgbToOklch(r, g, b)
            if (lch.c < minChroma || lch.l < minL || lch.l > maxL) continue

            val bucket = (((lch.h % 360.0) + 360.0) % 360.0 / (360.0 / HUE_BUCKETS))
                .toInt()
                .coerceIn(0, HUE_BUCKETS - 1)
            val midLBonus = (1.0 - abs(lch.l - 0.60) * 0.85).coerceIn(0.25, 1.0)
            val w = (lch.c * lch.c * 6.0 + lch.c) * midLBonus
            val rad = lch.h * (PI / 180.0)

            hist.weight[bucket] += w
            hist.chromaSum[bucket] += lch.c * w
            hist.sinSum[bucket] += sin(rad) * w
            hist.cosSum[bucket] += cos(rad) * w
            hist.count[bucket]++
            accepted++
        }
        return if (accepted >= 3) hist else null
    }

    private fun seedFromHistogram(hist: HueHistogram, isMonochrome: Boolean): OklchCoverSeed {
        var best = 0
        for (i in 1 until HUE_BUCKETS) {
            if (hist.weight[i] > hist.weight[best]) best = i
        }
        val h1 = hist.meanHue(best)
        val meanC = if (hist.weight[best] > 1e-9) hist.chromaSum[best] / hist.weight[best] else 0.08

        var second = -1
        for (i in 0 until HUE_BUCKETS) {
            if (i == best || hist.weight[i] <= 0.0) continue
            val arc = circularHueDistanceDeg(hist.meanHue(i), h1)
            if (arc < ARC_MIN_DEG || arc > ARC_MAX_DEG) continue
            if (second < 0 || hist.weight[i] > hist.weight[second]) {
                second = i
            }
        }
        val h2 = if (second >= 0 && hist.weight[second] >= hist.weight[best] * 0.16) {
            hist.meanHue(second)
        } else {
            (h1 + DEFAULT_ANALOGOUS_SPREAD_DEG) % 360.0
        }
        return buildSeedFromAnalysis(h1, h2, meanC, isMonochrome)
    }

    private fun buildSeedFromAnalysis(
        huePrimary: Double,
        hueSecondary: Double,
        meanChroma: Double,
        isMonochrome: Boolean
    ): OklchCoverSeed {
        val h1 = roundTo(normalizeHue(huePrimary), 1)
        val h2 = roundTo(normalizeHue(hueSecondary), 1)
        val hDeep = roundTo(normalizeHue(h1 - 14.0), 1)

        // Preserve relative vividness between muted and saturated covers instead of saturating everything.
        val vividT = ((meanChroma.coerceIn(0.03, 0.22) - 0.03) / (0.22 - 0.03)).coerceIn(0.0, 1.0)
        val targetC1 = if (isMonochrome) 0.055 else (0.105 + vividT * 0.095)
        val targetC2 = if (isMonochrome) 0.045 else (targetC1 * 0.88).coerceIn(0.08, 0.185)
        val targetCDeep = if (isMonochrome) 0.04 else (targetC1 * 0.72).coerceIn(0.06, 0.14)

        val lPrimary = 0.72
        val lSecondary = 0.68
        val lDeep = 0.40
        val lSurfaceDark = 0.135
        val lSurfaceElev = 0.185
        val lSurfaceLight = 0.965

        val cPrimary = floorTo(clampChromaToGamut(lPrimary, targetC1, h1), 4)
        val cSecondary = floorTo(clampChromaToGamut(lSecondary, targetC2, h2), 4)
        val cDeep = floorTo(clampChromaToGamut(lDeep, targetCDeep, hDeep), 4)
        val cSurfDark = floorTo(clampChromaToGamut(lSurfaceDark, if (isMonochrome) 0.012 else 0.026, h1), 4)
        val cSurfElev = floorTo(clampChromaToGamut(lSurfaceElev, if (isMonochrome) 0.015 else 0.032, h1), 4)
        val cSurfLight = floorTo(clampChromaToGamut(lSurfaceLight, if (isMonochrome) 0.008 else 0.016, h1), 4)

        return OklchCoverSeed(
            primaryArgb = oklchToArgb(lPrimary, cPrimary, h1),
            secondaryArgb = oklchToArgb(lSecondary, cSecondary, h2),
            deepArgb = oklchToArgb(lDeep, cDeep, hDeep),
            surfaceDarkArgb = oklchToArgb(lSurfaceDark, cSurfDark, h1),
            surfaceElevatedDarkArgb = oklchToArgb(lSurfaceElev, cSurfElev, h1),
            surfaceLightArgb = oklchToArgb(lSurfaceLight, cSurfLight, h1),
            huePrimaryDeg = h1,
            hueSecondaryDeg = h2,
            sourceChroma = roundTo(meanChroma, 4),
            isMonochromeFallback = isMonochrome
        )
    }

    /** Converts sRGB `[0..255]` channels into perceptual OKLCH `(L in 0..1, C >= 0, H in 0..360)`. */
    fun rgbToOklch(r8: Double, g8: Double, b8: Double): OklchColor {
        val lr = srgbToLinear((r8 / 255.0).coerceIn(0.0, 1.0))
        val lg = srgbToLinear((g8 / 255.0).coerceIn(0.0, 1.0))
        val lb = srgbToLinear((b8 / 255.0).coerceIn(0.0, 1.0))

        val lCone = cbrt(0.4122214708 * lr + 0.5363325363 * lg + 0.0514459929 * lb)
        val mCone = cbrt(0.2119034982 * lr + 0.6806995451 * lg + 0.1073969566 * lb)
        val sCone = cbrt(0.0883024619 * lr + 0.2817188376 * lg + 0.6299787005 * lb)

        val l = 0.2104542553 * lCone + 0.7936177850 * mCone - 0.0040720468 * sCone
        val a = 1.9779984951 * lCone - 2.4285922050 * mCone + 0.4505937099 * sCone
        val b = 0.0259040371 * lCone + 0.7827717662 * mCone - 0.8086757660 * sCone

        val c = sqrt(a * a + b * b)
        val h = ((atan2(b, a) * 180.0 / PI) + 360.0) % 360.0
        return OklchColor(l.coerceIn(0.0, 1.0), c.coerceAtLeast(0.0), h)
    }

    /** Converts OKLCH to packed opaque `0xFFRRGGBB` ARGB after clamping cleanly inside sRGB gamut. */
    fun oklchToArgb(l: Double, c: Double, hDeg: Double): Int {
        if (!l.isFinite() || !c.isFinite() || !hDeg.isFinite()) return defaultObsidianSeed().primaryArgb
        val safeL = l.coerceIn(0.0, 1.0)
        val safeC = floorTo(clampChromaToGamut(safeL, c.coerceAtLeast(0.0), hDeg), 4)
        val (lr, lg, lb) = oklchToLinearRgb(safeL, safeC, hDeg)
        val r = (linearToSrgb(lr.coerceIn(0.0, 1.0)) * 255.0 + 0.5).toInt().coerceIn(0, 255)
        val g = (linearToSrgb(lg.coerceIn(0.0, 1.0)) * 255.0 + 0.5).toInt().coerceIn(0, 255)
        val b = (linearToSrgb(lb.coerceIn(0.0, 1.0)) * 255.0 + 0.5).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    /** Returns `true` if `(l, c, hDeg)` sits inside the valid `[0, 1]` linear sRGB cube. */
    fun isInSrgbGamut(l: Double, c: Double, hDeg: Double): Boolean {
        val (lr, lg, lb) = oklchToLinearRgb(l, c, hDeg)
        return lr >= -GAMUT_EPS && lr <= 1.0 + GAMUT_EPS &&
            lg >= -GAMUT_EPS && lg <= 1.0 + GAMUT_EPS &&
            lb >= -GAMUT_EPS && lb <= 1.0 + GAMUT_EPS
    }

    /** Binary-searches the maximum sRGB-valid chroma for `(l, hDeg)` and clamps `desiredC`. */
    fun clampChromaToGamut(l: Double, desiredC: Double, hDeg: Double): Double {
        if (desiredC <= 0.0) return 0.0
        if (isInSrgbGamut(l, desiredC, hDeg)) return desiredC
        var lo = 0.0
        var hi = desiredC
        repeat(22) {
            val mid = (lo + hi) * 0.5
            if (isInSrgbGamut(l, mid, hDeg)) lo = mid else hi = mid
        }
        return lo
    }

    /** WCAG 2.1 contrast ratio (`1.0` to `21.0`) between two packed ARGB colors. */
    fun contrastRatio(argbA: Int, argbB: Int): Double {
        val la = relativeLuminance(argbA)
        val lb = relativeLuminance(argbB)
        val lighter = max(la, lb)
        val darker = min(la, lb)
        return (lighter + 0.05) / (darker + 0.05)
    }

    fun relativeLuminance(argb: Int): Double {
        val r = srgbToLinear(((argb ushr 16) and 0xFF) / 255.0)
        val g = srgbToLinear(((argb ushr 8) and 0xFF) / 255.0)
        val b = srgbToLinear((argb and 0xFF) / 255.0)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    private fun oklchToLinearRgb(l: Double, c: Double, hDeg: Double): Triple<Double, Double, Double> {
        val rad = hDeg * (PI / 180.0)
        val a = c * cos(rad)
        val b = c * sin(rad)

        val lPrime = l + 0.3963377774 * a + 0.2158037573 * b
        val mPrime = l - 0.1055613458 * a - 0.0638541728 * b
        val sPrime = l - 0.0894841775 * a - 1.2914855480 * b

        val lCube = lPrime * lPrime * lPrime
        val mCube = mPrime * mPrime * mPrime
        val sCube = sPrime * sPrime * sPrime

        val lr = +4.0767416621 * lCube - 3.3077115913 * mCube + 0.2309699292 * sCube
        val lg = -1.2684380046 * lCube + 2.6097574011 * mCube - 0.3413193965 * sCube
        val lb = -0.0041960863 * lCube - 0.7034186147 * mCube + 1.7076147010 * sCube
        return Triple(lr, lg, lb)
    }

    private fun srgbToLinear(c: Double): Double =
        if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)

    private fun linearToSrgb(c: Double): Double =
        if (c <= 0.0031308) 12.92 * c else 1.055 * c.pow(1.0 / 2.4) - 0.055

    private fun circularHueDistanceDeg(a: Double, b: Double): Double {
        val diff = abs(normalizeHue(a) - normalizeHue(b))
        return min(diff, 360.0 - diff)
    }

    private fun normalizeHue(h: Double): Double = ((h % 360.0) + 360.0) % 360.0

    private fun roundTo(v: Double, places: Int): Double {
        val p = 10.0.pow(places)
        return kotlin.math.round(v * p) / p
    }

    private fun floorTo(v: Double, places: Int): Double {
        val p = 10.0.pow(places)
        return floor(v * p) / p
    }
}
