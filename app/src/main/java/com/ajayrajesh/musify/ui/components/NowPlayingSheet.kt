
package com.ajayrajesh.musify.ui.components

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.ajayrajesh.musify.audio.MusifyAudioEnhancer
import com.ajayrajesh.musify.model.LyricsData
import com.ajayrajesh.musify.model.RepeatModeState
import com.ajayrajesh.musify.model.SpatialAudioMode
import com.ajayrajesh.musify.ui.theme.*
import com.ajayrajesh.musify.viewmodel.MusifyViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.tanh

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

    // Extract dynamic theme color from the current track's album artwork
    var extractedColor by remember { mutableStateOf(MusifyAccent) }
    LaunchedEffect(track.id, track.thumbnailUrl) {
        val color = extractArtworkThemeColor(ctx, track.thumbnailUrl)
        if (color != null) {
            extractedColor = color
        }
    }
    val themeAccent by animateColorAsState(
        targetValue = extractedColor,
        animationSpec = tween(durationMillis = 650),
        label = "songThemeAccent"
    )
    val bgTop = remember(themeAccent) { lerp(Color(0xFF0E0916), themeAccent, 0.34f) }
    val bgMid = remember(themeAccent) { lerp(Color(0xFF0B0812), themeAccent, 0.14f) }

    var modal by remember { mutableStateOf(NowPlayingModal.NONE) }
    var scrubbing by remember { mutableStateOf(false) }
    var scrubMs by remember { mutableStateOf(0f) }

    val totalMs = state.durationMs.coerceAtLeast(1L)
    val shownMs = if (scrubbing) scrubMs.toLong() else state.positionMs
    val progress = (shownMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)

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
            .background(Brush.verticalGradient(listOf(bgTop, bgMid, Color(0xFF08070D))))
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

            Spacer(Modifier.height(8.dp))

            AnimatedWaveSeekBar(
                progress = progress,
                isPlaying = state.isPlaying && !state.isLoadingStream,
                accentColor = themeAccent,
                onScrub = { frac ->
                    scrubbing = true
                    scrubMs = frac * totalMs.toFloat()
                },
                onScrubFinished = { frac ->
                    val target = (frac * totalMs.toFloat()).toLong().coerceIn(0L, totalMs)
                    scrubbing = false
                    vm.seekTo(target)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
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
                    .background(themeAccent.copy(alpha = 0.28f))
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
            containerColor = lerp(Color(0xFF120B1F), themeAccent, 0.20f)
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

/**
 * One hill of a wave layer. Its width is absolute (dp), like the system player, while its position
 * is a fraction of the played part, so it wanders back and forth along the bar as the song plays.
 */
private class WaveBump(
    val center: Float,
    val wander: Float,
    val wanderSpeed: Float,
    val sigmaDp: Float,
    val amp: Float,
    val pulse: Float,
    val pulseSpeed: Float,
    val phase: Float
)

private class WaveLayerSpec(val bumps: List<WaveBump>)

// Overall flow speed multiplier (1.0 matches the system player; raise for faster, lower for slower)
private const val WaveFlowSpeed = 1.0f

// Draw order, back to front: dark shade, vivid main, accent glow, pale highlight.
// The vivid main layer has one big hill (about 65dp wide) that sweeps along the bar and pulses
// between tall and low, with small side hills filling in while it is low.
private val WaveLayers = listOf(
    WaveLayerSpec(
        listOf(
            WaveBump(center = 0.34f, wander = 0.10f, wanderSpeed = 1.9f, sigmaDp = 24f, amp = 0.70f, pulse = 0.25f, pulseSpeed = 3.1f, phase = 0.5f),
            WaveBump(center = 0.70f, wander = 0.08f, wanderSpeed = 2.3f, sigmaDp = 20f, amp = 0.55f, pulse = 0.25f, pulseSpeed = 3.7f, phase = 2.0f)
        )
    ),
    WaveLayerSpec(
        listOf(
            WaveBump(center = 0.50f, wander = 0.18f, wanderSpeed = 2.9f, sigmaDp = 28f, amp = 0.81f, pulse = 0.235f, pulseSpeed = 4.5f, phase = 0.0f),
            WaveBump(center = 0.22f, wander = 0.08f, wanderSpeed = 2.1f, sigmaDp = 14f, amp = 0.38f, pulse = 0.35f, pulseSpeed = 4.1f, phase = 1.2f),
            WaveBump(center = 0.82f, wander = 0.06f, wanderSpeed = 2.5f, sigmaDp = 14f, amp = 0.34f, pulse = 0.35f, pulseSpeed = 3.4f, phase = 4.0f)
        )
    ),
    WaveLayerSpec(
        listOf(
            WaveBump(center = 0.50f, wander = 0.22f, wanderSpeed = 3.3f, sigmaDp = 20f, amp = 0.55f, pulse = 0.30f, pulseSpeed = 3.9f, phase = 2.2f),
            WaveBump(center = 0.28f, wander = 0.10f, wanderSpeed = 2.6f, sigmaDp = 14f, amp = 0.40f, pulse = 0.30f, pulseSpeed = 4.6f, phase = 0.7f)
        )
    ),
    WaveLayerSpec(
        listOf(
            WaveBump(center = 0.48f, wander = 0.20f, wanderSpeed = 3.6f, sigmaDp = 17f, amp = 0.62f, pulse = 0.30f, pulseSpeed = 4.4f, phase = 3.3f),
            WaveBump(center = 0.72f, wander = 0.10f, wanderSpeed = 2.8f, sigmaDp = 13f, amp = 0.42f, pulse = 0.30f, pulseSpeed = 5.0f, phase = 5.1f)
        )
    )
)

private class WavePalette(
    val shadow: Color,
    val deep: Color,
    val light: Color,
    val glow: Color,
    val line: Color
)

/** Same hue family as [base] (optionally rotated), with absolute saturation and brightness. */
private fun tone(base: Color, hueShift: Float, sat: Float, value: Float): Color {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(base.toArgb(), hsv)
    hsv[0] = (hsv[0] + hueShift + 360f) % 360f
    hsv[1] = sat.coerceIn(0f, 1f)
    hsv[2] = value.coerceIn(0f, 1f)
    return Color(android.graphics.Color.HSVToColor(hsv))
}

// Four clearly different tones so every layer is easy to tell apart
private fun buildWavePalette(accent: Color): WavePalette = WavePalette(
    shadow = tone(accent, -6f, 0.90f, 0.52f).copy(alpha = 0.96f),
    deep = tone(accent, 0f, 0.85f, 1.00f).copy(alpha = 0.96f),
    light = lerp(tone(accent, 0f, 0.40f, 1.00f), Color.White, 0.60f).copy(alpha = 0.85f),
    glow = tone(accent, 28f, 0.75f, 1.00f).copy(alpha = 0.85f),
    line = tone(accent, 0f, 0.85f, 1.00f)
)

private fun smoothStep(x: Float): Float {
    val c = x.coerceIn(0f, 1f)
    return c * c * (3f - 2f * c)
}

private fun DrawScope.drawWaveLayer(
    path: Path,
    layer: WaveLayerSpec,
    color: Color,
    time: Float,
    trackStart: Float,
    thumbX: Float,
    baseY: Float,
    maxHeight: Float
) {
    val dp = 1.dp.toPx()
    val playedWidth = thumbX - trackStart
    if (playedWidth < 4f * dp || maxHeight < 0.5f) return
    val widthDp = playedWidth / dp
    val t = time * WaveFlowSpeed

    // Waves ease in during the first part of a song; flat zones between hills, like the reference
    val growIn = smoothStep((widthDp - 10f) / 90f)
    val leftFade = 12f * dp
    val rightFade = 16f * dp
    val steps = (playedWidth / (2f * dp)).toInt().coerceIn(8, 320)

    // Where each hill is right now (px from the start of the bar), how wide, and how tall (0..1)
    val n = layer.bumps.size
    val centers = FloatArray(n)
    val sigmas = FloatArray(n)
    val amps = FloatArray(n)
    for (i in 0 until n) {
        val b = layer.bumps[i]
        val c = (b.center + b.wander * sin(t * b.wanderSpeed + b.phase)).coerceIn(0.08f, 0.92f)
        centers[i] = playedWidth * c
        sigmas[i] = b.sigmaDp * dp
        amps[i] = b.amp * (1f + b.pulse * sin(t * b.pulseSpeed + b.phase * 1.7f))
    }

    path.rewind()
    path.moveTo(trackStart, baseY)
    for (i in 0..steps) {
        val dist = playedWidth * (i.toFloat() / steps.toFloat())
        var raw = 0f
        for (k in 0 until n) {
            val d = dist - centers[k]
            raw += amps[k] * exp(-(d * d) / (2f * sigmas[k] * sigmas[k]))
        }
        // Soft cap so overlapping hills never get taller than the bar allows
        val shaped = if (raw < 0.8f) raw else 0.8f + 0.2f * tanh((raw - 0.8f) / 0.2f)
        val envelope = smoothStep(dist / leftFade) * smoothStep((playedWidth - dist) / rightFade)
        path.lineTo(trackStart + dist, baseY - shaped * envelope * growIn * maxHeight)
    }
    path.lineTo(thumbX, baseY)
    path.close()

    drawPath(
        path = path,
        brush = Brush.verticalGradient(
            colors = listOf(color, color.copy(alpha = color.alpha * 0.85f)),
            startY = baseY - maxHeight,
            endY = baseY
        )
    )
}

/**
 * Layered flowing wave seek bar modelled on the system media player. Four wave layers (dark, vivid,
 * accent, pale) made of wide rounded hills sweep and pulse along the played part on a continuous frame
 * clock, so the motion never restarts or jumps. All colors come from the dominant artwork color. The
 * thumb glides between position updates, and the waves flatten smoothly on pause.
 */
@Composable
private fun AnimatedWaveSeekBar(
    progress: Float,
    isPlaying: Boolean,
    accentColor: Color,
    onScrub: (Float) -> Unit,
    onScrubFinished: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    // Continuous clock (seconds); only advances while playing, so pausing freezes the shape
    var timeSec by remember { mutableStateOf(0f) }
    LaunchedEffect(isPlaying) {
        if (isPlaying) {
            var last = withFrameNanos { it }
            while (true) {
                val now = withFrameNanos { it }
                timeSec += ((now - last) / 1_000_000_000f).coerceAtMost(0.05f)
                last = now
            }
        }
    }

    val activeAmp by animateFloatAsState(
        targetValue = if (isPlaying) 1f else 0f,
        animationSpec = tween(durationMillis = 450),
        label = "waveAmplitude"
    )

    // Thumb glides linearly between the ~500ms position updates instead of stepping
    var dragging by remember { mutableStateOf(false) }
    val shownProgress = remember { Animatable(progress.coerceIn(0f, 1f)) }
    LaunchedEffect(progress, dragging) {
        val target = progress.coerceIn(0f, 1f)
        if (dragging) shownProgress.snapTo(target)
        else shownProgress.animateTo(target, tween(durationMillis = 520, easing = LinearEasing))
    }

    val palette = remember(accentColor) { buildWavePalette(accentColor) }
    val wavePath = remember { Path() }

    var lastDragFraction by remember { mutableStateOf(progress) }
    val latestOnScrub by rememberUpdatedState(onScrub)
    val latestOnFinished by rememberUpdatedState(onScrubFinished)

    Canvas(
        modifier = modifier
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val pad = 10.dp.toPx()
                    val usable = (size.width - pad * 2f).coerceAtLeast(1f)
                    val frac = ((offset.x - pad) / usable).coerceIn(0f, 1f)
                    latestOnFinished(frac)
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        val pad = 10.dp.toPx()
                        val usable = (size.width - pad * 2f).coerceAtLeast(1f)
                        val frac = ((offset.x - pad) / usable).coerceIn(0f, 1f)
                        dragging = true
                        lastDragFraction = frac
                        latestOnScrub(frac)
                    },
                    onDragEnd = {
                        latestOnFinished(lastDragFraction)
                        dragging = false
                    },
                    onDragCancel = {
                        latestOnFinished(lastDragFraction)
                        dragging = false
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val pad = 10.dp.toPx()
                        val usable = (size.width - pad * 2f).coerceAtLeast(1f)
                        val frac = ((change.position.x - pad) / usable).coerceIn(0f, 1f)
                        lastDragFraction = frac
                        latestOnScrub(frac)
                    }
                )
            }
    ) {
        val pad = 10.dp.toPx()
        val trackStart = pad
        val trackEnd = (size.width - pad).coerceAtLeast(trackStart + 1f)
        val trackWidth = trackEnd - trackStart
        val centerY = size.height / 2f
        val thumbX = trackStart + trackWidth * shownProgress.value.coerceIn(0f, 1f)
        val strokePx = 4.dp.toPx()
        val maxWaveHeight = 21.dp.toPx() * activeAmp
        val time = timeSec

        // Inactive track
        drawLine(
            color = Color.White.copy(alpha = 0.30f),
            start = Offset(trackStart, centerY),
            end = Offset(trackEnd, centerY),
            strokeWidth = strokePx,
            cap = StrokeCap.Round
        )

        if (thumbX - trackStart > 2f) {
            val baseY = centerY - strokePx * 0.3f
            drawWaveLayer(wavePath, WaveLayers[0], palette.shadow, time, trackStart, thumbX, baseY, maxWaveHeight)
            drawWaveLayer(wavePath, WaveLayers[1], palette.deep, time, trackStart, thumbX, baseY, maxWaveHeight)
            drawWaveLayer(wavePath, WaveLayers[2], palette.glow, time, trackStart, thumbX, baseY, maxWaveHeight)
            drawWaveLayer(wavePath, WaveLayers[3], palette.light, time, trackStart, thumbX, baseY, maxWaveHeight)

            // Crisp active base line
            drawLine(
                brush = Brush.horizontalGradient(
                    colors = listOf(palette.deep, palette.line),
                    startX = trackStart,
                    endX = thumbX
                ),
                start = Offset(trackStart, centerY),
                end = Offset(thumbX, centerY),
                strokeWidth = strokePx,
                cap = StrokeCap.Round
            )
        }

        // Soft halo + white ring + theme-colored center thumb
        val thumbRadius = 7.dp.toPx()
        drawCircle(
            color = palette.line.copy(alpha = 0.38f),
            radius = thumbRadius + 4.dp.toPx(),
            center = Offset(thumbX, centerY)
        )
        drawCircle(
            color = palette.line,
            radius = thumbRadius,
            center = Offset(thumbX, centerY)
        )
        drawCircle(
            color = Color.White,
            radius = thumbRadius,
            center = Offset(thumbX, centerY),
            style = Stroke(width = 2.4.dp.toPx())
        )
    }
}

