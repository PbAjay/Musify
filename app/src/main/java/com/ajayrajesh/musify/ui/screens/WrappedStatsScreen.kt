package com.ajayrajesh.musify.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ajayrajesh.musify.ui.theme.MusifyAccent
import com.ajayrajesh.musify.ui.theme.MusifyBackground
import com.ajayrajesh.musify.ui.theme.MusifyEmerald
import com.ajayrajesh.musify.ui.theme.MusifyMagenta
import com.ajayrajesh.musify.ui.theme.MusifySurface
import com.ajayrajesh.musify.ui.theme.MusifySurfaceElevated
import com.ajayrajesh.musify.ui.theme.MusifyTextMuted
import com.ajayrajesh.musify.insights.ListeningReceiptOverlay
import com.ajayrajesh.musify.insights.MusifyWrappedEngine
import com.ajayrajesh.musify.insights.MusifyWrappedStoryOverlay
import com.ajayrajesh.musify.insights.TimeMachineEngine
import com.ajayrajesh.musify.viewmodel.MusifyViewModel

@Composable
fun WrappedStatsScreen(
    vm: MusifyViewModel,
    onBack: () -> Unit,
    onOpenPlayer: () -> Unit
) {
    val history by vm.history.collectAsStateWithLifecycle()
    val stats = remember(history) { vm.computeListeningStats() }
    val pastWeeks = remember(history) { vm.computePastWeeks() }
    val wrappedSummary = remember(history) { MusifyWrappedEngine.buildWrapped(history, "Musify Wrapped") }
    val timeMachineCapsules = remember(history) { TimeMachineEngine.buildMonthlyCapsules(history) }
    val settings by vm.settings.collectAsStateWithLifecycle()
    var showStoryWrapped by remember { mutableStateOf(false) }
    var showReceipt by remember { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxSize()) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MusifyBackground)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Rounded.ArrowBack, contentDescription = "Back", tint = Color.White)
            }
            Text(
                text = "Listening stats",
                color = Color.White,
                fontSize = 19.sp,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.weight(1f)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(MusifyEmerald.copy(alpha = 0.24f))
                        .clickable { showReceipt = true }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text("Receipt", color = MusifyEmerald, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(MusifyAccent.copy(alpha = 0.28f))
                        .clickable { showStoryWrapped = true }
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text("Play Story", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Column {
                    Text(
                        text = "This week",
                        color = Color.White,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Black
                    )
                    Text(
                        text = stats.weekRangeLabel,
                        color = MusifyTextMuted,
                        fontSize = 13.sp
                    )
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(MusifySurface)
                                .padding(14.dp)
                        ) {
                            Text("Minutes listened", color = MusifyTextMuted, fontSize = 12.sp)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "${stats.minutesThisWeek}",
                                color = Color.White,
                                fontSize = 34.sp,
                                fontWeight = FontWeight.Black
                            )
                            Text(
                                text = "${stats.streamsThisWeek} plays this week",
                                color = MusifyEmerald,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(MusifySurface)
                                .padding(14.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Text("Top artist", color = MusifyTextMuted, fontSize = 12.sp)
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = stats.topArtist ?: "No artist yet",
                                    color = Color.White,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(Modifier.height(12.dp))
                            if (stats.topArtistArtUrl.isNotBlank()) {
                                AsyncImage(
                                    model = stats.topArtistArtUrl,
                                    contentDescription = stats.topArtist,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(112.dp)
                                        .clip(CircleShape)
                                        .background(MusifySurfaceElevated)
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(112.dp)
                                        .clip(CircleShape)
                                        .background(MusifySurfaceElevated),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = MusifyAccent, modifier = Modifier.size(36.dp))
                                }
                            }
                        }
                    }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(MusifySurface)
                            .clickable(enabled = stats.topSong != null) {
                                stats.topSong?.let { top ->
                                    vm.playSong(top, stats.topSongs.map { it.first }, contextLabel = "Listening Stats")
                                    onOpenPlayer()
                                }
                            }
                            .padding(14.dp)
                    ) {
                        Text("Top song", color = MusifyTextMuted, fontSize = 12.sp)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = stats.topSong?.title ?: "No tracks yet",
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (stats.topSongPlays > 0) {
                            Text("${stats.topSongPlays} plays", color = MusifyMagenta, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Spacer(Modifier.height(10.dp))
                        if (stats.topSong != null && stats.topSong.thumbnailUrl.isNotBlank()) {
                            AsyncImage(
                                model = stats.topSong.thumbnailUrl,
                                contentDescription = stats.topSong.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MusifySurfaceElevated)
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MusifySurfaceElevated),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = MusifyTextMuted, modifier = Modifier.size(40.dp))
                            }
                        }
                    }
                }
            }

            item {
                Text("Past weeks", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
            }

            itemsIndexed(pastWeeks) { _, wk ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MusifySurface)
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(MusifySurfaceElevated),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = MusifyTextMuted)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(wk.rangeLabel, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text(
                            text = if (wk.minutes > 0)
                                "${wk.minutes} min • Top: ${wk.topSongTitle ?: "Various"}"
                            else
                                "No listening stats for this week",
                            color = MusifyTextMuted,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (timeMachineCapsules.isNotEmpty()) {
                item {
                    Spacer(Modifier.height(10.dp))
                    Text("Time Machine", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
                }
                itemsIndexed(timeMachineCapsules.take(12)) { _, cap ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MusifySurface)
                            .clickable {
                                cap.topSongs.firstOrNull()?.let { first ->
                                    vm.playSong(first, cap.topSongs, contextLabel = "Time Machine • ${cap.displayTitle}")
                                    onOpenPlayer()
                                }
                            }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(cap.displayTitle, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text(
                                text = "${cap.totalMinutes} min • ${cap.totalPlays} plays • Top: ${cap.topArtist}",
                                color = MusifyTextMuted,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text("Play", color = MusifyEmerald, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
    if (showStoryWrapped) {
        MusifyWrappedStoryOverlay(
            summary = wrappedSummary,
            accentColor = MusifyEmerald,
            onDismiss = { showStoryWrapped = false }
        )
    }
    if (showReceipt) {
        ListeningReceiptOverlay(
            history = history,
            listenerName = settings.listenerName,
            onDismiss = { showReceipt = false }
        )
    }
    }
}
