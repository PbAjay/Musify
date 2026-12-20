package com.ajayrajesh.musify.insights

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ajayrajesh.musify.model.ListeningRecord
import com.ajayrajesh.musify.model.Song
import com.ajayrajesh.musify.ui.components.rememberReducedMotionEnabled
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.WeekFields
import java.util.Locale

/**
 * Clean-room Musify Wrapped & Time Machine Analytics Engine + Full-Screen Story UI.
 *
 * - Runs 100% locally on [ListeningRecord] history with zero cloud dependency or tracking.
 * - Computes total listening time, top songs, top artists, completion ratio, daily listening
 *   streaks, listening persona, and monthly/weekly Time Machine capsules.
 */
data class RankedSongStat(
    val song: Song,
    val playCount: Int,
    val completedCount: Int,
    val totalListenedMs: Long
) {
    val completionRate: Float
        get() = if (playCount > 0) completedCount.toFloat() / playCount.toFloat() else 0f
}

data class RankedArtistStat(
    val artist: String,
    val playCount: Int,
    val totalListenedMs: Long
)

data class WrappedSummary(
    val label: String,
    val totalPlays: Int,
    val uniqueSongs: Int,
    val uniqueArtists: Int,
    val totalListenedMs: Long,
    val longestStreakDays: Int,
    val peakHourOfDay: Int,
    val listenerPersona: String,
    val topSongs: List<RankedSongStat>,
    val topArtists: List<RankedArtistStat>
) {
    val totalMinutes: Long get() = totalListenedMs / 60_000L
    val totalHours: Double get() = totalListenedMs.toDouble() / 3_600_000.0
}

data class TimeMachineCapsule(
    val periodKey: String,
    val displayTitle: String,
    val totalPlays: Int,
    val totalMinutes: Long,
    val topArtist: String,
    val topSongs: List<Song>
)

object MusifyWrappedEngine {

    fun buildWrapped(
        history: List<ListeningRecord>,
        label: String = "Musify Wrapped",
        zoneId: ZoneId = ZoneId.systemDefault()
    ): WrappedSummary {
        if (history.isEmpty()) {
            return WrappedSummary(
                label = label,
                totalPlays = 0,
                uniqueSongs = 0,
                uniqueArtists = 0,
                totalListenedMs = 0L,
                longestStreakDays = 0,
                peakHourOfDay = 20,
                listenerPersona = "Fresh Explorer",
                topSongs = emptyList(),
                topArtists = emptyList()
            )
        }

        val totalMs = history.sumOf { it.listenedMs.coerceAtLeast(0L) }
        val songGroups = history.groupBy { it.song.id }
        val topSongs = songGroups.values.map { records ->
            RankedSongStat(
                song = records.first().song,
                playCount = records.size,
                completedCount = records.count { it.completed },
                totalListenedMs = records.sumOf { it.listenedMs.coerceAtLeast(0L) }
            )
        }.sortedWith(
            compareByDescending<RankedSongStat> { it.totalListenedMs }
                .thenByDescending { it.playCount }
        )

        val artistGroups = history
            .filter { it.song.artist.isNotBlank() }
            .groupBy { it.song.artist.trim() }
        val topArtists = artistGroups.map { (artist, records) ->
            RankedArtistStat(
                artist = artist,
                playCount = records.size,
                totalListenedMs = records.sumOf { it.listenedMs.coerceAtLeast(0L) }
            )
        }.sortedWith(
            compareByDescending<RankedArtistStat> { it.totalListenedMs }
                .thenByDescending { it.playCount }
        )

        val hourCounts = IntArray(24)
        val uniqueDays = HashSet<LocalDate>()
        for (rec in history) {
            val zdt = Instant.ofEpochMilli(rec.playedAt).atZone(zoneId)
            hourCounts[zdt.hour]++
            uniqueDays.add(zdt.toLocalDate())
        }
        val peakHour = hourCounts.indices.maxByOrNull { hourCounts[it] } ?: 20
        val longestStreak = computeLongestDailyStreak(uniqueDays)
        val completionRatio = history.count { it.completed }.toFloat() / history.size.toFloat()

        val persona = when {
            peakHour in 22..23 || peakHour in 0..3 -> "Midnight Audiophile"
            peakHour in 5..9 -> "Morning Ritualist"
            completionRatio >= 0.80f && topSongs.size >= 10 -> "Deep Album Listener"
            topArtists.size >= 15 -> "Genre Nomad"
            else -> "Rhythm Chaser"
        }

        return WrappedSummary(
            label = label,
            totalPlays = history.size,
            uniqueSongs = songGroups.size,
            uniqueArtists = artistGroups.size,
            totalListenedMs = totalMs,
            longestStreakDays = longestStreak,
            peakHourOfDay = peakHour,
            listenerPersona = persona,
            topSongs = topSongs.take(10),
            topArtists = topArtists.take(10)
        )
    }

