package com.ajayrajesh.musify.christmas

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.net.Uri
import android.view.Surface
import android.view.TextureView
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.delay

/**
 * Musify Christmas Edition controller.
 * Active automatically throughout December and auto-disables on January 1st at 12:00:00 AM local time.
 */
object ChristmasSeasonManager {
    private const val PREFS_NAME = "musify_christmas_prefs"
    private const val KEY_GREETING_DAY = "greeting_seen_day"

    fun isChristmasActive(nowMs: Long = System.currentTimeMillis()): Boolean {
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        return cal.get(Calendar.MONTH) == Calendar.DECEMBER
    }

    fun resolveDrawableId(context: Context, name: String): Int {
        return context.resources.getIdentifier(name, "drawable", context.packageName)
    }

    fun resolveRawId(context: Context, name: String): Int {
        return context.resources.getIdentifier(name, "raw", context.packageName)
    }

    fun shouldShowDailyGreeting(context: Context): Boolean {
        if (!isChristmasActive()) return false
        if (resolveRawId(context, "christmas_santa_greeting") == 0) return false
        val cal = Calendar.getInstance()
        val dayKey = cal.get(Calendar.YEAR) * 1000 + cal.get(Calendar.DAY_OF_YEAR)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_GREETING_DAY, -1) != dayKey
    }

    fun markDailyGreetingSeen(context: Context) {
        val cal = Calendar.getInstance()
        val dayKey = cal.get(Calendar.YEAR) * 1000 + cal.get(Calendar.DAY_OF_YEAR)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_GREETING_DAY, dayKey)
            .apply()
    }
}

@Composable
fun rememberIsChristmasActive(): Boolean {
    var active by remember { mutableStateOf(ChristmasSeasonManager.isChristmasActive()) }
    LaunchedEffect(Unit) {
        while (true) {
            active = ChristmasSeasonManager.isChristmasActive()
            delay(30_000L)
        }
    }
    return active
}

/**
 * Edge-to-edge CENTER_CROP fullscreen video player using TextureView + MediaPlayer.
 * Eliminates black letterbox bars on tall phone screens while preserving exact aspect ratio.
 */
@Composable
fun ChristmasVideoOverlay(
    rawResName: String,
    badgeText: String,
    subtitleText: String? = null,
    skipLabel: String = "Skip",
    maxDurationMs: Long = 13_000L,
    onFinished: () -> Unit
) {
    val context = LocalContext.current
    val rawId = remember(rawResName) { ChristmasSeasonManager.resolveRawId(context, rawResName) }
    var finished by remember(rawResName) { mutableStateOf(false) }

    fun finishOnce() {
        if (!finished) {
            finished = true
            onFinished()
        }
    }

    LaunchedEffect(rawId) {
        if (rawId == 0) {
            finishOnce()
            return@LaunchedEffect
        }
        delay(maxDurationMs)
        finishOnce()
    }

    if (rawId == 0) return

    val videoUri = remember(rawId) {
        Uri.parse("android.resource://${context.packageName}/$rawId")
    }
    val playerHolder = remember(rawId) { arrayOfNulls<MediaPlayer>(1) }

    DisposableEffect(rawId) {
        onDispose {
            runCatching {
                playerHolder[0]?.stop()
                playerHolder[0]?.release()
                playerHolder[0] = null
            }
        }
    }

    fun applyCenterCrop(tv: TextureView, videoW: Int, videoH: Int) {
        val viewW = tv.width.toFloat()
        val viewH = tv.height.toFloat()
        if (viewW <= 0f || viewH <= 0f || videoW <= 0 || videoH <= 0) return
        val videoAspect = videoW.toFloat() / videoH.toFloat()
        val viewAspect = viewW / viewH
        var scaleX = 1f
        var scaleY = 1f
        if (videoAspect > viewAspect) {
            scaleX = videoAspect / viewAspect
        } else {
            scaleY = viewAspect / videoAspect
        }
        val matrix = Matrix().apply {
            setScale(scaleX, scaleY, viewW / 2f, viewH / 2f)
        }
        tv.setTransform(matrix)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF07050F))
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                TextureView(ctx).apply {
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                            val surface = Surface(st)
                            val mp = MediaPlayer()
                            playerHolder[0] = mp
                            runCatching {
                                mp.setDataSource(ctx, videoUri)
                                mp.setSurface(surface)
                                mp.isLooping = false
                                mp.setOnVideoSizeChangedListener { _, vw, vh ->
                                    applyCenterCrop(this@apply, vw, vh)
                                }
                                mp.setOnPreparedListener { prepared ->
                                    applyCenterCrop(this@apply, prepared.videoWidth, prepared.videoHeight)
                                    prepared.start()
                                }
                                mp.setOnCompletionListener { finishOnce() }
                                mp.setOnErrorListener { _, _, _ ->
                                    finishOnce()
                                    true
                                }
                                mp.prepareAsync()
                            }.onFailure { finishOnce() }
                        }

                        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
                            val mp = playerHolder[0]
                            if (mp != null && mp.videoWidth > 0 && mp.videoHeight > 0) {
                                applyCenterCrop(this@apply, mp.videoWidth, mp.videoHeight)
                            }
                        }

                        override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                            runCatching {
                                playerHolder[0]?.stop()
                                playerHolder[0]?.release()
                                playerHolder[0] = null
                            }
                            return true
                        }

                        override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                    }
                }
            }
        )

        // Top festive pill + Skip button
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 18.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = badgeText,
                color = Color(0xFFFFE599),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xAA160E29))
                    .border(1.dp, Color(0x66FFD166), RoundedCornerShape(999.dp))
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            )
            Text(
                text = skipLabel,
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xAA000000))
                    .border(1.dp, Color(0x44FFFFFF), RoundedCornerShape(999.dp))
                    .clickable { finishOnce() }
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            )
        }

        if (!subtitleText.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color(0xD9090614))
                        )
                    )
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp, vertical = 28.dp)
            ) {
                Text(
                    text = subtitleText,
                    color = Color(0xFFFDF7E7),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    lineHeight = 20.sp
                )
            }
        }
    }
}

