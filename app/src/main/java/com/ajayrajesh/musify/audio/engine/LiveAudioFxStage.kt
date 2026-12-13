package com.ajayrajesh.musify.audio.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * High-efficiency 64-bit real-time creative FX & 8D-to-128D Multi-Stem Holographic Spatial Engine.
 *
 * - Zero per-sample sin()/cos() calls: multi-layer 2D unit-circle phasors + exact sqrt panning.
 * - 110 Hz Sub-Bass Anchor: keeps bus subwoofers & earbuds rock solid with zero phase cancellation.
 * - Scalable Spatial Dimensions (8D / 16D / 32D / 64D / 128D):
 *   * 8D:  Single smooth 360° orbit (or Bus/PA side-to-side wavefront sweep).
 *   * 16D-32D: Dual-layer counter-rotating Mid (vocals) vs. Side (BGM) arcs + pinna elevation cues.
 *   * 64D-128D: Full 4-Stem Holographic Array — Sub-bass anchored at floor/center, Vocals floating
 *     on an intimate inner arc, High/Percussion sweeping briskly across an elevated outer ring,
 *     and BGM/Ambience counter-rotating with Bus/PA cross-side cabin reflections.
 */
class LiveAudioFxStage : AudioStage {

    private var sampleRate: Int = 48_000
    private var reverbMix: Double = 0.0
    private var orbital8D: Boolean = false
    private var speakerFlow: Boolean = false
    private var orbitRateHz: Double = 0.16
    private var spatialDimension: Int = 8
    private var lofiWarmth: Double = 0.0

    // 4 stereo Schroeder comb delay lines for Hall Reverb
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

    // Multi-stem spatial crossover filters (Sub <110 Hz, Vocal/Mid, High/Percussion >3.2 kHz, Pinna Elevation)
    private val subAnchorLp = Biquad64()
    private val highBandHp = Biquad64()
    private val elevationNotchL = Biquad64()
    private val elevationNotchR = Biquad64()

    // Ring buffers for ITD / Haas wavefront delay & cross-side cabin flow trail
    private val delayBufL = DoubleArray(FLOW_DELAY_SIZE)
    private val delayBufR = DoubleArray(FLOW_DELAY_SIZE)
    private var flowWritePos = 0
    private var crossTapL = 1344 // ~28 ms at 48 kHz
    private var crossTapR = 1680 // ~35 ms at 48 kHz
    private var maxItdSamples = 31.2
    private var maxHaasSamples = 153.6

    // Dynamic 1-pole head-shadow / side-wall damping states
    private var shadowL = 0.0
    private var shadowR = 0.0
    private var trailDampL = 0.0
    private var trailDampR = 0.0

    // Primary unit-circle phasor (Main / BGM Wavefront)
    private var oscCos = 1.0
    private var oscSin = 0.0
    private var stepCos = 1.0
    private var stepSin = 0.0

    // Counter-rotating secondary phasor (High/Percussion & Elevation Orbit for 16D-128D)
    private var osc2Cos = 0.0
    private var osc2Sin = 1.0
    private var step2Cos = 1.0
    private var step2Sin = 0.0

    // Slow vertical elevation phasor (for 64D-128D overhead dome cues)
    private var osc3Cos = 1.0
    private var osc3Sin = 0.0
    private var step3Cos = 1.0
    private var step3Sin = 0.0

    private var renormCounter = 0

    // Smooth engagement envelope so turning 8D-128D on/off never clicks
    private var orbitWet = 0.0
    private var orbitWetCoef = 0.0

    private val lofiLp = Biquad64()

