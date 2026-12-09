package com.ajayrajesh.musify.audio

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Everything the real-time DSP needs to know. Built by [MusifyAudioEnhancer] from the selected
 * mode, enhancer level, output device and stream bitrate.
 */
class DspParams(
    val enabled: Boolean,
    /** 10 gains in dB for 31, 62, 125, 250, 500, 1k, 2k, 4k, 8k, 16k Hz. */
    val eqDb: FloatArray,
    val preGainDb: Float,
    /** Psychoacoustic bass harmonics (0..1+) and the low-pass corner they are generated from. */
    val bassAmount: Float,
    val bassCutoffHz: Float,
    /** Harmonic "air" exciter (0..1+) and the corner above which it works. */
    val exciterAmount: Float,
    val exciterCutoffHz: Float,
    /** Stereo width, 1.0 = original. */
    val width: Float,
    /** Keeps everything below this frequency in the centre (tight, punchy bass). */
    val bassMonoHz: Float,
    /** Room / dome ambience (0..1). */
    val ambience: Float,
    val compThresholdDb: Float,
    val compRatio: Float,
    val compAttackMs: Float,
    val compReleaseMs: Float,
    val compMakeupDb: Float
) {
    companion object {
        val BYPASS = DspParams(
            enabled = false,
            eqDb = FloatArray(10),
            preGainDb = 0f,
            bassAmount = 0f,
            bassCutoffHz = 100f,
            exciterAmount = 0f,
            exciterCutoffHz = 6000f,
            width = 1f,
            bassMonoHz = 120f,
            ambience = 0f,
            compThresholdDb = 0f,
            compRatio = 1f,
            compAttackMs = 10f,
            compReleaseMs = 100f,
            compMakeupDb = 0f
        )
    }
}

/**
 * Real software DSP that runs inside ExoPlayer's audio pipeline, so it works on every phone and
 * every output (speaker, wired, Bluetooth, USB DAC) instead of depending on vendor audio effects.
 *
 * All maths is done in 64-bit floating point. The result is written back as 16-bit PCM with TPDF
 * dither (which keeps the full precision of the processing audible instead of truncating it).
 *
 * Chain: pre-gain -> 10-band EQ -> bass harmonics -> harmonic exciter -> stereo width / ambience
 *        -> compressor -> soft limiter -> dither.
 */
@OptIn(UnstableApi::class)
class MusifyDspProcessor : BaseAudioProcessor() {

    private val pendingParams = AtomicReference<DspParams?>(null)

    private var active: DspParams = DspParams.BYPASS
    private var swapRequested = false
    private var wet = 0.0

    private var sampleRate = 48000
    private var channels = 2
    private var floatInput = false

    private val eq = Array(10) { Biquad() }
    private val eqOn = BooleanArray(10)
    private val bassLp = Biquad()
    private val bassHp = Biquad()
    private val exciterIn = Biquad()
    private val exciterOut = Biquad()
    private val sideHp = Biquad()
    private val ambienceLp = Biquad()

    private val delayLine = DoubleArray(DELAY_SIZE)
    private var delayPos = 0
    private var delayA = 432
    private var delayB = 686

    private var preGain = 1.0
    private var bassAmount = 0.0
    private var exciterAmount = 0.0
    private var width = 1.0
    private var ambience = 0.0
    private var compOn = false
    private var compThreshold = 0.0
    private var compRatio = 1.0
    private var compAttackCoef = 0.0
    private var compReleaseCoef = 0.0
    private var compMakeup = 1.0
    private var compMakeupDb = 0.0
    private var compEnv = 0.0

    private val exciterEnv = DoubleArray(2)
    private var exciterAttack = 0.0
    private var exciterRelease = 0.0

    private var rngA = 0x2545F491
    private var rngB = 0x1B873593
    private var outL = 0.0
    private var outR = 0.0

