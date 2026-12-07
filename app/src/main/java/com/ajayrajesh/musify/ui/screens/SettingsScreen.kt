package com.ajayrajesh.musify.ui.screens

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ajayrajesh.musify.BuildConfig
import com.ajayrajesh.musify.R
import com.ajayrajesh.musify.model.AudioQuality
import com.ajayrajesh.musify.model.SpatialAudioMode
import com.ajayrajesh.musify.ui.theme.MusifyAccent
import com.ajayrajesh.musify.ui.theme.MusifyBackground
import com.ajayrajesh.musify.ui.theme.MusifyBlue
import com.ajayrajesh.musify.ui.theme.MusifyEmerald
import com.ajayrajesh.musify.ui.theme.MusifyMagenta
import com.ajayrajesh.musify.ui.theme.MusifySurface
import com.ajayrajesh.musify.ui.theme.MusifyTextMuted
import com.ajayrajesh.musify.viewmodel.MusifyViewModel

private enum class SettingsPage {
    MENU, SPATIAL_AUDIO, PERSONAL_AI, STREAM_QUALITY, ACCOUNT_API, ABOUT_UPDATES
}

@Composable
fun SettingsScreen(vm: MusifyViewModel) {
    val settings by vm.settings.collectAsState()
    var activePage by remember { mutableStateOf(SettingsPage.MENU) }

    Crossfade(
        targetState = activePage,
        label = "settingsNav",
        modifier = Modifier
            .fillMaxSize()
            .background(MusifyBackground)
            .statusBarsPadding()
    ) { page ->
        when (page) {
            SettingsPage.MENU -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Settings",
                        color = Color.White,
                        fontSize = 28.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Spacer(modifier = Modifier.height(4.dp))

                    SettingsCategoryRow(
                        icon = Icons.Rounded.GraphicEq,
                        iconTint = MusifyEmerald,
                        title = "Spatial Audio & Enhancer",
                        subtitle = settings.spatialAudioMode.label,
                        onClick = { activePage = SettingsPage.SPATIAL_AUDIO }
                    )

                    SettingsCategoryRow(
                        icon = Icons.Rounded.AutoAwesome,
                        iconTint = MusifyMagenta,
                        title = "Personal AI Recommendations",
                        subtitle = if (settings.personalAiEnabled) "Active • Learning your taste" else "Off • Pure editorial mixes",
                        onClick = { activePage = SettingsPage.PERSONAL_AI }
                    )

                    SettingsCategoryRow(
                        icon = Icons.Rounded.HighQuality,
                        iconTint = MusifyAccent,
                        title = "Stream Quality",
                        subtitle = settings.audioQuality.label,
                        onClick = { activePage = SettingsPage.STREAM_QUALITY }
                    )

                    SettingsCategoryRow(
                        icon = Icons.Rounded.Person,
                        iconTint = MusifyBlue,
                        title = "Account & API",
                        subtitle = settings.listenerName.ifBlank { "Optional profile & YouTube key" },
                        onClick = { activePage = SettingsPage.ACCOUNT_API }
                    )

                    SettingsCategoryRow(
                        icon = Icons.Rounded.Info,
                        iconTint = Color(0xFFF59E0B),
                        title = "About & App Updates",
                        subtitle = "Musify v${BuildConfig.VERSION_NAME}",
                        onClick = { activePage = SettingsPage.ABOUT_UPDATES }
                    )
                }
            }

            SettingsPage.SPATIAL_AUDIO -> {
                SettingsSubPage(
                    title = "Spatial Audio & Enhancer",
                    onBack = { activePage = SettingsPage.MENU }
                ) {
                    Text(
                        "Real-time 10-band multi-band DSP for 3D headphone separation, crisp vocals, and deep punch.",
                        color = MusifyTextMuted,
                        fontSize = 13.sp
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(MusifySurface)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SpatialAudioMode.entries.forEach { mode ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { vm.setSpatialAudioMode(mode) }
                                    .padding(vertical = 6.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = settings.spatialAudioMode == mode,
                                    onClick = { vm.setSpatialAudioMode(mode) },
                                    colors = RadioButtonDefaults.colors(selectedColor = MusifyEmerald)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(mode.label, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                    Text(mode.description, color = MusifyTextMuted, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }

            SettingsPage.PERSONAL_AI -> {
                SettingsSubPage(
                    title = "Personal AI",
                    onBack = { activePage = SettingsPage.MENU }
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(MusifySurface)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Personal AI Recommendations", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                Text(
                                    if (settings.personalAiEnabled)
                                        "ON — Learns your favorite artists & personalizes Home mixes"
                                    else
                                        "OFF — Shows editorial mixes without tracking history",
                                    color = if (settings.personalAiEnabled) MusifyEmerald else MusifyTextMuted,
                                    fontSize = 12.sp
                                )
                            }
                            Switch(
                                checked = settings.personalAiEnabled,
                                onCheckedChange = { vm.updateSettings(personalAiEnabled = it) },
                                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = MusifyAccent)
                            )
                        }

                        if (settings.personalAiEnabled) {
                            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("AI Auto-Queue Similar Songs", color = Color.White, fontWeight = FontWeight.SemiBold)
                                    Text("Automatically queue matching tracks after playback", color = MusifyTextMuted, fontSize = 12.sp)
                                }
                                Switch(
                                    checked = settings.autoQueueRecommendations,
                                    onCheckedChange = { vm.updateSettings(autoQueue = it) },
                                    colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = MusifyAccent)
                                )
                            }

                            OutlinedButton(
                                onClick = { vm.resetPersonalAiData() },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Reset AI Listening History", color = MusifyMagenta)
                            }
                        }
                    }
                }
            }

            SettingsPage.STREAM_QUALITY -> {
                SettingsSubPage(
                    title = "Stream Quality",
                    onBack = { activePage = SettingsPage.MENU }
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(MusifySurface)
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        AudioQuality.entries.forEach { quality ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { vm.updateSettings(audioQuality = quality) }
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = settings.audioQuality == quality,
                                    onClick = { vm.updateSettings(audioQuality = quality) },
                                    colors = RadioButtonDefaults.colors(selectedColor = MusifyAccent)
                                )
                                Text(quality.label, color = Color.White, fontSize = 15.sp)
                            }
                        }
                    }
                }
            }

            SettingsPage.ACCOUNT_API -> {
                var listenerName by remember(settings.listenerName) { mutableStateOf(settings.listenerName) }
                var gmailProfile by remember(settings.gmailProfile) { mutableStateOf(settings.gmailProfile) }
                var youtubeApiKey by remember(settings.youtubeApiKey) { mutableStateOf(settings.youtubeApiKey) }

                SettingsSubPage(
                    title = "Account & API",
                    onBack = { activePage = SettingsPage.MENU }
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(MusifySurface)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedTextField(
                            value = listenerName,
                            onValueChange = { listenerName = it },
                            label = { Text("Display Name") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = gmailProfile,
                            onValueChange = { gmailProfile = it },
                            label = { Text("Gmail Tag (Optional)") },
                            placeholder = { Text("you@gmail.com") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = youtubeApiKey,
                            onValueChange = { youtubeApiKey = it },
                            label = { Text("YouTube Data API v3 Key (Optional)") },
                            placeholder = { Text("Leave blank — works automatically without key") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            onClick = {
                                vm.updateSettings(
                                    listenerName = listenerName,
                                    gmailProfile = gmailProfile,
                                    youtubeApiKey = youtubeApiKey
                                )
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = MusifyAccent),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Save Changes", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            SettingsPage.ABOUT_UPDATES -> {
                SettingsSubPage(
                    title = "About & Updates",
                    onBack = { activePage = SettingsPage.MENU }
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(MusifySurface)
                            .padding(22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.musify_logo),
                            contentDescription = "Musify Logo",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(92.dp)
                                .clip(RoundedCornerShape(22.dp))
                        )
                        Text("Musify", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                        Text("By Ajay Rajesh", color = MusifyMagenta, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = "Version ${BuildConfig.VERSION_NAME}",
                            color = MusifyTextMuted,
                            fontSize = 13.sp
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Button(
                            onClick = { vm.checkForAppUpdates(silent = false) },
                            colors = ButtonDefaults.buttonColors(containerColor = MusifyAccent),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Check for App Updates", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsCategoryRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MusifySurface)
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(iconTint.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(imageVector = icon, contentDescription = null, tint = iconTint)
        }
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text(subtitle, color = MusifyTextMuted, fontSize = 12.sp)
        }
        Icon(imageVector = Icons.Rounded.ChevronRight, contentDescription = null, tint = MusifyTextMuted)
    }
}

@Composable
private fun SettingsSubPage(
    title: String,
    onBack: () -> Unit,
    content: @Composable () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Rounded.ArrowBack, contentDescription = "Back", tint = Color.White)
            }
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = title,
                color = Color.White,
                fontSize = 21.sp,
                fontWeight = FontWeight.ExtraBold
            )
        }
        Spacer(modifier = Modifier.height(14.dp))
        content()
        Spacer(modifier = Modifier.height(24.dp))
    }
}
