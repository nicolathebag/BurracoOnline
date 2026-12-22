package com.example.burracoonline.ui.screens

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Style
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.burracoonline.network.ConnectionStatus
import com.example.burracoonline.shared.model.GameMode
import com.example.burracoonline.ui.BurracoUiState
import com.example.burracoonline.ui.theme.DangerRed
import com.example.burracoonline.ui.theme.FeltBorder
import com.example.burracoonline.ui.theme.FeltDark
import com.example.burracoonline.ui.theme.FeltPrimary
import com.example.burracoonline.ui.theme.FeltSurface
import com.example.burracoonline.ui.theme.GoldAccent
import com.example.burracoonline.ui.theme.SuccessGreen
import com.example.burracoonline.ui.theme.TextMutedOnFelt
import com.example.burracoonline.ui.theme.TextOnFelt

@Composable
fun HomeScreen(
    state: BurracoUiState,
    onNicknameChange: (String) -> Unit,
    onServerUrlChange: (String) -> Unit,
    onModeSelect: (GameMode) -> Unit,
    onTargetScoreSelect: (Int) -> Unit,
    onJoinCodeChange: (String) -> Unit,
    onQuickMatch: () -> Unit,
    onCreateRoom: () -> Unit,
    onJoinRoom: () -> Unit,
    onPlayOffline: () -> Unit
) {
    var showServerSettings by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(listOf(FeltPrimary, FeltDark))
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(GoldAccent),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.Style, contentDescription = null, tint = FeltDark, modifier = Modifier.size(26.dp))
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "Burraco Online",
                            color = GoldAccent,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = "1 vs 1 • 2 vs 2 • 3 Giocatori FIBUR",
                            color = TextMutedOnFelt,
                            fontSize = 12.sp
                        )
                    }
                }
                IconButton(onClick = { showServerSettings = !showServerSettings }) {
                    Icon(
                        imageVector = Icons.Default.Settings,
                        contentDescription = "Impostazioni server",
                        tint = TextMutedOnFelt
                    )
                }
            }

            // Player profile + server config
            Card(
                colors = CardDefaults.cardColors(containerColor = FeltSurface),
                border = BorderStroke(1.dp, FeltBorder),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = state.nickname,
                        onValueChange = onNicknameChange,
                        label = { Text("Il tuo Nickname") },
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Default.Person, contentDescription = null) },
                        modifier = Modifier.fillMaxWidth(),
                        colors = fieldColors()
                    )

                    AnimatedVisibility(visible = showServerSettings) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = state.serverUrl,
                                onValueChange = onServerUrlChange,
                                label = { Text("Server URL (Render o locale)") },
                                placeholder = { Text("https://burraco-online-server.onrender.com") },
                                supportingText = {
                                    Text(
                                        "Su Render Free il primo avvio dopo uno sleep può richiedere ~50s",
                                        color = TextMutedOnFelt,
                                        fontSize = 11.sp
                                    )
                                },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                colors = fieldColors()
                            )
                            val (statusColor, statusLabel) = when (state.connectionStatus) {
                                ConnectionStatus.CONNECTED -> SuccessGreen to "Connesso al server"
                                ConnectionStatus.CONNECTING -> GoldAccent to "Connessione in corso..."
                                ConnectionStatus.ERROR -> DangerRed to "Errore di connessione"
                                ConnectionStatus.DISCONNECTED -> TextMutedOnFelt to "Non connesso (si connette all'avvio online)"
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(statusColor)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(statusLabel, color = statusColor, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }

            // Game Mode selector
            Text(
                text = "Scegli Modalità",
                color = TextOnFelt,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ModeCard(
                    title = "1 vs 1",
                    subtitle = "Duello classico • 2 pozzetti da 11 carte",
                    selected = state.selectedMode == GameMode.ONE_VS_ONE,
                    onClick = { onModeSelect(GameMode.ONE_VS_ONE) }
                )
                ModeCard(
                    title = "2 vs 2",
                    subtitle = "Partita a coppie • Giochi e pozzetto condivisi",
                    selected = state.selectedMode == GameMode.TWO_VS_TWO,
                    onClick = { onModeSelect(GameMode.TWO_VS_TWO) }
                )
                ModeCard(
                    title = "3 Giocatori (FIBUR 18+11)",
                    subtitle = "Il primo prende 18 carte e gioca da solo contro gli altri due alleati",
                    selected = state.selectedMode == GameMode.THREE_PLAYERS,
                    onClick = { onModeSelect(GameMode.THREE_PLAYERS) }
                )
            }

            // Target score selector
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Traguardo punti:", color = TextMutedOnFelt, fontSize = 13.sp)
                listOf(1005, 2005).forEach { target ->
                    FilterChip(
                        selected = state.selectedTargetScore == target,
                        onClick = { onTargetScoreSelect(target) },
                        label = { Text("$target pt", fontWeight = FontWeight.Bold) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = GoldAccent,
                            selectedLabelColor = FeltDark,
                            labelColor = TextOnFelt
                        )
                    )
                }
            }

            // Online actions
            Button(
                onClick = onQuickMatch,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = GoldAccent, contentColor = FeltDark)
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Partita Veloce Online (${state.selectedMode.shortName})",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }

            OutlinedButton(
                onClick = onCreateRoom,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.5.dp, GoldAccent)
            ) {
                Icon(Icons.Default.Groups, contentDescription = null, tint = GoldAccent)
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Crea Stanza Privata",
                    color = GoldAccent,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            // Join room with code
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = state.joinCodeInput,
                    onValueChange = onJoinCodeChange,
                    label = { Text("Codice Stanza") },
                    placeholder = { Text("AB12CD") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    colors = fieldColors()
                )
                Button(
                    onClick = onJoinRoom,
                    modifier = Modifier.height(54.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = FeltBorder, contentColor = TextOnFelt)
                ) {
                    Text("Entra", fontWeight = FontWeight.Bold)
                }
            }

            HorizontalDivider(color = FeltBorder.copy(alpha = 0.6f))

            // Offline practice vs Bot
            OutlinedButton(
                onClick = onPlayOffline,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, TextMutedOnFelt.copy(alpha = 0.5f))
            ) {
                Icon(Icons.Default.SmartToy, contentDescription = null, tint = TextOnFelt)
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Allenamento Offline vs Bot (${state.selectedMode.shortName})",
                    color = TextOnFelt,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun ModeCard(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() },
        shape = RoundedCornerShape(14.dp),
        color = if (selected) FeltBorder.copy(alpha = 0.5f) else FeltSurface,
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) GoldAccent else FeltBorder)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = if (selected) GoldAccent else TextOnFelt,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 15.sp
                )
                Text(
                    text = subtitle,
                    color = TextMutedOnFelt,
                    fontSize = 12.sp
                )
            }
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(if (selected) GoldAccent else FeltDark)
            )
        }
    }
}

@Composable
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = GoldAccent,
    unfocusedBorderColor = FeltBorder,
    focusedLabelColor = GoldAccent,
    unfocusedLabelColor = TextMutedOnFelt,
    focusedTextColor = TextOnFelt,
    unfocusedTextColor = TextOnFelt,
    cursorColor = GoldAccent
)
