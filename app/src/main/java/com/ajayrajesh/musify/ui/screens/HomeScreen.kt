package com.ajayrajesh.musify.ui.screens

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Diamond
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.LocalCafe
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Mood
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Piano
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ajayrajesh.musify.R
import androidx.compose.ui.platform.LocalContext
import com.ajayrajesh.musify.audio.MusifyAudioEnhancer
import com.ajayrajesh.musify.christmas.ChristmasFestiveLightsBar
import com.ajayrajesh.musify.christmas.ChristmasSeasonManager
import com.ajayrajesh.musify.christmas.ChristmasSnowCapOverlay
import com.ajayrajesh.musify.christmas.rememberIsChristmasActive
import com.ajayrajesh.musify.model.MixPreset
import com.ajayrajesh.musify.model.Song
import com.ajayrajesh.musify.ui.components.MusifyMediaArtCatalog
import com.ajayrajesh.musify.ui.components.OpenSpotGreetingAndQuickActions
import com.ajayrajesh.musify.ui.components.SmartResumeBannerCard
import com.ajayrajesh.musify.ui.components.SongThreeDotSheets
import com.ajayrajesh.musify.ui.components.SpecularSheenOverlay
import com.ajayrajesh.musify.ui.components.Tactile3DCard
import com.ajayrajesh.musify.ui.components.depth3DSurface
import com.ajayrajesh.musify.ui.theme.MusifyAccent
import com.ajayrajesh.musify.ui.theme.MusifyBackground
import com.ajayrajesh.musify.ui.theme.MusifyCardBorder
import com.ajayrajesh.musify.ui.theme.MusifyMagenta
import com.ajayrajesh.musify.ui.theme.MusifySurface
import com.ajayrajesh.musify.ui.theme.MusifySurfaceElevated
import com.ajayrajesh.musify.ui.theme.MusifyTextMuted
import com.ajayrajesh.musify.ui.theme.MusifyVioletGlow
import com.ajayrajesh.musify.viewmodel.MusifyViewModel

private data class ExploreTileSpec(
    val title: String,
    val icon: ImageVector,
    val presetId: String,
    val fallbackQuery: String,
    val glowColor: Color,
    val gradStart: Color,
    val gradEnd: Color
)

private data class CategoryCircleSpec(
    val label: String,
    val icon: ImageVector,
    val accent: Color,
    val bgTint: Color,
    val query: String
)

