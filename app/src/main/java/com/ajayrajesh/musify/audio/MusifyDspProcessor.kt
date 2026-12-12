package com.ajayrajesh.musify.audio

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.ajayrajesh.musify.audio.engine.Biquad64
import com.ajayrajesh.musify.audio.engine.MusifyMasterRack
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sqrt

class DspParams(
    val enabled: Boolean,
    val eqDb: FloatArray,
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
    val fxLofiWarmth: Float = 0f
) {
    companion object {
        val BYPASS = DspParams(
            enabled = false,
            eqDb = FloatArray(10),
            preGainDb = 0f,
            bassAmount = 0f,
            bassCutoffHz = 100f,
            exciterAmount = 0f,
            exciterCutoffHz = 6500f,
            transientPunch = 0f,
            vocalFocus = 0f,
            width = 1f,
            bassMonoHz = 120f,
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
            fxLofiWarmth = 0f
        )
    }
}

@OptIn(UnstableApi::class)
class MusifyDspProcessor : BaseAudioProcessor() {

    private val pendingParams = AtomicReference<DspParams?>(null)
    private var active: DspParams = DspParams.BYPASS
    private var wet: Double = 0.0

    private var sampleRate: Int = 48000
    private var channels: Int = 2
    private var floatInput: Boolean = false

    private val eq = Array(10) { Biquad64() }
    private val eqOn = BooleanArray(10)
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

        rack.configure(sampleRate)
        applyParams(pendingParams.getAndSet(null) ?: active)

        return AudioProcessor.AudioFormat(sampleRate, channels, C.ENCODING_PCM_16BIT)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        pendingParams.getAndSet(null)?.let { applyParams(it) }

        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return

        val bytesPerSampleIn = if (floatInput) 4 else 2
        val frameCount = remaining / (bytesPerSampleIn * channels)
        if (frameCount <= 0) return

        val outSize = frameCount * channels * 2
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

                rack.processPreEq(frame)

                var l = frame[0]
                var r = frame[1]
                for (b in 0 until 10) {
                    if (eqOn[b]) {
                        l = eq[b].processL(l)
                        r = eq[b].processR(r)
                    }
                }
                frame[0] = l
                frame[1] = r

                rack.processPostEq(frame)

                outL = dryL + (frame[0] - dryL) * wet
                outR = dryR + (frame[1] - dryR) * wet
            }

            val mono = (outL + outR) * 0.5
            sumSq += mono * mono
            lowPassMeter += (mono - lowPassMeter) * 0.035
            bassSq += lowPassMeter * lowPassMeter

            val flacConv = MusifyAudioEnhancer.flac22Bit441kHzConverter
            if (flacConv.gateOpen) {
                out.putShort(flacConv.to16Bit(flacConv.quantize22Bit(outL)))
                if (channels == 2) {
                    out.putShort(flacConv.to16Bit(flacConv.quantize22Bit(outR)))
                }
            } else {
                out.putShort(rack.quantize16Bit(outL, false))
                if (channels == 2) {
                    out.putShort(rack.quantize16Bit(outR, true))
                }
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
        for (b in 0 until 10) {
            val gainDb = params.eqDb.getOrElse(b) { 0f }.toDouble()
            eqOn[b] = abs(gainDb) > 0.05
            if (eqOn[b]) {
                eq[b].setPeaking(sampleRate, EQ_FREQS[b], 1.15, gainDb)
            }
        }
        rack.updateParams(params)
    }

    override fun onFlush() {
        for (b in 0 until 10) eq[b].reset()
        rack.reset()
        liveEnergy = 0f
        liveBassPulse = 0f
    }

    override fun onReset() {
        for (b in 0 until 10) eq[b].reset()
        rack.reset()
        wet = 0.0
        liveEnergy = 0f
        liveBassPulse = 0f
    }

    private companion object {
        val EQ_FREQS = doubleArrayOf(
            31.0, 62.0, 125.0, 250.0, 500.0,
            1000.0, 2000.0, 4000.0, 8000.0, 16000.0
        )
    }
}
