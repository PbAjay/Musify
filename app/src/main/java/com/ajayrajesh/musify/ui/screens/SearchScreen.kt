package com.ajayrajesh.musify.ui.screens

import com.ajayrajesh.musify.ui.components.SpecularSheenOverlay
import com.ajayrajesh.musify.ui.components.depth3DSurface
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.EmojiEmotions
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.NightsStay
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.SentimentDissatisfied
import androidx.compose.material.icons.rounded.Star
import androidx.compose.ui.graphics.vector.ImageVector
import com.ajayrajesh.musify.ui.components.MusifyBrandHeader
import com.ajayrajesh.musify.ui.theme.MusifyCardBorder
import com.ajayrajesh.musify.ui.theme.MusifyVioletGlow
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import com.ajayrajesh.musify.ui.components.MusifyMediaArtCatalog
import com.ajayrajesh.musify.ui.components.SongThreeDotSheets
import com.ajayrajesh.musify.ui.components.formatTime
import com.ajayrajesh.musify.ui.theme.MusifyAccent
import com.ajayrajesh.musify.ui.theme.MusifyBackground
import com.ajayrajesh.musify.ui.theme.MusifyEmerald
import com.ajayrajesh.musify.ui.theme.MusifySurface
import com.ajayrajesh.musify.ui.theme.MusifySurfaceElevated
import com.ajayrajesh.musify.ui.theme.MusifyTextMuted
import com.ajayrajesh.musify.viewmodel.MusifyViewModel

private data class ExploreHeroSlide(
    val title: String,
    val subtitle: String,
    val button: String,
    val query: String,
    val artUrl: String
)

private data class ExploreCategory(
    val title: String,
    val query: String,
    val icon: ImageVector,
    val artUrl: String?,
    val start: Color,
    val end: Color
)

private data class ExploreMood(
    val label: String,
    val query: String,
    val icon: ImageVector,
    val tint: Color,
    val bg: Color
)

private data class FeaturedPlaylist(
    val title: String,
    val query: String,
    val presetId: String,
    val artUrl: String?,
    val colorTop: Color,
    val colorBottom: Color
)

