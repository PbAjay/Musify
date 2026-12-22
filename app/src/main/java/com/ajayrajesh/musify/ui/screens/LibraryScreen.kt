package com.ajayrajesh.musify.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.ui.text.style.TextAlign
import com.ajayrajesh.musify.ui.components.MusifyBrandHeader
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ajayrajesh.musify.data.DataUsageTracker
import com.ajayrajesh.musify.data.PlaylistExportFormat
import com.ajayrajesh.musify.model.Playlist
import com.ajayrajesh.musify.model.Song
import com.ajayrajesh.musify.ui.components.SongThreeDotSheets
import com.ajayrajesh.musify.ui.components.SpecularSheenOverlay
import com.ajayrajesh.musify.ui.components.Tactile3DCard
import com.ajayrajesh.musify.ui.components.depth3DSurface
import com.ajayrajesh.musify.ui.theme.MusifyAccent
import com.ajayrajesh.musify.ui.theme.MusifyBackground
import com.ajayrajesh.musify.ui.theme.MusifyBlue
import com.ajayrajesh.musify.ui.theme.MusifyCardBorder
import com.ajayrajesh.musify.ui.theme.MusifyVioletGlow
import com.ajayrajesh.musify.ui.theme.MusifyEmerald
import com.ajayrajesh.musify.ui.theme.MusifyMagenta
import com.ajayrajesh.musify.ui.theme.MusifySurface
import com.ajayrajesh.musify.ui.theme.MusifySurfaceElevated
import com.ajayrajesh.musify.ui.theme.MusifyTextMuted
import com.ajayrajesh.musify.viewmodel.MusifyViewModel

private enum class LibrarySubView {
    ROOT, LIKED, DOWNLOADS, LOCAL_DEVICE, PLAYLIST
}

