package com.ajayrajesh.musify.ui.wrapped

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.random.Random

val WrappedDark = Color(0xFF1C1C1C)

/** Look of the soft, grainy gradient art behind each Wrapped slide. */
enum class AuroraStyle {
    ARCS_PURPLE,      // intro, listening age, finale
    BLOBS_TEAL,       // minutes / tally
    RIBBONS,          // genres
    WARM_RIBBONS,     // top songs
    PLAYLIST_GREEN,   // playlists
    ARTIST_PURPLE,    // artists + trading cards
    WARP,             // time machine
    PARTY,            // wrapped party
    PLAIN
}

private val TWO_PI = (2.0 * PI).toFloat()

@Composable
fun AuroraBackground(style: AuroraStyle, modifier: Modifier = Modifier) {
    val infinite = rememberInfiniteTransition(label = "aurora")
    val phase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = TWO_PI,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 7000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "auroraPhase"
    )
    val grain = remember {
        val r = Random(7)
        List(1100) { Offset(r.nextFloat(), r.nextFloat()) }
    }

    Box(modifier = modifier.background(WrappedDark)) {
        Canvas(modifier = Modifier.fillMaxSize().blur(14.dp)) {
            drawAurora(style, phase)
        }
        Canvas(modifier = Modifier.fillMaxSize()) {
            val pts = grain.map { Offset(it.x * size.width, it.y * size.height) }
            drawPoints(
                points = pts,
                pointMode = PointMode.Points,
                color = Color.White.copy(alpha = 0.06f),
                strokeWidth = 2f
            )
        }
    }
}

private fun DrawScope.drawAurora(style: AuroraStyle, phase: Float) {
    val w = size.width
    val h = size.height
    when (style) {
        AuroraStyle.ARCS_PURPLE -> {
            val pal = listOf(Color(0xFF6C5CE7), Color(0xFF7A9A1E), Color(0xFF8C9BFF), Color(0xFF9BC21F))
            ringSet(Offset(w / 2f, -h * 0.10f), w * 0.20f, 5, phase, pal)
            ringSet(Offset(w / 2f, h * 1.10f), w * 0.20f, 5, -phase, pal)
        }
        AuroraStyle.BLOBS_TEAL -> {
            val wob = sin(phase)
            blob(Offset(w * 0.12f, h * 0.08f), w * 0.62f, 0.55f, -28f + 6f * wob,
                Color(0xFF2FD0D0), Color(0xFFEA5A4F), Color(0xFF58A83A))
            blob(Offset(w * 0.95f, h * 0.30f), w * 0.40f, 0.45f, 30f - 5f * wob,
                Color(0xFF6B8FF0), Color(0xFFEA5A4F), Color(0xFF58A83A))
            blob(Offset(w * 0.60f, h * 0.97f), w * 0.70f, 0.50f, -20f + 7f * cos(phase),
                Color(0xFF8DF0F0), Color(0xFFEA5A4F), Color(0xFF58A83A))
        }
        AuroraStyle.RIBBONS -> {
            ribbons(phase, top = true)
            ribbons(phase, top = false)
        }
        AuroraStyle.WARM_RIBBONS -> {
            blob(Offset(w * 0.5f, h * 0.55f), w * 0.95f, 1.1f, 0f,
                Color(0x66B3402F), Color(0x44802A22), Color(0xFF3A1210))
            ribbons(phase, top = true)
            blob(Offset(w * 0.55f, h * 1.0f), w * 0.65f, 0.5f, -12f,
                Color(0xFFE0553F), Color(0xFF8E3A2A), Color(0xFF3A1210))
        }
        AuroraStyle.PLAYLIST_GREEN -> {
            blob(Offset(w * 0.5f, h * 0.5f), w * 1.1f, 1.2f, 0f,
                Color(0x552F5A22), Color(0x331F3A18), Color(0xFF1C1C1C))
            val pal = listOf(Color(0xFFE0553F), Color(0xFF58A83A), Color(0xFF6B8FF0))
            ringSet(Offset(w * 0.5f, h * 0.46f), w * 0.30f, 3, phase, pal)
        }
        AuroraStyle.ARTIST_PURPLE -> {
            blob(Offset(w * 0.5f, h * 1.02f), w * 1.05f, 0.9f, 0f,
                Color(0xFF4A38C8), Color(0xFF2E2390), Color(0xFF1C1C1C))
            blob(Offset(w * 0.5f, -h * 0.02f), w * 0.8f, 0.6f, 0f,
                Color(0x663E2FAE), Color(0x331F1A66), Color(0xFF1C1C1C))
        }
        AuroraStyle.WARP -> warpStreaks(phase)
        AuroraStyle.PARTY -> {
            val pal = listOf(Color(0xFFE0553F), Color(0xFF58A83A), Color(0xFF7C6CFF), Color(0xFFB5E04A))
            ringSet(Offset(w / 2f, -h * 0.08f), w * 0.18f, 5, phase, pal)
            ringSet(Offset(w / 2f, h * 1.08f), w * 0.18f, 5, -phase, pal)
        }
        AuroraStyle.PLAIN -> Unit
    }
}

