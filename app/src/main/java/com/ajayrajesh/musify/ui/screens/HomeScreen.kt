package com.ajayrajesh.musify.ui.screens

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ajayrajesh.musify.R
import com.ajayrajesh.musify.model.MixPreset
import com.ajayrajesh.musify.model.Song
import com.ajayrajesh.musify.ui.components.SongThreeDotSheets
import com.ajayrajesh.musify.ui.theme.MusifyAccent
import com.ajayrajesh.musify.ui.theme.MusifyBackground
import com.ajayrajesh.musify.ui.theme.MusifyEmerald
import com.ajayrajesh.musify.ui.theme.MusifySurface
import com.ajayrajesh.musify.ui.theme.MusifySurfaceElevated
import com.ajayrajesh.musify.ui.theme.MusifyTextMuted
import com.ajayrajesh.musify.viewmodel.MusifyViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    vm: MusifyViewModel,
    onOpenPlayer: () -> Unit,
    onOpenStats: () -> Unit,
    onOpenWrappedStory: () -> Unit
) {
    val homeSections by vm.homeSections.collectAsState()
    val isLoading by vm.isLoadingHome.collectAsState()
    val mixCoverMap by vm.mixCoverMap.collectAsState()
    val personalMixes by vm.personalMixes.collectAsState()
    val artistRadios by vm.artistRadios.collectAsState()
    val artistImageMap by vm.artistImageMap.collectAsState()
    val openedStation by vm.openedStation.collectAsState()
    val stationSongs by vm.stationSongs.collectAsState()
    val isLoadingStation by vm.isLoadingStation.collectAsState()
    val settings by vm.settings.collectAsState()
    val history by vm.history.collectAsState()
    val wrappedSnapshot by vm.wrappedSnapshot.collectAsState()

    val filterPills = listOf("All", "Artist Radio", "Wrapped", "Today's AI", "Moods", "Tamil", "Malayalam", "Vibe", "Global", "Classics", "Hindi")
    var selectedFilter by remember { mutableStateOf("All") }
    var menuSong by remember { mutableStateOf<Song?>(null) }

    val recentSongs = remember(history) {
        history.map { it.song }.distinctBy { it.id }.take(6)
    }

    val filteredStations = remember(selectedFilter, personalMixes) {
        when (selectedFilter) {
            "All", "Wrapped" -> vm.allMixPresets
            "Today's AI" -> personalMixes
            "Moods" -> vm.moodPresets
            else -> vm.allMixPresets.filter { it.category.equals(selectedFilter, ignoreCase = true) }
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF170B2B), MusifyBackground, MusifyBackground)
                )
            )
            .statusBarsPadding(),
        contentPadding = PaddingValues(bottom = 28.dp)
    ) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_musify_logo),
                        contentDescription = "Musify",
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(10.dp))
                    )
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "Musify",
                            color = Color.White,
                            fontSize = 21.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = (-0.5).sp
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.GraphicEq,
                                contentDescription = null,
                                tint = MusifyEmerald,
                                modifier = Modifier.size(12.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = settings.spatialAudioMode.shortBadge,
                                color = MusifyTextMuted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(MusifySurfaceElevated)
                            .clickable { onOpenStats() }
                            .padding(horizontal = 11.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.BarChart,
                            contentDescription = "Listening Stats",
                            tint = MusifyEmerald,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "Stats",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    IconButton(onClick = {
                        vm.loadPersonalizedHome(if (selectedFilter == "All" || selectedFilter == "Wrapped") null else selectedFilter)
                    }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", tint = Color.White)
                    }
                }
            }
        }

        item {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(filterPills) { pill ->
                    val isSelected = selectedFilter == pill
                    val isWrappedPill = pill == "Wrapped"
                    FilterChip(
                        selected = isSelected,
                        onClick = {
                            if (isWrappedPill) {
                                onOpenWrappedStory()
                            } else {
                                selectedFilter = pill
                                vm.loadPersonalizedHome(if (pill == "All") null else pill)
                            }
                        },
                        label = {
                            Text(
                                text = pill,
                                fontWeight = if (isSelected || isWrappedPill) FontWeight.Bold else FontWeight.Medium,
                                fontSize = 13.sp
                            )
                        },
                        shape = RoundedCornerShape(50),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MusifyEmerald,
                            selectedLabelColor = Color.Black,
                            containerColor = MusifySurfaceElevated,
                            labelColor = Color.White
                        ),
                        border = if (isWrappedPill) {
                            FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = false,
                                borderColor = MusifyAccent,
                                borderWidth = 1.2.dp
                            )
                        } else null
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
        }

        if (recentSongs.isNotEmpty() && selectedFilter == "All") {
            item {
                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                    recentSongs.chunked(2).forEach { pair ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            pair.forEach { song ->
                                RecentTrackTile(
                                    song = song,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        vm.playSong(song, recentSongs, contextLabel = "Recently Played")
                                        onOpenPlayer()
                                    }
                                )
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }

        if (selectedFilter == "All" && wrappedSnapshot.isTemporarySeason) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 2.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(
                            Brush.horizontalGradient(
                                listOf(Color(0xFF4C1D95), Color(0xFF831843), Color(0xFF065F46))
                            )
                        )
                        .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(18.dp))
                        .clickable { onOpenWrappedStory() }
                        .padding(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = MusifyEmerald, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = "${wrappedSnapshot.year} WRAPPED • SEASONAL HIGHLIGHT",
                                    color = MusifyEmerald,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Black,
                                    letterSpacing = 1.sp
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "Your ${wrappedSnapshot.year} Wrapped Story",
                                color = Color.White,
                                fontSize = 19.sp,
                                fontWeight = FontWeight.Black
                            )
                            Text(
                                text = "${wrappedSnapshot.totalMinutes} min • Top vibe: ${wrappedSnapshot.dominantVibe}",
                                color = Color.White.copy(alpha = 0.82f),
                                fontSize = 12.sp
                            )
                        }

                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color.White)
                                .padding(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Text("OPEN", color = Color.Black, fontSize = 11.sp, fontWeight = FontWeight.Black)
                        }
                    }
                }
                Spacer(Modifier.height(18.dp))
            }
        }

        // Today's AI Personalized Mix Boxes (learns from song #1 onward)
        if (settings.personalAiEnabled && personalMixes.isNotEmpty() && (selectedFilter == "All" || selectedFilter == "Today's AI")) {
            item {
                Column(modifier = Modifier.padding(bottom = 22.dp)) {
                    Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = MusifyEmerald, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Today's AI For You",
                                color = Color.White,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                        Text(
                            text = if (history.isEmpty()) "Live taste mixes ready for your first play" else "Updated live from your ${history.size} plays",
                            color = MusifyTextMuted,
                            fontSize = 12.sp
                        )
                    }
                    Spacer(Modifier.height(11.dp))
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(personalMixes, key = { it.id }) { preset ->
                            StationRadioCard(
                                preset = preset,
                                badgeText = "AI MIX",
                                coverUrl = mixCoverMap[preset.id],
                                onClick = { vm.openMixPreset(preset) }
                            )
                        }
                    }
                }
            }
        }

        // Dedicated Artist Radio Section (strict artist tracks + real artist portrait photos)
        if (artistRadios.isNotEmpty() && (selectedFilter == "All" || selectedFilter == "Artist Radio")) {
            item {
                Column(modifier = Modifier.padding(bottom = 22.dp)) {
                    Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                        Text(
                            text = "Artist Radio",
                            color = Color.White,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = "Pure artist-only radio • Anirudh, A.R. Rahman & your top artists",
                            color = MusifyTextMuted,
                            fontSize = 12.sp
                        )
                    }
                    Spacer(Modifier.height(11.dp))
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(artistRadios, key = { it.id }) { radio ->
                            val portrait = artistImageMap[radio.artistName.lowercase()]
                                ?.takeIf { it.isNotBlank() }
                                ?: radio.artistImageUrl.takeIf { it.isNotBlank() }
                            StationRadioCard(
                                preset = radio,
                                badgeText = "ARTIST",
                                coverUrl = portrait,
                                onClick = { vm.openMixPreset(radio) }
                            )
                        }
                    }
                }
            }
        }

        // Dedicated Mood Playlists Section
        if (selectedFilter == "All" || selectedFilter == "Moods") {
            item {
                Column(modifier = Modifier.padding(bottom = 22.dp)) {
                    Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                        Text(
                            text = "Mood Playlists",
                            color = Color.White,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = "Tap any mood to browse & pick tracks",
                            color = MusifyTextMuted,
                            fontSize = 12.sp
                        )
                    }
                    Spacer(Modifier.height(11.dp))
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(vm.moodPresets, key = { it.id }) { preset ->
                            StationRadioCard(
                                preset = preset,
                                badgeText = "MOOD",
                                coverUrl = mixCoverMap[preset.id],
                                onClick = { vm.openMixPreset(preset) }
                            )
                        }
                    }
                }
            }
        }

        if (selectedFilter != "Today's AI" && selectedFilter != "Moods" && selectedFilter != "Artist Radio") {
            item {
                Column(modifier = Modifier.padding(bottom = 22.dp)) {
                    Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                        Text(
                            text = if (selectedFilter == "All") "Recommended AI Stations (${filteredStations.size})" else "$selectedFilter AI Mixes",
                            color = Color.White,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = "Tap any station to browse its playlist & select a song",
                            color = MusifyTextMuted,
                            fontSize = 12.sp
                        )
                    }
                    Spacer(Modifier.height(11.dp))
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(filteredStations, key = { it.id }) { preset ->
                            StationRadioCard(
                                preset = preset,
                                badgeText = "RADIO",
                                coverUrl = mixCoverMap[preset.id],
                                onClick = { vm.openMixPreset(preset) }
                            )
                        }
                    }
                }
            }
        }

        if (isLoading) {
            item { HomeShimmerLoadingSection() }
        } else {
            items(homeSections) { section ->
                Column(modifier = Modifier.padding(bottom = 22.dp)) {
                    Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                        Text(section.title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
                        Text(section.subtitle, color = MusifyTextMuted, fontSize = 12.sp)
                    }
                    Spacer(Modifier.height(11.dp))
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(13.dp)
                    ) {
                        items(section.songs) { song ->
                            AlbumTrackCard(
                                song = song,
                                onMoreClick = { menuSong = song },
                                onClick = {
                                    vm.playSong(song, section.songs, contextLabel = section.title, lockToPlaylist = true)
                                    onOpenPlayer()
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    // Station / Playlist Song List Modal Sheet (user picks which song to play inside this playlist)
    val activeStation = openedStation
    if (activeStation != null) {
        ModalBottomSheet(
            onDismissRequest = { vm.closeOpenedStation() },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MusifySurface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(540.dp)
                    .navigationBarsPadding()
                    .padding(horizontal = 18.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = activeStation.title,
                            color = Color.White,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Black,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${activeStation.subtitle} • Playlist Queue",
                            color = MusifyTextMuted,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (stationSongs.isNotEmpty()) {
                        Spacer(Modifier.width(10.dp))
                        Button(
                            onClick = {
                                val first = stationSongs.first()
                                vm.playStationTrack(first, stationSongs, activeStation.title)
                                vm.closeOpenedStation()
                                onOpenPlayer()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = MusifyEmerald, contentColor = Color.Black),
                            shape = RoundedCornerShape(50)
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Play All", fontWeight = FontWeight.Black, fontSize = 12.sp)
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))

                if (isLoadingStation) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = MusifyEmerald)
                            Spacer(Modifier.height(10.dp))
                            Text("Loading playlist tracks...", color = MusifyTextMuted, fontSize = 13.sp)
                        }
                    }
                } else if (stationSongs.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("No tracks loaded. Check your internet connection.", color = MusifyTextMuted, fontSize = 14.sp)
                    }
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(bottom = 18.dp)
                    ) {
                        itemsIndexed(stationSongs, key = { idx, s -> "${s.id}_$idx" }) { idx, song ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MusifySurfaceElevated)
                                    .clickable {
                                        vm.playStationTrack(song, stationSongs, activeStation.title)
                                        vm.closeOpenedStation()
                                        onOpenPlayer()
                                    }
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${idx + 1}",
                                    color = MusifyTextMuted,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.width(24.dp)
                                )
                                AsyncImage(
                                    model = song.thumbnailUrl,
                                    contentDescription = song.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(46.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(MusifySurface)
                                )
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = song.title,
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = song.artist,
                                        color = MusifyTextMuted,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(onClick = { menuSong = song }) {
                                    Icon(
                                        imageVector = Icons.Rounded.MoreVert,
                                        contentDescription = "More options",
                                        tint = MusifyTextMuted
                                    )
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
}

@Composable
private fun RecentTrackTile(song: Song, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier = modifier
            .height(54.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(MusifySurfaceElevated)
            .clickable { onClick() },
        verticalAlignment = Alignment.CenterVertically
    ) {
        AsyncImage(
            model = song.thumbnailUrl,
            contentDescription = song.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(54.dp).background(MusifySurface)
        )
        Text(
            text = song.title,
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp,
            lineHeight = 15.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
        )
    }
}

@Composable
private fun StationRadioCard(
    preset: MixPreset,
    badgeText: String = "RADIO",
    coverUrl: String?,
    onClick: () -> Unit
) {
    val c1 = Color(preset.accentHex)
    val c2 = Color(preset.secondaryHex)
    Column(modifier = Modifier.width(154.dp).clickable { onClick() }) {
        Box(
            modifier = Modifier
                .size(154.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Brush.linearGradient(listOf(c1, c2)))
                .padding(11.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(preset.category.uppercase(), color = Color.White.copy(alpha = 0.9f), fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                Text(
                    text = badgeText,
                    color = Color.Black.copy(alpha = 0.78f),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 1.2.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color.White.copy(alpha = 0.85f))
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                )
            }

            if (!coverUrl.isNullOrBlank()) {
                AsyncImage(
                    model = coverUrl,
                    contentDescription = preset.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(78.dp)
                        .align(Alignment.Center)
                        .clip(CircleShape)
                        .border(2.dp, Color.White.copy(alpha = 0.85f), CircleShape)
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(66.dp)
                        .align(Alignment.Center)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.28f)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(preset.title.take(2).uppercase(), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Black)
                }
            }

            Text(
                text = preset.title,
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.BottomStart)
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(preset.subtitle, color = MusifyTextMuted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun AlbumTrackCard(song: Song, onMoreClick: () -> Unit = {}, onClick: () -> Unit) {
    Column(modifier = Modifier.width(146.dp).clickable { onClick() }) {
        AsyncImage(
            model = song.thumbnailUrl,
            contentDescription = song.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(146.dp).clip(RoundedCornerShape(12.dp)).background(MusifySurface)
        )
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(song.title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(song.artist, color = MusifyTextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(
                onClick = onMoreClick,
                modifier = Modifier.size(28.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = "More options",
                    tint = MusifyTextMuted,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
fun HomeShimmerLoadingSection() {
    val infiniteTransition = rememberInfiniteTransition(label = "shimmer")
    val shimmerX by infiniteTransition.animateFloat(
        initialValue = -300f,
        targetValue = 900f,
        animationSpec = infiniteRepeatable(tween(1200, easing = LinearEasing), RepeatMode.Restart),
        label = "shimmerX"
    )
    val shimmerBrush = Brush.linearGradient(
        colors = listOf(Color(0xFF191926), Color(0xFF2B2342), Color(0xFF191926)),
        start = Offset(shimmerX, 0f),
        end = Offset(shimmerX + 260f, 180f)
    )

    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        repeat(2) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(modifier = Modifier.width(170.dp).height(18.dp).clip(RoundedCornerShape(6.dp)).background(shimmerBrush))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    repeat(3) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(modifier = Modifier.size(134.dp).clip(RoundedCornerShape(12.dp)).background(shimmerBrush))
                            Box(modifier = Modifier.width(105.dp).height(12.dp).clip(RoundedCornerShape(4.dp)).background(shimmerBrush))
                        }
                    }
                }
            }
        }
    }
}
