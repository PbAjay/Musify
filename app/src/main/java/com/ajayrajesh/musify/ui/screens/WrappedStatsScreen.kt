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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
import com.ajayrajesh.musify.model.WrappedPeriod
import com.ajayrajesh.musify.ui.theme.MusifyAccent
import com.ajayrajesh.musify.ui.theme.MusifyBackground
import com.ajayrajesh.musify.ui.theme.MusifyEmerald
import com.ajayrajesh.musify.ui.theme.MusifyMagenta
import com.ajayrajesh.musify.ui.theme.MusifySurface
import com.ajayrajesh.musify.ui.theme.MusifySurfaceElevated
import com.ajayrajesh.musify.ui.theme.MusifyTextMuted
import com.ajayrajesh.musify.viewmodel.MusifyViewModel

@Composable
fun WrappedStatsScreen(
    vm: MusifyViewModel,
    initialPeriod: WrappedPeriod,
    onBack: () -> Unit,
    onOpenPlayer: () -> Unit
) {
    val history by vm.history.collectAsState()
    var selectedPeriod by remember { mutableStateOf(initialPeriod) }

    val summary = remember(history, selectedPeriod) { vm.computeWrapped(selectedPeriod) }
    val pastWeeks = remember(history) { vm.computePastWeeks() }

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
                text = "Listening stats & Wrapped",
                color = Color.White,
                fontSize = 19.sp,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.weight(1f)
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            WrappedPeriod.entries.forEach { period ->
                val selected = selectedPeriod == period
                FilterChip(
                    selected = selected,
                    onClick = { selectedPeriod = period },
                    label = {
                        Text(
                            text = when (period) {
                                WrappedPeriod.WEEKLY -> "Weekly"
                                WrappedPeriod.MONTHLY -> "Monthly"
                                WrappedPeriod.YEARLY -> "2026 Yearly"
                            },
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                        )
                    },
                    shape = RoundedCornerShape(50),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MusifyEmerald,
                        selectedLabelColor = Color.Black,
                        containerColor = MusifySurfaceElevated,
                        labelColor = Color.White
                    ),
                    border = null
                )
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Column {
                    Text(
                        text = summary.period.label,
                        color = Color.White,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Black
                    )
                    Text(
                        text = summary.dateRangeLabel,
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
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "${summary.totalMinutes}",
                                color = Color.White,
                                fontSize = 34.sp,
                                fontWeight = FontWeight.Black
                            )
                            Text(
                                text = "${summary.totalStreams} plays • ${summary.uniqueArtists} artists",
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
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = summary.topArtist ?: "Play songs to unlock",
                                    color = Color.White,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(modifier = Modifier.height(12.dp))
                            if (summary.topArtistArtUrl.isNotBlank()) {
                                AsyncImage(
                                    model = summary.topArtistArtUrl,
                                    contentDescription = summary.topArtist,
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
                            .clickable(enabled = summary.topSong != null) {
                                summary.topSong?.let { top ->
                                    vm.playSong(top, summary.topSongs.map { it.first }, contextLabel = summary.period.label)
                                    onOpenPlayer()
                                }
                            }
                            .padding(14.dp)
                    ) {
                        Text("Top song", color = MusifyTextMuted, fontSize = 12.sp)
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = summary.topSong?.title ?: "No tracks yet",
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (summary.topSongPlays > 0) {
                            Text(
                                text = "${summary.topSongPlays} plays",
                                color = MusifyMagenta,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        if (summary.topSong != null && summary.topSong.thumbnailUrl.isNotBlank()) {
                            AsyncImage(
                                model = summary.topSong.thumbnailUrl,
                                contentDescription = summary.topSong.title,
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
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            Brush.horizontalGradient(listOf(Color(0xFF3B1D7A), Color(0xFF701A75)))
                        )
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = Color.White)
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text("Your Signature Vibe", color = Color.White.copy(alpha = 0.78f), fontSize = 11.sp)
                        Text(summary.topVibe, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
                    }
                }
            }

            if (summary.topSongs.isNotEmpty()) {
                item {
                    Text(
                        text = "Top Tracks (${summary.topSongs.size})",
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
                itemsIndexed(summary.topSongs) { idx, (song, count) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MusifySurface)
                            .clickable {
                                vm.playSong(song, summary.topSongs.map { it.first }, contextLabel = summary.period.label)
                                onOpenPlayer()
                            }
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "#${idx + 1}",
                            color = if (idx == 0) MusifyEmerald else MusifyTextMuted,
                            fontWeight = FontWeight.Black,
                            fontSize = 14.sp,
                            modifier = Modifier.width(30.dp)
                        )
                        AsyncImage(
                            model = song.thumbnailUrl,
                            contentDescription = song.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(46.dp)
                                .clip(RoundedCornerShape(8.dp))
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(song.title, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(song.artist, color = MusifyTextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text("$count plays", color = MusifyAccent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            if (selectedPeriod == WrappedPeriod.WEEKLY) {
                item {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Past weeks",
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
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
                        Spacer(modifier = Modifier.width(12.dp))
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
            }
        }
    }
}
