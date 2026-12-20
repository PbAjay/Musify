package com.ajayrajesh.musify.ui.components

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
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
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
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
import coil.request.CachePolicy
import coil.request.ImageRequest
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
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private enum class NowPlayingModal {
    NONE, MENU, QUEUE, CREDITS, TIMER, PLAYLIST_PICKER, DAC_DSP, DOWNLOAD_QUALITY, RECONSTRUCT_FLAC
}

private val MusifyMintStatus = Color(0xFF2EE6A6)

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
    val audioFx by vm.audioFx.collectAsStateWithLifecycle()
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
        animationSpec = tween(durationMillis = 800, easing = FastOutSlowInEasing),
        label = "songThemeAccent"
    )

    // Continuous, monotonic, non-repeating organic flow clock + smooth audio-reactive envelope.
    // Never resets or loops abruptly: when paused, flow glides gently down to a calm 0.18x drift.
    val trackSeed = remember(track.id) {
        val h = track.id.hashCode()
        ((h and 0x7FFF) / 32768f) * 60f
    }
    var flowTimeSec by remember { mutableDoubleStateOf(trackSeed.toDouble()) }
    var flowSpeed by remember { mutableFloatStateOf(0.25f) }
    var bassPulse by remember { mutableFloatStateOf(0f) }
    var energyPulse by remember { mutableFloatStateOf(0f) }

    val isActivelyPlaying = state.isPlaying && !state.isLoadingStream
    LaunchedEffect(isActivelyPlaying) {
        var lastNanos = 0L
        while (true) {
            withFrameNanos { frameNanos ->
                val dt = if (lastNanos == 0L) {
                    0.016f
                } else {
                    ((frameNanos - lastNanos) / 1_000_000_000.0).toFloat().coerceIn(0.001f, 0.05f)
                }
                lastNanos = frameNanos

                val targetBass = if (isActivelyPlaying) MusifyAudioEnhancer.processor.liveBassPulse else 0f
                val targetEnergy = if (isActivelyPlaying) MusifyAudioEnhancer.processor.liveEnergy else 0f
                bassPulse += (targetBass - bassPulse) * (dt * 7.5f).coerceIn(0.05f, 0.35f)
                energyPulse += (targetEnergy - energyPulse) * (dt * 5.0f).coerceIn(0.04f, 0.25f)

                val targetSpeed = if (isActivelyPlaying) 1.0f + energyPulse * 0.42f else 0.18f
                flowSpeed += (targetSpeed - flowSpeed) * (dt * 3.0f).coerceIn(0.02f, 0.20f)
                flowTimeSec += (dt * flowSpeed).toDouble()
            }
        }
    }

    var modal by remember { mutableStateOf(NowPlayingModal.NONE) }
    var lyricsOnTop by remember(track.id) { mutableStateOf(false) }
    var scrubbing by remember { mutableStateOf(false) }
    var scrubMs by remember { mutableFloatStateOf(0f) }
    var swipeDragAccum by remember { mutableFloatStateOf(0f) }

    val totalMs = state.durationMs.coerceAtLeast(1L)
    val shownMs = if (scrubbing) scrubMs.toLong() else state.positionMs
    val progress = (shownMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)

    val lyricsReveal by animateFloatAsState(
        targetValue = if (lyricsOnTop) 1f else 0f,
        animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing),
        label = "lyricsReveal"
    )
    val coverBlurRadius by animateDpAsState(
        targetValue = if (lyricsOnTop) 26.dp else 0.dp,
        animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing),
        label = "coverBlur"
    )
    val cardScale by animateFloatAsState(
        targetValue = when {
            lyricsOnTop -> 1.0f
            isActivelyPlaying -> 1.0f + (bassPulse * 0.014f).coerceAtMost(0.018f)
            else -> 0.968f
        },
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessLow
        ),
        label = "cardScale"
    )
    val swipeVisualOffset by animateFloatAsState(
        targetValue = (swipeDragAccum * 0.24f).coerceIn(-46f, 46f),
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 420f),
        label = "swipeOffset"
    )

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
            .background(MusifyBackground)
    ) {
        // Full-bleed smooth non-repeating obsidian-violet silk aurora background
        ObsidianAuroraCanvas(
            flowTimeSec = flowTimeSec,
            themeAccent = themeAccent,
            bassPulse = bassPulse,
            energyPulse = energyPulse,
            seedOffset = trackSeed,
            modifier = Modifier.fillMaxSize()
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top bar
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onDismiss) {
                    Icon(
                        Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "Collapse",
                        tint = MusifyVioletGlow,
                        modifier = Modifier.size(30.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        "PLAYING FROM",
                        color = Color.White.copy(alpha = 0.62f),
                        fontSize = 10.sp,
                        letterSpacing = 1.2.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        state.playingFromContext,
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = { modal = NowPlayingModal.MENU }) {
                    Icon(
                        Icons.Rounded.MoreVert,
                        contentDescription = "More options",
                        tint = Color.White,
                        modifier = Modifier.size(25.dp)
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            // Centerpiece Card: Seamless Album Art <-> Warm Artwork-Frosted Lyrics Morph
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                val cardShape = RoundedCornerShape(22.dp)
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

                // Soft breathing aura right behind the card
                val auraAlpha = (0.14f + bassPulse * 0.24f + lyricsReveal * 0.08f).coerceIn(0.10f, 0.44f)
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.96f)
                        .aspectRatio(1f)
                        .graphicsLayer {
                            translationX = swipeVisualOffset * 0.6f
                            scaleX = 1.03f + bassPulse * 0.04f
                            scaleY = 1.03f + bassPulse * 0.04f
                        }
                        .background(
                            Brush.radialGradient(
                                colors = listOf(
                                    lerp(MusifyAccent, themeAccent, 0.55f).copy(alpha = auraAlpha),
                                    MusifyMagenta.copy(alpha = auraAlpha * 0.35f),
                                    Color.Transparent
                                )
                            ),
                            shape = CircleShape
                        )
                )

                // Floating rounded centerpiece card (holds artwork + frosted lyrics morph inside)
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.90f)
                        .aspectRatio(1f)
                        .graphicsLayer {
                            translationX = swipeVisualOffset
                            scaleX = cardScale
                            scaleY = cardScale
                        }
                        .shadow(
                            elevation = 24.dp,
                            shape = cardShape,
                            ambientColor = lerp(MusifyAccent, themeAccent, 0.4f),
                            spotColor = MusifyAccent
                        )
                        .clip(cardShape)
                        .background(MusifySurface)
                        .border(
                            width = 1.dp,
                            brush = Brush.linearGradient(
                                colors = listOf(
                                    Color.White.copy(alpha = 0.20f),
                                    MusifyVioletGlow.copy(alpha = 0.26f),
                                    Color.White.copy(alpha = 0.08f)
                                )
                            ),
                            shape = cardShape
                        )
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
                    // Base artwork layer (blurs cleanly into the warm glass backdrop when lyrics reveal)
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
                            .fillMaxSize()
                            .blur(coverBlurRadius)
                            .alpha(1f - lyricsReveal * 0.28f)
                    )

                    // Warm artwork-tinted frosted veil & top/bottom depth vignette for crisp lyrics contrast
                    if (lyricsReveal > 0.01f) {
                        val glassTintTop = lerp(Color(0xFF140D22), themeAccent, 0.36f)
                        val glassTintMid = lerp(Color(0xFF120C1E), themeAccent, 0.52f)
                        val glassTintBot = lerp(Color(0xFF0C0814), themeAccent, 0.30f)
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .alpha(lyricsReveal)
                                .background(
                                    Brush.verticalGradient(
                                        colorStops = arrayOf(
                                            0.00f to glassTintTop.copy(alpha = 0.78f),
                                            0.32f to glassTintMid.copy(alpha = 0.62f),
                                            0.68f to glassTintMid.copy(alpha = 0.62f),
                                            1.00f to glassTintBot.copy(alpha = 0.84f)
                                        )
                                    )
                                )
                        )

                        // Synced scrolling lyrics contained cleanly inside the rounded card
                        CardSyncedLyricsLayer(
                            lyrics = lyricsData,
                            positionMs = shownMs,
                            totalDurationMs = totalMs,
                            isPlaying = isActivelyPlaying && !scrubbing,
                            revealProgress = lyricsReveal,
                            onSeekToLineMs = { targetMs -> vm.seekTo(targetMs) },
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 16.dp, vertical = 14.dp)
                                .zIndex(2f)
                        )

                        // Share 9:16 Lyric Card pill tucked cleanly at bottom-right
                        if (lyricsOnTop && lyricsData != null) {
                            Row(
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .zIndex(3f)
                                    .padding(10.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(Color.Black.copy(alpha = 0.56f))
                                    .border(1.dp, Color.White.copy(alpha = 0.20f), RoundedCornerShape(50))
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
                                    .padding(horizontal = 11.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.Share, contentDescription = "Share Lyric Card", tint = MusifyMintStatus, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("Share", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            // Track Title + Artist + Save Button
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        track.title,
                        color = Color.White,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        modifier = Modifier.basicMarquee()
                    )
                    Spacer(Modifier.height(3.dp))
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
                        Text(
                            track.artist,
                            color = Color.White.copy(alpha = 0.74f),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            Icons.Rounded.ChevronRight,
                            contentDescription = "Open Artist",
                            tint = Color.White.copy(alpha = 0.48f),
                            modifier = Modifier.size(16.dp)
                        )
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

            Spacer(Modifier.height(10.dp))

            // Sleek Gradient Seekbar with Non-Repeating Shimmer Flow
            AuroraGradientSeekBar(
                progress = progress,
                isPlaying = isActivelyPlaying,
                flowTimeSec = flowTimeSec,
                isScrubbing = scrubbing,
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
                    .height(28.dp)
            )

            // Timestamps + Center Active Sound/FX/Sleep Pill
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(formatTime(shownMs), color = Color.White.copy(alpha = 0.70f), fontSize = 11.sp, fontWeight = FontWeight.Medium)

                val pillLabel: String
                val pillTargetModal: NowPlayingModal
                when {
                    state.sleepTimerRemainingSec != null -> {
                        pillLabel = "Sleep ${formatTime(state.sleepTimerRemainingSec!! * 1000L)}"
                        pillTargetModal = NowPlayingModal.TIMER
                    }
                    state.sleepAfterCurrentTrack -> {
                        pillLabel = "Sleep at end"
                        pillTargetModal = NowPlayingModal.TIMER
                    }
                    audioFx.preset != AudioFxPreset.ORIGINAL -> {
                        pillLabel = "FX: ${audioFx.preset.label}"
                        pillTargetModal = NowPlayingModal.DAC_DSP
                    }
                    else -> {
                        pillLabel = "FX: ${prefs.spatialAudioMode.shortBadge}"
                        pillTargetModal = NowPlayingModal.DAC_DSP
                    }
                }
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color(0x66120D22))
                        .border(1.dp, MusifyMintStatus.copy(alpha = 0.28f), RoundedCornerShape(50))
                        .clickable { modal = pillTargetModal }
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Bolt,
                        contentDescription = null,
                        tint = MusifyMintStatus,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(Modifier.width(3.dp))
                    Text(
                        text = pillLabel,
                        color = MusifyMintStatus,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }

                Text(formatTime(totalMs), color = Color.White.copy(alpha = 0.70f), fontSize = 11.sp, fontWeight = FontWeight.Medium)
            }

            Spacer(Modifier.height(10.dp))

            // Primary Transport Row (Shuffle • Prev • Play/Pause • Next • Repeat)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { vm.toggleShuffle() }) {
                    Icon(
                        Icons.Rounded.Shuffle,
                        contentDescription = "Shuffle",
                        tint = if (state.shuffleEnabled) MusifyVioletGlow else Color.White.copy(alpha = 0.76f),
                        modifier = Modifier.size(24.dp)
                    )
                }
                IconButton(onClick = { vm.skipPrevious() }) {
                    Icon(
                        Icons.Rounded.SkipPrevious,
                        contentDescription = "Previous",
                        tint = Color.White,
                        modifier = Modifier.size(38.dp)
                    )
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(76.dp)
                ) {
                    // Subtle soft violet halo behind the Play/Pause button when active
                    if (isActivelyPlaying) {
                        Box(
                            modifier = Modifier
                                .size((68f + bassPulse * 10f).dp)
                                .background(
                                    Brush.radialGradient(
                                        listOf(
                                            MusifyVioletGlow.copy(alpha = (0.28f + bassPulse * 0.22f).coerceIn(0f, 0.50f)),
                                            Color.Transparent
                                        )
                                    ),
                                    shape = CircleShape
                                )
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(66.dp)
                            .clip(CircleShape)
                            .background(Color.White)
                            .clickable { vm.togglePlayPause() },
                        contentAlignment = Alignment.Center
                    ) {
                        if (state.isLoadingStream) {
                            CircularProgressIndicator(
                                color = Color.Black,
                                strokeWidth = 3.dp,
                                modifier = Modifier.size(26.dp)
                            )
                        } else {
                            Icon(
                                imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = "Play or pause",
                                tint = Color.Black,
                                modifier = Modifier.size(38.dp)
                            )
                        }
                    }
                }
                IconButton(onClick = { vm.skipNext() }) {
                    Icon(
                        Icons.Rounded.SkipNext,
                        contentDescription = "Next",
                        tint = Color.White,
                        modifier = Modifier.size(38.dp)
                    )
                }
                IconButton(onClick = { vm.cycleRepeatMode() }) {
                    val repeatActive = state.repeatMode != RepeatModeState.OFF
                    Icon(
                        imageVector = if (state.repeatMode == RepeatModeState.ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                        contentDescription = "Repeat: ${state.repeatMode.name}",
                        tint = if (repeatActive) MusifyVioletGlow else Color.White.copy(alpha = 0.76f),
                        modifier = Modifier.size(24.dp)
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            // Bottom Hardware / Sound Mode & Queue Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp),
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
                    Icon(
                        Icons.Rounded.SpeakerGroup,
                        contentDescription = "DAC & Output",
                        tint = if (dspOn) MusifyMintStatus else Color.White.copy(alpha = 0.78f),
                        modifier = Modifier.size(19.dp)
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = "$audioRoute • ${prefs.spatialAudioMode.shortBadge}",
                        color = if (dspOn) MusifyMintStatus else Color.White.copy(alpha = 0.78f),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { vm.toggleAiUpcomingMode() }) {
                        Icon(
                            imageVector = if (aiUpcomingMode) Icons.Rounded.GraphicEq else Icons.Rounded.LowPriority,
                            contentDescription = if (aiUpcomingMode) "AI Personalized Upcoming" else "Normal Upcoming",
                            tint = if (aiUpcomingMode) MusifyVioletGlow else Color.White.copy(alpha = 0.72f),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    IconButton(onClick = { modal = NowPlayingModal.QUEUE }) {
                        Icon(
                            Icons.AutoMirrored.Rounded.QueueMusic,
                            contentDescription = "Queue",
                            tint = Color.White.copy(alpha = 0.88f),
                            modifier = Modifier.size(23.dp)
                        )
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
                SheetActionRow(Icons.AutoMirrored.Rounded.PlaylistAdd, "Add to playlist", "Save into a personal playlist") { modal = NowPlayingModal.PLAYLIST_PICKER }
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

/**
 * Non-repeating Obsidian-Violet Silk Aurora Background.
 *
 * Uses quasi-periodic irrational angular frequencies (1, phi, sqrt(2), sqrt(3), pi/3, e/2)
 * driven by a continuous monotonic clock so the aurora ribbons and nebula clouds NEVER visibly
 * loop, snap, or repeat. Pre-allocates paths once for zero per-frame garbage collection.
 */
@Composable
private fun ObsidianAuroraCanvas(
    flowTimeSec: Double,
    themeAccent: Color,
    bassPulse: Float,
    energyPulse: Float,
    seedOffset: Float,
    modifier: Modifier = Modifier
) {
    val ribbonPaths = remember { Array(4) { Path() } }

    // Harmonize Musify's obsidian-violet palette gently with the song's artwork accent
    val primaryViolet = remember(themeAccent) { lerp(MusifyAccent, themeAccent, 0.24f) }
    val glowViolet = remember(themeAccent) { lerp(MusifyVioletGlow, themeAccent, 0.22f) }
    val silkMagenta = remember(themeAccent) { lerp(MusifyMagenta, themeAccent, 0.18f) }
    val deepNebula = remember(themeAccent) { lerp(MusifyVioletDeep, themeAccent, 0.20f) }

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 1f || h <= 1f) return@Canvas

        // Deep obsidian vertical base
        drawRect(
            brush = Brush.verticalGradient(
                colorStops = arrayOf(
                    0.00f to Color(0xFF0A0614),
                    0.42f to Color(0xFF07050F),
                    0.78f to Color(0xFF06040D),
                    1.00f to Color(0xFF040308)
                )
            )
        )

        val t = flowTimeSec
        val breath = 1f + bassPulse * 0.18f + energyPulse * 0.10f

        // 1. Three slow, non-repeating drifting nebula clouds (irrational frequency ratios)
        val orb1X = w * (0.18f + 0.24f * sin(t * 0.131 + seedOffset).toFloat() + 0.10f * cos(t * 0.212).toFloat())
        val orb1Y = h * (0.28f + 0.16f * cos(t * 0.185 + 1.1).toFloat() + 0.07f * sin(t * 0.089).toFloat())
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    primaryViolet.copy(alpha = (0.30f * breath).coerceAtMost(0.46f)),
                    deepNebula.copy(alpha = 0.14f),
                    Color.Transparent
                ),
                center = Offset(orb1X, orb1Y),
                radius = w * 0.92f
            ),
            radius = w * 0.92f,
            center = Offset(orb1X, orb1Y)
        )

        val orb2X = w * (0.86f + 0.20f * cos(t * 0.163 + 2.3 + seedOffset).toFloat() + 0.09f * sin(t * 0.271).toFloat())
        val orb2Y = h * (0.44f + 0.18f * sin(t * 0.141 + 0.7).toFloat() + 0.06f * cos(t * 0.229).toFloat())
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    silkMagenta.copy(alpha = (0.24f * breath).coerceAtMost(0.38f)),
                    primaryViolet.copy(alpha = 0.11f),
                    Color.Transparent
                ),
                center = Offset(orb2X, orb2Y),
                radius = w * 0.86f
            ),
            radius = w * 0.86f,
            center = Offset(orb2X, orb2Y)
        )

        val orb3X = w * (0.48f + 0.28f * sin(t * 0.107 + 4.1).toFloat() + 0.11f * cos(t * 0.173 + seedOffset).toFloat())
        val orb3Y = h * (0.12f + 0.10f * sin(t * 0.197 + 1.7).toFloat())
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    glowViolet.copy(alpha = (0.20f * breath).coerceAtMost(0.32f)),
                    Color.Transparent
                ),
                center = Offset(orb3X, orb3Y),
                radius = w * 0.75f
            ),
            radius = w * 0.75f,
            center = Offset(orb3X, orb3Y)
        )

        // 2. Four flowing diagonal violet/magenta silk aurora ribbons (non-repeating quasi-periodic curves)
        val ribbonConfigs = arrayOf(
            // baseYFrac, slopeFrac, freqA, freqB, ampFrac, thickFrac, alphaBase
            floatArrayOf(0.24f, 0.26f, 0.191f, 0.309f, 0.095f, 0.15f, 0.26f),
            floatArrayOf(0.46f, -0.22f, 0.149f, 0.241f, 0.110f, 0.18f, 0.24f),
            floatArrayOf(0.34f, 0.30f, 0.223f, 0.361f, 0.080f, 0.11f, 0.22f),
            floatArrayOf(0.58f, -0.18f, 0.173f, 0.279f, 0.090f, 0.14f, 0.18f)
        )
        val ribbonColors = arrayOf(primaryViolet, silkMagenta, glowViolet, deepNebula)

        val segments = 24
        for (r in 0 until 4) {
            val cfg = ribbonConfigs[r]
            val p = ribbonPaths[r]
            p.rewind()

            val baseY = h * cfg[0]
            val slope = h * cfg[1]
            val fA = cfg[2].toDouble()
            val fB = cfg[3].toDouble()
            val amp = h * cfg[4] * (0.88f + bassPulse * 0.24f)
            val halfThick = h * cfg[5] * (0.85f + energyPulse * 0.25f)
            val phase = seedOffset * (1.0 + r * 0.37) + r * 1.91

            // Upper ribbon contour (left -> right)
            for (i in 0..segments) {
                val u = i.toFloat() / segments.toFloat()
                val x = -w * 0.12f + w * 1.24f * u
                val wave = sin(u * 4.2 + t * fA + phase).toFloat() * 0.62f +
                    cos(u * 7.1 - t * fB + phase * 1.3).toFloat() * 0.38f
                val driftY = sin(t * (fA * 0.618) + r * 2.1).toFloat() * h * 0.055f
                val yCenter = baseY + (u - 0.5f) * slope + wave * amp + driftY
                val localThick = halfThick * (0.45f + 0.55f * sin(u * 3.14159f).coerceAtLeast(0f)) *
                    (0.82f + 0.18f * cos(u * 5.3 + t * fB).toFloat())
                val yTop = yCenter - localThick
                if (i == 0) p.moveTo(x, yTop) else p.lineTo(x, yTop)
            }
            // Lower ribbon contour (right -> left)
            for (i in segments downTo 0) {
                val u = i.toFloat() / segments.toFloat()
                val x = -w * 0.12f + w * 1.24f * u
                val wave = sin(u * 4.2 + t * fA + phase).toFloat() * 0.62f +
                    cos(u * 7.1 - t * fB + phase * 1.3).toFloat() * 0.38f
                val driftY = sin(t * (fA * 0.618) + r * 2.1).toFloat() * h * 0.055f
                val yCenter = baseY + (u - 0.5f) * slope + wave * amp + driftY
                val localThick = halfThick * (0.45f + 0.55f * sin(u * 3.14159f).coerceAtLeast(0f)) *
                    (0.82f + 0.18f * sin(u * 4.7 - t * fA).toFloat())
                p.lineTo(x, yCenter + localThick)
            }
            p.close()

            val alpha = (cfg[6] * breath).coerceIn(0.08f, 0.38f)
            val c = ribbonColors[r]
            drawPath(
                path = p,
                brush = Brush.horizontalGradient(
                    colorStops = arrayOf(
                        0.00f to Color.Transparent,
                        0.18f to c.copy(alpha = alpha),
                        0.50f to glowViolet.copy(alpha = alpha * 0.72f),
                        0.82f to c.copy(alpha = alpha),
                        1.00f to Color.Transparent
                    )
                )
            )
            // Fine luminous silk edge highlight along the center-edge of the ribbon
            if (r < 2) {
                drawPath(
                    path = p,
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            Color.Transparent,
                            glowViolet.copy(alpha = (alpha * 0.65f).coerceAtMost(0.24f)),
                            silkMagenta.copy(alpha = (alpha * 0.55f).coerceAtMost(0.22f)),
                            Color.Transparent
                        )
                    ),
                    style = Stroke(width = 1.6.dp.toPx())
                )
            }
        }

        // Subtle bottom obsidian grounding scrim so controls & text stay ultra-legible
        drawRect(
            brush = Brush.verticalGradient(
                colorStops = arrayOf(
                    0.00f to Color.Black.copy(alpha = 0.22f),
                    0.22f to Color.Transparent,
                    0.62f to Color.Black.copy(alpha = 0.18f),
                    0.85f to Color(0xFF06040C).copy(alpha = 0.78f),
                    1.00f to Color(0xFF05030A).copy(alpha = 0.94f)
                )
            )
        )
    }
}

