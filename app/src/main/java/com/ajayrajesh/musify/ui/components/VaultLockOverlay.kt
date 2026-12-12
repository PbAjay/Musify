package com.ajayrajesh.musify.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Backspace
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ajayrajesh.musify.ui.theme.MusifyAccent
import com.ajayrajesh.musify.ui.theme.MusifyBackground
import com.ajayrajesh.musify.ui.theme.MusifyEmerald
import com.ajayrajesh.musify.ui.theme.MusifyMagenta
import com.ajayrajesh.musify.ui.theme.MusifySurfaceElevated
import com.ajayrajesh.musify.ui.theme.MusifyTextMuted

@Composable
fun VaultLockOverlay(
    onVerifyPin: (String) -> Boolean,
    onUnlocked: () -> Unit
) {
    var entered by remember { mutableStateOf("") }
    var wrongAttempt by remember { mutableStateOf(false) }

    fun pushDigit(d: String) {
        if (entered.length >= 4) return
        wrongAttempt = false
        val next = entered + d
        entered = next
        if (next.length == 4) {
            if (onVerifyPin(next)) {
                onUnlocked()
            } else {
                wrongAttempt = true
                entered = ""
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF170B2B), MusifyBackground, Color(0xFF07060C))
                )
            )
            .statusBarsPadding()
            .padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(MusifyAccent.copy(alpha = 0.22f))
                .border(1.5.dp, MusifyAccent.copy(alpha = 0.65f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.Lock, contentDescription = "Vault Locked", tint = MusifyEmerald, modifier = Modifier.size(30.dp))
        }
        Spacer(Modifier.height(16.dp))
        Text("Musify Encrypted Vault", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Black)
        Spacer(Modifier.height(4.dp))
        Text(
            text = if (wrongAttempt) "Incorrect PIN • Try again" else "Enter your 4-digit Vault PIN",
            color = if (wrongAttempt) MusifyMagenta else MusifyTextMuted,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold
        )

        Spacer(Modifier.height(26.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            repeat(4) { idx ->
                val filled = idx < entered.length
                Box(
                    modifier = Modifier
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(if (filled) MusifyEmerald else Color.Transparent)
                        .border(2.dp, if (filled) MusifyEmerald else Color.White.copy(alpha = 0.35f), CircleShape)
                )
            }
        }

        Spacer(Modifier.height(34.dp))

        val rows = listOf(
            listOf("1", "2", "3"),
            listOf("4", "5", "6"),
            listOf("7", "8", "9"),
            listOf("", "0", "DEL")
        )
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            rows.forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    row.forEach { key ->
                        if (key.isEmpty()) {
                            Spacer(Modifier.size(72.dp))
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(72.dp)
                                    .clip(CircleShape)
                                    .background(MusifySurfaceElevated)
                                    .clickable {
                                        if (key == "DEL") {
                                            if (entered.isNotEmpty()) entered = entered.dropLast(1)
                                        } else {
                                            pushDigit(key)
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                if (key == "DEL") {
                                    Icon(Icons.Rounded.Backspace, contentDescription = "Delete", tint = Color.White)
                                } else {
                                    Text(key, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