    /** Thread-safe: can be called from any thread, picked up by the audio thread on the next buffer. */
    fun setParams(params: DspParams) {
        pendingParams.set(params)
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val enc = inputAudioFormat.encoding
        val supported = (enc == C.ENCODING_PCM_16BIT || enc == C.ENCODING_PCM_FLOAT) &&
            (inputAudioFormat.channelCount == 1 || inputAudioFormat.channelCount == 2) &&
            inputAudioFormat.sampleRate > 0
        if (!supported) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        sampleRate = inputAudioFormat.sampleRate
        channels = inputAudioFormat.channelCount
        floatInput = enc == C.ENCODING_PCM_FLOAT

        delayA = (0.009 * sampleRate).toInt().coerceIn(1, DELAY_SIZE - 1)
        delayB = (0.0143 * sampleRate).toInt().coerceIn(1, DELAY_SIZE - 1)
        exciterAttack = 1.0 - exp(-1.0 / (sampleRate * 0.001))
        exciterRelease = 1.0 - exp(-1.0 / (sampleRate * 0.030))

        // New stream format: rebuild everything for the (possibly new) sample rate on the next buffer.
        val carry = pendingSwap ?: active
        active = DspParams.BYPASS
        wet = 0.0
        swapRequested = false
        pendingSwap = null
        if (carry.enabled) {
            pendingParams.compareAndSet(null, carry)
        }

        return AudioProcessor.AudioFormat(sampleRate, channels, C.ENCODING_PCM_16BIT)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        val input = inputBuffer.order(ByteOrder.nativeOrder())
        val bytesPerSample = if (floatInput) 4 else 2
        val frameBytes = bytesPerSample * channels
        val frames = remaining / frameBytes
        if (frames == 0) {
            input.position(input.limit())
            return
        }

        val next = pendingParams.getAndSet(null)
        if (next != null) {
            active = if (wet <= 0.0 && !swapRequested) {
                // Nothing audible is running, swap immediately.
                applyParams(next)
                next
            } else {
                // Fade through the dry signal so a mode change is a smooth morph, not a click.
                pendingSwap = next
                swapRequested = true
                active
            }
        }

        val out = replaceOutputBuffer(frames * channels * 2)

        val step = 1.0 / (sampleRate * 0.032)
        for (f in 0 until frames) {
            val dryL: Double
            val dryR: Double
            if (floatInput) {
                dryL = input.getFloat().toDouble()
                dryR = if (channels == 2) input.getFloat().toDouble() else dryL
            } else {
                dryL = input.getShort() / 32768.0
                dryR = if (channels == 2) input.getShort() / 32768.0 else dryL
            }

            if (swapRequested && wet <= 0.0) {
                val p = pendingSwap
                if (p != null) {
                    applyParams(p)
                    active = p
                }
                pendingSwap = null
                swapRequested = false
            }

            val target = if (!swapRequested && active.enabled) 1.0 else 0.0
            if (wet < target) wet = min(target, wet + step) else if (wet > target) wet = max(target, wet - step)

            if (wet <= 0.0) {
                writeSample(out, dryL, false)
                if (channels == 2) writeSample(out, dryR, false)
                continue
            }

            processFrame(dryL, dryR)
            val l = dryL + (outL - dryL) * wet
            val r = dryR + (outR - dryR) * wet
            writeSample(out, l, true)
            if (channels == 2) writeSample(out, r, true)
        }

        input.position(input.limit())
        out.flip()
    }

    private var pendingSwap: DspParams? = null

    private fun writeSample(out: ByteBuffer, value: Double, dither: Boolean) {
        var v = value * 32767.0
        if (dither) {
            v += nextRandom() - nextRandom()
        }
        val s = v.roundToInt().coerceIn(-32768, 32767)
        out.putShort(s.toShort())
    }

    /** Uniform noise in [0, 1) from a tiny xorshift generator (no allocation, audio-thread safe). */
    private fun nextRandom(): Double {
        var x = rngA
        x = x xor (x shl 13)
        x = x xor (x ushr 17)
        x = x xor (x shl 5)
        rngA = x
        rngB += 0x6D2B79F5
        return ((x xor rngB) ushr 8) / 16777216.0
    }

    private fun applyParams(p: DspParams) {
        val fs = sampleRate.toDouble()
        for (i in 0 until 10) {
            val g = p.eqDb[i].toDouble()
            eqOn[i] = abs(g) > 0.05
            if (eqOn[i]) {
                when (i) {
                    0 -> eq[i].lowShelf(fs, 45.0, g)
                    9 -> eq[i].highShelf(fs, min(11000.0, fs * 0.45), g)
                    else -> eq[i].peaking(fs, min(BAND_HZ[i], fs * 0.45), 1.4, g)
                }
            }
            eq[i].reset()
        }

        val bassFc = p.bassCutoffHz.toDouble().coerceIn(40.0, 250.0)
        bassLp.lowPass(fs, bassFc)
        bassHp.highPass(fs, bassFc * 1.7)

        val exFc = p.exciterCutoffHz.toDouble().coerceIn(1500.0, fs * 0.35)
        exciterIn.highPass(fs, exFc)
        exciterOut.highPass(fs, min(exFc * 1.3, fs * 0.42))

        sideHp.highPass(fs, p.bassMonoHz.toDouble().coerceIn(40.0, 300.0))
        ambienceLp.lowPass(fs, 7000.0)

        bassLp.reset(); bassHp.reset(); exciterIn.reset(); exciterOut.reset()
        sideHp.reset(); ambienceLp.reset()
        exciterEnv[0] = 0.0; exciterEnv[1] = 0.0
        java.util.Arrays.fill(delayLine, 0.0)
        delayPos = 0

        preGain = 10.0.pow(p.preGainDb / 20.0)
        bassAmount = p.bassAmount.toDouble()
        exciterAmount = p.exciterAmount.toDouble()
        width = p.width.toDouble()
        ambience = p.ambience.toDouble()

        compThreshold = p.compThresholdDb.toDouble()
        compRatio = max(1.0, p.compRatio.toDouble())
        compMakeupDb = p.compMakeupDb.toDouble()
        compMakeup = 10.0.pow(compMakeupDb / 20.0)
        compOn = compRatio > 1.001 || abs(compMakeupDb) > 0.01
        compAttackCoef = 1.0 - exp(-1.0 / (fs * max(0.1, p.compAttackMs.toDouble()) / 1000.0))
        compReleaseCoef = 1.0 - exp(-1.0 / (fs * max(1.0, p.compReleaseMs.toDouble()) / 1000.0))
        compEnv = 0.0
    }