/**
 * Sleek, Precision Obsidian-Violet Gradient Seekbar with subtle non-repeating shimmer glint.
 */
@Composable
private fun AuroraGradientSeekBar(
    progress: Float,
    isPlaying: Boolean,
    flowTimeSec: Double,
    isScrubbing: Boolean,
    onScrub: (Float) -> Unit,
    onScrubFinished: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val thumbScale by animateFloatAsState(
        targetValue = if (isScrubbing) 1.28f else 1.0f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 500f),
        label = "seekThumbScale"
    )
    var lastDragFraction by remember { mutableFloatStateOf(progress) }
    val latestOnScrub by rememberUpdatedState(onScrub)
    val latestOnFinished by rememberUpdatedState(onScrubFinished)

    Canvas(
        modifier = modifier
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val pad = 8.dp.toPx()
                    val usable = (size.width - pad * 2f).coerceAtLeast(1f)
                    val frac = ((offset.x - pad) / usable).coerceIn(0f, 1f)
                    latestOnFinished(frac)
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        val pad = 8.dp.toPx()
                        val usable = (size.width - pad * 2f).coerceAtLeast(1f)
                        val frac = ((offset.x - pad) / usable).coerceIn(0f, 1f)
                        lastDragFraction = frac
                        latestOnScrub(frac)
                    },
                    onDragEnd = { latestOnFinished(lastDragFraction) },
                    onDragCancel = { latestOnFinished(lastDragFraction) },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val pad = 8.dp.toPx()
                        val usable = (size.width - pad * 2f).coerceAtLeast(1f)
                        val frac = ((change.position.x - pad) / usable).coerceIn(0f, 1f)
                        lastDragFraction = frac
                        latestOnScrub(frac)
                    }
                )
            }
    ) {
        val pad = 8.dp.toPx()
        val trackStart = pad
        val trackEnd = (size.width - pad).coerceAtLeast(trackStart + 1f)
        val trackWidth = trackEnd - trackStart
        val centerY = size.height / 2f
        val clampedProgress = progress.coerceIn(0f, 1f)
        val thumbX = trackStart + trackWidth * clampedProgress
        val strokePx = 3.6.dp.toPx()

        // Inactive track
        drawLine(
            color = Color.White.copy(alpha = 0.20f),
            start = Offset(trackStart, centerY),
            end = Offset(trackEnd, centerY),
            strokeWidth = strokePx,
            cap = StrokeCap.Round
        )

        // Active gradient track (Neon Violet -> Magenta -> Electric Glow)
        if (thumbX - trackStart > 1.5f) {
            drawLine(
                brush = Brush.horizontalGradient(
                    colors = listOf(MusifyAccent, MusifyVioletGlow, MusifyMagenta),
                    startX = trackStart,
                    endX = thumbX
                ),
                start = Offset(trackStart, centerY),
                end = Offset(thumbX, centerY),
                strokeWidth = strokePx,
                cap = StrokeCap.Round
            )

            // Subtle organic non-repeating light glint drifting along the played track
            if (isPlaying) {
                val glintFrac = (0.5f + 0.42f * sin(flowTimeSec * 0.47).toFloat() * cos(flowTimeSec * 0.29).toFloat()).coerceIn(0.06f, 0.94f)
                val glintX = trackStart + (thumbX - trackStart) * glintFrac
                val glintRadius = 18.dp.toPx()
                drawLine(
                    brush = Brush.horizontalGradient(
                        colors = listOf(Color.Transparent, Color.White.copy(alpha = 0.55f), Color.Transparent),
                        startX = (glintX - glintRadius).coerceAtLeast(trackStart),
                        endX = (glintX + glintRadius).coerceAtMost(thumbX)
                    ),
                    start = Offset((glintX - glintRadius).coerceAtLeast(trackStart), centerY),
                    end = Offset((glintX + glintRadius).coerceAtMost(thumbX), centerY),
                    strokeWidth = strokePx,
                    cap = StrokeCap.Round
                )
            }
        }

        // Crisp glowing thumb matching Musify obsidian-violet mockup
        val thumbRadius = 6.5.dp.toPx() * thumbScale
        drawCircle(
            color = MusifyVioletGlow.copy(alpha = if (isScrubbing) 0.46f else 0.30f),
            radius = thumbRadius + 4.5.dp.toPx(),
            center = Offset(thumbX, centerY)
        )
        drawCircle(
            color = MusifyAccent,
            radius = thumbRadius,
            center = Offset(thumbX, centerY)
        )
        drawCircle(
            color = Color.White,
            radius = thumbRadius,
            center = Offset(thumbX, centerY),
            style = Stroke(width = 2.2.dp.toPx())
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

/**
 * Synced Lyrics Layer contained cleanly inside the frosted artwork card.
 * Active line centers in crisp bold white while outer lines softly fade into the glass edges.
 */
@Composable
private fun CardSyncedLyricsLayer(
    lyrics: LyricsData?,
    positionMs: Long,
    totalDurationMs: Long,
    isPlaying: Boolean,
    revealProgress: Float,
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

    if (lines.isEmpty()) {
        Box(modifier = modifier.alpha(revealProgress), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    Icons.Rounded.MusicNote,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.55f),
                    modifier = Modifier.size(30.dp)
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Lyrics unavailable for this track",
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "Tap anywhere on the card to return to cover art",
                    color = Color.White.copy(alpha = 0.45f),
                    fontSize = 11.sp,
                    textAlign = TextAlign.Center
                )
            }
        }
        return
    }

    var anchorPosMs by remember(lyrics) { mutableLongStateOf(positionMs) }
    var anchorNanos by remember(lyrics) { mutableLongStateOf(System.nanoTime()) }
    var displayIndex by remember(lyrics) {
        mutableFloatStateOf(computeTargetLyricIndex(synced, lines.size, positionMs, totalDurationMs))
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

    BoxWithConstraints(
        modifier = modifier.alpha(revealProgress),
        contentAlignment = Alignment.Center
    ) {
        val cardHeightDp = maxHeight.value.coerceAtLeast(1f)
        val lineStepDp = (cardHeightDp / 5.0f).coerceIn(48f, 68f)
        val centerIdx = displayIndex.toInt()
        val startIdx = (centerIdx - 3).coerceAtLeast(0)
        val endIdx = (centerIdx + 3).coerceAtMost(lines.lastIndex)

        for (i in startIdx..endIdx) {
            val delta = i.toFloat() - displayIndex
            val yOffsetDp = delta * lineStepDp
            val distNorm = (abs(delta) / 2.6f).coerceIn(0f, 1f)
            val edgeFade = (1f - distNorm * distNorm).coerceIn(0f, 1f)
            val focus = (1f - abs(delta)).coerceIn(0f, 1f)

            val alphaVal = ((0.38f + 0.62f * focus) * edgeFade).coerceIn(0f, 1f)
            if (alphaVal > 0.02f) {
                val fontSizeSp = 14.5f + 4.0f * focus
                val seekTimeMs = synced.getOrNull(i)?.timeMs
                Text(
                    text = lines[i],
                    color = Color.White.copy(alpha = alphaVal),
                    fontSize = fontSizeSp.sp,
                    fontWeight = if (focus > 0.48f) FontWeight.ExtraBold else FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    lineHeight = (fontSizeSp + 6f).sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .offset(y = yOffsetDp.dp)
                        .then(
                            if (revealProgress > 0.7f && seekTimeMs != null) {
                                Modifier.clickable { onSeekToLineMs(seekTimeMs) }
                            } else Modifier
                        )
                        .padding(horizontal = 6.dp)
                )
            }
        }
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
                    val score = sat * 2.1f + (1f - abs(value - 0.68f))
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
                            Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, contentDescription = "Save Queue", tint = Color.White.copy(0.85f), modifier = Modifier.size(20.dp))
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
