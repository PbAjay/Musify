package com.ajayrajesh.musify.ui.wrapped

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ajayrajesh.musify.model.WrappedArtistItem
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private val Lavender = Color(0xFFB9B2FF)
private val HoloBrush = Brush.linearGradient(
    listOf(
        Color(0xFFF4F4FF), Color(0xFFB9F2F0), Color(0xFFF7C6E8),
        Color(0xFFC9C3FF), Color(0xFFEFFFF9), Color(0xFFF7D9B8)
    )
)

/** "Your Top 5 Artists — Trading Card Pack". Swipe (or tap) to rip it open. */
@Composable
fun TradingCardPack(
    year: Int,
    onRipped: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val offsetX = remember { Animatable(0f) }
    val fade = remember { Animatable(1f) }
    var ripping by remember { mutableStateOf(false) }

    fun rip() {
        if (ripping) return
        ripping = true
        scope.launch {
            launch { fade.animateTo(0f, tween(420)) }
            offsetX.animateTo(900f, tween(420))
            onRipped()
        }
    }

    Column(
        modifier = modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(0.72f)
                .aspectRatio(0.7f)
                .offset { IntOffset(offsetX.value.roundToInt(), 0) }
                .graphicsLayer { this.alpha = fade.value }
                .clip(RoundedCornerShape(4.dp))
                .background(HoloBrush)
                .pointerInput(Unit) {
                    detectTapGestures(onTap = { rip() })
                }
                .pointerInput(Unit) {
                    var total = 0f
                    detectHorizontalDragGestures(
                        onDragEnd = { if (total > 120f) rip(); total = 0f },
                        onDragCancel = { total = 0f }
                    ) { _, dx -> total += dx }
                }
        ) {
            Text(
                text = "Your\nTop 5\nArtists",
                color = Color.Black,
                fontSize = 54.sp,
                lineHeight = 52.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = (-2).sp,
                modifier = Modifier.align(Alignment.CenterStart).padding(start = 16.dp)
            )
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .width(34.dp)
                    .fillMaxHeight(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "$year WRAPPED",
                    color = Color.Black,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = (-0.5).sp,
                    maxLines = 1,
                    modifier = Modifier.requiredWidth(220.dp).rotate(90f)
                )
            }
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 16.dp, bottom = 14.dp, end = 46.dp)
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("TRADING CARD PACK", color = Color.Black, fontSize = 11.sp, fontWeight = FontWeight.Black)
                Text("#1-5", color = Color.Black, fontSize = 11.sp, fontWeight = FontWeight.Black)
            }
        }
        Spacer(Modifier.height(28.dp))
        Text(
            text = "Swipe to rip open\n*crinkle crinkle*",
            color = Color.White.copy(alpha = 0.75f),
            fontSize = 12.sp,
            textAlign = TextAlign.Center
        )
    }
}

private fun ordinal(n: Int): String = when (n) {
    1 -> "1ST"; 2 -> "2ND"; 3 -> "3RD"; else -> "${n}TH"
}

private data class CardPalette(val body: List<Color>, val strip: List<Color>, val dark: Boolean)

private fun paletteFor(rank: Int): CardPalette = when (rank) {
    1 -> CardPalette(
        body = listOf(Color(0xFF2A2A30), Color(0xFF17171B)),
        strip = listOf(Color(0xFF8FA8FF), Color(0xFFB9B2FF), Color(0xFFF2C46F)),
        dark = true
    )
    2 -> CardPalette(
        body = listOf(Color(0xFF1B1B20), Color(0xFF0F0F12)),
        strip = listOf(Color(0xFF6C5CE7), Color(0xFFB9B2FF), Color(0xFFF2C46F)),
        dark = true
    )
    else -> CardPalette(
        body = listOf(Color(0xFFF2CE8A), Color(0xFF9D9CF5), Color(0xFF5A4DD6)),
        strip = listOf(Color(0xFFF2CE8A), Color(0xFF8FA8FF), Color(0xFF5A4DD6)),
        dark = false
    )
}