private data class HeroSlideSpec(
    val line1: String,
    val line2Prefix: String,
    val line2Highlight: String,
    val subtitle: String,
    val moonColor: Color,
    val bgTop: Color,
    val bgBottom: Color,
    val presetId: String
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    vm: MusifyViewModel,
    onOpenPlayer: () -> Unit,
    onOpenStats: () -> Unit,
    onOpenArtist: (String) -> Unit,
    onOpenExplore: (String?) -> Unit = {},
    onOpenSettings: () -> Unit = {}
) {
    val homeSections by vm.homeSections.collectAsStateWithLifecycle()
    val isLoading by vm.isLoadingHome.collectAsStateWithLifecycle()
    val mixCoverMap by vm.mixCoverMap.collectAsStateWithLifecycle()
    val personalMixes by vm.personalMixes.collectAsStateWithLifecycle()
    val artistRadios by vm.artistRadios.collectAsStateWithLifecycle()
    val artistImageMap by vm.artistImageMap.collectAsStateWithLifecycle()
    val openedStation by vm.openedStation.collectAsStateWithLifecycle()
    val stationSongs by vm.stationSongs.collectAsStateWithLifecycle()
    val isLoadingStation by vm.isLoadingStation.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val history by vm.history.collectAsStateWithLifecycle()
    val activeOutput by MusifyAudioEnhancer.activeOutputLabel.collectAsStateWithLifecycle()
    val isChristmasActive = rememberIsChristmasActive()
    val currentUser by vm.currentUser.collectAsStateWithLifecycle()
    val detectedEmotion by vm.detectedEmotion.collectAsStateWithLifecycle()
    val hasUnreadNotifs by vm.hasUnreadDevNotifs.collectAsStateWithLifecycle()
    val likedSongs by vm.likedSongs.collectAsStateWithLifecycle()
    val downloadedTracks by vm.downloadedTracks.collectAsStateWithLifecycle()
    val smartResume by vm.smartResumeSession.collectAsStateWithLifecycle()

    var menuSong by remember { mutableStateOf<Song?>(null) }

    val heroSlides = remember(activeOutput, detectedEmotion) {
        listOf(
            HeroSlideSpec(
                line1 = "Music",
                line2Prefix = "for Every ",
                line2Highlight = "Mood",
                subtitle = "Detected Vibe: ${detectedEmotion.label}",
                moonColor = Color(0xFFE0A3FF),
                bgTop = Color(0xFF190B3A),
                bgBottom = Color(0xFF0B051A),
                presetId = "top2026"
            ),
            HeroSlideSpec(
                line1 = "Your Daily",
                line2Prefix = "AI ",
                line2Highlight = "Studio",
                subtitle = "Zero-EQ 4-Stem Master • Live",
                moonColor = Color(0xFFFF7AD9),
                bgTop = Color(0xFF280A3E),
                bgBottom = Color(0xFF0C0518),
                presetId = "anirudh"
            ),
            HeroSlideSpec(
                line1 = "128D Spatial",
                line2Prefix = "Sound ",
                line2Highlight = "Flow",
                subtitle = "Tuned for $activeOutput",
                moonColor = Color(0xFF9E7BFF),
                bgTop = Color(0xFF111245),
                bgBottom = Color(0xFF090517),
                presetId = "night_drive"
            )
        )
    }

    val exploreTiles = remember {
        listOf(
            ExploreTileSpec("Trending", Icons.Rounded.LocalFireDepartment, "viral_reels", "Viral trending songs 2026 India", Color(0xFFA855F7), Color(0xFF2B1055), Color(0xFF100720)),
            ExploreTileSpec("Top Charts", Icons.Rounded.Star, "top2026", "Top trending hit songs 2026 official audio", Color(0xFF7C3AED), Color(0xFF331166), Color(0xFF120826)),
            ExploreTileSpec("Genres", Icons.Rounded.MusicNote, "mal2026", "Malayalam Tamil Hindi top hit songs 2026", Color(0xFF6366F1), Color(0xFF1E1348), Color(0xFF0B071C)),
            ExploreTileSpec("Mood", Icons.Rounded.Mood, "mal_melody", "Feel good soulful melody songs", Color(0xFFEC4899), Color(0xFF42123C), Color(0xFF150718)),
            ExploreTileSpec("Focus", Icons.Rounded.Diamond, "focus_inst", "Deep focus instrumental piano music", Color(0xFF9333EA), Color(0xFF230F42), Color(0xFF0D071A)),
            ExploreTileSpec("Chill", Icons.Rounded.AutoAwesome, "lofi", "Chill lofi late night beats", Color(0xFF8B5CF6), Color(0xFF1A164B), Color(0xFF0C071E))
        )
    }

    val categories = remember {
        listOf(
            CategoryCircleSpec("Hip-Hop", Icons.Rounded.EmojiEvents, Color(0xFFA855F7), Color(0xFF23113E), "Malayalam Indian hip hop rap hits"),
            CategoryCircleSpec("Rock", Icons.Rounded.Bolt, Color(0xFFEF4444), Color(0xFF38101C), "Best rock anthems official audio"),
            CategoryCircleSpec("EDM", Icons.Rounded.Headphones, Color(0xFF3B82F6), Color(0xFF102042), "EDM festival electronic bass hits"),
            CategoryCircleSpec("Pop", Icons.Rounded.Star, Color(0xFFEC4899), Color(0xFF3B102E), "Global pop hit songs 2026"),
            CategoryCircleSpec("Lo-Fi", Icons.Rounded.LocalCafe, Color(0xFF2DD4BF), Color(0xFF0D2E33), "Chill lofi study beats music"),
            CategoryCircleSpec("Classical", Icons.Rounded.Piano, Color(0xFFF59E0B), Color(0xFF38240E), "AR Rahman classical melody hits"),
            CategoryCircleSpec("Malayalam", Icons.Rounded.AutoAwesome, Color(0xFFC084FC), Color(0xFF261242), "Malayalam trending hit songs 2026"),
            CategoryCircleSpec("Tamil", Icons.Rounded.LocalFireDepartment, Color(0xFFF43F5E), Color(0xFF3A1022), "Tamil Kollywood hit songs 2026")
        )
    }

    val recentlyAddedSongs = remember(history, homeSections) {
        val fromHistory = history.map { it.song }
        val fromFeed = homeSections.flatMap { it.songs }
        (fromHistory + fromFeed)
            .distinctBy { it.title.substringBefore("(").substringBefore("[").trim().lowercase() }
            .take(10)
    }

    val pagerState = rememberPagerState(pageCount = { heroSlides.size })

    val glowTransition = rememberInfiniteTransition(label = "homeGlow")
    val glowDrift by glowTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(9000, easing = LinearEasing), RepeatMode.Reverse),
        label = "homeGlowDrift"
    )

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF130828), Color(0xFF0A0616), MusifyBackground, MusifyBackground)
                )
            )
            .drawBehind {
                val c = Offset(size.width * (0.25f + 0.5f * glowDrift), 0f)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(MusifyAccent.copy(alpha = 0.22f), Color.Transparent),
                        center = c,
                        radius = size.width * 0.9f
                    ),
                    radius = size.width * 0.9f,
                    center = c
                )
            }
            .statusBarsPadding(),
        contentPadding = PaddingValues(bottom = 32.dp)
    ) {
        if (isChristmasActive) {
            item {
                ChristmasFestiveLightsBar()
            }
        }

        // 1. Brand Header: Musify By Ajay Rajesh + Bell (Stats) + Avatar (Settings)
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .depth3DSurface(
                                shape = RoundedCornerShape(14.dp),
                                elevation = 8.dp,
                                spotColor = MusifyAccent,
                                rimColor = MusifyVioletGlow.copy(alpha = 0.45f)
                            )
                            .clip(RoundedCornerShape(14.dp))
                    ) {
                        val isXmas = rememberIsChristmasActive()
                        val ctx = LocalContext.current
                        val xmasLogoId = remember(isXmas) {
                            if (isXmas) ChristmasSeasonManager.resolveDrawableId(ctx, "christmas_musify_logo") else 0
                        }
                        Image(
                            painter = painterResource(id = if (xmasLogoId != 0) xmasLogoId else R.drawable.ic_musify_brand_logo),
                            contentDescription = "Musify",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    Spacer(Modifier.width(11.dp))
                    Column {
                        Text(
                            text = "Musify",
                            color = Color.White,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = (-0.5).sp,
                            maxLines = 1
                        )
                        Text(
                            text = "By Ajay Rajesh",
                            color = MusifyTextMuted,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .clickable { onOpenStats() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Notifications,
                            contentDescription = "Listening Stats",
                            tint = Color.White,
                            modifier = Modifier.size(26.dp)
                        )
                        if (hasUnreadNotifs) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(top = 6.dp, end = 7.dp)
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFFFF3B30))
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(
                                Brush.linearGradient(listOf(Color(0xFF3A1A6E), Color(0xFF170E2B)))
                            )
                            .border(1.5.dp, MusifyVioletGlow.copy(alpha = 0.70f), CircleShape)
                            .clickable { onOpenSettings() },
                        contentAlignment = Alignment.Center
                    ) {
                        val avatar = currentUser?.avatarUri.orEmpty()
                        if (avatar.isNotBlank()) {
                            AsyncImage(
                                model = avatar,
                                contentDescription = "Profile & Settings",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Person,
                                contentDescription = "Profile & Settings",
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            }
        }

        // OpenSpot Dynamic Greeting + Quick Actions + Levyra Smart Resume
        item {
            OpenSpotGreetingAndQuickActions(
                listenerName = currentUser?.displayName ?: settings.listenerName
            )
            smartResume?.let { sess ->
                SmartResumeBannerCard(
                    session = sess,
                    onResume = {
                        vm.resumeSmartSession()
                        onOpenPlayer()
                    }
                )
            }
        }

        // 2. Hero Mood Banner Carousel ("Music for Every Mood")
        item {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                HorizontalPager(
                    state = pagerState,
                    pageSpacing = 12.dp,
                    modifier = Modifier.fillMaxWidth()
                ) { page ->
                    val slide = heroSlides[page]
                    val artUrl = MusifyMediaArtCatalog.heroBanners.getOrNull(page)
                        ?: MusifyMediaArtCatalog.heroBanners.first()
                    HeroMoodBannerCard(
                        slide = slide,
                        coverArtUrl = artUrl,
                        pageCount = heroSlides.size,
                        currentPage = pagerState.currentPage,
                        onPlayClick = {
                            val feedSongs = homeSections.getOrNull(page)?.songs
                                ?: homeSections.firstOrNull()?.songs
                                ?: recentlyAddedSongs
                            if (feedSongs.isNotEmpty()) {
                                vm.playSong(feedSongs.first(), feedSongs, contextLabel = "${slide.line1} ${slide.line2Highlight}")
                                onOpenPlayer()
                            } else {
                                val preset = vm.allMixPresets.firstOrNull { it.id == slide.presetId } ?: vm.allMixPresets.firstOrNull() ?: vm.moodPresets.first()
                                vm.openMixPreset(preset)
                            }
                        }
                    )
                }

            }
            Spacer(Modifier.height(20.dp))
        }

        // 3. Explore 3x2 Atmospheric Glass Grid
        item {
            SectionHeaderRow(
                title = "Explore",
                actionLabel = "See All",
                onActionClick = { onOpenExplore(null) }
            )
            Spacer(Modifier.height(11.dp))
            Column(
                modifier = Modifier.padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                exploreTiles.chunked(3).forEach { rowTiles ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        rowTiles.forEach { tile ->
                            ExploreGlassCard(
                                tile = tile,
                                coverUrl = MusifyMediaArtCatalog.exploreTileImages[tile.title] ?: mixCoverMap[tile.presetId],
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    val preset = vm.allMixPresets.firstOrNull { it.id == tile.presetId }
                                        ?: vm.moodPresets.firstOrNull { it.id == tile.presetId }
                                    if (preset != null) {
                                        vm.openMixPreset(preset)
                                    } else {
                                        onOpenExplore(tile.fallbackQuery)
                                    }
                                }
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(22.dp))
        }

        // 4. Categories Circular Neon Badges Row
        item {
            SectionHeaderRow(
                title = "Categories",
                actionLabel = "See All",
                onActionClick = { onOpenExplore(null) }
            )
            Spacer(Modifier.height(12.dp))
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(categories) { cat ->
                    CategoryCircleBadge(
                        spec = cat,
                        onClick = { onOpenExplore(cat.query) }
                    )
                }
            }
            Spacer(Modifier.height(22.dp))
        }

        // 5. Recently Added / Played Compact Row
        if (recentlyAddedSongs.isNotEmpty()) {
            item {
                SectionHeaderRow(
                    title = "Recently Added",
                    actionLabel = "See All",
                    onActionClick = { onOpenExplore("Trending songs 2026") }
                )
                Spacer(Modifier.height(12.dp))
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(13.dp)
                ) {
                    itemsIndexed(recentlyAddedSongs, key = { idx, song -> "${song.id}_$idx" }) { _, song ->
                        RecentlyAddedSquareCard(
                            song = song,
                            onMoreClick = { menuSong = song },
                            onClick = {
                                vm.playSong(song, recentlyAddedSongs, contextLabel = "Recently Added")
                                onOpenPlayer()
                            }
                        )
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }

        // 6. Today's AI For You (Live Personalized Mixes)
        if (settings.personalAiEnabled && personalMixes.isNotEmpty()) {
            item {
                SectionHeaderRow(
                    title = "Today's AI For You",
                    actionLabel = "Stats",
                    onActionClick = onOpenStats
                )
                Spacer(Modifier.height(10.dp))
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    itemsIndexed(personalMixes, key = { idx, preset -> "${preset.id}_$idx" }) { _, preset ->
                        StationRadioCard(
                            preset = preset,
                            badgeText = "AI MIX",
                            coverUrl = mixCoverMap[preset.id],
                            fallbackIcon = Icons.Rounded.AutoAwesome,
                            onClick = { vm.openMixPreset(preset) }
                        )
                    }
                }
                Spacer(Modifier.height(22.dp))
            }
        }

        // 7. Artist Radio Section
        if (artistRadios.isNotEmpty()) {
            item {
                SectionHeaderRow(
                    title = "Artist Radio",
                    actionLabel = "See All",
                    onActionClick = { onOpenExplore("Top artists mix") }
                )
                Spacer(Modifier.height(10.dp))
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    itemsIndexed(artistRadios, key = { idx, radio -> "${radio.id}_$idx" }) { _, radio ->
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
                Spacer(Modifier.height(22.dp))
            }
        }

        // 8. Live Curated Track Sections
        if (isLoading) {
            item { HomeShimmerLoadingSection() }
        } else {
            items(homeSections) { section ->
                Column(modifier = Modifier.padding(bottom = 22.dp)) {
                    Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                        Text(section.title, color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold)
                        Text(section.subtitle, color = MusifyTextMuted, fontSize = 12.sp)
                    }
                    Spacer(Modifier.height(10.dp))
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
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
                            colors = ButtonDefaults.buttonColors(containerColor = MusifyAccent, contentColor = Color.White),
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
                            CircularProgressIndicator(color = MusifyVioletGlow)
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
                                    .border(1.dp, MusifyCardBorder, RoundedCornerShape(12.dp))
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
                                    color = MusifyVioletGlow,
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
private fun SectionHeaderRow(
    title: String,
    actionLabel: String,
    onActionClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            color = Color.White,
            fontSize = 20.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-0.3).sp
        )
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .clickable { onActionClick() }
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = actionLabel,
                color = MusifyVioletGlow,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.width(3.dp))
            Icon(
                imageVector = Icons.Rounded.ArrowForward,
                contentDescription = actionLabel,
                tint = MusifyVioletGlow,
                modifier = Modifier.size(15.dp)
            )
        }
    }
}

@Composable
private fun HeroMoodBannerCard(
    slide: HeroSlideSpec,
    coverArtUrl: String?,
    pageCount: Int,
    currentPage: Int,
    onPlayClick: () -> Unit
) {
    Tactile3DCard(
        modifier = Modifier
            .fillMaxWidth()
            .height(206.dp),
        shape = RoundedCornerShape(26.dp),
        highlightGradient = Brush.linearGradient(listOf(slide.bgTop, slide.bgBottom)),
        rimColor = MusifyVioletGlow.copy(alpha = 0.38f),
        elevation = 12.dp,
        pressTiltX = -1.8f,
        pressTiltY = 2.0f,
        onClick = onPlayClick
    ) {
        // Atmospheric moonlight glow + neon violet aura
        Canvas(modifier = Modifier.matchParentSize()) {
            val moonCenter = Offset(size.width * 0.72f, size.height * 0.34f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        slide.moonColor.copy(alpha = 0.85f),
                        MusifyAccent.copy(alpha = 0.42f),
                        Color.Transparent
                    ),
                    center = moonCenter,
                    radius = size.height * 0.78f
                ),
                radius = size.height * 0.78f,
                center = moonCenter
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.85f),
                        slide.moonColor.copy(alpha = 0.55f),
                        Color.Transparent
                    ),
                    center = moonCenter,
                    radius = size.height * 0.26f
                ),
                radius = size.height * 0.26f,
                center = moonCenter
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(MusifyMagenta.copy(alpha = 0.22f), Color.Transparent),
                    center = Offset(size.width * 0.16f, size.height * 0.82f),
                    radius = size.width * 0.45f
                ),
                radius = size.width * 0.45f,
                center = Offset(size.width * 0.16f, size.height * 0.82f)
            )
        }

        // Right-side blended artwork silhouette
        if (!coverArtUrl.isNullOrBlank()) {
            AsyncImage(
                model = coverArtUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alpha = 0.78f,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxWidth(0.66f)
                    .fillMaxSize()
            )
        }

        // Dark left-to-right readability vignette
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(
                            Color(0xE60B051A),
                            Color(0xA614092C),
                            Color(0x3314092C)
                        )
                    )
                )
        )

        SpecularSheenOverlay(modifier = Modifier.matchParentSize(), topAlpha = 0.14f)

        // Page indicator lives inside the banner (bottom-center)
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            repeat(pageCount) { idx ->
                val active = currentPage == idx
                val dotWidth by animateDpAsState(if (active) 24.dp else 7.dp, tween(260), label = "heroDotW")
                Box(
                    modifier = Modifier
                        .padding(horizontal = 4.dp)
                        .width(dotWidth)
                        .height(7.dp)
                        .clip(RoundedCornerShape(50))
                        .background(if (active) MusifyVioletGlow else Color.White.copy(alpha = 0.32f))
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 22.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    text = slide.line1,
                    color = Color.White,
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Black,
                    lineHeight = 34.sp,
                    letterSpacing = (-0.6).sp
                )
                Text(
                    text = buildAnnotatedString {
                        withStyle(SpanStyle(color = Color.White, fontWeight = FontWeight.Black)) {
                            append(slide.line2Prefix)
                        }
                        withStyle(SpanStyle(color = MusifyVioletGlow, fontWeight = FontWeight.Black)) {
                            append(slide.line2Highlight)
                        }
                    },
                    fontSize = 30.sp,
                    lineHeight = 34.sp,
                    letterSpacing = (-0.6).sp
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = slide.subtitle,
                    color = Color.White.copy(alpha = 0.78f),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            // Glowing Neon Purple Circular Play Button
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .depth3DSurface(
                        shape = CircleShape,
                        elevation = 12.dp,
                        spotColor = MusifyAccent,
                        ambientColor = MusifyAccent,
                        rimColor = Color.White.copy(alpha = 0.30f)
                    )
                    .clip(CircleShape)
                    .background(Brush.linearGradient(listOf(Color(0xFF8A12FF), MusifyAccent)))
                    .clickable { onPlayClick() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = "Play",
                    tint = Color.White,
                    modifier = Modifier.size(30.dp)
                )
            }
        }
        if (rememberIsChristmasActive()) {
            ChristmasSnowCapOverlay(
                modifier = Modifier.align(Alignment.TopCenter),
                variant = 2,
                alpha = 0.90f
            )
        }
    }
}

