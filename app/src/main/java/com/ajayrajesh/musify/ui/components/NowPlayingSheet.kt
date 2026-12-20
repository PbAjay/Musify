package com.ajayrajesh.musify.ui.components

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.CachePolicy
import coil.request.SuccessResult
import coil.size.Precision
import coil.size.Size
import com.ajayrajesh.musify.audio.MusifyAudioEnhancer
import com.ajayrajesh.musify.audio.core.MusifyNeuralCore
import com.ajayrajesh.musify.audio.reconstruction.ReconstructionQualityLevel
import com.ajayrajesh.musify.audio.reconstruction.ReconstructionStatus
import com.ajayrajesh.musify.model.AudioFxPreset
import com.ajayrajesh.musify.model.LyricLine
import com.ajayrajesh.musify.model.LyricsData
import com.ajayrajesh.musify.model.RepeatModeState
import com.ajayrajesh.musify.model.SpatialAudioMode
import com.ajayrajesh.musify.model.buildArtworkFallbackChain
import com.ajayrajesh.musify.model.highResThumbnailUrl
import com.ajayrajesh.musify.ui.theme.*
import com.ajayrajesh.musify.viewmodel.MusifyViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.tanh

private val NowPlayingGreen = Color(0xFF22E58B)

private enum class NowPlayingModal {
    NONE, MENU, QUEUE, CREDITS, TIMER, PLAYLIST_PICKER, DAC_DSP, DOWNLOAD_QUALITY, RECONSTRUCT_FLAC
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun NowPlayingSheet(
    vm: MusifyViewModel,
    onDismiss: () -> Unit,
    onOpenArtist: (String) -> Unit = {}
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by vm.playerState.collectAsStateWithLifecycle()
    val lyricsData by vm.lyrics.collectAsStateWithLifecycle()
    val savedSongs by vm.likedSongs.collectAsStateWithLifecycle()
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val prefs by vm.settings.collectAsStateWithLifecycle()
    val aiUpcomingMode by vm.aiUpcomingMode.collectAsStateWithLifecycle()
    val liveOutputLabel by MusifyAudioEnhancer.activeOutputLabel.collectAsStateWithLifecycle()
    val neuralDiag by MusifyNeuralCore.diagnostics.collectAsStateWithLifecycle()
    val downloadedTracks by vm.downloadedTracks.collectAsStateWithLifecycle()
    val reconstructionState by vm.reconstructionState.collectAsStateWithLifecycle()

    val track = state.currentSong ?: return
    val isSaved = savedSongs.any { it.id == track.id }
    val audioRoute = remember(liveOutputLabel, track.id) {
        liveOutputLabel.ifBlank { MusifyAudioEnhancer.getOutputDeviceLabel(ctx) }
    }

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
    val bgTop = remember(themeAccent) { lerp(Color(0xFF0E0916), themeAccent, 0.36f) }
    val bgMid = remember(themeAccent) { lerp(Color(0xFF0B0812), themeAccent, 0.14f) }

    // Real-time beat aura intensity read from DSP audio thread (60 fps smooth)
    var bassPulse by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(state.isPlaying, state.isLoadingStream) {
        if (!state.isPlaying || state.isLoadingStream) {
            bassPulse = 0f
            return@LaunchedEffect
        }
        while (true) {
            withFrameNanos {
                val target = MusifyAudioEnhancer.processor.liveBassPulse
                bassPulse += (target - bassPulse) * 0.22f
            }
        }
    }

    var modal by remember { mutableStateOf(NowPlayingModal.NONE) }
    var lyricsOnTop by remember(track.id) { mutableStateOf(false) }
    var scrubbing by remember { mutableStateOf(false) }
    var scrubMs by remember { mutableStateOf(0f) }
    var swipeDragAccum by remember { mutableFloatStateOf(0f) }

    val totalMs = state.durationMs.coerceAtLeast(1L)
    val shownMs = if (scrubbing) scrubMs.toLong() else state.positionMs
    val progress = (shownMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)

    val coverBlurRadius by animateDpAsState(
        targetValue = if (lyricsOnTop) 28.dp else 0.dp,
        animationSpec = tween(durationMillis = 320),
        label = "coverBlur"
    )
    val coverAlpha = 1f
    // Artwork card morphs into a wider lyrics card (like the reference screens)
    val cardMorph by animateFloatAsState(
        targetValue = if (lyricsOnTop) 1f else 0f,
        animationSpec = tween(durationMillis = 340),
        label = "cardMorph"
    )
    val cardWidthFraction = 0.82f + 0.10f * cardMorph
    val cardAspect = 1f + 0.26f * cardMorph

    BackHandler(enabled = true) {
        when {
            modal != NowPlayingModal.NONE -> modal = NowPlayingModal.NONE
            lyricsOnTop -> lyricsOnTop = false
            else -> onDismiss()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(bgTop, bgMid, Color(0xFF07060C))))
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        NowPlayingAuroraBackground(
            accent = themeAccent,
            isPlaying = state.isPlaying && !state.isLoadingStream,
            bassProvider = { bassPulse },
            modifier = Modifier.matchParentSize()
        )

        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 6.dp),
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

