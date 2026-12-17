package com.ajayrajesh.musify.audio

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.ajayrajesh.musify.audio.core.MusifyNeuralCore
import com.ajayrajesh.musify.audio.engine.HardwareCalibration
import com.ajayrajesh.musify.audio.engine.MusifyMasterRack
import com.ajayrajesh.musify.audio.engine.OutputHardwareOptimizer
import com.ajayrajesh.musify.audio.engine.MusifySecondAiHarmonizer
import com.ajayrajesh.musify.audio.engine.MusifyAiRestorationEngine
import com.ajayrajesh.musify.model.AudioQuality
import com.ajayrajesh.musify.model.SpatialAudioMode
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.pow
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.math.tanh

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
 * Musify 64-bit internal Zero-EQ Studio Audio Processor.
 * Processes in 64-bit floating point and emits noise-shaped 16-bit PCM so it composes with
 * Media3's built-in speed/pitch (Sonic) and silence-skipping processors.
 */
@OptIn(UnstableApi::class)
class MusifyDspProcessor : BaseAudioProcessor() {

    private val pendingParams = AtomicReference<Pair<DspParams, HardwareCalibration>?>(null)
    private val pendingTrackReset = java.util.concurrent.atomic.AtomicBoolean(false)
    private var active: DspParams = DspParams.BYPASS
    private var wet: Double = 0.0

    private var sampleRate: Int = 48000
    private var channels: Int = 2
    private var floatInput: Boolean = false

    private val rack = MusifyMasterRack()
    val neuralMaster: MusifyAiRestorationEngine get() = rack.firstAi
    val liteRtRuntime: com.ajayrajesh.musify.audio.engine.LiteRtAudioModelRuntime get() = rack.liteRtRuntime
    val secondAi: MusifySecondAiHarmonizer get() = rack.secondAi
    private val frame = DoubleArray(2)
    private var preGain: Double = 1.0

    // Real-time beat/energy telemetry for the UI visualizer (zero GC allocations)
    @Volatile
    var liveEnergy: Float = 0f
        private set

    @Volatile
    var liveBassPulse: Float = 0f
        private set

    private var lowPassMeter = 0.0
    private var smoothedDryRms: Double = 0.0
    private var smoothedWetRms: Double = 0.0
    private var abGainMatchLinear: Double = 1.0

    fun setParams(params: DspParams, calibration: HardwareCalibration = OutputHardwareOptimizer.currentCalibration()) {
        pendingParams.set(params to calibration)
    }

    fun tryInitializeLiteRtModel(context: Context): Boolean {
        val loaded = rack.liteRtRuntime.tryLoadBundledAssetModel(context)
        if (loaded) {
            rack.startNeuralSchedulerIfModelReady()
        }
        return loaded
    }