@Composable
private fun ExploreGlassCard(
    tile: ExploreTileSpec,
    coverUrl: String?,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Tactile3DCard(
        modifier = modifier.height(82.dp),
        shape = RoundedCornerShape(18.dp),
        highlightGradient = Brush.linearGradient(listOf(tile.gradStart, tile.gradEnd)),
        rimColor = tile.glowColor.copy(alpha = 0.34f),
        elevation = 7.dp,
        pressTiltX = -2.4f,
        pressTiltY = 2.6f,
        onClick = onClick
    ) {
        if (!coverUrl.isNullOrBlank()) {
            AsyncImage(
                model = coverUrl,
                contentDescription = tile.title,
                contentScale = ContentScale.Crop,
                alpha = 0.60f,
                modifier = Modifier.matchParentSize()
            )
        }
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(
                    Brush.radialGradient(
                        colors = listOf(tile.glowColor.copy(alpha = 0.32f), Color.Transparent),
                        center = Offset(140f, 35f),
                        radius = 180f
                    )
                )
        )
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Black.copy(alpha = 0.05f), Color.Black.copy(alpha = 0.55f))
                    )
                )
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Icon(
                imageVector = tile.icon,
                contentDescription = tile.title,
                tint = Color(0xFFC77DFF),
                modifier = Modifier.size(24.dp)
            )
            Text(
                text = tile.title,
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun CategoryCircleBadge(
    spec: CategoryCircleSpec,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(if (isPressed) 0.93f else 1f, spring(0.72f, 480f), label = "catScale")

    Column(
        modifier = Modifier
            .width(58.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clickable(interactionSource = interactionSource, indication = null) { onClick() },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(50.dp)
                .depth3DSurface(
                    shape = CircleShape,
                    elevation = 6.dp,
                    spotColor = spec.accent,
                    rimColor = spec.accent.copy(alpha = 0.40f)
                )
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        listOf(spec.accent.copy(alpha = 0.28f), spec.bgTint)
                    )
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = spec.icon,
                contentDescription = spec.label,
                tint = spec.accent,
                modifier = Modifier.size(24.dp)
            )
        }
        Spacer(Modifier.height(7.dp))
        Text(
            text = spec.label,
            color = Color.White.copy(alpha = 0.80f),
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecentlyAddedSquareCard(
    song: Song,
    onMoreClick: () -> Unit,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(if (isPressed) 0.96f else 1f, spring(0.72f, 460f), label = "recScale")

    Column(
        modifier = Modifier
            .width(84.dp)
            .graphicsLayer {
                cameraDistance = 14f * density
                scaleX = scale
                scaleY = scale
            }
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
                onLongClick = onMoreClick
            )
    ) {
        Box(
            modifier = Modifier
                .size(84.dp)
                .depth3DSurface(
                    shape = RoundedCornerShape(14.dp),
                    elevation = 7.dp,
                    rimColor = MusifyCardBorder
                )
                .clip(RoundedCornerShape(14.dp))
                .background(MusifySurface)
        ) {
            AsyncImage(
                model = song.thumbnailUrl,
                contentDescription = song.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            SpecularSheenOverlay(modifier = Modifier.matchParentSize(), topAlpha = 0.12f)
        }
        Spacer(Modifier.height(7.dp))
        Text(
            text = song.title,
            color = Color.White,
            fontWeight = FontWeight.SemiBold,
            fontSize = 12.sp,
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
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(if (isPressed) 0.965f else 1f, spring(0.72f, 460f), label = "stScale")
    val tiltY by animateFloatAsState(if (isPressed) 3.5f else 0f, spring(0.72f, 460f), label = "stTiltY")
    Column(
        modifier = Modifier
            .width(154.dp)
            .graphicsLayer {
                cameraDistance = 14f * density
                scaleX = scale
                scaleY = scale
                rotationY = tiltY
            }
            .clickable(interactionSource = interactionSource, indication = null) { onClick() }
    ) {
        Box(
            modifier = Modifier
                .size(154.dp)
                .depth3DSurface(
                    shape = RoundedCornerShape(20.dp),
                    elevation = if (isPressed) 4.dp else 10.dp,
                    rimColor = MusifyVioletGlow.copy(alpha = 0.30f)
                )
                .clip(RoundedCornerShape(20.dp))
                .background(Brush.linearGradient(listOf(c1.copy(alpha = 0.82f), c2.copy(alpha = 0.92f))))
        ) {
            SpecularSheenOverlay(modifier = Modifier.matchParentSize(), topAlpha = 0.20f)
            Box(modifier = Modifier.fillMaxSize().padding(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(preset.category.uppercase(), color = Color.White.copy(alpha = 0.9f), fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    Text(
                        text = badgeText,
                        color = Color.White,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 1.1.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.Black.copy(alpha = 0.45f))
                            .border(0.8.dp, Color.White.copy(alpha = 0.28f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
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
                            .border(2.2.dp, MusifyVioletGlow.copy(alpha = 0.9f), CircleShape)
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(70.dp)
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
                            modifier = Modifier.size(32.dp)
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
            if (rememberIsChristmasActive()) {
                ChristmasSnowCapOverlay(
                    modifier = Modifier.align(Alignment.TopCenter),
                    variant = (preset.id.hashCode() and 0x7fffffff) % 3,
                    alpha = 0.92f
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(preset.subtitle, color = MusifyTextMuted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun AlbumTrackCard(song: Song, onMoreClick: () -> Unit = {}, onClick: () -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(if (isPressed) 0.968f else 1f, spring(0.72f, 460f), label = "albScale")
    val tiltX by animateFloatAsState(if (isPressed) -2.5f else 0f, spring(0.72f, 460f), label = "albTiltX")
    Column(
        modifier = Modifier
            .width(142.dp)
            .graphicsLayer {
                cameraDistance = 14f * density
                scaleX = scale
                scaleY = scale
                rotationX = tiltX
            }
            .clickable(interactionSource = interactionSource, indication = null) { onClick() }
    ) {
        Box(
            modifier = Modifier
                .size(142.dp)
                .depth3DSurface(
                    shape = RoundedCornerShape(16.dp),
                    elevation = if (isPressed) 4.dp else 9.dp,
                    rimColor = MusifyCardBorder
                )
                .clip(RoundedCornerShape(16.dp))
                .background(MusifySurface)
        ) {
            AsyncImage(
                model = song.thumbnailUrl,
                contentDescription = song.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            SpecularSheenOverlay(modifier = Modifier.matchParentSize(), topAlpha = 0.12f)
            if (rememberIsChristmasActive()) {
                ChristmasSnowCapOverlay(
                    modifier = Modifier.align(Alignment.TopCenter),
                    variant = (song.id.hashCode() and 0x7fffffff) % 3,
                    alpha = 0.90f
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(song.title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(song.artist, color = MusifyTextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(
                onClick = onMoreClick,
                modifier = Modifier.size(26.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = "More options",
                    tint = MusifyTextMuted,
                    modifier = Modifier.size(17.dp)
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
        colors = listOf(Color(0xFF150E26), Color(0xFF2D1954), Color(0xFF150E26)),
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
                            Box(modifier = Modifier.size(128.dp).clip(RoundedCornerShape(14.dp)).background(shimmerBrush))
                            Box(modifier = Modifier.width(98.dp).height(12.dp).clip(RoundedCornerShape(4.dp)).background(shimmerBrush))
                        }
                    }
                }
            }
        }
    }
}
