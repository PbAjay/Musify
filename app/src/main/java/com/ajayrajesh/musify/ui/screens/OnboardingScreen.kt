package com.ajayrajesh.musify.ui.screens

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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ajayrajesh.musify.ui.components.MusifyMediaArtCatalog
import com.ajayrajesh.musify.ui.theme.MusifyAccent
import com.ajayrajesh.musify.ui.theme.MusifyBackground
import com.ajayrajesh.musify.ui.theme.MusifyCardBorder
import com.ajayrajesh.musify.ui.theme.MusifyEmerald
import com.ajayrajesh.musify.ui.theme.MusifyTextMuted
import com.ajayrajesh.musify.ui.theme.MusifyVioletGlow
import com.ajayrajesh.musify.viewmodel.MusifyViewModel

private data class LanguageCardSpec(
    val name: String,
    val nativeScript: String,
    val c1: Color,
    val c2: Color
)

private data class ArtistPickSpec(
    val name: String,
    val language: String,
    val c1: Color,
    val c2: Color
)

@Composable
fun OnboardingScreen(
    vm: MusifyViewModel,
    onComplete: (artists: List<String>, languages: List<String>) -> Unit,
    onSkip: () -> Unit
) {
    var step by remember { mutableIntStateOf(0) }
    val selectedLanguages = remember { mutableStateListOf<String>() }
    val selectedArtists = remember { mutableStateListOf<String>() }
    val artistImageMap by vm.artistImageMap.collectAsStateWithLifecycle()

    val languages = remember {
        listOf(
            LanguageCardSpec("Malayalam", "മലയാളം", Color(0xFF7C3AED), Color(0xFF2E1065)),
            LanguageCardSpec("Tamil", "தமிழ்", Color(0xFFEC4899), Color(0xFF4C0519)),
            LanguageCardSpec("Hindi", "हिन्दी", Color(0xFFEA580C), Color(0xFF431407)),
            LanguageCardSpec("Telugu", "తెలుగు", Color(0xFF2563EB), Color(0xFF172554)),
            LanguageCardSpec("Kannada", "ಕನ್ನಡ", Color(0xFFD97706), Color(0xFF451A03)),
            LanguageCardSpec("Punjabi", "ਪੰਜਾਬੀ", Color(0xFFDC2626), Color(0xFF450A0A)),
            LanguageCardSpec("Bengali", "বাংলা", Color(0xFF0D9488), Color(0xFF042F2E)),
            LanguageCardSpec("Marathi", "मराठी", Color(0xFF9333EA), Color(0xFF3B0764)),
            LanguageCardSpec("Gujarati", "ગુજરાતી", Color(0xFF4F46E5), Color(0xFF1E1B4B)),
            LanguageCardSpec("English", "Global", Color(0xFF0EA5E9), Color(0xFF082F49))
        )
    }

    val allArtists = remember {
        listOf(
            // Malayalam
            ArtistPickSpec("Sushin Shyam", "Malayalam", Color(0xFF7C3AED), Color(0xFF1E1B4B)),
            ArtistPickSpec("Jakes Bejoy", "Malayalam", Color(0xFF9333EA), Color(0xFF3B0764)),
            ArtistPickSpec("ARJN", "Malayalam", Color(0xFF4F46E5), Color(0xFF0F172A)),
            ArtistPickSpec("Dabzee", "Malayalam", Color(0xFFDB2777), Color(0xFF4C0519)),
            ArtistPickSpec("Vineeth Sreenivasan", "Malayalam", Color(0xFF2563EB), Color(0xFF172554)),
            ArtistPickSpec("Hesham Abdul Wahab", "Malayalam", Color(0xFF8B5CF6), Color(0xFF2E1065)),
            // Tamil
            ArtistPickSpec("Anirudh Ravichander", "Tamil", Color(0xFF9327FF), Color(0xFF2E1065)),
            ArtistPickSpec("Sai Abhyankkar", "Tamil", Color(0xFFEC4899), Color(0xFF4C0519)),
            ArtistPickSpec("A.R. Rahman", "Tamil", Color(0xFF6366F1), Color(0xFF1E1B4B)),
            ArtistPickSpec("Yuvan Shankar Raja", "Tamil", Color(0xFFEA580C), Color(0xFF431407)),
            ArtistPickSpec("Santhosh Narayanan", "Tamil", Color(0xFF0D9488), Color(0xFF042F2E)),
            ArtistPickSpec("Paal Dabba", "Tamil", Color(0xFFDC2626), Color(0xFF450A0A)),
            // Hindi
            ArtistPickSpec("Arijit Singh", "Hindi", Color(0xFFDB2777), Color(0xFF4C0519)),
            ArtistPickSpec("Pritam", "Hindi", Color(0xFF7C3AED), Color(0xFF2E1065)),
            ArtistPickSpec("Vishal Mishra", "Hindi", Color(0xFFEA580C), Color(0xFF431407)),
            ArtistPickSpec("Shreya Ghoshal", "Hindi", Color(0xFF9333EA), Color(0xFF3B0764)),
            // Telugu / Kannada / Punjabi / Bengali / Marathi / Gujarati
            ArtistPickSpec("Devi Sri Prasad", "Telugu", Color(0xFF2563EB), Color(0xFF172554)),
            ArtistPickSpec("Thaman S", "Telugu", Color(0xFF7C3AED), Color(0xFF1E1B4B)),
            ArtistPickSpec("Ravi Basrur", "Kannada", Color(0xFFD97706), Color(0xFF451A03)),
            ArtistPickSpec("Diljit Dosanjh", "Punjabi", Color(0xFFDC2626), Color(0xFF450A0A)),
            ArtistPickSpec("AP Dhillon", "Punjabi", Color(0xFF9327FF), Color(0xFF2E1065)),
            ArtistPickSpec("Anupam Roy", "Bengali", Color(0xFF0D9488), Color(0xFF042F2E)),
            ArtistPickSpec("Ajay-Atul", "Marathi", Color(0xFF9333EA), Color(0xFF3B0764)),
            ArtistPickSpec("Aditya Gadhvi", "Gujarati", Color(0xFF4F46E5), Color(0xFF1E1B4B)),
            // English
            ArtistPickSpec("The Weeknd", "English", Color(0xFFDC2626), Color(0xFF1F070E)),
            ArtistPickSpec("Billie Eilish", "English", Color(0xFF0EA5E9), Color(0xFF082F49)),
            ArtistPickSpec("Travis Scott", "English", Color(0xFF7C3AED), Color(0xFF1E1B4B)),
            ArtistPickSpec("Sabrina Carpenter", "English", Color(0xFFEC4899), Color(0xFF4C0519))
        )
    }

    val filteredArtists = remember(selectedLanguages.toList()) {
        if (selectedLanguages.isEmpty()) allArtists
        else allArtists.filter { it.language in selectedLanguages }.ifEmpty { allArtists }
    }

    // Automatically prefetch real high-res portraits for all visible artists!
    LaunchedEffect(step, filteredArtists) {
        if (step == 1) {
            vm.prefetchArtistPortraits(filteredArtists.map { it.name })
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(listOf(Color(0xFF170833), Color(0xFF0A0616), MusifyBackground))
            )
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (step == 1) {
                    IconButton(onClick = { step = 0 }) {
                        Icon(Icons.Rounded.ArrowBack, contentDescription = "Back", tint = Color.White)
                    }
                }
                Column {
                    Text(
                        text = if (step == 0) "Step 1 of 2 • Languages" else "Step 2 of 2 • Favorite Artists",
                        color = MusifyVioletGlow,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (step == 0) "Pick your music languages" else "Choose artists you love",
                        color = Color.White,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Black
                    )
                }
            }
            TextButton(onClick = onSkip) {
                Text("Skip", color = MusifyTextMuted, fontWeight = FontWeight.SemiBold)
            }
        }

        Text(
            text = if (step == 0) "Taste AI uses your languages to build custom mixes every time."
            else "Select as many artists as you want — Taste AI learns from every play.",
            color = MusifyTextMuted,
            fontSize = 13.sp,
            modifier = Modifier.padding(top = 4.dp, bottom = 14.dp)
        )

        if (step == 0) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 16.dp),
                modifier = Modifier.weight(1f)
            ) {
                items(languages) { lang ->
                    val chosen = lang.name in selectedLanguages
                    val bgPhoto = MusifyMediaArtCatalog.languageImages[lang.name]
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(98.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(Brush.linearGradient(listOf(lang.c1, lang.c2)))
                            .border(
                                width = if (chosen) 2.5.dp else 1.dp,
                                color = if (chosen) Color.White else MusifyCardBorder,
                                shape = RoundedCornerShape(18.dp)
                            )
                            .clickable {
                                if (chosen) selectedLanguages.remove(lang.name)
                                else selectedLanguages.add(lang.name)
                            }
                    ) {
                        if (!bgPhoto.isNullOrBlank()) {
                            AsyncImage(
                                model = bgPhoto,
                                contentDescription = lang.name,
                                contentScale = ContentScale.Crop,
                                alpha = 0.55f,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        listOf(Color.Black.copy(alpha = 0.15f), Color.Black.copy(alpha = 0.72f))
                                    )
                                )
                        )
                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(14.dp)
                        ) {
                            Text(lang.nativeScript, color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Text(lang.name, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Black)
                        }
                        if (chosen) {
                            Box(
                                modifier = Modifier
                                    .padding(10.dp)
                                    .size(26.dp)
                                    .align(Alignment.TopEnd)
                                    .clip(CircleShape)
                                    .background(MusifyEmerald),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }

            Button(
                onClick = { step = 1 },
                enabled = selectedLanguages.isNotEmpty(),
                colors = ButtonDefaults.buttonColors(containerColor = MusifyAccent, contentColor = Color.White),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp).height(52.dp)
            ) {
                Text("Next: Pick Artists (${selectedLanguages.size} selected)", fontWeight = FontWeight.Black, fontSize = 15.sp)
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 16.dp),
                modifier = Modifier.weight(1f)
            ) {
                items(filteredArtists) { artist ->
                    val chosen = artist.name in selectedArtists
                    val photoUrl = artistImageMap[artist.name.lowercase()]
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(Brush.linearGradient(listOf(artist.c1.copy(alpha = 0.65f), artist.c2)))
                            .border(
                                width = if (chosen) 2.2.dp else 1.dp,
                                color = if (chosen) Color.White else MusifyCardBorder,
                                shape = RoundedCornerShape(16.dp)
                            )
                            .clickable {
                                if (chosen) selectedArtists.remove(artist.name)
                                else selectedArtists.add(artist.name)
                            }
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.35f))
                                .border(1.5.dp, if (chosen) MusifyEmerald else Color.White.copy(alpha = 0.25f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            if (!photoUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = photoUrl,
                                    contentDescription = artist.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                            }
                            if (chosen) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(MusifyAccent.copy(alpha = 0.55f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Rounded.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
                                }
                            }
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(artist.name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(artist.language, color = Color.White.copy(alpha = 0.78f), fontSize = 11.sp)
                        }
                    }
                }
            }

            Button(
                onClick = { onComplete(selectedArtists.toList(), selectedLanguages.toList()) },
                colors = ButtonDefaults.buttonColors(containerColor = MusifyAccent, contentColor = Color.White),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp).height(52.dp)
            ) {
                Text("Start Listening (${selectedArtists.size} artists)", fontWeight = FontWeight.Black, fontSize = 15.sp)
            }
        }
    }
}
