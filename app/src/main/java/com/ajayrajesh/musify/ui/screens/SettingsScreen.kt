package com.ajayrajesh.musify.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import androidx.compose.ui.layout.ContentScale
import com.ajayrajesh.musify.BuildConfig
import com.ajayrajesh.musify.R
import com.ajayrajesh.musify.data.DataUsageTracker
import com.ajayrajesh.musify.model.AudioQuality
import com.ajayrajesh.musify.model.EnhancerLevel
import com.ajayrajesh.musify.audio.studio.AutoEqProfileCatalog
import com.ajayrajesh.musify.audio.studio.CrossfeedLevel
import com.ajayrajesh.musify.model.SpatialAudioMode
import com.ajayrajesh.musify.ui.theme.*
import com.ajayrajesh.musify.viewmodel.MusifyViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.ajayrajesh.musify.ui.components.Tactile3DCard


private enum class SettingsPage(val title: String) {
    ROOT("Settings"),
    SECURITY("Privacy & Backup"),
    ACCOUNT("Profile & Preferences"),
    MEDIA_QUALITY("Media quality"),
    PLAYBACK("Playback"),
    DATA_USAGE("Data usage & saver"),
    AI_PRIVACY("Personal AI & privacy"),
    ABOUT("About & updates")
}

@Composable
fun SettingsScreen(vm: MusifyViewModel, onBack: (() -> Unit)? = null, onSignOut: () -> Unit = {}) {
    var activePage by remember { mutableStateOf(SettingsPage.ROOT) }

    LaunchedEffect(activePage) {
        if (activePage == SettingsPage.DATA_USAGE || activePage == SettingsPage.ROOT) {
            vm.refreshDataUsage()
        }
    }

    BackHandler(enabled = activePage != SettingsPage.ROOT || onBack != null) {
        if (activePage != SettingsPage.ROOT) {
            activePage = SettingsPage.ROOT
        } else {
            onBack?.invoke()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                androidx.compose.ui.graphics.Brush.verticalGradient(
                    colors = listOf(Color(0xFF130828), Color(0xFF0A0616), MusifyBackground, MusifyBackground)
                )
            )
            .statusBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = if (activePage == SettingsPage.ROOT) 16.dp else 6.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (activePage != SettingsPage.ROOT || onBack != null) {
                IconButton(onClick = {
                    if (activePage != SettingsPage.ROOT) activePage = SettingsPage.ROOT
                    else onBack?.invoke()
                }) {
                    Icon(Icons.Rounded.ArrowBack, contentDescription = "Back", tint = Color.White)
                }
            }
            Text(
                text = activePage.title,
                color = Color.White,
                fontSize = if (activePage == SettingsPage.ROOT) 26.sp else 20.sp,
                fontWeight = FontWeight.Black
            )
        }

        Crossfade(targetState = activePage, label = "settingsNav") { page ->
            when (page) {
                SettingsPage.ROOT -> SettingsRootList(vm = vm, onOpenPage = { activePage = it }, onSignOut = onSignOut)
                SettingsPage.SECURITY -> SecurityVaultSettingsPage(vm = vm)
                SettingsPage.ACCOUNT -> AccountSettingsPage(vm = vm)
                SettingsPage.MEDIA_QUALITY -> MediaQualitySettingsPage(vm = vm)
                SettingsPage.PLAYBACK -> PlaybackSettingsPage(vm = vm)
                SettingsPage.DATA_USAGE -> DataUsageSettingsPage(vm = vm)
                SettingsPage.AI_PRIVACY -> AiPrivacySettingsPage(vm = vm)
                SettingsPage.ABOUT -> AboutSettingsPage(vm = vm)
            }
        }
    }
}

