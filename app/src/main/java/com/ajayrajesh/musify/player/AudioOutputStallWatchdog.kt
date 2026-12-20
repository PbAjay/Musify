package com.ajayrajesh.musify.player

/**
 * Pure-Kotlin audio output route recovery engine and playback-clock stall detector.
 *
 * - [decideAudioOutputRecovery] handles Bluetooth A2DP silent stalls, AudioTrack timestamp
 *   stalls, route switches, and user-initiated seek/resume recovery with backoff protection.
 * - [PlaybackClockStallDetector] detects when the player reports `isPlaying == true` and
 *   not buffering, yet the playback position freezes continuously (e.g. wedged AudioSink).
 *
 * Clean-room implementation for Musify v1.6.0 main branch. Zero telemetry or hidden APIs.
 */
enum class OutputUserAction {
    PAUSE,
    RESUME,
    SEEK
}

data class AudioRouteSignal(
    val routeId: Int?,
    val isBluetooth: Boolean,
    val timestampStalled: Boolean = false,
    val initialRoute: Boolean = false,
    val pcmAccepted: Boolean = false
)

data class OutputRecoveryState(
    val routeId: Int? = null,
    val isBluetooth: Boolean = false,
    val routeChangePending: Boolean = false,
    val attempted: Boolean = false,
    val lastAttemptMs: Long? = null,
    val a2dpNotPlayingSinceMs: Long? = null,
    val audioSessionId: Int? = null,
    val sessionSuspect: Boolean = false,
    val pausedAtMs: Long? = null,
    val userRecoveryReason: String? = null
) {
    fun cancelUserRecovery(): OutputRecoveryState =
        copy(pausedAtMs = null, userRecoveryReason = null, a2dpNotPlayingSinceMs = null)
}

data class OutputRecoveryDecision(
    val state: OutputRecoveryState,
    val shouldRebuildOutput: Boolean,
    val reason: String? = null
)

object AudioOutputRecoveryPolicy {
    const val RECOVERY_BACKOFF_MS = 60_000L
    const val PCM_TIMESTAMP_STALL_MS = 4_000L
    const val A2DP_NOT_PLAYING_STALL_MS = 5_000L
    const val PAUSE_BEFORE_RESUME_MS = 1_000L

    fun decide(
        state: OutputRecoveryState,
        signal: AudioRouteSignal?,
        eligible: Boolean,
        nowMs: Long,
        a2dpPlaying: Boolean? = null,
        audioSessionId: Int? = null,
        userAction: OutputUserAction? = null,
        a2dpStateChanged: Boolean = false
    ): OutputRecoveryDecision {
        val sessionState = if (audioSessionId != null && state.audioSessionId != audioSessionId) {
            state.copy(
                audioSessionId = audioSessionId,
                sessionSuspect = false,
                pausedAtMs = null,
                userRecoveryReason = null,
                a2dpNotPlayingSinceMs = null
            )
        } else {
            state
        }

        val routeChanged = signal?.routeId != null &&
            !signal.initialRoute &&
            sessionState.routeId != null &&
            signal.routeId != sessionState.routeId

        val routedState = if (signal?.routeId == null) {
            sessionState
        } else {
            sessionState.copy(
                routeId = signal.routeId,
                isBluetooth = signal.isBluetooth,
                routeChangePending = if (routeChanged) signal.isBluetooth else sessionState.routeChangePending,
                attempted = if (routeChanged) false else sessionState.attempted
            )
        }

        val notPlayingSince = when {
            !routedState.isBluetooth || !eligible || a2dpPlaying != false || routeChanged -> null
            signal == null -> routedState.a2dpNotPlayingSinceMs
            !signal.pcmAccepted -> null
            else -> routedState.a2dpNotPlayingSinceMs ?: nowMs
        }

        val a2dpStalled = signal?.pcmAccepted == true &&
            notPlayingSince != null &&
            (nowMs - notPlayingSince) >= A2DP_NOT_PLAYING_STALL_MS

        val suspect = routedState.sessionSuspect ||
            (routeChanged && routedState.isBluetooth) ||
            (eligible && routedState.isBluetooth && (
                signal?.timestampStalled == true ||
                    (a2dpPlaying == false && (signal?.pcmAccepted == true || a2dpStateChanged))
                ))

        val canRequestUserRecovery = routedState.isBluetooth && suspect
        val pausedAtMs = when {
            userAction == OutputUserAction.PAUSE -> nowMs
            userAction == OutputUserAction.RESUME || userAction == OutputUserAction.SEEK -> null
            !routedState.isBluetooth -> null
            else -> routedState.pausedAtMs
        }

        val pendingUserReason = when {
            !routedState.isBluetooth -> null
            userAction == OutputUserAction.SEEK && canRequestUserRecovery -> "user_seek"
            userAction == OutputUserAction.RESUME &&
                canRequestUserRecovery &&
                routedState.pausedAtMs != null &&
                (nowMs - routedState.pausedAtMs) >= PAUSE_BEFORE_RESUME_MS -> "user_resume"
            else -> routedState.userRecoveryReason
        }

        val reason = when {
            pendingUserReason != null -> pendingUserReason
            routedState.routeChangePending -> "route_changed"
            signal?.timestampStalled == true && signal.isBluetooth -> "timestamp_stalled"
            a2dpStalled -> "a2dp_not_playing"
            else -> null
        }

        val outsideBackoff = routedState.lastAttemptMs == null ||
            (nowMs - routedState.lastAttemptMs) >= RECOVERY_BACKOFF_MS

        val shouldRebuild = routedState.isBluetooth &&
            reason != null &&
            (!routedState.attempted || pendingUserReason != null) &&
            eligible &&
            (outsideBackoff || pendingUserReason != null)

        val nextState = routedState.copy(
            routeChangePending = if (shouldRebuild) false else routedState.routeChangePending,
            attempted = if (shouldRebuild) true else routedState.attempted,
            lastAttemptMs = if (shouldRebuild) nowMs else routedState.lastAttemptMs,
            a2dpNotPlayingSinceMs = if (shouldRebuild) null else notPlayingSince,
            sessionSuspect = if (shouldRebuild) false else suspect,
            pausedAtMs = if (shouldRebuild) null else pausedAtMs,
            userRecoveryReason = if (shouldRebuild) null else pendingUserReason
        )
        return OutputRecoveryDecision(nextState, shouldRebuild, reason)
    }
}

