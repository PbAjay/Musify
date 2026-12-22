package com.ajayrajesh.musify.audio

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.ajayrajesh.musify.audio.core.MusifyNeuralCore
import com.ajayrajesh.musify.audio.engine.HardwareCalibration
import com.ajayrajesh.musify.audio.engine.LiteRtAudioModelRuntime
import com.ajayrajesh.musify.audio.engine.MusifyAiRestorationEngine
import com.ajayrajesh.musify.audio.engine.MusifyMasterRack
import com.ajayrajesh.musify.audio.engine.MusifySecondAiHarmonizer
import com.ajayrajesh.musify.audio.engine.OutputFormatNegotiator
import com.ajayrajesh.musify.audio.engine.OutputHardwareOptimizer
import com.ajayrajesh.musify.audio.studio.AutoEqProfile
import com.ajayrajesh.musify.audio.studio.BinauralCrossfeedEngine
import com.ajayrajesh.musify.audio.studio.CrossfeedLevel
import com.ajayrajesh.musify.audio.pitch.PitchPhaseBridge
import com.ajayrajesh.musify.audio.studio.LiveSpectrumAnalyzer
import com.ajayrajesh.musify.audio.studio.MusifyLookaheadLimiter
import com.ajayrajesh.musify.audio.studio.ParametricEqProcessor
import com.ajayrajesh.musify.audio.studio.PcmCrossfadeController
import com.ajayrajesh.musify.audio.studio.PedalboardStudioFxChain
import com.ajayrajesh.musify.model.AudioQuality
import com.ajayrajesh.musify.model.SpatialAudioMode
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.pow
import kotlin.math.sqrt

class DspParams(
    val enabled: Boolean,
    val eqDb: FloatArray = FloatArray(10),
    val preGainDb: Float,
    val bassAmount: Float,
    val bassCutoffHz: Float,
    val exciterAmount: Float,
    val exciterCutoffHz: Float,
    val transientPunch: Float,
    val vocalFocus: Float,
    val width: Float,
    val bassMonoHz: Float,
    val ambience: Float,
    val compThresholdDb: Float,
    val compRatio: Float,
    val compAttackMs: Float,
    val compReleaseMs: Float,
    val compMakeupDb: Float,
    val bitrateKbps: Int = 160,
    val noiseShaping: Boolean = true,
    val fxReverbMix: Float = 0f,
    val fxOrbital8D: Boolean = false,
    val fxOrbitalSpeakerFlow: Boolean = false,
    val fxOrbitalSpeedHz: Float = 0.16f,
    val fxSpatialDimension: Int = 8,
    val fxLofiWarmth: Float = 0f,
    val aiIntensity: Float = 0.85f,
    val normalizeLoudness: Boolean = true,
    val qualityTier: AudioQuality = AudioQuality.LOSSLESS_DAC,
    val spatialMode: SpatialAudioMode = SpatialAudioMode.OFF
) {
    companion object {
        val BYPASS = DspParams(
            enabled = false,
            eqDb = FloatArray(10),
            preGainDb = 0f,
            bassAmount = 0f,
            bassCutoffHz = 95f,
            exciterAmount = 0f,
            exciterCutoffHz = 6200f,
            transientPunch = 0f,
            vocalFocus = 0f,
            width = 1f,
            bassMonoHz = 110f,
            ambience = 0f,
            compThresholdDb = 0f,
            compRatio = 1f,
            compAttackMs = 10f,
            compReleaseMs = 100f,
            compMakeupDb = 0f,
            bitrateKbps = 160,
            noiseShaping = true,
            fxReverbMix = 0f,
            fxOrbital8D = false,
            fxOrbitalSpeakerFlow = false,
            fxOrbitalSpeedHz = 0.16f,
            fxSpatialDimension = 8,
            fxLofiWarmth = 0f,
            aiIntensity = 0f,
            normalizeLoudness = false,
            qualityTier = AudioQuality.HIGH
        )
    }
}

