package com.example.burracoonline.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.burracoonline.ui.BurracoUiState
import com.example.burracoonline.ui.theme.FeltBorder
import com.example.burracoonline.ui.theme.FeltDark
import com.example.burracoonline.ui.theme.FeltPrimary
import com.example.burracoonline.ui.theme.FeltSurface
import com.example.burracoonline.ui.theme.GoldAccent
import com.example.burracoonline.ui.theme.TextMutedOnFelt
import com.example.burracoonline.ui.theme.TextOnFelt

@Composable
fun MatchmakingScreen(
    state: BurracoUiState,
    onCancel: () -> Unit
) {
    val info = state.matchmakingInfo
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(FeltPrimary, FeltDark)))
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = FeltSurface),
            border = BorderStroke(1.5.dp, GoldAccent),
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                CircularProgressIndicator(
                    color = GoldAccent,
                    strokeWidth = 4.dp,
                    modifier = Modifier.size(48.dp)
                )
                Text(
                    text = "Ricerca giocatori...",
                    color = GoldAccent,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Text(
                    text = "Modalità: ${info?.mode?.displayName ?: state.selectedMode.displayName}",
                    color = TextOnFelt,
                    fontSize = 15.sp,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = "${info?.waitingCount ?: 1} / ${info?.neededCount ?: state.selectedMode.playerCount} pronti in coda",
                    color = TextMutedOnFelt,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedButton(
                    onClick = onCancel,
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, FeltBorder)
                ) {
                    Text("Annulla", color = TextOnFelt)
                }
            }
        }
    }
}
