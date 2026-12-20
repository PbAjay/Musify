package com.ajayrajesh.musify.alarm

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.io.File
import java.time.DayOfWeek
import java.time.ZonedDateTime
import java.util.UUID
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/**
 * Clean-room Gentle Wake Musical Alarm Store, Schedule Calculator, Smooth Volume Ramp,
 * and Zero-Asset 2-Operator FM Chime Synthesizer (with guaranteed `AudioTrack` auto-release).
 *
 * - Runs 100% locally with zero telemetry and zero external audio asset bloat.
 * - Pure-Kotlin schedule, ramp, and PCM synthesis logic is fully JVM-unit-testable.
 */
data class GentleWakeAlarm(
    val id: String = UUID.randomUUID().toString(),
    val label: String = "Morning Music",
    val hour24: Int,
    val minute: Int,
    val repeatDays: Set<DayOfWeek> = emptySet(),
    val playlistId: String = "",
    val fadeInSeconds: Int = 60,
    val maxVolume: Float = 0.85f,
    val enabled: Boolean = true
)

object GentleWakeCalculator {

    /**
     * Computes the exact next [ZonedDateTime] this alarm should fire strictly after [now].
     * Handles one-shot alarms, recurring weekday sets, midnight wrap, and DST transitions.
     */
    fun computeNextTrigger(alarm: GentleWakeAlarm, now: ZonedDateTime): ZonedDateTime? {
        if (!alarm.enabled) return null
        val h = alarm.hour24.coerceIn(0, 23)
        val m = alarm.minute.coerceIn(0, 59)

        if (alarm.repeatDays.isEmpty()) {
            val todayCandidate = now.withHour(h).withMinute(m).withSecond(0).withNano(0)
            return if (todayCandidate.isAfter(now)) todayCandidate else todayCandidate.plusDays(1)
        }

        for (dayOffset in 0L..7L) {
            val candidate = now.plusDays(dayOffset).withHour(h).withMinute(m).withSecond(0).withNano(0)
            if (candidate.dayOfWeek in alarm.repeatDays && candidate.isAfter(now)) {
                return candidate
            }
        }
        return null
    }

    /**
     * Smooth perceptual ease-in volume ramp (`0.03f` -> `maxVolume`) over [fadeInSeconds].
     * Uses quadratic-power scaling so the first 30% rises whisper-soft instead of jarring you awake.
     */
    fun volumeAtElapsedMs(
        elapsedMs: Long,
        fadeInSeconds: Int,
        maxVolume: Float
    ): Float {
        val target = maxVolume.takeIf { it.isFinite() }?.coerceIn(0.05f, 1.0f) ?: 0.85f
        val totalMs = fadeInSeconds.coerceIn(5, 600) * 1_000L
        if (elapsedMs <= 0L) return 0.03f.coerceAtMost(target)
        if (elapsedMs >= totalMs) return target
        val frac = (elapsedMs.toDouble() / totalMs.toDouble()).coerceIn(0.0, 1.0)
        val shaped = frac.pow(1.85)
        return (0.03 + (target - 0.03) * shaped).toFloat().coerceIn(0.03f, target)
    }
}

class GentleWakeAlarmStore(
    private val storageFile: File? = null
) {
    private val lock = Any()
    private val alarms = ArrayList<GentleWakeAlarm>()

    init {
        loadSafely()
    }

    fun getAll(): List<GentleWakeAlarm> = synchronized(lock) { alarms.toList() }

    fun upsert(alarm: GentleWakeAlarm) {
        val sanitized = alarm.copy(
            label = alarm.label.trim().replace("\t", " ").replace("\n", " ").ifBlank { "Morning Music" },
            hour24 = alarm.hour24.coerceIn(0, 23),
            minute = alarm.minute.coerceIn(0, 59),
            fadeInSeconds = alarm.fadeInSeconds.coerceIn(5, 600),
            maxVolume = alarm.maxVolume.coerceIn(0.05f, 1.0f)
        )
        synchronized(lock) {
            val idx = alarms.indexOfFirst { it.id == sanitized.id }
            if (idx >= 0) alarms[idx] = sanitized else alarms.add(sanitized)
            persistSafely()
        }
    }

    fun delete(alarmId: String): Boolean {
        synchronized(lock) {
            val removed = alarms.removeAll { it.id == alarmId }
            if (removed) persistSafely()
            return removed
        }
    }

    private fun loadSafely() {
        val file = storageFile ?: return
        if (!file.exists() || file.length() <= 0L || file.length() > 64L * 1024L) return
        try {
            val lines = file.readLines(Charsets.UTF_8)
            synchronized(lock) {
                for (line in lines) {
                    val p = line.split('\t')
                    if (p.size != 9) continue
                    val days = if (p[4].isBlank()) emptySet() else p[4].split(',')
                        .mapNotNull { runCatching { DayOfWeek.valueOf(it) }.getOrNull() }
                        .toSet()
                    alarms.add(
                        GentleWakeAlarm(
                            id = p[0],
                            label = p[1],
                            hour24 = p[2].toIntOrNull()?.coerceIn(0, 23) ?: continue,
                            minute = p[3].toIntOrNull()?.coerceIn(0, 59) ?: continue,
                            repeatDays = days,
                            playlistId = p[5],
                            fadeInSeconds = p[6].toIntOrNull()?.coerceIn(5, 600) ?: 60,
                            maxVolume = p[7].toFloatOrNull()?.coerceIn(0.05f, 1.0f) ?: 0.85f,
                            enabled = p[8] == "1"
                        )
                    )
                }
            }
        } catch (_: Exception) {
            // Degrade cleanly.
        }
    }

    private fun persistSafely() {
        val file = storageFile ?: return
        try {
            file.parentFile?.mkdirs()
            val payload = buildString {
                for (a in alarms) {
                    append(a.id).append('\t')
                    append(a.label).append('\t')
                    append(a.hour24).append('\t')
                    append(a.minute).append('\t')
                    append(a.repeatDays.joinToString(",") { it.name }).append('\t')
                    append(a.playlistId).append('\t')
                    append(a.fadeInSeconds).append('\t')
                    append(a.maxVolume).append('\t')
                    append(if (a.enabled) '1' else '0').append('\n')
                }
            }
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(payload, Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(payload, Charsets.UTF_8)
                tmp.delete()
            }
        } catch (_: Exception) {
            // Never crash on disk I/O error.
        }
    }
}

