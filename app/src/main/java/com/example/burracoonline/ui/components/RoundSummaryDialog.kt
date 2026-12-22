package com.example.burracoonline.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.burracoonline.shared.model.RoundScoreSummary
import com.example.burracoonline.ui.theme.FeltDark
import com.example.burracoonline.ui.theme.FeltPrimary
import com.example.burracoonline.ui.theme.GoldAccent
import com.example.burracoonline.ui.theme.TextMutedOnFelt
import com.example.burracoonline.ui.theme.TextOnFelt

@Composable
fun RoundSummaryDialog(
    summary: RoundScoreSummary,
    onNextRound: () -> Unit,
    onExit: () -> Unit
) {
    AlertDialog(
        onDismissRequest = {},
        containerColor = FeltPrimary,
        title = {
            Column {
                Text(
                    text = if (summary.matchFinished) {
                        "Partita Conclusa!"
                    } else {
                        "Fine Smazzata ${summary.roundNumber}"
                    },
                    color = GoldAccent,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 20.sp
                )
                val subtitle = when {
                    summary.matchFinished && summary.winnerName != null -> "Vince ${summary.winnerName}!"
                    summary.endedByEmptyDeck -> "Tallone esaurito (nessuna chiusura)"
                    summary.closedByPlayerName != null -> "Chiusura di ${summary.closedByPlayerName}"
                    else -> ""
                }
                if (subtitle.isNotEmpty()) {
                    Text(
                        text = subtitle,
                        color = TextMutedOnFelt,
                        fontSize = 13.sp
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                for (entry in summary.entries) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(FeltDark.copy(alpha = 0.65f))
                            .padding(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(entry.label, color = TextOnFelt, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text(
                                text = "${if (entry.awardedPoints >= 0) "+" else ""}${entry.awardedPoints}",
                                color = GoldAccent,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 15.sp
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        ScoreDetailRow("Chiusura", entry.closureBonus)
                        ScoreDetailRow("Bonus Burraco", entry.burracoBonus)
                        ScoreDetailRow("Carte calate", entry.meldCardPoints)
                        ScoreDetailRow("Carte in mano", entry.handPenalty)
                        if (entry.noPotPenalty != 0) {
                            ScoreDetailRow("Penalità pozzetto", entry.noPotPenalty)
                        }
                        if (entry.isAlliedSplit) {
                            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp), color = TextMutedOnFelt.copy(alpha = 0.25f))
                            Text(
                                text = "Totale coppia ${entry.rawTeamTotal} ÷ 2 (alleanza 3P)",
                                color = GoldAccent.copy(alpha = 0.9f),
                                fontSize = 11.sp
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (!summary.matchFinished) {
                Button(
                    onClick = onNextRound,
                    colors = ButtonDefaults.buttonColors(containerColor = GoldAccent, contentColor = FeltDark)
                ) {
                    Text("Prossima Smazzata", fontWeight = FontWeight.Bold)
                }
            } else {
                Button(
                    onClick = onExit,
                    colors = ButtonDefaults.buttonColors(containerColor = GoldAccent, contentColor = FeltDark)
                ) {
                    Text("Torna alla Home", fontWeight = FontWeight.Bold)
                }
            }
        },
        dismissButton = {
            if (!summary.matchFinished) {
                OutlinedButton(onClick = onExit) {
                    Text("Esci", color = TextOnFelt)
                }
            }
        }
    )
}

@Composable
private fun ScoreDetailRow(label: String, value: Int) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, color = TextMutedOnFelt, fontSize = 12.sp)
        Text(
            text = "${if (value > 0) "+" else ""}$value",
            color = if (value < 0) TextOnFelt.copy(alpha = 0.8f) else TextOnFelt,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium
        )
    }
}
