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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ajayrajesh.musify.model.Song
import com.ajayrajesh.musify.ui.components.formatTime
import com.ajayrajesh.musify.ui.theme.MusifyAccent
import com.ajayrajesh.musify.ui.theme.MusifyBackground
import com.ajayrajesh.musify.ui.theme.MusifyEmerald
import com.ajayrajesh.musify.ui.theme.MusifySurface
import com.ajayrajesh.musify.ui.theme.MusifySurfaceElevated
import com.ajayrajesh.musify.ui.theme.MusifyTextMuted
import com.ajayrajesh.musify.viewmodel.MusifyViewModel

private data class DiscoverHashtag(
    val tag: String,
    val query: String,
    val presetId: String,
    val colorTop: Color,
    val colorBottom: Color
)

private data class BrowseGenreTile(
    val title: String,
    val query: String,
    val presetId: String,
    val start: Color,
    val end: Color
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    vm: MusifyViewModel,
    onOpenPlayer: () -> Unit
) {
    val query by vm.searchQuery.collectAsState()
    val results by vm.searchResults.collectAsState()
    val isSearching by vm.isSearching.collectAsState()
    val recentSearches by vm.recentSearches.collectAsState()
    val likedSongs by vm.likedSongs.collectAsState()
    val playlists by vm.playlists.collectAsState()
    val tasteProfile by vm.tasteProfile.collectAsState()
    val mixCoverMap by vm.mixCoverMap.collectAsState()
    val searchArtistMix by vm.searchArtistMix.collectAsState()
    val liveSearchSuggestions by vm.liveSearchSuggestions.collectAsState()
    val instantLibraryMatches by vm.instantLibraryMatches.collectAsState()
    val focusManager = LocalFocusManager.current

    var menuSong by remember { mutableStateOf<Song?>(null) }
    var playlistPickerSong by remember { mutableStateOf<Song?>(null) }

    val discoverCards = listOf(
        DiscoverHashtag("#mollywood", "Malayalam new movie hit songs 2026", "mal2026", Color(0xFF1E3A8A), Color(0xFF0F172A)),
        DiscoverHashtag("#malayalam indie", "Malayalam indie band hit songs", "arjn", Color(0xFF065F46), Color(0xFF064E3B)),
        DiscoverHashtag("#anirudh vibes", "Anirudh Ravichander hit songs", "anirudh", Color(0xFF581C87), Color(0xFF1E1B4B)),
        DiscoverHashtag("#feel good", "Feel good Malayalam Tamil melody songs", "mal_melody", Color(0xFF9D174D), Color(0xFF4C0519)),
        DiscoverHashtag("#swag mass", "Tamil Malayalam swag mass banger songs 2026", "swag", Color(0xFF9A3412), Color(0xFF431407)),
        DiscoverHashtag("#night drive", "Late night drive chill synthwave music", "top2026", Color(0xFF312E81), Color(0xFF09090F))
    )

    val browseCategories = listOf(
        BrowseGenreTile("2026 in Music", "Top trending hit songs 2026 official audio", "top2026", Color(0xFF1F2937), Color(0xFF4C1D95)),
        BrowseGenreTile("New Releases", "New Malayalam Tamil movie songs 2026", "mal2026", Color(0xFF65A30D), Color(0xFF365314)),
        BrowseGenreTile("Malayalam", "Malayalam trending hit songs", "mal2026", Color(0xFF7C3AED), Color(0xFF2563EB)),
        BrowseGenreTile("Tamil", "Tamil Kollywood hit songs 2026", "tam2026", Color(0xFFEA580C), Color(0xFF9A3412)),
        BrowseGenreTile("Anirudh Hits", "Anirudh Ravichander best songs", "anirudh", Color(0xFF9333EA), Color(0xFF581C87)),
        BrowseGenreTile("Hindi", "Hindi Bollywood hit songs 2026", "hindi2026", Color(0xFFDB2777), Color(0xFF9D174D)),
        BrowseGenreTile("Hip-Hop & Rap", "ARJN Aksomaniac Indian hip hop rap", "arjn", Color(0xFFDC2626), Color(0xFF7F1D1D)),
        BrowseGenreTile("Swag Bangers", "Tamil Malayalam swag mass songs", "swag", Color(0xFFD97706), Color(0xFF92400E)),
        BrowseGenreTile("Charts", "Top Songs Global 2026 official audio", "top2026", Color(0xFF8B5CF6), Color(0xFF4338CA)),
        BrowseGenreTile("Chill & Lo-Fi", "Chill lofi study beats music", "lofi", Color(0xFF0D9488), Color(0xFF115E59)),
        BrowseGenreTile("Workout Phonk", "Gym workout phonk bass music", "gym_phonk", Color(0xFFB91C1C), Color(0xFF1F2937)),
        BrowseGenreTile("Melodies", "Malayalam Tamil romantic melody hits", "mal_melody", Color(0xFF059669), Color(0xFF065F46))
    )

    val liveRecommendations = remember(query, recentSearches, tasteProfile) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) {
            emptyList()
        } else {
            val pool = buildList {
                add("$trimmed songs")
                add("$trimmed melody")
                add("$trimmed remix")
                add("$trimmed lo-fi")
                recentSearches.filter { it.contains(trimmed, ignoreCase = true) }.forEach { add(it) }
                tasteProfile.topArtists.map { it.first }
                    .filter { it.contains(trimmed, ignoreCase = true) }
                    .forEach { add("$it hit songs") }
                tasteProfile.topGenres.map { it.first }
                    .filter { it.contains(trimmed, ignoreCase = true) }
                    .forEach { add("$it mix") }
            }
            pool.distinct().take(6)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MusifyBackground)
            .statusBarsPadding()
            .padding(horizontal = 16.dp)
    ) {
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = "Search",
            color = Color.White,
            fontSize = 26.sp,
            fontWeight = FontWeight.Black
        )
        Spacer(modifier = Modifier.height(12.dp))

        OutlinedTextField(
            value = query,
            onValueChange = { vm.updateSearchQuery(it) },
            placeholder = {
                Text(
                    "What do you want to listen to?",
                    color = Color(0xFF4B5563),
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp
                )
            },
            leadingIcon = {
                Icon(
                    Icons.Rounded.Search,
                    contentDescription = null,
                    tint = Color(0xFF111827),
                    modifier = Modifier.size(24.dp)
                )
            },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { vm.updateSearchQuery("") }) {
                        Icon(Icons.Rounded.Clear, contentDescription = "Clear", tint = Color(0xFF111827))
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(10.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = Color.White,
                unfocusedContainerColor = Color.White,
                focusedBorderColor = MusifyAccent,
                unfocusedBorderColor = Color.Transparent,
                focusedTextColor = Color(0xFF09090F),
                unfocusedTextColor = Color(0xFF09090F),
                cursorColor = MusifyAccent
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(
                onSearch = {
                    focusManager.clearFocus()
                    vm.executeSearch()
                }
            ),
            modifier = Modifier.fillMaxWidth()
        )

        // Instant prefix matches (recently played/library) + live autocomplete while typing
        if (query.isNotBlank() && !isSearching) {
            val mergedSuggestions = (liveSearchSuggestions + liveRecommendations).distinct().take(6)
            if (instantLibraryMatches.isNotEmpty() || (results.isEmpty() && mergedSuggestions.isNotEmpty())) {
                Spacer(modifier = Modifier.height(8.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MusifySurface)
                        .padding(vertical = 6.dp)
                ) {
                    if (instantLibraryMatches.isNotEmpty()) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.History, contentDescription = null, tint = MusifyEmerald, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("From your recently played & library", color = MusifyEmerald, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                        instantLibraryMatches.forEach { song ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        focusManager.clearFocus()
                                        vm.playSong(song, instantLibraryMatches, contextLabel = "Quick Match")
                                        onOpenPlayer()
                                    }
                                    .padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                AsyncImage(
                                    model = song.thumbnailUrl,
                                    contentDescription = song.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(MusifySurfaceElevated)
                                )
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(song.title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(song.artist, color = MusifyTextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Icon(Icons.Rounded.Search, contentDescription = null, tint = MusifyTextMuted, modifier = Modifier.size(16.dp))
                            }
                        }
                        if (results.isEmpty() && mergedSuggestions.isNotEmpty()) {
                            HorizontalDivider(color = Color.White.copy(alpha = 0.08f), modifier = Modifier.padding(vertical = 4.dp))
                        }
                    }

                    if (results.isEmpty() && mergedSuggestions.isNotEmpty()) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = MusifyEmerald, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Suggested searches & AI mixes", color = MusifyEmerald, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                        mergedSuggestions.forEach { suggestion ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        focusManager.clearFocus()
                                        vm.executeSearch(suggestion)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.Search, contentDescription = null, tint = MusifyTextMuted, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = suggestion,
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        when {
            isSearching -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = MusifyEmerald)
                        Spacer(modifier = Modifier.height(10.dp))
                        Text("Searching music tracks...", color = MusifyTextMuted)
                    }
                }
            }
            results.isNotEmpty() && query.isNotBlank() -> {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    val artistMix = searchArtistMix
                    if (artistMix != null) {
                        item {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(
                                        Brush.horizontalGradient(
                                            listOf(Color(0xFF3B1D7A), Color(0xFF1A142B))
                                        )
                                    )
                                    .clickable {
                                        vm.playSearchArtistMix(artistMix)
                                        onOpenPlayer()
                                    }
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (artistMix.artistImageUrl.isNotBlank()) {
                                    AsyncImage(
                                        model = artistMix.artistImageUrl,
                                        contentDescription = artistMix.artistName,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(64.dp)
                                            .clip(CircleShape)
                                            .background(MusifySurfaceElevated)
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(64.dp)
                                            .clip(CircleShape)
                                            .background(MusifyAccent),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = artistMix.artistName.take(2).uppercase(),
                                            color = Color.White,
                                            fontSize = 20.sp,
                                            fontWeight = FontWeight.Black
                                        )
                                    }
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = MusifyEmerald, modifier = Modifier.size(13.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            text = "AI ARTIST MIX",
                                            color = MusifyEmerald,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Black,
                                            letterSpacing = 1.sp
                                        )
                                    }
                                    Text(
                                        text = artistMix.mixTitle,
                                        color = Color.White,
                                        fontSize = 17.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = artistMix.subtitle,
                                        color = Color.White.copy(alpha = 0.78f),
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "PLAY",
                                    color = Color.Black,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Black,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(MusifyEmerald)
                                        .padding(horizontal = 12.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Songs (${results.size})",
                                color = Color.White,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 17.sp
                            )
                            Text(
                                text = "Browse all",
                                color = MusifyEmerald,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.clickable { vm.updateSearchQuery("") }
                            )
                        }
                    }
                    items(results) { song ->
                        val liked = likedSongs.any { it.id == song.id }
                        SongResultRow(
                            song = song,
                            isLiked = liked,
                            onLikeClick = { vm.toggleLike(song) },
                            onMoreClick = { menuSong = song },
                            onClick = {
                                vm.playSong(song, results, contextLabel = "\"$query\" in Search")
                                onOpenPlayer()
                            }
                        )
                    }
                }
            }
            else -> {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    if (recentSearches.isNotEmpty()) {
                        item {
                            Text(
                                "Recent searches",
                                color = Color.White,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 16.sp
                            )
                        }
                        item {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(recentSearches.take(8)) { term ->
                                    Row(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(50))
                                            .background(MusifySurfaceElevated)
                                            .clickable {
                                                focusManager.clearFocus()
                                                vm.executeSearch(term)
                                            }
                                            .padding(horizontal = 12.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            Icons.Rounded.History,
                                            contentDescription = null,
                                            tint = MusifyTextMuted,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(term, color = Color.White, fontSize = 13.sp, maxLines = 1)
                                    }
                                }
                            }
                        }
                    }

                    item {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            "Discover something new",
                            color = Color.White,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 18.sp
                        )
                    }
                    item {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(discoverCards) { card ->
                                val artUrl = mixCoverMap[card.presetId]
                                Box(
                                    modifier = Modifier
                                        .width(126.dp)
                                        .height(190.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(Brush.verticalGradient(listOf(card.colorTop, card.colorBottom)))
                                        .clickable {
                                            focusManager.clearFocus()
                                            vm.executeSearch(card.query)
                                        }
                                ) {
                                    if (!artUrl.isNullOrBlank()) {
                                        AsyncImage(
                                            model = artUrl,
                                            contentDescription = card.tag,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(
                                                Brush.verticalGradient(
                                                    listOf(
                                                        Color.Black.copy(alpha = 0.12f),
                                                        Color.Black.copy(alpha = 0.78f)
                                                    )
                                                )
                                            )
                                    )
                                    Text(
                                        text = card.tag,
                                        color = Color.White,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 13.sp,
                                        modifier = Modifier
                                            .align(Alignment.BottomStart)
                                            .padding(10.dp)
                                    )
                                }
                            }
                        }
                    }

                    item {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            "Browse all",
                            color = Color.White,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 18.sp
                        )
                    }

                    items(browseCategories.chunked(2)) { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            pair.forEach { cat ->
                                val artUrl = mixCoverMap[cat.presetId]
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(92.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Brush.linearGradient(listOf(cat.start, cat.end)))
                                        .clickable {
                                            focusManager.clearFocus()
                                            vm.executeSearch(cat.query)
                                        }
                                ) {
                                    Text(
                                        text = cat.title,
                                        color = Color.White,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 15.sp,
                                        lineHeight = 18.sp,
                                        modifier = Modifier
                                            .align(Alignment.TopStart)
                                            .padding(12.dp)
                                            .fillMaxWidth(0.66f)
                                    )

                                    if (!artUrl.isNullOrBlank()) {
                                        AsyncImage(
                                            model = artUrl,
                                            contentDescription = cat.title,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier
                                                .size(60.dp)
                                                .align(Alignment.BottomEnd)
                                                .offset(x = 8.dp, y = 6.dp)
                                                .rotate(22f)
                                                .clip(RoundedCornerShape(6.dp))
                                        )
                                    } else {
                                        Box(
                                            modifier = Modifier
                                                .size(54.dp)
                                                .align(Alignment.BottomEnd)
                                                .offset(x = 6.dp, y = 6.dp)
                                                .rotate(22f)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(Color.Black.copy(alpha = 0.25f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.GraphicEq,
                                                contentDescription = null,
                                                tint = Color.White.copy(alpha = 0.8f),
                                                modifier = Modifier.size(26.dp)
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
    }

    val targetSong = menuSong
    if (targetSong != null) {
        val isLiked = likedSongs.any { it.id == targetSong.id }
        ModalBottomSheet(
            onDismissRequest = { menuSong = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MusifySurface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 18.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 10.dp)) {
                    AsyncImage(
                        model = targetSong.thumbnailUrl,
                        contentDescription = targetSong.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).background(MusifySurfaceElevated)
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(targetSong.title, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(targetSong.artist, color = MusifyTextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                HorizontalDivider(color = Color.White.copy(alpha = 0.1f))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            vm.toggleLike(targetSong)
                            menuSong = null
                        }
                        .padding(vertical = 12.dp, horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = null,
                        tint = if (isLiked) MusifyEmerald else Color.White,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(Modifier.width(14.dp))
                    Text(
                        if (isLiked) "Remove from Liked Songs" else "Like song",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            playlistPickerSong = targetSong
                            menuSong = null
                        }
                        .padding(vertical = 12.dp, horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.PlaylistAdd, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(14.dp))
                    Text("Add to playlist", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            vm.addSongToQueue(targetSong, playNext = false)
                            menuSong = null
                        }
                        .padding(vertical = 12.dp, horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.QueueMusic, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(14.dp))
                    Text("Add to queue", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    val pickerSong = playlistPickerSong
    if (pickerSong != null) {
        AlertDialog(
            onDismissRequest = { playlistPickerSong = null },
            containerColor = MusifySurface,
            title = { Text("Add to Playlist", color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                if (playlists.isEmpty()) {
                    Text("No playlists yet. Create one in Library first.", color = MusifyTextMuted)
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        playlists.forEach { pl ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        vm.addSongToPlaylist(pl.id, pickerSong)
                                        playlistPickerSong = null
                                    }
                                    .padding(10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(pl.name, color = Color.White, fontWeight = FontWeight.Medium)
                                Text("${pl.songs.size} songs", color = MusifyTextMuted, fontSize = 12.sp)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { playlistPickerSong = null }) {
                    Text("Close", color = MusifyAccent)
                }
            }
        )
    }
}

@Composable
fun SongResultRow(
    song: Song,
    isLiked: Boolean,
    onLikeClick: () -> Unit,
    onMoreClick: () -> Unit = {},
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MusifySurface)
            .clickable { onClick() }
            .padding(9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (song.thumbnailUrl.isNotBlank()) {
            AsyncImage(
                model = song.thumbnailUrl,
                contentDescription = song.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(52.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MusifySurfaceElevated)
            )
        } else {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MusifySurfaceElevated),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = MusifyAccent)
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = song.title,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            val durText = if (song.durationSec > 0) " • ${formatTime(song.durationSec * 1000L)}" else ""
            Text(
                text = "${song.artist}$durText",
                color = MusifyTextMuted,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(onClick = onLikeClick) {
            Icon(
                imageVector = if (isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                contentDescription = "Like",
                tint = if (isLiked) MusifyEmerald else MusifyTextMuted
            )
        }
        IconButton(onClick = onMoreClick) {
            Icon(
                imageVector = Icons.Rounded.MoreVert,
                contentDescription = "More options",
                tint = MusifyTextMuted
            )
        }
    }
}