private data class SnowFlakeSpec(
    val spriteIdx: Int,
    val xSeed: Float,
    val yPhase: Float,
    val speed: Float,
    val sizeDp: Float,
    val swayAmp: Float,
    val swayFreq: Float,
    val rotSpeed: Float,
    val alpha: Float
)

/**
 * Multi-texture photorealistic snowfall mixing 4 distinct Nano Banana snowflake & snow-tuft sprites
 * (sharp crystal, fluffy powdery tuft, feathery dendrite, hexagonal diamond plate).
 */
@Composable
fun ChristmasSnowfallOverlay(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val sprites: List<ImageBitmap> = remember {
        val names = listOf(
            "christmas_snowflake_1",
            "christmas_snowflake_2",
            "christmas_snowflake_3",
            "christmas_snowflake_4",
            "christmas_snowflake_sprite"
        )
        names.mapNotNull { name ->
            val id = ChristmasSeasonManager.resolveDrawableId(context, name)
            if (id != 0) {
                runCatching { BitmapFactory.decodeResource(context.resources, id)?.asImageBitmap() }.getOrNull()
            } else {
                null
            }
        }
    }
    if (sprites.isEmpty()) return

    val flakes = remember(sprites.size) {
        List(32) { idx ->
            val depth = (idx % 4)
            SnowFlakeSpec(
                spriteIdx = idx % sprites.size,
                xSeed = ((idx * 37 + 13) % 100) / 100f,
                yPhase = ((idx * 53 + 7) % 100) / 100f,
                speed = 0.036f + depth * 0.016f + (idx % 3) * 0.006f,
                sizeDp = 9f + depth * 5.2f + (idx % 3) * 1.8f,
                swayAmp = 10f + depth * 7f,
                swayFreq = 0.45f + (idx % 4) * 0.22f,
                rotSpeed = if (idx % 2 == 0) 16f + (idx % 5) * 8f else -(14f + (idx % 5) * 7f),
                alpha = 0.34f + depth * 0.16f
            )
        }
    }

    var elapsedSec by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        var lastNs = System.nanoTime()
        while (true) {
            delay(32L)
            val now = System.nanoTime()
            val dt = ((now - lastNs).coerceIn(0L, 120_000_000L)) / 1_000_000_000f
            lastNs = now
            elapsedSec += dt
        }
    }

    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        for (flake in flakes) {
            val bmp = sprites[flake.spriteIdx % sprites.size]
            val yFrac = (flake.yPhase + elapsedSec * flake.speed) % 1.15f - 0.08f
            val y = yFrac * h
            val sway = sin(elapsedSec * flake.swayFreq * 2f * PI.toFloat() + flake.xSeed * 6.28f) * flake.swayAmp
            val x = (flake.xSeed * w + sway).coerceIn(-40f, w + 40f)
            val pxSize = (flake.sizeDp * density).roundToInt().coerceAtLeast(8)
            val angle = (elapsedSec * flake.rotSpeed) % 360f

            withTransform({
                rotate(degrees = angle, pivot = Offset(x, y))
            }) {
                drawImage(
                    image = bmp,
                    dstOffset = IntOffset((x - pxSize / 2f).roundToInt(), (y - pxSize / 2f).roundToInt()),
                    dstSize = IntSize(pxSize, pxSize),
                    alpha = flake.alpha.coerceIn(0.22f, 0.88f)
                )
            }
        }
    }
}

