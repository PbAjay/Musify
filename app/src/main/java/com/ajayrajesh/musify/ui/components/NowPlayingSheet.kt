package com.ajayrajesh.musify.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ajayrajesh.musify.audio.MusifyAudioEnhancer
import com.ajayrajesh.musify.model.RepeatModeState
import com.ajayrajesh.musify.model.SpatialAudioMode
import com.ajayrajesh.musify.ui.theme.MusifyAccent
import com.ajayrajesh.musify.ui.theme.MusifyBackground
import com.ajayrajesh.musify.ui.theme.MusifyEmerald
import com.ajayrajesh.musify.ui.theme.MusifyMagenta
import com.ajayrajesh.musify.ui.theme.MusifySurface
import com.ajayrajesh.musify.ui.theme.MusifyTextMuted
import com.ajayrajesh.musify.viewmodel.MusifyViewModel

private enum class PlayerOverlay { NONE, LYRICS, QUEUE, CREDITS, SLEEP_TIMER, ADD_PLAYLIST, SPATIAL_AUDIO }

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun NowPlayingSheet(
    vm: MusifyViewModel,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val state by vm.playerState.collectAsState()
    val lyrics by vm.lyrics.collectAsState()
    val isLoadingLyrics by vm.isLoadingLyrics.collectAsState()
    val likedSongs by vm.likedSongs.collectAsState()
    val playlists by vm.playlists.collectAsState()
    val settings by vm.settings.collectAsState()

    val song = state.currentSong ?: return
    val isLiked = likedSongs.any { it.id == song.id }
    val onHeadphones = remember(song.id, settings.spatialAudioMode) {
        MusifyAudioEnhancer.isHeadphonesActive(context)
    }

    var activeOverlay by remember { mutableStateOf(PlayerOverlay.NONE) }
    var isDraggingSlider by remember { mutableStateOf(false) }
    var sliderPos by remember { mutableStateOf(0f) }

    val durationMs = state.durationMs.coerceAtLeast(1L)
    val displayPosMs = if (isDraggingSlider) sliderPos.toLong() else state.positionMs

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF23113A),
                        Color(0xFF120E20),
                        MusifyBackground
                    )
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 22.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "Minimize",
                        tint = Color.White,
                        modifier = Modifier.size(30.dp)
                    )
                }

                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color.White.copy(alpha = 0.08f))
                        .clickable { activeOverlay = PlayerOverlay.SPATIAL_AUDIO }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = null,
                        tint = if (settings.spatialAudioMode != SpatialAudioMode.OFF) MusifyEmerald else MusifyTextMuted,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = buildString {
                            append(settings.spatialAudioMode.shortBadge)
                            if (onHeadphones && settings.spatialAudioMode != SpatialAudioMode.OFF) {
                                append(" • 3D Headphones")
                            }
                        },
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                IconButton(onClick = { activeOverlay = PlayerOverlay.ADD_PLAYLIST }) {
                    Icon(
                        imageVector = Icons.Rounded.PlaylistAdd,
                        contentDescription = "Add to Playlist",
                        tint = Color.White
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            when (activeOverlay) {
                PlayerOverlay.LYRICS -> {
                    LyricsPanel(
                        lyrics = lyrics,
                        isLoading = isLoadingLyrics,
                        positionMs = state.positionMs,
                        onSeek = { vm.seekTo(it) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )
                }
                PlayerOverlay.QUEUE -> {
                    QueuePanel(
                        vm = vm,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )
                }
                else -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        AsyncImage(
                            model = song.thumbnailUrl,
                            contentDescription = song.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth(0.92f)
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(24.dp))
                                .background(MusifySurface)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = song.title,
                        color = Color.White,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        modifier = Modifier.basicMarquee()
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = song.artist,
                        color = MusifyTextMuted,
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                IconButton(onClick = { vm.toggleLike(song) }) {
                    Icon(
                        imageVector = if (isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = "Favorite",
                        tint = if (isLiked) MusifyMagenta else Color.White,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Slider(
                value = displayPosMs.toFloat().coerceIn(0f, durationMs.toFloat()),
                onValueChange = {
                    isDraggingSlider = true
                    sliderPos = it
                },
                onValueChangeFinished = {
                    isDraggingSlider = false
                    vm.seekTo(sliderPos.toLong())
                },
                valueRange = 0f..durationMs.toFloat(),
                colors = SliderDefaults.colors(
                    thumbColor = Color.White,
                    activeTrackColor = MusifyAccent,
                    inactiveTrackColor = Color.White.copy(alpha = 0.2f)
                ),
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(formatTime(displayPosMs), color = MusifyTextMuted, fontSize = 12.sp)
                if (state.sleepTimerRemainingSec != null) {
                    Text(
                        text = "Sleep: ${formatTime(state.sleepTimerRemainingSec!! * 1000L)}",
                        color = MusifyEmerald,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                } else if (state.sleepAfterCurrentTrack) {
                    Text(
                        text = "Sleep: End of Track",
                        color = MusifyEmerald,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Text(formatTime(durationMs), color = MusifyTextMuted, fontSize = 12.sp)
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { vm.toggleShuffle() }) {
                    Icon(
                        imageVector = Icons.Rounded.Shuffle,
                        contentDescription = "Shuffle",
                        tint = if (state.shuffleEnabled) MusifyEmerald else MusifyTextMuted,
                        modifier = Modifier.size(24.dp)
                    )
                }

                IconButton(onClick = { vm.skipPrevious() }) {
                    Icon(
                        imageVector = Icons.Rounded.SkipPrevious,
                        contentDescription = "Previous",
                        tint = Color.White,
                        modifier = Modifier.size(38.dp)
                    )
                }

                Box(
                    modifier = Modifier
                        .size(68.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(listOf(MusifyAccent, MusifyMagenta))
                        )
                        .clickable { vm.togglePlayPause() },
                    contentAlignment = Alignment.Center
                ) {
                    if (state.isLoadingStream) {
                        CircularProgressIndicator(
                            color = Color.White,
                            strokeWidth = 3.dp,
                            modifier = Modifier.size(28.dp)
                        )
                    } else {
                        Icon(
                            imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = "Play Pause",
                            tint = Color.White,
                            modifier = Modifier.size(38.dp)
                        )
                    }
                }

                IconButton(onClick = { vm.skipNext() }) {
                    Icon(
                        imageVector = Icons.Rounded.SkipNext,
                        contentDescription = "Next",
                        tint = Color.White,
                        modifier = Modifier.size(38.dp)
                    )
                }

                IconButton(onClick = { vm.cycleRepeatMode() }) {
                    Icon(
                        imageVector = if (state.repeatMode == RepeatModeState.ONE)
                            Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                        contentDescription = "Repeat",
                        tint = if (state.repeatMode != RepeatModeState.OFF) MusifyEmerald else MusifyTextMuted,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.White.copy(alpha = 0.06f))
                    .padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                QuickActionButton(
                    icon = Icons.Rounded.Replay10,
                    label = "-10s",
                    active = false,
                    onClick = { vm.rewind10s() }
                )
                QuickActionButton(
                    icon = Icons.Rounded.Forward10,
                    label = "+10s",
                    active = false,
                    onClick = { vm.skipForward10s() }
                )
                QuickActionButton(
                    icon = Icons.Rounded.Lyrics,
                    label = "Lyrics",
                    active = activeOverlay == PlayerOverlay.LYRICS,
                    onClick = {
                        activeOverlay = if (activeOverlay == PlayerOverlay.LYRICS) PlayerOverlay.NONE else PlayerOverlay.LYRICS
                    }
                )
                QuickActionButton(
                    icon = Icons.Rounded.Timer,
                    label = "Timer",
                    active = state.sleepTimerRemainingSec != null || state.sleepAfterCurrentTrack,
                    onClick = { activeOverlay = PlayerOverlay.SLEEP_TIMER }
                )
                QuickActionButton(
                    icon = Icons.Rounded.Info,
                    label = "Credits",
                    active = activeOverlay == PlayerOverlay.CREDITS,
                    onClick = { activeOverlay = PlayerOverlay.CREDITS }
                )
                QuickActionButton(
                    icon = Icons.Rounded.QueueMusic,
                    label = "Queue",
                    active = activeOverlay == PlayerOverlay.QUEUE,
                    onClick = {
                        activeOverlay = if (activeOverlay == PlayerOverlay.QUEUE) PlayerOverlay.NONE else PlayerOverlay.QUEUE
                    }
                )
            }
        }
    }

    if (activeOverlay == PlayerOverlay.SPATIAL_AUDIO) {
        AlertDialog(
            onDismissRequest = { activeOverlay = PlayerOverlay.NONE },
            containerColor = MusifySurface,
            title = {
                Text("Spatial Audio & Beat Enhancer", color = Color.White, fontWeight = FontWeight.Bold)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SpatialAudioMode.entries.forEach { mode ->
                        val selected = settings.spatialAudioMode == mode
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) MusifyAccent.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.04f))
                                .clickable {
                                    vm.setSpatialAudioMode(mode)
                                    activeOverlay = PlayerOverlay.NONE
                                }
                                .padding(12.dp)
                        ) {
                            Text(
                                text = mode.label,
                                color = if (selected) MusifyEmerald else Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp
                            )
                            Text(
                                text = mode.description,
                                color = MusifyTextMuted,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { activeOverlay = PlayerOverlay.NONE }) {
                    Text("Done", color = MusifyAccent)
                }
            }
        )
    }

    if (activeOverlay == PlayerOverlay.CREDITS) {
        val credits = state.currentCredits
        AlertDialog(
            onDismissRequest = { activeOverlay = PlayerOverlay.NONE },
            containerColor = MusifySurface,
            title = {
                Text("Song Credits & Audio Details", color = Color.White, fontWeight = FontWeight.Bold)
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CreditRow("Track", credits?.title ?: song.title)
                    CreditRow("Artist", credits?.artist ?: song.artist)
                    CreditRow("Composer", credits?.composer ?: "Not listed")
                    CreditRow("Lyricist", credits?.lyricist ?: "Not listed")
                    CreditRow("Producer / Mix", credits?.producer ?: "Not listed")
                    CreditRow("Label", credits?.label ?: "YouTube Music")
                    CreditRow("Released", credits?.releaseDate ?: "Unknown")
                    HorizontalDivider(color = Color.White.copy(alpha = 0.1f))
                    CreditRow(
                        "Audio Engine",
                        "${credits?.audioCodec ?: "M4A/Opus"} • ${credits?.bitrateKbps ?: 128} kbps + ${settings.spatialAudioMode.shortBadge}"
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { activeOverlay = PlayerOverlay.NONE }) {
                    Text("Close", color = MusifyAccent)
                }
            }
        )
    }

    if (activeOverlay == PlayerOverlay.SLEEP_TIMER) {
        AlertDialog(
            onDismissRequest = { activeOverlay = PlayerOverlay.NONE },
            containerColor = MusifySurface,
            title = { Text("Sleep Timer", color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(5, 10, 15, 30, 45, 60).forEach { min ->
                        Text(
                            text = "$min minutes",
                            color = Color.White,
                            fontSize = 15.sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    vm.setSleepTimerMinutes(min)
                                    activeOverlay = PlayerOverlay.NONE
                                }
                                .padding(vertical = 10.dp, horizontal = 12.dp)
                        )
                    }
                    Text(
                        text = "End of current track",
                        color = MusifyEmerald,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                vm.setSleepEndOfTrack()
                                activeOverlay = PlayerOverlay.NONE
                            }
                            .padding(vertical = 10.dp, horizontal = 12.dp)
                    )
                    if (state.sleepTimerRemainingSec != null || state.sleepAfterCurrentTrack) {
                        Text(
                            text = "Turn off timer",
                            color = MusifyMagenta,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    vm.setSleepTimerMinutes(0)
                                    activeOverlay = PlayerOverlay.NONE
                                }
                                .padding(vertical = 10.dp, horizontal = 12.dp)
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { activeOverlay = PlayerOverlay.NONE }) {
                    Text("Close", color = MusifyAccent)
                }
            }
        )
    }

    if (activeOverlay == PlayerOverlay.ADD_PLAYLIST) {
        AlertDialog(
            onDismissRequest = { activeOverlay = PlayerOverlay.NONE },
            containerColor = MusifySurface,
            title = { Text("Add to Playlist", color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                if (playlists.isEmpty()) {
                    Text(
                        "No playlists yet. Create a playlist in the Library tab first!",
                        color = MusifyTextMuted
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        playlists.forEach { pl ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        vm.addSongToPlaylist(pl.id, song)
                                        activeOverlay = PlayerOverlay.NONE
                                    }
                                    .padding(10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(pl.name, color = Color.White, fontWeight = FontWeight.Medium)
                                Text("${pl.songs.size} songs", color = MusifyTextMuted, fontSize = 12.sp)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { activeOverlay = PlayerOverlay.NONE }) {
                    Text("Close", color = MusifyAccent)
                }
            }
        )
    }
}

@Composable
private fun QuickActionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable { onClick() }
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (active) MusifyMagenta else Color.White.copy(alpha = 0.85f),
            modifier = Modifier.size(21.dp)
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            fontSize = 10.sp,
            color = if (active) MusifyMagenta else MusifyTextMuted
        )
    }
}

@Composable
private fun CreditRow(label: String, value: String) {
    Column {
        Text(label.uppercase(), fontSize = 10.sp, color = MusifyTextMuted, letterSpacing = 1.sp)
        Text(value, fontSize = 14.sp, color = Color.White, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun LyricsPanel(
    lyrics: com.ajayrajesh.musify.model.LyricsData?,
    isLoading: Boolean,
    positionMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .background(Color.White.copy(alpha = 0.06f))
            .padding(16.dp),
        contentAlignment = Alignment.Center
    ) {
        when {
            isLoading -> {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = MusifyAccent)
                    Spacer(modifier = Modifier.height(10.dp))
                    Text("Fetching synced lyrics...", color = MusifyTextMuted)
                }
            }
            lyrics == null -> {
                Text(
                    "Lyrics not available for this track yet.",
                    color = MusifyTextMuted,
                    fontSize = 15.sp
                )
            }
            lyrics.isInstrumental -> {
                Text("Instrumental Track", color = MusifyAccent, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
            lyrics.syncedLines.isNotEmpty() -> {
                val activeIndex = lyrics.syncedLines.indexOfLast { it.timeMs <= positionMs + 300L }
                LaunchedEffect(activeIndex) {
                    if (activeIndex >= 0) {
                        listState.animateScrollToItem((activeIndex - 2).coerceAtLeast(0))
                    }
                }
                LazyColumn(
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    itemsIndexed(lyrics.syncedLines) { idx, line ->
                        val isCurrent = idx == activeIndex
                        Text(
                            text = line.text,
                            color = if (isCurrent) Color.White else Color.White.copy(alpha = 0.42f),
                            fontSize = if (isCurrent) 20.sp else 16.sp,
                            fontWeight = if (isCurrent) FontWeight.ExtraBold else FontWeight.Medium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSeek(line.timeMs) }
                        )
                    }
                }
            }
            else -> {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    item {
                        Text(
                            text = lyrics.plainLyrics,
                            color = Color.White.copy(alpha = 0.9f),
                            fontSize = 16.sp,
                            lineHeight = 26.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QueuePanel(vm: MusifyViewModel, modifier: Modifier = Modifier) {
    val state by vm.playerState.collectAsState()
    LazyColumn(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .background(Color.White.copy(alpha = 0.06f))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            Text(
                text = "Up Next (${state.queue.size} tracks)",
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                modifier = Modifier.padding(bottom = 4.dp)
            )
        }
        itemsIndexed(state.queue) { index, song ->
            val current = index == state.currentIndex
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (current) MusifyAccent.copy(alpha = 0.25f) else Color.Transparent)
                    .clickable { vm.playSong(song, state.queue) }
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AsyncImage(
                    model = song.thumbnailUrl,
                    contentDescription = song.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(8.dp))
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = song.title,
                        color = if (current) MusifyMagenta else Color.White,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = song.artist,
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

fun formatTime(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return "%d:%02d".format(min, sec)
}
