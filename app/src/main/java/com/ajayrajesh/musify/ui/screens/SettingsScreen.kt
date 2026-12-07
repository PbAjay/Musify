package com.ajayrajesh.musify.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ajayrajesh.musify.BuildConfig
import com.ajayrajesh.musify.model.AudioQuality
import com.ajayrajesh.musify.model.SpatialAudioMode
import com.ajayrajesh.musify.ui.theme.MusifyAccent
import com.ajayrajesh.musify.ui.theme.MusifyBackground
import com.ajayrajesh.musify.ui.theme.MusifyEmerald
import com.ajayrajesh.musify.ui.theme.MusifyMagenta
import com.ajayrajesh.musify.ui.theme.MusifySurface
import com.ajayrajesh.musify.ui.theme.MusifyTextMuted
import com.ajayrajesh.musify.viewmodel.MusifyViewModel

@Composable
fun SettingsScreen(vm: MusifyViewModel) {
    val settings by vm.settings.collectAsState()

    var listenerName by remember(settings.listenerName) { mutableStateOf(settings.listenerName) }
    var gmailProfile by remember(settings.gmailProfile) { mutableStateOf(settings.gmailProfile) }
    var youtubeApiKey by remember(settings.youtubeApiKey) { mutableStateOf(settings.youtubeApiKey) }
    var selectedQuality by remember(settings.audioQuality) { mutableStateOf(settings.audioQuality) }
    var autoQueue by remember(settings.autoQueueRecommendations) { mutableStateOf(settings.autoQueueRecommendations) }
    var personalAi by remember(settings.personalAiEnabled) { mutableStateOf(settings.personalAiEnabled) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MusifyBackground)
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "Settings",
            color = Color.White,
            fontSize = 28.sp,
            fontWeight = FontWeight.ExtraBold
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MusifySurface)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("Spatial Audio & Beat Enhancer", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(
                "Real-time 10-band multi-band DSP for 3D headphone separation, crisp vocals, and deep punch.",
                color = MusifyTextMuted,
                fontSize = 12.sp
            )
            SpatialAudioMode.entries.forEach { mode ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { vm.setSpatialAudioMode(mode) }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = settings.spatialAudioMode == mode,
                        onClick = { vm.setSpatialAudioMode(mode) },
                        colors = RadioButtonDefaults.colors(selectedColor = MusifyEmerald)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(mode.label, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(mode.description, color = MusifyTextMuted, fontSize = 11.sp)
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MusifySurface)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Personal AI Recommendations", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text(
                        if (personalAi)
                            "ON — Learns your favorite artists & auto-queues matching tracks"
                        else
                            "OFF — Shows pure curated mixes without tracking history",
                        color = if (personalAi) MusifyEmerald else MusifyTextMuted,
                        fontSize = 12.sp
                    )
                }
                Switch(
                    checked = personalAi,
                    onCheckedChange = {
                        personalAi = it
                        vm.updateSettings(personalAiEnabled = it)
                    },
                    colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = MusifyAccent)
                )
            }

            if (personalAi) {
                HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("AI Auto-Queue Similar Songs", color = Color.White, fontWeight = FontWeight.SemiBold)
                        Text("Queue matching songs automatically after playback", color = MusifyTextMuted, fontSize = 12.sp)
                    }
                    Switch(
                        checked = autoQueue,
                        onCheckedChange = {
                            autoQueue = it
                            vm.updateSettings(autoQueue = it)
                        },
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

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MusifySurface)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("Stream Bitrate Quality", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            AudioQuality.entries.forEach { quality ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            selectedQuality = quality
                            vm.updateSettings(audioQuality = quality)
                        }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = selectedQuality == quality,
                        onClick = {
                            selectedQuality = quality
                            vm.updateSettings(audioQuality = quality)
                        },
                        colors = RadioButtonDefaults.colors(selectedColor = MusifyAccent)
                    )
                    Text(quality.label, color = Color.White, fontSize = 14.sp)
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MusifySurface)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Account & API (Optional)", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)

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
                        youtubeApiKey = youtubeApiKey,
                        audioQuality = selectedQuality,
                        autoQueue = autoQueue,
                        personalAiEnabled = personalAi
                    )
                },
                colors = ButtonDefaults.buttonColors(containerColor = MusifyAccent),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Save Settings", fontWeight = FontWeight.Bold)
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MusifySurface)
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("Musify", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
            Text("By Ajay Rajesh", color = MusifyMagenta, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(
                "Version ${BuildConfig.VERSION_NAME} • Ad-Free Spatial Audio Studio",
                color = MusifyTextMuted,
                fontSize = 12.sp
            )
            OutlinedButton(
                onClick = { vm.checkForAppUpdates(silent = false) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Check for App Updates", color = Color.White, fontWeight = FontWeight.SemiBold)
            }
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}
