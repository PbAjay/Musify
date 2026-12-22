package com.ajayrajesh.musify.christmas

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.VideoView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import kotlin.math.cos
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

/**
 * Live seasonal flag that re-checks every 30s so the Christmas edition
 * automatically turns off at January 1st, 12:00:00 AM even if the app stays open.
 */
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
 * Full-screen video player for the 7s 3D Santa sleigh opening intro (`res/raw/christmas_santa_intro.mp4`)
 * and the Santa Merry Christmas greeting video (`res/raw/christmas_santa_greeting.mp4`).
 */
@Composable
fun ChristmasVideoOverlay(
    rawResName: String,
    badgeText: String,
    subtitleText: String? = null,
    skipLabel: String = "Skip",
    maxDurationMs: Long = 12_000L,
    onFinished: () -> Unit
) {
    val context = LocalContext.current
    val rawId = remember(rawResName) { ChristmasSeasonManager.resolveRawId(context, rawResName) }

    LaunchedEffect(rawId) {
        if (rawId == 0) {
            onFinished()
            return@LaunchedEffect
        }
        delay(maxDurationMs)
        onFinished()
    }

    if (rawId == 0) return

    val videoUri = remember(rawId) {
        Uri.parse("android.resource://${context.packageName}/$rawId")
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF07050F))
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                VideoView(ctx).apply {
                    setVideoURI(videoUri)
                    setOnPreparedListener { mp ->
                        mp.isLooping = false
                        start()
                    }
                    setOnCompletionListener { onFinished() }
                    setOnErrorListener { _, _, _ ->
                        onFinished()
                        true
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
                    .clickable { onFinished() }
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
                    .padding(horizontal = 24.dp, vertical = 34.dp)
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
 * Photorealistic falling snowfall rendered with the Nano Banana macro ice-crystal
 * snowflake sprite (`christmas_snowflake_sprite.png`) with depth, wind sway & rotation.
 */
@Composable
fun ChristmasSnowfallOverlay(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val spriteBitmap: ImageBitmap? = remember {
        val id = ChristmasSeasonManager.resolveDrawableId(context, "christmas_snowflake_sprite")
        if (id != 0) {
            runCatching { BitmapFactory.decodeResource(context.resources, id)?.asImageBitmap() }.getOrNull()
        } else {
            null
        }
    }
    if (spriteBitmap == null) return

    val flakes = remember {
        List(28) { idx ->
            val f = (idx + 1).toFloat()
            SnowFlakeSpec(
                xSeed = ((idx * 37 + 13) % 100) / 100f,
                yPhase = ((idx * 53 + 7) % 100) / 100f,
                speed = 0.045f + (idx % 6) * 0.014f,
                sizeDp = 12f + (idx % 5) * 5.5f,
                swayAmp = 14f + (idx % 4) * 9f,
                swayFreq = 0.6f + (idx % 3) * 0.35f,
                rotSpeed = if (idx % 2 == 0) 22f + (idx % 4) * 10f else -(18f + (idx % 4) * 9f),
                alpha = 0.42f + (f % 5f) * 0.11f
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
            val yFrac = (flake.yPhase + elapsedSec * flake.speed) % 1.15f - 0.08f
            val y = yFrac * h
            val sway = sin(elapsedSec * flake.swayFreq * 2f * PI.toFloat() + flake.xSeed * 6.28f) * flake.swayAmp
            val x = (flake.xSeed * w + sway).coerceIn(-40f, w + 40f)
            val pxSize = (flake.sizeDp * density).roundToInt().coerceAtLeast(10)
            val angle = (elapsedSec * flake.rotSpeed) % 360f

            withTransform({
                rotate(degrees = angle, pivot = Offset(x, y))
            }) {
                drawImage(
                    image = spriteBitmap,
                    dstOffset = IntOffset((x - pxSize / 2f).roundToInt(), (y - pxSize / 2f).roundToInt()),
                    dstSize = IntSize(pxSize, pxSize),
                    alpha = flake.alpha.coerceIn(0.2f, 0.92f)
                )
            }
        }
    }
}

/**
 * Warm twinkling Christmas garland lights + glowing golden Bethlehem star bar for HomeScreen top.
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
 * Interactive accumulating bottom snowbank (`christmas_snow_bottom.png`).
 * Starts empty when the user opens the app, gradually settles higher as snow falls,
 * and can be wiped away with a finger swipe before slowly settling again.
 */
@Composable
fun ChristmasBottomSnowDrift(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val snowBottomId = remember {
        ChristmasSeasonManager.resolveDrawableId(context, "christmas_snow_bottom")
    }
    if (snowBottomId == 0) return

    var accumulation by remember { mutableFloatStateOf(0f) }
    var lastWipeMs by remember { mutableLongStateOf(0L) }

    LaunchedEffect(Unit) {
        while (true) {
            delay(500L)
            val now = System.currentTimeMillis()
            if (now - lastWipeMs > 2_500L && accumulation < 1f) {
                accumulation = (accumulation + 0.012f).coerceAtMost(1f)
            }
        }
    }

    val smoothLevel by animateFloatAsState(
        targetValue = accumulation,
        animationSpec = tween(420),
        label = "bottomSnowLevel"
    )

    if (smoothLevel <= 0.015f) return

    val driftHeight = (14f + smoothLevel * 54f).dp

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(driftHeight)
            .pointerInput(Unit) {
                detectDragGestures { _, dragAmount ->
                    val wipeStrength = (abs(dragAmount.x) + abs(dragAmount.y)) / 220f
                    if (wipeStrength > 0.01f) {
                        val before = accumulation
                        accumulation = (accumulation - wipeStrength).coerceAtLeast(0f)
                        lastWipeMs = System.currentTimeMillis()
                        if (before > 0.15f && accumulation <= 0.15f) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    }
                }
            }
    ) {
        Image(
            painter = painterResource(id = snowBottomId),
            contentDescription = null,
            contentScale = ContentScale.FillWidth,
            alignment = Alignment.BottomCenter,
            modifier = Modifier
                .fillMaxSize()
                .alpha((0.25f + smoothLevel * 0.75f).coerceIn(0f, 1f))
        )
    }
}

/**
 * Photorealistic Nano Banana snowdrift + icicles cap draped over the top edge
 * and upper corners of Home cards, Hero Banner, and album covers.
 */
@Composable
fun ChristmasSnowCapOverlay(
    modifier: Modifier = Modifier,
    heightDp: Int = 34,
    alpha: Float = 0.94f
) {
    val context = LocalContext.current
    val capId = remember {
        ChristmasSeasonManager.resolveDrawableId(context, "christmas_snow_cap")
    }
    if (capId == 0) return

    Image(
        painter = painterResource(id = capId),
        contentDescription = null,
        contentScale = ContentScale.FillWidth,
        alignment = Alignment.TopCenter,
        modifier = modifier
            .fillMaxWidth()
            .height(heightDp.dp)
            .alpha(alpha)
    )
}

/**
 * Interactive Now Playing album-art winter freeze & wipe overlay.
 * Realistic crystalline frost (`christmas_frost_overlay.png`) and snow cap (`christmas_snow_cap.png`)
 * gradually freeze across the album cover; swipe/rub with your finger to wipe it clear,
 * and it gently freezes back over time.
 */
@Composable
fun ChristmasAlbumFrostOverlay(
    trackId: String,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val frostId = remember { ChristmasSeasonManager.resolveDrawableId(context, "christmas_frost_overlay") }
    val capId = remember { ChristmasSeasonManager.resolveDrawableId(context, "christmas_snow_cap") }
    if (frostId == 0 && capId == 0) return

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
                    .alpha(smoothFrost * 0.88f)
            )
        }
        if (capId != 0 && smoothFrost > 0.04f) {
            Image(
                painter = painterResource(id = capId),
                contentDescription = null,
                contentScale = ContentScale.FillWidth,
                alignment = Alignment.TopCenter,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(54.dp)
                    .alpha((0.35f + smoothFrost * 0.65f).coerceIn(0f, 1f))
            )
        }
    }
}
