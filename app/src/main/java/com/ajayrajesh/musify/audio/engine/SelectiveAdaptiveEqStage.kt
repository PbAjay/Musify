package com.ajayrajesh.musify.audio.engine

import com.ajayrajesh.musify.model.SpatialAudioMode
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Selective Dynamic Adaptive EQ Stage.
 *
 * Strictly preserves Zero-EQ as the neutral baseline (all bands 0 dB) and never
 * touches Sub-Bass & Punch or Studio Quality (Off).
 *
 * - DEEP_BASS (Sub-Bass & Punch): full bypass (0% modification).
 * - OFF (Studio Quality): full bypass + filter state reset.
 * - CRYSTAL_VOCAL: selective low-frequency bass trim only to clear vocal/acoustic mud.
 * - CONCERT_3D (3D Atmos Dome): dynamic bass control only when low-end builds up.
 * - MUSIFY_AI (Adaptive): continuously analyzes beat energy, sub-bass density, vocal
 *   presence, and high-frequency air on every short analysis block (dt = 0 intentional
 *   delay) and smoothly adjusts low-shelf, vocal-mid, and air-shelf gains.
 */
class SelectiveAdaptiveEqStage : AudioStage {

    private val subAnalyzeLp = Biquad64()
    private val midAnalyzeBp = Biquad64()
    private val airAnalyzeHp = Biquad64()

    private val lowShelf = Biquad64()
    private val midPeak = Biquad64()
    private val highShelf = Biquad64()

    private var sampleRate: Int = 48_000
    private var activeMode: SpatialAudioMode = SpatialAudioMode.OFF

    // Current smoothed gains in dB
    private var curLowDb: Double = 0.0
    private var curMidDb: Double = 0.0
    private var curHighDb: Double = 0.0

    // Target gains in dB updated continuously at block boundaries
    private var targetLowDb: Double = 0.0
    private var targetMidDb: Double = 0.0
    private var targetHighDb: Double = 0.0

    // Analysis accumulators (~10 ms block @ 48 kHz = 480 frames for immediate dt=0 response)
    private var sumFullSq: Double = 0.0
    private var sumSubSq: Double = 0.0
    private var sumMidSq: Double = 0.0
    private var sumAirSq: Double = 0.0
    private var winCount: Int = 0
    private var analysisWindowFrames: Int = 480
    private var coeffUpdateCounter: Int = 0

    // Fast beat/section energy trackers
    private var beatFastEnv: Double = 0.0
    private var beatSlowEnv: Double = 0.0
    private var fastCoef: Double = 0.0
    private var slowCoef: Double = 0.0

    fun setMode(mode: SpatialAudioMode) {
        if (this.activeMode != mode) {
            this.activeMode = mode
            resetFiltersAndGains()
            if (mode == SpatialAudioMode.CRYSTAL_VOCAL) {
                targetLowDb = -4.2
                targetMidDb = 0.8
                targetHighDb = 0.9
                curLowDb = -4.2
                curMidDb = 0.8
                curHighDb = 0.9
                updateFilterCoefficients()
            } else if (mode == SpatialAudioMode.CONCERT_3D) {
                targetLowDb = -2.4
                targetMidDb = 0.0
                targetHighDb = 0.4
                curLowDb = -2.4
                curMidDb = 0.0
                curHighDb = 0.4
                updateFilterCoefficients()
            }
        }
    }

    override fun configure(sampleRate: Int) {
        this.sampleRate = sampleRate.coerceAtLeast(ENGINE_MIN_SAMPLE_RATE)
        val sr = this.sampleRate.toDouble()
        analysisWindowFrames = (this.sampleRate / 100).coerceIn(128, 1024) // ~10 ms continuous blocks
        fastCoef = exp(-1.0 / (0.008 * sr))
        slowCoef = exp(-1.0 / (0.180 * sr))

        subAnalyzeLp.setLowPass(this.sampleRate, 135.0, 0.7071)
        midAnalyzeBp.setBandPass(this.sampleRate, 1800.0, 0.85)
        airAnalyzeHp.setHighPass(this.sampleRate, 6200.0, 0.7071)

        updateFilterCoefficients()
    }

