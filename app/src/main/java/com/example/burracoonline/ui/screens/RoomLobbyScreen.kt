package com.example.burracoonline.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.burracoonline.shared.model.GameMode
import com.example.burracoonline.ui.BurracoUiState
import com.example.burracoonline.ui.theme.FeltBorder
import com.example.burracoonline.ui.theme.FeltDark
import com.example.burracoonline.ui.theme.FeltPrimary
import com.example.burracoonline.ui.theme.FeltSurface
import com.example.burracoonline.ui.theme.GoldAccent
import com.example.burracoonline.ui.theme.SuccessGreen
import com.example.burracoonline.ui.theme.TextMutedOnFelt
import com.example.burracoonline.ui.theme.TextOnFelt

@Composable
fun RoomLobbyScreen(
    state: BurracoUiState,
    onSwapSeat: (Int) -> Unit,
    onStartGame: () -> Unit,
    onFillBotsAndStart: () -> Unit,
    onLeave: () -> Unit
) {
    val room = state.roomSnapshot ?: return
    val context = LocalContext.current
    val isHost = room.hostPlayerId == state.playerId
    val isFull = room.seats.all { it.playerId != null }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(FeltPrimary, FeltDark)))
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onLeave) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Esci", tint = TextOnFelt)
                }
                Spacer(modifier = Modifier.width(4.dp))
                Column {
                    Text(
                        text = "Stanza Privata",
                        color = GoldAccent,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Text(
                        text = "${room.mode.displayName} • Traguardo ${room.targetScore} pt",
                        color = TextMutedOnFelt,
                        fontSize = 12.sp
                    )
                }
            }

            // Room Code Card
            Card(
                colors = CardDefaults.cardColors(containerColor = FeltSurface),
                border = BorderStroke(1.5.dp, GoldAccent),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("CODICE STANZA", color = TextMutedOnFelt, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Text(
                            text = room.roomCode,
                            color = GoldAccent,
                            fontSize = 30.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 4.sp
                        )
                    }
                    IconButton(
                        onClick = {
                            val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cb.setPrimaryClip(ClipData.newPlainText("Codice stanza", room.roomCode))
                        }
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = "Copia codice", tint = GoldAccent)
                    }
                }
            }

            if (room.mode == GameMode.TWO_VS_TWO) {
                Text(
                    text = "Tocca un posto libero per scegliere la squadra (Squadra A o Squadra B).",
                    color = TextMutedOnFelt,
                    fontSize = 12.sp
                )
            } else if (room.mode == GameMode.THREE_PLAYERS) {
                Text(
                    text = "Regola ufficiale FIBUR: pozzetto da 18 carte per chi esaurisce per primo e alleanza tra gli altri due.",
                    color = TextMutedOnFelt,
                    fontSize = 12.sp
                )
            }

            // Seats List
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
                room.seats.forEach { seat ->
                    val isMe = seat.playerId == state.playerId
                    val occupied = seat.playerId != null
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !occupied || !isMe) { onSwapSeat(seat.seatIndex) },
                        shape = RoundedCornerShape(12.dp),
                        color = if (isMe) FeltBorder.copy(alpha = 0.5f) else FeltSurface,
                        border = BorderStroke(1.dp, if (isMe) GoldAccent else FeltBorder)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = seat.teamLabel,
                                    color = GoldAccent,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = when {
                                        occupied -> seat.name.orEmpty() + if (isMe) " (Tu)" else ""
                                        else -> "Posto libero — tocca per spostarti"
                                    },
                                    color = if (occupied) TextOnFelt else TextMutedOnFelt,
                                    fontSize = 15.sp,
                                    fontWeight = if (occupied) FontWeight.Bold else FontWeight.Normal
                                )
                            }
                            if (occupied) {
                                Text(
                                    text = if (seat.isBot) "BOT" else if (seat.connected) "ONLINE" else "OFFLINE",
                                    color = if (seat.connected) SuccessGreen else TextMutedOnFelt,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }

            if (isHost) {
                Button(
                    onClick = onStartGame,
                    enabled = isFull,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = GoldAccent, contentColor = FeltDark),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Inizia Partita", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
                }

                if (!isFull) {
                    OutlinedButton(
                        onClick = onFillBotsAndStart,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        border = BorderStroke(1.dp, GoldAccent),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Default.SmartToy, contentDescription = null, tint = GoldAccent)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Riempi con Bot e Inizia", color = GoldAccent, fontWeight = FontWeight.Bold)
                    }
                }
            } else {
                Text(
                    text = "In attesa che l'host avvii la partita...",
                    color = TextMutedOnFelt,
                    fontSize = 14.sp,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                )
            }
        }
    }
}