/**
 * One artist trading card with a front and a back. Tap to flip.
 * Front: portrait + share of your plays. Back: first stream, tracks, days, listening power.
 */
@Composable
fun ArtistTradingCard(
    artist: WrappedArtistItem,
    rank: Int,
    year: Int,
    flipped: Boolean,
    modifier: Modifier = Modifier
) {
    val rotation by animateFloatAsState(
        targetValue = if (flipped) 180f else 0f,
        animationSpec = tween(520),
        label = "cardFlip"
    )
    val density = LocalDensity.current.density
    val pal = paletteFor(rank)

    Box(
        modifier = modifier
            .graphicsLayer {
                rotationY = rotation
                cameraDistance = 14f * density
            }
    ) {
        // soft stacked "deck" shadow behind the card
        Box(
            modifier = Modifier
                .fillMaxSize()
                .offset(x = 8.dp, y = 8.dp)
                .clip(RoundedCornerShape(topStart = 64.dp, topEnd = 12.dp, bottomEnd = 12.dp, bottomStart = 12.dp))
                .background(Color(0x55F2C46F))
        )
        val shape = RoundedCornerShape(topStart = 64.dp, topEnd = 12.dp, bottomEnd = 12.dp, bottomStart = 12.dp)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(shape)
                .background(Brush.linearGradient(pal.body))
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .width(36.dp)
                    .fillMaxHeight()
                    .background(Brush.verticalGradient(pal.strip)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "$year WRAPPED   ${ordinal(rank)} TOP ARTIST",
                    color = if (pal.dark) Color.White else Color.Black,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Black,
                    maxLines = 1,
                    modifier = Modifier.requiredWidth(260.dp).rotate(90f)
                )
                Text(
                    text = artist.listeningPower.toString(),
                    color = if (pal.dark) Color.White else Color.Black,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Black,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp)
                )
            }

            if (rotation <= 90f) {
                CardFront(artist, pal.dark, Modifier.fillMaxSize().padding(end = 36.dp))
            } else {
                CardBack(artist, Modifier.fillMaxSize().padding(end = 36.dp).graphicsLayer { rotationY = 180f })
            }
        }
    }
}

@Composable
private fun CardFront(artist: WrappedArtistItem, dark: Boolean, modifier: Modifier) {
    val ink = if (dark) Color(0xFFEAF2FF) else Color(0xFFF4F2FF)
    Column(
        modifier = modifier.padding(start = 18.dp, top = 22.dp, bottom = 16.dp, end = 12.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            if (artist.artworkUrl.isNotBlank()) {
                AsyncImage(
                    model = artist.artworkUrl,
                    contentDescription = artist.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth(0.78f)
                        .aspectRatio(1f)
                        .clip(CircleShape)
                        .border(3.dp, Color(0xFFD7D9E8), CircleShape)
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.78f)
                        .aspectRatio(1f)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.12f))
                )
            }
        }
        Column {
            Text(
                text = artist.name,
                color = ink,
                fontSize = 36.sp,
                lineHeight = 34.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = (-1.5).sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(10.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(ink.copy(alpha = 0.35f)))
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                CardStat("SHARE OF PLAYS", formatPercent(artist.sharePercent), ink)
                CardStat("TOTAL PLAYS", artist.playCount.toString(), ink)
            }
        }
    }
}

