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

/**
 * Everything the real-time DSP needs to know. Built by [MusifyAudioEnhancer] from the selected
 * mode, enhancer level, output device, and stream bitrate.
 */
class DspParams(
    val enabled: Boolean,
    /** 10 gains in dB for 31, 62, 125, 250, 500, 1k, 2k, 4k, 8k, 16k Hz. */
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
    val noiseShaping: Boolean = true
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
            noiseShaping = true
        )
    }
}

/**
 * Real-time 64-bit software DSP running inside ExoPlayer's audio pipeline.
 * Chains: Pre-EQ (DC block) -> 10-band EQ -> MusifyMasterRack (7 non-EQ stages) -> Noise-shaped PCM.
 */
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

        val targetWet = if (active.enabled) 1.0 else 0.0
        val wetStep = 1.0 / (sampleRate * 0.025).coerceAtLeast(1.0) // 25ms click-free fade

        for (i in 0 until frameCount) {
            val dryL = readSample(inBuf)
            val dryR = if (channels == 2) readSample(inBuf) else dryL

            if (wet < targetWet) {
                wet = (wet + wetStep).coerceAtMost(targetWet)
            } else if (wet > targetWet) {
                wet = (wet - wetStep).coerceAtLeast(targetWet)
            }

            if (wet <= 0.0001) {
                out.putShort(rack.quantize16Bit(dryL, false))
                if (channels == 2) out.putShort(rack.quantize16Bit(dryR, true))
                continue
            }

            frame[0] = dryL * preGain
            frame[1] = dryR * preGain

            // 1. Pre-EQ cleanup (DC & sub-20Hz rumble)
            rack.processPreEq(frame)

            // 2. 10-band parametric EQ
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

            // 3. Modular non-EQ enhancement rack
            rack.processPostEq(frame)

            val outL = dryL + (frame[0] - dryL) * wet
            val outR = dryR + (frame[1] - dryR) * wet

            out.putShort(rack.quantize16Bit(outL, false))
            if (channels == 2) {
                out.putShort(rack.quantize16Bit(outR, true))
            }
        }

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
    }

    override fun onReset() {
        for (b in 0 until 10) eq[b].reset()
        rack.reset()
        wet = 0.0
    }

    private companion object {
        val EQ_FREQS = doubleArrayOf(
            31.0, 62.0, 125.0, 250.0, 500.0,
            1000.0, 2000.0, 4000.0, 8000.0, 16000.0
        )
    }
}
