package com.ajayrajesh.musify.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ajayrajesh.musify.data.DataUsageTracker
import com.ajayrajesh.musify.model.AudioQuality
import com.ajayrajesh.musify.model.Song
import com.ajayrajesh.musify.audio.reconstruction.ReconstructionStatus
import com.ajayrajesh.musify.audio.reconstruction.ReconstructionQualityLevel
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material.icons.rounded.AutoFixHigh
import com.ajayrajesh.musify.ui.theme.MusifyAccent
import com.ajayrajesh.musify.ui.theme.MusifyEmerald
import com.ajayrajesh.musify.ui.theme.MusifyMagenta
import com.ajayrajesh.musify.ui.theme.MusifySurface
import com.ajayrajesh.musify.ui.theme.MusifySurfaceElevated
import com.ajayrajesh.musify.ui.theme.MusifyTextMuted
import com.ajayrajesh.musify.viewmodel.MusifyViewModel
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SongThreeDotSheets(
    song: Song?,
    vm: MusifyViewModel,
    onDismiss: () -> Unit
) {
    val likedSongs by vm.likedSongs.collectAsStateWithLifecycle()
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val downloadedTracks by vm.downloadedTracks.collectAsStateWithLifecycle()
    val downloadingSongId by vm.downloadingSongId.collectAsStateWithLifecycle()
    val reconstructionState by vm.reconstructionState.collectAsStateWithLifecycle()
    var reconPickerSong by remember { mutableStateOf<Song?>(null) }
    var reconTargetSong by remember { mutableStateOf<Song?>(null) }

    var qualityPickerSong by remember { mutableStateOf<Song?>(null) }
    var playlistPickerSong by remember { mutableStateOf<Song?>(null) }

    if (song != null) {
        val isLiked = likedSongs.any { it.id == song.id }
        val existingDownload = downloadedTracks.firstOrNull { it.song.id == song.id }
        val isDownloadingThis = downloadingSongId == song.id

        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MusifySurface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 18.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(bottom = 10.dp)
                ) {
                    AsyncImage(
                        model = song.thumbnailUrl,
                        contentDescription = song.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(50.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(MusifySurfaceElevated)
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = song.title,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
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
                }

                HorizontalDivider(color = Color.White.copy(alpha = 0.1f))
                Spacer(Modifier.height(4.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(enabled = !isDownloadingThis) {
                            qualityPickerSong = song
                            onDismiss()
                        }
                        .padding(vertical = 11.dp, horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (isDownloadingThis) {
                        CircularProgressIndicator(
                            color = MusifyEmerald,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(22.dp)
                        )
                    } else {
                        Icon(
                            imageVector = if (existingDownload != null) Icons.Rounded.CheckCircle else Icons.Rounded.Download,
                            contentDescription = "Download",
                            tint = if (existingDownload != null) MusifyEmerald else Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = when {
                                isDownloadingThis -> "Downloading audio..."
                                existingDownload != null -> "Downloaded (${existingDownload.qualityLabel})"
                                else -> "Download audio"
                            },
                            color = if (existingDownload != null || isDownloadingThis) MusifyEmerald else Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (existingDownload != null) {
                                "${existingDownload.audioCodec} • ${DataUsageTracker.formatBytes(existingDownload.fileSizeBytes)} • Tap to change quality"
                            } else {
                                "Choose quality: Low, Medium, High, Very High or Lossless"
                            },
                            color = MusifyTextMuted,
                            fontSize = 11.sp
                        )
                    }
                }


                if (existingDownload != null || song.localUri.isNotBlank()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                reconTargetSong = song
                                onDismiss()
                                vm.startTrackReconstruction(song, ReconstructionQualityLevel.BEST_AVAILABLE_LOSSLESS)
                            }
                            .padding(vertical = 11.dp, horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoFixHigh,
                            contentDescription = "Reconstruct 24-bit FLAC",
                            tint = MusifyAccent,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Reconstruct to 24-bit / 44.1 kHz FLAC",
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Lossless mode • Non-destructive verified 24-bit FLAC export",
                                color = MusifyTextMuted,
                                fontSize = 11.sp
                            )
                        }
                    }
                }

                if (existingDownload != null && !isDownloadingThis) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                vm.deleteDownloadedTrack(song.id)
                                onDismiss()
                            }
                            .padding(vertical = 11.dp, horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Delete,
                            contentDescription = "Remove download",
                            tint = MusifyMagenta,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(14.dp))
                        Text(
                            text = "Remove downloaded file",
                            color = MusifyMagenta,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            vm.toggleLike(song)
                            onDismiss()
                        }
                        .padding(vertical = 11.dp, horizontal = 6.dp),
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
                        text = if (isLiked) "Remove from Liked Songs" else "Like song",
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
                            playlistPickerSong = song
                            onDismiss()
                        }
                        .padding(vertical = 11.dp, horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlaylistAdd,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(Modifier.width(14.dp))
                    Text(
                        text = "Add to playlist",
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
                            vm.addSongToQueue(song, playNext = true)
                            onDismiss()
                        }
                        .padding(vertical = 11.dp, horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlaylistPlay,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(Modifier.width(14.dp))
                    Text(
                        text = "Play next",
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
                            vm.addSongToQueue(song, playNext = false)
                            onDismiss()
                        }
                        .padding(vertical = 11.dp, horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.QueueMusic,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(Modifier.width(14.dp))
                    Text(
                        text = "Add to queue",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Spacer(Modifier.height(12.dp))
            }
        }
    }

    val targetForQuality = qualityPickerSong
    if (targetForQuality != null) {
        DownloadQualityPickerSheet(
            song = targetForQuality,
            vm = vm,
            onDismiss = { qualityPickerSong = null }
        )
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

    if (reconPickerSong != null) {
        val target = reconPickerSong!!
        AlertDialog(
            onDismissRequest = { reconPickerSong = null },
            containerColor = MusifySurface,
            title = { Text("AI Audio Reconstruction", color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "Select reconstruction policy for '${target.title}'. Exports a separate verified 24-bit / 44.1 kHz FLAC file without touching your original track.",
                        color = MusifyTextMuted,
                        fontSize = 12.sp
                    )
                    ReconstructionQualityLevel.entries.forEach { lvl ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(MusifySurfaceElevated)
                                .clickable {
                                    reconTargetSong = target
                                    reconPickerSong = null
                                    vm.startTrackReconstruction(target, lvl)
                                }
                                .padding(12.dp)
                        ) {
                            Text(lvl.label, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            Text(lvl.subtitle, color = MusifyTextMuted, fontSize = 11.sp)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { reconPickerSong = null }) {
                    Text("Cancel", color = MusifyTextMuted)
                }
            }
        )
    }

    if (reconstructionState.status != ReconstructionStatus.IDLE) {
        val st = reconstructionState
        AlertDialog(
            onDismissRequest = { if (st.status != ReconstructionStatus.RUNNING) vm.dismissReconstructionReport() },
            containerColor = MusifySurface,
            title = {
                Text(
                    text = when (st.status) {
                        ReconstructionStatus.RUNNING -> "Reconstructing Audio..."
                        ReconstructionStatus.COMPLETED -> "24-bit / 44.1 kHz FLAC Ready"
                        ReconstructionStatus.FAILED -> "Reconstruction Failed"
                        else -> "Reconstruction Cancelled"
                    },
                    color = Color.White,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(st.songTitle, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text("${st.level.label} • ${st.stageLabel}", color = MusifyTextMuted, fontSize = 12.sp)
                    if (st.status == ReconstructionStatus.RUNNING) {
                        LinearProgressIndicator(
                            progress = { st.progress },
                            color = MusifyEmerald,
                            trackColor = Color.White.copy(alpha = 0.14f),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text("${(st.progress * 100).toInt()}%", color = MusifyEmerald, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    st.degradationReport?.let { deg ->
                        Text("Source Analysis: ${deg.summary}", color = MusifyTextMuted, fontSize = 11.sp)
                    }
                    st.validationReport?.let { valRep ->
                        Text("Engine Used: ${valRep.honestBackendUsed}", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Signal Quality: Loudness Δ ${String.format(Locale.US, "%+.1f", valRep.loudnessDeltaDb)} dB • HF Δ ${String.format(Locale.US, "%+.1f", valRep.highFreqDeltaDb)} dB • Clips: ${valRep.clippingSamplesDetected}",
                            color = MusifyTextMuted,
                            fontSize = 11.sp
                        )
                        valRep.finalRenderedValidation?.let { fr ->
                            Text(
                                "Final 24-bit PCM: ${String.format(Locale.US, "%.1f", fr.finalDurationSec)}s • Loud Δ ${String.format(Locale.US, "%+.1f", fr.finalLoudnessDeltaDb)} dB • Peak ${String.format(Locale.US, "%.3f", fr.finalPeak)} • Clips ${fr.finalClippedSamples} • ${if (fr.passed) "PASSED" else "WARNING"}",
                                color = if (fr.passed) MusifyEmerald else MusifyMagenta,
                                fontSize = 11.sp
                            )
                        }
                        if (valRep.warnings.isNotEmpty()) {
                            Text("Warnings: ${valRep.warnings.joinToString("; ")}", color = MusifyMagenta, fontSize = 11.sp)
                        }
                    }
                    st.flacVerification?.let { fv ->
                        Text(
                            "FLAC Check: ${fv.bitsPerSample}-bit / ${fv.sampleRateHz} Hz • ${fv.decodedFrames} frames • Bit-Exact MD5: ${if (fv.bitExactMatch) "VERIFIED" else "FAILED"}",
                            color = if (fv.bitExactMatch) MusifyEmerald else MusifyMagenta,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    st.errorMessage?.let { err ->
                        Text(err, color = MusifyMagenta, fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                when (st.status) {
                    ReconstructionStatus.RUNNING -> TextButton(onClick = { vm.cancelTrackReconstruction() }) {
                        Text("Cancel", color = MusifyMagenta, fontWeight = FontWeight.Bold)
                    }
                    ReconstructionStatus.COMPLETED -> TextButton(onClick = {
                        val s = reconTargetSong
                        if (s != null && st.outputFlacPath.isNotBlank()) {
                            vm.playReconstructedFlac(s, st.outputFlacPath)
                        }
                        vm.dismissReconstructionReport()
                    }) {
                        Text("Play Reconstructed FLAC", color = MusifyEmerald, fontWeight = FontWeight.Bold)
                    }
                    else -> TextButton(onClick = { vm.dismissReconstructionReport() }) {
                        Text("Close", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
            },
            dismissButton = {
                if (st.status == ReconstructionStatus.COMPLETED) {
                    TextButton(onClick = { vm.dismissReconstructionReport() }) {
                        Text("Done", color = MusifyTextMuted)
                    }
                }
            }
        )
    }

}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadQualityPickerSheet(
    song: Song,
    vm: MusifyViewModel,
    onDismiss: () -> Unit
) {
    val activeQuality = remember { vm.getActiveStreamQuality() }
    val durationMin = (song.durationSec.takeIf { it > 0L } ?: 210L) / 60f

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MusifySurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Download, contentDescription = null, tint = MusifyEmerald, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Select Download Quality",
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Black
                )
            }
            Text(
                text = "${song.title} • Offline download (for 24-bit/44.1 kHz FLAC export, use 'Reconstruct to FLAC' after downloading)",
                color = MusifyTextMuted,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(Modifier.height(4.dp))

            AudioQuality.entries.forEach { q ->
                val estMb = (durationMin * q.approxMbPerMinute).coerceAtLeast(0.3f)
                val estLabel = String.format(Locale.US, "~%.1f MB", estMb)
                val isCurrentDefault = (q == activeQuality)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (isCurrentDefault) MusifyAccent.copy(alpha = 0.24f) else MusifySurfaceElevated)
                        .clickable {
                            vm.requestSongDownload(song, q)
                            onDismiss()
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = q.label,
                                color = if (isCurrentDefault) MusifyEmerald else Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                            if (isCurrentDefault) {
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "ACTIVE",
                                    color = Color.Black,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Black,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(MusifyEmerald)
                                        .padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = q.subtitle,
                            color = MusifyTextMuted,
                            fontSize = 11.sp
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color.White.copy(alpha = 0.10f))
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = estLabel,
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
        }
    }
}