    private fun processFrame(inL: Double, inR: Double) {
        var l = inL * preGain
        var r = inR * preGain

        // 1) 10-band EQ
        for (i in 0 until 10) {
            if (eqOn[i]) {
                l = eq[i].left(l)
                r = eq[i].right(r)
            }
        }

        // 2) Psychoacoustic bass: harmonics of the low end so bass is *heard* even on small speakers
        if (bassAmount > 0.001) {
            val low = bassLp.left((l + r) * 0.5)
            val harmonics = bassHp.left(fastTanh(low * 4.0)) * bassAmount * 1.4
            l += harmonics
            r += harmonics
        }

        // 3) Harmonic exciter: re-creates the highs that lossy codecs throw away
        if (exciterAmount > 0.001) {
            val hpL = exciterIn.left(l)
            val hpR = exciterIn.right(r)
            l += exciterOut.left(excite(hpL, 0)) * exciterAmount * 1.6
            r += exciterOut.right(excite(hpR, 1)) * exciterAmount * 1.6
        }

        // 4) Stereo width + ambience (bass stays centred)
        val mid = (l + r) * 0.5
        var side = sideHp.left((l - r) * 0.5)
        delayLine[delayPos] = mid
        if (ambience > 0.001) {
            val a = delayLine[(delayPos - delayA + DELAY_SIZE) % DELAY_SIZE]
            val b = delayLine[(delayPos - delayB + DELAY_SIZE) % DELAY_SIZE]
            side += ambienceLp.left(0.6 * a - 0.4 * b) * ambience
        }
        delayPos = (delayPos + 1) % DELAY_SIZE
        side *= width
        l = mid + side
        r = mid - side

        // 5) Compressor (stereo linked, soft knee)
        if (compOn) {
            val peak = max(abs(l), abs(r))
            compEnv += (peak - compEnv) * (if (peak > compEnv) compAttackCoef else compReleaseCoef)
            val envDb = 20.0 * log10(max(compEnv, 1e-6))
            val over = envDb - compThreshold
            val knee = 6.0
            val grDb = when {
                2.0 * over < -knee -> 0.0
                2.0 * abs(over) <= knee -> (1.0 / compRatio - 1.0) * (over + knee / 2.0).pow(2) / (2.0 * knee)
                else -> (1.0 / compRatio - 1.0) * over
            }
            val gain = 10.0.pow((grDb + compMakeupDb) / 20.0)
            l *= gain
            r *= gain
        }

        // 6) Soft limiter (smooth, no harsh digital clipping)
        outL = softLimit(l)
        outR = softLimit(r)
    }

    private fun excite(x: Double, ch: Int): Double {
        val a = abs(x)
        val e = exciterEnv[ch]
        exciterEnv[ch] = e + (a - e) * (if (a > e) exciterAttack else exciterRelease)
        val env = exciterEnv[ch] + 1e-4
        return fastTanh(x / env * 1.2) * env
    }

    private fun softLimit(x: Double): Double {
        val ax = abs(x)
        if (ax <= LIMIT_KNEE) return x
        val shaped = LIMIT_KNEE + (LIMIT_CEILING - LIMIT_KNEE) * fastTanh((ax - LIMIT_KNEE) / (LIMIT_CEILING - LIMIT_KNEE))
        return if (x < 0) -shaped else shaped
    }

