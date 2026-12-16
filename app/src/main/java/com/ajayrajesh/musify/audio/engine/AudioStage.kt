package com.ajayrajesh.musify.audio.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Shared contract for every non-EQ audio enhancement stage in Musify's modular rack.
 * [frame] is a reusable 2-element DoubleArray: frame[0] = Left, frame[1] = Right.
 *
 * Contract for implementers:
 *  - [processStereo] runs on the audio thread: no allocation, no locking, no logging.
 *  - `setParams` style methods may be called before [configure]; stages must give the same
 *    result regardless of call order.
 */
interface AudioStage {
    fun configure(sampleRate: Int)
    fun processStereo(frame: DoubleArray)
    fun reset()
}

/** Lowest sample rate the engine designs filters for. */
internal const val ENGINE_MIN_SAMPLE_RATE = 8000

/** Below this magnitude a filter state is flushed to zero (avoids slow denormal arithmetic on ARM). */
private const val DENORMAL_FLOOR = 1e-24

/** Level below which an enhancement amount is treated as "off". */
internal const val AMOUNT_OFF = 0.001

/**
 * One-pole smoothing coefficient for a time constant of [timeSec] at [sampleRate].
 * Use as: `value = target + (value - target) * coef`.
 */
internal fun onePoleCoef(timeSec: Double, sampleRate: Int): Double =
    exp(-1.0 / (timeSec.coerceAtLeast(1e-5) * sampleRate.coerceAtLeast(ENGINE_MIN_SAMPLE_RATE)))

/**
 * 64-bit Direct Form II Transposed Biquad filter (zero allocations during audio playback).
 *
 * All designs follow the RBJ Audio EQ Cookbook. Inputs are clamped so that a bad parameter
 * can never produce an unstable filter or NaN coefficients.
 */
class Biquad64 {
    private var b0 = 1.0
    private var b1 = 0.0
    private var b2 = 0.0
    private var a1 = 0.0
    private var a2 = 0.0

    private var z1L = 0.0
    private var z2L = 0.0
    private var z1R = 0.0
    private var z2R = 0.0

    /** Pass-through (unity) coefficients. */
    fun setBypass() {
        b0 = 1.0; b1 = 0.0; b2 = 0.0; a1 = 0.0; a2 = 0.0
    }

    fun setLowPass(sampleRate: Int, freqHz: Double, q: Double = 0.7071) {
        val sr = sampleRate.coerceAtLeast(ENGINE_MIN_SAMPLE_RATE).toDouble()
        val f = freqHz.coerceIn(20.0, sr * 0.45)
        val w0 = 2.0 * PI * f / sr
        val alpha = sin(w0) / (2.0 * q.coerceIn(0.1, 20.0))
        val cosW0 = cos(w0)
        val a0 = 1.0 + alpha
        b0 = ((1.0 - cosW0) * 0.5) / a0
        b1 = (1.0 - cosW0) / a0
        b2 = ((1.0 - cosW0) * 0.5) / a0
        a1 = (-2.0 * cosW0) / a0
        a2 = (1.0 - alpha) / a0
    }

    fun setHighPass(sampleRate: Int, freqHz: Double, q: Double = 0.7071) {
        val sr = sampleRate.coerceAtLeast(ENGINE_MIN_SAMPLE_RATE).toDouble()
        val f = freqHz.coerceIn(10.0, sr * 0.45)
        val w0 = 2.0 * PI * f / sr
        val alpha = sin(w0) / (2.0 * q.coerceIn(0.1, 20.0))
        val cosW0 = cos(w0)
        val a0 = 1.0 + alpha
        b0 = ((1.0 + cosW0) * 0.5) / a0
        b1 = -(1.0 + cosW0) / a0
        b2 = ((1.0 + cosW0) * 0.5) / a0
        a1 = (-2.0 * cosW0) / a0
        a2 = (1.0 - alpha) / a0
    }

    fun setBandPass(sampleRate: Int, freqHz: Double, q: Double = 1.0) {
        val sr = sampleRate.coerceAtLeast(ENGINE_MIN_SAMPLE_RATE).toDouble()
        val f = freqHz.coerceIn(20.0, sr * 0.45)
        val w0 = 2.0 * PI * f / sr
        val alpha = sin(w0) / (2.0 * q.coerceIn(0.1, 20.0))
        val cosW0 = cos(w0)
        val a0 = 1.0 + alpha
        b0 = alpha / a0
        b1 = 0.0
        b2 = -alpha / a0
        a1 = (-2.0 * cosW0) / a0
        a2 = (1.0 - alpha) / a0
    }


