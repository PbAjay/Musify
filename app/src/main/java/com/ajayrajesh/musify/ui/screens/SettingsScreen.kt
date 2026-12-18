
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import androidx.compose.ui.layout.ContentScale
import com.ajayrajesh.musify.BuildConfig
import com.ajayrajesh.musify.R
import com.ajayrajesh.musify.audio.MusifyAudioEnhancer
import com.ajayrajesh.musify.data.DataUsageTracker
import com.ajayrajesh.musify.audio.reconstruction.ReconstructionQualityLevel
import com.ajayrajesh.musify.model.AudioQuality
import com.ajayrajesh.musify.model.EnhancerLevel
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
    val settings by vm.settings.collectAsState()
    val usage by vm.dataUsage.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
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
    val settings by vm.settings.collectAsState()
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
    val settings by vm.settings.collectAsState()
    val playerState by vm.playerState.collectAsState()
    val outputDevice by MusifyAudioEnhancer.activeOutputLabel.collectAsState()
    val diag by com.ajayrajesh.musify.audio.core.MusifyNeuralCore.diagnostics.collectAsState()
    val losslessCacheBytes by vm.losslessCacheBytes.collectAsState()
    val losslessCacheCount by vm.losslessCacheCount.collectAsState()
    val installedModel by vm.installedModelInfo.collectAsState()
    val verifiedRemote by vm.verifiedRemoteServer.collectAsState()
    val flacServer by vm.flacServerStatus.collectAsState()
    var remoteUrlInput by remember(settings.remoteNeuralServerUrl) { mutableStateOf(settings.remoteNeuralServerUrl) }
    var remoteTokenInput by remember(settings.remoteNeuralApiToken) { mutableStateOf(settings.remoteNeuralApiToken) }
    val modelFilePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) vm.importNeuralModelFromUri(uri)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MusifySurface)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val credits = playerState.currentCredits
            val srcRateKhz = if (diag.sourceSampleRateHz == 44_100) "44.1" else "${diag.sourceSampleRateHz / 1000}"
            val outRateKhz = if (diag.outputSampleRateHz == 44_100) "44.1" else "${diag.outputSampleRateHz / 1000}"

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("SOURCE QUALITY", color = MusifyTextMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Text(
                    text = if (credits != null) "${diag.sourceCodec} • ${diag.sourceBitrateKbps} kbps • $srcRateKhz kHz" else "Waiting for track...",
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = diag.sourceFormatNote,
                    color = MusifyTextMuted,
                    fontSize = 10.sp
                )
            }

            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("MUSIFY PROCESSING", color = MusifyTextMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Text(
                    text = diag.engineStatus.label,
                    color = if (diag.neuralChunksBlended > 0L) MusifyEmerald else Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "${diag.processingFormat} • ${diag.hardwareProfileLabel}",
                    color = MusifyTextMuted,
                    fontSize = 11.sp
                )
            }

            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("OUTPUT QUALITY", color = MusifyEmerald, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Text(
                    text = if (diag.flacContainerActive) "24-bit / 44.1 kHz FLAC (Cached)" else "${diag.outputBitDepthLabel} / $outRateKhz kHz",
                    color = Color.White,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Text(
                    text = "Requested: ${diag.requestedOutputFormat}",
                    color = MusifyTextMuted,
                    fontSize = 10.sp
                )
                Text(
                    text = "Negotiated: ${diag.outputEncodingLabel} • $outputDevice",
                    color = MusifyTextMuted,
                    fontSize = 11.sp
                )
                Text(
                    text = "Confirmed AudioTrack: ${diag.confirmedOutputFormat}",
                    color = if (diag.hasConfirmedAudioTrack) MusifyEmerald else MusifyTextMuted,
                    fontSize = 11.sp,
                    fontWeight = if (diag.hasConfirmedAudioTrack) FontWeight.SemiBold else FontWeight.Normal
                )
                if (diag.flacStatusLabel.isNotBlank()) {
                    Text(
                        text = diag.flacStatusLabel,
                        color = if (diag.flacContainerActive) MusifyEmerald else MusifyAccent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                if (diag.isBluetoothReencoded) {
                    Text(
                        text = "Bluetooth wireless link may re-encode PCM (SBC/AAC/LDAC).",
                        color = MusifyTextMuted,
                        fontSize = 10.sp
                    )
                }
                if (diag.usbMixerNote.isNotBlank()) {
                    Text(
                        text = diag.usbMixerNote,
                        color = MusifyEmerald,
                        fontSize = 10.sp
                    )
                }
            }
        }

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


        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MusifySurface)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("Full-Track AI Reconstruction & FLAC Export", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text(
                "Controls offline reconstruction intensity, model policy, and verified 24-bit / 44.1 kHz FLAC export. Original files are never overwritten.",
                color = MusifyTextMuted,
                fontSize = 12.sp
            )
            ReconstructionQualityLevel.entries.forEach { lvl ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { vm.updateSettings(reconstructionQuality = lvl) }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = settings.reconstructionQuality == lvl,
                        onClick = { vm.updateSettings(reconstructionQuality = lvl) },
                        colors = RadioButtonDefaults.colors(selectedColor = MusifyEmerald)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(lvl.label, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(lvl.subtitle, color = MusifyTextMuted, fontSize = 11.sp)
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
            Text("Neural Restoration Model & Server", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text(
                text = when {
                    installedModel != null -> "On-Device LiteRT [${installedModel!!.verificationStage.label}]: ${installedModel!!.modelName} (${installedModel!!.chunkFrames}f • SHA-256 ${installedModel!!.sha256.take(12)}…)"
                    verifiedRemote != null -> "Remote Neural Server Verified: ${verifiedRemote!!.modelName} v${verifiedRemote!!.modelVersion} (${verifiedRemote!!.supportedSampleRates.joinToString("/")} Hz)"
                    else -> "No trained neural model loaded — running honest Adaptive DSP fallback. Import a verified stereo FLOAT32 .tflite model or connect a self-hosted restoration server."
                },
                color = if (installedModel != null || verifiedRemote != null) MusifyEmerald else MusifyTextMuted,
                fontSize = 12.sp,
                lineHeight = 17.sp
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = { modelFilePicker.launch(arrayOf("*/*")) },
                    colors = ButtonDefaults.buttonColors(containerColor = MusifyAccent),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (installedModel != null) "Replace .tflite" else "Import .tflite Model", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                if (installedModel != null) {
                    OutlinedButton(
                        onClick = { vm.removeImportedNeuralModel() },
                        modifier = Modifier.weight(0.7f)
                    ) {
                        Text("Remove", color = MusifyMagenta, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
            }
            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
            OutlinedTextField(
                value = remoteUrlInput,
                onValueChange = { remoteUrlInput = it },
                label = { Text("Optional Remote Neural Server (https://…)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = remoteTokenInput,
                onValueChange = { remoteTokenInput = it },
                label = { Text("Server API Bearer Token (optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = { vm.saveAndVerifyRemoteNeuralServer(remoteUrlInput, remoteTokenInput) },
                    colors = ButtonDefaults.buttonColors(containerColor = MusifyEmerald),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Verify & Save Server", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                if (settings.remoteNeuralServerUrl.isNotBlank()) {
                    OutlinedButton(
                        onClick = {
                            remoteUrlInput = ""
                            remoteTokenInput = ""
                            vm.saveAndVerifyRemoteNeuralServer("", "")
                        },
                        modifier = Modifier.weight(0.6f)
                    ) {
                        Text("Clear", color = MusifyTextMuted, fontWeight = FontWeight.Bold, fontSize = 12.sp)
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
            var flacUrlInput by remember { mutableStateOf("") }
            var flacUserInput by remember { mutableStateOf("") }
            var flacPassInput by remember { mutableStateOf("") }
            Text("Genuine FLAC Server (Navidrome / Subsonic)", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text(
                text = if (flacServer.configured) {
                    flacServer.summary + ". In Lossless, tracks found on this server as real FLAC files stream untouched; the format shown comes from the server."
                } else {
                    "Optional. Connect your own server to stream real FLAC files in Lossless. Tracks not found there use the normal Lossless pipeline. Use an https:// address."
                },
                color = if (flacServer.configured) MusifyEmerald else MusifyTextMuted,
                fontSize = 12.sp,
                lineHeight = 17.sp
            )
            OutlinedTextField(
                value = flacUrlInput,
                onValueChange = { flacUrlInput = it },
                label = { Text("Server URL (https://…)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = flacUserInput,
                onValueChange = { flacUserInput = it },
                label = { Text("Username") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = flacPassInput,
                onValueChange = { flacPassInput = it },
                label = { Text("Password (not stored)") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth()
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = {
                        vm.saveFlacServer(flacUrlInput, flacUserInput, flacPassInput)
                        flacPassInput = ""
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MusifyEmerald),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Verify & Save", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                if (flacServer.configured) {
                    OutlinedButton(
                        onClick = { vm.clearFlacServer() },
                        modifier = Modifier.weight(0.6f)
                    ) {
                        Text("Remove", color = MusifyMagenta, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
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
        Spacer(Modifier.height(24.dp))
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
    val settings by vm.settings.collectAsState()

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
            Text("Smoothly fades out the ending track and fades into the next song.", color = MusifyTextMuted, fontSize = 12.sp)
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
    val usage by vm.dataUsage.collectAsState()
    val settings by vm.settings.collectAsState()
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
    val settings by vm.settings.collectAsState()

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
    val user by vm.currentUser.collectAsState()
    val settings by vm.settings.collectAsState()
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
