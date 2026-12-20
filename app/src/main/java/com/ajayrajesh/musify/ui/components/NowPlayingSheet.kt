package com.ajayrajesh.musify.ui.components

import android.graphics.Bitmap
import android.graphics.Paint as AndroidPaint
import android.graphics.RuntimeShader
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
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
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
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
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.tanh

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
    val crossfadeState = state.crossfade
    val crossfadeOutgoing = crossfadeState.outgoingSong
    val isCrossfading = crossfadeState.isActive &&
        crossfadeOutgoing != null &&
        crossfadeOutgoing.id != track.id

    var outgoingExtractedColor by remember { mutableStateOf(MusifyAccent) }
    LaunchedEffect(crossfadeOutgoing?.id, crossfadeOutgoing?.thumbnailUrl) {
        val outUrl = crossfadeOutgoing?.thumbnailUrl.orEmpty()
        if (outUrl.isNotBlank()) {
            extractArtworkThemeColor(ctx, outUrl)?.let { outgoingExtractedColor = it }
        }
    }

    // 60 FPS smooth interpolation of ViewModel's 60ms audio fade steps (never looks stepped!)
    val smoothCrossfadeProgress by animateFloatAsState(
        targetValue = if (isCrossfading) crossfadeState.progress.coerceIn(0f, 1f) else 1f,
        animationSpec = tween(
            durationMillis = if (isCrossfading) 130 else 280,
            easing = LinearEasing
        ),
        label = "crossfadeVisualProgress"
    )
    // Equal-power visual curves matching CrossfadeTailPlayer (cos) & MusifyViewModel (sin)
    val crossfadeMidGlow = if (isCrossfading) {
        sin(smoothCrossfadeProgress.toDouble() * PI).toFloat().coerceIn(0f, 1f)
    } else 0f

    val rawThemeAccent by animateColorAsState(
        targetValue = extractedColor,
        animationSpec = tween(durationMillis = 800, easing = FastOutSlowInEasing),
        label = "songThemeAccent"
    )
    val themeAccent = if (isCrossfading) {
        lerp(outgoingExtractedColor, rawThemeAccent, smoothCrossfadeProgress)
    } else {
        rawThemeAccent
    }

    // Continuous, monotonic, non-repeating organic flow clock + smooth audio-reactive envelope.
    // Never resets or loops abruptly: when paused, flow glides gently down to a calm 0.18x drift.
    val trackSeed = remember(track.id) {
        val h = track.id.hashCode()
        ((h and 0x7FFF) / 32768f) * 60f
    }
    // State objects read ONLY inside GPU draw / graphicsLayer lambdas -> 0 recompositions/sec, butter-smooth 60 FPS!
    val flowTimeState = remember { mutableDoubleStateOf(trackSeed.toDouble()) }
    val bassPulseState = remember { mutableFloatStateOf(0f) }
    val energyPulseState = remember { mutableFloatStateOf(0f) }
    val isActivelyPlaying = state.isPlaying && !state.isLoadingStream
    val playingRef = rememberUpdatedState(isActivelyPlaying)

    LaunchedEffect(Unit) {
        var lastNanos = 0L
        var currentSpeed = 0.55f
        while (true) {
            withFrameNanos { frameNanos ->
                val dt = if (lastNanos == 0L) {
                    0.016f
                } else {
                    ((frameNanos - lastNanos) / 1_000_000_000.0).toFloat().coerceIn(0.001f, 0.05f)
                }
                lastNanos = frameNanos

                val playing = playingRef.value
                val targetBass = if (playing) MusifyAudioEnhancer.processor.liveBassPulse else 0f
                val targetEnergy = if (playing) MusifyAudioEnhancer.processor.liveEnergy else 0f
                val b = bassPulseState.floatValue + (targetBass - bassPulseState.floatValue) * (dt * 7.5f).coerceIn(0.05f, 0.35f)
                val e = energyPulseState.floatValue + (targetEnergy - energyPulseState.floatValue) * (dt * 5.0f).coerceIn(0.04f, 0.25f)
                bassPulseState.floatValue = b
                energyPulseState.floatValue = e

                // Visibly smooth organic drift even while paused (0.48x), lively & expressive while playing (1.15x..1.75x)
                val targetSpeed = if (playing) 0.92f + e * 0.50f else 0.40f
                currentSpeed += (targetSpeed - currentSpeed) * (dt * 3.2f).coerceIn(0.02f, 0.22f)
                flowTimeState.doubleValue += (dt * currentSpeed).toDouble()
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
    val baseCardScale by animateFloatAsState(
        targetValue = if (lyricsOnTop || isActivelyPlaying) 1.0f else 0.968f,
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
            .pointerInput(Unit) {
                // Consume all unconsumed touches/drags on the Now Playing backdrop so taps
                // on the animated background never fall through to Home/Library underneath.
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        event.changes.forEach { change ->
                            if (!change.isConsumed) change.consume()
                        }
                    }
                }
            }
    ) {
        // Full-bleed 60 FPS draw-phase smooth non-repeating obsidian-violet liquid glow
        ObsidianAuroraCanvas(
            flowTimeProvider = { flowTimeState.doubleValue },
            themeAccent = themeAccent,
            bassProvider = { (bassPulseState.floatValue + crossfadeMidGlow * 0.35f).coerceAtMost(1f) },
            energyProvider = { (energyPulseState.floatValue + crossfadeMidGlow * 0.45f).coerceAtMost(1f) },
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

                // Soft breathing aura right behind the card (draw-phase animated — zero recomposition)
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.98f)
                        .aspectRatio(1f)
                        .graphicsLayer {
                            val bp = bassPulseState.floatValue
                            translationX = swipeVisualOffset * 0.6f
                            scaleX = 1.03f + bp * 0.055f
                            scaleY = 1.03f + bp * 0.055f
                            alpha = (0.52f + bp * 0.40f + lyricsReveal * 0.14f).coerceIn(0.40f, 1.0f)
                        }
                        .background(
                            Brush.radialGradient(
                                colors = listOf(
                                    lerp(MusifyAccent, themeAccent, 0.52f).copy(alpha = 0.42f),
                                    MusifyMagenta.copy(alpha = 0.16f),
                                    Color.Transparent
                                )
                            ),
                            shape = CircleShape
                        )
                )

                // Outgoing Cover Card during live audio crossfade (glides left & dissolves on cosine curve)
                if (isCrossfading && crossfadeOutgoing != null && !lyricsOnTop) {
                    val outP = smoothCrossfadeProgress.coerceIn(0f, 1f)
                    val outAlpha = cos(outP.toDouble() * PI / 2.0).toFloat().coerceIn(0f, 1f)
                    val outBlurDp = (outP * 9f).dp
                    val outReq = remember(crossfadeOutgoing.id, crossfadeOutgoing.thumbnailUrl) {
                        ImageRequest.Builder(ctx)
                            .data(crossfadeOutgoing.highResThumbnailUrl)
                            .size(Size.ORIGINAL)
                            .precision(Precision.EXACT)
                            .allowHardware(true)
                            .build()
                    }
                    if (outAlpha > 0.02f) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.90f)
                                .aspectRatio(1f)
                                .graphicsLayer {
                                    val shiftPx = 42.dp.toPx()
                                    translationX = -shiftPx * outP
                                    val s = 1.0f - 0.14f * outP
                                    scaleX = s
                                    scaleY = s
                                    rotationZ = -3.8f * outP
                                    alpha = outAlpha
                                }
                                .clip(cardShape)
                                .background(MusifySurface)
                                .border(1.dp, Color.White.copy(alpha = 0.14f * outAlpha), cardShape)
                        ) {
                            AsyncImage(
                                model = outReq,
                                contentDescription = crossfadeOutgoing.title,
                                contentScale = ContentScale.Crop,
                                filterQuality = FilterQuality.High,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .blur(outBlurDp)
                            )
                        }
                    }
                }

                // Soft luminous overlap halo blooming right at the 50/50 crossfade midpoint
                if (crossfadeMidGlow > 0.02f && !lyricsOnTop) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.96f)
                            .aspectRatio(1f)
                            .graphicsLayer {
                                val s = 0.94f + crossfadeMidGlow * 0.14f
                                scaleX = s
                                scaleY = s
                                alpha = crossfadeMidGlow * 0.72f
                            }
                            .background(
                                Brush.radialGradient(
                                    colors = listOf(
                                        MusifyVioletGlow.copy(alpha = 0.42f),
                                        MusifyMintStatus.copy(alpha = 0.18f),
                                        Color.Transparent
                                    )
                                ),
                                shape = CircleShape
                            )
                    )
                }

                // Floating rounded centerpiece card (holds incoming artwork + frosted lyrics morph inside)
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.90f)
                        .aspectRatio(1f)
                        .graphicsLayer {
                            val inP = if (isCrossfading && !lyricsOnTop) smoothCrossfadeProgress.coerceIn(0f, 1f) else 1f
                            val inAlpha = if (isCrossfading && !lyricsOnTop) {
                                sin(inP.toDouble() * PI / 2.0).toFloat().coerceIn(0.06f, 1f)
                            } else 1f
                            val crossfadeScale = if (isCrossfading && !lyricsOnTop) {
                                0.87f + 0.13f * inP
                            } else 1f
                            val liveScale = (if (lyricsOnTop) {
                                baseCardScale
                            } else {
                                baseCardScale + (bassPulseState.floatValue * 0.014f).coerceAtMost(0.018f)
                            }) * crossfadeScale
                            val incomingSlidePx = if (isCrossfading && !lyricsOnTop) {
                                42.dp.toPx() * (1f - inP)
                            } else 0f
                            translationX = swipeVisualOffset + incomingSlidePx
                            scaleX = liveScale
                            scaleY = liveScale
                            rotationZ = if (isCrossfading && !lyricsOnTop) 3.8f * (1f - inP) else 0f
                            alpha = inAlpha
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
                            .blur(if (isCrossfading && !lyricsOnTop) ((1f - smoothCrossfadeProgress).coerceIn(0f, 1f) * 6f).dp else coverBlurRadius)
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
                Box(modifier = Modifier.weight(1f)) {
                    // Outgoing title/artist softly gliding up & dissolving out during crossfade
                    if (isCrossfading && crossfadeOutgoing != null) {
                        val outTextAlpha = (1f - smoothCrossfadeProgress * 1.4f).coerceIn(0f, 1f)
                        if (outTextAlpha > 0.02f) {
                            Column(
                                modifier = Modifier.graphicsLayer {
                                    alpha = outTextAlpha
                                    translationY = -12.dp.toPx() * smoothCrossfadeProgress
                                }
                            ) {
                                Text(
                                    crossfadeOutgoing.title,
                                    color = Color.White,
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    crossfadeOutgoing.artist,
                                    color = Color.White.copy(alpha = 0.70f),
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    // Incoming / active title & artist gliding smoothly into place
                    val inTextAlpha = if (isCrossfading) {
                        ((smoothCrossfadeProgress - 0.18f) / 0.82f).coerceIn(0f, 1f)
                    } else 1f
                    Column(
                        modifier = Modifier.graphicsLayer {
                            alpha = inTextAlpha
                            translationY = if (isCrossfading) 12.dp.toPx() * (1f - inTextAlpha) else 0f
                        }
                    ) {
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

            // Playing Wave Seekbar with Smooth Non-Repeating 4-Layer Wave Flow + Gradient Track
            AuroraGradientSeekBar(
                progress = progress,
                isPlaying = isActivelyPlaying,
                accentColor = lerp(MusifyAccent, themeAccent, 0.42f),
                flowTimeProvider = { flowTimeState.doubleValue },
                bassProvider = { bassPulseState.floatValue },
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
                    .height(46.dp)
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

                if (isCrossfading) {
                    val pct = (smoothCrossfadeProgress * 100f).toInt().coerceIn(0, 100)
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(
                                Brush.horizontalGradient(
                                    listOf(
                                        MusifyAccent.copy(alpha = 0.34f),
                                        MusifyMintStatus.copy(alpha = 0.22f)
                                    )
                                )
                            )
                            .border(
                                width = 1.dp,
                                brush = Brush.horizontalGradient(
                                    listOf(
                                        MusifyVioletGlow.copy(alpha = 0.65f),
                                        MusifyMintStatus.copy(alpha = 0.55f)
                                    )
                                ),
                                shape = RoundedCornerShape(50)
                            )
                            .padding(horizontal = 11.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CrossfadeCurveMiniIndicator(
                            progress = smoothCrossfadeProgress,
                            modifier = Modifier.size(width = 22.dp, height = 11.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Crossfading • $pct%",
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }
                } else {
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
                    // Subtle soft violet halo behind the Play/Pause button (draw-phase animated)
                    if (isActivelyPlaying) {
                        Box(
                            modifier = Modifier
                                .size(74.dp)
                                .graphicsLayer {
                                    val bp = bassPulseState.floatValue
                                    val s = 0.94f + bp * 0.16f
                                    scaleX = s
                                    scaleY = s
                                    alpha = (0.62f + bp * 0.38f).coerceIn(0.50f, 1.0f)
                                }
                                .background(
                                    Brush.radialGradient(
                                        listOf(
                                            MusifyVioletGlow.copy(alpha = 0.45f),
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

private const val MUSIFY_LIQUID_AURORA_AGSL = """
uniform float2 iResolution;
uniform float iTime;
uniform float iBass;
uniform float iSeed;
uniform float3 iColorA;
uniform float3 iColorB;
uniform float3 iColorC;
uniform float3 iColorArt;

half4 main(float2 fragCoord) {
    float2 uv = fragCoord / max(iResolution, float2(1.0, 1.0));
    float aspect = iResolution.x / max(iResolution.y, 1.0);
    float2 p = float2((uv.x - 0.5) * aspect, uv.y - 0.40);

    // Smooth domain-warped liquid currents using mutually irrational frequencies (never repeats)
    float qx = sin(p.y * 2.6 + iTime * 0.62 + iSeed) * 0.42
             + cos(p.x * 2.1 - iTime * 0.47 + iSeed * 0.7) * 0.34;
    float qy = cos(p.x * 2.4 + iTime * 0.53 + iSeed * 1.3) * 0.42
             + sin(p.y * 2.9 + iTime * 0.39) * 0.32;

    float rx = sin((p.x + qx) * 3.1 - iTime * 0.71 + 1.4) * 0.50
             + cos((p.y + qy) * 2.7 + iTime * 0.43) * 0.50;
    float ry = cos((p.y + qy) * 3.3 + iTime * 0.59 + 2.6) * 0.50
             + sin((p.x - qx) * 2.5 - iTime * 0.37) * 0.50;

    float f1 = 0.5 + 0.5 * sin((p.x + rx * 0.75) * 2.8 + (p.y + ry * 0.75) * 2.2 + iTime * 0.68);
    float f2 = 0.5 + 0.5 * cos((p.x - ry * 0.80) * 3.2 - (p.y + rx * 0.70) * 2.6 - iTime * 0.54 + iSeed);
    float f3 = 0.5 + 0.5 * sin((p.x * 1.8 - p.y * 2.4) + (rx + ry) * 1.15 + iTime * 0.41);

    // Sculpt luminous peaks separated by rich dark obsidian valleys (zero hard lines or steps)
    float w1 = pow(clamp(f1, 0.0001, 1.0), 2.1);
    float w2 = pow(clamp(f2, 0.0001, 1.0), 2.4);
    float w3 = pow(clamp(f3, 0.0001, 1.0), 2.7);

    float3 base = float3(0.024, 0.015, 0.048);
    float3 accentBlend = mix(iColorC, iColorArt, 0.36);
    float boost = 1.0 + iBass * 0.28;

    float3 rgb = base
               + iColorA * (w1 * 0.56 * boost)
               + iColorB * (w2 * 0.38 * boost)
               + accentBlend * (w3 * 0.36 * boost);

    // Smooth vertical obsidian grounding at bottom so title, seekbar & controls stay razor-sharp
    float bottomFade = smoothstep(0.90, 0.54, uv.y);
    rgb = mix(base, rgb, bottomFade);

    // Subtle top status-bar vignette
    float topSoft = smoothstep(0.0, 0.14, uv.y);
    rgb *= (0.78 + 0.22 * topSoft);

    return half4(half3(clamp(rgb, 0.0, 1.0)), 1.0);
}
"""

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class LiquidAuroraGpuRenderer {
    val shader: RuntimeShader? = runCatching { RuntimeShader(MUSIFY_LIQUID_AURORA_AGSL) }.getOrNull()
    val paint: AndroidPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG)

    fun draw(
        nativeCanvas: android.graphics.Canvas,
        w: Float,
        h: Float,
        t: Float,
        bass: Float,
        seed: Float,
        colA: Color,
        colB: Color,
        colC: Color,
        colArt: Color
    ): Boolean {
        val sh = shader ?: return false
        sh.setFloatUniform("iResolution", w, h)
        sh.setFloatUniform("iTime", t)
        sh.setFloatUniform("iBass", bass)
        sh.setFloatUniform("iSeed", seed)
        sh.setFloatUniform("iColorA", colA.red, colA.green, colA.blue)
        sh.setFloatUniform("iColorB", colB.red, colB.green, colB.blue)
        sh.setFloatUniform("iColorC", colC.red, colC.green, colC.blue)
        sh.setFloatUniform("iColorArt", colArt.red, colArt.green, colArt.blue)
        paint.shader = sh
        nativeCanvas.drawRect(0f, 0f, w, h, paint)
        return true
    }
}

/**
 * True 60 FPS Non-Repeating Obsidian-Violet Liquid Motion Background.
 *
 * - Android 13+ (API 33+): Real GPU AGSL domain-warped fluid shader (`LiquidAuroraGpuRenderer`)
 *   producing silky, continuous, borderless liquid currents with zero hard separation lines.
 * - Android 8-12 fallback: High-contrast sculpted radial plasma orbs gliding across deep obsidian.
 * - Both paths add 14 ultra-soft drifting bokeh stardust motes for unmistakable smooth motion.
 */
@Composable
private fun ObsidianAuroraCanvas(
    flowTimeProvider: () -> Double,
    themeAccent: Color,
    bassProvider: () -> Float,
    energyProvider: () -> Float,
    seedOffset: Float,
    modifier: Modifier = Modifier
) {
    val gpuRenderer = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) LiquidAuroraGpuRenderer() else null
    }

    val colElectric = remember(themeAccent) { lerp(MusifyAccent, themeAccent, 0.18f) }
    val colMagenta = remember(themeAccent) { lerp(MusifyMagenta, themeAccent, 0.14f) }
    val colRoyal = remember { Color(0xFF4F38F5) }
    val colArtGlow = remember(themeAccent) { lerp(themeAccent, MusifyVioletGlow, 0.25f) }

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 1f || h <= 1f) return@Canvas

        val t = flowTimeProvider()
        val bass = bassProvider()
        val energy = energyProvider()

        var renderedGpu = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && gpuRenderer != null) {
            drawIntoCanvas { canvas ->
                renderedGpu = gpuRenderer.draw(
                    nativeCanvas = canvas.nativeCanvas,
                    w = w,
                    h = h,
                    t = t.toFloat(),
                    bass = bass,
                    seed = seedOffset,
                    colA = colElectric,
                    colB = colMagenta,
                    colC = colRoyal,
                    colArt = colArtGlow
                )
            }
        }

        if (!renderedGpu) {
            // High-contrast API 26-32 fallback: compact sculpted pools with real dark obsidian valleys
            drawRect(
                brush = Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.00f to Color(0xFF070410),
                        0.55f to Color(0xFF05030B),
                        1.00f to Color(0xFF030207)
                    )
                )
            )
            val breath = 1f + bass * 0.24f + energy * 0.12f
            fun drawOrb(cx: Float, cy: Float, rad: Float, c: Color, peak: Float) {
                val a = peak.coerceIn(0f, 0.72f)
                drawCircle(
                    brush = Brush.radialGradient(
                        colorStops = arrayOf(
                            0.00f to c.copy(alpha = a),
                            0.35f to c.copy(alpha = a * 0.55f),
                            0.72f to c.copy(alpha = a * 0.14f),
                            1.00f to Color.Transparent
                        ),
                        center = Offset(cx, cy),
                        radius = rad
                    ),
                    radius = rad,
                    center = Offset(cx, cy)
                )
            }
            drawOrb(
                cx = w * (0.50f + 0.46f * sin(t * 0.53 + seedOffset).toFloat()),
                cy = h * (0.18f + 0.14f * cos(t * 0.67 + 1.1).toFloat()),
                rad = w * 0.44f,
                c = colElectric,
                peak = 0.62f * breath
            )
            drawOrb(
                cx = w * (0.50f + 0.44f * cos(t * 0.61 + 2.4 + seedOffset).toFloat()),
                cy = h * (0.40f + 0.18f * sin(t * 0.49 + 0.5).toFloat()),
                rad = w * 0.42f,
                c = colMagenta,
                peak = 0.52f * breath
            )
            drawOrb(
                cx = w * (0.50f + 0.40f * sin(t * 0.43 + 4.1).toFloat()),
                cy = h * (0.54f + 0.12f * cos(t * 0.57 + seedOffset).toFloat()),
                rad = w * 0.38f,
                c = colRoyal,
                peak = 0.46f * breath
            )
            drawOrb(
                cx = w * (0.50f + 0.36f * cos(t * 0.37 + 0.8).toFloat()),
                cy = h * (0.28f + 0.16f * sin(t * 0.71 + 2.9).toFloat()),
                rad = w * 0.36f,
                c = colArtGlow,
                peak = 0.42f * breath
            )
            drawRect(
                brush = Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.00f to Color.Transparent,
                        0.58f to Color.Transparent,
                        0.84f to Color(0xFF05030B).copy(alpha = 0.82f),
                        1.00f to Color(0xFF030207).copy(alpha = 0.96f)
                    )
                )
            )
        }

        // 14 ultra-soft luminous bokeh motes drifting smoothly upward on non-repeating currents
        val moteCount = 14
        for (i in 0 until moteCount) {
            val fi = i.toFloat()
            val speedY = 0.045 + (i % 5) * 0.013
            val rawY = 1.08 - ((t * speedY + (fi * 0.173) + seedOffset * 0.07) % 1.16)
            val yFrac = rawY.toFloat()
            if (yFrac < -0.04f || yFrac > 0.86f) continue

            val baseX = ((fi * 0.618034f) % 1f) * 0.90f + 0.05f
            val swayX = sin(t * (0.42 + (i % 4) * 0.17) + fi * 2.3 + seedOffset).toFloat() * 0.09f
            val cx = w * (baseX + swayX).coerceIn(0.02f, 0.98f)
            val cy = h * yFrac

            // Smooth fade-in at bottom and fade-out near top
            val fadeTop = (yFrac / 0.16f).coerceIn(0f, 1f)
            val fadeBot = ((0.84f - yFrac) / 0.22f).coerceIn(0f, 1f)
            val twinkle = 0.55f + 0.45f * sin(t * (0.9 + (i % 3) * 0.41) + fi * 1.9).toFloat()
            val moteAlpha = (0.34f * fadeTop * fadeBot * twinkle * (1f + bass * 0.35f)).coerceIn(0f, 0.52f)
            if (moteAlpha < 0.02f) continue

            val moteRad = (4.5f + (i % 4) * 2.8f).dp.toPx() * (1f + bass * 0.12f)
            val moteColor = when (i % 3) {
                0 -> Color.White
                1 -> MusifyVioletGlow
                else -> colArtGlow
            }
            drawCircle(
                brush = Brush.radialGradient(
                    colorStops = arrayOf(
                        0.00f to moteColor.copy(alpha = moteAlpha),
                        0.40f to moteColor.copy(alpha = moteAlpha * 0.42f),
                        1.00f to Color.Transparent
                    ),
                    center = Offset(cx, cy),
                    radius = moteRad
                ),
                radius = moteRad,
                center = Offset(cx, cy)
            )
        }
    }
}

/**
 * Tiny real-time equal-power crossfade indicator (cosine fade-out + sine fade-in curves + playhead dot).
 */
@Composable
private fun CrossfadeCurveMiniIndicator(
    progress: Float,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val p = progress.coerceIn(0f, 1f)
        val stroke = 1.6.dp.toPx()
        val steps = 12
        // Outgoing cosine curve (fading violet)
        var prevX = 0f
        var prevOutY = h * 0.15f
        var prevInY = h * 0.85f
        for (i in 1..steps) {
            val u = i.toFloat() / steps.toFloat()
            val x = w * u
            val outY = h * (0.85f - 0.70f * cos(u.toDouble() * PI / 2.0).toFloat())
            val inY = h * (0.85f - 0.70f * sin(u.toDouble() * PI / 2.0).toFloat())
            drawLine(
                color = MusifyVioletGlow.copy(alpha = 0.80f),
                start = Offset(prevX, prevOutY),
                end = Offset(x, outY),
                strokeWidth = stroke,
                cap = StrokeCap.Round
            )
            drawLine(
                color = MusifyMintStatus.copy(alpha = 0.90f),
                start = Offset(prevX, prevInY),
                end = Offset(x, inY),
                strokeWidth = stroke,
                cap = StrokeCap.Round
            )
            prevX = x
            prevOutY = outY
            prevInY = inY
        }
        // Moving vertical mix playhead dot
        val dotX = w * p
        val dotY = h * (0.85f - 0.70f * sin(p.toDouble() * PI / 2.0).toFloat())
        drawCircle(color = Color.White, radius = 2.2.dp.toPx(), center = Offset(dotX, dotY))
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
private const val WaveFlowSpeed = 1.15f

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
    shadow = tone(accent, -6f, 0.90f, 0.52f).copy(alpha = 0.94f),
    deep = tone(accent, 0f, 0.85f, 1.00f).copy(alpha = 0.94f),
    light = lerp(tone(accent, 0f, 0.40f, 1.00f), Color.White, 0.58f).copy(alpha = 0.84f),
    glow = tone(accent, 26f, 0.78f, 1.00f).copy(alpha = 0.84f),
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

/**
 * Playing Wave Seekbar with Smooth, Non-Repeating 4-Layer Organic Waves + Obsidian-Violet Gradient Track.
 * Driven by the continuous monotonic [flowTimeProvider] (zero 1.9s loop snaps, zero recompositions).
 */
@Composable
private fun AuroraGradientSeekBar(
    progress: Float,
    isPlaying: Boolean,
    accentColor: Color,
    flowTimeProvider: () -> Double,
    bassProvider: () -> Float,
    isScrubbing: Boolean,
    onScrub: (Float) -> Unit,
    onScrubFinished: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val activeAmp by animateFloatAsState(
        targetValue = if (isPlaying) 1f else 0f,
        animationSpec = tween(durationMillis = 380),
        label = "waveAmplitude"
    )
    val thumbScale by animateFloatAsState(
        targetValue = if (isScrubbing) 1.28f else 1.0f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 500f),
        label = "seekThumbScale"
    )
    val palette = remember(accentColor) { buildWavePalette(accentColor) }
    val wavePath = remember { Path() }
    var lastDragFraction by remember { mutableFloatStateOf(progress) }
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
        // Anchor baseline slightly below vertical center so 15dp wave crests rise cleanly above the bar
        val baseY = size.height * 0.64f
        val clampedProgress = progress.coerceIn(0f, 1f)
        val thumbX = trackStart + trackWidth * clampedProgress
        val strokePx = 3.8.dp.toPx()
        val bassBoost = 1f + bassProvider() * 0.22f
        val maxWaveHeight = 15.dp.toPx() * activeAmp * bassBoost

        // Inactive track
        drawLine(
            color = Color.White.copy(alpha = 0.22f),
            start = Offset(trackStart, baseY),
            end = Offset(trackEnd, baseY),
            strokeWidth = strokePx,
            cap = StrokeCap.Round
        )

        val playedWidth = (thumbX - trackStart).coerceAtLeast(0f)
        if (playedWidth > 2f) {
            val waveTime = flowTimeProvider().toFloat()
            if (maxWaveHeight > 0.4f) {
                val layerColors = arrayOf(palette.shadow, palette.deep, palette.glow, palette.light)
                for (i in WaveLayers.indices) {
                    drawWaveLayer(
                        path = wavePath,
                        layer = WaveLayers[i],
                        color = layerColors[i],
                        time = waveTime,
                        trackStart = trackStart,
                        thumbX = thumbX,
                        baseY = baseY,
                        maxHeight = maxWaveHeight
                    )
                }
            }

            // Played neon gradient baseline
            drawLine(
                brush = Brush.horizontalGradient(
                    colors = listOf(MusifyAccent, palette.line, MusifyMagenta),
                    startX = trackStart,
                    endX = thumbX
                ),
                start = Offset(trackStart, baseY),
                end = Offset(thumbX, baseY),
                strokeWidth = strokePx,
                cap = StrokeCap.Round
            )
        }

        // Crisp glowing thumb matching Musify obsidian-violet aesthetic
        val thumbRadius = 6.8.dp.toPx() * thumbScale
        drawCircle(
            color = accentColor.copy(alpha = if (isScrubbing) 0.48f else 0.34f),
            radius = thumbRadius + 4.dp.toPx(),
            center = Offset(thumbX, baseY)
        )
        drawCircle(
            color = accentColor,
            radius = thumbRadius,
            center = Offset(thumbX, baseY)
        )
        drawCircle(
            color = Color.White,
            radius = thumbRadius,
            center = Offset(thumbX, baseY),
            style = Stroke(width = 2.3.dp.toPx())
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