/**
 * Zero-asset 2-Operator FM Chime Synthesizer (struck-glass / crystal / pluck UI & wake chimes).
 * Uses decaying modulation index so tones sound musical and warm rather than harsh sine beeps,
 * and always releases its `AudioTrack` handle cleanly after playback completes.
 */
object FmChimeSynthesizer {
    enum class Preset { CRYSTAL, PLUCK, MORNING_CHORD }

    const val SAMPLE_RATE_HZ = 44_100

    /** Pure-Kotlin PCM16 synthesis (fully JVM testable). */
    fun synthesizePcm16(preset: Preset, sampleRateHz: Int = SAMPLE_RATE_HZ): ShortArray {
        val sr = sampleRateHz.coerceIn(16_000, 48_000)
        val (durationSec, notes, modRatio, modIndex, decayRate) = when (preset) {
            Preset.CRYSTAL -> ChimeSpec(0.65, doubleArrayOf(659.25, 987.77, 1318.51), 2.0, 2.6, 7.5)
            Preset.PLUCK -> ChimeSpec(0.45, doubleArrayOf(523.25, 783.99), 1.5, 1.8, 10.0)
            Preset.MORNING_CHORD -> ChimeSpec(1.35, doubleArrayOf(440.0, 554.37, 659.25, 880.0), 2.0, 2.2, 4.0)
        }
        val totalSamples = (sr * durationSec).toInt().coerceAtLeast(1)
        val mix = DoubleArray(totalSamples)

        for ((idx, freq) in notes.withIndex()) {
            val startIdx = (idx * 0.08 * sr).toInt().coerceIn(0, totalSamples - 1)
            val noteLen = totalSamples - startIdx
            val gain = 0.28 / notes.size.coerceAtLeast(1) * 1.8
            for (i in 0 until noteLen) {
                val t = i.toDouble() / sr.toDouble()
                val attack = (t / 0.006).coerceAtMost(1.0)
                val ampEnv = attack * exp(-t * decayRate)
                val fmIndex = modIndex * exp(-t * (decayRate * 1.6))
                val modulator = sin(2.0 * PI * freq * modRatio * t)
                val carrier = sin(2.0 * PI * freq * t + fmIndex * modulator)
                // Soft sub-body warmth
                val body = sin(2.0 * PI * (freq * 0.5) * t) * 0.14 * exp(-t * 14.0)
                mix[startIdx + i] += (carrier + body) * ampEnv * gain
            }
        }

        return ShortArray(totalSamples) { i ->
            val v = mix[i]
            val clamped = if (v.isFinite()) v.coerceIn(-0.92, 0.92) else 0.0
            (clamped * 32_767.0).toInt().toShort()
        }
    }

    /** Plays a chime safely and automatically stops & releases the `AudioTrack` on completion. */
    fun playSafely(preset: Preset, volume: Float = 0.45f) {
        val pcm = synthesizePcm16(preset, SAMPLE_RATE_HZ)
        runCatching {
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE_HZ)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(pcm.size * 2)
                .build()

            track.write(pcm, 0, pcm.size)
            track.setVolume(volume.coerceIn(0f, 1f))
            track.notificationMarkerPosition = pcm.size
            track.setPlaybackPositionUpdateListener(
                object : AudioTrack.OnPlaybackPositionUpdateListener {
                    override fun onMarkerReached(t: AudioTrack) {
                        runCatching {
                            t.stop()
                            t.release()
                        }
                    }

                    override fun onPeriodicNotification(t: AudioTrack) = Unit
                }
            )
            track.play()
        }
    }

    private data class ChimeSpec(
        val durationSec: Double,
        val notes: DoubleArray,
        val modRatio: Double,
        val modIndex: Double,
        val decayRate: Double
    )
}
