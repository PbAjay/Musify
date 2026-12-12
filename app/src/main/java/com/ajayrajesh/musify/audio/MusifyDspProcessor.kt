package com.ajayrajesh.musify.audio

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.ajayrajesh.musify.audio.engine.MusifyMasterRack
import com.ajayrajesh.musify.audio.engine.NeuralAudioMasterStage
import java.nio.ByteBuffer
import java.nio.ByteOrder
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
    val fxLofiWarmth: Float = 0f,
    val aiIntensity: Float = 0.85f,
    val normalizeLoudness: Boolean = true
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
            fxLofiWarmth = 0f,
            aiIntensity = 0f,
            normalizeLoudness = false
        )
    }
}

/**
 * Musify 64-bit Internal / 32-bit Float PCM Output Zero-EQ Studio Audio Processor.
 */
@OptIn(UnstableApi::class)
class MusifyDspProcessor : BaseAudioProcessor() {

    private val pendingParams = AtomicReference<DspParams?>(null)
    private var active: DspParams = DspParams.BYPASS
    private var wet: Double = 0.0

    private var sampleRate: Int = 48000
    private var channels: Int = 2
    private var floatInput: Boolean = false

    val neuralMaster = NeuralAudioMasterStage()
    private val rack = MusifyMasterRack()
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

    fun setParams(params: DspParams) {
        pendingParams.set(params)
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val enc = inputAudioFormat.encoding
        if (enc != C.ENCODING_PCM_16BIT && enc != C.ENCODING_PCM_FLOAT) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        sampleRate = inputAudioFormat.sampleRate.coerceAtLeast(8000)
        channels = inputAudioFormat.channelCount.coerceIn(1, 2)
        floatInput = (enc == C.ENCODING_PCM_FLOAT)

        neuralMaster.configure(sampleRate)
        rack.configure(sampleRate)
        applyParams(pendingParams.getAndSet(null) ?: active)

        // Output native 32-bit Float PCM directly into Android's AudioTrack mixer (API 26+)
        return AudioProcessor.AudioFormat(sampleRate, channels, C.ENCODING_PCM_FLOAT)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        pendingParams.getAndSet(null)?.let { applyParams(it) }

        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return

        val bytesPerSampleIn = if (floatInput) 4 else 2
        val frameCount = remaining / (bytesPerSampleIn * channels)
        if (frameCount <= 0) return

        // 4 bytes per 32-bit float sample
        val outSize = frameCount * channels * 4
        val out = replaceOutputBuffer(outSize).order(ByteOrder.LITTLE_ENDIAN)
        val inBuf = inputBuffer.order(ByteOrder.LITTLE_ENDIAN)

        val anyActive = active.enabled || active.fxReverbMix > 0.01f || active.fxOrbital8D || active.fxLofiWarmth > 0.01f
        val targetWet = if (anyActive) 1.0 else 0.0
        val wetStep = 1.0 / (sampleRate * 0.025).coerceAtLeast(1.0)

        var sumSq = 0.0
        var bassSq = 0.0

        for (i in 0 until frameCount) {
            val dryL = readSample(inBuf)
            val dryR = if (channels == 2) readSample(inBuf) else dryL

            if (wet < targetWet) {
                wet = (wet + wetStep).coerceAtMost(targetWet)
            } else if (wet > targetWet) {
                wet = (wet - wetStep).coerceAtLeast(targetWet)
            }

            val outL: Double
            val outR: Double

            if (wet <= 0.0001) {
                outL = dryL
                outR = dryR
            } else {
                frame[0] = dryL * preGain
                frame[1] = dryR * preGain

                // Pure Zero-EQ Studio Chain: Hi-Res DC Blocker -> Real-Time AI Mastering -> Physical Studio Rack
                rack.processPreEq(frame)
                neuralMaster.processStereo(frame)
                rack.processPostEq(frame)

                outL = dryL + (frame[0] - dryL) * wet
                outR = dryR + (frame[1] - dryR) * wet
            }

            val mono = (outL + outR) * 0.5
            sumSq += mono * mono
            lowPassMeter += (mono - lowPassMeter) * 0.035
            bassSq += lowPassMeter * lowPassMeter

            out.putFloat(outL.toFloat().coerceIn(-1.0f, 1.0f))
            if (channels == 2) {
                out.putFloat(outR.toFloat().coerceIn(-1.0f, 1.0f))
            }
        }

        val rms = sqrt(sumSq / frameCount).toFloat().coerceIn(0f, 1f)
        val bassRms = sqrt(bassSq / frameCount).toFloat().coerceIn(0f, 1f)
        liveEnergy = liveEnergy * 0.65f + (rms * 2.2f).coerceIn(0f, 1f) * 0.35f
        liveBassPulse = liveBassPulse * 0.60f + (bassRms * 2.8f).coerceIn(0f, 1f) * 0.40f

        out.flip()
    }

    private fun readSample(buf: ByteBuffer): Double {
        return if (floatInput) {
            buf.float.toDouble().coerceIn(-1.0, 1.0)
        } else {
            buf.short.toDouble() / 32768.0
        }
    }

    private fun applyParams(params: DspParams) {
        active = params
        preGain = 10.0.pow(params.preGainDb.toDouble() / 20.0)
        neuralMaster.setMasterConfig(
            enabled = params.enabled && params.aiIntensity > 0.01f,
            aiIntensity = params.aiIntensity,
            bassBias = params.bassAmount,
            airBias = params.exciterAmount,
            punchBias = params.transientPunch,
            vocalBias = params.vocalFocus,
            widthBias = params.width,
            normalizeLoudness = params.normalizeLoudness
        )
        rack.updateParams(params)
    }

    override fun onFlush() {
        neuralMaster.reset()
        rack.reset()
        liveEnergy = 0f
        liveBassPulse = 0f
    }

    override fun onReset() {
        neuralMaster.reset()
        rack.reset()
        wet = 0.0
        liveEnergy = 0f
        liveBassPulse = 0f
    }
}