    internal fun computeLongestDailyStreak(days: Set<LocalDate>): Int {
        if (days.isEmpty()) return 0
        val sorted = days.sorted()
        var best = 1
        var current = 1
        for (i in 1 until sorted.size) {
            if (sorted[i] == sorted[i - 1].plusDays(1)) {
                current++
                if (current > best) best = current
            } else {
                current = 1
            }
        }
        return best
    }
}

object TimeMachineEngine {
    private val monthFormatter = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.US)

    /** Groups listening history into reverse-chronological monthly capsules (`YYYY-MM`). */
    fun buildMonthlyCapsules(
        history: List<ListeningRecord>,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<TimeMachineCapsule> {
        if (history.isEmpty()) return emptyList()
        val grouped = history.groupBy { rec ->
            val zdt = Instant.ofEpochMilli(rec.playedAt).atZone(zoneId)
            YearMonth.of(zdt.year, zdt.monthValue)
        }
        return grouped.entries
            .sortedByDescending { it.key }
            .map { (ym, records) ->
                val wrapped = MusifyWrappedEngine.buildWrapped(records, label = ym.format(monthFormatter), zoneId = zoneId)
                TimeMachineCapsule(
                    periodKey = ym.toString(),
                    displayTitle = ym.format(monthFormatter),
                    totalPlays = wrapped.totalPlays,
                    totalMinutes = wrapped.totalMinutes,
                    topArtist = wrapped.topArtists.firstOrNull()?.artist ?: "Various Artists",
                    topSongs = wrapped.topSongs.take(5).map { it.song }
                )
            }
    }

    /** Groups listening history into reverse-chronological ISO weekly capsules (`YYYY-Www`). */
    fun buildWeeklyCapsules(
        history: List<ListeningRecord>,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<TimeMachineCapsule> {
        if (history.isEmpty()) return emptyList()
        val wf = WeekFields.ISO
        val grouped = history.groupBy { rec ->
            val date = Instant.ofEpochMilli(rec.playedAt).atZone(zoneId).toLocalDate()
            val weekYear = date.get(wf.weekBasedYear())
            val weekNum = date.get(wf.weekOfWeekBasedYear())
            String.format(Locale.US, "%04d-W%02d", weekYear, weekNum)
        }
        return grouped.entries
            .sortedByDescending { it.key }
            .map { (key, records) ->
                val wrapped = MusifyWrappedEngine.buildWrapped(records, label = key, zoneId = zoneId)
                TimeMachineCapsule(
                    periodKey = key,
                    displayTitle = "Week $key",
                    totalPlays = wrapped.totalPlays,
                    totalMinutes = wrapped.totalMinutes,
                    topArtist = wrapped.topArtists.firstOrNull()?.artist ?: "Various Artists",
                    topSongs = wrapped.topSongs.take(5).map { it.song }
                )
            }
    }
}

/**
 * Full-screen Instagram-story style Musify Wrapped pager overlay.
 * Tap right half to advance, left half to go back, or swipe freely.
 */
@Composable
fun MusifyWrappedStoryOverlay(
    summary: WrappedSummary,
    accentColor: Color,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val slideCount = 4
    val pagerState = rememberPagerState(pageCount = { slideCount })
    val scope = rememberCoroutineScope()
    val reducedMotion = rememberReducedMotionEnabled()

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF141122), Color(0xFF090810), Color(0xFF0E1822))
                )
            )
            .statusBarsPadding()
            .pointerInput(pagerState) {
                detectTapGestures { offset ->
                    val goBack = offset.x < size.width * 0.32f
                    val target = if (goBack) {
                        (pagerState.currentPage - 1).coerceAtLeast(0)
                    } else {
                        (pagerState.currentPage + 1).coerceAtMost(slideCount - 1)
                    }
                    scope.launch {
                        if (reducedMotion) pagerState.scrollToPage(target)
                        else pagerState.animateScrollToPage(target)
                    }
                }
            }
    ) {
        // Story progress segments + Close button
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .align(Alignment.TopCenter)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                for (i in 0 until slideCount) {
                    val fillTarget = if (i <= pagerState.currentPage) 1f else 0f
                    val fill by animateFloatAsState(
                        targetValue = fillTarget,
                        animationSpec = tween(if (reducedMotion) 0 else 280),
                        label = "storyBar$i"
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(3.dp)
                            .clip(RoundedCornerShape(50))
                            .background(Color.White.copy(alpha = 0.22f))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(fill)
                                .height(3.dp)
                                .background(accentColor)
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = summary.label.uppercase(),
                    color = accentColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 1.4.sp
                )
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.12f))
                        .clickable { onDismiss() },
                    contentAlignment = Alignment.Center
                ) {
                    Text("✕", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 88.dp)
        ) { page ->
            when (page) {
                0 -> WrappedHeroSlide(
                    eyebrow = "YOUR SOUNDTRACK",
                    bigValue = "${summary.totalMinutes} min",
                    subtitle = "${summary.totalPlays} plays across ${summary.uniqueSongs} tracks & ${summary.uniqueArtists} artists",
                    accentColor = accentColor
                )
                1 -> WrappedHeroSlide(
                    eyebrow = "TOP ARTIST",
                    bigValue = summary.topArtists.firstOrNull()?.artist ?: "Discover More",
                    subtitle = summary.topArtists.firstOrNull()?.let {
                        "${it.playCount} plays • ${it.totalListenedMs / 60_000L} minutes together"
                    } ?: "Keep listening to unlock your #1 artist",
                    accentColor = accentColor
                )
                2 -> WrappedTopSongsSlide(summary = summary, accentColor = accentColor)
                else -> WrappedHeroSlide(
                    eyebrow = "LISTENING PERSONA",
                    bigValue = summary.listenerPersona,
                    subtitle = "Longest streak: ${summary.longestStreakDays} day(s) • Peak hour: ${summary.peakHourOfDay}:00",
                    accentColor = accentColor
                )
            }
        }
    }
}