    fun notifyTrackChanged() {
        pendingTrackReset.set(true)
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val enc = inputAudioFormat.encoding
        if (enc != C.ENCODING_PCM_16BIT && enc != C.ENCODING_PCM_FLOAT) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        // The rack is stereo. Anything else (e.g. 5.1) is passed through untouched.
        if (inputAudioFormat.channelCount !in 1..2) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        sampleRate = inputAudioFormat.sampleRate.coerceAtLeast(8000)
        channels = inputAudioFormat.channelCount
        floatInput = (enc == C.ENCODING_PCM_FLOAT)

        rack.configure(sampleRate)
        MusifyNeuralCore.updateDecodedFormat(sampleRate, channels, floatInput)
        val pair = pendingParams.getAndSet(null)
        applyParams(pair?.first ?: active, pair?.second ?: OutputHardwareOptimizer.currentCalibration())

        // IMPORTANT: output must stay 16-bit PCM. Media3's DefaultAudioProcessorChain appends
        // SonicAudioProcessor (speed/pitch) and SilenceSkippingAudioProcessor AFTER our processor,
        // and both reject anything but 16-bit. Emitting float here made the audio sink fail to
        // configure, so every song loaded but never played.
        return AudioProcessor.AudioFormat(sampleRate, channels, C.ENCODING_PCM_16BIT)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (pendingTrackReset.getAndSet(false)) { rack.reset() }
        pendingParams.getAndSet(null)?.let { applyParams(it.first, it.second) }

        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return

        val bytesPerSampleIn = if (floatInput) 4 else 2
        val frameCount = remaining / (bytesPerSampleIn * channels)
        if (frameCount <= 0) {
            // Partial frame: drop it so the sink never spins on bytes we can't consume.
            inputBuffer.position(inputBuffer.limit())
            return
        }

        // 16-bit PCM output (2 bytes per sample)
        val outSize = frameCount * channels * 2
        val out = replaceOutputBuffer(outSize).order(ByteOrder.LITTLE_ENDIAN)
        val inBuf = inputBuffer.order(ByteOrder.LITTLE_ENDIAN)

        val startNs = System.nanoTime()
        val abCompare = false
        val anyActive = active.enabled &&
            active.spatialMode != SpatialAudioMode.OFF &&
            !MusifyNeuralCore.autoBypassActive
        val targetWet = if (anyActive) 1.0 else 0.0
        val wetStep = 1.0 / (sampleRate * 0.025).coerceAtLeast(1.0)
        val abTrim = if (abCompare) abGainMatchLinear else 1.0

        var sumSq = 0.0
        var drySumSq = 0.0
        var bassSq = 0.0

        for (i in 0 until frameCount) {
            var rawL: Short = 0
            var rawR: Short = 0
            val dryL: Double
            val dryR: Double
            if (floatInput) {
                dryL = readFloatSample(inBuf)
                dryR = if (channels == 2) readFloatSample(inBuf) else dryL
            } else {
                rawL = inBuf.short
                dryL = rawL / 32768.0
                if (channels == 2) {
                    rawR = inBuf.short
                    dryR = rawR / 32768.0
                } else {
                    rawR = rawL
                    dryR = dryL
                }
            }

            if (wet < targetWet) {
                wet = (wet + wetStep).coerceAtMost(targetWet)
            } else if (wet > targetWet) {
                wet = (wet - wetStep).coerceAtLeast(targetWet)
            }

            val outL: Double
            val outR: Double
            val bypass = wet <= 0.0001

            if (bypass) {
                if (abCompare && abs(abTrim - 1.0) > 0.005) {
                    // Loudness-matched Original comparison with transparent peak guard
                    outL = softPeakGuard(dryL * abTrim)
                    outR = softPeakGuard(dryR * abTrim)
                } else {
                    outL = dryL
                    outR = dryR
                }
            } else {
                frame[0] = dryL * preGain
                frame[1] = dryR * preGain

                // Pure Zero-EQ Studio Chain: Hi-Res DC Blocker -> Dual-AI -> Physical Studio Rack
                rack.processPreEq(frame)
                rack.processPostEq(frame)

                outL = dryL + (frame[0] - dryL) * wet
                outR = dryR + (frame[1] - dryR) * wet
            }

            val dryMono = (dryL + dryR) * 0.5
            drySumSq += dryMono * dryMono
            val mono = (outL + outR) * 0.5
            sumSq += mono * mono
            lowPassMeter += (mono - lowPassMeter) * 0.035
            bassSq += lowPassMeter * lowPassMeter

            if (bypass && !floatInput && !abCompare) {
                // Untouched 16-bit source: pass through bit-exactly.
                out.putShort(rawL)
                if (channels == 2) out.putShort(rawR)
            } else {
                out.putShort(rack.quantize16Bit(outL, false))
                if (channels == 2) out.putShort(rack.quantize16Bit(outR, true))
            }
        }

        // Make sure every input byte is consumed.
        inputBuffer.position(inputBuffer.limit())

        val bufDryRms = sqrt(drySumSq / frameCount)
        val bufWetRms = sqrt(sumSq / frameCount)
        if (anyActive && bufDryRms > 0.005 && bufWetRms > 0.005) {
            smoothedDryRms = if (smoothedDryRms == 0.0) bufDryRms else smoothedDryRms * 0.92 + bufDryRms * 0.08
            smoothedWetRms = if (smoothedWetRms == 0.0) bufWetRms else smoothedWetRms * 0.92 + bufWetRms * 0.08
            if (smoothedDryRms > 0.005) {
                abGainMatchLinear = (smoothedWetRms / smoothedDryRms).coerceIn(0.70, 1.45)
            }
        }

        val rms = bufWetRms.toFloat().coerceIn(0f, 1f)
        val bassRms = sqrt(bassSq / frameCount).toFloat().coerceIn(0f, 1f)
        liveEnergy = liveEnergy * 0.65f + (rms * 2.2f).coerceIn(0f, 1f) * 0.35f
        liveBassPulse = liveBassPulse * 0.60f + (bassRms * 2.8f).coerceIn(0f, 1f) * 0.40f

        out.flip()
        MusifyNeuralCore.recordBufferMetrics(System.nanoTime() - startNs, frameCount, sampleRate)
    }

    private fun softPeakGuard(x: Double): Double {
        val ax = abs(x)
        if (ax <= 0.95) return x
        val sign = if (x >= 0.0) 1.0 else -1.0
        return sign * (0.95 + 0.045 * tanh((ax - 0.95) / 0.045))
    }

    private fun readFloatSample(buf: ByteBuffer): Double {
        val v = buf.float.toDouble()
        return if (v.isNaN()) 0.0 else v.coerceIn(-1.0, 1.0)
    }

    private fun applyParams(params: DspParams, calibration: HardwareCalibration = OutputHardwareOptimizer.currentCalibration()) {
        active = params
        preGain = 10.0.pow(params.preGainDb.toDouble() / 20.0)
        rack.updateParams(params, calibration)
        if (!params.enabled || params.spatialMode == SpatialAudioMode.OFF) {
            wet = 0.0
            rack.reset()
        }
    }

    override fun onFlush() {
        rack.reset()
        liveEnergy = 0f
        liveBassPulse = 0f
        smoothedDryRms = 0.0
        smoothedWetRms = 0.0
        abGainMatchLinear = 1.0
    }

    override fun onReset() {
        rack.reset()
        wet = 0.0
        liveEnergy = 0f
        liveBassPulse = 0f
        smoothedDryRms = 0.0
        smoothedWetRms = 0.0
        abGainMatchLinear = 1.0
    }
}
