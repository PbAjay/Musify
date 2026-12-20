package com.ajayrajesh.musify.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ajayrajesh.musify.ai.VibeMoodPreset
import com.ajayrajesh.musify.ui.theme.MusifyEmerald
import com.ajayrajesh.musify.ui.theme.MusifySurface
import com.ajayrajesh.musify.ui.theme.MusifySurfaceElevated
import com.ajayrajesh.musify.ui.theme.MusifyTextMuted
import com.ajayrajesh.musify.ui.theme.MusifyVioletGlow
import com.ajayrajesh.musify.viewmodel.MusifyViewModel

private data class PaletteAction(
    val id: String,
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val onRun: () -> Unit
)

/**
 * Obsidian Glass 2.0 Quick Command Palette (inspired by Wora's `command.tsx`).
 * Lets you jump straight to any screen, launch a Vibe Mood Radio, toggle Skip Silence,
 * run TLS/DNS diagnostics, or play a liked track in one tap.
 */
@Composable
fun MusifyCommandPalette(
    vm: MusifyViewModel,
    onDismiss: () -> Unit,
    onNavigateTab: (Int) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenStats: () -> Unit,
    onOpenPlayer: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val likedSongs by vm.likedSongs.collectAsStateWithLifecycle()
    val skipSilence by vm.skipSilenceEnabled.collectAsStateWithLifecycle()

    val baseActions = remember(skipSilence) {
        buildList {
            add(PaletteAction("nav_search", "Jump to Search & Explore", "Find songs, artists & links", Icons.Rounded.Search) {
                onDismiss(); onNavigateTab(1)
            })
            add(PaletteAction("nav_library", "Open Your Library", "Playlists, folders & offline downloads", Icons.Rounded.LibraryMusic) {
                onDismiss(); onNavigateTab(2)
            })
            add(PaletteAction("nav_stats", "Open Listening Stats & Wrapped", "Story Wrapped & Time Machine", Icons.Rounded.AutoAwesome) {
                onDismiss(); onOpenStats()
            })
            add(PaletteAction("nav_settings", "Open Studio DSP & Settings", "AutoEQ, Crossfeed, Limiter & Privacy", Icons.Rounded.Settings) {
                onDismiss(); onOpenSettings()
            })
            add(PaletteAction("act_skip_silence", if (skipSilence) "Turn Skip Silence OFF" else "Turn Skip Silence ON", "Media3 dead-air trimmer", Icons.Rounded.GraphicEq) {
                vm.setSkipSilenceEnabled(!skipSilence); onDismiss()
            })
            add(PaletteAction("act_diag", "Run Stream Network Diagnostics", "Test DNS & TLS/SNI routes locally", Icons.Rounded.NetworkCheck) {
                vm.runStreamNetworkDiagnostics(); onDismiss()
            })
            VibeMoodPreset.entries.forEach { mood ->
                add(PaletteAction("vibe_${mood.name}", "Start Vibe Radio: ${mood.label}", mood.subtitle, Icons.Rounded.AutoAwesome) {
                    vm.launchVibeRadioMood(mood); onDismiss(); onOpenPlayer()
                })
            }
        }
    }

    val q = query.trim().lowercase()
    val filteredActions = remember(q, baseActions) {
        if (q.isEmpty()) baseActions
        else baseActions.filter { it.title.lowercase().contains(q) || it.subtitle.lowercase().contains(q) }
    }
    val matchingSongs = remember(q, likedSongs) {
        if (q.length < 2) emptyList()
        else likedSongs.filter {
            it.title.lowercase().contains(q) || it.artist.lowercase().contains(q)
        }.take(6)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.74f))
            .clickable { onDismiss() }
            .padding(horizontal = 16.dp, vertical = 56.dp),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .obsidianGlass2Surface(
                    tintColor = MusifySurface,
                    accentRim = MusifyVioletGlow,
                    cornerRadius = 22.dp,
                    surfaceAlpha = 0.94f
                )
                .clickable(enabled = false) { }
                .padding(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Quick Command Palette", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold)
                IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White)
                }
            }
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Type a command, Vibe mood, or liked song...") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))

            LazyColumn(
                modifier = Modifier.fillMaxWidth().height(360.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(matchingSongs, key = { "song_${it.id}" }) { song ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MusifySurfaceElevated)
                            .clickable {
                                vm.playSong(song, likedSongs, contextLabel = "Quick Command")
                                onDismiss()
                                onOpenPlayer()
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = MusifyEmerald, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(song.title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(song.artist, color = MusifyTextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                items(filteredActions, key = { it.id }) { act ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White.copy(alpha = 0.05f))
                            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(12.dp))
                            .clickable { act.onRun() }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(act.icon, contentDescription = null, tint = MusifyVioletGlow, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(act.title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(act.subtitle, color = MusifyTextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}
