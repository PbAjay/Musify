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
import com.ajayrajesh.musify.model.AudioQuality
import com.ajayrajesh.musify.ui.theme.MusifyAccent
import com.ajayrajesh.musify.ui.theme.MusifyBackground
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

        // Personal Profile & Optional YouTube API Connection
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MusifySurface)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Personal Profile & YouTube Connection", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)

            OutlinedTextField(
                value = listenerName,
                onValueChange = { listenerName = it },
                label = { Text("Your Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = gmailProfile,
                onValueChange = { gmailProfile = it },
                label = { Text("Personal Gmail (Optional Profile Tag)") },
                placeholder = { Text("you@gmail.com") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = youtubeApiKey,
                onValueChange = { youtubeApiKey = it },
                label = { Text("YouTube Data API v3 Key (Optional)") },
                placeholder = { Text("Leave blank — works instantly without key") },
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
                        autoQueue = autoQueue
                    )
                },
                colors = ButtonDefaults.buttonColors(containerColor = MusifyAccent),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Save Settings", fontWeight = FontWeight.Bold)
            }
        }

        // Audio Stream Quality
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MusifySurface)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("Audio Stream Quality", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(
                "Musify extracts direct audio-only streams for instant background & screen-off playback.",
                color = MusifyTextMuted,
                fontSize = 12.sp
            )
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

            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("AI Auto-Queue Similar Songs", color = Color.White, fontWeight = FontWeight.SemiBold)
                    Text("Automatically queue matching tracks after your song", color = MusifyTextMuted, fontSize = 12.sp)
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
        }

        // Personal AI Reset
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MusifySurface)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Personal AI Taste Engine", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(
                "All listening history and recommendations stay 100% private on your phone.",
                color = MusifyTextMuted,
                fontSize = 12.sp
            )
            OutlinedButton(
                onClick = { vm.resetPersonalAiData() },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Reset Listening History & AI Profile", color = MusifyMagenta)
            }
        }

        // About Section
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MusifySurface)
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("Musify", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
            Text("By Ajay Rajesh", color = MusifyMagenta, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.height(4.dp))
            Text("v1.0.0 • Ad-Free Personal Music Player", color = MusifyTextMuted, fontSize = 12.sp)
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}