@Composable
private fun CardBack(artist: WrappedArtistItem, modifier: Modifier) {
    val ink = Color(0xFFF4F2FF)
    val dateFmt = remember { SimpleDateFormat("d MMM", Locale.getDefault()) }
    Column(
        modifier = modifier.padding(start = 18.dp, top = 40.dp, bottom = 16.dp, end = 12.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = artist.name,
            color = ink,
            fontSize = 36.sp,
            lineHeight = 34.sp,
            fontWeight = FontWeight.Black,
            letterSpacing = (-1.5).sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Column {
            Box(Modifier.fillMaxWidth().height(1.dp).background(ink.copy(alpha = 0.35f)))
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth()) {
                Box(Modifier.weight(1f)) {
                    CardStat(
                        "FIRST STREAM",
                        if (artist.firstStreamMs > 0) dateFmt.format(Date(artist.firstStreamMs)) else "-",
                        ink
                    )
                }
                Box(Modifier.weight(1f)) { CardStat("TRACKS PLAYED", artist.trackCount.toString(), ink) }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth()) {
                Box(Modifier.weight(1f)) { CardStat("DAYS LISTENED", artist.daysListened.toString(), ink) }
                Box(Modifier.weight(1f)) { CardStat("LISTENING POWER", "${artist.listeningPower}/1000", ink) }
            }
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (artist.topSongArtUrl.isNotBlank()) {
                    AsyncImage(
                        model = artist.topSongArtUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(38.dp).clip(RoundedCornerShape(3.dp))
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Column {
                    Text("TOP SONG", color = ink.copy(alpha = 0.75f), fontSize = 8.sp, fontWeight = FontWeight.Bold)
                    Text(
                        artist.topSongTitle.ifBlank { "-" },
                        color = ink,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Black,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun CardStat(label: String, value: String, ink: Color) {
    Column {
        Text(label, color = ink.copy(alpha = 0.78f), fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.3.sp)
        Text(value, color = ink, fontSize = 18.sp, fontWeight = FontWeight.Black)
    }
}

private fun formatPercent(p: Float): String =
    if (p >= 10f) "${p.roundToInt()}%" else String.format(Locale.US, "%.1f%%", p)

/**
 * Cards come out #5 first and finish on #1. Tap flips, swiping right moves to the next card.
 * [onShown] is called each time a new artist card becomes visible; [onFinished] after #1.
 */
@Composable
fun ArtistCardDeck(
    artists: List<WrappedArtistItem>,
    year: Int,
    onShown: (WrappedArtistItem) -> Unit,
    onFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ranked = remember(artists) { artists.take(5) }
    if (ranked.isEmpty()) return
    // position 0 shows the lowest rank first (#5 ... #1)
    var position by remember { mutableIntStateOf(0) }
    var flipped by remember { mutableStateOf(false) }
    val rankIndex = ranked.size - 1 - position           // index into ranked (0 = #1)
    val artist = ranked[rankIndex]
    val rank = rankIndex + 1

    LaunchedEffect(position) {
        flipped = false
        onShown(artist)
    }

    fun next() {
        if (position + 1 < ranked.size) position++ else onFinished()
    }

    Box(modifier = modifier.fillMaxSize()) {
    if (rank == 1) SparkleOverlay(Modifier.fillMaxSize())
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = if (rank == 1) "Your top artist" else "#$rank",
            color = Lavender,
            fontSize = if (rank == 1) 22.sp else 18.sp,
            fontWeight = FontWeight.Black
        )
        if (rank == 1) {
            Text(
                text = "${artist.playCount} plays • ${formatPercent(artist.sharePercent)} of your listening",
                color = Lavender.copy(alpha = 0.7f),
                fontSize = 11.sp
            )
        }
        Spacer(Modifier.height(18.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth(0.80f)
                .aspectRatio(0.76f)
                .pointerInput(position) {
                    detectTapGestures(onTap = { flipped = !flipped })
                }
                .pointerInput(position) {
                    var total = 0f
                    detectHorizontalDragGestures(
                        onDragEnd = { if (total > 100f) next(); total = 0f },
                        onDragCancel = { total = 0f }
                    ) { _, dx -> total += dx }
                }
        ) {
            ArtistTradingCard(
                artist = artist,
                rank = rank,
                year = year,
                flipped = flipped,
                modifier = Modifier.fillMaxSize()
            )
        }
        Spacer(Modifier.height(26.dp))
        Text(
            text = "Tap to flip\nSwipe right for next",
            color = Color.White.copy(alpha = 0.6f),
            fontSize = 12.sp,
            textAlign = TextAlign.Center
        )
    }
    }
}