@Composable
fun LibraryScreen(
    vm: MusifyViewModel,
    onOpenPlayer: () -> Unit,
    onOpenStats: () -> Unit,
    onOpenSettings: () -> Unit = {}
) {
    val currentUser by vm.currentUser.collectAsStateWithLifecycle()
    val likedSongs by vm.likedSongs.collectAsStateWithLifecycle()
    val downloadedTracks by vm.downloadedTracks.collectAsStateWithLifecycle()
    val localSongs by vm.localDeviceSongs.collectAsStateWithLifecycle()
    val isScanningLocal by vm.isScanningLocalMusic.collectAsStateWithLifecycle()
    val isImporting by vm.isImportingPlaylist.collectAsStateWithLifecycle()
    val playlistFolders by vm.playlistFolders.collectAsStateWithLifecycle()
    var selectedFolderId by remember { mutableStateOf<String?>(null) }
    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val history by vm.history.collectAsStateWithLifecycle()
    val tasteProfile by vm.tasteProfile.collectAsStateWithLifecycle()

    var subView by remember { mutableStateOf(LibrarySubView.ROOT) }
    var openedPlaylist by remember { mutableStateOf<Playlist?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var newPlaylistName by remember { mutableStateOf("") }
    var showImportDialog by remember { mutableStateOf(false) }
    var importUrlText by remember { mutableStateOf("") }
    var menuSong by remember { mutableStateOf<Song?>(null) }

    val recentPlayed = remember(history) {
        history.map { it.song }
            .distinctBy { it.title.substringBefore("(").substringBefore("[").trim().lowercase() }
            .take(12)
    }

    LaunchedEffect(subView) {
        if (subView == LibrarySubView.LOCAL_DEVICE && localSongs.isEmpty()) {
            vm.scanLocalDeviceMusic()
        }
    }

    BackHandler(enabled = showCreateDialog || showImportDialog || openedPlaylist != null || subView != LibrarySubView.ROOT) {
        when {
            showCreateDialog -> showCreateDialog = false
            showImportDialog -> showImportDialog = false
            openedPlaylist != null -> openedPlaylist = null
            subView != LibrarySubView.ROOT -> subView = LibrarySubView.ROOT
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF130828), Color(0xFF0A0616), MusifyBackground, MusifyBackground)
                )
            )
            .statusBarsPadding()
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(4.dp))
        if (subView == LibrarySubView.ROOT) {
            MusifyBrandHeader(
                avatarUri = currentUser?.avatarUri.orEmpty(),
                onBellClick = onOpenStats,
                onAvatarClick = onOpenSettings
            )
            Text(
                text = "Library",
                color = Color.White,
                fontSize = 34.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = (-0.5).sp
            )
            Text(
                text = "Your music, all in one place ♫",
                color = Color.White.copy(alpha = 0.78f),
                fontSize = 15.sp
            )
        } else Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                if (subView != LibrarySubView.ROOT) {
                    IconButton(onClick = {
                        subView = LibrarySubView.ROOT
                        openedPlaylist = null
                    }) {
                        Icon(Icons.Rounded.ArrowBack, contentDescription = "Back", tint = Color.White)
                    }
                }
                Text(
                    text = when (subView) {
                        LibrarySubView.LIKED -> "Liked Songs"
                        LibrarySubView.DOWNLOADS -> "Downloads"
                        LibrarySubView.LOCAL_DEVICE -> "On This Device"
                        LibrarySubView.PLAYLIST -> openedPlaylist?.name ?: "Playlist"
                        LibrarySubView.ROOT -> "Your Library"
                    },
                    color = Color.White,
                    fontSize = 25.sp,
                    fontWeight = FontWeight.Black,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (subView == LibrarySubView.ROOT) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { showImportDialog = true }) {
                        Icon(Icons.Rounded.Link, contentDescription = "Import Playlist", tint = MusifyEmerald, modifier = Modifier.size(24.dp))
                    }
                    IconButton(onClick = { showCreateDialog = true }) {
                        Icon(Icons.Rounded.Add, contentDescription = "New Playlist", tint = Color.White, modifier = Modifier.size(28.dp))
                    }
                }
            } else if (subView == LibrarySubView.DOWNLOADS) {
                IconButton(onClick = { vm.runDownloadHealthAuditAndRepair() }) {
                    Icon(Icons.Rounded.VerifiedUser, contentDescription = "Check Download Health", tint = MusifyEmerald)
                }
            } else if (subView == LibrarySubView.LOCAL_DEVICE) {
                IconButton(onClick = { vm.scanLocalDeviceMusic() }) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Rescan Device", tint = MusifyEmerald)
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        when (subView) {
            LibrarySubView.LIKED -> {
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
                    onShuffleAll = {
                        if (likedSongs.isNotEmpty()) {
                            val shuffled = likedSongs.shuffled()
                            vm.playSong(shuffled.first(), shuffled, contextLabel = "Liked Songs (Shuffled)")
                            onOpenPlayer()
                        }
                    },
                    onDownloadAll = {
                        vm.downloadSongsBatch(likedSongs, vm.getActiveStreamQuality())
                    },
                    onExportFormat = { fmt -> vm.exportPlaylistToFile("Liked_Songs", likedSongs, fmt) },
                    onPlaySong = { song ->
                        vm.playSong(song, likedSongs, contextLabel = "Liked Songs")
                        onOpenPlayer()
                    },
                    onToggleLike = { vm.toggleLike(it) },
                    onMoreClick = { menuSong = it }
                )
            }
            LibrarySubView.DOWNLOADS -> {
                val dlSongs = remember(downloadedTracks) { downloadedTracks.map { it.song } }
                val totalBytes = remember(downloadedTracks) { downloadedTracks.sumOf { it.fileSizeBytes } }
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
                                .border(1.dp, MusifyCardBorder, RoundedCornerShape(16.dp))
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(68.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Brush.linearGradient(listOf(Color(0xFF4C1D95), Color(0xFF9327FF)))),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.Download, contentDescription = null, tint = Color.White, modifier = Modifier.size(32.dp))
                            }
                            Spacer(Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Downloads", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Black)
                                Text(
                                    "${downloadedTracks.size} offline songs • ${DataUsageTracker.formatBytes(totalBytes)}",
                                    color = MusifyEmerald,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text("Available offline • Instant playback", color = MusifyTextMuted, fontSize = 11.sp)
                            }
                            if (dlSongs.isNotEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .depth3DSurface(
                                            shape = CircleShape,
                                            elevation = 10.dp,
                                            spotColor = MusifyAccent,
                                            ambientColor = MusifyAccent,
                                            rimColor = Color.White.copy(alpha = 0.35f)
                                        )
                                        .clip(CircleShape)
                                        .background(Brush.linearGradient(listOf(MusifyAccent, MusifyVioletGlow)))
                                        .clickable {
                                            vm.playSong(dlSongs.first(), dlSongs, contextLabel = "Downloads")
                                            onOpenPlayer()
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Rounded.PlayArrow, contentDescription = "Play All", tint = Color.White, modifier = Modifier.size(28.dp))
                                }
                            }
                        }
                    }

                    if (downloadedTracks.isEmpty()) {
                        item {
                            Box(modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) {
                                Text(
                                    "No offline songs yet. Tap the 3-dot menu on any track or Download All on a playlist.",
                                    color = MusifyTextMuted,
                                    fontSize = 14.sp
                                )
                            }
                        }
                    } else {
                        itemsIndexed(downloadedTracks, key = { idx, item -> "${item.song.id}_$idx" }) { _, item ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(MusifySurface)
                                    .border(1.dp, MusifyCardBorder, RoundedCornerShape(14.dp))
                                    .clickable {
                                        vm.playSong(item.song, dlSongs, contextLabel = "Downloads")
                                        onOpenPlayer()
                                    }
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                AsyncImage(
                                    model = item.song.thumbnailUrl,
                                    contentDescription = item.song.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(50.dp).clip(RoundedCornerShape(8.dp)).background(MusifySurfaceElevated)
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(item.song.title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(item.song.artist, color = MusifyTextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        "${item.qualityLabel} • ${item.audioCodec} • ${DataUsageTracker.formatBytes(item.fileSizeBytes)}",
                                        color = MusifyEmerald,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(onClick = { vm.deleteDownloadedTrack(item.song.id) }) {
                                    Icon(Icons.Rounded.Delete, contentDescription = "Delete download", tint = MusifyTextMuted)
                                }
                            }
                        }
                    }
                }
            }
            LibrarySubView.LOCAL_DEVICE -> {
                if (isScanningLocal) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = MusifyEmerald)
                            Spacer(Modifier.height(10.dp))
                            Text("Scanning device audio files...", color = MusifyTextMuted)
                        }
                    }
                } else if (localSongs.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Rounded.Folder, contentDescription = null, tint = MusifyTextMuted, modifier = Modifier.size(44.dp))
                            Spacer(Modifier.height(10.dp))
                            Text("No local MP3/FLAC/M4A files found", color = Color.White, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            Button(
                                onClick = { vm.scanLocalDeviceMusic() },
                                colors = ButtonDefaults.buttonColors(containerColor = MusifyEmerald, contentColor = Color.White)
                            ) {
                                Text("Scan Device Storage", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(bottom = 26.dp)
                    ) {
                        item {
                            Text(
                                "${localSongs.size} local tracks • Plays through Musify 64-bit DSP & FX Studio",
                                color = MusifyEmerald,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        itemsIndexed(localSongs, key = { idx, song -> "${song.id}_$idx" }) { _, song ->
                            SongResultRow(
                                song = song,
                                isLiked = likedSongs.any { it.id == song.id },
                                onLikeClick = { vm.toggleLike(song) },
                                onMoreClick = { menuSong = song },
                                onClick = {
                                    vm.playSong(song, localSongs, contextLabel = "On This Device")
                                    onOpenPlayer()
                                }
                            )
                        }
                    }
                }
            }
            LibrarySubView.PLAYLIST -> {
                val livePl = playlists.firstOrNull { it.id == openedPlaylist?.id }
                val plSongs = livePl?.songs ?: emptyList()
                PlaylistDetailView(
                    title = livePl?.name ?: openedPlaylist?.name ?: "Playlist",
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
                    onShuffleAll = {
                        if (plSongs.isNotEmpty()) {
                            val shuffled = plSongs.shuffled()
                            vm.playSong(shuffled.first(), shuffled, contextLabel = "${livePl?.name ?: "Playlist"} (Shuffled)")
                            onOpenPlayer()
                        }
                    },
                    onDownloadAll = {
                        vm.downloadSongsBatch(plSongs, vm.getActiveStreamQuality())
                    },
                    onExportFormat = { fmt -> vm.exportPlaylistToFile(livePl?.name ?: "Playlist", plSongs, fmt) },
                    onPlaySong = { song ->
                        vm.playSong(song, plSongs, contextLabel = livePl?.name ?: "Playlist")
                        onOpenPlayer()
                    },
                    onToggleLike = { vm.toggleLike(it) },
                    onMoreClick = { menuSong = it }
                )
            }
            LibrarySubView.ROOT -> {
                val totalDlBytes = remember(downloadedTracks) { downloadedTracks.sumOf { it.fileSizeBytes } }
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 26.dp)
                ) {
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(22.dp))
                                .background(Brush.verticalGradient(listOf(Color(0xFF1E1240), Color(0xFF140C2B))))
                                .border(1.dp, MusifyCardBorder, RoundedCornerShape(22.dp))
                                .padding(vertical = 4.dp)
                        ) {
                            LibraryListRow(
                                icon = Icons.Rounded.Favorite,
                                title = "Liked Songs",
                                subtitle = "Songs you have saved",
                                trailing = "${likedSongs.size}",
                                onClick = { subView = LibrarySubView.LIKED }
                            )
                            LibraryListDivider()
                            LibraryListRow(
                                icon = Icons.Rounded.Download,
                                title = "Downloads",
                                subtitle = if (downloadedTracks.isEmpty()) "Offline music" else DataUsageTracker.formatBytes(totalDlBytes),
                                trailing = "${downloadedTracks.size}",
                                onClick = { subView = LibrarySubView.DOWNLOADS }
                            )
                            LibraryListDivider()
                            LibraryListRow(
                                icon = Icons.Rounded.Folder,
                                title = "On This Device",
                                subtitle = "MP3, FLAC and M4A files",
                                trailing = if (localSongs.isEmpty()) "Scan" else "${localSongs.size}",
                                onClick = { subView = LibrarySubView.LOCAL_DEVICE }
                            )
                            LibraryListDivider()
                            LibraryListRow(
                                icon = Icons.Rounded.BarChart,
                                title = "Listening Stats",
                                subtitle = "${tasteProfile.totalMinutesListened} min listened",
                                trailing = "${tasteProfile.totalPlays}",
                                onClick = onOpenStats
                            )
                        }
                    }

                    if (recentPlayed.isNotEmpty()) {
                        item {
                            Text("Recently Played", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp)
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
                                        Box(
                                            modifier = Modifier
                                                .size(110.dp)
                                                .depth3DSurface(
                                                    shape = RoundedCornerShape(14.dp),
                                                    elevation = 8.dp,
                                                    rimColor = MusifyCardBorder
                                                )
                                                .clip(RoundedCornerShape(14.dp))
                                                .background(MusifySurfaceElevated)
                                        ) {
                                            AsyncImage(
                                                model = song.thumbnailUrl,
                                                contentDescription = song.title,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                            SpecularSheenOverlay(modifier = Modifier.matchParentSize(), topAlpha = 0.12f)
                                        }
                                        Spacer(Modifier.height(6.dp))
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(song.title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Text(song.artist, color = MusifyTextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                            Icon(
                                                Icons.Rounded.MoreVert,
                                                contentDescription = "More",
                                                tint = Color.White,
                                                modifier = Modifier
                                                    .size(20.dp)
                                                    .clickable { menuSong = song }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Playlists", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp)
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = "+ Folder",
                                        color = MusifyEmerald,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.clickable { showCreateFolderDialog = true }
                                    )
                                    Text(
                                        text = if (isImporting) "Importing..." else "+ Import",
                                        color = MusifyVioletGlow,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.clickable(enabled = !isImporting) { showImportDialog = true }
                                    )
                                }
                            }
                            if (playlistFolders.isNotEmpty()) {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    item {
                                        val allSel = selectedFolderId == null
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(50))
                                                .background(if (allSel) MusifyEmerald.copy(alpha = 0.24f) else MusifySurface)
                                                .clickable { selectedFolderId = null }
                                                .padding(horizontal = 12.dp, vertical = 5.dp)
                                        ) {
                                            Text("All", color = if (allSel) MusifyEmerald else Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                    items(playlistFolders) { folder ->
                                        val sel = selectedFolderId == folder.id
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(50))
                                                .background(if (sel) MusifyEmerald.copy(alpha = 0.24f) else MusifySurface)
                                                .clickable { selectedFolderId = if (sel) null else folder.id }
                                                .padding(horizontal = 12.dp, vertical = 5.dp)
                                        ) {
                                            Text(folder.name, color = if (sel) MusifyEmerald else Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    item {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            item {
                                Column(
                                    modifier = Modifier
                                        .width(112.dp)
                                        .height(112.dp)
                                        .clip(RoundedCornerShape(18.dp))
                                        .background(MusifySurface)
                                        .border(1.dp, MusifyCardBorder, RoundedCornerShape(18.dp))
                                        .clickable { showCreateDialog = true }
                                        .padding(8.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    Icon(Icons.Rounded.Add, contentDescription = null, tint = MusifyVioletGlow, modifier = Modifier.size(34.dp))
                                    Spacer(Modifier.height(6.dp))
                                    Text("Create\nPlaylist", color = Color.White, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
                                }
                            }
                            val visiblePlaylists = run {
                                val fid = selectedFolderId ?: return@run playlists
                                val folder = playlistFolders.firstOrNull { it.id == fid } ?: return@run playlists
                                playlists.filter { it.id in folder.playlistIds }
                            }
                            items(visiblePlaylists) { pl ->
                                Column(
                                    modifier = Modifier
                                        .width(112.dp)
                                        .clickable {
                                            openedPlaylist = pl
                                            subView = LibrarySubView.PLAYLIST
                                        }
                                ) {
                                    PlaylistCoverCollage(songs = pl.songs, size = 112.dp, isLikedBadge = false)
                                    Spacer(Modifier.height(6.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(pl.name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("${pl.songs.size} songs", color = MusifyTextMuted, fontSize = 12.sp)
                                        }
                                        Icon(
                                            Icons.Rounded.Delete,
                                            contentDescription = "Delete playlist",
                                            tint = MusifyTextMuted,
                                            modifier = Modifier
                                                .size(20.dp)
                                                .clickable { vm.deletePlaylist(pl.id) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    SongThreeDotSheets(
        song = menuSong,
        vm = vm,
        onDismiss = { menuSong = null }
    )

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

    if (showImportDialog) {
        AlertDialog(
            onDismissRequest = { showImportDialog = false },
            containerColor = MusifySurface,
            title = { Text("Import Playlist", color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Paste 1 URL, multiple bulk links, M3U8 text, CSV export, or 'Artist - Title' list.", color = MusifyTextMuted, fontSize = 12.sp)
                    OutlinedTextField(
                        value = importUrlText,
                        onValueChange = { importUrlText = it },
                        label = { Text("URL / M3U8 / CSV") },
                        placeholder = { Text("Paste link or tracks...") },
                        maxLines = 5
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.importPlaylistFromTextOrUrl(importUrlText)
                    importUrlText = ""
                    showImportDialog = false
                }) {
                    Text("Import", color = MusifyEmerald, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showImportDialog = false }) {
                    Text("Cancel", color = MusifyTextMuted)
                }
            }
        )
    }

    if (showCreateFolderDialog) {
        AlertDialog(
            onDismissRequest = { showCreateFolderDialog = false },
            containerColor = MusifySurface,
            title = { Text("Create Playlist Folder", color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = newFolderName,
                    onValueChange = { newFolderName = it },
                    label = { Text("Folder Name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.createPlaylistFolder(newFolderName)
                    newFolderName = ""
                    showCreateFolderDialog = false
                }) {
                    Text("Create", color = MusifyEmerald, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateFolderDialog = false }) {
                    Text("Cancel", color = MusifyTextMuted)
                }
            }
        )
    }
}

@Composable
private fun LibraryVaultTile(
    icon: ImageVector,
    title: String,
    subtitle: String,
    gradStart: Color,
    gradEnd: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Tactile3DCard(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        highlightGradient = Brush.linearGradient(listOf(gradStart, gradEnd)),
        rimColor = MusifyVioletGlow.copy(alpha = 0.36f),
        elevation = 9.dp,
        onClick = onClick
    ) {
        SpecularSheenOverlay(modifier = Modifier.matchParentSize(), topAlpha = 0.18f)
        Column(modifier = Modifier.padding(14.dp)) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.24f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = title, tint = Color.White, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.height(12.dp))
            Text(title, color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = Color.White.copy(alpha = 0.80f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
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
    onShuffleAll: () -> Unit,
    onDownloadAll: () -> Unit,
    onExportFormat: ((PlaylistExportFormat) -> Unit)? = null,
    onPlaySong: (Song) -> Unit,
    onToggleLike: (Song) -> Unit,
    onMoreClick: (Song) -> Unit
) {
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 26.dp)
    ) {
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .depth3DSurface(
                        shape = RoundedCornerShape(18.dp),
                        elevation = 8.dp,
                        rimColor = MusifyCardBorder
                    )
                    .clip(RoundedCornerShape(18.dp))
                    .background(MusifySurface)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PlaylistCoverCollage(songs = songs, size = 84.dp, isLikedBadge = isLikedCollection)
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Black, maxLines = 2)
                        Text(subtitle, color = MusifyTextMuted, fontSize = 13.sp)
                    }
                    if (songs.isNotEmpty()) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(MusifySurfaceElevated)
                                    .border(1.dp, MusifyCardBorder, CircleShape)
                                    .clickable { onShuffleAll() },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.Shuffle, contentDescription = "Shuffle Playlist", tint = MusifyEmerald, modifier = Modifier.size(22.dp))
                            }
                            Box(
                                modifier = Modifier
                                    .size(50.dp)
                                    .depth3DSurface(
                                        shape = CircleShape,
                                        elevation = 10.dp,
                                        spotColor = MusifyAccent,
                                        ambientColor = MusifyAccent,
                                        rimColor = Color.White.copy(alpha = 0.35f)
                                    )
                                    .clip(CircleShape)
                                    .background(Brush.linearGradient(listOf(MusifyAccent, MusifyVioletGlow)))
                                    .clickable { onPlayAll() },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = "Play All", tint = Color.White, modifier = Modifier.size(30.dp))
                            }
                        }
                    }
                }
                if (songs.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MusifySurfaceElevated)
                            .border(1.dp, MusifyCardBorder, RoundedCornerShape(12.dp))
                            .clickable { onDownloadAll() }
                            .padding(vertical = 10.dp, horizontal = 12.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = null, tint = MusifyEmerald, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Download All (${songs.size})", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    if (onExportFormat != null) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MusifySurfaceElevated)
                                    .clickable { onExportFormat(PlaylistExportFormat.M3U8) }
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("Export M3U8", color = MusifyEmerald, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MusifySurfaceElevated)
                                    .clickable { onExportFormat(PlaylistExportFormat.CSV) }
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("Export CSV", color = MusifyVioletGlow, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        if (songs.isEmpty()) {
            item {
                Box(modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) {
                    Text(
                        if (isLikedCollection) "Tap '+' or the heart on any song to save it here."
                        else "No songs yet. Open the 3-dot menu on any song to add it here.",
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
                    onMoreClick = { onMoreClick(song) },
                    onClick = { onPlaySong(song) }
                )
            }
        }
    }
}

@Composable
fun PlaylistCoverCollage(songs: List<Song>, size: Dp, isLikedBadge: Boolean) {
    val thumbs = songs.mapNotNull { it.thumbnailUrl.takeIf { url -> url.isNotBlank() } }.distinct()

    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(10.dp))
            .background(
                Brush.linearGradient(
                    if (isLikedBadge) listOf(MusifyAccent, MusifyMagenta)
                    else listOf(Color(0xFF1E1B4B), Color(0xFF581C87))
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        when {
            thumbs.size >= 4 -> {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        AsyncImage(model = thumbs[0], contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.weight(1f).fillMaxHeight())
                        AsyncImage(model = thumbs[1], contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.weight(1f).fillMaxHeight())
                    }
                    Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        AsyncImage(model = thumbs[2], contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.weight(1f).fillMaxHeight())
                        AsyncImage(model = thumbs[3], contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.weight(1f).fillMaxHeight())
                    }
                }
            }
            thumbs.isNotEmpty() -> {
                AsyncImage(model = thumbs.first(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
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

@Composable
private fun LibraryListRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    trailing: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(50.dp)
                .clip(CircleShape)
                .background(Color(0xFF2E1A5C)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = MusifyVioletGlow, modifier = Modifier.size(26.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = MusifyTextMuted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(trailing, color = MusifyTextMuted, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.width(8.dp))
        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = MusifyVioletGlow, modifier = Modifier.size(24.dp))
    }
}

@Composable
private fun LibraryListDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 78.dp, end = 14.dp)
            .height(1.dp)
            .background(Color.White.copy(alpha = 0.07f))
    )
}
