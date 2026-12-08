package com.ajayrajesh.musify.ui.components

import android.content.Intent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ajayrajesh.musify.audio.MusifyAudioEnhancer
import com.ajayrajesh.musify.model.LyricsData
import com.ajayrajesh.musify.model.RepeatModeState
import com.ajayrajesh.musify.model.SpatialAudioMode
import com.ajayrajesh.musify.ui.theme.*
import com.ajayrajesh.musify.viewmodel.MusifyViewModel

private enum class NowPlayingModal {
    NONE, MENU, LYRICS, QUEUE, CREDITS, TIMER, PLAYLIST_PICKER, DAC_DSP
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun NowPlayingSheet(vm: MusifyViewModel, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val state by vm.playerState.collectAsState()
    val lyricsData by vm.lyrics.collectAsState()
    val lyricsLoading by vm.isLoadingLyrics.collectAsState()
    val savedSongs by vm.likedSongs.collectAsState()
    val playlists by vm.playlists.collectAsState()
    val prefs by vm.settings.collectAsState()
    val aiUpcomingMode by vm.aiUpcomingMode.collectAsState()

    val track = state.currentSong ?: return
    val isSaved = savedSongs.any { it.id == track.id }
    val audioRoute = remember(track.id, prefs.spatialAudioMode) {
        MusifyAudioEnhancer.getOutputDeviceLabel(ctx)
    }

    var modal by remember { mutableStateOf(NowPlayingModal.NONE) }
    var scrubbing by remember { mutableStateOf(false) }
    var scrubMs by remember { mutableStateOf(0f) }

    val totalMs = state.durationMs.coerceAtLeast(1L)
    val shownMs = if (scrubbing) scrubMs.toLong() else state.positionMs

    val previewLine = remember(lyricsData, state.positionMs) {
        val data = lyricsData ?: return@remember null
        when {
            data.isInstrumental -> "Instrumental track"
            data.syncedLines.isNotEmpty() -> {
                val active = data.syncedLines.indexOfLast { it.timeMs <= state.positionMs + 300L }
                data.syncedLines[active.coerceAtLeast(0)].text
            }
            else -> data.plainLyrics.lines().firstOrNull { it.isNotBlank() }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF2B1246), Color(0xFF130B20), Color(0xFF09070F))))
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.KeyboardArrowDown, "Collapse", tint = Color.White, modifier = Modifier.size(30.dp))
                }
                Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("PLAYING FROM", color = Color.White.copy(0.6f), fontSize = 10.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.SemiBold)
                    Text(state.playingFromContext, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = { modal = NowPlayingModal.MENU }) {
                    Icon(Icons.Rounded.MoreVert, "More options", tint = Color.White, modifier = Modifier.size(26.dp))
                }
            }

            Spacer(Modifier.height(10.dp))

            Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                AsyncImage(
                    model = track.thumbnailUrl,
                    contentDescription = track.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth(0.94f).aspectRatio(1f).clip(RoundedCornerShape(14.dp)).background(MusifySurface)
                )
            }

            Spacer(Modifier.height(16.dp))

            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(track.title, color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, modifier = Modifier.basicMarquee())
                    Spacer(Modifier.height(2.dp))
                    Text(track.artist, color = Color.White.copy(0.72f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = { vm.toggleLike(track) }) {
                    Icon(
                        imageVector = if (isSaved) Icons.Rounded.CheckCircle else Icons.Rounded.AddCircleOutline,
                        contentDescription = "Save song",
                        tint = if (isSaved) MusifyEmerald else Color.White,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }

            Spacer(Modifier.height(4.dp))

            Slider(
                value = shownMs.toFloat().coerceIn(0f, totalMs.toFloat()),
                onValueChange = { scrubbing = true; scrubMs = it },
                onValueChangeFinished = { scrubbing = false; vm.seekTo(scrubMs.toLong()) },
                valueRange = 0f..totalMs.toFloat(),
                colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White, inactiveTrackColor = Color.White.copy(0.24f)),
                modifier = Modifier.fillMaxWidth()
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(formatTime(shownMs), color = Color.White.copy(0.68f), fontSize = 11.sp)
                val timerText = when {
                    state.sleepTimerRemainingSec != null -> "Sleep ${formatTime(state.sleepTimerRemainingSec!! * 1000L)}"
                    state.sleepAfterCurrentTrack -> "Sleep at track end"
                    else -> null
                }
                if (timerText != null) Text(timerText, color = MusifyEmerald, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Text(formatTime(totalMs), color = Color.White.copy(0.68f), fontSize = 11.sp)
            }

            Spacer(Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { vm.toggleShuffle() }) {
                    Icon(Icons.Rounded.Shuffle, "Shuffle", tint = if (state.shuffleEnabled) MusifyEmerald else Color.White.copy(0.78f), modifier = Modifier.size(24.dp))
                }
                IconButton(onClick = { vm.skipPrevious() }) {
                    Icon(Icons.Rounded.SkipPrevious, "Previous", tint = Color.White, modifier = Modifier.size(38.dp))
                }
                Box(
                    modifier = Modifier.size(66.dp).clip(CircleShape).background(Color.White).clickable { vm.togglePlayPause() },
                    contentAlignment = Alignment.Center
                ) {
                    if (state.isLoadingStream) {
                        CircularProgressIndicator(color = Color.Black, strokeWidth = 3.dp, modifier = Modifier.size(26.dp))
                    } else {
                        Icon(
                            imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = "Play or pause",
                            tint = Color.Black,
                            modifier = Modifier.size(38.dp)
                        )
                    }
                }
                IconButton(onClick = { vm.skipNext() }) {
                    Icon(Icons.Rounded.SkipNext, "Next", tint = Color.White, modifier = Modifier.size(38.dp))
                }
                IconButton(onClick = { modal = NowPlayingModal.TIMER }) {
                    val timerOn = state.sleepTimerRemainingSec != null || state.sleepAfterCurrentTrack
                    Icon(Icons.Rounded.Timer, "Sleep timer", tint = if (timerOn) MusifyEmerald else Color.White.copy(0.78f), modifier = Modifier.size(24.dp))
                }
            }

            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val dspOn = prefs.spatialAudioMode != SpatialAudioMode.OFF
                Row(
                    modifier = Modifier.clip(RoundedCornerShape(50)).clickable { modal = NowPlayingModal.DAC_DSP }.padding(vertical = 6.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.SpeakerGroup, "DAC & Output", tint = if (dspOn) MusifyEmerald else Color.White.copy(0.8f), modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "$audioRoute • ${prefs.spatialAudioMode.shortBadge}",
                        color = if (dspOn) MusifyEmerald else Color.White.copy(0.8f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = {
                        val link = track.youtubeUrl.ifBlank { "https://youtu.be/${track.id}" }
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, "${track.title} – ${track.artist}\n$link")
                        }
                        ctx.startActivity(Intent.createChooser(intent, "Share Track"))
                    }) {
                        Icon(Icons.Rounded.Share, "Share", tint = Color.White.copy(0.85f), modifier = Modifier.size(21.dp))
                    }
                    // 2-state Upcoming Queue Mode toggle (Normal vs AI Personalized Taste)
                    IconButton(onClick = { vm.toggleAiUpcomingMode() }) {
                        Icon(
                            imageVector = if (aiUpcomingMode) Icons.Rounded.AutoAwesome else Icons.Rounded.LowPriority,
                            contentDescription = if (aiUpcomingMode) "AI Personalized Upcoming" else "Normal Upcoming",
                            tint = if (aiUpcomingMode) MusifyEmerald else Color.White.copy(0.72f),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    IconButton(onClick = { modal = NowPlayingModal.QUEUE }) {
                        Icon(Icons.Rounded.QueueMusic, "Queue", tint = Color.White.copy(0.85f), modifier = Modifier.size(23.dp))
                    }
                }
            }

            Spacer(Modifier.height(6.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF4C1D95).copy(alpha = 0.52f))
                    .clickable { modal = NowPlayingModal.LYRICS }
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Lyrics preview", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
                    Text("EXPAND", color = Color.White.copy(0.72f), fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp)
                }
                if (previewLine != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(previewLine, color = Color.White.copy(0.92f), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }

    if (modal == NowPlayingModal.MENU) {
        ModalBottomSheet(
            onDismissRequest = { modal = NowPlayingModal.NONE },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MusifySurface
        ) {
            Column(modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 18.dp, vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 12.dp)) {
                    AsyncImage(model = track.thumbnailUrl, contentDescription = track.title, contentScale = ContentScale.Crop, modifier = Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)))
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(track.title, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(track.artist, color = MusifyTextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                HorizontalDivider(color = Color.White.copy(0.1f))
                Spacer(Modifier.height(6.dp))
                SheetActionRow(Icons.Rounded.PlaylistAdd, "Add to playlist", "Save into a personal playlist") { modal = NowPlayingModal.PLAYLIST_PICKER }
                SheetActionRow(Icons.Rounded.GraphicEq, "Hi-Res 24-bit DAC & DSP", "Active: ${prefs.spatialAudioMode.label}") { modal = NowPlayingModal.DAC_DSP }
                SheetActionRow(
                    if (state.repeatMode == RepeatModeState.ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                    "Repeat: ${state.repeatMode.name}",
                    "Switch OFF / ALL / ONE"
                ) { vm.cycleRepeatMode(); modal = NowPlayingModal.NONE }
                SheetActionRow(Icons.Rounded.Replay10, "Rewind 10 seconds", "Jump back") { vm.rewind10s(); modal = NowPlayingModal.NONE }
                SheetActionRow(Icons.Rounded.Forward10, "Forward 10 seconds", "Skip ahead") { vm.skipForward10s(); modal = NowPlayingModal.NONE }
                SheetActionRow(Icons.Rounded.Timer, "Sleep timer", "Auto-pause playback") { modal = NowPlayingModal.TIMER }
                SheetActionRow(Icons.Rounded.Info, "Song credits & audio info", "Composer, lyricist, codec & bitrate") { modal = NowPlayingModal.CREDITS }
                Spacer(Modifier.height(14.dp))
            }
        }
    }

    if (modal == NowPlayingModal.LYRICS) {
        ModalBottomSheet(
            onDismissRequest = { modal = NowPlayingModal.NONE },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Color(0xFF1B0D34)
        ) {
            Column(modifier = Modifier.fillMaxWidth().height(520.dp).navigationBarsPadding().padding(horizontal = 20.dp)) {
                Text(track.title, color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(track.artist, color = Color.White.copy(0.7f), fontSize = 13.sp)
                Spacer(Modifier.height(14.dp))
                SyncedLyricsView(lyricsData, lyricsLoading, state.positionMs, onSeek = { vm.seekTo(it) }, modifier = Modifier.fillMaxSize())
            }
        }
    }

    if (modal == NowPlayingModal.QUEUE) {
        ModalBottomSheet(
            onDismissRequest = { modal = NowPlayingModal.NONE },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MusifySurface
        ) {
            Box(modifier = Modifier.fillMaxWidth().height(480.dp).navigationBarsPadding().padding(horizontal = 16.dp)) {
                UpNextQueueView(vm = vm, onSelect = { modal = NowPlayingModal.NONE }, modifier = Modifier.fillMaxSize())
            }
        }
    }

    if (modal == NowPlayingModal.DAC_DSP) {
        AlertDialog(
            onDismissRequest = { modal = NowPlayingModal.NONE },
            containerColor = MusifySurface,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Headphones, null, tint = MusifyEmerald)
                    Spacer(Modifier.width(8.dp))
                    Text("Hi-Res 24-bit DAC & DSP", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                }
            },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Active Output: $audioRoute", color = MusifyEmerald, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    SpatialAudioMode.entries.forEach { mode ->
                        val active = prefs.spatialAudioMode == mode
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (active) MusifyAccent.copy(0.25f) else Color.White.copy(0.04f))
                                .clickable { vm.setSpatialAudioMode(mode); modal = NowPlayingModal.NONE }
                                .padding(12.dp)
                        ) {
                            Text(mode.label, color = if (active) MusifyEmerald else Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text(mode.description, color = MusifyTextMuted, fontSize = 12.sp)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { modal = NowPlayingModal.NONE }) { Text("Done", color = MusifyAccent) } }
        )
    }

    if (modal == NowPlayingModal.CREDITS) {
        val c = state.currentCredits
        AlertDialog(
            onDismissRequest = { modal = NowPlayingModal.NONE },
            containerColor = MusifySurface,
            title = { Text("Song Credits & Audio Details", color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetadataLine("Track", c?.title ?: track.title)
                    MetadataLine("Artist", c?.artist ?: track.artist)
                    MetadataLine("Composer", c?.composer ?: "Not listed")
                    MetadataLine("Lyricist", c?.lyricist ?: "Not listed")
                    MetadataLine("Producer / Mix", c?.producer ?: "Not listed")
                    MetadataLine("Label", c?.label ?: "YouTube Music")
                    MetadataLine("Released", c?.releaseDate ?: "Unknown")
                    HorizontalDivider(color = Color.White.copy(0.1f))
                    MetadataLine("Audio Pipeline", "${c?.audioCodec ?: "Opus/M4A"} • ${c?.bitrateKbps ?: 160} kbps → 24-bit Float PCM (${prefs.spatialAudioMode.shortBadge})")
                }
            },
            confirmButton = { TextButton(onClick = { modal = NowPlayingModal.NONE }) { Text("Close", color = MusifyAccent) } }
        )
    }

    if (modal == NowPlayingModal.TIMER) {
        AlertDialog(
            onDismissRequest = { modal = NowPlayingModal.NONE },
            containerColor = MusifySurface,
            title = { Text("Sleep Timer", color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(5, 10, 15, 30, 45, 60).forEach { mins ->
                        Text(
                            "$mins minutes",
                            color = Color.White,
                            fontSize = 15.sp,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .clickable { vm.setSleepTimerMinutes(mins); modal = NowPlayingModal.NONE }
                                .padding(vertical = 10.dp, horizontal = 12.dp)
                        )
                    }
                    Text(
                        "End of current track",
                        color = MusifyEmerald,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .clickable { vm.setSleepEndOfTrack(); modal = NowPlayingModal.NONE }
                            .padding(vertical = 10.dp, horizontal = 12.dp)
                    )
                    if (state.sleepTimerRemainingSec != null || state.sleepAfterCurrentTrack) {
                        Text(
                            "Turn off timer",
                            color = MusifyMagenta,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .clickable { vm.setSleepTimerMinutes(0); modal = NowPlayingModal.NONE }
                                .padding(vertical = 10.dp, horizontal = 12.dp)
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { modal = NowPlayingModal.NONE }) { Text("Close", color = MusifyAccent) } }
        )
    }

    if (modal == NowPlayingModal.PLAYLIST_PICKER) {
        AlertDialog(
            onDismissRequest = { modal = NowPlayingModal.NONE },
            containerColor = MusifySurface,
            title = { Text("Add to Playlist", color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                if (playlists.isEmpty()) {
                    Text("No playlists yet. Create one in Library first.", color = MusifyTextMuted)
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        playlists.forEach { pl ->
                            Row(
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                    .clickable { vm.addSongToPlaylist(pl.id, track); modal = NowPlayingModal.NONE }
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
            confirmButton = { TextButton(onClick = { modal = NowPlayingModal.NONE }) { Text("Close", color = MusifyAccent) } }
        )
    }
}

@Composable
private fun SheetActionRow(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable { onClick() }
            .padding(vertical = 10.dp, horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = title, tint = Color.White, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Column {
            Text(title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = MusifyTextMuted, fontSize = 12.sp)
        }
    }
}

@Composable
private fun MetadataLine(label: String, value: String) {
    Column {
        Text(label.uppercase(), fontSize = 10.sp, color = MusifyTextMuted, letterSpacing = 1.sp)
        Text(value, fontSize = 14.sp, color = Color.White, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun SyncedLyricsView(
    lyrics: LyricsData?,
    isLoading: Boolean,
    positionMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        when {
            isLoading -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = Color.White)
                Spacer(Modifier.height(10.dp))
                Text("Loading lyrics...", color = Color.White.copy(0.7f))
            }
            lyrics == null -> Text("Lyrics not available for this track.", color = Color.White.copy(0.7f), fontSize = 15.sp)
            lyrics.isInstrumental -> Text("Instrumental Track", color = MusifyEmerald, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            lyrics.syncedLines.isNotEmpty() -> {
                val active = lyrics.syncedLines.indexOfLast { it.timeMs <= positionMs + 300L }
                LaunchedEffect(active) {
                    if (active >= 0) listState.animateScrollToItem((active - 2).coerceAtLeast(0))
                }
                LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.fillMaxSize()) {
                    itemsIndexed(lyrics.syncedLines) { i, line ->
                        val focused = i == active
                        Text(
                            text = line.text,
                            color = if (focused) Color.White else Color.White.copy(0.42f),
                            fontSize = if (focused) 22.sp else 17.sp,
                            fontWeight = if (focused) FontWeight.Black else FontWeight.SemiBold,
                            modifier = Modifier.fillMaxWidth().clickable { onSeek(line.timeMs) }
                        )
                    }
                }
            }
            else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                item { Text(lyrics.plainLyrics, color = Color.White.copy(0.92f), fontSize = 17.sp, lineHeight = 28.sp) }
            }
        }
    }
}

@Composable
private fun UpNextQueueView(vm: MusifyViewModel, onSelect: () -> Unit, modifier: Modifier = Modifier) {
    val state by vm.playerState.collectAsState()
    val aiUpcomingMode by vm.aiUpcomingMode.collectAsState()

    LazyColumn(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Up Next (${state.queue.size})", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (aiUpcomingMode) MusifyEmerald.copy(alpha = 0.22f) else MusifySurfaceElevated)
                        .clickable { vm.toggleAiUpcomingMode() }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (aiUpcomingMode) Icons.Rounded.AutoAwesome else Icons.Rounded.LowPriority,
                        contentDescription = null,
                        tint = if (aiUpcomingMode) MusifyEmerald else Color.White.copy(0.75f),
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = if (aiUpcomingMode) "AI Taste Queue" else "Normal Queue",
                        color = if (aiUpcomingMode) MusifyEmerald else Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
        itemsIndexed(state.queue) { idx, item ->
            val current = idx == state.currentIndex
            Row(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                    .background(if (current) MusifyAccent.copy(0.24f) else Color.Transparent)
                    .clickable { vm.playSong(item, state.queue, contextLabel = state.playingFromContext); onSelect() }
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AsyncImage(model = item.thumbnailUrl, contentDescription = item.title, contentScale = ContentScale.Crop, modifier = Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)))
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(item.title, color = if (current) MusifyEmerald else Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(item.artist, color = MusifyTextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

fun formatTime(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    return "%d:%02d".format(totalSec / 60L, totalSec % 60L)
}