private fun DrawScope.ringSet(center: Offset, baseR: Float, count: Int, phase: Float, palette: List<Color>) {
    for (i in 0 until count) {
        val r = baseR * (1f + i * 0.55f) + baseR * 0.06f * sin(phase + i)
        drawCircle(
            color = palette[i % palette.size].copy(alpha = 0.85f),
            radius = r,
            center = center,
            style = Stroke(width = baseR * 0.38f)
        )
    }
}

private fun DrawScope.blob(
    center: Offset,
    radius: Float,
    squash: Float,
    degrees: Float,
    inner: Color,
    mid: Color,
    outer: Color
) {
    rotate(degrees, center) {
        scale(1f, squash, center) {
            drawCircle(
                brush = Brush.radialGradient(
                    0f to inner,
                    0.45f to mid,
                    1f to outer.copy(alpha = 0f),
                    center = center,
                    radius = radius
                ),
                radius = radius,
                center = center
            )
        }
    }
}

private fun DrawScope.ribbons(phase: Float, top: Boolean) {
    val w = size.width
    val h = size.height
    val cols = listOf(
        Color(0xFF8B1F1F), Color(0xFFE5483B), Color(0xFF47C26B), Color(0xFF61E4FF), Color(0xFF3B6BFF)
    )
    cols.forEachIndexed { i, c ->
        val inset = i * w * 0.07f
        val wob = 4f * sin(phase + i)
        drawArc(
            color = c.copy(alpha = 0.9f),
            startAngle = (if (top) 185f else 5f) + wob,
            sweepAngle = 150f,
            useCenter = false,
            topLeft = Offset(-w * 0.4f + inset, (if (top) -h * 0.06f else h * 0.80f) + inset),
            size = Size(w * 1.8f - 2f * inset, h * 0.34f),
            style = Stroke(width = w * 0.09f)
        )
    }
}

private fun DrawScope.warpStreaks(phase: Float) {
    val w = size.width
    val h = size.height
    val c = Offset(w / 2f, h / 2f)
    val reach = max(w, h)
    blob(Offset(w * 0.05f, h * 0.5f), w * 0.7f, 1.6f, 0f, Color(0x886C5CE7), Color(0x443E2FAE), Color(0xFF1C1C1C))
    blob(Offset(w * 0.95f, h * 0.5f), w * 0.7f, 1.6f, 0f, Color(0x886C5CE7), Color(0x443E2FAE), Color(0xFF1C1C1C))
    val n = 36
    for (i in 0 until n) {
        val ang = i * TWO_PI / n + i * 0.37f
        val t = ((phase / TWO_PI) * 2f + i * 0.173f) % 1f
        val r0 = t * t * reach * 0.7f
        val len = (0.05f + t * 0.35f) * reach
        val dx = cos(ang)
        val dy = sin(ang)
        val s = Offset(c.x + dx * r0, c.y + dy * r0)
        val e = Offset(c.x + dx * (r0 + len), c.y + dy * (r0 + len))
        drawLine(
            brush = Brush.linearGradient(
                colors = listOf(Color(0xFF7C6CFF), Color(0xFF61E4FF), Color(0xFFB5E04A)),
                start = s,
                end = e
            ),
            start = s,
            end = e,
            strokeWidth = 2f + t * 14f,
            cap = StrokeCap.Round,
            alpha = t.coerceIn(0f, 1f)
        )
    }
}

/** Twinkling four-point stars used on the #1 artist card. */
@Composable
fun SparkleOverlay(modifier: Modifier = Modifier) {
    val infinite = rememberInfiniteTransition(label = "sparkle")
    val t by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "sparkleT"
    )
    val stars = remember {
        listOf(
            Triple(0.10f, 0.14f, 26f), Triple(0.88f, 0.10f, 18f), Triple(0.04f, 0.46f, 20f),
            Triple(0.93f, 0.40f, 34f), Triple(0.12f, 0.82f, 16f), Triple(0.80f, 0.88f, 24f),
            Triple(0.50f, 0.95f, 14f), Triple(0.30f, 0.06f, 12f)
        )
    }
    Canvas(modifier = modifier) {
        stars.forEachIndexed { i, (sx, sy, sr) ->
            val a = 0.25f + 0.75f * abs(sin(t * PI.toFloat() + i))
            val r = sr * (0.6f + 0.4f * a) * (size.width / 360f)
            drawSparkle(Offset(sx * size.width, sy * size.height), r, Color(0xFF8FD8FF).copy(alpha = a))
        }
    }
}

private fun DrawScope.drawSparkle(c: Offset, r: Float, color: Color) {
    val i = r * 0.18f
    val p = Path().apply {
        moveTo(c.x, c.y - r)
        lineTo(c.x + i, c.y - i)
        lineTo(c.x + r, c.y)
        lineTo(c.x + i, c.y + i)
        lineTo(c.x, c.y + r)
        lineTo(c.x - i, c.y + i)
        lineTo(c.x - r, c.y)
        lineTo(c.x - i, c.y - i)
        close()
    }
    drawPath(p, color)
}