    private fun fastTanh(x: Double): Double {
        if (x > 3.0) return 1.0
        if (x < -3.0) return -1.0
        val x2 = x * x
        return x * (27.0 + x2) / (27.0 + 9.0 * x2)
    }

    private class Biquad {
        private var b0 = 1.0
        private var b1 = 0.0
        private var b2 = 0.0
        private var a1 = 0.0
        private var a2 = 0.0
        private var z1L = 0.0
        private var z2L = 0.0
        private var z1R = 0.0
        private var z2R = 0.0

        fun reset() {
            z1L = 0.0; z2L = 0.0; z1R = 0.0; z2R = 0.0
        }

        private fun set(nb0: Double, nb1: Double, nb2: Double, na0: Double, na1: Double, na2: Double) {
            b0 = nb0 / na0
            b1 = nb1 / na0
            b2 = nb2 / na0
            a1 = na1 / na0
            a2 = na2 / na0
        }

        fun left(x: Double): Double {
            val y = b0 * x + z1L
            z1L = b1 * x - a1 * y + z2L
            z2L = b2 * x - a2 * y
            if (z2L > -1e-20 && z2L < 1e-20) z2L = 0.0
            if (z1L > -1e-20 && z1L < 1e-20) z1L = 0.0
            return y
        }

        fun right(x: Double): Double {
            val y = b0 * x + z1R
            z1R = b1 * x - a1 * y + z2R
            z2R = b2 * x - a2 * y
            if (z2R > -1e-20 && z2R < 1e-20) z2R = 0.0
            if (z1R > -1e-20 && z1R < 1e-20) z1R = 0.0
            return y
        }

        fun peaking(fs: Double, f0: Double, q: Double, gainDb: Double) {
            val a = 10.0.pow(gainDb / 40.0)
            val w = 2.0 * Math.PI * f0 / fs
            val c = cos(w)
            val alpha = sin(w) / (2.0 * q)
            set(1.0 + alpha * a, -2.0 * c, 1.0 - alpha * a, 1.0 + alpha / a, -2.0 * c, 1.0 - alpha / a)
        }

        fun lowShelf(fs: Double, f0: Double, gainDb: Double) {
            val a = 10.0.pow(gainDb / 40.0)
            val w = 2.0 * Math.PI * f0 / fs
            val c = cos(w)
            val alpha = sin(w) / 2.0 * sqrt(2.0)
            val sa = 2.0 * sqrt(a) * alpha
            set(
                a * ((a + 1.0) - (a - 1.0) * c + sa),
                2.0 * a * ((a - 1.0) - (a + 1.0) * c),
                a * ((a + 1.0) - (a - 1.0) * c - sa),
                (a + 1.0) + (a - 1.0) * c + sa,
                -2.0 * ((a - 1.0) + (a + 1.0) * c),
                (a + 1.0) + (a - 1.0) * c - sa
            )
        }

        fun highShelf(fs: Double, f0: Double, gainDb: Double) {
            val a = 10.0.pow(gainDb / 40.0)
            val w = 2.0 * Math.PI * f0 / fs
            val c = cos(w)
            val alpha = sin(w) / 2.0 * sqrt(2.0)
            val sa = 2.0 * sqrt(a) * alpha
            set(
                a * ((a + 1.0) + (a - 1.0) * c + sa),
                -2.0 * a * ((a - 1.0) + (a + 1.0) * c),
                a * ((a + 1.0) + (a - 1.0) * c - sa),
                (a + 1.0) - (a - 1.0) * c + sa,
                2.0 * ((a - 1.0) - (a + 1.0) * c),
                (a + 1.0) - (a - 1.0) * c - sa
            )
        }

        fun lowPass(fs: Double, f0: Double, q: Double = 0.7071) {
            val w = 2.0 * Math.PI * f0 / fs
            val c = cos(w)
            val alpha = sin(w) / (2.0 * q)
            set((1.0 - c) / 2.0, 1.0 - c, (1.0 - c) / 2.0, 1.0 + alpha, -2.0 * c, 1.0 - alpha)
        }

        fun highPass(fs: Double, f0: Double, q: Double = 0.7071) {
            val w = 2.0 * Math.PI * f0 / fs
            val c = cos(w)
            val alpha = sin(w) / (2.0 * q)
            set((1.0 + c) / 2.0, -(1.0 + c), (1.0 + c) / 2.0, 1.0 + alpha, -2.0 * c, 1.0 - alpha)
        }
    }

    private companion object {
        const val DELAY_SIZE = 4096
        const val LIMIT_CEILING = 0.966   // -0.3 dBFS
        const val LIMIT_KNEE = 0.792
        val BAND_HZ = doubleArrayOf(31.0, 62.0, 125.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 16000.0)
    }
}