    fun setFx(
        reverbMix: Float,
        orbital8D: Boolean,
        lofiWarmth: Float,
        speakerFlow: Boolean = false,
        orbitRateHz: Float = 0.16f,
        spatialDimension: Int = 8
    ) {
        this.reverbMix = reverbMix.toDouble().coerceIn(0.0, 0.90)
        this.orbital8D = orbital8D
        this.speakerFlow = speakerFlow
        this.spatialDimension = spatialDimension.coerceIn(8, 128)
        val clampedRate = orbitRateHz.toDouble().coerceIn(0.05, 0.55)
        if (abs(clampedRate - this.orbitRateHz) > 1e-4) {
            this.orbitRateHz = clampedRate
            updateOscillatorSteps()
        }
        val newWarmth = lofiWarmth.toDouble().coerceIn(0.0, 1.0)
        if (abs(newWarmth - this.lofiWarmth) > 1e-4) {
            this.lofiWarmth = newWarmth
            val cutoff = 16_000.0 - newWarmth * 12_200.0
            lofiLp.setLowPass(sampleRate, cutoff.coerceIn(3200.0, 18_000.0), 0.7071)
        }
    }

    override fun configure(sampleRate: Int) {
        this.sampleRate = sampleRate.coerceAtLeast(ENGINE_MIN_SAMPLE_RATE)
        val sr = this.sampleRate.toDouble()
        val scale = sr / 48_000.0

        tapL1 = (1557 * scale).toInt().coerceIn(128, COMB_SIZE - 4)
        tapL2 = (2111 * scale).toInt().coerceIn(128, COMB_SIZE - 4)
        tapR1 = (1617 * scale).toInt().coerceIn(128, COMB_SIZE - 4)
        tapR2 = (2237 * scale).toInt().coerceIn(128, COMB_SIZE - 4)

        subAnchorLp.setLowPass(this.sampleRate, 110.0, 0.7071)
        highBandHp.setHighPass(this.sampleRate, 3_200.0, 0.7071)
        // Pinna elevation cue filter (~8.2 kHz subtle spectral notch simulates overhead height)
        elevationNotchL.setPeaking(this.sampleRate, 8_200.0, 2.2, -3.5)
        elevationNotchR.setPeaking(this.sampleRate, 8_200.0, 2.2, -3.5)

        crossTapL = (sr * 0.028).toInt().coerceIn(64, FLOW_DELAY_SIZE - 8)
        crossTapR = (sr * 0.036).toInt().coerceIn(64, FLOW_DELAY_SIZE - 8)
        maxItdSamples = (sr * 0.00065).coerceIn(2.0, 64.0)
        maxHaasSamples = (sr * 0.0032).coerceIn(8.0, 260.0)
        orbitWetCoef = onePoleCoef(0.030, this.sampleRate)

        updateOscillatorSteps()

        val cutoff = 16_000.0 - lofiWarmth * 12_200.0
        lofiLp.setLowPass(this.sampleRate, cutoff.coerceIn(3200.0, 18_000.0), 0.7071)
    }