    fun setLowShelf(sampleRate: Int, freqHz: Double, gainDb: Double, slope: Double = 0.7071) {
        val sr = sampleRate.coerceAtLeast(ENGINE_MIN_SAMPLE_RATE).toDouble()
        val f0 = freqHz.coerceIn(20.0, sr * 0.45)
        val a = Math.pow(10.0, gainDb / 40.0)
        val w0 = 2.0 * Math.PI * f0 / sr
        val cosW0 = Math.cos(w0)
        val sinW0 = Math.sin(w0)
        val alpha = sinW0 / (2.0 * slope.coerceAtLeast(0.1))
        val twoSqrtAAlpha = 2.0 * Math.sqrt(a) * alpha
        val a0 = (a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha
        b0 = (a * ((a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha)) / a0
        b1 = (2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0)) / a0
        b2 = (a * ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha)) / a0
        a1 = (-2.0 * ((a - 1.0) + (a + 1.0) * cosW0)) / a0
        a2 = ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha) / a0
    }

    fun setHighShelf(sampleRate: Int, freqHz: Double, gainDb: Double, slope: Double = 0.7071) {
        val sr = sampleRate.coerceAtLeast(ENGINE_MIN_SAMPLE_RATE).toDouble()
        val f0 = freqHz.coerceIn(20.0, sr * 0.45)
        val a = Math.pow(10.0, gainDb / 40.0)
        val w0 = 2.0 * Math.PI * f0 / sr
        val cosW0 = Math.cos(w0)
        val sinW0 = Math.sin(w0)
        val alpha = sinW0 / (2.0 * slope.coerceAtLeast(0.1))
        val twoSqrtAAlpha = 2.0 * Math.sqrt(a) * alpha
        val a0 = (a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha
        b0 = (a * ((a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha)) / a0
        b1 = (-2.0 * a * ((a - 1.0) + (a + 1.0) * cosW0)) / a0
        b2 = (a * ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha)) / a0
        a1 = (2.0 * ((a - 1.0) - (a + 1.0) * cosW0)) / a0
        a2 = ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha) / a0
    }

    fun setPeaking(sampleRate: Int, freqHz: Double, q: Double, gainDb: Double) {
        val sr = sampleRate.coerceAtLeast(ENGINE_MIN_SAMPLE_RATE).toDouble()
        val f = freqHz.coerceIn(20.0, sr * 0.45)
        val a = 10.0.pow(gainDb.coerceIn(-24.0, 24.0) / 40.0)
        val w0 = 2.0 * PI * f / sr
        val alpha = sin(w0) / (2.0 * q.coerceIn(0.1, 20.0))
        val cosW0 = cos(w0)
        val a0 = 1.0 + alpha / a
        b0 = (1.0 + alpha * a) / a0
        b1 = (-2.0 * cosW0) / a0
        b2 = (1.0 - alpha * a) / a0
        a1 = (-2.0 * cosW0) / a0
        a2 = (1.0 - alpha / a) / a0
    }

    fun setHighShelf(sampleRate: Int, freqHz: Double, gainDb: Double, slope: Double = 0.8) {
        val sr = sampleRate.coerceAtLeast(ENGINE_MIN_SAMPLE_RATE).toDouble()
        val f = freqHz.coerceIn(200.0, sr * 0.45)
        val a = 10.0.pow(gainDb.coerceIn(-24.0, 24.0) / 40.0)
        val s = slope.coerceIn(0.1, 1.0) // slope > 1 makes the sqrt argument negative (NaN)
        val w0 = 2.0 * PI * f / sr
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)
        val alpha = sinW0 * 0.5 * sqrt((a + 1.0 / a) * (1.0 / s - 1.0) + 2.0)
        val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
        val a0 = (a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha
        b0 = (a * ((a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha)) / a0
        b1 = (-2.0 * a * ((a - 1.0) + (a + 1.0) * cosW0)) / a0
        b2 = (a * ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha)) / a0
        a1 = (2.0 * ((a - 1.0) - (a + 1.0) * cosW0)) / a0
        a2 = ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha) / a0
    }

    fun processL(x: Double): Double {
        val y = b0 * x + z1L
        z1L = flush(b1 * x - a1 * y + z2L)
        z2L = flush(b2 * x - a2 * y)
        return y
    }

    fun processR(x: Double): Double {
        val y = b0 * x + z1R
        z1R = flush(b1 * x - a1 * y + z2R)
        z2R = flush(b2 * x - a2 * y)
        return y
    }

    fun processMono(x: Double): Double = processL(x)

    fun reset() {
        z1L = 0.0
        z2L = 0.0
        z1R = 0.0
        z2R = 0.0
    }

    private fun flush(v: Double): Double = if (abs(v) < DENORMAL_FLOOR) 0.0 else v
}