/**
 * Musify High-Resolution 64-bit Internal Audio Processor (v1.5.0+37).
 *
 * - Accepts 16-bit Int, 24-bit Packed LE, and 32-bit Float PCM inputs.
 * - Processes every sample in 64-bit float with non-blocking off-callback neural lookahead.
 * - Negotiates 24-bit Packed -> 32-bit Float -> 16-bit Int strictly in Lossless mode.
 * - Bit-exact pass-through on bypass when integer input and output encodings match.
 */
@OptIn(UnstableApi::class)
class MusifyDspProcessor : BaseAudioProcessor() {

    private val pendingParams = AtomicReference<Pair<DspParams, HardwareCalibration>?>(null)
    private val pendingTrackReset = AtomicBoolean(false)

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var negotiatedEncodingOverride: Int = 0

    private var active: DspParams = DspParams.BYPASS
    private var wet: Double = 0.0

    private var sampleRate: Int = 48_000
    private var channels: Int = 2
    private var inputEncoding: Int = C.ENCODING_PCM_16BIT
    private var outputEncoding: Int = C.ENCODING_PCM_16BIT
    private var floatInput: Boolean = false

    private val rack = MusifyMasterRack()
    val neuralMaster: MusifyAiRestorationEngine get() = rack.firstAi
    val liteRtRuntime: LiteRtAudioModelRuntime get() = rack.liteRtRuntime
    val secondAi: MusifySecondAiHarmonizer get() = rack.secondAi
    private val frame = DoubleArray(2)
    private var preGain: Double = 1.0

    @Volatile
    var liveEnergy: Float = 0f
        private set

    @Volatile
    var liveBassPulse: Float = 0f
        private set

    @Volatile
    var liveMidPulse: Float = 0f
        private set

    @Volatile
    var liveTreblePulse: Float = 0f
        private set

    @Volatile
    var liveBeatHit: Float = 0f
        private set

    private var lowPassMeter = 0.0
    private var midPassMeter = 0.0
    private var bassSlowFloor = 0.0f
    private var midSlowFloor = 0.0f
    private var smoothedDryRms: Double = 0.0
    private var smoothedWetRms: Double = 0.0
    private var abGainMatchLinear: Double = 1.0
    private val silenceWatchdog = DspSilenceSelfHealWatchdog()
    private var lastParamsSignature: Int = 0

    // Phase 2 Studio DSP Engine v2 stages (zero-GC on audio callback)
    private val binauralCrossfeed = BinauralCrossfeedEngine()
    private val autoEqProcessor = ParametricEqProcessor()
    private val lookaheadLimiter = MusifyLookaheadLimiter()
    val pcmCrossfade = PcmCrossfadeController()
    val pedalboardFx = PedalboardStudioFxChain()

    // Pre-allocated mono analysis frame for consumer-gated Basic Pitch tracking (0% idle CPU)
    private val pitchFrameBuf = FloatArray(1024)
    private var pitchFramePos: Int = 0

    private val pendingAutoEqProfile = AtomicReference<Pair<Boolean, AutoEqProfile?>>(false to null)
    private val pendingCrossfeed = AtomicReference<Triple<CrossfeedLevel, Boolean, Double>?>(null)

    @Volatile
    private var lookaheadLimiterEnabled: Boolean = true

    @Volatile
    var liveLimiterGainReductionDb: Float = 0f
        private set

    @Volatile
    var activeAutoEqProfileName: String? = null
        private set

    @Volatile
    var activeCrossfeedLevel: CrossfeedLevel = CrossfeedLevel.OFF
        private set

    /** Number of times the DSP watchdog detected silent/poisoned wet output and self-healed. */
    @Volatile
    var silenceHealCount: Int = 0
        private set

    /** True while clean dry passthrough is enforced after a mid-song DSP silence/NaN fault. */
    @Volatile
    var silenceAutoBypassActive: Boolean = false
        private set

    fun setAppContext(context: Context) {
        appContext = context.applicationContext
    }

    fun setParams(params: DspParams, calibration: HardwareCalibration = OutputHardwareOptimizer.currentCalibration()) {
        pendingParams.set(params to calibration)
    }

    /** Optional override used in JVM unit tests or HAL fallback recovery. */
    fun setOutputEncodingOverride(encoding: Int) {
        negotiatedEncodingOverride = encoding
    }