    private fun updateOscillatorSteps() {
        val sr = sampleRate.toDouble()
        val w1 = 2.0 * PI * orbitRateHz / sr
        stepCos = cos(w1)
        stepSin = sin(w1)

        // Counter-rotating faster orbit for highs/percussion (-1.618x golden ratio avoids repetitive loops)
        val w2 = -2.0 * PI * (orbitRateHz * 1.618) / sr
        step2Cos = cos(w2)
        step2Sin = sin(w2)

        // Slow vertical dome elevation sweep (0.62x)
        val w3 = 2.0 * PI * (orbitRateHz * 0.62) / sr
        step3Cos = cos(w3)
        step3Sin = sin(w3)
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

        // 2. Pro 8D -> 128D Multi-Stem Holographic Spatial Flow
        val targetOrbitWet = if (orbital8D) 1.0 else 0.0
        orbitWet = targetOrbitWet + (orbitWet - targetOrbitWet) * orbitWetCoef

        if (orbitWet > 0.001) {
            // Advance all 3 unit-circle phasors (zero trig per sample)
            val n1c = oscCos * stepCos - oscSin * stepSin
            val n1s = oscSin * stepCos + oscCos * stepSin
            oscCos = n1c; oscSin = n1s

            val n2c = osc2Cos * step2Cos - osc2Sin * step2Sin
            val n2s = osc2Sin * step2Cos + osc2Cos * step2Sin
            osc2Cos = n2c; osc2Sin = n2s

            val n3c = osc3Cos * step3Cos - osc3Sin * step3Sin
            val n3s = osc3Sin * step3Cos + osc3Cos * step3Sin
            osc3Cos = n3c; osc3Sin = n3s

            if (++renormCounter >= 256) {
                renormCounter = 0
                val m1 = 1.0 / sqrt((oscCos * oscCos + oscSin * oscSin).coerceAtLeast(1e-12))
                oscCos *= m1; oscSin *= m1
                val m2 = 1.0 / sqrt((osc2Cos * osc2Cos + osc2Sin * osc2Sin).coerceAtLeast(1e-12))
                osc2Cos *= m2; osc2Sin *= m2
                val m3 = 1.0 / sqrt((osc3Cos * osc3Cos + osc3Sin * osc3Sin).coerceAtLeast(1e-12))
                osc3Cos *= m3; osc3Sin *= m3
            }

            // Dimension depth multiplier (8D=0.0 -> 16D=0.25 -> 32D=0.50 -> 64D=0.75 -> 128D=1.0)
            val dimDepth = when {
                spatialDimension >= 128 -> 1.0
                spatialDimension >= 64 -> 0.78
                spatialDimension >= 32 -> 0.55
                spatialDimension >= 16 -> 0.30
                else -> 0.0
            }

            val pan = oscSin
            val frontBack = oscCos
            val counterPan = osc2Sin // opposite-direction high/percussion trajectory
            val elevAmount = ((osc3Sin + 1.0) * 0.5) * dimDepth // 0..1 overhead elevation

            // Anchor sub-bass (<110 Hz) solidly so bus subwoofers & earbuds keep huge punch
            val subL = subAnchorLp.processL(l)
            val subR = subAnchorLp.processR(r)
            val subMono = (subL + subR) * 0.5

            val bodyL = l - subL
            val bodyR = r - subR

            // Separate upper transients/hi-hats (>3.2 kHz) for independent 16D-128D counter-orbit
            val hiL = highBandHp.processL(bodyL)
            val hiR = highBandHp.processR(bodyR)
            val coreL = bodyL - hiL
            val coreR = bodyR - hiR

            delayBufL[flowWritePos] = bodyL
            delayBufR[flowWritePos] = bodyR

            var sweptL: Double
            var sweptR: Double

            if (speakerFlow) {
                // === BUS / PA SPEAKER SIDE-FLOW (8D to 128D) ===
                val coherent = (coreL + coreR) * 0.62
                val srcL = coherent + (coreL - coreR) * 0.24
                val srcR = coherent + (coreR - coreL) * 0.24

                val pan01 = ((pan + 1.0) * 0.5).coerceIn(0.0, 1.0)
                val gainL = 0.05 + 0.95 * sqrt(1.0 - pan01)
                val gainR = 0.05 + 0.95 * sqrt(pan01)

                val delSigL = readFractionalDelay(delayBufL, pan01 * maxHaasSamples)
                val delSigR = readFractionalDelay(delayBufR, (1.0 - pan01) * maxHaasSamples)
                val waveL = srcL * 0.45 + delSigL * 0.55
                val waveR = srcR * 0.45 + delSigR * 0.55

                // Independent counter-sweeping highs/percussion layer for 16D-128D
                val hiPan01 = if (dimDepth > 0.01) {
                    val blended = pan * (1.0 - dimDepth * 0.72) + counterPan * (dimDepth * 0.72)
                    ((blended + 1.0) * 0.5).coerceIn(0.0, 1.0)
                } else pan01
                val hiOutL = (hiL + hiR) * 0.55 * (0.08 + 0.92 * sqrt(1.0 - hiPan01))
                val hiOutR = (hiL + hiR) * 0.55 * (0.08 + 0.92 * sqrt(hiPan01))

                // Cross-side cabin wall trail (warm delayed wave glides down the opposite speaker row)
                val rawTrailToL = delayBufR[(flowWritePos - crossTapL) and FLOW_DELAY_MASK]
                val rawTrailToR = delayBufL[(flowWritePos - crossTapR) and FLOW_DELAY_MASK]
                trailDampL += (rawTrailToL - trailDampL) * 0.26
                trailDampR += (rawTrailToR - trailDampR) * 0.26

                val rearBoost = (1.0 - frontBack) * 0.5
                val trailAmt = (0.14 + 0.16 * rearBoost) * (1.0 + dimDepth * 0.35)
                val depthGain = 0.92 + 0.10 * frontBack

                val bassL = subMono * (1.0 - 0.12 * pan)
                val bassR = subMono * (1.0 + 0.12 * pan)

                sweptL = bassL + ((waveL * gainL + hiOutL) * depthGain + trailDampL * trailAmt * (1.0 - gainL * 0.55)) * 1.06
                sweptR = bassR + ((waveR * gainR + hiOutR) * depthGain + trailDampR * trailAmt * (1.0 - gainR * 0.55)) * 1.06
            } else {
                // === BINAURAL HEADPHONE / EARBUD HOLOGRAPHIC DOME (8D to 128D) ===
                val pan01 = ((pan + 1.0) * 0.5).coerceIn(0.0, 1.0)
                val gainL = 0.15 + 0.85 * sqrt(1.0 - pan01)
                val gainR = 0.15 + 0.85 * sqrt(pan01)

                val itdL = readFractionalDelay(delayBufL, pan01 * maxItdSamples)
                val itdR = readFractionalDelay(delayBufR, (1.0 - pan01) * maxItdSamples)

                val rearFactor = ((1.0 - frontBack) * 0.5).coerceIn(0.0, 1.0)
                val alphaL = (0.72 - 0.34 * pan01 - 0.18 * rearFactor).coerceIn(0.18, 0.92)
                val alphaR = (0.72 - 0.34 * (1.0 - pan01) - 0.18 * rearFactor).coerceIn(0.18, 0.92)
                shadowL += (itdL - shadowL) * alphaL
                shadowR += (itdR - shadowR) * alphaR

                // Independent elevated high/percussion counter-orbit (unlocks 16D-128D surround dome)
                val hiPan01 = if (dimDepth > 0.01) {
                    val blended = pan * (1.0 - dimDepth * 0.85) + counterPan * (dimDepth * 0.85)
                    ((blended + 1.0) * 0.5).coerceIn(0.0, 1.0)
                } else pan01
                var orbitHiL = hiL * (0.14 + 0.86 * sqrt(1.0 - hiPan01))
                var orbitHiR = hiR * (0.14 + 0.86 * sqrt(hiPan01))

                if (elevAmount > 0.05) {
                    val eL = elevationNotchL.processL(orbitHiL)
                    val eR = elevationNotchR.processR(orbitHiR)
                    orbitHiL = orbitHiL * (1.0 - elevAmount) + eL * elevAmount
                    orbitHiR = orbitHiR * (1.0 - elevAmount) + eR * elevAmount
                }

                // Intimate inner-arc vocal/core anchor in 64D-128D so vocals stay clear while instruments orbit
                val vocalMid = (coreL + coreR) * 0.5
                val innerVocalL = vocalMid * (0.52 - 0.18 * pan) * (dimDepth * 0.42)
                val innerVocalR = vocalMid * (0.52 + 0.18 * pan) * (dimDepth * 0.42)

                val depthGain = 0.86 + 0.14 * frontBack
                val crossFeed = 0.10 + 0.12 * rearFactor
                val outBodyL = ((shadowL * gainL + shadowR * crossFeed) * (1.0 - dimDepth * 0.25) + innerVocalL + orbitHiL * (0.45 + dimDepth * 0.35)) * depthGain
                val outBodyR = ((shadowR * gainR + shadowL * crossFeed) * (1.0 - dimDepth * 0.25) + innerVocalR + orbitHiR * (0.45 + dimDepth * 0.35)) * depthGain

                sweptL = subMono * (1.0 - 0.10 * pan) + outBodyL * 1.12
                sweptR = subMono * (1.0 + 0.10 * pan) + outBodyR * 1.12
            }

            flowWritePos = (flowWritePos + 1) and FLOW_DELAY_MASK

            l = l + (sweptL - l) * orbitWet
            r = r + (sweptR - r) * orbitWet
        } else {
            delayBufL[flowWritePos] = l
            delayBufR[flowWritePos] = r
            flowWritePos = (flowWritePos + 1) and FLOW_DELAY_MASK
        }

        // 3. Lush Stereo Hall Reverb (amplifies rear-arc dome depth cleanly when 8D-128D is active)
        val dimReverbLift = if (orbital8D && spatialDimension >= 32) 0.06 else 0.0
        val effectiveReverb = if (orbital8D && (reverbMix > 0.01 || dimReverbLift > 0.0)) {
            val rearLift = (1.0 - oscCos) * 0.08 + dimReverbLift
            (reverbMix + rearLift).coerceAtMost(0.90)
        } else {
            reverbMix
        }

        if (effectiveReverb > 0.01) {
            val idxL1 = (writePos - tapL1) and COMB_MASK
            val idxL2 = (writePos - tapL2) and COMB_MASK
            val idxR1 = (writePos - tapR1) and COMB_MASK
            val idxR2 = (writePos - tapR2) and COMB_MASK

            val fb = 0.56 + effectiveReverb * 0.24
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
            val dryGain = 1.0 - effectiveReverb * 0.28
            val wetGain = effectiveReverb * 0.52

            l = l * dryGain + wetL * wetGain
            r = r * dryGain + wetR * wetGain
        }

        frame[0] = l
        frame[1] = r
    }

