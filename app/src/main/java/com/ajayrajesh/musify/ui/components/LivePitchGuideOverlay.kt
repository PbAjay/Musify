package com.ajayrajesh.musify.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ajayrajesh.musify.audio.pitch.BasicPitchConstants
import com.ajayrajesh.musify.audio.pitch.PitchPhaseBridge

/**
 * Obsidian Glass 2.0 Live Pitch & Key Guide Strip for Musify v1.6.0.
 *
 * - Displays detected note (`C4`, `A4`), estimated musical key (`C Major`), and a compact
 *   12-pitch-class chroma strip.
 * - Registers with [PitchPhaseBridge] only while visible (0% idle CPU when closed).
 */
@Composable
fun LivePitchGuideOverlay(
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    DisposableEffect(Unit) {
        PitchPhaseBridge.registerConsumer()
        onDispose {
            PitchPhaseBridge.unregisterConsumer()
        }
    }

    val snap by PitchPhaseBridge.snapshot.collectAsState()
    val chroma = snap.chroma12
    val maxChroma = (chroma.maxOrNull() ?: 1f).coerceAtLeast(0.01f)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .obsidianGlass2Surface(
                tintColor = Color(0xFF10101B),
                accentRim = accentColor,
                cornerRadius = 18.dp
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "LIVE PITCH & KEY GUIDE",
                    color = accentColor,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.1.sp
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "${snap.dominantNoteName}  •  ${if (snap.dominantFreqHz > 0f) "%.1f Hz".format(snap.dominantFreqHz) else "Listening"}",
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(accentColor.copy(alpha = 0.22f))
                    .border(1.dp, accentColor.copy(alpha = 0.55f), RoundedCornerShape(50))
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = snap.detectedKey,
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        // 12-note chroma histogram strip (C .. B)
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
        ) {
            val count = 12
            val gap = 4.dp.toPx()
            val barW = ((size.width - gap * (count - 1)) / count).coerceAtLeast(2f)
            val activePc = if (snap.dominantMidi >= 0) snap.dominantMidi % 12 else -1
            for (i in 0 until count) {
                val norm = (chroma.getOrElse(i) { 0f } / maxChroma).coerceIn(0.08f, 1f)
                val barH = size.height * norm
                val x = i * (barW + gap)
                val y = size.height - barH
                val col = if (i == activePc) accentColor else Color.White.copy(alpha = 0.30f)
                drawRoundRect(
                    color = col,
                    topLeft = Offset(x, y),
                    size = Size(barW, barH),
                    cornerRadius = CornerRadius(barW * 0.4f, barW * 0.4f)
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            BasicPitchConstants.NOTE_NAMES.forEach { n ->
                Text(
                    text = n,
                    color = Color.White.copy(alpha = 0.50f),
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}