    fun currentOutputEncoding(): Int = outputEncoding

    /** Applies (or clears with `null`) an AutoEQ headphone correction profile cleanly on the audio thread. */
    fun setAutoEqProfile(profile: AutoEqProfile?) {
        activeAutoEqProfileName = profile?.name
        pendingAutoEqProfile.set(true to profile)
    }

    /** Configures Bauer `bs2b` headphone crossfeed and procedural Woodworth HRTF virtual monitors. */
    fun setHeadphoneCrossfeed(
        level: CrossfeedLevel,
        binauralVirtualMonitors: Boolean = false,
        stereoWidth: Double = 1.0
    ) {
        activeCrossfeedLevel = level
        pendingCrossfeed.set(Triple(level, binauralVirtualMonitors, stereoWidth))
    }

    /** Toggles the 8 ms lookahead soft-knee brickwall limiter at the final DSP output stage. */
    fun setLookaheadLimiterEnabled(enabled: Boolean) {
        lookaheadLimiterEnabled = enabled
    }

    fun tryInitializeLiteRtModel(context: Context): Boolean {
        appContext = context.applicationContext
        val loaded = rack.liteRtRuntime.tryLoadBundledAssetModel(context)
        if (loaded) {
            rack.startNeuralSchedulerIfModelReady()
        }
        return loaded
    }

