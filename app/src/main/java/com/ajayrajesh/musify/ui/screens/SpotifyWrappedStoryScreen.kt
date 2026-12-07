package com.ajayrajesh.musify.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ajayrajesh.musify.model.WrappedArchiveSnapshot
import com.ajayrajesh.musify.ui.theme.MusifyAccent
import com.ajayrajesh.musify.ui.theme.MusifyEmerald
import com.ajayrajesh.musify.ui.theme.MusifyMagenta
import com.ajayrajesh.musify.ui.theme.MusifySurfaceElevated
import com.ajayrajesh.musify.ui.theme.MusifyTextMuted
import com.ajayrajesh.musify.viewmodel.MusifyViewModel
import com.ajayrajesh.musify.wrapped.WrappedStore
import kotlinx.coroutines.delay
import kotlin.math.cos
import kotlin.math.sin

private const val TOTAL_WRAPPED_SLIDES = 4

@Composable
fun SpotifyWrappedStoryScreen(
    vm: MusifyViewModel,
    onClose: () -> Unit,
    onOpenPlayer: () -> Unit
) {
    val snapshot by vm.wrappedSnapshot.collectAsState()
    var slideIndex by remember { mutableIntStateOf(0) }
    var slideProgress by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        vm.refreshWrappedSnapshot()
    }

    LaunchedEffect(slideIndex) {
        slideProgress = 0
        for (step in 1..100) {
            delay(55L)
            slideProgress = step
        }
        if (slideIndex + 1 < TOTAL_WRAPPED_SLIDES) {
            slideIndex++
        }
    }

    val infinite = rememberInfiniteTransition(label = "wrappedFlow")
    val wavePhase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (Math.PI * 2.0).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 6500, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wavePhase"
    )
    val glowPulse by infinite.animateFloat(
        initialValue = 0.85f,
        targetValue = 1.15f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "glowPulse"
    )

    val slidePalette = remember(slideIndex) {
        when (slideIndex) {
            0 -> listOf(Color(0xFF1D0738), Color(0xFF0A0514), Color(0xFF3B0A59))
            1 -> listOf(Color(0xFF062E24), Color(0xFF080A12), Color(0xFF1A103C))
            2 -> listOf(Color(0xFF3D0C2E), Color(0xFF0C0714), Color(0xFF1E1B4B))
            else -> listOf(Color(0xFF1E1042), Color(0xFF07050E), Color(0xFF4A0E4E))
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(slidePalette))
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            val c1 = Offset(
                x = w * (0.25f + 0.16f * cos(wavePhase)),
                y = h * (0.24f + 0.08f * sin(wavePhase))
            )
            val c2 = Offset(
                x = w * (0.78f + 0.14f * sin(wavePhase * 0.8f)),
                y = h * (0.55f + 0.10f * cos(wavePhase * 0.9f))
            )
            val c3 = Offset(
                x = w * (0.45f + 0.18f * cos(wavePhase * 1.1f + 1.2f)),
                y = h * (0.82f + 0.07f * sin(wavePhase + 0.5f))
            )

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x668B5CF6), Color.Transparent),
                    center = c1,
                    radius = w * 0.68f * glowPulse
                ),
                center = c1,
                radius = w * 0.68f * glowPulse
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x55EC4899), Color.Transparent),
                    center = c2,
                    radius = w * 0.58f
                ),
                center = c2,
                radius = w * 0.58f
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x441DB954), Color.Transparent),
                    center = c3,
                    radius = w * 0.52f
                ),
                center = c3,
                radius = w * 0.52f
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 18.dp, vertical = 10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                for (i in 0 until TOTAL_WRAPPED_SLIDES) {
                    val fillFraction = when {
                        i < slideIndex -> 1f
                        i == slideIndex -> (slideProgress / 100f).coerceIn(0f, 1f)
                        else -> 0f
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(3.dp)
                            .clip(RoundedCornerShape(50))
                            .background(Color.White.copy(alpha = 0.24f))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(fillFraction)
                                .height(3.dp)
                                .clip(RoundedCornerShape(50))
                                .background(Color.White)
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
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = MusifyEmerald, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "${snapshot.year} WRAPPED • SEASONAL EDITION",
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.sp
                    )
                }
                IconButton(onClick = onClose) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close Wrapped", tint = Color.White)
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                AnimatedContent(
                    targetState = slideIndex,
                    transitionSpec = {
                        fadeIn(tween(380)) togetherWith fadeOut(tween(260))
                    },
                    label = "wrappedSlide"
                ) { currentSlide ->
                    when (currentSlide) {
                        0 -> WrappedIntroSlide(snapshot)
                        1 -> WrappedTopSongsSlide(
                            snapshot = snapshot,
                            onPlaySong = { song, list ->
                                vm.playSong(song, list, contextLabel = "${snapshot.year} Wrapped")
                                onClose()
                                onOpenPlayer()
                            }
                        )
                        2 -> WrappedTopArtistSlide(snapshot)
                        else -> WrappedFinaleArchiveSlide(
                            snapshot = snapshot,
                            onReplay = { slideIndex = 0 },
                            onPurgeArchive = { vm.purgeWrappedArchiveNow() }
                        )
                    }
                }

                Row(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .weight(0.22f)
                            .fillMaxSize()
                            .clickable {
                                if (slideIndex > 0) slideIndex--
                            }
                    )
                    Spacer(modifier = Modifier.weight(0.56f))
                    Box(
                        modifier = Modifier
                            .weight(0.22f)
                            .fillMaxSize()
                            .clickable {
                                if (slideIndex + 1 < TOTAL_WRAPPED_SLIDES) slideIndex++
                            }
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = { if (slideIndex > 0) slideIndex-- },
                    enabled = slideIndex > 0
                ) {
                    Text("Previous", color = if (slideIndex > 0) Color.White else Color.White.copy(alpha = 0.3f))
                }

                Text(
                    text = "${slideIndex + 1} / $TOTAL_WRAPPED_SLIDES",
                    color = Color.White.copy(alpha = 0.75f),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )

                TextButton(
                    onClick = {
                        if (slideIndex + 1 < TOTAL_WRAPPED_SLIDES) slideIndex++ else onClose()
                    }
                ) {
                    Text(
                        text = if (slideIndex + 1 < TOTAL_WRAPPED_SLIDES) "Next" else "Finish",
                        color = MusifyEmerald,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
            }
        }
    }
}

