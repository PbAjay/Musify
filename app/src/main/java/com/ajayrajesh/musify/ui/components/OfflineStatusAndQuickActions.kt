package com.ajayrajesh.musify.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ajayrajesh.musify.player.SavedPlaybackSession
import com.ajayrajesh.musify.ui.theme.MusifyAccent
import com.ajayrajesh.musify.ui.theme.MusifyEmerald
import com.ajayrajesh.musify.ui.theme.MusifySurface
import com.ajayrajesh.musify.ui.theme.MusifySurfaceElevated
import com.ajayrajesh.musify.ui.theme.MusifyTextMuted
import com.ajayrajesh.musify.ui.theme.MusifyVioletGlow
import java.util.Calendar

/**
 * Clean-room OpenSpot-inspired Dynamic Greeting, Offline Banner & Quick Actions Bar,
 * paired with Levyra's 1-tap Smart Resume Card.
 */
object DynamicGreetingProvider {
    private val lateNightQuotes = listOf(
        "The stars are playing their own melody tonight.",
        "Moonlight and melodies — ease into the night.",
        "Soft frequencies for late-night focus.",
        "A quiet night deserves a warm playlist."
    )

    fun greetingForHour(hour24: Int, listenerName: String): Pair<String, String> {
        val name = listenerName.trim().takeIf { it.isNotBlank() && !it.equals("Listener", ignoreCase = true) }
        val suffix = if (name != null) ", $name" else ""
        return when (hour24) {
            in 5..11 -> "Good morning$suffix" to "Fresh energy for your morning queue"
            in 12..16 -> "Good afternoon$suffix" to "Keep the afternoon rhythm flowing"
            in 17..21 -> "Good evening$suffix" to "Unwind with your evening favorites"
            else -> "Late night session$suffix" to lateNightQuotes[hour24 % lateNightQuotes.size]
        }
    }
}

@Composable
fun OfflineStatusBanner(
    onOpenDownloads: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(Color(0xFF2B1C06))
            .border(1.dp, Color(0xFF6B470A))
            .clickable { onOpenDownloads() }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
            Icon(Icons.Rounded.WifiOff, contentDescription = null, tint = Color(0xFFFFD18A), modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                text = "You're offline — local & downloaded music is ready",
                color = Color(0xFFFFD18A),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        Text("Library", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun OpenSpotGreetingAndQuickActions(
    listenerName: String,
    likedCount: Int,
    downloadCount: Int,
    onShuffleLiked: () -> Unit,
    onOpenExplore: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val (title, subtitle) = remember(listenerName) {
        val hr = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        DynamicGreetingProvider.greetingForHour(hr, listenerName)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column {
            Text(title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
            Text(subtitle, color = MusifyTextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            QuickActionChip(
                icon = Icons.Rounded.Shuffle,
                label = if (likedCount > 0) "Shuffle Liked ($likedCount)" else "Shuffle Mix",
                accent = MusifyEmerald,
                modifier = Modifier.weight(1f),
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onShuffleLiked()
                }
            )
            QuickActionChip(
                icon = Icons.Rounded.DownloadDone,
                label = "Offline ($downloadCount)",
                accent = MusifyVioletGlow,
                modifier = Modifier.weight(1f),
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onOpenExplore()
                }
            )
            QuickActionChip(
                icon = Icons.Rounded.LibraryMusic,
                label = "Studio",
                accent = MusifyAccent,
                modifier = Modifier.weight(0.78f),
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onOpenSettings()
                }
            )
        }
    }
}

@Composable
private fun QuickActionChip(
    icon: ImageVector,
    label: String,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(MusifySurface)
            .border(1.dp, accent.copy(alpha = 0.30f), RoundedCornerShape(14.dp))
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun SmartResumeBannerCard(
    session: SavedPlaybackSession,
    onResume: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(
                Brush.horizontalGradient(
                    listOf(MusifyAccent.copy(alpha = 0.24f), MusifySurfaceElevated)
                )
            )
            .border(1.dp, MusifyVioletGlow.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
            .clickable { onResume() }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Rounded.History, contentDescription = null, tint = MusifyEmerald, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text("SMART RESUME • ${session.contextLabel.uppercase()}", color = MusifyEmerald, fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.8.sp)
            Text(
                text = "${session.currentSong.title} — ${session.currentSong.artist}",
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(MusifyEmerald),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.PlayArrow, contentDescription = "Resume", tint = Color.Black, modifier = Modifier.size(22.dp))
        }
    }
}
