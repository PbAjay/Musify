package com.ajayrajesh.musify.audio.engine

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Shared contract for every non-EQ audio enhancement stage in Musify's modular rack.
 * [frame] is a reusable 2-element DoubleArray: frame[0] = Left, frame[1] = Right.
 */
interface AudioStage {
    fun configure(sampleRate: Int)
    fun processStereo(frame: DoubleArray)
    fun reset()
}

/**
 * 64-bit Direct Form II Transposed Biquad filter (zero allocations during audio playback).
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

    fun setLowPass(sampleRate: Int, freqHz: Double, q: Double = 0.7071) {
        val sr = sampleRate.coerceAtLeast(8000).toDouble()
        val f = freqHz.coerceIn(20.0, sr * 0.45)
        val w0 = 2.0 * PI * f / sr
        val alpha = sin(w0) / (2.0 * q.coerceAtLeast(0.1))
        val cosW0 = cos(w0)
        val a0 = 1.0 + alpha
        b0 = ((1.0 - cosW0) * 0.5) / a0
        b1 = (1.0 - cosW0) / a0
        b2 = ((1.0 - cosW0) * 0.5) / a0
        a1 = (-2.0 * cosW0) / a0
        a2 = (1.0 - alpha) / a0
    }

    fun setHighPass(sampleRate: Int, freqHz: Double, q: Double = 0.7071) {
        val sr = sampleRate.coerceAtLeast(8000).toDouble()
        val f = freqHz.coerceIn(10.0, sr * 0.45)
        val w0 = 2.0 * PI * f / sr
        val alpha = sin(w0) / (2.0 * q.coerceAtLeast(0.1))
        val cosW0 = cos(w0)
        val a0 = 1.0 + alpha
        b0 = ((1.0 + cosW0) * 0.5) / a0
        b1 = -(1.0 + cosW0) / a0
        b2 = ((1.0 + cosW0) * 0.5) / a0
        a1 = (-2.0 * cosW0) / a0
        a2 = (1.0 - alpha) / a0
    }

    fun setBandPass(sampleRate: Int, freqHz: Double, q: Double = 1.0) {
        val sr = sampleRate.coerceAtLeast(8000).toDouble()
        val f = freqHz.coerceIn(20.0, sr * 0.45)
        val w0 = 2.0 * PI * f / sr
        val alpha = sin(w0) / (2.0 * q.coerceAtLeast(0.1))
        val cosW0 = cos(w0)
        val a0 = 1.0 + alpha
        b0 = alpha / a0
        b1 = 0.0
        b2 = -alpha / a0
        a1 = (-2.0 * cosW0) / a0
        a2 = (1.0 - alpha) / a0
    }

    fun setPeaking(sampleRate: Int, freqHz: Double, q: Double, gainDb: Double) {
        val sr = sampleRate.coerceAtLeast(8000).toDouble()
        val f = freqHz.coerceIn(20.0, sr * 0.45)
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * f / sr
        val alpha = sin(w0) / (2.0 * q.coerceAtLeast(0.1))
        val cosW0 = cos(w0)
        val a0 = 1.0 + alpha / a
        b0 = (1.0 + alpha * a) / a0
        b1 = (-2.0 * cosW0) / a0
        b2 = (1.0 - alpha * a) / a0
        a1 = (-2.0 * cosW0) / a0
        a2 = (1.0 - alpha / a) / a0
    }

    fun setHighShelf(sampleRate: Int, freqHz: Double, gainDb: Double, slope: Double = 0.8) {
        val sr = sampleRate.coerceAtLeast(8000).toDouble()
        val f = freqHz.coerceIn(200.0, sr * 0.45)
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * f / sr
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)
        val alpha = sinW0 * 0.5 * sqrt((a + 1.0 / a) * (1.0 / slope - 1.0) + 2.0)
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
        z1L = b1 * x - a1 * y + z2L
        z2L = b2 * x - a2 * y
        return y
    }

    fun processR(x: Double): Double {
        val y = b0 * x + z1R
        z1R = b1 * x - a1 * y + z2R
        z2R = b2 * x - a2 * y
        return y
    }

    fun processMono(x: Double): Double = processL(x)

    fun reset() {
        z1L = 0.0
        z2L = 0.0
        z1R = 0.0
        z2R = 0.0
    }
}