/**
 * Warm twinkling Christmas garland lights bar for HomeScreen top.
 */
@Composable
fun ChristmasFestiveLightsBar(modifier: Modifier = Modifier) {
    val infinite = rememberInfiniteTransition(label = "xmasLights")
    val phase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Restart),
        label = "xmasLightPhase"
    )
    val bulbColors = remember {
        listOf(
            Color(0xFFFFD166),
            Color(0xFFFF5C8A),
            Color(0xFF38F2B0),
            Color(0xFFC084FC),
            Color(0xFFFFB703)
        )
    }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(22.dp)
    ) {
        val count = 11
        val step = size.width / (count + 1)
        for (i in 0 until count) {
            val cx = step * (i + 1)
            val sag = sin((i.toFloat() / (count - 1).coerceAtLeast(1)) * PI.toFloat()) * 6.dp.toPx()
            val cy = 6.dp.toPx() + sag
            val twinkle = 0.45f + 0.55f * (0.5f + 0.5f * sin((phase * 2f * PI.toFloat()) + i * 1.1f))
            val col = bulbColors[i % bulbColors.size]
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(col.copy(alpha = 0.55f * twinkle), Color.Transparent),
                    center = Offset(cx, cy),
                    radius = 12.dp.toPx()
                ),
                radius = 12.dp.toPx(),
                center = Offset(cx, cy)
            )
            drawCircle(
                color = col.copy(alpha = 0.95f * twinkle),
                radius = 2.6.dp.toPx(),
                center = Offset(cx, cy)
            )
        }
    }
}

/**
 * Multi-stage organic bottom snow settling (`christmas_snow_settle_1` -> `settle_2` -> `settle_3`).
 * Starts completely empty when app opens, smoothly builds natural wavy snowdrifts with zero flat cut line,
 * and can be wiped away with your finger before slowly settling back again.
 */
@Composable
fun ChristmasBottomSnowDrift(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val stage1Id = remember { ChristmasSeasonManager.resolveDrawableId(context, "christmas_snow_settle_1") }
    val stage2Id = remember { ChristmasSeasonManager.resolveDrawableId(context, "christmas_snow_settle_2") }
    val stage3Id = remember {
        val id = ChristmasSeasonManager.resolveDrawableId(context, "christmas_snow_settle_3")
        if (id != 0) id else ChristmasSeasonManager.resolveDrawableId(context, "christmas_snow_bottom")
    }
    if (stage1Id == 0 && stage2Id == 0 && stage3Id == 0) return

    var accumulation by remember { mutableFloatStateOf(0f) }
    var lastWipeMs by remember { mutableLongStateOf(0L) }

    LaunchedEffect(Unit) {
        while (true) {
            delay(500L)
            val now = System.currentTimeMillis()
            if (now - lastWipeMs > 2_500L && accumulation < 1f) {
                accumulation = (accumulation + 0.011f).coerceAtMost(1f)
            }
        }
    }

    val level by animateFloatAsState(
        targetValue = accumulation,
        animationSpec = tween(420),
        label = "bottomSnowLevel"
    )

    if (level <= 0.015f) return

    val a1 = ((level / 0.30f).coerceIn(0f, 1f)) * (1f - ((level - 0.55f) / 0.30f).coerceIn(0f, 0.55f))
    val a2 = ((level - 0.28f) / 0.32f).coerceIn(0f, 1f) * (1f - ((level - 0.80f) / 0.25f).coerceIn(0f, 0.45f))
    val a3 = ((level - 0.58f) / 0.42f).coerceIn(0f, 1f)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .wrapContentHeight(align = Alignment.Bottom)
            .pointerInput(Unit) {
                detectDragGestures { _, dragAmount ->
                    val wipeStrength = (abs(dragAmount.x) + abs(dragAmount.y)) / 210f
                    if (wipeStrength > 0.01f) {
                        val before = accumulation
                        accumulation = (accumulation - wipeStrength).coerceAtLeast(0f)
                        lastWipeMs = System.currentTimeMillis()
                        if (before > 0.15f && accumulation <= 0.15f) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    }
                }
            },
        contentAlignment = Alignment.BottomCenter
    ) {
        if (stage1Id != 0 && a1 > 0.01f) {
            Image(
                painter = painterResource(id = stage1Id),
                contentDescription = null,
                contentScale = ContentScale.FillWidth,
                modifier = Modifier
                    .fillMaxWidth()
                    .wrapContentHeight(align = Alignment.Bottom)
                    .graphicsLayer {
                        translationY = (1f - (level / 0.35f).coerceIn(0f, 1f)) * size.height * 0.65f
                        alpha = a1
                    }
            )
        }
        if (stage2Id != 0 && a2 > 0.01f) {
            Image(
                painter = painterResource(id = stage2Id),
                contentDescription = null,
                contentScale = ContentScale.FillWidth,
                modifier = Modifier
                    .fillMaxWidth()
                    .wrapContentHeight(align = Alignment.Bottom)
                    .graphicsLayer {
                        translationY = (1f - ((level - 0.25f) / 0.45f).coerceIn(0f, 1f)) * size.height * 0.6f
                        alpha = a2
                    }
            )
        }
        if (stage3Id != 0 && a3 > 0.01f) {
            Image(
                painter = painterResource(id = stage3Id),
                contentDescription = null,
                contentScale = ContentScale.FillWidth,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 58.dp)
                    .wrapContentHeight(align = Alignment.Bottom)
                    .graphicsLayer {
                        translationY = (1f - a3) * size.height * 0.55f
                        alpha = a3
                    }
            )
        }
    }
}