@Composable
private fun SettingsRootList(
    vm: MusifyViewModel,
    onOpenPage: (SettingsPage) -> Unit,
    onSignOut: () -> Unit
) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val usage by vm.dataUsage.collectAsStateWithLifecycle()
    var settingsSearch by remember { mutableStateOf("") }
    val searchHits = remember(settingsSearch) { SettingsSearchIndex.search(settingsSearch) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        OutlinedTextField(
            value = settingsSearch,
            onValueChange = { settingsSearch = it },
            placeholder = { Text("Search settings (AutoEQ, Night Mode, Chorus, Backup...)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        if (searchHits.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(MusifySurface)
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                searchHits.take(5).forEach { hit ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MusifySurfaceElevated)
                            .clickable {
                                settingsSearch = ""
                                val target = runCatching { SettingsPage.valueOf(hit.targetPageKey) }.getOrNull()
                                if (target != null) onOpenPage(target)
                            }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(hit.title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Text(hit.description, color = MusifyTextMuted, fontSize = 11.sp)
                        }
                        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = MusifyEmerald)
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            QuickSettingCard(
                icon = Icons.Rounded.DataSaverOn,
                title = "Data Saver mode",
                subtitle = if (settings.dataSaverMode) "On (~1 MB/song)" else "Off",
                active = settings.dataSaverMode,
                modifier = Modifier.weight(1f),
                onClick = { vm.updateSettings(dataSaverMode = !settings.dataSaverMode) }
            )
            QuickSettingCard(
                icon = Icons.Rounded.VisibilityOff,
                title = "Private session",
                subtitle = if (settings.privateSession) "On" else "Off",
                active = settings.privateSession,
                modifier = Modifier.weight(1f),
                onClick = { vm.updateSettings(privateSession = !settings.privateSession) }
            )
        }

        Spacer(Modifier.height(2.dp))

        SettingsTopicRow(
            icon = Icons.Rounded.Lock,
            title = "Privacy & Backup",
            subtitle = buildString {
                append("App Lock & Library Backup")
                                if (settings.vaultPinHash.isNotBlank()) append(" • PIN Locked")
            },
            accentIcon = MusifyEmerald,
            onClick = { onOpenPage(SettingsPage.SECURITY) }
        )
        SettingsTopicRow(
            icon = Icons.Rounded.PersonOutline,
            title = "Profile & Preferences",
            subtitle = "${settings.listenerName} • Photo, DOB, Languages & Artists",
            onClick = { onOpenPage(SettingsPage.ACCOUNT) }
        )
        SettingsTopicRow(
            icon = Icons.Rounded.GraphicEq,
            title = "Media quality",
            subtitle = "${settings.spatialAudioMode.shortBadge} • Wi-Fi: ${settings.wifiQuality.label} • Mobile: ${settings.cellularQuality.label}",
            onClick = { onOpenPage(SettingsPage.MEDIA_QUALITY) }
        )
        SettingsTopicRow(
            icon = Icons.Rounded.PlayCircleOutline,
            title = "Playback & Crossfade",
            subtitle = "Crossfade: ${if (settings.crossfadeSeconds == 0) "Off" else "${settings.crossfadeSeconds}s"} • Normalize • Autoplay",
            onClick = { onOpenPage(SettingsPage.PLAYBACK) }
        )
        SettingsTopicRow(
            icon = Icons.Rounded.DataUsage,
            title = "Internet data consumption",
            subtitle = "Today: ${DataUsageTracker.formatBytes(usage.todayBytes)} • Month: ${DataUsageTracker.formatBytes(usage.monthBytes)}",
            onClick = { onOpenPage(SettingsPage.DATA_USAGE) }
        )
        SettingsTopicRow(
            icon = Icons.Rounded.AutoAwesome,
            title = "Personal AI & privacy",
            subtitle = if (settings.personalAiEnabled) "Personal AI ON • Listening stats active" else "Personal AI OFF",
            onClick = { onOpenPage(SettingsPage.AI_PRIVACY) }
        )
        SettingsTopicRow(
            icon = Icons.Rounded.Info,
            title = "About & updates",
            subtitle = "Version ${BuildConfig.VERSION_NAME} • Check for updates",
            onClick = { onOpenPage(SettingsPage.ABOUT) }
        )

        Spacer(Modifier.height(6.dp))
        OutlinedButton(
            onClick = onSignOut,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Sign Out", color = MusifyMagenta, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun SecurityVaultSettingsPage(vm: MusifyViewModel) {
    val context = LocalContext.current
    val settings by vm.settings.collectAsStateWithLifecycle()
    val vaultReady = remember { vm.isVaultHardwareEncrypted() }
    val hasPin = settings.vaultPinHash.isNotBlank()

    var showPinDialog by remember { mutableStateOf(false) }
    var pinInput by remember { mutableStateOf("") }
    var showBackupDialog by remember { mutableStateOf(false) }
    var backupPassphrase by remember { mutableStateOf("") }
    var showRestorePassDialog by remember { mutableStateOf(false) }
    var pendingRestoreBytes by remember { mutableStateOf<ByteArray?>(null) }
    var restorePassphrase by remember { mutableStateOf("") }

    val restoreFilePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val bytes = runCatching {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            }.getOrNull()
            if (bytes != null && bytes.isNotEmpty()) {
                pendingRestoreBytes = bytes
                showRestorePassDialog = true
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MusifySurface)
                .border(1.dp, MusifyEmerald.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.VerifiedUser, contentDescription = null, tint = MusifyEmerald, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "App Privacy Protection Active",
                    color = MusifyEmerald,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Black
                )
            }
            Text(
                text = "Your playlists, listening history, preferences, and offline downloads are kept private inside app storage.",
                color = MusifyTextMuted,
                fontSize = 12.sp,
                lineHeight = 17.sp
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MusifySurface)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                    Text("Offline Downloads", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Downloaded songs are stored privately inside Musify for instant offline playback.",
                        color = MusifyTextMuted,
                        fontSize = 12.sp
                    )
                }
                Text("ACTIVE", color = MusifyEmerald, fontSize = 11.sp, fontWeight = FontWeight.Black)
            }
            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                    Text("4-Digit App PIN Lock", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (hasPin) "App requires your 4-digit PIN on launch" else "Protect Musify with a startup PIN",
                        color = MusifyTextMuted,
                        fontSize = 12.sp
                    )
                }
                if (hasPin) {
                    TextButton(onClick = { vm.clearVaultPin() }) {
                        Text("Remove", color = MusifyMagenta, fontWeight = FontWeight.Bold)
                    }
                } else {
                    Button(
                        onClick = { showPinDialog = true },
                        colors = ButtonDefaults.buttonColors(containerColor = MusifyEmerald, contentColor = Color.White),
                        shape = RoundedCornerShape(50)
                    ) {
                        Text("Set PIN", fontWeight = FontWeight.Black, fontSize = 12.sp)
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
            Text("Library Backup", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text("Export or restore your playlists, likes, and listening history with a passphrase.", color = MusifyTextMuted, fontSize = 12.sp)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = { showBackupDialog = true },
                    colors = ButtonDefaults.buttonColors(containerColor = MusifyAccent),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Export Backup", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = { restoreFilePicker.launch(arrayOf("*/*")) },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Restore Backup", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
            }
        }
    }

    if (showPinDialog) {
        AlertDialog(
            onDismissRequest = { showPinDialog = false },
            containerColor = MusifySurface,
            title = { Text("Set 4-Digit App PIN", color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = pinInput,
                    onValueChange = { if (it.length <= 4 && it.all { ch -> ch.isDigit() }) pinInput = it },
                    label = { Text("4-digit PIN") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.setVaultPin(pinInput)
                    pinInput = ""
                    showPinDialog = false
                }) {
                    Text("Save PIN", color = MusifyEmerald, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showPinDialog = false }) { Text("Cancel", color = MusifyTextMuted) }
            }
        )
    }

    if (showBackupDialog) {
        AlertDialog(
            onDismissRequest = { showBackupDialog = false },
            containerColor = MusifySurface,
            title = { Text("Set Backup Passphrase", color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = backupPassphrase,
                    onValueChange = { backupPassphrase = it },
                    label = { Text("Backup Passphrase") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.exportEncryptedLibraryBackup(backupPassphrase)
                    backupPassphrase = ""
                    showBackupDialog = false
                }) {
                    Text("Export", color = MusifyEmerald, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showBackupDialog = false }) { Text("Cancel", color = MusifyTextMuted) }
            }
        )
    }

    if (showRestorePassDialog && pendingRestoreBytes != null) {
        var replaceLibrary by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { showRestorePassDialog = false },
            containerColor = MusifySurface,
            title = { Text("Restore Library Backup", color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = restorePassphrase,
                        onValueChange = { restorePassphrase = it },
                        label = { Text("Enter Backup Passphrase") },
                        singleLine = true
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = if (replaceLibrary) "Mode: Replace Library" else "Mode: Merge With Existing",
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (replaceLibrary) "Replaces likes & playlists to match backup exactly" else "Combines backup items while honoring deletions",
                                color = MusifyTextMuted,
                                fontSize = 11.sp
                            )
                        }
                        Switch(checked = replaceLibrary, onCheckedChange = { replaceLibrary = it })
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingRestoreBytes?.let { vm.importEncryptedLibraryBackup(it, restorePassphrase, replaceExisting = replaceLibrary) }
                    restorePassphrase = ""
                    pendingRestoreBytes = null
                    showRestorePassDialog = false
                }) {
                    Text(if (replaceLibrary) "Replace" else "Merge", color = MusifyEmerald, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showRestorePassDialog = false }) { Text("Cancel", color = MusifyTextMuted) }
            }
        )
    }
}

@Composable
private fun QuickSettingCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Tactile3DCard(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        baseColor = if (active) MusifyAccent.copy(alpha = 0.30f) else MusifySurface,
        rimColor = if (active) MusifyEmerald.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.14f),
        elevation = 7.dp,
        onClick = onClick
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = if (active) MusifyEmerald else Color.White,
                modifier = Modifier.size(22.dp)
            )
            Spacer(Modifier.height(8.dp))
            Text(title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Text(subtitle, color = if (active) MusifyEmerald else MusifyTextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun SettingsTopicRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    accentIcon: Color = Color.White,
    onClick: () -> Unit
) {
    Tactile3DCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        baseColor = MusifySurface,
        rimColor = Color.White.copy(alpha = 0.13f),
        elevation = 6.dp,
        pressTiltX = -1.6f,
        pressTiltY = 2.0f,
        onClick = onClick
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(MusifySurfaceElevated),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = title, tint = accentIcon, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(2.dp))
                Text(subtitle, color = MusifyTextMuted, fontSize = 12.sp)
            }
            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = MusifyTextMuted)
        }
    }
}

@Composable
private fun MediaQualitySettingsPage(vm: MusifyViewModel) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val losslessCacheBytes by vm.losslessCacheBytes.collectAsStateWithLifecycle()
    val losslessCacheCount by vm.losslessCacheCount.collectAsStateWithLifecycle()
    val activeAutoEqId by vm.activeAutoEqId.collectAsStateWithLifecycle()
    val activeCrossfeed by vm.activeCrossfeedLevel.collectAsStateWithLifecycle()
    val binauralOn by vm.binauralMonitorsEnabled.collectAsStateWithLifecycle()
    val limiterOn by vm.lookaheadLimiterEnabled.collectAsStateWithLifecycle()
    val diagReport by vm.networkDiagnosticReport.collectAsStateWithLifecycle()
    val diagRunning by vm.isRunningNetworkDiagnostics.collectAsStateWithLifecycle()
    val skipSilenceOn by vm.skipSilenceEnabled.collectAsStateWithLifecycle()
    val crashLogs by vm.localCrashLogs.collectAsStateWithLifecycle()
    val nightModeOn by vm.nightListeningEnabled.collectAsStateWithLifecycle()
    val noiseGateOn by vm.studioNoiseGateEnabled.collectAsStateWithLifecycle()
    val tubeWarmth by vm.studioTubeWarmth.collectAsStateWithLifecycle()
    val chorusMix by vm.studioChorusMix.collectAsStateWithLifecycle()
    var showAutoEqImportDialog by remember { mutableStateOf(false) }
    var customEqName by remember { mutableStateOf("") }
    var customEqText by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        QualitySelectionCard(
            title = "Wi-Fi streaming quality",
            description = "Choose audio quality when connected to Wi-Fi.",
            selected = settings.wifiQuality,
            onSelect = { vm.updateSettings(wifiQuality = it) }
        )

        QualitySelectionCard(
            title = "Cellular streaming quality",
            description = "Choose audio quality when using mobile data.",
            selected = settings.cellularQuality,
            onSelect = { vm.updateSettings(cellularQuality = it) }
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MusifySurface)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("Lossless 24-bit / 44.1 kHz FLAC Cache", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text(
                "Used strictly when Streaming Quality is set to Lossless (background full-track reconstruction + cached FLAC playback). FLAC preserves the reconstructed PCM losslessly; it cannot recreate studio data discarded by lossy YouTube compression. Stored: $losslessCacheCount tracks • ${com.ajayrajesh.musify.data.DataUsageTracker.formatBytes(losslessCacheBytes)}",
                color = MusifyTextMuted,
                fontSize = 11.sp,
                lineHeight = 16.sp
            )
            if (losslessCacheCount > 0) {
                OutlinedButton(onClick = { vm.clearLosslessFlacCache() }) {
                    Text("Clear Lossless FLAC Cache", color = MusifyMagenta, fontWeight = FontWeight.Bold, fontSize = 12.sp)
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
            Text("Musify AI & Spatial Audio", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            SpatialAudioMode.entries.forEach { mode ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { vm.setSpatialAudioMode(mode) }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = settings.spatialAudioMode == mode,
                        onClick = { vm.setSpatialAudioMode(mode) },
                        colors = RadioButtonDefaults.colors(selectedColor = MusifyEmerald)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(mode.label, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(mode.description, color = MusifyTextMuted, fontSize = 12.sp)
                    }
                }
            }
        }





        // Studio DSP Engine v2 Controls (AutoEQ + Bauer bs2b / HRTF Crossfeed + 8ms Lookahead Limiter)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MusifySurface)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Studio DSP Engine v2", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text(
                "8 ms lookahead brickwall limiter, Bauer bs2b / Woodworth HRTF headphone crossfeed, and AutoEQ headphone curves.",
                color = MusifyTextMuted,
                fontSize = 11.sp
            )
            SettingsSwitchRow(
                title = "Skip Silence",
                subtitle = "Automatically trims long dead air between tracks or podcasts",
                checked = skipSilenceOn,
                onCheckedChange = { vm.setSkipSilenceEnabled(it) }
            )
            SettingsSwitchRow(
                title = "8 ms Lookahead Limiter",
                subtitle = "Stereo-linked -1.0 dBFS soft-knee protection against clipping",
                checked = limiterOn,
                onCheckedChange = { vm.setLookaheadLimiterEnabled(it) }
            )
            SettingsSwitchRow(
                title = "Woodworth HRTF Virtual Monitors",
                subtitle = "Adds natural head-shadow ILD + ITD staging on earphones/headphones",
                checked = binauralOn,
                onCheckedChange = { vm.setHeadphoneCrossfeed(activeCrossfeed, it) }
            )
            Text("Headphone Crossfeed (bs2b)", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                CrossfeedLevel.entries.forEach { lvl ->
                    val sel = activeCrossfeed == lvl
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (sel) MusifyEmerald.copy(alpha = 0.25f) else MusifySurfaceElevated)
                            .clickable { vm.setHeadphoneCrossfeed(lvl, binauralOn) }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = lvl.name,
                            color = if (sel) MusifyEmerald else Color.White.copy(alpha = 0.78f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("AutoEQ Headphone Profile", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    text = "+ Paste AutoEQ",
                    color = MusifyEmerald,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable { showAutoEqImportDialog = true }
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                AutoEqProfileCatalog.builtInProfiles.take(8).forEach { prof ->
                    val isOff = prof.id == "musify:flat"
                    val sel = if (isOff) activeAutoEqId == null else activeAutoEqId == prof.id
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (sel) MusifyEmerald.copy(alpha = 0.18f) else MusifySurfaceElevated)
                            .clickable { vm.selectAutoEqProfile(if (isOff) null else prof.id) }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(prof.name, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Text("${prof.brand} • ${prof.formFactor}", color = MusifyTextMuted, fontSize = 11.sp)
                        }
                        if (sel) {
                            Text("ACTIVE", color = MusifyEmerald, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                        }
                    }
                }
            }
        }

        // Antra-inspired TLS / DNS / SNI Stream Network Diagnostics
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MusifySurface)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("Stream Network Diagnostics", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text(
                "Tests DNS resolution and HTTPS/TLS handshakes for YouTube Music & LRCLIB locally (zero telemetry).",
                color = MusifyTextMuted,
                fontSize = 11.sp
            )
            OutlinedButton(
                enabled = !diagRunning,
                onClick = { vm.runStreamNetworkDiagnostics() }
            ) {
                Text(
                    text = if (diagRunning) "Testing routes..." else "Run Connection Test",
                    color = MusifyEmerald,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                )
            }
            diagReport?.let { rep ->
                Text(
                    text = rep.formatPlainText(),
                    color = if (rep.healthy) MusifyEmerald else Color.White.copy(alpha = 0.85f),
                    fontSize = 11.sp,
                    lineHeight = 16.sp
                )
            }
        }

        // Metrolist-inspired On-Device Crash Diagnostics (100% local, zero telemetry)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MusifySurface)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Local Crash Diagnostics (${crashLogs.size})", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                if (crashLogs.isNotEmpty()) {
                    Text(
                        text = "Clear",
                        color = MusifyMagenta,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.clickable { vm.clearLocalCrashLogs() }
                    )
                }
            }
            if (crashLogs.isEmpty()) {
                Text("No local crashes recorded on this device.", color = MusifyTextMuted, fontSize = 11.sp)
            } else {
                crashLogs.take(3).forEach { rep ->
                    Text(
                        text = "• ${rep.summary}",
                        color = Color.White.copy(alpha = 0.86f),
                        fontSize = 11.sp,
                        maxLines = 2
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MusifySurface)
                .padding(16.dp)
        ) {
            SettingsSwitchRow(
                title = "Auto-adjust quality",
                subtitle = "Adjust streaming quality automatically based on network speed",
                checked = settings.autoAdjustQuality,
                onCheckedChange = { vm.updateSettings(autoAdjustQuality = it) }
            )
        }

        // Levyra Night Listening Mode & Spotify Pedalboard Modular Studio FX
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MusifySurface)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Night Mode & Pedalboard Studio FX", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            SettingsSwitchRow(
                title = "Night Listening Mode",
                subtitle = "Warm high-frequency roll-off & gentle bedtime loudness ceiling",
                checked = nightModeOn,
                onCheckedChange = { vm.setNightListeningEnabled(it) }
            )
            SettingsSwitchRow(
                title = "Pedalboard Noise Gate",
                subtitle = "Silences low-level hiss below -52 dBFS smoothly",
                checked = noiseGateOn,
                onCheckedChange = { vm.setStudioNoiseGateEnabled(it) }
            )
            Text("Tube Warmth Soft-Clipper (${(tubeWarmth * 100).toInt()}%)", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Slider(
                value = tubeWarmth,
                onValueChange = { vm.setStudioTubeWarmth(it) },
                valueRange = 0f..1f,
                colors = SliderDefaults.colors(thumbColor = MusifyEmerald, activeTrackColor = MusifyEmerald)
            )
            Text("Stereo Chorus Width (${(chorusMix * 100).toInt()}%)", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Slider(
                value = chorusMix,
                onValueChange = { vm.setStudioChorusMix(it) },
                valueRange = 0f..0.75f,
                colors = SliderDefaults.colors(thumbColor = MusifyAccent, activeTrackColor = MusifyAccent)
            )
        }
        Spacer(Modifier.height(24.dp))
    }

    if (showAutoEqImportDialog) {
        AlertDialog(
            onDismissRequest = { showAutoEqImportDialog = false },
            containerColor = MusifySurface,
            title = { Text("Import Custom AutoEQ", color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Paste any EqualizerAPO / AutoEQ parametric text (Preamp + Filter lines).",
                        color = MusifyTextMuted,
                        fontSize = 12.sp
                    )
                    OutlinedTextField(
                        value = customEqName,
                        onValueChange = { customEqName = it },
                        label = { Text("Headphone Name") },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = customEqText,
                        onValueChange = { customEqText = it },
                        label = { Text("AutoEQ Filter Lines") },
                        maxLines = 6
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (vm.importCustomAutoEqText(customEqName, customEqText)) {
                        customEqName = ""
                        customEqText = ""
                        showAutoEqImportDialog = false
                    }
                }) {
                    Text("Apply Curve", color = MusifyEmerald, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showAutoEqImportDialog = false }) {
                    Text("Cancel", color = MusifyTextMuted)
                }
            }
        )
    }
}

@Composable
private fun QualitySelectionCard(
    title: String,
    description: String,
    selected: AudioQuality,
    onSelect: (AudioQuality) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MusifySurface)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Text(description, color = MusifyTextMuted, fontSize = 12.sp)
        Spacer(Modifier.height(6.dp))
        AudioQuality.entries.forEach { q ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelect(q) }
                    .padding(vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(q.label, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text(q.subtitle, color = MusifyTextMuted, fontSize = 11.sp)
                    Spacer(Modifier.height(4.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.6f)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(Color.White.copy(alpha = 0.08f))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth((q.targetBitrate / 160f).coerceIn(0.1f, 1f))
                                .height(4.dp)
                                .background(if (selected == q) MusifyEmerald else MusifyTextMuted)
                        )
                    }
                }
                RadioButton(
                    selected = selected == q,
                    onClick = { onSelect(q) },
                    colors = RadioButtonDefaults.colors(selectedColor = MusifyEmerald)
                )
            }
        }
    }
}

@Composable
private fun PlaybackSettingsPage(vm: MusifyViewModel) {
    val settings by vm.settings.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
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
                Text("Crossfade transitions", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text(
                    text = if (settings.crossfadeSeconds == 0) "Off" else "${settings.crossfadeSeconds}s",
                    color = MusifyEmerald,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Black
                )
            }
            Text("Overlaps the end of a song with the start of the next: the ending track fades out while the next one fades in.", color = MusifyTextMuted, fontSize = 12.sp)
            Slider(
                value = settings.crossfadeSeconds.toFloat(),
                onValueChange = { vm.updateSettings(crossfadeSeconds = it.toInt()) },
                valueRange = 0f..10f,
                steps = 9,
                colors = SliderDefaults.colors(thumbColor = MusifyEmerald, activeTrackColor = MusifyEmerald)
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MusifySurface)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SettingsSwitchRow(
                title = "Normalize volume",
                subtitle = "Keep consistent loudness across quiet and loud songs",
                checked = settings.normalizeVolume,
                onCheckedChange = { vm.updateSettings(normalizeVolume = it) }
            )
            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
            SettingsSwitchRow(
                title = "Gapless playback",
                subtitle = "Minimize silence between consecutive tracks",
                checked = settings.gaplessPlayback,
                onCheckedChange = { vm.updateSettings(gaplessPlayback = it) }
            )
            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
            SettingsSwitchRow(
                title = "Autoplay similar songs",
                subtitle = "Automatically queue matching tracks continuously",
                checked = settings.autoQueueRecommendations,
                onCheckedChange = { vm.updateSettings(autoQueue = it) }
            )
        }
    }
}

@Composable
private fun DataUsageSettingsPage(vm: MusifyViewModel) {
    val usage by vm.dataUsage.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val totalNetwork = (usage.wifiBytes + usage.cellularBytes).coerceAtLeast(1L)
    val wifiRatio = (usage.wifiBytes.toFloat() / totalNetwork.toFloat()).coerceIn(0f, 1f)
    val resetDate = remember(usage.lastResetEpochMs) {
        SimpleDateFormat("d MMM yyyy, h:mm a", Locale.US).format(Date(usage.lastResetEpochMs))
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MusifySurface)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Exact Internet Consumption", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                TextButton(onClick = { vm.refreshDataUsage() }) {
                    Text("Refresh", color = MusifyEmerald, fontWeight = FontWeight.Bold)
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DataStatTile("Today", DataUsageTracker.formatBytes(usage.todayBytes), MusifyEmerald, Modifier.weight(1f))
                DataStatTile("This Month", DataUsageTracker.formatBytes(usage.monthBytes), MusifyAccent, Modifier.weight(1f))
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DataStatTile("This Session", DataUsageTracker.formatBytes(usage.sessionBytes), Color.White, Modifier.weight(1f))
                DataStatTile("Total Used", DataUsageTracker.formatBytes(usage.totalBytes), MusifyMagenta, Modifier.weight(1f))
            }

            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Wi-Fi: ${DataUsageTracker.formatBytes(usage.wifiBytes)}", color = MusifyEmerald, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text("Mobile Data: ${DataUsageTracker.formatBytes(usage.cellularBytes)}", color = MusifyMagenta, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
            LinearProgressIndicator(
                progress = { wifiRatio },
                color = MusifyEmerald,
                trackColor = MusifyMagenta.copy(alpha = 0.65f),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(50))
            )

            Text(
                text = "Measured directly via Android UID TrafficStats since $resetDate",
                color = MusifyTextMuted,
                fontSize = 11.sp
            )

            OutlinedButton(
                onClick = { vm.resetDataUsage() },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Reset Data Usage Counters", color = MusifyMagenta)
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MusifySurface)
                .padding(16.dp)
        ) {
            SettingsSwitchRow(
                title = "Data Saver mode",
                subtitle = "~1 MB per 3–4 min song & pauses background prefetch",
                checked = settings.dataSaverMode,
                onCheckedChange = { vm.updateSettings(dataSaverMode = it) }
            )
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun DataStatTile(label: String, value: String, valueColor: Color, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(MusifySurfaceElevated)
            .padding(12.dp)
    ) {
        Text(label, color = MusifyTextMuted, fontSize = 11.sp)
        Spacer(Modifier.height(4.dp))
        Text(value, color = valueColor, fontSize = 19.sp, fontWeight = FontWeight.Black)
    }
}

@Composable
private fun AiPrivacySettingsPage(vm: MusifyViewModel) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val aiSlopFilterOn by vm.aiSlopFilterEnabled.collectAsStateWithLifecycle()
    val excludedArtists by vm.excludedArtists.collectAsStateWithLifecycle()
    var blockArtistInput by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MusifySurface)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SettingsSwitchRow(
                title = "Personal AI Recommendations",
                subtitle = "Analyze type, genre, emotion & directors for live AI mixes",
                checked = settings.personalAiEnabled,
                onCheckedChange = { vm.updateSettings(personalAiEnabled = it) }
            )
            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
            SettingsSwitchRow(
                title = "Private session",
                subtitle = "Pause recording songs into Listening Stats and AI history",
                checked = settings.privateSession,
                onCheckedChange = { vm.updateSettings(privateSession = it) }
            )
            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
            SettingsSwitchRow(
                title = "AI-Slop Content Filter",
                subtitle = "Screen out synthetic AI covers & generic generated tracks in Autoplay",
                checked = aiSlopFilterOn,
                onCheckedChange = { vm.setAiSlopFilterEnabled(it) }
            )
            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
            Text("Excluded Artists (${excludedArtists.size})", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = blockArtistInput,
                    onValueChange = { blockArtistInput = it },
                    placeholder = { Text("Artist name to hide...") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = {
                        if (blockArtistInput.isNotBlank()) {
                            vm.excludeArtist(blockArtistInput)
                            blockArtistInput = ""
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MusifyAccent)
                ) {
                    Text("Block", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
            excludedArtists.take(8).forEach { artist ->
                Row(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(MusifySurfaceElevated).padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(artist, color = Color.White, fontSize = 12.sp)
                    Text(
                        "Unblock",
                        color = MusifyEmerald,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.clickable { vm.unexcludeArtist(artist) }
                    )
                }
            }
            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
            OutlinedButton(
                onClick = { vm.resetPersonalAiData() },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Reset Listening Stats & AI History", color = MusifyMagenta)
            }
            OutlinedButton(
                onClick = { vm.deleteActiveAccount() },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Delete Account & Local Profile", color = MusifyMagenta, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun AccountSettingsPage(vm: MusifyViewModel) {
    val user by vm.currentUser.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    var listenerName by remember(user?.displayName) { mutableStateOf(user?.displayName ?: settings.listenerName) }
    var dob by remember(user?.dob) { mutableStateOf(user?.dob.orEmpty()) }
    var avatarUri by remember(user?.avatarUri) { mutableStateOf(user?.avatarUri.orEmpty()) }
    var languagesCsv by remember(user?.languages) { mutableStateOf(user?.languages?.joinToString(", ").orEmpty()) }
    var artistsCsv by remember(user?.favoriteArtists) { mutableStateOf(user?.favoriteArtists?.joinToString(", ").orEmpty()) }

    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            avatarUri = uri.toString()
            vm.updateUserProfile(avatarUri = avatarUri)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MusifySurface)
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(84.dp)
                    .clip(CircleShape)
                    .background(MusifySurfaceElevated)
                    .border(2.dp, MusifyVioletGlow, CircleShape)
                    .clickable { photoPicker.launch("image/*") },
                contentAlignment = Alignment.Center
            ) {
                if (avatarUri.isNotBlank()) {
                    AsyncImage(
                        model = avatarUri,
                        contentDescription = "Profile photo",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(Icons.Rounded.Person, contentDescription = null, tint = Color.White, modifier = Modifier.size(38.dp))
                }
            }
            Text(
                text = "Tap photo to change • @${user?.username ?: "listener"}",
                color = MusifyVioletGlow,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )

            OutlinedTextField(
                value = listenerName,
                onValueChange = { listenerName = it },
                label = { Text("Display Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = dob,
                onValueChange = { dob = it },
                label = { Text("Date of Birth (DD/MM/YYYY)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = languagesCsv,
                onValueChange = { languagesCsv = it },
                label = { Text("Languages (comma separated)") },
                placeholder = { Text("Malayalam, Tamil, Hindi, English") },
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = artistsCsv,
                onValueChange = { artistsCsv = it },
                label = { Text("Favorite Artists (comma separated)") },
                placeholder = { Text("Anirudh Ravichander, Sushin Shyam, Arijit Singh") },
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = {
                    val langs = languagesCsv.split(",").map { it.trim() }.filter { it.isNotBlank() }
                    val arts = artistsCsv.split(",").map { it.trim() }.filter { it.isNotBlank() }
                    vm.updateUserProfile(
                        displayName = listenerName,
                        dob = dob,
                        avatarUri = avatarUri,
                        languages = langs,
                        favoriteArtists = arts
                    )
                },
                colors = ButtonDefaults.buttonColors(containerColor = MusifyAccent),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Save Profile", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun AboutSettingsPage(vm: MusifyViewModel) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MusifySurface)
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Image(
                painter = painterResource(id = R.drawable.ic_musify_brand_logo),
                contentDescription = "Musify Logo",
                modifier = Modifier
                    .size(76.dp)
                    .clip(RoundedCornerShape(18.dp))
            )
            Text("Musify", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Black)
            Text("By Ajay Rajesh", color = MusifyMagenta, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text("Version ${BuildConfig.VERSION_NAME} • Studio Edition", color = MusifyEmerald, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Text(
                "Official open-source release on GitHub (PbAjay/Musify).",
                color = MusifyTextMuted,
                fontSize = 11.sp
            )
            Spacer(Modifier.height(6.dp))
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

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = MusifyTextMuted, fontSize = 12.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = MusifyEmerald)
        )
    }
}
