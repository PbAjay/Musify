package com.ajayrajesh.musify.ui.components

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ajayrajesh.musify.data.lyrics.LyricsOffsetStore
import com.ajayrajesh.musify.data.lyrics.LyricsRomanizer
import com.ajayrajesh.musify.data.lyrics.SyncedLyricsEngine
import com.ajayrajesh.musify.model.LyricsData
import java.io.File
import kotlin.math.abs

/**
 * Standalone Apple-Style Depth-Blurred Lyrics Studio for Musify v1.6.0.
 *
 * - Crisp glowing active lyric line with progressive distance-based depth blur (`Modifier.blur`
 *   on Android 12+) and alpha/size falloff on surrounding lines.
 * - Inline `±ms` timing offset stepper persisted locally per track via [LyricsOffsetStore].
 * - Automatic 100% offline **Romanize (`Aa`)** toggle when Malayalam, Hindi, Tamil, Japanese,
 *   or Korean script is detected.
 * - Tap any synced lyric line to seek directly to that moment.
 */
@Composable
fun DepthBlurredLyricsView(
    trackId: String,
    lyrics: LyricsData?,
    positionMs: Long,
    accentColor: Color,
    onSeekToMs: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val reducedMotion = rememberReducedMotionEnabled()
    val offsetStore = remember(context) {
        LyricsOffsetStore(File(context.filesDir, "musify_lyrics_offsets.tsv"))
    }
    var offsetMs by remember(trackId) { mutableLongStateOf(offsetStore.getOffsetMs(trackId)) }
    var romanizeEnabled by remember(trackId) { mutableStateOf(false) }

    val syncedLines = remember(lyrics) {
        lyrics?.syncedLines?.filter { it.text.isNotBlank() }.orEmpty()
    }
    val plainLines = remember(lyrics) {
        lyrics?.plainLyrics.orEmpty().lines().map { it.trim() }.filter { it.isNotBlank() }
    }
    val rawLines = remember(syncedLines, plainLines, lyrics) {
        when {
            lyrics == null -> emptyList()
            lyrics.isInstrumental -> listOf("♪ Instrumental ♪")
            syncedLines.isNotEmpty() -> syncedLines.map { it.text }
            else -> plainLines
        }
    }
    val supportsRomanization = remember(rawLines) {
        rawLines.any { LyricsRomanizer.needsRomanization(it) }
    }
    val displayLines = remember(rawLines, romanizeEnabled) {
        if (romanizeEnabled) LyricsRomanizer.romanizeLines(rawLines) else rawLines
    }

    val activeIndex = remember(syncedLines, positionMs, offsetMs) {
        SyncedLyricsEngine.findActiveLineIndex(syncedLines, positionMs, offsetMs)
    }

    val listState = rememberLazyListState()
    LaunchedEffect(activeIndex, reducedMotion) {
        if (activeIndex >= 0 && activeIndex < displayLines.size) {
            val target = (activeIndex - 2).coerceAtLeast(0)
            if (reducedMotion) {
                listState.scrollToItem(target)
            } else {
                listState.animateScrollToItem(target)
            }
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Inline Controls Bar: Offset Steppers + Offline Romanization Toggle
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (syncedLines.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color.Black.copy(alpha = 0.45f))
                        .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(50))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "-100ms",
                        color = Color.White.copy(alpha = 0.82f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable {
                            offsetMs = offsetStore.nudgeOffsetMs(trackId, -100L)
                        }
                    )
                    Text(
                        text = if (offsetMs == 0L) "Sync 0ms" else "${if (offsetMs > 0) "+" else ""}${offsetMs}ms",
                        color = if (offsetMs == 0L) Color.White.copy(alpha = 0.65f) else accentColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.clickable {
                            offsetStore.clearOffset(trackId)
                            offsetMs = 0L
                        }
                    )
                    Text(
                        text = "+100ms",
                        color = Color.White.copy(alpha = 0.82f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable {
                            offsetMs = offsetStore.nudgeOffsetMs(trackId, 100L)
                        }
                    )
                }
            } else {
                Spacer(Modifier.height(1.dp))
            }

            if (supportsRomanization) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (romanizeEnabled) accentColor.copy(alpha = 0.30f) else Color.Black.copy(alpha = 0.45f))
                        .border(
                            1.dp,
                            if (romanizeEnabled) accentColor.copy(alpha = 0.7f) else Color.White.copy(alpha = 0.16f),
                            RoundedCornerShape(50)
                        )
                        .clickable { romanizeEnabled = !romanizeEnabled }
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = if (romanizeEnabled) "Aa On" else "Aa Romanize",
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        if (displayLines.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "Lyrics unavailable for this track",
                    color = Color.White.copy(alpha = 0.65f),
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center
                )
            }
            return
        }

        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            itemsIndexed(displayLines) { idx, line ->
                val isSynced = syncedLines.isNotEmpty()
                val dist = if (isSynced && activeIndex >= 0) abs(idx - activeIndex) else 0
                val isCurrent = isSynced && idx == activeIndex
                val lineAlpha = when {
                    !isSynced -> 0.86f
                    isCurrent -> 1.0f
                    dist == 1 -> 0.56f
                    dist == 2 -> 0.36f
                    else -> 0.22f
                }
                val blurRadius = when {
                    !isSynced || isCurrent || reducedMotion || Build.VERSION.SDK_INT < Build.VERSION_CODES.S -> 0.dp
                    dist == 1 -> 1.4.dp
                    dist == 2 -> 2.8.dp
                    else -> 4.2.dp
                }
                val seekTarget = syncedLines.getOrNull(idx)?.timeMs

                Text(
                    text = line,
                    style = TextStyle(
                        color = Color.White.copy(alpha = lineAlpha),
                        fontSize = if (isCurrent) 22.sp else 18.sp,
                        fontWeight = if (isCurrent) FontWeight.ExtraBold else FontWeight.SemiBold,
                        lineHeight = if (isCurrent) 30.sp else 25.sp,
                        shadow = if (isCurrent) {
                            Shadow(
                                color = accentColor.copy(alpha = 0.55f),
                                offset = Offset(0f, 0f),
                                blurRadius = 18f
                            )
                        } else {
                            null
                        }
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .alpha(lineAlpha)
                        .then(if (blurRadius > 0.dp) Modifier.blur(blurRadius) else Modifier)
                        .then(
                            if (seekTarget != null) {
                                Modifier.clickable {
                                    onSeekToMs((seekTarget - offsetMs).coerceAtLeast(0L))
                                }
                            } else Modifier
                        )
                        .padding(vertical = 2.dp)
                )
            }
        }
    }
}