    fun notifyTrackChanged() {
        pendingTrackReset.set(true)
        silenceAutoBypassActive = false
        silenceWatchdog.reset()
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val enc = inputAudioFormat.encoding
        if (enc != C.ENCODING_PCM_16BIT && enc != C.ENCODING_PCM_24BIT && enc != C.ENCODING_PCM_FLOAT) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        if (inputAudioFormat.channelCount !in 1..2) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        sampleRate = inputAudioFormat.sampleRate.coerceAtLeast(8_000)
        channels = inputAudioFormat.channelCount
        inputEncoding = enc
        floatInput = (enc == C.ENCODING_PCM_FLOAT)

        rack.configure(sampleRate)
        binauralCrossfeed.configure(sampleRate)
        autoEqProcessor.configure(sampleRate)
        lookaheadLimiter.configure(sampleRate)
        pcmCrossfade.configure(sampleRate)
        pedalboardFx.configure(sampleRate)

        val pair = pendingParams.getAndSet(null)
        applyParams(pair?.first ?: active, pair?.second ?: OutputHardwareOptimizer.currentCalibration())

        val inputBitLabel = when (enc) {
            C.ENCODING_PCM_24BIT -> "24-bit Packed PCM"
            C.ENCODING_PCM_FLOAT -> "32-bit Float PCM"
            else -> "16-bit Int PCM"
        }
        MusifyNeuralCore.updateDecodedFormat(sampleRate, channels, floatInput, inputBitLabel)
        MusifyNeuralCore.clearConfirmedAudioTrack()

        val losslessActive = active.qualityTier == AudioQuality.LOSSLESS_DAC
        val overrideEnc = negotiatedEncodingOverride
        if (overrideEnc == C.ENCODING_PCM_16BIT || overrideEnc == C.ENCODING_PCM_24BIT || overrideEnc == C.ENCODING_PCM_FLOAT) {
            outputEncoding = overrideEnc
        } else {
            val negotiated = OutputFormatNegotiator.negotiate(
                context = appContext,
                sourceSampleRateHz = sampleRate,
                channels = channels,
                losslessMode = losslessActive
            )
            outputEncoding = negotiated.encoding
            MusifyNeuralCore.updateNegotiatedOutput(negotiated)
        }

        // Preserve input sample rate inside Media3 callback to avoid clock/position drift;
        // 44.1 kHz Kaiser-sinc resampling runs in the full-track Lossless FLAC pipeline.
        return AudioProcessor.AudioFormat(sampleRate, channels, outputEncoding)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (pendingTrackReset.getAndSet(false)) {
            rack.reset()
            binauralCrossfeed.reset()
            autoEqProcessor.reset()
            lookaheadLimiter.reset()
            pedalboardFx.reset()
            silenceAutoBypassActive = false
            silenceWatchdog.reset()
        }
        pendingParams.getAndSet(null)?.let { applyParams(it.first, it.second) }
        val eqUpdate = pendingAutoEqProfile.getAndSet(false to null)
        if (eqUpdate.first) {
            autoEqProcessor.setProfile(eqUpdate.second)
            silenceAutoBypassActive = false
            silenceWatchdog.reset()
        }
        pendingCrossfeed.getAndSet(null)?.let { (cfLevel, binauralOn, cfWidth) ->
            binauralCrossfeed.updateSettings(
                crossfeedLevel = cfLevel,
                binauralEnabled = binauralOn,
                width = cfWidth
            )
            silenceAutoBypassActive = false
            silenceWatchdog.reset()
        }

        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return

        val bytesPerSampleIn = when (inputEncoding) {
            C.ENCODING_PCM_FLOAT -> 4
            C.ENCODING_PCM_24BIT -> 3
            else -> 2
        }
        val bytesPerSampleOut = when (outputEncoding) {
            C.ENCODING_PCM_FLOAT -> 4
            C.ENCODING_PCM_24BIT -> 3
            else -> 2
        }

        val bytesPerFrame = bytesPerSampleIn * channels
        // Process every whole frame. A trailing partial frame (not expected from Media3) is consumed at the
        // end of this method. Do NOT discard the whole buffer because of it: that would drop audible audio.
        val frameCount = remaining / bytesPerFrame
        if (frameCount <= 0) {
            inputBuffer.position(inputBuffer.limit())
            return
        }

        val outSize = frameCount * channels * bytesPerSampleOut
        val out = replaceOutputBuffer(outSize).order(ByteOrder.LITTLE_ENDIAN)
        val inBuf = inputBuffer.order(ByteOrder.LITTLE_ENDIAN)

        val startNs = System.nanoTime()
        val inputStartPos = inBuf.position()
        val rackEffectsActive = active.enabled &&
            active.spatialMode != SpatialAudioMode.OFF &&
            !MusifyNeuralCore.autoBypassActive
        val studioEffectsActive = !autoEqProcessor.canBypass() || binauralCrossfeed.isActive() || pedalboardFx.isAnyEffectActive()
        val anyActive = (rackEffectsActive || studioEffectsActive) && !silenceAutoBypassActive
        val spectrumConsumersActive = LiveSpectrumAnalyzer.hasConsumers
        val pitchConsumersActive = PitchPhaseBridge.hasConsumers
        val limiterActive = lookaheadLimiterEnabled && anyActive
        val targetWet = if (anyActive) 1.0 else 0.0
        val wetStep = 1.0 / (sampleRate * 0.025).coerceAtLeast(1.0)
        val safePreGain = safeFinite(preGain).coerceIn(0.0625, 16.0)

        var sumSq = 0.0
        var drySumSq = 0.0
        var bassSq = 0.0
        var midSq = 0.0
        var trebleSq = 0.0
        var nonFiniteWetCount = 0

        for (i in 0 until frameCount) {
            var raw16L: Short = 0
            var raw16R: Short = 0
            var raw24L = 0
            var raw24R = 0
            val dryL: Double
            val dryR: Double

            when (inputEncoding) {
                C.ENCODING_PCM_FLOAT -> {
                    dryL = readFloatSample(inBuf)
                    dryR = if (channels == 2) readFloatSample(inBuf) else dryL
                }
                C.ENCODING_PCM_24BIT -> {
                    raw24L = readPcm24LeRaw(inBuf)
                    dryL = raw24L.toDouble() / 8_388_608.0
                    if (channels == 2) {
                        raw24R = readPcm24LeRaw(inBuf)
                        dryR = raw24R.toDouble() / 8_388_608.0
                    } else {
                        raw24R = raw24L
                        dryR = dryL
                    }
                }
                else -> {
                    raw16L = inBuf.short
                    dryL = raw16L / 32768.0
                    if (channels == 2) {
                        raw16R = inBuf.short
                        dryR = raw16R / 32768.0
                    } else {
                        raw16R = raw16L
                        dryR = dryL
                    }
                }
            }

            if (silenceAutoBypassActive) {
                wet = 0.0
            } else if (wet < targetWet) {
                wet = (wet + wetStep).coerceAtMost(targetWet)
            } else if (wet > targetWet) {
                wet = (wet - wetStep).coerceAtLeast(targetWet)
            }

            val bypass = wet <= 0.0001 && !pcmCrossfade.isFading()
            var outL: Double
            var outR: Double

            if (wet <= 0.0001) {
                outL = dryL
                outR = dryR
            } else {
                frame[0] = dryL * safePreGain
                frame[1] = dryR * safePreGain
                if (binauralCrossfeed.isActive()) {
                    binauralCrossfeed.processFrame(frame)
                }
                if (rackEffectsActive) {
                    rack.processPreEq(frame)
                    rack.processPostEq(frame)
                }
                if (!autoEqProcessor.canBypass()) {
                    autoEqProcessor.processFrame(frame)
                }
                if (pedalboardFx.isAnyEffectActive()) {
                    pedalboardFx.processFrame(frame)
                }
                if (limiterActive) {
                    lookaheadLimiter.processFrame(frame)
                }
                val wetL = frame[0]
                val wetR = frame[1]
                if (!wetL.isFinite() || !wetR.isFinite()) {
                    nonFiniteWetCount++
                    outL = dryL
                    outR = dryR
                } else {
                    outL = safeFinite(dryL + (wetL - dryL) * wet).coerceIn(-1.0, 1.0)
                    outR = safeFinite(dryR + (wetR - dryR) * wet).coerceIn(-1.0, 1.0)
                }
            }

            if (pcmCrossfade.isFading() || pcmCrossfade.currentGain < 0.9999) {
                frame[0] = outL
                frame[1] = outR
                pcmCrossfade.applyFrame(frame)
                outL = safeFinite(frame[0]).coerceIn(-1.0, 1.0)
                outR = safeFinite(frame[1]).coerceIn(-1.0, 1.0)
            }

            val dryMono = (dryL + dryR) * 0.5
            drySumSq += dryMono * dryMono
            val mono = (outL + outR) * 0.5
            sumSq += mono * mono
            if (spectrumConsumersActive) {
                LiveSpectrumAnalyzer.acceptMonoSample(mono, sampleRate)
            }
            if (pitchConsumersActive) {
                pitchFrameBuf[pitchFramePos++] = safeFloat(mono)
                if (pitchFramePos >= pitchFrameBuf.size) {
                    pitchFramePos = 0
                    PitchPhaseBridge.observeMonoFrame(pitchFrameBuf, sampleRate)
                }
            }
            lowPassMeter = safeFinite(lowPassMeter + (mono - lowPassMeter) * 0.032)
            midPassMeter = safeFinite(midPassMeter + (mono - midPassMeter) * 0.24)
            val midSample = midPassMeter - lowPassMeter
            val trebleSample = mono - midPassMeter
            bassSq += lowPassMeter * lowPassMeter
            midSq += midSample * midSample
            trebleSq += trebleSample * trebleSample

            val monoOut = if (channels == 1) (outL + outR) * 0.5 else outL
            when (outputEncoding) {
                C.ENCODING_PCM_24BIT -> {
                    if (bypass && inputEncoding == C.ENCODING_PCM_24BIT) {
                        writePcm24Le(out, raw24L)
                        if (channels == 2) writePcm24Le(out, raw24R)
                    } else {
                        writePcm24Le(out, rack.quantize24Bit(monoOut, false))
                        if (channels == 2) writePcm24Le(out, rack.quantize24Bit(outR, true))
                    }
                }
                C.ENCODING_PCM_FLOAT -> {
                    out.putFloat(safeFloat(monoOut))
                    if (channels == 2) out.putFloat(safeFloat(outR))
                }
                else -> {
                    if (bypass && inputEncoding == C.ENCODING_PCM_16BIT) {
                        out.putShort(raw16L)
                        if (channels == 2) out.putShort(raw16R)
                    } else {
                        out.putShort(rack.quantize16Bit(monoOut, false))
                        if (channels == 2) out.putShort(rack.quantize16Bit(outR, true))
                    }
                }
            }
        }

        val bufDryRms = safeFinite(sqrt((drySumSq / frameCount).coerceAtLeast(0.0)))
        var bufWetRms = safeFinite(sqrt((sumSq / frameCount).coerceAtLeast(0.0)))

        // Real-time DSP silence / NaN self-heal watchdog: if audible dry audio collapses to silence
        // (or non-finite bursts hit), immediately reset the rack, engage dry passthrough, and
        // rewrite THIS buffer from dry input so not even one chunk stays silent.
        liveLimiterGainReductionDb = if (limiterActive) lookaheadLimiter.currentGainReductionDb else 0f

        if (anyActive && !pcmCrossfade.isFading() && pcmCrossfade.currentGain > 0.85 &&
            silenceWatchdog.observeBuffer(bufDryRms, bufWetRms, frameCount, sampleRate, nonFiniteWetCount)
        ) {
            rack.reset()
            binauralCrossfeed.reset()
            autoEqProcessor.reset()
            lookaheadLimiter.reset()
            pedalboardFx.reset()
            wet = 0.0
            silenceAutoBypassActive = true
            silenceHealCount++
            resetMeterState()
            out.clear()
            inBuf.position(inputStartPos)
            val healedStats = writeDryFallbackBuffer(inBuf, out, frameCount)
            bufWetRms = healedStats.rms
            bassSq = healedStats.bassSq
            midSq = healedStats.midSq
            trebleSq = healedStats.trebleSq
        }

        inputBuffer.position(inputBuffer.limit())

        if (anyActive && !silenceAutoBypassActive && bufDryRms > 0.005 && bufWetRms > 0.005) {
            smoothedDryRms = safeFinite(if (smoothedDryRms == 0.0) bufDryRms else smoothedDryRms * 0.92 + bufDryRms * 0.08)
            smoothedWetRms = safeFinite(if (smoothedWetRms == 0.0) bufWetRms else smoothedWetRms * 0.92 + bufWetRms * 0.08)
            if (smoothedDryRms > 0.005) {
                abGainMatchLinear = safeFinite(smoothedWetRms / smoothedDryRms).coerceIn(0.70, 1.45)
            }
        }

        val rms = safeFloat(bufWetRms).coerceIn(0f, 1f)
        val bassNorm = safeFloat(sqrt((bassSq / frameCount).coerceAtLeast(0.0)) * 3.0).coerceIn(0f, 1f)
        val midNorm = safeFloat(sqrt((midSq / frameCount).coerceAtLeast(0.0)) * 3.2).coerceIn(0f, 1f)
        val trebleNorm = safeFloat(sqrt((trebleSq / frameCount).coerceAtLeast(0.0)) * 3.6).coerceIn(0f, 1f)

        liveEnergy = (safeFloat(liveEnergy.toDouble()) * 0.65f + (rms * 2.2f).coerceIn(0f, 1f) * 0.35f).coerceIn(0f, 1f)
        liveBassPulse = (safeFloat(liveBassPulse.toDouble()) * 0.56f + bassNorm * 0.44f).coerceIn(0f, 1f)
        liveMidPulse = (safeFloat(liveMidPulse.toDouble()) * 0.60f + midNorm * 0.40f).coerceIn(0f, 1f)
        liveTreblePulse = (safeFloat(liveTreblePulse.toDouble()) * 0.58f + trebleNorm * 0.42f).coerceIn(0f, 1f)

        // Real-time beat-onset transient detector: spikes crisply on kicks & snares above moving floor
        val prevBassFloor = safeFloat(bassSlowFloor.toDouble())
        val prevMidFloor = safeFloat(midSlowFloor.toDouble())
        bassSlowFloor = if (prevBassFloor == 0f) bassNorm else prevBassFloor * 0.90f + bassNorm * 0.10f
        midSlowFloor = if (prevMidFloor == 0f) midNorm else prevMidFloor * 0.90f + midNorm * 0.10f
        val bassFlux = ((bassNorm - bassSlowFloor * 1.07f) * 3.8f).coerceIn(0f, 1f)
        val midFlux = ((midNorm - midSlowFloor * 1.12f) * 1.5f).coerceIn(0f, 1f)
        val onset = (bassFlux + midFlux * 0.45f).coerceIn(0f, 1f)
        liveBeatHit = maxOf(onset, safeFloat(liveBeatHit.toDouble()) * 0.72f).coerceIn(0f, 1f)

        out.flip()
        MusifyNeuralCore.recordBufferMetrics(System.nanoTime() - startNs, frameCount, sampleRate)
    }