/**
 * Lightweight playback-clock stall detector wired directly into `MusifyViewModel`'s tick loop.
 * Detects frozen playback positions while the player claims to be actively playing and not buffering.
 */
class PlaybackClockStallDetector(
    private val stallThresholdMs: Long = DEFAULT_STALL_THRESHOLD_MS,
    private val cooldownMs: Long = DEFAULT_COOLDOWN_MS,
    private val minProgressDeltaMs: Long = 50L
) {
    private var lastTrackId: String? = null
    private var lastObservedPositionMs: Long = -1L
    private var frozenSinceElapsedMs: Long = -1L
    private var lastTriggerElapsedMs: Long = Long.MIN_VALUE

    fun observe(
        trackId: String?,
        isPlaying: Boolean,
        isBuffering: Boolean,
        positionMs: Long,
        durationMs: Long,
        elapsedRealtimeMs: Long
    ): Boolean {
        if (trackId.isNullOrBlank() || !isPlaying || isBuffering) {
            frozenSinceElapsedMs = -1L
            lastObservedPositionMs = positionMs
            lastTrackId = trackId
            return false
        }
        // Ignore the trailing 1.5s of a track where completion/crossfade transitions naturally settle.
        if (durationMs > 2_000L && positionMs >= durationMs - 1_500L) {
            frozenSinceElapsedMs = -1L
            lastObservedPositionMs = positionMs
            return false
        }
        if (trackId != lastTrackId) {
            lastTrackId = trackId
            lastObservedPositionMs = positionMs
            frozenSinceElapsedMs = elapsedRealtimeMs
            return false
        }
        val delta = kotlin.math.abs(positionMs - lastObservedPositionMs)
        if (delta >= minProgressDeltaMs) {
            lastObservedPositionMs = positionMs
            frozenSinceElapsedMs = elapsedRealtimeMs
            return false
        }
        if (frozenSinceElapsedMs < 0L) {
            frozenSinceElapsedMs = elapsedRealtimeMs
            return false
        }
        val frozenForMs = elapsedRealtimeMs - frozenSinceElapsedMs
        val outsideCooldown = lastTriggerElapsedMs == Long.MIN_VALUE ||
            (elapsedRealtimeMs - lastTriggerElapsedMs) >= cooldownMs
        if (frozenForMs >= stallThresholdMs && outsideCooldown) {
            lastTriggerElapsedMs = elapsedRealtimeMs
            frozenSinceElapsedMs = elapsedRealtimeMs
            return true
        }
        return false
    }

    fun reset() {
        lastTrackId = null
        lastObservedPositionMs = -1L
        frozenSinceElapsedMs = -1L
    }

    companion object {
        const val DEFAULT_STALL_THRESHOLD_MS = 5_500L
        const val DEFAULT_COOLDOWN_MS = 20_000L
    }
}
