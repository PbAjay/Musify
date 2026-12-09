package com.ajayrajesh.musify.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ajayrajesh.musify.ai.TasteEngine
import com.ajayrajesh.musify.model.ArtistSeed
import com.ajayrajesh.musify.ui.theme.MusifyAccent
import com.ajayrajesh.musify.ui.theme.MusifyBackground
import com.ajayrajesh.musify.ui.theme.MusifyEmerald
import com.ajayrajesh.musify.ui.theme.MusifySurface
import com.ajayrajesh.musify.ui.theme.MusifySurfaceElevated
import com.ajayrajesh.musify.ui.theme.MusifyTextMuted

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OnboardingScreen(
    onComplete: (List<String>, List<String>) -> Unit,
    onSkip: () -> Unit
) {
    val selectedArtists = remember { mutableStateListOf<String>() }
    val selectedStyles = remember { mutableStateListOf<String>() }
    var regionFilter by remember { mutableStateOf("All") }

    val visibleArtists = remember(regionFilter) {
        when (regionFilter) {
            "Indian" -> TasteEngine.ONBOARDING_ARTISTS.filter { it.region == "Indian" }
            "Global" -> TasteEngine.ONBOARDING_ARTISTS.filter { it.region == "Global" }
            else -> TasteEngine.ONBOARDING_ARTISTS
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF1D0E36), MusifyBackground, Color(0xFF09080E))
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = MusifyEmerald, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("Welcome to Musify", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Black)
            }
            TextButton(onClick = onSkip) {
                Text("Skip", color = MusifyTextMuted, fontWeight = FontWeight.SemiBold)
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            Column {
                Text(
                    text = "Shape your personal sound",
                    color = Color.White,
                    fontSize = 25.sp,
                    fontWeight = FontWeight.Black
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Pick as many Indian or foreign artists and music styles as you want. Your Home feed adapts immediately.",
                    color = MusifyTextMuted,
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
            }

            // Step 1: Artists (unlimited picks)
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "1. Favorite Artists (No limit)",
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Text(
                        text = "${selectedArtists.size} picked",
                        color = if (selectedArtists.isNotEmpty()) MusifyEmerald else MusifyTextMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(listOf("All", "Indian", "Global")) { filter ->
                        FilterChip(
                            selected = regionFilter == filter,
                            onClick = { regionFilter = filter },
                            label = { Text(filter, fontSize = 12.sp, fontWeight = FontWeight.Bold) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MusifyEmerald,
                                selectedLabelColor = Color.Black,
                                containerColor = MusifySurfaceElevated,
                                labelColor = Color.White
                            )
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    visibleArtists.forEach { artist ->
                        val picked = artist.name in selectedArtists
                        ArtistSelectableCard(
                            artist = artist,
                            selected = picked,
                            onToggle = {
                                if (picked) selectedArtists.remove(artist.name)
                                else selectedArtists.add(artist.name)
                            }
                        )
                    }
                }
            }

            // Step 2: Music styles & instruments (unlimited picks)
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "2. Vibes, Styles & Instruments",
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Text(
                        text = "${selectedStyles.size} picked",
                        color = if (selectedStyles.isNotEmpty()) MusifyEmerald else MusifyTextMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TasteEngine.ONBOARDING_STYLES.forEach { (styleName, hint) ->
                        val picked = styleName in selectedStyles
                        Column(
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (picked) MusifyEmerald.copy(alpha = 0.20f) else MusifySurface)
                                .border(
                                    width = if (picked) 1.5.dp else 1.dp,
                                    color = if (picked) MusifyEmerald else Color.White.copy(alpha = 0.10f),
                                    shape = RoundedCornerShape(14.dp)
                                )
                                .clickable {
                                    if (picked) selectedStyles.remove(styleName)
                                    else selectedStyles.add(styleName)
                                }
                                .padding(horizontal = 13.dp, vertical = 9.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = styleName,
                                    color = if (picked) MusifyEmerald else Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp
                                )
                                if (picked) {
                                    Spacer(Modifier.width(5.dp))
                                    Icon(Icons.Rounded.Check, contentDescription = null, tint = MusifyEmerald, modifier = Modifier.size(14.dp))
                                }
                            }
                            Text(
                                text = hint,
                                color = MusifyTextMuted,
                                fontSize = 11.sp
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(MusifyBackground.copy(alpha = 0.96f))
                .padding(horizontal = 18.dp, vertical = 12.dp)
        ) {
            Button(
                onClick = { onComplete(selectedArtists.toList(), selectedStyles.toList()) },
                colors = ButtonDefaults.buttonColors(containerColor = MusifyEmerald, contentColor = Color.Black),
                shape = RoundedCornerShape(50),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
            ) {
                Text(
                    text = if (selectedArtists.isEmpty() && selectedStyles.isEmpty()) {
                        "Continue with Smart Defaults"
                    } else {
                        "Build My Home (${selectedArtists.size + selectedStyles.size} selected)"
                    },
                    fontWeight = FontWeight.Black,
                    fontSize = 14.sp
                )
            }
        }
    }
}

@Composable
private fun ArtistSelectableCard(
    artist: ArtistSeed,
    selected: Boolean,
    onToggle: () -> Unit
) {
    val c1 = Color(artist.accentHex)
    Column(
        modifier = Modifier
            .width(104.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) c1.copy(alpha = 0.24f) else MusifySurface)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) MusifyEmerald else Color.White.copy(alpha = 0.08f),
                shape = RoundedCornerShape(14.dp)
            )
            .clickable { onToggle() }
            .padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(contentAlignment = Alignment.BottomEnd) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(Brush.linearGradient(listOf(c1, c1.copy(alpha = 0.45f)))),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = artist.name.split(" ").mapNotNull { it.firstOrNull()?.uppercaseChar() }.take(2).joinToString(""),
                    color = Color.White,
                    fontWeight = FontWeight.Black,
                    fontSize = 17.sp
                )
                if (artist.imageUrl.isNotBlank()) {
                    AsyncImage(
                        model = artist.imageUrl,
                        contentDescription = artist.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().clip(CircleShape)
                    )
                }
            }
            if (selected) {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(MusifyEmerald),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Check, contentDescription = null, tint = Color.Black, modifier = Modifier.size(13.dp))
                }
            }
        }
        Spacer(Modifier.height(7.dp))
        Text(
            text = artist.name,
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
        Text(
            text = artist.region,
            color = MusifyTextMuted,
            fontSize = 10.sp,
            textAlign = TextAlign.Center
        )
    }
}