    private data class DryFallbackStats(
        val rms: Double,
        val bassSq: Double,
        val midSq: Double,
        val trebleSq: Double
    )

    private fun writeDryFallbackBuffer(inBuf: ByteBuffer, out: ByteBuffer, frameCount: Int): DryFallbackStats {
        var sumSq = 0.0
        var bassSq = 0.0
        var midSq = 0.0
        var trebleSq = 0.0
        for (i in 0 until frameCount) {
            var raw16L: Short = 0
            var raw16R: Short = 0
            var raw24L = 0
            var raw24R = 0
            val dryL: Double
            val dryR: Double
            when (inputEncoding) {
                C.ENCODING_PCM_FLOAT -> {
                    dryL = readFloatSample(inBuf)
                    dryR = if (channels == 2) readFloatSample(inBuf) else dryL
                }
                C.ENCODING_PCM_24BIT -> {
                    raw24L = readPcm24LeRaw(inBuf)
                    dryL = raw24L.toDouble() / 8_388_608.0
                    if (channels == 2) {
                        raw24R = readPcm24LeRaw(inBuf)
                        dryR = raw24R.toDouble() / 8_388_608.0
                    } else {
                        raw24R = raw24L
                        dryR = dryL
                    }
                }
                else -> {
                    raw16L = inBuf.short
                    dryL = raw16L / 32768.0
                    if (channels == 2) {
                        raw16R = inBuf.short
                        dryR = raw16R / 32768.0
                    } else {
                        raw16R = raw16L
                        dryR = dryL
                    }
                }
            }
            val mono = (dryL + dryR) * 0.5
            sumSq += mono * mono
            lowPassMeter = safeFinite(lowPassMeter + (mono - lowPassMeter) * 0.032)
            midPassMeter = safeFinite(midPassMeter + (mono - midPassMeter) * 0.24)
            val midSample = midPassMeter - lowPassMeter
            val trebleSample = mono - midPassMeter
            bassSq += lowPassMeter * lowPassMeter
            midSq += midSample * midSample
            trebleSq += trebleSample * trebleSample

            when (outputEncoding) {
                C.ENCODING_PCM_24BIT -> {
                    if (inputEncoding == C.ENCODING_PCM_24BIT) {
                        writePcm24Le(out, raw24L)
                        if (channels == 2) writePcm24Le(out, raw24R)
                    } else {
                        writePcm24Le(out, (dryL.coerceIn(-1.0, 1.0) * 8_388_607.0).toInt())
                        if (channels == 2) writePcm24Le(out, (dryR.coerceIn(-1.0, 1.0) * 8_388_607.0).toInt())
                    }
                }
                C.ENCODING_PCM_FLOAT -> {
                    out.putFloat(safeFloat(dryL))
                    if (channels == 2) out.putFloat(safeFloat(dryR))
                }
                else -> {
                    if (inputEncoding == C.ENCODING_PCM_16BIT) {
                        out.putShort(raw16L)
                        if (channels == 2) out.putShort(raw16R)
                    } else {
                        out.putShort((dryL.coerceIn(-1.0, 1.0) * 32_767.0).toInt().toShort())
                        if (channels == 2) out.putShort((dryR.coerceIn(-1.0, 1.0) * 32_767.0).toInt().toShort())
                    }
                }
            }
        }
        return DryFallbackStats(
            rms = safeFinite(sqrt((sumSq / frameCount).coerceAtLeast(0.0))),
            bassSq = safeFinite(bassSq),
            midSq = safeFinite(midSq),
            trebleSq = safeFinite(trebleSq)
        )
    }

