package com.ajayrajesh.musify.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ajayrajesh.musify.model.Playlist
import com.ajayrajesh.musify.model.Song
import com.ajayrajesh.musify.ui.theme.MusifyAccent
import com.ajayrajesh.musify.ui.theme.MusifyBackground
import com.ajayrajesh.musify.ui.theme.MusifyMagenta
import com.ajayrajesh.musify.ui.theme.MusifySurface
import com.ajayrajesh.musify.ui.theme.MusifySurfaceElevated
import com.ajayrajesh.musify.ui.theme.MusifyTextMuted
import com.ajayrajesh.musify.viewmodel.MusifyViewModel

@Composable
fun LibraryScreen(
    vm: MusifyViewModel,
    onOpenPlayer: () -> Unit
) {
    val likedSongs by vm.likedSongs.collectAsState()
    val playlists by vm.playlists.collectAsState()
    val history by vm.history.collectAsState()
    val tasteProfile by vm.tasteProfile.collectAsState()

    val recentSongs = remember(history) {
        history.map { it.song }.distinctBy { it.id }.take(12)
    }

    var showCreateDialog by remember { mutableStateOf(false) }
    var newPlaylistName by remember { mutableStateOf("") }
    var openedPlaylist by remember { mutableStateOf<Playlist?>(null) }
    var showLikedView by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MusifyBackground)
            .statusBarsPadding()
            .padding(horizontal = 16.dp)
    ) {
        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = when {
                    showLikedView -> "Liked Songs"
                    openedPlaylist != null -> openedPlaylist!!.name
                    else -> "Your Library"
                },
                color = Color.White,
                fontSize = 26.sp,
                fontWeight = FontWeight.ExtraBold
            )

            if (showLikedView || openedPlaylist != null) {
                TextButton(onClick = {
                    showLikedView = false
                    openedPlaylist = null
                }) {
                    Text("Back", color = MusifyAccent, fontWeight = FontWeight.Bold)
                }
            } else {
                IconButton(onClick = { showCreateDialog = true }) {
                    Icon(Icons.Rounded.Add, contentDescription = "New Playlist", tint = Color.White)
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        when {
            showLikedView -> {
                if (likedSongs.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("Tap the heart on any song to save it here.", color = MusifyTextMuted)
                    }
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 24.dp)
                    ) {
                        items(likedSongs) { song ->
                            SongResultRow(
                                song = song,
                                isLiked = true,
                                onLikeClick = { vm.toggleLike(song) },
                                onClick = {
                                    vm.playSong(song, likedSongs)
                                    onOpenPlayer()
                                }
                            )
                        }
                    }
                }
            }
            openedPlaylist != null -> {
                val livePl = playlists.firstOrNull { it.id == openedPlaylist!!.id }
                val plSongs = livePl?.songs ?: emptyList()
                if (plSongs.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            "This playlist is empty. Open any playing song and tap '+' to add tracks.",
                            color = MusifyTextMuted
                        )
                    }
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 24.dp)
                    ) {
                        items(plSongs) { song ->
                            SongResultRow(
                                song = song,
                                isLiked = likedSongs.any { it.id == song.id },
                                onLikeClick = { vm.toggleLike(song) },
                                onClick = {
                                    vm.playSong(song, plSongs)
                                    onOpenPlayer()
                                }
                            )
                        }
                    }
                }
            }
            else -> {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    // Liked Songs Card with real cover art collage when songs exist
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(
                                    Brush.horizontalGradient(listOf(MusifyAccent, MusifyMagenta))
                                )
                                .clickable { showLikedView = true }
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (likedSongs.isNotEmpty()) {
                                PlaylistArtworkCollage(songs = likedSongs, size = 54.dp)
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(54.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(Color.White.copy(alpha = 0.18f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Favorite,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(28.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(14.dp))
                            Column {
                                Text(
                                    "Liked Songs",
                                    color = Color.White,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 18.sp
                                )
                                Text(
                                    "${likedSongs.size} songs saved",
                                    color = Color.White.copy(alpha = 0.88f),
                                    fontSize = 13.sp
                                )
                            }
                        }
                    }

                    // Recently Played Visual Artwork Strip
                    if (recentSongs.isNotEmpty()) {
                        item {
                            Column {
                                Text(
                                    "Recently Played",
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 17.sp
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    items(recentSongs) { song ->
                                        Column(
                                            modifier = Modifier
                                                .width(114.dp)
                                                .clickable {
                                                    vm.playSong(song, recentSongs)
                                                    onOpenPlayer()
                                                }
                                        ) {
                                            AsyncImage(
                                                model = song.thumbnailUrl,
                                                contentDescription = song.title,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier
                                                    .size(114.dp)
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(MusifySurface)
                                            )
                                            Spacer(modifier = Modifier.height(6.dp))
                                            Text(
                                                text = song.title,
                                                color = Color.White,
                                                fontWeight = FontWeight.SemiBold,
                                                fontSize = 13.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = song.artist,
                                                color = MusifyTextMuted,
                                                fontSize = 11.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Personal AI Taste DNA Card
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(MusifySurface)
                                .padding(16.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = MusifyMagenta)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    "Your Personal AI Taste DNA",
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                "Total Plays: ${tasteProfile.totalPlays} • Time Listened: ${tasteProfile.totalMinutesListened} min",
                                color = MusifyTextMuted,
                                fontSize = 13.sp
                            )
                            if (tasteProfile.topArtists.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    "Top Artists: ${tasteProfile.topArtists.take(4).joinToString(", ") { it.first }}",
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }

                    item {
                        Text(
                            "Playlists (${playlists.size})",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp
                        )
                    }

                    if (playlists.isEmpty()) {
                        item {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(MusifySurface)
                                    .clickable { showCreateDialog = true }
                                    .padding(20.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("Tap + to create your first playlist", color = MusifyTextMuted)
                            }
                        }
                    } else {
                        items(playlists) { pl ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(MusifySurface)
                                    .clickable { openedPlaylist = pl }
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                PlaylistArtworkCollage(songs = pl.songs, size = 56.dp)
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(pl.name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                    Text("${pl.songs.size} tracks", color = MusifyTextMuted, fontSize = 12.sp)
                                }
                                IconButton(onClick = { vm.deletePlaylist(pl.id) }) {
                                    Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = MusifyTextMuted)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            containerColor = MusifySurface,
            title = { Text("Create Playlist", color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = newPlaylistName,
                    onValueChange = { newPlaylistName = it },
                    label = { Text("Playlist Name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.createPlaylist(newPlaylistName)
                    newPlaylistName = ""
                    showCreateDialog = false
                }) {
                    Text("Create", color = MusifyAccent, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) {
                    Text("Cancel", color = MusifyTextMuted)
                }
            }
        )
    }
}

@Composable
private fun PlaylistArtworkCollage(songs: List<Song>, size: Dp) {
    val urls = songs.mapNotNull { it.thumbnailUrl.takeIf { url -> url.isNotBlank() } }.distinct()
    val shape = RoundedCornerShape(12.dp)

    when {
        urls.size >= 4 -> {
            val half = size / 2
            Column(
                modifier = Modifier
                    .size(size)
                    .clip(shape)
                    .background(MusifySurfaceElevated)
            ) {
                Row {
                    AsyncImage(model = urls[0], contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(half))
                    AsyncImage(model = urls[1], contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(half))
                }
                Row {
                    AsyncImage(model = urls[2], contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(half))
                    AsyncImage(model = urls[3], contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(half))
                }
            }
        }
        urls.isNotEmpty() -> {
            AsyncImage(
                model = urls.first(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(size)
                    .clip(shape)
                    .background(MusifySurfaceElevated)
            )
        }
        else -> {
            Box(
                modifier = Modifier
                    .size(size)
                    .clip(shape)
                    .background(MusifySurfaceElevated),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = MusifyAccent)
            }
        }
    }
}
