package com.ajayrajesh.musify.insights

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ajayrajesh.musify.model.ListeningRecord
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ListeningReceiptTheme(val label: String) {
    AURORA("Aurora"),
    NOIR("Noir"),
    PAPER("Paper")
}

data class ListeningReceiptItem(
    val rank: Int,
    val title: String,
    val artist: String,
    val plays: Int,
    val minutes: Long
)

data class ListeningReceiptModel(
    val listenerName: String,
    val dateLabel: String,
    val items: List<ListeningReceiptItem>,
    val totalPlays: Int,
    val totalMinutes: Long
)

object ListeningReceiptBuilder {
    fun build(history: List<ListeningRecord>, listenerName: String, maxItems: Int = 8): ListeningReceiptModel {
        val dateStr = SimpleDateFormat("EEE, MMM d, yyyy", Locale.US).format(Date())
        val byId = LinkedHashMap<String, MutableList<ListeningRecord>>()
        for (rec in history) {
            byId.getOrPut(rec.song.id) { ArrayList() }.add(rec)
        }
        val items = byId.values
            .sortedByDescending { it.size }
            .take(maxItems.coerceIn(1, 15))
            .mapIndexed { idx, list ->
                val first = list.first().song
                val mins = (list.sumOf { it.listenedMs.coerceAtLeast(0L) } / 60_000L).coerceAtLeast(1L)
                ListeningReceiptItem(idx + 1, first.title, first.artist, list.size, mins)
            }
        val totalMins = history.sumOf { it.listenedMs.coerceAtLeast(0L) } / 60_000L
        return ListeningReceiptModel(
            listenerName = listenerName.ifBlank { "Musify Listener" },
            dateLabel = dateStr,
            items = items,
            totalPlays = history.size,
            totalMinutes = totalMins
        )
    }
}

/**
 * Receiptify-style Listening Receipt Overlay (inspired by Levyra's `ListeningReceiptCard`).
 */
@Composable
fun ListeningReceiptOverlay(
    history: List<ListeningRecord>,
    listenerName: String,
    onDismiss: () -> Unit
) {
    var theme by remember { mutableStateOf(ListeningReceiptTheme.AURORA) }
    val model = remember(history, listenerName) { ListeningReceiptBuilder.build(history, listenerName) }

    val bgBrush = when (theme) {
        ListeningReceiptTheme.AURORA -> Brush.verticalGradient(listOf(Color(0xFF1D1038), Color(0xFF0E1D2C)))
        ListeningReceiptTheme.NOIR -> Brush.verticalGradient(listOf(Color(0xFF121216), Color(0xFF09090C)))
        ListeningReceiptTheme.PAPER -> Brush.verticalGradient(listOf(Color(0xFFF6F2E8), Color(0xFFECE5D5)))
    }
    val fgPrimary = if (theme == ListeningReceiptTheme.PAPER) Color(0xFF191919) else Color.White
    val fgMuted = if (theme == ListeningReceiptTheme.PAPER) Color(0xFF55524B) else Color.White.copy(alpha = 0.68f)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.80f))
            .clickable { onDismiss() }
            .padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(bgBrush)
                .border(1.dp, fgPrimary.copy(alpha = 0.16f), RoundedCornerShape(20.dp))
                .clickable(enabled = false) { }
                .verticalScroll(rememberScrollState())
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ListeningReceiptTheme.entries.forEach { t ->
                        val sel = theme == t
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (sel) fgPrimary.copy(alpha = 0.18f) else Color.Transparent)
                                .border(1.dp, fgPrimary.copy(alpha = if (sel) 0.55f else 0.18f), RoundedCornerShape(50))
                                .clickable { theme = t }
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(t.label, color = fgPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                Text(
                    text = "Close",
                    color = fgMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable { onDismiss() }
                )
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("MUSIFY RECEIPT", color = fgPrimary, fontFamily = FontFamily.Monospace, fontSize = 18.sp, fontWeight = FontWeight.Black)
                Text("ORDER FOR ${model.listenerName.uppercase()}", color = fgMuted, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                Text(model.dateLabel.uppercase(), color = fgMuted, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
            }

            HorizontalDivider(color = fgPrimary.copy(alpha = 0.20f))

            if (model.items.isEmpty()) {
                Text(
                    "Play a few tracks to print your Musify Listening Receipt.",
                    color = fgMuted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp
                )
            } else {
                model.items.forEach { item ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "%02d".format(item.rank),
                            color = fgMuted,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            modifier = Modifier.width(26.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(item.title, color = fgPrimary, fontFamily = FontFamily.Monospace, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(item.artist, color = fgMuted, fontFamily = FontFamily.Monospace, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Spacer(Modifier.width(8.dp))
                        Text("${item.plays}x", color = fgPrimary, fontFamily = FontFamily.Monospace, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            HorizontalDivider(color = fgPrimary.copy(alpha = 0.20f))

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("TOTAL STREAMS", color = fgMuted, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                Text("${model.totalPlays}", color = fgPrimary, fontFamily = FontFamily.Monospace, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("TOTAL RUNTIME", color = fgMuted, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                Text("${model.totalMinutes} MIN", color = fgPrimary, fontFamily = FontFamily.Monospace, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = "THANK YOU FOR LISTENING • MUSIFY v1.7",
                color = fgMuted,
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp,
                modifier = Modifier.align(Alignment.CenterHorizontally)
            )
        }
    }
}