@Composable
private fun WrappedIntroSlide(snapshot: WrappedArchiveSnapshot) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(vertical = 12.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column {
            Text(
                text = "Your ${snapshot.year}\nSoundscape",
                color = Color.White,
                fontSize = 36.sp,
                lineHeight = 40.sp,
                fontWeight = FontWeight.Black
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = "Every beat, melody, and replay collected into your ${snapshot.year} Wrapped story.",
                color = Color.White.copy(alpha = 0.8f),
                fontSize = 15.sp,
                lineHeight = 22.sp
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(Color.White.copy(alpha = 0.08f))
                .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(22.dp))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("TOTAL TIME IN SOUND", color = MusifyEmerald, fontSize = 11.sp, fontWeight = FontWeight.Black, letterSpacing = 1.4.sp)
            Text("${snapshot.totalMinutes} min", color = Color.White, fontSize = 44.sp, fontWeight = FontWeight.Black)
            Text(
                text = "${snapshot.totalStreams} plays • ${snapshot.uniqueTracks} tracks • ${snapshot.uniqueArtists} artists",
                color = Color.White.copy(alpha = 0.82f),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "Signature Vibe: ${snapshot.dominantVibe}",
                color = MusifyMagenta,
                fontSize = 14.sp,
                fontWeight = FontWeight.ExtraBold
            )
        }

        Text(
            text = "Tap Next or the right edge to reveal your Top Songs →",
            color = Color.White.copy(alpha = 0.65f),
            fontSize = 12.sp
        )
    }
}