    private fun resetMeterState() {
        liveEnergy = 0f
        liveBassPulse = 0f
        liveMidPulse = 0f
        liveTreblePulse = 0f
        liveBeatHit = 0f
        lowPassMeter = 0.0
        midPassMeter = 0.0
        bassSlowFloor = 0.0f
        midSlowFloor = 0.0f
        smoothedDryRms = 0.0
        smoothedWetRms = 0.0
        abGainMatchLinear = 1.0
    }

    private fun safeFinite(x: Double): Double =
        if (x.isFinite()) x else 0.0

    private fun safeFloat(x: Double): Float =
        if (!x.isFinite()) 0f else x.coerceIn(-1.0, 1.0).toFloat()

    private fun readFloatSample(buf: ByteBuffer): Double {
        val v = buf.float.toDouble()
        return if (v.isNaN() || v.isInfinite()) 0.0 else v.coerceIn(-1.0, 1.0)
    }

    private fun readPcm24LeRaw(buf: ByteBuffer): Int {
        val b0 = buf.get().toInt() and 0xFF
        val b1 = buf.get().toInt() and 0xFF
        val b2 = buf.get().toInt() // signed byte preserves 24-bit sign bit
        return (b2 shl 16) or (b1 shl 8) or b0
    }

    private fun writePcm24Le(out: ByteBuffer, q24: Int) {
        out.put((q24 and 0xFF).toByte())
        out.put(((q24 ushr 8) and 0xFF).toByte())
        out.put(((q24 ushr 16) and 0xFF).toByte())
    }