            Spacer(Modifier.height(6.dp))

            // Cover Art + Reactive Beat Aura + Single Audio-Synced Lyrics Layer + Swipe-to-Skip
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clipToBounds()
                    .pointerInput(track.id) {
                        detectHorizontalDragGestures(
                            onDragStart = { swipeDragAccum = 0f },
                            onHorizontalDrag = { _, dragAmount -> swipeDragAccum += dragAmount },
                            onDragEnd = {
                                if (swipeDragAccum < -110f) vm.skipNext()
                                else if (swipeDragAccum > 110f) vm.skipPrevious()
                                swipeDragAccum = 0f
                            },
                            onDragCancel = { swipeDragAccum = 0f }
                        )
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { lyricsOnTop = !lyricsOnTop },
                contentAlignment = Alignment.Center
            ) {
                // Real-time beat-reactive radial glow aura behind cover art
                if (!lyricsOnTop && bassPulse > 0.02f) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.96f)
                            .aspectRatio(1f)
                            .zIndex(0f)
                            .background(
                                Brush.radialGradient(
                                    colors = listOf(
                                        themeAccent.copy(alpha = (0.14f + bassPulse * 0.34f).coerceIn(0f, 0.50f)),
                                        Color.Transparent
                                    )
                                ),
                                shape = CircleShape
                            )
                    )
                }

                BackgroundUpwardLyricsLayer(
                    lyrics = lyricsData,
                    positionMs = shownMs,
                    totalDurationMs = totalMs,
                    isPlaying = state.isPlaying && !state.isLoadingStream && !scrubbing,
                    isInFront = lyricsOnTop,
                    onSeekToLineMs = { targetMs -> vm.seekTo(targetMs) },
                    modifier = (
                        if (lyricsOnTop) {
                            Modifier
                                .fillMaxWidth(cardWidthFraction)
                                .aspectRatio(cardAspect)
                                .clip(RoundedCornerShape(22.dp))
                        } else {
                            Modifier.fillMaxSize()
                        }
                    ).zIndex(if (lyricsOnTop) 2f else 0f)
                )

                val coverCandidates = remember(track.id, track.thumbnailUrl) {
                    buildArtworkFallbackChain(track.thumbnailUrl, track.id)
                }
                var coverFallbackIdx by remember(track.id, track.thumbnailUrl) { mutableIntStateOf(0) }
                val activeCoverUrl = coverCandidates.getOrElse(coverFallbackIdx) { track.highResThumbnailUrl }
                val hdCoverRequest = remember(activeCoverUrl) {
                    ImageRequest.Builder(ctx)
                        .data(activeCoverUrl)
                        .size(Size.ORIGINAL)
                        .precision(Precision.EXACT)
                        .crossfade(true)
                        .allowHardware(true)
                        .build()
                }

                AsyncImage(
                    model = hdCoverRequest,
                    contentDescription = track.title,
                    contentScale = ContentScale.Crop,
                    filterQuality = FilterQuality.High,
                    onError = {
                        if (coverFallbackIdx + 1 < coverCandidates.size) {
                            coverFallbackIdx++
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth(cardWidthFraction)
                        .aspectRatio(cardAspect)
                        .zIndex(1f)
                        .alpha(coverAlpha)
                        .blur(coverBlurRadius)
                        .clip(RoundedCornerShape(22.dp))
                        .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(22.dp))
                        .background(MusifySurface)
                )

                // Warm dark scrim over the blurred artwork so lyrics stay readable
                if (cardMorph > 0.01f) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(cardWidthFraction)
                            .aspectRatio(cardAspect)
                            .zIndex(1.5f)
                            .clip(RoundedCornerShape(22.dp))
                            .background(Color.Black.copy(alpha = 0.30f * cardMorph))
                    )
                }

                // Share 9:16 Lyric Card button when lyrics are brought in front
                if (lyricsOnTop && lyricsData != null) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .zIndex(3f)
                            .padding(8.dp)
                            .clip(RoundedCornerShape(50))
                            .background(Color.Black.copy(alpha = 0.65f))
                            .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(50))
                            .clickable {
                                val synced = lyricsData?.syncedLines.orEmpty()
                                val snippet = if (synced.isNotEmpty()) {
                                    val active = synced.indexOfLast { it.timeMs <= shownMs }.coerceAtLeast(0)
                                    synced.drop(active).take(4).map { it.text }
                                } else {
                                    lyricsData?.plainLyrics.orEmpty().lines().map { it.trim() }.filter { it.isNotBlank() }.take(4)
                                }
                                scope.launch {
                                    LyricCardExporter.shareLyricCard(ctx, track, snippet, themeAccent.toArgb())
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.Share, contentDescription = "Share Lyric Card", tint = MusifyEmerald, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Share Card", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(track.title, color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, modifier = Modifier.basicMarquee())
                    Spacer(Modifier.height(2.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable {
                                onDismiss()
                                onOpenArtist(track.artist)
                            }
                            .padding(vertical = 2.dp)
                    ) {
                        Text(track.artist, color = Color.White.copy(0.76f), fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.Rounded.ChevronRight, contentDescription = "Open Artist", tint = Color.White.copy(0.45f), modifier = Modifier.size(16.dp))
                    }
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

            Spacer(Modifier.height(6.dp))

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

            Box(modifier = Modifier.fillMaxWidth().height(30.dp)) {
                Text(formatTime(shownMs), color = Color.White.copy(0.68f), fontSize = 12.sp, modifier = Modifier.align(Alignment.CenterStart))
                val centerStatus = when {
                    state.sleepTimerRemainingSec != null -> "Sleep ${formatTime(state.sleepTimerRemainingSec!! * 1000L)}"
                    state.sleepAfterCurrentTrack -> "Sleep at track end"
                    else -> null
                }
                Row(
                    modifier = Modifier.align(Alignment.Center),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (prefs.spatialAudioMode != SpatialAudioMode.OFF) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color.Black.copy(alpha = 0.35f))
                                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(50))
                                .clickable { modal = NowPlayingModal.DAC_DSP }
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.Bolt, contentDescription = null, tint = NowPlayingGreen, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(3.dp))
                            Text(
                                text = "FX: ${prefs.spatialAudioMode.shortBadge}",
                                color = NowPlayingGreen,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    }
                    if (centerStatus != null) {
                        Text(centerStatus, color = NowPlayingGreen, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Text(formatTime(totalMs), color = Color.White.copy(0.68f), fontSize = 12.sp, modifier = Modifier.align(Alignment.CenterEnd))
            }

            Spacer(Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { vm.toggleShuffle() }) {
                    Icon(Icons.Rounded.Shuffle, "Shuffle", tint = if (state.shuffleEnabled) MusifyVioletGlow else Color.White.copy(0.85f), modifier = Modifier.size(26.dp))
                }
                IconButton(onClick = { vm.skipPrevious() }) {
                    Icon(Icons.Rounded.SkipPrevious, "Previous", tint = Color.White, modifier = Modifier.size(38.dp))
                }
                Box(
                    modifier = Modifier.size(70.dp).clip(CircleShape).background(Color.White).clickable { vm.togglePlayPause() },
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
                IconButton(onClick = { vm.cycleRepeatMode() }) {
                    Icon(
                        imageVector = if (state.repeatMode == RepeatModeState.ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                        contentDescription = "Repeat",
                        tint = if (state.repeatMode != RepeatModeState.OFF) MusifyVioletGlow else Color.White.copy(0.85f),
                        modifier = Modifier.size(26.dp)
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val dspOn = prefs.spatialAudioMode != SpatialAudioMode.OFF
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(50))
                        .clickable { modal = NowPlayingModal.DAC_DSP }
                        .padding(vertical = 6.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.SpeakerGroup, "DAC & Output", tint = if (dspOn) NowPlayingGreen else Color.White.copy(0.8f), modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "$audioRoute > ${prefs.spatialAudioMode.shortBadge}",
                        color = if (dspOn) NowPlayingGreen else Color.White.copy(0.8f),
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
                    IconButton(onClick = { modal = NowPlayingModal.DAC_DSP }) {
                        Icon(Icons.Rounded.Equalizer, "Equalizer", tint = Color.White.copy(0.45f), modifier = Modifier.size(23.dp))
                    }
                    IconButton(onClick = { modal = NowPlayingModal.QUEUE }) {
                        Icon(Icons.Rounded.QueueMusic, "Queue", tint = Color.White.copy(0.92f), modifier = Modifier.size(25.dp))
                    }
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
                    AsyncImage(model = track.highResThumbnailUrl, contentDescription = track.title, contentScale = ContentScale.Crop, modifier = Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)))
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(track.title, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(track.artist, color = MusifyTextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                HorizontalDivider(color = Color.White.copy(0.1f))
                Spacer(Modifier.height(6.dp))
                SheetActionRow(Icons.Rounded.Download, "Download audio", "Save for offline listening") { modal = NowPlayingModal.DOWNLOAD_QUALITY }
                val hasOfflineOrLocal = track.localUri.isNotBlank() || downloadedTracks.any { it.song.id == track.id }
                if (hasOfflineOrLocal) {
                    SheetActionRow(
                        Icons.Rounded.AutoFixHigh,
                        "Reconstruct to 24-bit / 44.1 kHz FLAC",
                        "Lossless mode • Non-destructive verified FLAC export"
                    ) {
                        modal = NowPlayingModal.NONE
                        vm.startTrackReconstruction(track, ReconstructionQualityLevel.BEST_AVAILABLE_LOSSLESS)
                    }
                }
                SheetActionRow(Icons.Rounded.Person, "Go to artist", track.artist) {
                    modal = NowPlayingModal.NONE
                    onDismiss()
                    onOpenArtist(track.artist)
                }
                SheetActionRow(Icons.Rounded.PlaylistAdd, "Add to playlist", "Save into a personal playlist") { modal = NowPlayingModal.PLAYLIST_PICKER }
                SheetActionRow(Icons.Rounded.GraphicEq, "Musify AI & Sound Mode", "Active: ${prefs.spatialAudioMode.label}") { modal = NowPlayingModal.DAC_DSP }
                SheetActionRow(
                    if (state.repeatMode == RepeatModeState.ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                    "Repeat: ${state.repeatMode.name}",
                    "Switch OFF / ALL / ONE"
                ) { vm.cycleRepeatMode(); modal = NowPlayingModal.NONE }
                SheetActionRow(Icons.Rounded.Timer, "Sleep timer", "Auto-pause playback") { modal = NowPlayingModal.TIMER }
                SheetActionRow(Icons.Rounded.Info, "Song credits & audio info", "Composer, lyricist, codec & bitrate") { modal = NowPlayingModal.CREDITS }
                Spacer(Modifier.height(14.dp))
            }
        }
    }

    if (modal == NowPlayingModal.QUEUE) {
        ModalBottomSheet(
            onDismissRequest = { modal = NowPlayingModal.NONE },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MusifySurface
        ) {
            Box(modifier = Modifier.fillMaxWidth().height(500.dp).navigationBarsPadding().padding(horizontal = 16.dp)) {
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
                    Text("Musify AI & Spatial Audio", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                }
            },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Auto-Detected Output: $audioRoute", color = MusifyEmerald, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Source: ${neuralDiag.sourceCodec} (${if (neuralDiag.sourceBitrateKbps > 0) "${neuralDiag.sourceBitrateKbps} kbps" else "Auto"}) • DSP: ${neuralDiag.decodedSampleRateHz / 1000} kHz • ${neuralDiag.avgProcessTimeUs} µs (${String.format(Locale.US, "%.1f", neuralDiag.dspBudgetUtilizationPercent)}% DSP Budget)",
                        color = MusifyTextMuted,
                        fontSize = 10.sp
                    )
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
                    MetadataLine("Label", c?.label ?: "Musify")
                    MetadataLine("Released", c?.releaseDate ?: "Unknown")
                    HorizontalDivider(color = Color.White.copy(0.1f))
                    MetadataLine("Source Format", "${neuralDiag.sourceCodec} • ${if (neuralDiag.sourceBitrateKbps > 0) "${neuralDiag.sourceBitrateKbps} kbps" else "Variable"} (${neuralDiag.sourceFormatNote})")
                    MetadataLine("Decoded PCM", "${neuralDiag.decodedSampleRateHz} Hz • ${neuralDiag.decodedChannels}ch • ${neuralDiag.decodedBitDepth}")
                    MetadataLine("Processing", "${neuralDiag.processingFormat} • ${prefs.spatialAudioMode.shortBadge}")
                    MetadataLine("Output Sink", "${neuralDiag.outputRoute} • ${neuralDiag.outputSinkFormat}")
                    MetadataLine("DSP Timing", "${neuralDiag.avgProcessTimeUs} µs/buf • ${String.format(Locale.US, "%.1f", neuralDiag.dspBudgetUtilizationPercent)}% DSP Budget")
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

    if (modal == NowPlayingModal.DOWNLOAD_QUALITY) {
        DownloadQualityPickerSheet(
            song = track,
            vm = vm,
            onDismiss = { modal = NowPlayingModal.NONE }
        )
    }

    if (modal == NowPlayingModal.RECONSTRUCT_FLAC) {
        AlertDialog(
            onDismissRequest = { modal = NowPlayingModal.NONE },
            containerColor = MusifySurface,
            title = { Text("AI Audio Reconstruction", color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "Export a separate verified 24-bit / 44.1 kHz FLAC for '${track.title}'. Original file is untouched.",
                        color = MusifyTextMuted,
                        fontSize = 12.sp
                    )
                    ReconstructionQualityLevel.entries.forEach { lvl ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(MusifySurfaceElevated)
                                .clickable {
                                    modal = NowPlayingModal.NONE
                                    vm.startTrackReconstruction(track, lvl)
                                }
                                .padding(12.dp)
                        ) {
                            Text(lvl.label, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            Text(lvl.subtitle, color = MusifyTextMuted, fontSize = 11.sp)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { modal = NowPlayingModal.NONE }) {
                    Text("Cancel", color = MusifyTextMuted)
                }
            }
        )
    }

    if (reconstructionState.status != ReconstructionStatus.IDLE && reconstructionState.songId == track.id) {
        val st = reconstructionState
        AlertDialog(
            onDismissRequest = { if (st.status != ReconstructionStatus.RUNNING) vm.dismissReconstructionReport() },
            containerColor = MusifySurface,
            title = {
                Text(
                    when (st.status) {
                        ReconstructionStatus.RUNNING -> "Reconstructing Audio..."
                        ReconstructionStatus.COMPLETED -> "24-bit / 44.1 kHz FLAC Ready"
                        ReconstructionStatus.FAILED -> "Reconstruction Failed"
                        else -> "Cancelled"
                    },
                    color = Color.White,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${st.level.label} • ${st.stageLabel}", color = MusifyTextMuted, fontSize = 12.sp)
                    if (st.status == ReconstructionStatus.RUNNING) {
                        LinearProgressIndicator(
                            progress = { st.progress },
                            color = MusifyEmerald,
                            trackColor = Color.White.copy(alpha = 0.14f),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    st.validationReport?.let { valRep ->
                        Text("Engine: ${valRep.honestBackendUsed}", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                    st.flacVerification?.let { fv ->
                        Text(
                            "FLAC Check: ${fv.bitsPerSample}-bit / ${fv.sampleRateHz} Hz • MD5: ${if (fv.bitExactMatch) "VERIFIED" else "FAILED"}",
                            color = if (fv.bitExactMatch) MusifyEmerald else MusifyMagenta,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    st.errorMessage?.let { Text(it, color = MusifyMagenta, fontSize = 12.sp) }
                }
            },
            confirmButton = {
                when (st.status) {
                    ReconstructionStatus.RUNNING -> TextButton(onClick = { vm.cancelTrackReconstruction() }) {
                        Text("Cancel", color = MusifyMagenta, fontWeight = FontWeight.Bold)
                    }
                    ReconstructionStatus.COMPLETED -> TextButton(onClick = {
                        if (st.outputFlacPath.isNotBlank()) vm.playReconstructedFlac(track, st.outputFlacPath)
                        vm.dismissReconstructionReport()
                    }) {
                        Text("Play Reconstructed FLAC", color = MusifyEmerald, fontWeight = FontWeight.Bold)
                    }
                    else -> TextButton(onClick = { vm.dismissReconstructionReport() }) {
                        Text("Close", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
            }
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

private fun computeTargetLyricIndex(
    synced: List<LyricLine>,
    lineCount: Int,
    posMs: Long,
    totalDurationMs: Long
): Float {
    if (lineCount <= 0) return 0f
    if (synced.isNotEmpty()) {
        val firstTime = synced[0].timeMs
        if (posMs < firstTime) {
            val leadInMs = 2500L
            val remain = firstTime - posMs
            return if (remain >= leadInMs) -1.2f else -1.2f * (remain.toFloat() / leadInMs.toFloat())
        }
        val activeIdx = synced.indexOfLast { it.timeMs <= posMs }.coerceAtLeast(0)
        val tStart = synced[activeIdx].timeMs
        val tNext = synced.getOrNull(activeIdx + 1)?.timeMs ?: (tStart + 4500L)
        val span = (tNext - tStart).coerceAtLeast(300L)
        val frac = ((posMs - tStart).toFloat() / span.toFloat()).coerceIn(0f, 1f)
        return activeIdx.toFloat() + frac
    }
    if (lineCount == 1) return 0f
    val progress = (posMs.toFloat() / totalDurationMs.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
    return progress * (lineCount - 1).toFloat()
}

@Composable
private fun BackgroundUpwardLyricsLayer(
    lyrics: LyricsData?,
    positionMs: Long,
    totalDurationMs: Long,
    isPlaying: Boolean,
    isInFront: Boolean,
    onSeekToLineMs: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val synced = remember(lyrics) {
        lyrics?.syncedLines?.filter { it.text.isNotBlank() }.orEmpty()
    }
    val lines = remember(lyrics, synced) {
        when {
            lyrics == null -> emptyList()
            lyrics.isInstrumental -> listOf("♪ Instrumental ♪")
            synced.isNotEmpty() -> synced.map { it.text }
            else -> lyrics.plainLyrics.lines().map { it.trim() }.filter { it.isNotBlank() }
        }
    }
    if (lines.isEmpty()) return

    var anchorPosMs by remember(lyrics) { mutableStateOf(positionMs) }
    var anchorNanos by remember(lyrics) { mutableStateOf(System.nanoTime()) }
    var displayIndex by remember(lyrics) {
        mutableStateOf(computeTargetLyricIndex(synced, lines.size, positionMs, totalDurationMs))
    }

    LaunchedEffect(positionMs, lyrics) {
        anchorPosMs = positionMs
        anchorNanos = System.nanoTime()
        if (!isPlaying) {
            displayIndex = computeTargetLyricIndex(synced, lines.size, positionMs, totalDurationMs)
        }
    }

    LaunchedEffect(lyrics, isPlaying, totalDurationMs) {
        if (!isPlaying) {
            displayIndex = computeTargetLyricIndex(synced, lines.size, anchorPosMs, totalDurationMs)
            return@LaunchedEffect
        }
        while (true) {
            withFrameNanos {
                val elapsedMs = ((System.nanoTime() - anchorNanos) / 1_000_000L).coerceIn(0L, 900L)
                val livePos = (anchorPosMs + elapsedMs).coerceIn(0L, totalDurationMs.coerceAtLeast(1L))
                val target = computeTargetLyricIndex(synced, lines.size, livePos, totalDurationMs)
                val diff = target - displayIndex
                displayIndex = if (abs(diff) > 3.5f) target else displayIndex + diff * 0.14f
            }
        }
    }

    val frontProgress by animateFloatAsState(
        targetValue = if (isInFront) 1f else 0f,
        animationSpec = tween(durationMillis = 280),
        label = "lyricsFrontProgress"
    )

    BoxWithConstraints(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        val stageHeightDp = maxHeight.value.coerceAtLeast(1f)
        val lineStepDp = (stageHeightDp / 5.2f).coerceIn(54f, 84f)
        val centerIdx = displayIndex.toInt()
        val startIdx = (centerIdx - 4).coerceAtLeast(0)
        val endIdx = (centerIdx + 5).coerceAtMost(lines.lastIndex)

        for (i in startIdx..endIdx) {
            val delta = i.toFloat() - displayIndex
            val yOffsetDp = delta * lineStepDp
            val distNorm = (abs(delta) / 3.4f).coerceIn(0f, 1f)
            val edgeFade = (1f - distNorm * distNorm).coerceIn(0f, 1f)
            val focus = (1f - abs(delta)).coerceIn(0f, 1f)

            val behindAlpha = 0.30f + 0.24f * focus
            val frontAlpha = 0.52f + 0.48f * focus
            val alphaVal = ((behindAlpha + (frontAlpha - behindAlpha) * frontProgress) * edgeFade)
                .coerceIn(0f, 1f)

            if (alphaVal > 0.015f) {
                val fontSizeSp = 15f + 5f * focus
                val seekTimeMs = synced.getOrNull(i)?.timeMs
                Text(
                    text = lines[i],
                    color = Color.White.copy(alpha = alphaVal),
                    fontSize = fontSizeSp.sp,
                    fontWeight = if (focus > 0.45f) FontWeight.Bold else FontWeight.Normal,
                    textAlign = TextAlign.Center,
                    lineHeight = (fontSizeSp + 6f).sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .offset(y = yOffsetDp.dp)
                        .then(
                            if (isInFront && seekTimeMs != null) {
                                Modifier.clickable { onSeekToLineMs(seekTimeMs) }
                            } else Modifier
                        )
                        .padding(horizontal = 10.dp)
                )
            }
        }
    }
}

/**
 * Flowing background for the Now Playing screen.
 * - soft drifting glow blobs in the song's theme colour
 * - translucent "ribbon" waves that sweep along both screen edges (like the reference purple edge glow)
 * - a slow wave band rising behind the controls
 * Speed/energy ease down when paused and swell with the live bass pulse while playing.
 * All time/bass values are read inside the draw phase, so only this canvas redraws each frame.
 */
@Composable
private fun NowPlayingAuroraBackground(
    accent: Color,
    isPlaying: Boolean,
    bassProvider: () -> Float,
    modifier: Modifier = Modifier
) {
    val infinite = rememberInfiniteTransition(label = "nowPlayingAurora")
    val phaseState = infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 16000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "auroraPhase"
    )
    val driftState = infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 11000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "auroraDrift"
    )
    val energyState = animateFloatAsState(
        targetValue = if (isPlaying) 1f else 0.45f,
        animationSpec = tween(durationMillis = 900),
        label = "auroraEnergy"
    )

    val cDeep = remember(accent) { tone(accent, -8f, 0.90f, 0.78f) }
    val cMain = remember(accent) { tone(accent, 0f, 0.80f, 1.00f) }
    val cGlow = remember(accent) { tone(accent, 26f, 0.70f, 1.00f) }

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val phase = phaseState.value
        val drift = driftState.value
        val energy = energyState.value
        val bass = bassProvider().coerceIn(0f, 1f)
        val boost = 1f + bass * 0.9f

        // 1) Drifting glow blobs
        val blobA = Offset(w * (0.10f + 0.30f * drift), h * (0.18f + 0.06f * sin(phase)))
        val blobB = Offset(w * (0.92f - 0.28f * drift), h * (0.78f + 0.05f * sin(phase + 2f)))
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(cMain.copy(alpha = (0.26f * energy * boost).coerceAtMost(0.5f)), Color.Transparent),
                center = blobA, radius = w * 0.95f
            ),
            radius = w * 0.95f, center = blobA
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(cGlow.copy(alpha = (0.20f * energy * boost).coerceAtMost(0.45f)), Color.Transparent),
                center = blobB, radius = w * 0.90f
            ),
            radius = w * 0.90f, center = blobB
        )

        // 2) Edge ribbons (left + right), flowing top to bottom
        val steps = 44
        val ribbonPath = Path()
        for (side in 0..1) {
            val dir = if (side == 0) 1f else -1f
            val edgeX = if (side == 0) 0f else w
            for (layer in 0 until 3) {
                val width = w * (0.12f + 0.09f * layer)
                val amp = w * (0.040f + 0.018f * layer) * energy * (1f + bass * 0.6f)
                val speed = 1f + layer * 0.55f
                val offset = layer * 1.7f + side * 2.4f
                ribbonPath.rewind()
                ribbonPath.moveTo(edgeX, 0f)
                for (i in 0..steps) {
                    val y = h * i / steps
                    val ny = i.toFloat() / steps
                    val wave = sin(ny * 5.2f + phase * speed + offset) * amp +
                        sin(ny * 2.3f - phase * 0.7f * speed + offset) * amp * 0.6f
                    ribbonPath.lineTo(edgeX + dir * (width + wave), y)
                }
                ribbonPath.lineTo(edgeX, h)
                ribbonPath.close()
                val c = when (layer) { 0 -> cDeep; 1 -> cMain; else -> cGlow }
                drawPath(
                    path = ribbonPath,
                    brush = Brush.horizontalGradient(
                        colors = listOf(c.copy(alpha = (0.34f - 0.07f * layer) * energy), Color.Transparent),
                        startX = edgeX,
                        endX = edgeX + dir * (width + amp * 2f)
                    ),
                    blendMode = BlendMode.Plus
                )
            }
        }

        // 3) Slow wave band behind the controls
        val bandPath = Path()
        for (layer in 0 until 2) {
            val baseY = h * (0.80f - 0.05f * layer)
            val amp = h * (0.018f + 0.008f * layer) * energy * (1f + bass * 0.8f)
            bandPath.rewind()
            bandPath.moveTo(0f, h)
            for (i in 0..steps) {
                val x = w * i / steps
                val nx = i.toFloat() / steps
                val y = baseY + sin(nx * 6.0f + phase * (1.2f + layer * 0.6f) + layer * 1.3f) * amp
                bandPath.lineTo(x, y)
            }
            bandPath.lineTo(w, h)
            bandPath.close()
            drawPath(
                path = bandPath,
                brush = Brush.verticalGradient(
                    colors = listOf((if (layer == 0) cMain else cDeep).copy(alpha = 0.16f * energy), Color.Transparent),
                    startY = baseY - amp,
                    endY = h
                ),
                blendMode = BlendMode.Plus
            )
        }
    }
}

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
private const val WaveFlowSpeed = 1.0f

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

private fun tone(base: Color, hueShift: Float, sat: Float, value: Float): Color {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(base.toArgb(), hsv)
    hsv[0] = (hsv[0] + hueShift + 360f) % 360f
    hsv[1] = sat.coerceIn(0f, 1f)
    hsv[2] = value.coerceIn(0f, 1f)
    return Color(android.graphics.Color.HSVToColor(hsv))
}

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

    val growIn = smoothStep((widthDp - 10f) / 90f)
    val leftFade = 12f * dp
    val rightFade = 16f * dp
    val steps = (playedWidth / (2f * dp)).toInt().coerceIn(8, 320)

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

@Composable
private fun AnimatedWaveSeekBar(
    progress: Float,
    isPlaying: Boolean,
    accentColor: Color,
    onScrub: (Float) -> Unit,
    onScrubFinished: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val infinite = rememberInfiniteTransition(label = "waveSeek")
    val phase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wavePhase"
    )
    val activeAmp by animateFloatAsState(
        targetValue = if (isPlaying) 1f else 0f,
        animationSpec = tween(durationMillis = 380),
        label = "waveAmplitude"
    )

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
                        lastDragFraction = frac
                        latestOnScrub(frac)
                    },
                    onDragEnd = { latestOnFinished(lastDragFraction) },
                    onDragCancel = { latestOnFinished(lastDragFraction) },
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
        val thumbX = trackStart + trackWidth * progress.coerceIn(0f, 1f)
        val strokePx = 4.dp.toPx()
        val maxWaveHeight = 14.dp.toPx() * activeAmp

        drawLine(
            color = Color.White.copy(alpha = 0.22f),
            start = Offset(trackStart, centerY),
            end = Offset(trackEnd, centerY),
            strokeWidth = strokePx,
            cap = StrokeCap.Round
        )

        val playedWidth = (thumbX - trackStart).coerceAtLeast(0f)
        if (playedWidth > 2f) {
            val palette = buildWavePalette(accentColor)
            val path = Path()
            val layerColors = listOf(palette.shadow, palette.deep, palette.glow, palette.light)
            for (i in WaveLayers.indices) {
                drawWaveLayer(
                    path = path,
                    layer = WaveLayers[i],
                    color = layerColors[i],
                    time = phase,
                    trackStart = trackStart,
                    thumbX = thumbX,
                    baseY = centerY,
                    maxHeight = maxWaveHeight
                )
            }

            drawLine(
                color = palette.line,
                start = Offset(trackStart, centerY),
                end = Offset(thumbX, centerY),
                strokeWidth = strokePx,
                cap = StrokeCap.Round
            )
        }

        val thumbRadius = 7.dp.toPx()
        drawCircle(
            color = accentColor.copy(alpha = 0.35f),
            radius = thumbRadius + 4.dp.toPx(),
            center = Offset(thumbX, centerY)
        )
        drawCircle(
            color = accentColor,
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
                .memoryCachePolicy(CachePolicy.DISABLED)
                .size(96)
                .build()
            val result = context.imageLoader.execute(req)
            val bitmap = ((result as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
                ?: return@runCatching null
            pickVibrantAccentColor(bitmap)
        }.getOrNull()
    }
}

private fun pickVibrantAccentColor(bitmap: Bitmap): Color {
    val hsv = FloatArray(3)
    var bestColorInt = 0
    var bestScore = -1f
    var rSum = 0L
    var gSum = 0L
    var bSum = 0L
    var count = 0L

    val stepX = (bitmap.width / 24).coerceAtLeast(1)
    val stepY = (bitmap.height / 24).coerceAtLeast(1)

    var y = 0
    while (y < bitmap.height) {
        var x = 0
        while (x < bitmap.width) {
            val px = bitmap.getPixel(x, y)
            val alpha = android.graphics.Color.alpha(px)
            if (alpha > 180) {
                android.graphics.Color.colorToHSV(px, hsv)
                val sat = hsv[1]
                val value = hsv[2]
                if (value in 0.25f..0.96f && sat >= 0.28f) {
                    val score = sat * 2.1f + (1f - kotlin.math.abs(value - 0.68f))
                    if (score > bestScore) {
                        bestScore = score
                        bestColorInt = px
                    }
                    rSum += android.graphics.Color.red(px)
                    gSum += android.graphics.Color.green(px)
                    bSum += android.graphics.Color.blue(px)
                    count++
                }
            }
            x += stepX
        }
        y += stepY
    }

    return when {
        bestScore > 0f -> {
            android.graphics.Color.colorToHSV(bestColorInt, hsv)
            hsv[1] = hsv[1].coerceIn(0.55f, 0.92f)
            hsv[2] = hsv[2].coerceIn(0.62f, 0.94f)
            Color(android.graphics.Color.HSVToColor(hsv))
        }
        count > 0L -> Color((rSum / count).toInt(), (gSum / count).toInt(), (bSum / count).toInt())
        else -> MusifyAccent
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
private fun UpNextQueueView(vm: MusifyViewModel, onSelect: () -> Unit, modifier: Modifier = Modifier) {
    val state by vm.playerState.collectAsStateWithLifecycle()
    val aiUpcomingMode by vm.aiUpcomingMode.collectAsStateWithLifecycle()

    LazyColumn(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Up Next (${state.queue.size})", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (state.queue.isNotEmpty()) {
                        IconButton(
                            onClick = { vm.saveCurrentQueueAsPlaylist("Queue Mix") },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(Icons.Rounded.PlaylistAdd, contentDescription = "Save Queue", tint = Color.White.copy(0.85f), modifier = Modifier.size(20.dp))
                        }
                    }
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
                AsyncImage(model = item.highResThumbnailUrl, contentDescription = item.title, contentScale = ContentScale.Crop, modifier = Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)))
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(item.title, color = if (current) MusifyEmerald else Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(item.artist, color = MusifyTextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (!current) {
                    IconButton(onClick = { vm.removeSongFromQueue(idx) }, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "Remove from queue", tint = MusifyTextMuted, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }
}

fun formatTime(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    return "%d:%02d".format(totalSec / 60L, totalSec % 60L)
}