@Composable
private fun WrappedTopSongsSlide(
    snapshot: WrappedArchiveSnapshot,
    onPlaySong: (com.ajayrajesh.musify.model.Song, List<com.ajayrajesh.musify.model.Song>) -> Unit
) {
    val songsOnly = remember(snapshot) { snapshot.topSongs.map { it.song } }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("Top Songs of ${snapshot.year}", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Black)
        Text("Your heaviest rotations captured in your Wrapped archive.", color = Color.White.copy(alpha = 0.75f), fontSize = 13.sp)

        if (snapshot.topSongs.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color.White.copy(alpha = 0.07f))
                    .padding(20.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "Start playing songs on Home or Search — every track you hear today shapes your Wrapped!",
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 14.sp
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                snapshot.topSongs.take(5).forEachIndexed { idx, item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.White.copy(alpha = if (idx == 0) 0.16f else 0.08f))
                            .clickable { onPlaySong(item.song, songsOnly) }
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "#${idx + 1}",
                            color = if (idx == 0) MusifyEmerald else Color.White.copy(alpha = 0.7f),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Black,
                            modifier = Modifier.width(34.dp)
                        )
                        AsyncImage(
                            model = item.song.thumbnailUrl,
                            contentDescription = item.song.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(MusifySurfaceElevated)
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(item.song.title, color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${item.song.artist} • ${item.playCount} plays", color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Icon(Icons.Rounded.PlayArrow, contentDescription = "Play", tint = Color.White)
                    }
                }
            }
        }
    }
}

@Composable
private fun WrappedTopArtistSlide(snapshot: WrappedArchiveSnapshot) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("YOUR #1 ARTIST", color = MusifyEmerald, fontSize = 12.sp, fontWeight = FontWeight.Black, letterSpacing = 1.6.sp)
            Spacer(Modifier.height(6.dp))
            Text(
                text = snapshot.topArtist ?: "Still Discovering",
                color = Color.White,
                fontSize = 30.sp,
                fontWeight = FontWeight.Black,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (snapshot.topArtistPlays > 0) {
                Text("${snapshot.topArtistPlays} streams in your ${snapshot.year} Wrapped", color = Color.White.copy(alpha = 0.78f), fontSize = 13.sp)
            }
        }

        if (snapshot.topArtistArtUrl.isNotBlank()) {
            AsyncImage(
                model = snapshot.topArtistArtUrl,
                contentDescription = snapshot.topArtist,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(210.dp)
                    .clip(CircleShape)
                    .border(3.dp, Brush.linearGradient(listOf(MusifyEmerald, MusifyAccent, MusifyMagenta)), CircleShape)
            )
        } else {
            Box(
                modifier = Modifier
                    .size(210.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.08f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = Color.White, modifier = Modifier.size(64.dp))
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Color.White.copy(alpha = 0.08f))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("TOP ARTISTS LINEUP", color = Color.White.copy(alpha = 0.7f), fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
            val artistLineup = if (snapshot.topArtists.isNotEmpty()) {
                snapshot.topArtists.take(4).joinToString("  •  ") { it.first }
            } else {
                "Play songs to build your artist lineup"
            }
            Text(artistLineup, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun WrappedFinaleArchiveSlide(
    snapshot: WrappedArchiveSnapshot,
    onReplay: () -> Unit,
    onPurgeArchive: () -> Unit
) {
    val expiryLabel = remember(snapshot.expiresAtMs) {
        WrappedStore.formatExpiryDate(snapshot.expiresAtMs)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(vertical = 12.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column {
            Text(
                text = "That's a Wrap,\n${snapshot.year}",
                color = Color.White,
                fontSize = 34.sp,
                lineHeight = 38.sp,
                fontWeight = FontWeight.Black
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = "Stored temporarily in your app's wrapped_archive folder as a seasonal highlight rather than permanent stats.",
                color = Color.White.copy(alpha = 0.82f),
                fontSize = 14.sp,
                lineHeight = 20.sp
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(Color.White.copy(alpha = 0.08f))
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(18.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("TEMPORARY ARCHIVE LIFECYCLE", color = MusifyMagenta, fontSize = 11.sp, fontWeight = FontWeight.Black, letterSpacing = 1.2.sp)
            Text("Folder: files/wrapped_archive/musify_wrapped_${snapshot.year}.json", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Text("Auto-expires after season: $expiryLabel", color = MusifyTextMuted, fontSize = 12.sp)
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = onReplay,
                colors = ButtonDefaults.buttonColors(containerColor = MusifyEmerald),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Replay ${snapshot.year} Wrapped Story", color = Color.Black, fontWeight = FontWeight.ExtraBold)
            }
            OutlinedButton(
                onClick = onPurgeArchive,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Rounded.DeleteSweep, contentDescription = null, tint = MusifyMagenta, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Remove Temporary Wrapped Archive Now", color = MusifyMagenta, fontWeight = FontWeight.Bold)
            }
        }
    }
}