@Composable
private fun WrappedHeroSlide(
    eyebrow: String,
    bigValue: String,
    subtitle: String,
    accentColor: Color
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = eyebrow,
            color = accentColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 2.sp
        )
        Spacer(Modifier.height(14.dp))
        Text(
            text = bigValue,
            color = Color.White,
            fontSize = 36.sp,
            fontWeight = FontWeight.ExtraBold,
            textAlign = TextAlign.Center,
            lineHeight = 42.sp
        )
        Spacer(Modifier.height(14.dp))
        Text(
            text = subtitle,
            color = Color.White.copy(alpha = 0.72f),
            fontSize = 15.sp,
            textAlign = TextAlign.Center,
            lineHeight = 22.sp
        )
    }
}

@Composable
private fun WrappedTopSongsSlide(
    summary: WrappedSummary,
    accentColor: Color
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = "TOP TRACKS ON REPEAT",
            color = accentColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.8.sp
        )
        Spacer(Modifier.height(16.dp))
        summary.topSongs.take(5).forEachIndexed { idx, stat ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.White.copy(alpha = 0.07f))
                    .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(14.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "#${idx + 1}",
                    color = accentColor,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.padding(end = 12.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stat.song.title,
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${stat.song.artist} • ${stat.playCount} plays",
                        color = Color.White.copy(alpha = 0.65f),
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