@Composable
private fun ExploreSectionHeader(title: String, action: String?, onAction: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = title, color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp)
        if (action != null) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .clickable { onAction() }
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = action, color = MusifyVioletGlow, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(4.dp))
                Icon(Icons.Rounded.ArrowForward, contentDescription = null, tint = MusifyVioletGlow, modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun ExploreCategoryTile(cat: ExploreCategory, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .height(78.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Brush.linearGradient(listOf(cat.start, cat.end)))
            .clickable(onClick = onClick)
    ) {
        if (!cat.artUrl.isNullOrBlank()) {
            AsyncImage(
                model = cat.artUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alpha = 0.5f,
                modifier = Modifier.fillMaxSize()
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.horizontalGradient(listOf(cat.start.copy(alpha = 0.92f), Color.Transparent)))
        )
        Column(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(horizontal = 14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(cat.icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
            Text(cat.title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private data class BrowseGenreTile(
    val title: String,
    val query: String,
    val presetId: String,
    val start: Color,
    val end: Color
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun SearchScreen(
    vm: MusifyViewModel,
    onOpenPlayer: () -> Unit,
    onOpenArtist: (String) -> Unit = {},
    onOpenStats: () -> Unit = {},
    onOpenSettings: () -> Unit = {}
) {
    val currentUser by vm.currentUser.collectAsStateWithLifecycle()
    var showAllCategories by remember { mutableStateOf(false) }
    val query by vm.searchQuery.collectAsStateWithLifecycle()
    val results by vm.searchResults.collectAsStateWithLifecycle()
    val isSearching by vm.isSearching.collectAsStateWithLifecycle()
    val recentSearches by vm.recentSearches.collectAsStateWithLifecycle()
    val likedSongs by vm.likedSongs.collectAsStateWithLifecycle()
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val tasteProfile by vm.tasteProfile.collectAsStateWithLifecycle()
    val mixCoverMap by vm.mixCoverMap.collectAsStateWithLifecycle()
    val searchArtistMix by vm.searchArtistMix.collectAsStateWithLifecycle()
    val liveSearchSuggestions by vm.liveSearchSuggestions.collectAsStateWithLifecycle()
    val instantLibraryMatches by vm.instantLibraryMatches.collectAsStateWithLifecycle()
    val focusManager = LocalFocusManager.current

    var menuSong by remember { mutableStateOf<Song?>(null) }
    var playlistPickerSong by remember { mutableStateOf<Song?>(null) }

    BackHandler(enabled = query.isNotBlank() || results.isNotEmpty()) {
        focusManager.clearFocus()
        vm.updateSearchQuery("")
    }

    val heroSlides = listOf(
        ExploreHeroSlide("Trending\nNow", "The hottest tracks right now!", "Play Top Charts", "Top Songs Global 2026 official audio", MusifyMediaArtCatalog.heroBanners[0]),
        ExploreHeroSlide("New\nReleases", "Fresh Malayalam & Tamil hits", "Play New Releases", "New Malayalam Tamil movie songs 2026", MusifyMediaArtCatalog.heroBanners[1]),
        ExploreHeroSlide("Night\nDrive", "Late night vibes on repeat", "Play Night Drive", "Late night drive chill synthwave music", MusifyMediaArtCatalog.heroBanners[2])
    )

    val exploreCategories = listOf(
        ExploreCategory("Hip-Hop", "Indian hip hop rap hit songs", Icons.Rounded.Headphones, MusifyMediaArtCatalog.browseGenreImages["Hip-Hop & Rap"], Color(0xFF5B21B6), Color(0xFF2E1065)),
        ExploreCategory("Rock", "Rock hit songs playlist", Icons.Rounded.Bolt, MusifyMediaArtCatalog.exploreTileImages["Top Charts"], Color(0xFFB91C1C), Color(0xFF450A0A)),
        ExploreCategory("EDM", "EDM electronic dance hits", Icons.Rounded.MusicNote, MusifyMediaArtCatalog.exploreTileImages["Trending"], Color(0xFF1D4ED8), Color(0xFF172554)),
        ExploreCategory("Pop", "Pop hit songs 2026", Icons.Rounded.Star, MusifyMediaArtCatalog.browseGenreImages["Charts"], Color(0xFFC026D3), Color(0xFF581C87)),
        ExploreCategory("Lo-Fi", "Chill lofi study beats music", Icons.Rounded.Radio, MusifyMediaArtCatalog.browseGenreImages["Chill & Lo-Fi"], Color(0xFFC2410C), Color(0xFF431407)),
        ExploreCategory("Classical", "Classical instrumental music", Icons.Rounded.AccountBalance, MusifyMediaArtCatalog.exploreTileImages["Chill"], Color(0xFF0F766E), Color(0xFF042F2E))
    )

    val exploreMoods = listOf(
        ExploreMood("Trending", "Top Songs Global 2026 official audio", Icons.Rounded.LocalFireDepartment, Color(0xFFFF4D5E), Color(0xFF4A1020)),
        ExploreMood("Happy", "Feel good happy songs", Icons.Rounded.EmojiEmotions, Color(0xFFFACC15), Color(0xFF4A3A07)),
        ExploreMood("Sad", "Sad emotional songs", Icons.Rounded.SentimentDissatisfied, Color(0xFF60A5FA), Color(0xFF14284F)),
        ExploreMood("Chill", "Chill lofi study beats music", Icons.Rounded.NightsStay, Color(0xFFC084FC), Color(0xFF2E1A55)),
        ExploreMood("Focus", "Deep focus instrumental music", Icons.Rounded.Bolt, Color(0xFF34D399), Color(0xFF0C3B2E)),
        ExploreMood("Romance", "Romantic melody love songs", Icons.Rounded.Favorite, Color(0xFFF472B6), Color(0xFF4A1238))
    )

    val featuredPlaylists = listOf(
        FeaturedPlaylist("Chill Vibes", "Chill lofi study beats music", "lofi", MusifyMediaArtCatalog.exploreTileImages["Chill"], Color(0xFFEA580C), Color(0xFF4C1D95)),
        FeaturedPlaylist("Dark Hours", "Dark moody trap songs", "gym_phonk", MusifyMediaArtCatalog.browseGenreImages["Workout Phonk"], Color(0xFF312E81), Color(0xFF09090F)),
        FeaturedPlaylist("Night Drive", "Late night drive chill synthwave music", "top2026", MusifyMediaArtCatalog.discoverHashtagImages["#night drive"], Color(0xFF9D174D), Color(0xFF1E1B4B)),
        FeaturedPlaylist("Anime Vibes", "Anime openings and soundtrack hits", "anime", MusifyMediaArtCatalog.exploreTileImages["Mood"], Color(0xFF7C3AED), Color(0xFF1E1B4B))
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
        BrowseGenreTile("Chill & Lo-Fi", "Chill lofi study beats music", "lofi", Color(0xFF6D28D9), Color(0xFF115E59)),
        BrowseGenreTile("Workout Phonk", "Gym workout phonk bass music", "gym_phonk", Color(0xFFB91C1C), Color(0xFF1F2937)),
        BrowseGenreTile("Melodies", "Malayalam Tamil romantic melody hits", "mal_melody", Color(0xFF7E22CE), Color(0xFF4C1D95))
    )

    val allCategoryTiles = browseCategories.map { t ->
        ExploreCategory(
            title = t.title,
            query = t.query,
            icon = Icons.Rounded.GraphicEq,
            artUrl = mixCoverMap[t.presetId]?.takeIf { it.isNotBlank() } ?: MusifyMediaArtCatalog.browseGenreImages[t.title],
            start = t.start,
            end = t.end
        )
    }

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
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF130828), Color(0xFF0A0616), MusifyBackground, MusifyBackground)
                )
            )
            .statusBarsPadding()
            .padding(horizontal = 16.dp)
    ) {
        Spacer(modifier = Modifier.height(4.dp))
        if (query.isBlank()) {
            MusifyBrandHeader(
                avatarUri = currentUser?.avatarUri.orEmpty(),
                onBellClick = onOpenStats,
                onAvatarClick = onOpenSettings
            )
            Text(
                text = "Explore",
                color = Color.White,
                fontSize = 34.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = (-0.5).sp
            )
            Text(
                text = "Discover music, find your vibe ♫",
                color = Color.White.copy(alpha = 0.78f),
                fontSize = 15.sp
            )
            Spacer(modifier = Modifier.height(14.dp))
        } else {
            Spacer(modifier = Modifier.height(8.dp))
        }

        OutlinedTextField(
            value = query,
            onValueChange = { vm.updateSearchQuery(it) },
            placeholder = {
                Text(
                    "Search songs, artists, albums...",
                    color = MusifyTextMuted,
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.sp
                )
            },
            leadingIcon = {
                Icon(
                    Icons.Rounded.Search,
                    contentDescription = null,
                    tint = MusifyEmerald,
                    modifier = Modifier.size(22.dp)
                )
            },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { vm.updateSearchQuery("") }) {
                        Icon(Icons.Rounded.Clear, contentDescription = "Clear", tint = Color.White)
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(50),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = MusifySurfaceElevated,
                unfocusedContainerColor = MusifySurface,
                focusedBorderColor = MusifyEmerald,
                unfocusedBorderColor = MusifyAccent.copy(alpha = 0.55f),
                focusedTextColor = Color.White,
                unfocusedTextColor = Color.White,
                cursorColor = MusifyEmerald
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
                                    .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(14.dp))
                                    .clickable {
                                        onOpenArtist(artistMix.artistName)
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
                                    color = Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Black,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(MusifyEmerald)
                                        .clickable {
                                            vm.playSearchArtistMix(artistMix)
                                            onOpenPlayer()
                                        }
                                        .padding(horizontal = 14.dp, vertical = 7.dp)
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
                        val heroPager = rememberPagerState(pageCount = { heroSlides.size })
                        Box(modifier = Modifier.fillMaxWidth()) {
                            HorizontalPager(
                                state = heroPager,
                                pageSpacing = 12.dp,
                                modifier = Modifier.fillMaxWidth()
                            ) { page ->
                                val slide = heroSlides[page]
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(168.dp)
                                        .clip(RoundedCornerShape(22.dp))
                                        .border(1.dp, MusifyCardBorder, RoundedCornerShape(22.dp))
                                        .background(Brush.horizontalGradient(listOf(Color(0xFF2A0F55), Color(0xFF12082A))))
                                ) {
                                    AsyncImage(
                                        model = slide.artUrl,
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(
                                                Brush.horizontalGradient(
                                                    listOf(Color(0xF2120726), Color(0x99120726), Color.Transparent)
                                                )
                                            )
                                    )
                                    Column(
                                        modifier = Modifier
                                            .align(Alignment.CenterStart)
                                            .padding(horizontal = 20.dp)
                                            .fillMaxWidth(0.62f)
                                    ) {
                                        Text(
                                            text = slide.title,
                                            color = Color.White,
                                            fontSize = 27.sp,
                                            lineHeight = 30.sp,
                                            fontWeight = FontWeight.Black
                                        )
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            text = slide.subtitle,
                                            color = Color.White.copy(alpha = 0.85f),
                                            fontSize = 13.sp,
                                            lineHeight = 17.sp
                                        )
                                        Spacer(Modifier.height(12.dp))
                                        Row(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(50))
                                                .background(MusifyAccent)
                                                .clickable {
                                                    focusManager.clearFocus()
                                                    vm.executeSearch(slide.query)
                                                }
                                                .padding(horizontal = 16.dp, vertical = 9.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text(slide.button, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(end = 18.dp, bottom = 14.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                repeat(heroSlides.size) { idx ->
                                    val active = heroPager.currentPage == idx
                                    Box(
                                        modifier = Modifier
                                            .height(7.dp)
                                            .width(if (active) 22.dp else 7.dp)
                                            .clip(CircleShape)
                                            .background(if (active) MusifyAccent else Color.White.copy(alpha = 0.35f))
                                    )
                                }
                            }
                        }
                    }

                    item {
                        ExploreSectionHeader(
                            title = "Browse Categories",
                            action = if (showAllCategories) "Show Less" else "See All",
                            onAction = { showAllCategories = !showAllCategories }
                        )
                    }
                    items((if (showAllCategories) allCategoryTiles else exploreCategories).chunked(2)) { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            pair.forEach { cat ->
                                ExploreCategoryTile(
                                    cat = cat,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        focusManager.clearFocus()
                                        vm.executeSearch(cat.query)
                                    }
                                )
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }

                    item {
                        ExploreSectionHeader(title = "Mood & Vibe", action = null, onAction = {})
                    }
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            exploreMoods.forEach { mood ->
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable {
                                            focusManager.clearFocus()
                                            vm.executeSearch(mood.query)
                                        },
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(52.dp)
                                            .clip(CircleShape)
                                            .background(mood.bg)
                                            .border(1.dp, mood.tint.copy(alpha = 0.55f), CircleShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(mood.icon, contentDescription = mood.label, tint = mood.tint, modifier = Modifier.size(26.dp))
                                    }
                                    Spacer(Modifier.height(6.dp))
                                    Text(mood.label, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                                }
                            }
                        }
                    }

                    item {
                        ExploreSectionHeader(title = "Featured Playlists", action = null, onAction = {})
                    }
                    item {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(featuredPlaylists) { pl ->
                                val artUrl = mixCoverMap[pl.presetId]?.takeIf { it.isNotBlank() } ?: pl.artUrl
                                Column(
                                    modifier = Modifier
                                        .width(132.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .clickable {
                                            focusManager.clearFocus()
                                            vm.executeSearch(pl.query)
                                        }
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(92.dp)
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(Brush.verticalGradient(listOf(pl.colorTop, pl.colorBottom)))
                                    ) {
                                        if (!artUrl.isNullOrBlank()) {
                                            AsyncImage(
                                                model = artUrl,
                                                contentDescription = pl.title,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(6.dp))
                                    Text(pl.title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = MusifyTextMuted, modifier = Modifier.size(14.dp))
                                        Spacer(Modifier.width(2.dp))
                                        Text("Playlist", color = MusifyTextMuted, fontSize = 12.sp)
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
