package com.ajayrajesh.musify.audio.engine

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Real-time creative audio FX stage integrated into Musify's 64-bit DSP rack:
 * - Lush Stereo Hall Reverb (4-comb feedback tank + damping low-pass) for Slowed + Reverb & Arena Hall
 * - 8D Orbital Audio (smooth 360-degree binaural azimuth rotation)
 * - Lo-Fi Tape Warmth (gentle analog low-pass + soft harmonic saturation)
 */
class LiveAudioFxStage : AudioStage {

    private var sampleRate: Int = 48_000
    private var reverbMix: Double = 0.0
    private var orbital8D: Boolean = false
    private var lofiWarmth: Double = 0.0

    // 4 stereo Schroeder comb delay lines (power-of-two ring buffers)
    private val combL1 = DoubleArray(COMB_SIZE)
    private val combL2 = DoubleArray(COMB_SIZE)
    private val combR1 = DoubleArray(COMB_SIZE)
    private val combR2 = DoubleArray(COMB_SIZE)
    private var writePos = 0

    private var tapL1 = 1557
    private var tapL2 = 2111
    private var tapR1 = 1617
    private var tapR2 = 2237

    private var dampL1 = 0.0
    private var dampL2 = 0.0
    private var dampR1 = 0.0
    private var dampR2 = 0.0

    // 8D orbital phase
    private var orbitPhase = 0.0
    private var orbitStep = 2.0 * PI * 0.14 / 48_000.0

    // Lo-Fi tape warm low-pass filter
    private val lofiLp = Biquad64()

    fun setFx(reverbMix: Float, orbital8D: Boolean, lofiWarmth: Float) {
        this.reverbMix = reverbMix.toDouble().coerceIn(0.0, 0.90)
        this.orbital8D = orbital8D
        val newWarmth = lofiWarmth.toDouble().coerceIn(0.0, 1.0)
        if (newWarmth != this.lofiWarmth) {
            this.lofiWarmth = newWarmth
            val cutoff = 16_000.0 - newWarmth * 12_200.0 // down to ~3.8 kHz for cozy Lo-Fi tape
            lofiLp.setLowPass(sampleRate, cutoff.coerceIn(3200.0, 18_000.0), 0.7071)
        }
    }

    override fun configure(sampleRate: Int) {
        this.sampleRate = sampleRate.coerceAtLeast(8000)
        val scale = this.sampleRate / 48_000.0
        tapL1 = (1557 * scale).toInt().coerceIn(128, COMB_SIZE - 4)
        tapL2 = (2111 * scale).toInt().coerceIn(128, COMB_SIZE - 4)
        tapR1 = (1617 * scale).toInt().coerceIn(128, COMB_SIZE - 4)
        tapR2 = (2237 * scale).toInt().coerceIn(128, COMB_SIZE - 4)
        orbitStep = 2.0 * PI * 0.14 / this.sampleRate.toDouble()
        val cutoff = 16_000.0 - lofiWarmth * 12_200.0
        lofiLp.setLowPass(this.sampleRate, cutoff.coerceIn(3200.0, 18_000.0), 0.7071)
    }

    override fun processStereo(frame: DoubleArray) {
        var l = frame[0]
        var r = frame[1]

        // 1. Lo-Fi Tape Warmth
        if (lofiWarmth > 0.01) {
            val filtL = lofiLp.processL(l)
            val filtR = lofiLp.processR(r)
            val drive = 1.0 + lofiWarmth * 0.85
            val satL = tanh(filtL * drive) / drive
            val satR = tanh(filtR * drive) / drive
            l = l * (1.0 - lofiWarmth) + satL * lofiWarmth
            r = r * (1.0 - lofiWarmth) + satR * lofiWarmth
        }

        // 2. Lush Stereo Hall Reverb
        if (reverbMix > 0.01) {
            val idxL1 = (writePos - tapL1) and COMB_MASK
            val idxL2 = (writePos - tapL2) and COMB_MASK
            val idxR1 = (writePos - tapR1) and COMB_MASK
            val idxR2 = (writePos - tapR2) and COMB_MASK

            val fb = 0.56 + reverbMix * 0.24
            val damp = 0.32

            val outL1 = combL1[idxL1]
            val outL2 = combL2[idxL2]
            val outR1 = combR1[idxR1]
            val outR2 = combR2[idxR2]

            dampL1 = outL1 * (1.0 - damp) + dampL1 * damp
            dampL2 = outL2 * (1.0 - damp) + dampL2 * damp
            dampR1 = outR1 * (1.0 - damp) + dampR1 * damp
            dampR2 = outR2 * (1.0 - damp) + dampR2 * damp

            val monoIn = (l + r) * 0.35
            combL1[writePos] = monoIn + dampL1 * fb + dampR2 * 0.14
            combL2[writePos] = monoIn + dampL2 * fb - dampR1 * 0.12
            combR1[writePos] = monoIn + dampR1 * fb + dampL2 * 0.14
            combR2[writePos] = monoIn + dampR2 * fb - dampL1 * 0.12

            writePos = (writePos + 1) and COMB_MASK

            val wetL = (outL1 + outL2) * 0.45
            val wetR = (outR1 + outR2) * 0.45
            val dryGain = 1.0 - reverbMix * 0.28
            val wetGain = reverbMix * 0.52

            l = l * dryGain + wetL * wetGain
            r = r * dryGain + wetR * wetGain
        }

        // 3. 8D Orbital 360° Head Rotation
        if (orbital8D) {
            val pan = sin(orbitPhase) // -1 (left) .. +1 (right)
            val depth = 0.86 + 0.14 * cos(orbitPhase) // front-to-back distance cue
            orbitPhase += orbitStep
            if (orbitPhase >= 2.0 * PI) orbitPhase -= 2.0 * PI

            val gainL = (0.58 - 0.36 * pan) * depth
            val gainR = (0.58 + 0.36 * pan) * depth
            val mid = (l + r) * 0.5
            val side = (l - r) * 0.5

            val orbL = (mid * gainL + side * 0.85) * 1.18
            val orbR = (mid * gainR - side * 0.85) * 1.18
            l = orbL
            r = orbR
        }

        frame[0] = l
        frame[1] = r
    }

    override fun reset() {
        combL1.fill(0.0)
        combL2.fill(0.0)
        combR1.fill(0.0)
        combR2.fill(0.0)
        dampL1 = 0.0
        dampL2 = 0.0
        dampR1 = 0.0
        dampR2 = 0.0
        writePos = 0
        orbitPhase = 0.0
        lofiLp.reset()
    }

    private companion object {
        const val COMB_SIZE = 4096
        const val COMB_MASK = COMB_SIZE - 1
    }
}