    override fun processStereo(frame: DoubleArray) {
        // Strictly bypass Studio Quality (Off) and Sub-Bass & Punch (preserve bass untouched!)
        if (activeMode == SpatialAudioMode.OFF || activeMode == SpatialAudioMode.DEEP_BASS) {
            return
        }

        val l = frame[0]
        val r = frame[1]
        val mono = (l + r) * 0.5

        // Track beat energy & band distribution continuously
        val absM = abs(mono)
        beatFastEnv = fastCoef * beatFastEnv + (1.0 - fastCoef) * absM
        beatSlowEnv = slowCoef * beatSlowEnv + (1.0 - slowCoef) * absM

        val subSample = subAnalyzeLp.processMono(mono)
        val midSample = midAnalyzeBp.processMono(mono)
        val airSample = airAnalyzeHp.processMono(mono)

        sumFullSq += mono * mono
        sumSubSq += subSample * subSample
        sumMidSq += midSample * midSample
        sumAirSq += airSample * airSample

        if (++winCount >= analysisWindowFrames) {
            computeAdaptiveTargets()
        }

        // Smooth parameter interpolation (no audible clicks or jumps)
        val alpha = 0.0035
        curLowDb += (targetLowDb - curLowDb) * alpha
        curMidDb += (targetMidDb - curMidDb) * alpha
        curHighDb += (targetHighDb - curHighDb) * alpha

        if (++coeffUpdateCounter >= 32) {
            coeffUpdateCounter = 0
            updateFilterCoefficients()
        }

        var outL = l
        var outR = r

        if (abs(curLowDb) > 0.04) {
            outL = lowShelf.processL(outL)
            outR = lowShelf.processR(outR)
        }
        if (abs(curMidDb) > 0.04) {
            outL = midPeak.processL(outL)
            outR = midPeak.processR(outR)
        }
        if (abs(curHighDb) > 0.04) {
            outL = highShelf.processL(outL)
            outR = highShelf.processR(outR)
        }

        frame[0] = outL
        frame[1] = outR
    }

    private fun computeAdaptiveTargets() {
        val invN = 1.0 / winCount.coerceAtLeast(1).toDouble()
        val rmsFull = sqrt(sumFullSq * invN).coerceAtLeast(1e-6)
        val rmsSub = sqrt(sumSubSq * invN)
        val rmsMid = sqrt(sumMidSq * invN)
        val rmsAir = sqrt(sumAirSq * invN)

        sumFullSq = 0.0
        sumSubSq = 0.0
        sumMidSq = 0.0
        sumAirSq = 0.0
        winCount = 0

        if (rmsFull < 0.004) return

        val subRatio = (rmsSub / rmsFull).coerceIn(0.0, 1.5)
        val midRatio = (rmsMid / rmsFull).coerceIn(0.0, 1.5)
        val airRatio = (rmsAir / rmsFull).coerceIn(0.0, 1.5)
        val beatSurge = (beatFastEnv - beatSlowEnv).coerceIn(-0.2, 0.4)

        when (activeMode) {
            SpatialAudioMode.CRYSTAL_VOCAL -> {
                // Keep bass cleanly reduced so vocals & acoustic instruments shine
                val excessSub = (subRatio - 0.30).coerceIn(0.0, 0.55)
                targetLowDb = (-3.8 - excessSub * 4.2).coerceIn(-6.5, -3.2)
                targetMidDb = if (midRatio < 0.42) 1.1 else 0.5
                targetHighDb = if (airRatio < 0.24) 1.2 else 0.6
            }
            SpatialAudioMode.CONCERT_3D -> {
                // Control excessive low-end only when bass builds up; preserve wide spatial dome
                val excessSub = (subRatio - 0.34).coerceIn(0.0, 0.55)
                targetLowDb = (-2.0 - excessSub * 4.0).coerceIn(-5.2, -1.6)
                targetMidDb = 0.0
                targetHighDb = if (airRatio < 0.24) 0.8 else 0.2
            }
            SpatialAudioMode.MUSIFY_AI -> {
                // Continuous real-time dynamic EQ adapting to beat, sub-bass density, vocals & section shifts
                val excessSub = (subRatio - 0.32).coerceIn(-0.12, 0.60)
                val beatTrim = if (beatSurge > 0.06) -beatSurge * 3.8 else 0.0
                targetLowDb = (-1.6 - excessSub * 5.2 + beatTrim).coerceIn(-6.0, 0.8)

                // Soft vocal section -> keep natural balance; dense mix -> subtle vocal clarity lift
                targetMidDb = ((0.44 - midRatio) * 3.2).coerceIn(-0.6, 1.5)
                targetHighDb = ((0.26 - airRatio) * 3.5).coerceIn(-0.5, 1.4)
            }
            else -> {
                targetLowDb = 0.0
                targetMidDb = 0.0
                targetHighDb = 0.0
            }
        }
    }

    private fun updateFilterCoefficients() {
        lowShelf.setLowShelf(sampleRate, 130.0, curLowDb.coerceIn(-6.5, 1.5))
        midPeak.setPeaking(sampleRate, 2400.0, 1.1, curMidDb.coerceIn(-1.5, 2.0))
        highShelf.setHighShelf(sampleRate, 7500.0, curHighDb.coerceIn(-1.5, 2.0))
    }

    private fun resetFiltersAndGains() {
        curLowDb = 0.0
        curMidDb = 0.0
        curHighDb = 0.0
        targetLowDb = 0.0
        targetMidDb = 0.0
        targetHighDb = 0.0
        sumFullSq = 0.0
        sumSubSq = 0.0
        sumMidSq = 0.0
        sumAirSq = 0.0
        winCount = 0
        beatFastEnv = 0.0
        beatSlowEnv = 0.0
        subAnalyzeLp.reset()
        midAnalyzeBp.reset()
        airAnalyzeHp.reset()
        lowShelf.reset()
        midPeak.reset()
        highShelf.reset()
    }

    override fun reset() {
        resetFiltersAndGains()
    }
}
