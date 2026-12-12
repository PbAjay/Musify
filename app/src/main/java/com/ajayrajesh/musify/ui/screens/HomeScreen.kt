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
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Spa
import androidx.compose.material.icons.rounded.WbSunny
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ajayrajesh.musify.R
import com.ajayrajesh.musify.audio.MusifyAudioEnhancer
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
import java.util.Calendar

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    vm: MusifyViewModel,
    onOpenPlayer: () -> Unit,
    onOpenStats: () -> Unit,
    onOpenArtist: (String) -> Unit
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
    val activeOutput by MusifyAudioEnhancer.activeOutputLabel.collectAsState()

    val filterPills = listOf("All", "Artist Radio", "Today's AI", "Moods", "Tamil", "Malayalam", "Vibe", "Global", "Classics", "Hindi")
    var selectedFilter by remember { mutableStateOf("All") }
    var menuSong by remember { mutableStateOf<Song?>(null) }

    val greeting = remember {
        when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
            in 5..11 -> "Good morning"
            in 12..16 -> "Good afternoon"
            in 17..21 -> "Good evening"
            else -> "Late night vibes"
        }
    }

    // Deduplicate by normalized title so the same song never appears twice in Recently Played
    val recentSongs = remember(history) {
        history.map { it.song }
            .distinctBy { it.title.substringBefore("(").substringBefore("[").trim().lowercase() }
            .take(6)
    }

    val filteredStations = remember(selectedFilter, personalMixes) {
        when (selectedFilter) {
            "All" -> vm.allMixPresets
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
                    colors = listOf(Color(0xFF1A0D33), Color(0xFF0E0B1A), MusifyBackground, MusifyBackground)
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
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_musify_logo),
                        contentDescription = "Musify",
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(12.dp))
                    )
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(
                            text = greeting,
                            color = Color.White,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = (-0.4).sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = "AES-256 Encrypted",
                                tint = MusifyEmerald,
                                modifier = Modifier.size(11.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "$activeOutput • ${settings.spatialAudioMode.shortBadge}",
                                color = MusifyTextMuted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(MusifySurfaceElevated)
                            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(50))
                            .clickable { onOpenStats() }
                            .padding(horizontal = 11.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.BarChart,
                            contentDescription = "Listening Stats",
                            tint = MusifyEmerald,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "Stats",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(Modifier.width(2.dp))
                    IconButton(onClick = {
                        vm.loadPersonalizedHome(if (selectedFilter == "All") null else selectedFilter)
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
                    FilterChip(
                        selected = isSelected,
                        onClick = {
                            selectedFilter = pill
                            vm.loadPersonalizedHome(if (pill == "All") null else pill)
                        },
                        label = {
                            Text(
                                text = pill,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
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
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = isSelected,
                            borderColor = Color.White.copy(alpha = 0.08f),
                            selectedBorderColor = MusifyEmerald
                        )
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

        // Today's AI Personalized Mix Boxes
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
                                fallbackIcon = Icons.Rounded.AutoAwesome,
                                onClick = { vm.openMixPreset(preset) }
                            )
                        }
                    }
                }
            }
        }

        // Dedicated Artist Radio Section -> opens full Artist Profile Page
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
                            text = "Tap any artist for their full profile, top tracks & pure radio",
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
                                fallbackIcon = Icons.Rounded.Radio,
                                onClick = { onOpenArtist(radio.artistName) }
                            )
                        }
                    }
                }
            }
        }

        // Dedicated Mood Playlists Section with expressive icons (no dull 2-letter circles)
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
                            text = "Curated soundscapes for every moment",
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
                                fallbackIcon = iconForPreset(preset),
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
                            text = "Tap any station to browse its playlist & pick tracks",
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
                                fallbackIcon = iconForPreset(preset),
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

private fun iconForPreset(preset: MixPreset): ImageVector {
    val text = "${preset.id} ${preset.title} ${preset.category}".lowercase()
    return when {
        text.contains("night") || text.contains("chill") || text.contains("lofi") -> Icons.Rounded.Bedtime
        text.contains("feel") || text.contains("morning") || text.contains("calm") -> Icons.Rounded.WbSunny
        text.contains("mass") || text.contains("energy") || text.contains("phonk") || text.contains("swag") -> Icons.Rounded.LocalFireDepartment
        text.contains("melody") || text.contains("romantic") || text.contains("soul") -> Icons.Rounded.Favorite
        text.contains("focus") || text.contains("study") || text.contains("inst") -> Icons.Rounded.Spa
        text.contains("anime") || text.contains("indie") || text.contains("pop") -> Icons.Rounded.Bolt
        text.contains("headphone") || text.contains("audio") -> Icons.Rounded.Headphones
        else -> Icons.Rounded.GraphicEq
    }
}

@Composable
private fun RecentTrackTile(song: Song, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier = modifier
            .height(56.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MusifySurfaceElevated)
            .border(1.dp, Color.White.copy(alpha = 0.06f), RoundedCornerShape(10.dp))
            .clickable { onClick() },
        verticalAlignment = Alignment.CenterVertically
    ) {
        AsyncImage(
            model = song.thumbnailUrl,
            contentDescription = song.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(56.dp).background(MusifySurface)
        )
        Text(
            text = song.title,
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp,
            lineHeight = 15.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(horizontal = 9.dp)
        )
    }
}

@Composable
private fun StationRadioCard(
    preset: MixPreset,
    badgeText: String = "RADIO",
    coverUrl: String?,
    fallbackIcon: ImageVector = Icons.Rounded.GraphicEq,
    onClick: () -> Unit
) {
    val c1 = Color(preset.accentHex)
    val c2 = Color(preset.secondaryHex)
    Column(modifier = Modifier.width(156.dp).clickable { onClick() }) {
        Box(
            modifier = Modifier
                .size(156.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Brush.linearGradient(listOf(c1, c2)))
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(18.dp))
                .padding(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(preset.category.uppercase(), color = Color.White.copy(alpha = 0.9f), fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                Text(
                    text = badgeText,
                    color = Color.Black.copy(alpha = 0.82f),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 1.1.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.White.copy(alpha = 0.9f))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }

            if (!coverUrl.isNullOrBlank()) {
                AsyncImage(
                    model = coverUrl,
                    contentDescription = preset.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(80.dp)
                        .align(Alignment.Center)
                        .clip(CircleShape)
                        .border(2.2.dp, Color.White.copy(alpha = 0.9f), CircleShape)
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .align(Alignment.Center)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.16f))
                        .border(1.5.dp, Color.White.copy(alpha = 0.35f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = fallbackIcon,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(34.dp)
                    )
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
    Column(modifier = Modifier.width(148.dp).clickable { onClick() }) {
        AsyncImage(
            model = song.thumbnailUrl,
            contentDescription = song.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(148.dp)
                .clip(RoundedCornerShape(14.dp))
                .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(14.dp))
                .background(MusifySurface)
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
