package com.ajayrajesh.musify.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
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
import com.ajayrajesh.musify.model.WrappedPeriod
import com.ajayrajesh.musify.ui.theme.MusifyAccent
import com.ajayrajesh.musify.ui.theme.MusifyBackground
import com.ajayrajesh.musify.ui.theme.MusifyEmerald
import com.ajayrajesh.musify.ui.theme.MusifyMagenta
import com.ajayrajesh.musify.ui.theme.MusifySurface
import com.ajayrajesh.musify.ui.theme.MusifySurfaceElevated
import com.ajayrajesh.musify.ui.theme.MusifyTextMuted
import com.ajayrajesh.musify.viewmodel.MusifyViewModel

@Composable
fun LibraryScreen(
    vm: MusifyViewModel,
    onOpenPlayer: () -> Unit,
    onOpenWrapped: (WrappedPeriod) -> Unit
) {
    val likedSongs by vm.likedSongs.collectAsState()
    val playlists by vm.playlists.collectAsState()
    val history by vm.history.collectAsState()
    val tasteProfile by vm.tasteProfile.collectAsState()

    var showCreateDialog by remember { mutableStateOf(false) }
    var newPlaylistName by remember { mutableStateOf("") }
    var openedPlaylist by remember { mutableStateOf<Playlist?>(null) }
    var showLikedView by remember { mutableStateOf(false) }

    val recentPlayed = remember(history) {
        history.map { it.song }.distinctBy { it.id }.take(12)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MusifyBackground)
            .statusBarsPadding()
            .padding(horizontal = 16.dp)
    ) {
        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (showLikedView || openedPlaylist != null) {
                    IconButton(onClick = {
                        showLikedView = false
                        openedPlaylist = null
                    }) {
                        Icon(Icons.Rounded.ArrowBack, contentDescription = "Back", tint = Color.White)
                    }
                }
                Text(
                    text = when {
                        showLikedView -> "Liked Songs"
                        openedPlaylist != null -> openedPlaylist!!.name
                        else -> "Your Library"
                    },
                    color = Color.White,
                    fontSize = 25.sp,
                    fontWeight = FontWeight.Black,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (!showLikedView && openedPlaylist == null) {
                IconButton(onClick = { showCreateDialog = true }) {
                    Icon(Icons.Rounded.Add, contentDescription = "New Playlist", tint = Color.White, modifier = Modifier.size(28.dp))
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        when {
            showLikedView -> {
                PlaylistDetailView(
                    title = "Liked Songs",
                    subtitle = "${likedSongs.size} saved tracks",
                    songs = likedSongs,
                    likedSongs = likedSongs,
                    isLikedCollection = true,
                    onPlayAll = {
                        if (likedSongs.isNotEmpty()) {
                            vm.playSong(likedSongs.first(), likedSongs, contextLabel = "Liked Songs")
                            onOpenPlayer()
                        }
                    },
                    onPlaySong = { song ->
                        vm.playSong(song, likedSongs, contextLabel = "Liked Songs")
                        onOpenPlayer()
                    },
                    onToggleLike = { vm.toggleLike(it) }
                )
            }
            openedPlaylist != null -> {
                val livePl = playlists.firstOrNull { it.id == openedPlaylist!!.id }
                val plSongs = livePl?.songs ?: emptyList()
                PlaylistDetailView(
                    title = livePl?.name ?: openedPlaylist!!.name,
                    subtitle = "${plSongs.size} tracks",
                    songs = plSongs,
                    likedSongs = likedSongs,
                    isLikedCollection = false,
                    onPlayAll = {
                        if (plSongs.isNotEmpty()) {
                            vm.playSong(plSongs.first(), plSongs, contextLabel = livePl?.name ?: "Playlist")
                            onOpenPlayer()
                        }
                    },
                    onPlaySong = { song ->
                        vm.playSong(song, plSongs, contextLabel = livePl?.name ?: "Playlist")
                        onOpenPlayer()
                    },
                    onToggleLike = { vm.toggleLike(it) }
                )
            }
            else -> {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 26.dp)
                ) {
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(MusifySurface)
                                .clickable { showLikedView = true }
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            PlaylistCoverCollage(
                                songs = likedSongs,
                                size = 62.dp,
                                isLikedBadge = true
                            )
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "Liked Songs",
                                    color = Color.White,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 17.sp
                                )
                                Text(
                                    "Playlist • ${likedSongs.size} songs",
                                    color = MusifyTextMuted,
                                    fontSize = 13.sp
                                )
                            }
                            if (likedSongs.isNotEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .background(MusifyEmerald)
                                        .clickable {
                                            vm.playSong(likedSongs.first(), likedSongs, contextLabel = "Liked Songs")
                                            onOpenPlayer()
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Rounded.PlayArrow, contentDescription = "Play", tint = Color.Black)
                                }
                            }
                        }
                    }

                    item {
                        val topArt = history.firstOrNull()?.song?.thumbnailUrl.orEmpty()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(
                                    Brush.horizontalGradient(listOf(Color(0xFF28124B), Color(0xFF171326)))
                                )
                                .clickable { onOpenWrapped(WrappedPeriod.WEEKLY) }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (topArt.isNotBlank()) {
                                AsyncImage(
                                    model = topArt,
                                    contentDescription = "Listening Stats",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(56.dp)
                                        .clip(CircleShape)
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(56.dp)
                                        .clip(CircleShape)
                                        .background(MusifyAccent.copy(alpha = 0.25f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Rounded.BarChart, contentDescription = null, tint = MusifyEmerald, modifier = Modifier.size(28.dp))
                                }
                            }
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "Listening Stats & Wrapped",
                                    color = Color.White,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 16.sp
                                )
                                Text(
                                    "${tasteProfile.totalPlays} plays • ${tasteProfile.totalMinutesListened} min listened",
                                    color = MusifyEmerald,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                if (tasteProfile.topArtists.isNotEmpty()) {
                                    Text(
                                        "Top: ${tasteProfile.topArtists.take(3).joinToString(", ") { it.first }}",
                                        color = MusifyTextMuted,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }

                    if (recentPlayed.isNotEmpty()) {
                        item {
                            Text(
                                "Recently played",
                                color = Color.White,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 17.sp
                            )
                        }
                        item {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                items(recentPlayed) { song ->
                                    Column(
                                        modifier = Modifier
                                            .width(108.dp)
                                            .clickable {
                                                vm.playSong(song, recentPlayed, contextLabel = "Recently Played")
                                                onOpenPlayer()
                                            }
                                    ) {
                                        AsyncImage(
                                            model = song.thumbnailUrl,
                                            contentDescription = song.title,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier
                                                .size(108.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(MusifySurfaceElevated)
                                        )
                                        Spacer(modifier = Modifier.height(6.dp))
                                        Text(
                                            song.title,
                                            color = Color.White,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            song.artist,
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

                    item {
                        Text(
                            "Playlists (${playlists.size})",
                            color = Color.White,
                            fontWeight = FontWeight.ExtraBold,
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
                                Text("Tap + above to create your first playlist", color = MusifyTextMuted)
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
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                PlaylistCoverCollage(
                                    songs = pl.songs,
                                    size = 58.dp,
                                    isLikedBadge = false
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(pl.name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                    Text("Playlist • ${pl.songs.size} tracks", color = MusifyTextMuted, fontSize = 12.sp)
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
                    Text("Create", color = MusifyEmerald, fontWeight = FontWeight.Bold)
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
private fun PlaylistDetailView(
    title: String,
    subtitle: String,
    songs: List<Song>,
    likedSongs: List<Song>,
    isLikedCollection: Boolean,
    onPlayAll: () -> Unit,
    onPlaySong: (Song) -> Unit,
    onToggleLike: (Song) -> Unit
) {
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 26.dp)
    ) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(MusifySurface)
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PlaylistCoverCollage(
                    songs = songs,
                    size = 92.dp,
                    isLikedBadge = isLikedCollection
                )
                Spacer(modifier = Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Black, maxLines = 2)
                    Text(subtitle, color = MusifyTextMuted, fontSize = 13.sp)
                }
                if (songs.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(MusifyEmerald)
                            .clickable { onPlayAll() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = "Play All", tint = Color.Black, modifier = Modifier.size(30.dp))
                    }
                }
            }
        }

        if (songs.isEmpty()) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 48.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        if (isLikedCollection)
                            "Tap '+' or the heart on any song to save it here."
                        else
                            "No songs yet. Open the 3-dot menu on any playing song to add it here.",
                        color = MusifyTextMuted,
                        fontSize = 14.sp
                    )
                }
            }
        } else {
            items(songs) { song ->
                SongResultRow(
                    song = song,
                    isLiked = likedSongs.any { it.id == song.id },
                    onLikeClick = { onToggleLike(song) },
                    onClick = { onPlaySong(song) }
                )
            }
        }
    }
}

@Composable
fun PlaylistCoverCollage(
    songs: List<Song>,
    size: Dp,
    isLikedBadge: Boolean
) {
    val thumbs = songs.mapNotNull { it.thumbnailUrl.takeIf { url -> url.isNotBlank() } }.distinct()

    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(10.dp))
            .background(
                Brush.linearGradient(
                    if (isLikedBadge) listOf(MusifyAccent, MusifyMagenta)
                    else listOf(Color(0xFF312E81), Color(0xFF581C87))
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        when {
            thumbs.size >= 4 -> {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        AsyncImage(
                            model = thumbs[0],
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.weight(1f).fillMaxHeight()
                        )
                        AsyncImage(
                            model = thumbs[1],
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.weight(1f).fillMaxHeight()
                        )
                    }
                    Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        AsyncImage(
                            model = thumbs[2],
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.weight(1f).fillMaxHeight()
                        )
                        AsyncImage(
                            model = thumbs[3],
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.weight(1f).fillMaxHeight()
                        )
                    }
                }
            }
            thumbs.isNotEmpty() -> {
                AsyncImage(
                    model = thumbs.first(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            else -> {
                Icon(
                    imageVector = if (isLikedBadge) Icons.Rounded.Favorite else Icons.Rounded.MusicNote,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(size * 0.45f)
                )
            }
        }
    }
}