    private fun applyParams(params: DspParams, calibration: HardwareCalibration = OutputHardwareOptimizer.currentCalibration()) {
        val signature = computeParamsSignature(params)
        if (signature != lastParamsSignature) {
            lastParamsSignature = signature
            silenceAutoBypassActive = false
            silenceWatchdog.reset()
        }
        active = params
        val clampedPreGainDb = params.preGainDb.toDouble().takeIf { it.isFinite() }?.coerceIn(-24.0, 24.0) ?: 0.0
        preGain = safeFinite(10.0.pow(clampedPreGainDb / 20.0)).coerceIn(0.0625, 16.0)
        rack.updateParams(params, calibration)
        if (!params.enabled || params.spatialMode == SpatialAudioMode.OFF) {
            wet = 0.0
            rack.reset()
            silenceAutoBypassActive = false
            silenceWatchdog.reset()
        }
    }

    private fun computeParamsSignature(params: DspParams): Int {
        var h = params.enabled.hashCode()
        h = 31 * h + params.spatialMode.hashCode()
        h = 31 * h + params.qualityTier.hashCode()
        h = 31 * h + params.preGainDb.toBits()
        h = 31 * h + params.bassAmount.toBits()
        h = 31 * h + params.exciterAmount.toBits()
        h = 31 * h + params.aiIntensity.toBits()
        h = 31 * h + params.normalizeLoudness.hashCode()
        h = 31 * h + params.bitrateKbps
        h = 31 * h + params.noiseShaping.hashCode()
        h = 31 * h + params.bassMonoHz.toBits()
        h = 31 * h + params.compThresholdDb.toBits()
        h = 31 * h + params.compRatio.toBits()
        h = 31 * h + params.compMakeupDb.toBits()
        h = 31 * h + params.eqDb.contentHashCode()
        return h
    }

    override fun onFlush() {
        rack.reset()
        binauralCrossfeed.reset()
        autoEqProcessor.reset()
        lookaheadLimiter.reset()
        liveLimiterGainReductionDb = 0f
        pitchFramePos = 0
        silenceAutoBypassActive = false
        silenceWatchdog.reset()
        resetMeterState()
    }

    override fun onReset() {
        rack.reset()
        binauralCrossfeed.reset()
        autoEqProcessor.reset()
        lookaheadLimiter.reset()
        pcmCrossfade.resetToUnity()
        liveLimiterGainReductionDb = 0f
        pitchFramePos = 0
        wet = 0.0
        silenceAutoBypassActive = false
        silenceWatchdog.reset()
        resetMeterState()
    }
}
