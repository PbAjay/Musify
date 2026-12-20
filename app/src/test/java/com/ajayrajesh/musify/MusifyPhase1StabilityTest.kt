package com.ajayrajesh.musify

import com.ajayrajesh.musify.audio.DspSilenceSelfHealWatchdog
import com.ajayrajesh.musify.audio.InstantSilenceDetector
import com.ajayrajesh.musify.data.HedgedStreamRacePolicy
import com.ajayrajesh.musify.data.StreamClientHealthStore
import com.ajayrajesh.musify.player.AudioOutputRecoveryPolicy
import com.ajayrajesh.musify.player.AudioRouteSignal
import com.ajayrajesh.musify.player.BurstBufferPolicy
import com.ajayrajesh.musify.player.OutputRecoveryState
import com.ajayrajesh.musify.player.OutputUserAction
import com.ajayrajesh.musify.player.PlaybackClockStallDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MusifyPhase1StabilityTest {

    @Test
    fun dspSilenceWatchdogTriggersAfter200msOfCollapsedWetOutput() {
        val watchdog = DspSilenceSelfHealWatchdog(triggerDurationMs = 200.0)
        // 4800 frames @ 48 kHz = 100 ms per buffer
        assertFalse(watchdog.observeBuffer(dryRms = 0.08, wetRms = 0.0, frameCount = 4_800, sampleRate = 48_000))
        assertTrue(watchdog.observeBuffer(dryRms = 0.08, wetRms = 0.0, frameCount = 4_800, sampleRate = 48_000))
    }

    @Test
    fun dspSilenceWatchdogResetsWhenWetAudioRecovers() {
        val watchdog = DspSilenceSelfHealWatchdog(triggerDurationMs = 200.0)
        assertFalse(watchdog.observeBuffer(dryRms = 0.05, wetRms = 0.0, frameCount = 4_410, sampleRate = 44_100))
        assertFalse(watchdog.observeBuffer(dryRms = 0.05, wetRms = 0.04, frameCount = 4_410, sampleRate = 44_100))
        assertFalse(watchdog.observeBuffer(dryRms = 0.05, wetRms = 0.0, frameCount = 4_410, sampleRate = 44_100))
    }

    @Test
    fun dspSilenceWatchdogHealsImmediatelyOnNanOrBurst() {
        val watchdog = DspSilenceSelfHealWatchdog(nonFiniteBurstThreshold = 4)
        assertTrue(watchdog.observeBuffer(dryRms = 0.05, wetRms = Double.NaN, frameCount = 512, sampleRate = 48_000))
        assertTrue(watchdog.observeBuffer(dryRms = 0.05, wetRms = 0.05, frameCount = 512, sampleRate = 48_000, nonFiniteOutputCount = 4))
    }

    @Test
    fun instantSilenceDetectorHandlesPcmAndNanSafely() {
        val detector = InstantSilenceDetector(sampleRate = 100, peakThreshold = 256, triggerSeconds = 0.05)
        repeat(4) { detector.observePcm16(0) }
        assertFalse(detector.isSilent)
        detector.observeFloat(Float.NaN)
        assertTrue(detector.isSilent)
        detector.observePcm16(5_000)
        assertFalse(detector.isSilent)
        assertEquals(25_000L, InstantSilenceDetector.silenceRecoverySeekTargetMs(10_000L, 60_000L))
        assertNull(InstantSilenceDetector.silenceRecoverySeekTargetMs(0L, 10_000L))
    }

    @Test
    fun streamClientHealthStoreRanksDecaysAndPersists() {
        var now = 1_000_000L
        val tempFile = File.createTempFile("musify_health_test_", ".tsv")
        try {
            val store = StreamClientHealthStore(
                storageFile = tempFile,
                failureDecayMs = 60_000L,
                cooldownMs = 30_000L,
                clockMs = { now }
            )
            store.recordFailure("ANDROID_VR")
            store.recordSuccess("IOS")
            assertEquals(
                listOf("IOS", "TVHTML5", "ANDROID_VR"),
                store.rankClients(listOf("ANDROID_VR", "TVHTML5", "IOS"))
            )
            assertTrue(store.isInCooldown("ANDROID_VR"))

            // Reload from disk preserves ranking.
            val reloaded = StreamClientHealthStore(
                storageFile = tempFile,
                failureDecayMs = 60_000L,
                cooldownMs = 30_000L,
                clockMs = { now }
            )
            assertEquals(
                listOf("IOS", "TVHTML5", "ANDROID_VR"),
                reloaded.rankClients(listOf("ANDROID_VR", "TVHTML5", "IOS"))
            )

            // Switching Wi-Fi -> Cellular clears transient cooldowns.
            assertTrue(reloaded.invalidateNetworkScope(StreamClientHealthStore.NetworkScope.CELLULAR))
            assertFalse(reloaded.isInCooldown("ANDROID_VR"))

            // Failure decays past TTL back to neutral.
            reloaded.recordFailure("IOS")
            now += 120_000L
            assertEquals(
                listOf("ANDROID_VR", "IOS"),
                reloaded.rankClients(listOf("ANDROID_VR", "IOS"))
            )
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun hedgedStreamRacePolicyBehavesProperly() {
        assertFalse(HedgedStreamRacePolicy.shouldLaunchHedge(elapsedMs = 3_000L, receivedBytes = 0L, totalBytes = 4_000_000L, activeHedges = 0))
        assertTrue(HedgedStreamRacePolicy.shouldLaunchHedge(elapsedMs = 6_500L, receivedBytes = 0L, totalBytes = 4_000_000L, activeHedges = 0))
        assertTrue(HedgedStreamRacePolicy.shouldLaunchHedge(elapsedMs = 6_500L, receivedBytes = 200_000L, totalBytes = 5_000_000L, activeHedges = 0))
        assertFalse(HedgedStreamRacePolicy.shouldLaunchHedge(elapsedMs = 6_500L, receivedBytes = 2_000_000L, totalBytes = 3_000_000L, activeHedges = 0))
        assertFalse(HedgedStreamRacePolicy.shouldLaunchHedge(elapsedMs = 8_000L, receivedBytes = 0L, totalBytes = 4_000_000L, activeHedges = 2))
        assertTrue(HedgedStreamRacePolicy.shouldPreferSecondary(primaryBytesPerSec = 100.0, secondaryBytesPerSec = 130.0))
        assertFalse(HedgedStreamRacePolicy.shouldPreferSecondary(primaryBytesPerSec = 100.0, secondaryBytesPerSec = 110.0))
    }

    @Test
    fun burstBufferPolicyTargets4MbAndAppliesHysteresis() {
        assertEquals(4 * 1024 * 1024, BurstBufferPolicy.targetBufferBytes(hasVideo = false))
        assertTrue(BurstBufferPolicy.shouldContinueBurstLoading(1024L, 5_000_000L, 1f, currentlyLoadingBurst = false))
        assertFalse(BurstBufferPolicy.shouldContinueBurstLoading(1024L, 45_000_000L, 1f, currentlyLoadingBurst = false))
        assertTrue(BurstBufferPolicy.shouldContinueBurstLoading(1024L, 45_000_000L, 1f, currentlyLoadingBurst = true))
        assertFalse(BurstBufferPolicy.shouldContinueBurstLoading(4L * 1024 * 1024, 10_000_000L, 1f, currentlyLoadingBurst = true))
    }

    @Test
    fun audioRouteRecoveryHandlesBluetoothRouteChangeAndUserResume() {
        val initial = OutputRecoveryState(routeId = 1, isBluetooth = true, audioSessionId = 42)
        val changed = AudioOutputRecoveryPolicy.decide(
            state = initial,
            signal = AudioRouteSignal(routeId = 2, isBluetooth = true, pcmAccepted = true),
            eligible = true,
            nowMs = 100_000L
        )
        assertTrue(changed.shouldRebuildOutput)
        assertEquals("route_changed", changed.reason)

        // Backoff prevents immediate automatic rebuild loop on same session.
        val blocked = AudioOutputRecoveryPolicy.decide(
            state = changed.state,
            signal = AudioRouteSignal(routeId = 2, isBluetooth = true, timestampStalled = true, pcmAccepted = true),
            eligible = true,
            nowMs = 105_000L
        )
        assertFalse(blocked.shouldRebuildOutput)

        // User pause >= 1s then resume on suspect Bluetooth session triggers user_resume recovery.
        val paused = AudioOutputRecoveryPolicy.decide(
            state = blocked.state,
            signal = null,
            eligible = false,
            nowMs = 106_000L,
            userAction = OutputUserAction.PAUSE
        )
        val resumed = AudioOutputRecoveryPolicy.decide(
            state = paused.state,
            signal = AudioRouteSignal(routeId = 2, isBluetooth = true, timestampStalled = true, pcmAccepted = true),
            eligible = true,
            nowMs = 108_000L,
            userAction = OutputUserAction.RESUME
        )
        assertTrue(resumed.shouldRebuildOutput)
        assertEquals("user_resume", resumed.reason)
    }

    @Test
    fun playbackClockStallDetectorTriggersOnlyWhenFrozenMidTrack() {
        val detector = PlaybackClockStallDetector(stallThresholdMs = 5_500L, cooldownMs = 20_000L)
        assertFalse(detector.observe("t1", isPlaying = true, isBuffering = false, positionMs = 60_000L, durationMs = 210_000L, elapsedRealtimeMs = 1_000L))
        assertFalse(detector.observe("t1", isPlaying = true, isBuffering = false, positionMs = 60_010L, durationMs = 210_000L, elapsedRealtimeMs = 5_000L))
        assertTrue(detector.observe("t1", isPlaying = true, isBuffering = false, positionMs = 60_015L, durationMs = 210_000L, elapsedRealtimeMs = 6_600L))
        // Cooldown prevents spamming immediately.
        assertFalse(detector.observe("t1", isPlaying = true, isBuffering = false, positionMs = 60_015L, durationMs = 210_000L, elapsedRealtimeMs = 15_000L))
        // Buffering resets stall timer.
        assertFalse(detector.observe("t1", isPlaying = true, isBuffering = true, positionMs = 60_015L, durationMs = 210_000L, elapsedRealtimeMs = 30_000L))
        assertFalse(detector.observe("t1", isPlaying = true, isBuffering = false, positionMs = 60_015L, durationMs = 210_000L, elapsedRealtimeMs = 31_000L))
    }
}