/**
 * Tightly-trimmed multi-variant Nano Banana snow cap draped flush along the top edge & corners of cards.
 * Uses `wrapContentHeight()` with `FillWidth` so icicles and drifts are never cut off by a flat box edge.
 */
@Composable
fun ChristmasSnowCapOverlay(
    modifier: Modifier = Modifier,
    variant: Int = 0,
    alpha: Float = 0.94f
) {
    val context = LocalContext.current
    val capId = remember(variant) {
        val candidates = listOf(
            "christmas_snow_cap_1",
            "christmas_snow_cap_2",
            "christmas_snow_cap_3"
        )
        val picked = ChristmasSeasonManager.resolveDrawableId(
            context,
            candidates[abs(variant) % candidates.size]
        )
        if (picked != 0) picked else ChristmasSeasonManager.resolveDrawableId(context, "christmas_snow_cap")
    }
    if (capId == 0) return

    Image(
        painter = painterResource(id = capId),
        contentDescription = null,
        contentScale = ContentScale.FillWidth,
        alignment = Alignment.TopCenter,
        modifier = modifier
            .fillMaxWidth()
            .wrapContentHeight(align = Alignment.Top)
            .alpha(alpha)
    )
}

/**
 * Interactive Now Playing album-art winter freeze & wipe overlay.
 * Tightly hugs the cover with crystalline frost (`christmas_frost_overlay.png`) + a flush thin frost ledge
 * (`christmas_snow_cap_3.png`); swipe/rub with your finger to wipe it clean before it gently freezes back.
 */
@Composable
fun ChristmasAlbumFrostOverlay(
    trackId: String,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val frostId = remember { ChristmasSeasonManager.resolveDrawableId(context, "christmas_frost_overlay") }
    val ledgeId = remember {
        val id = ChristmasSeasonManager.resolveDrawableId(context, "christmas_snow_cap_3")
        if (id != 0) id else ChristmasSeasonManager.resolveDrawableId(context, "christmas_snow_cap_2")
    }
    if (frostId == 0 && ledgeId == 0) return

    var frostLevel by remember(trackId) { mutableFloatStateOf(0.28f) }
    var lastWipeMs by remember(trackId) { mutableLongStateOf(0L) }

    LaunchedEffect(trackId) {
        while (true) {
            delay(450L)
            val now = System.currentTimeMillis()
            if (now - lastWipeMs > 2_000L && frostLevel < 0.95f) {
                frostLevel = (frostLevel + 0.022f).coerceAtMost(0.95f)
            }
        }
    }

    val smoothFrost by animateFloatAsState(
        targetValue = frostLevel,
        animationSpec = tween(280),
        label = "albumFrostLevel"
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(trackId) {
                detectDragGestures { _, dragAmount ->
                    val rub = (abs(dragAmount.x) + abs(dragAmount.y)) / 260f
                    if (rub > 0.01f) {
                        val before = frostLevel
                        frostLevel = (frostLevel - rub).coerceAtLeast(0f)
                        lastWipeMs = System.currentTimeMillis()
                        if (before > 0.20f && frostLevel <= 0.20f) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    }
                }
            }
    ) {
        if (frostId != 0 && smoothFrost > 0.02f) {
            Image(
                painter = painterResource(id = frostId),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(smoothFrost * 0.90f)
            )
        }
        if (ledgeId != 0 && smoothFrost > 0.06f) {
            Image(
                painter = painterResource(id = ledgeId),
                contentDescription = null,
                contentScale = ContentScale.FillWidth,
                alignment = Alignment.TopCenter,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .wrapContentHeight(align = Alignment.Top)
                    .alpha((smoothFrost * 0.85f).coerceIn(0f, 0.85f))
            )
        }
    }
}
