package com.ajayrajesh.musify.ui.components

import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ajayrajesh.musify.R
import com.ajayrajesh.musify.christmas.ChristmasSeasonManager
import com.ajayrajesh.musify.christmas.ChristmasSnowfallOverlay
import com.ajayrajesh.musify.christmas.rememberIsChristmasActive
import com.ajayrajesh.musify.ui.theme.MusifyAccent
import com.ajayrajesh.musify.ui.theme.MusifyMagenta

@Composable
fun SplashScreen() {
    val context = LocalContext.current
    val isChristmas = rememberIsChristmasActive()
    val xmasLogoId = remember(isChristmas) {
        if (isChristmas) ChristmasSeasonManager.resolveDrawableId(context, "christmas_musify_logo") else 0
    }

    val scaleAnim = remember { Animatable(0.75f) }
    val alphaAnim = remember { Animatable(0f) }

    LaunchedEffect(Unit) { scaleAnim.animateTo(1f, tween(700, easing = FastOutSlowInEasing)) }
    LaunchedEffect(Unit) { alphaAnim.animateTo(1f, tween(600)) }

    val pulse = rememberInfiniteTransition(label = "splash")
    val glowScale by pulse.animateFloat(0.88f, 1.18f, infiniteRepeatable(tween(1350, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "glow")
    val b1 by pulse.animateFloat(8f, 26f, infiniteRepeatable(tween(420), RepeatMode.Reverse), label = "b1")
    val b2 by pulse.animateFloat(22f, 10f, infiniteRepeatable(tween(360), RepeatMode.Reverse), label = "b2")
    val b3 by pulse.animateFloat(12f, 28f, infiniteRepeatable(tween(480), RepeatMode.Reverse), label = "b3")
    val b4 by pulse.animateFloat(24f, 9f, infiniteRepeatable(tween(400), RepeatMode.Reverse), label = "b4")
    val b5 by pulse.animateFloat(10f, 22f, infiniteRepeatable(tween(450), RepeatMode.Reverse), label = "b5")

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF070210))
            .clickable(indication = null, interactionSource = remember { MutableInteractionSource() }, onClick = {}),
        contentAlignment = Alignment.Center
    ) {
        if (isChristmas) {
            ChristmasSnowfallOverlay(modifier = Modifier.fillMaxSize())
        }

        Box(
            modifier = Modifier
                .size(280.dp)
                .scale(glowScale)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        if (isChristmas) {
                            listOf(Color(0x44FFD166), Color(0x448B5CF6), Color.Transparent)
                        } else {
                            listOf(Color(0x558B5CF6), Color(0x229333EA), Color.Transparent)
                        }
                    )
                )
        )

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.scale(scaleAnim.value).alpha(alphaAnim.value)
        ) {
            Image(
                painter = painterResource(id = if (xmasLogoId != 0) xmasLogoId else R.drawable.ic_musify_brand_logo),
                contentDescription = "Musify Logo",
                modifier = Modifier.size(164.dp).clip(RoundedCornerShape(36.dp))
            )

            Spacer(Modifier.height(30.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.height(30.dp)
            ) {
                listOf(b1, b2, b3, b4, b5).forEachIndexed { idx, h ->
                    Box(
                        modifier = Modifier
                            .width(4.dp)
                            .height(h.dp)
                            .clip(RoundedCornerShape(50))
                            .background(if (idx % 2 == 0) MusifyAccent else MusifyMagenta)
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            Text(
                text = if (isChristmas) "TUNING YOUR CHRISTMAS AUDIO..." else "TUNING YOUR AUDIO...",
                color = if (isChristmas) Color(0xCCFFE599) else Color.White.copy(alpha = 0.55f),
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 2.2.sp
            )
        }
    }
}