private suspend fun extractArtworkThemeColor(context: android.content.Context, url: String): Color? {
    if (url.isBlank()) return null
    return withContext(Dispatchers.IO) {
        runCatching {
            val req = ImageRequest.Builder(context)
                .data(url)
                .allowHardware(false)
                .size(96)
                .build()
            val result = context.imageLoader.execute(req)
            val bitmap = ((result as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
                ?: return@runCatching null
            pickVibrantAccentColor(bitmap)
        }.getOrNull()
    }
}

/**
 * Picks the artwork's dominant hue (by area, like the system media player) instead of the single
 * most saturated pixel, so the theme matches what the cover actually looks like.
 */
private fun pickVibrantAccentColor(bitmap: Bitmap): Color {
    val bins = 24
    val weights = FloatArray(bins)
    val hsv = FloatArray(3)
    val stepX = (bitmap.width / 32).coerceAtLeast(1)
    val stepY = (bitmap.height / 32).coerceAtLeast(1)

    var y = 0
    while (y < bitmap.height) {
        var x = 0
        while (x < bitmap.width) {
            val px = bitmap.getPixel(x, y)
            if (android.graphics.Color.alpha(px) > 180) {
                android.graphics.Color.colorToHSV(px, hsv)
                if (hsv[1] >= 0.22f && hsv[2] in 0.18f..0.98f) {
                    val bin = ((hsv[0] / 360f) * bins).toInt().coerceIn(0, bins - 1)
                    weights[bin] += 1f + hsv[1] * 0.5f
                }
            }
            x += stepX
        }
        y += stepY
    }

    var bestBin = -1
    var bestScore = 0f
    for (i in 0 until bins) {
        val score = weights[i] + 0.5f * (weights[(i - 1 + bins) % bins] + weights[(i + 1) % bins])
        if (score > bestScore) {
            bestScore = score
            bestBin = i
        }
    }
    if (bestBin < 0) return MusifyAccent

    // Average the pixels that belong to the winning hue (winning bin and its neighbours)
    var sumSin = 0.0
    var sumCos = 0.0
    var sumS = 0f
    var sumV = 0f
    var n = 0
    y = 0
    while (y < bitmap.height) {
        var x = 0
        while (x < bitmap.width) {
            val px = bitmap.getPixel(x, y)
            if (android.graphics.Color.alpha(px) > 180) {
                android.graphics.Color.colorToHSV(px, hsv)
                if (hsv[1] >= 0.22f && hsv[2] in 0.18f..0.98f) {
                    val bin = ((hsv[0] / 360f) * bins).toInt().coerceIn(0, bins - 1)
                    val diff = kotlin.math.abs(((bin - bestBin + bins + bins / 2) % bins) - bins / 2)
                    if (diff <= 1) {
                        val rad = Math.toRadians(hsv[0].toDouble())
                        sumSin += kotlin.math.sin(rad)
                        sumCos += kotlin.math.cos(rad)
                        sumS += hsv[1]
                        sumV += hsv[2]
                        n++
                    }
                }
            }
            x += stepX
        }
        y += stepY
    }
    if (n == 0) return MusifyAccent

    var hue = Math.toDegrees(kotlin.math.atan2(sumSin, sumCos)).toFloat()
    if (hue < 0f) hue += 360f
    val sat = (sumS / n).coerceIn(0.55f, 0.92f)
    val value = (sumV / n).coerceIn(0.62f, 0.94f)
    return Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, value)))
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
