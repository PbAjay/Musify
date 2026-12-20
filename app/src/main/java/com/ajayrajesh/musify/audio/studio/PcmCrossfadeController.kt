package com.ajayrajesh.musify.audio.studio

import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Sample-accurate PCM crossfade and gain-ramp controller.
 *
 * Scales PCM directly inside the audio processor callback rather than relying on
 * `AudioTrack.setVolume()`, which can be hijacked or ignored when Android system audio effects
 * (e.g., LoudnessEnhancer or OEM Dolby/Dirac DSP) attach to the audio session.
 *
 * Uses equal-power cosine/sine curves so perceived loudness stays constant across overlaps,
 * with lock-free atomic command handoff and zero allocations per sample.
 */
class PcmCrossfadeController {

    enum class Curve {
        EQUAL_POWER_IN,
        EQUAL_POWER_OUT,
        LINEAR
    }

    private data class FadeCommand(
        val startGain: Double?,
        val endGain: Double,
        val durationMs: Long,
        val curve: Curve
    )

    private val pendingCommand = AtomicReference<FadeCommand?>(null)

    private var sampleRate: Int = 48_000
    private var active: Boolean = false
    private var curve: Curve = Curve.LINEAR
    private var startGain: Double = 1.0
    private var endGain: Double = 1.0
    private var totalFrames: Long = 1L
    private var elapsedFrames: Long = 0L

    @Volatile
    var currentGain: Double = 1.0
        private set

    fun configure(newSampleRate: Int) {
        sampleRate = newSampleRate.coerceIn(8_000, 192_000)
    }

    /** Equal-power fade-in from near-silence to unity (1.0). */
    fun startFadeIn(durationMs: Long, startLevel: Double = 0.0) {
        val safeDur = durationMs.coerceIn(20L, 20_000L)
        val safeStart = startLevel.takeIf { it.isFinite() }?.coerceIn(0.0, 1.0) ?: 0.0
        pendingCommand.set(FadeCommand(safeStart, 1.0, safeDur, Curve.EQUAL_POWER_IN))
    }

    /** Equal-power fade-out from current gain to silence (0.0). */
    fun startFadeOut(durationMs: Long) {
        val safeDur = durationMs.coerceIn(20L, 20_000L)
        pendingCommand.set(FadeCommand(null, 0.0, safeDur, Curve.EQUAL_POWER_OUT))
    }

    /** Smoothly restores unity gain (1.0) with a short anti-click ramp. */
    fun restoreUnity(rampMs: Long = 15L) {
        val safeDur = rampMs.coerceIn(0L, 500L)
        pendingCommand.set(FadeCommand(null, 1.0, safeDur, Curve.LINEAR))
    }

    /** Immediately resets to unity gain without waiting for a ramp (used on flush/reset). */
    fun resetToUnity() {
        pendingCommand.set(null)
        active = false
        startGain = 1.0
        endGain = 1.0
        totalFrames = 1L
        elapsedFrames = 0L
        currentGain = 1.0
    }

    fun isFading(): Boolean = active || pendingCommand.get() != null

    /** Applies the current sample-accurate gain directly to a stereo frame (`frame[0]`, `frame[1]`). */
    fun applyFrame(frame: DoubleArray) {
        if (frame.size < 2) return
        val cmd = pendingCommand.getAndSet(null)
        if (cmd != null) {
            val from = cmd.startGain ?: currentGain
            startGain = from.coerceIn(0.0, 1.0)
            endGain = cmd.endGain.coerceIn(0.0, 1.0)
            curve = cmd.curve
            val frames = ((sampleRate.toLong() * cmd.durationMs) / 1000L)
            if (frames <= 0L) {
                currentGain = endGain
                active = false
            } else {
                totalFrames = frames
                elapsedFrames = 0L
                currentGain = startGain
                active = true
            }
        }

        if (active) {
            elapsedFrames++
            val progress = (elapsedFrames.toDouble() / totalFrames.toDouble()).coerceIn(0.0, 1.0)
            currentGain = evaluateCurve(curve, startGain, endGain, progress)
            if (elapsedFrames >= totalFrames) {
                currentGain = endGain
                active = false
            }
        }

        val g = if (currentGain.isFinite()) currentGain.coerceIn(0.0, 1.0) else 1.0
        if (g < 0.999999) {
            frame[0] *= g
            frame[1] *= g
        }
    }

    companion object {
        /** Computes equal-power outgoing/incoming gains for a normalized progress in [0, 1]. */
        fun equalPowerPair(progress: Double): Pair<Double, Double> {
            val p = if (progress.isFinite()) progress.coerceIn(0.0, 1.0) else 1.0
            val angle = p * (PI * 0.5)
            return cos(angle) to sin(angle)
        }

        internal fun evaluateCurve(curve: Curve, startGain: Double, endGain: Double, progress: Double): Double {
            val p = progress.coerceIn(0.0, 1.0)
            return when (curve) {
                Curve.EQUAL_POWER_IN -> {
                    val shaped = sin(p * (PI * 0.5))
                    (startGain + (endGain - startGain) * shaped).coerceIn(0.0, 1.0)
                }
                Curve.EQUAL_POWER_OUT -> {
                    val shaped = cos(p * (PI * 0.5))
                    (endGain + (startGain - endGain) * shaped).coerceIn(0.0, 1.0)
                }
                Curve.LINEAR -> (startGain + (endGain - startGain) * p).coerceIn(0.0, 1.0)
            }
        }
    }
}
