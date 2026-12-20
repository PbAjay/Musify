package com.ajayrajesh.musify

import com.ajayrajesh.musify.data.StreamCandidateMeta
import com.ajayrajesh.musify.data.TrackVersionMatcher
import com.ajayrajesh.musify.data.VerifiedStreamPinStore
import com.ajayrajesh.musify.data.lyrics.LyricsLookupQuery
import com.ajayrajesh.musify.data.lyrics.LyricsOffsetStore
import com.ajayrajesh.musify.data.lyrics.LyricsProviderCandidate
import com.ajayrajesh.musify.data.lyrics.LyricsRomanizer
import com.ajayrajesh.musify.data.lyrics.LyricsTimingTier
import com.ajayrajesh.musify.data.lyrics.SyncedLyricsEngine
import com.ajayrajesh.musify.data.lyrics.SyncedLyricsProvider
import com.ajayrajesh.musify.ui.theme.OklchThemeEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MusifyPhase3ObsidianLyricsTest {

    @Test
    fun oklchGamutClampAndContrastHoldAcrossAll360Hues() {
        for (h in 0 until 360 step 5) {
            val clamped = OklchThemeEngine.clampChromaToGamut(0.72, 0.35, h.toDouble())
            assertTrue("Chroma out of gamut at hue=$h: $clamped", OklchThemeEngine.isInSrgbGamut(0.72, clamped, h.toDouble()))
            val argb = OklchThemeEngine.oklchToArgb(0.72, clamped, h.toDouble())
            assertEquals(0xFF, (argb ushr 24) and 0xFF)
        }

        // Vivid red cover should produce a dark surface with strong WCAG contrast against white text.
        val redPixels = IntArray(400) { 0xFFE5253F.toInt() }
        val seed = OklchThemeEngine.extractFromArgbPixels(redPixels)
        assertFalse(seed.isMonochromeFallback)
        val contrastWithWhite = OklchThemeEngine.contrastRatio(0xFFFFFFFF.toInt(), seed.surfaceDarkArgb)
        assertTrue("Expected high WCAG contrast >= 12.0 on dark surface, got $contrastWithWhite", contrastWithWhite >= 12.0)

        // Pure gray cover should cleanly take monochrome fallback instead of crashing.
        val grayPixels = IntArray(400) { 0xFF555555.toInt() }
        val monoSeed = OklchThemeEngine.extractFromArgbPixels(grayPixels)
        assertTrue(monoSeed.isMonochromeFallback)
    }

    @Test
    fun syncedLyricsWaterfallNeverSettlesForPlainWhenSyncedExists() = runBlocking {
        val plainProvider = SyncedLyricsProvider {
            LyricsProviderCandidate(
                providerName = "PlainOnlySource",
                plainLyrics = "Line one of the song\nLine two of the song\nLine three of the song"
            )
        }
        val syncedProvider = SyncedLyricsProvider {
            LyricsProviderCandidate(
                providerName = "LineSyncedSource",
                syncedLrc = "[00:10.00]Line one\n[00:20.00]Line two\n[00:30.00]Line three"
            )
        }
        val wordProvider = SyncedLyricsProvider {
            LyricsProviderCandidate(
                providerName = "WordSyncedSource",
                syncedLrc = "[00:10.00]<00:10.00>Line <00:10.50>one\n[00:20.00]<00:20.00>Line <00:20.50>two\n[00:30.00]<00:30.00>Line <00:30.50>three"
            )
        }

        val q = LyricsLookupQuery("t1", "Song", "Artist", durationMs = 180_000L)
        val lineResult = SyncedLyricsEngine.fetchSyncedFirst(q, listOf(plainProvider, syncedProvider))
        assertNotNull(lineResult)
        assertEquals(LyricsTimingTier.LINE_SYNCED, lineResult!!.timingTier)
        assertEquals("LineSyncedSource", lineResult.providerName)

        val wordResult = SyncedLyricsEngine.fetchSyncedFirst(q, listOf(plainProvider, syncedProvider, wordProvider))
        assertNotNull(wordResult)
        assertEquals(LyricsTimingTier.WORD_SYNCED, wordResult!!.timingTier)
        assertEquals("WordSyncedSource", wordResult.providerName)
        assertEquals("Line one", wordResult.lyricsData.syncedLines[0].text)
        assertEquals(2, wordResult.richLines[0].words.size)
    }

    @Test
    fun lrcValidationStripsOutOfRangeTimestampsAndParsesTtml() {
        val dirtyLrc = """
            [00:05.00]First line
            [00:15.50]Second line
            [00:25.00]Third line
            [04:30.00]Out of range line past 3 min track
        """.trimIndent()

        val cleaned = SyncedLyricsEngine.validateAndStripLrc(dirtyLrc, durationMs = 180_000L)
        val parsed = SyncedLyricsEngine.parseLrcWithOptionalWords(cleaned)
        assertEquals(3, parsed.size)
        assertEquals(25_000L, parsed.last().timeMs)

        // Fewer than 3 timed lines must be rejected as implausible.
        assertFalse(SyncedLyricsEngine.isSyncedPlausible(parsed.take(2), durationMs = 180_000L))

        val ttml = """
            <tt><body><div>
              <p begin="00:05.000" end="00:09.000">Hello &amp; welcome</p>
              <p begin="12.5s" end="16.0s">Second &apos;line&apos;</p>
              <p begin="20000ms">Third line</p>
            </div></body></tt>
        """.trimIndent()
        val ttmlLines = SyncedLyricsEngine.parseTtml(ttml, durationMs = 120_000L)
        assertEquals(3, ttmlLines.size)
        assertEquals("Hello & welcome", ttmlLines[0].text)
        assertEquals(12_500L, ttmlLines[1].timeMs)
        assertEquals("Second 'line'", ttmlLines[1].text)
        assertEquals(20_000L, ttmlLines[2].timeMs)
    }

    @Test
    fun lyricsQueryBuilderSimplifiesMovieAndVideoSuffixes() {
        val queries = SyncedLyricsEngine.buildQueryPhrasings(
            LyricsLookupQuery(
                trackId = "yt1",
                title = "Kesariya (From \"Brahmastra\") [Official Video]",
                artist = "Arijit Singh, Pritam",
                album = "Brahmastra",
                durationMs = 268_000L
            )
        )
        assertTrue(queries.any { it.title == "Kesariya" && it.artist == "Arijit Singh" })
    }

    @Test
    fun lyricsOffsetStorePersistsAndClampsSafely() {
        val tmp = File.createTempFile("musify_offset_test_", ".tsv")
        try {
            val store = LyricsOffsetStore(tmp)
            assertEquals(300L, store.nudgeOffsetMs("trackA", 300L))
            assertEquals(LyricsOffsetStore.MAX_ABS_OFFSET_MS, store.setOffsetMs("trackB", 99_999L))

            val reloaded = LyricsOffsetStore(tmp)
            assertEquals(300L, reloaded.getOffsetMs("trackA"))
            assertEquals(LyricsOffsetStore.MAX_ABS_OFFSET_MS, reloaded.getOffsetMs("trackB"))

            reloaded.clearOffset("trackA")
            assertEquals(0L, reloaded.getOffsetMs("trackA"))
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun offlineRomanizerHandlesMalayalamHindiTamilKoreanJapaneseAndEnglish() {
        assertFalse(LyricsRomanizer.needsRomanization("Blinding Lights"))
        assertEquals("Blinding Lights", LyricsRomanizer.romanizeLine("Blinding Lights"))

        // Malayalam
        assertTrue(LyricsRomanizer.needsRomanization("മലയാളം"))
        val ml = LyricsRomanizer.romanizeLine("മലയാളം")
        assertTrue("Unexpected Malayalam romanization: $ml", ml.contains("malay") && ml.endsWith("m"))

        // Hindi (Devanagari)
        val hi = LyricsRomanizer.romanizeLine("तुम ही हो")
        assertTrue("Unexpected Hindi romanization: $hi", hi.contains("tum") && hi.contains("hee") && hi.contains("ho"))

        // Tamil
        val ta = LyricsRomanizer.romanizeLine("தமிழ்")
        assertTrue("Unexpected Tamil romanization: $ta", ta.contains("thamizh"))

        // Korean Hangul
        val ko = LyricsRomanizer.romanizeLine("사랑")
        assertEquals("sarang", ko)

        // Japanese Hiragana & Katakana
        val ja = LyricsRomanizer.romanizeLine("ありがとう カフェ")
        assertTrue("Unexpected Japanese romanization: $ja", ja.startsWith("arigatou"))
    }

    @Test
    fun trackVersionMatcherRanksStudioOriginalAboveLiveSlowedAndKaraoke() {
        val studio = StreamCandidateMeta("v_studio", "Kesariya", "Arijit Singh", 268L)
        val slowed = StreamCandidateMeta("v_slowed", "Kesariya (Slowed + Reverb)", "Lofi Vibes", 315L)
        val live = StreamCandidateMeta("v_live", "Kesariya (Live Concert)", "Arijit Singh", 340L)
        val karaoke = StreamCandidateMeta("v_karaoke", "Kesariya (Karaoke Version)", "Bollywood Karaoke", 268L)

        assertFalse(TrackVersionMatcher.hasVersionMismatch("Kesariya", studio.title))
        assertTrue(TrackVersionMatcher.hasVersionMismatch("Kesariya", slowed.title))
        assertTrue(TrackVersionMatcher.hasVersionMismatch("Kesariya", live.title))
        assertTrue(TrackVersionMatcher.isTributeOrKaraokeArtist(karaoke.artist, "Arijit Singh"))

        val ranked = TrackVersionMatcher.rankCandidates(
            queryTitle = "Kesariya",
            queryArtist = "Arijit Singh",
            expectedDurationSec = 268L,
            candidates = listOf(slowed, karaoke, live, studio)
        )
        assertEquals("v_studio", ranked.first().candidate.videoId)
        assertTrue(ranked.first().score > 0.90)
        assertTrue(ranked.last().score < 0.30)
    }

    @Test
    fun verifiedStreamPinStorePersistsAndUnpinsLocally() {
        val tmp = File.createTempFile("musify_pins_test_", ".tsv")
        try {
            val store = VerifiedStreamPinStore(tmp, clockMs = { 123_456L })
            assertNotNull(store.pin("song_1", "yt_exact_11", "Official Studio Audio"))

            val reloaded = VerifiedStreamPinStore(tmp)
            val pin = reloaded.getPinned("song_1")
            assertNotNull(pin)
            assertEquals("yt_exact_11", pin!!.videoId)
            assertEquals("Official Studio Audio", pin.label)

            reloaded.unpin("song_1")
            assertNull(reloaded.getPinned("song_1"))
        } finally {
            tmp.delete()
        }
    }
}
