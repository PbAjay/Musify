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
        if (pendingTrackReset.getAndSet(false)) { rack.reset() }
        pendingParams.getAndSet(null)?.let { applyParams(it.first, it.second) }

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
        val anyActive = active.enabled &&
            active.spatialMode != SpatialAudioMode.OFF &&
            !MusifyNeuralCore.autoBypassActive
        val targetWet = if (anyActive) 1.0 else 0.0
        val wetStep = 1.0 / (sampleRate * 0.025).coerceAtLeast(1.0)

        var sumSq = 0.0
        var drySumSq = 0.0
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

            if (wet < targetWet) {
                wet = (wet + wetStep).coerceAtMost(targetWet)
            } else if (wet > targetWet) {
                wet = (wet - wetStep).coerceAtLeast(targetWet)
            }

            val bypass = wet <= 0.0001
            val outL: Double
            val outR: Double

            if (bypass) {
                outL = dryL
                outR = dryR
            } else {
                frame[0] = dryL * preGain
                frame[1] = dryR * preGain
                rack.processPreEq(frame)
                rack.processPostEq(frame)
                outL = dryL + (frame[0] - dryL) * wet
                outR = dryR + (frame[1] - dryR) * wet
            }

            val dryMono = (dryL + dryR) * 0.5
            drySumSq += dryMono * dryMono
            val mono = (outL + outR) * 0.5
            sumSq += mono * mono
            lowPassMeter += (mono - lowPassMeter) * 0.032
            midPassMeter += (mono - midPassMeter) * 0.24
            val midSample = midPassMeter - lowPassMeter
            val trebleSample = mono - midPassMeter
            bassSq += lowPassMeter * lowPassMeter
            midSq += midSample * midSample
            trebleSq += trebleSample * trebleSample

            when (outputEncoding) {
                C.ENCODING_PCM_24BIT -> {
                    if (bypass && inputEncoding == C.ENCODING_PCM_24BIT) {
                        writePcm24Le(out, raw24L)
                        if (channels == 2) writePcm24Le(out, raw24R)
                    } else {
                        writePcm24Le(out, rack.quantize24Bit(outL, false))
                        if (channels == 2) writePcm24Le(out, rack.quantize24Bit(outR, true))
                    }
                }
                C.ENCODING_PCM_FLOAT -> {
                    out.putFloat(safeFloat(outL))
                    if (channels == 2) out.putFloat(safeFloat(outR))
                }
                else -> {
                    if (bypass && inputEncoding == C.ENCODING_PCM_16BIT) {
                        out.putShort(raw16L)
                        if (channels == 2) out.putShort(raw16R)
                    } else {
                        out.putShort(rack.quantize16Bit(outL, false))
                        if (channels == 2) out.putShort(rack.quantize16Bit(outR, true))
                    }
                }
            }
        }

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
        val bassNorm = (sqrt(bassSq / frameCount).toFloat() * 3.0f).coerceIn(0f, 1f)
        val midNorm = (sqrt(midSq / frameCount).toFloat() * 3.2f).coerceIn(0f, 1f)
        val trebleNorm = (sqrt(trebleSq / frameCount).toFloat() * 3.6f).coerceIn(0f, 1f)

        liveEnergy = liveEnergy * 0.65f + (rms * 2.2f).coerceIn(0f, 1f) * 0.35f
        liveBassPulse = liveBassPulse * 0.56f + bassNorm * 0.44f
        liveMidPulse = liveMidPulse * 0.60f + midNorm * 0.40f
        liveTreblePulse = liveTreblePulse * 0.58f + trebleNorm * 0.42f

        // Real-time beat-onset transient detector: spikes crisply on kicks & snares above moving floor
        bassSlowFloor = if (bassSlowFloor == 0f) bassNorm else bassSlowFloor * 0.90f + bassNorm * 0.10f
        midSlowFloor = if (midSlowFloor == 0f) midNorm else midSlowFloor * 0.90f + midNorm * 0.10f
        val bassFlux = ((bassNorm - bassSlowFloor * 1.07f) * 3.8f).coerceIn(0f, 1f)
        val midFlux = ((midNorm - midSlowFloor * 1.12f) * 1.5f).coerceIn(0f, 1f)
        val onset = (bassFlux + midFlux * 0.45f).coerceIn(0f, 1f)
        liveBeatHit = maxOf(onset, liveBeatHit * 0.72f).coerceIn(0f, 1f)

        out.flip()
        MusifyNeuralCore.recordBufferMetrics(System.nanoTime() - startNs, frameCount, sampleRate)
    }

    private fun safeFloat(x: Double): Float =
        if (x.isNaN() || x.isInfinite()) 0f else x.coerceIn(-1.0, 1.0).toFloat()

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

    override fun onReset() {
        rack.reset()
        wet = 0.0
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
}