    private fun readFractionalDelay(buf: DoubleArray, delaySamples: Double): Double {
        val d = delaySamples.coerceIn(0.0, (FLOW_DELAY_SIZE - 4).toDouble())
        val intDelay = d.toInt()
        val frac = d - intDelay
        val idx0 = (flowWritePos - intDelay) and FLOW_DELAY_MASK
        val idx1 = (idx0 - 1) and FLOW_DELAY_MASK
        return buf[idx0] + (buf[idx1] - buf[idx0]) * frac
    }

    override fun reset() {
        combL1.fill(0.0)
        combL2.fill(0.0)
        combR1.fill(0.0)
        combR2.fill(0.0)
        delayBufL.fill(0.0)
        delayBufR.fill(0.0)
        dampL1 = 0.0
        dampL2 = 0.0
        dampR1 = 0.0
        dampR2 = 0.0
        shadowL = 0.0
        shadowR = 0.0
        trailDampL = 0.0
        trailDampR = 0.0
        writePos = 0
        flowWritePos = 0
        oscCos = 1.0
        oscSin = 0.0
        osc2Cos = 0.0
        osc2Sin = 1.0
        osc3Cos = 1.0
        osc3Sin = 0.0
        renormCounter = 0
        orbitWet = 0.0
        subAnchorLp.reset()
        highBandHp.reset()
        elevationNotchL.reset()
        elevationNotchR.reset()
        lofiLp.reset()
    }

    private companion object {
        const val COMB_SIZE = 4096
        const val COMB_MASK = COMB_SIZE - 1
        const val FLOW_DELAY_SIZE = 4096
        const val FLOW_DELAY_MASK = FLOW_DELAY_SIZE - 1
    }
}
