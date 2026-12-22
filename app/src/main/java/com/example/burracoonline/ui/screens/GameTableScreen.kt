package com.example.burracoonline.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.burracoonline.shared.model.ClientPlayerView
import com.example.burracoonline.shared.model.GameMode
import com.example.burracoonline.shared.model.TeamState
import com.example.burracoonline.shared.model.TurnPhase
import com.example.burracoonline.ui.BurracoUiState
import com.example.burracoonline.ui.components.CardBackView
import com.example.burracoonline.ui.components.MeldRow
import com.example.burracoonline.ui.components.PlayingCardView
import com.example.burracoonline.ui.components.RoundSummaryDialog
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
fun GameTableScreen(
    state: BurracoUiState,
    onDrawDeck: () -> Unit,
    onDrawDiscard: () -> Unit,
    onToggleCard: (Int) -> Unit,
    onPlayMeld: () -> Unit,
    onAttachToMeld: (String) -> Unit,
    onDiscard: () -> Unit,
    onClearSelection: () -> Unit,
    onToggleSort: () -> Unit,
    onSendQuickChat: (String) -> Unit,
    onNextRound: () -> Unit,
    onExit: () -> Unit
) {
    val game = state.gameState ?: return
    val myTeam = game.myTeam
    val otherTeams = game.teams.filter { it.teamId != myTeam?.teamId }
    val opponents = game.players.filter { it.playerId != game.viewerPlayerId }
    var chatMenuOpen by remember { mutableStateOf(false) }

    val quickPhrases = listOf(
        "Buona partita!",
        "Bel Burraco!",
        "Ottima mossa!",
        "Tocca a te!",
        "Grazie compagno!",
        "Che fortuna!"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(FeltPrimary, FeltDark)))
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Top HUD bar
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = FeltDark.copy(alpha = 0.72f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${game.mode.shortName} • Smazzata ${game.roundNumber}" +
                                if (state.isOfflineMode) " (Bot)" else "",
                            color = GoldAccent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        val scoreSummary = if (game.mode == GameMode.THREE_PLAYERS) {
                            game.players.joinToString(" | ") { "${it.name.take(6)}: ${it.individualScore}" }
                        } else {
                            game.teams.joinToString(" | ") { "${it.name.take(10)}: ${it.matchScore}" }
                        }
                        Text(
                            text = scoreSummary,
                            color = TextMutedOnFelt,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    // Turn Timer badge
                    if (!state.isOfflineMode && (game.phase == TurnPhase.WAITING_DRAW || game.phase == TurnPhase.PLAYING)) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (game.turnSecondsRemaining <= 10) DangerRed else FeltSurface)
                                .padding(horizontal = 6.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = "${game.turnSecondsRemaining}s",
                                color = TextOnFelt,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Box {
                        IconButton(onClick = { chatMenuOpen = true }, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = "Chat rapida", tint = GoldAccent, modifier = Modifier.size(18.dp))
                        }
                        DropdownMenu(expanded = chatMenuOpen, onDismissRequest = { chatMenuOpen = false }) {
                            quickPhrases.forEach { phrase ->
                                DropdownMenuItem(
                                    text = { Text(phrase) },
                                    onClick = {
                                        chatMenuOpen = false
                                        onSendQuickChat(phrase)
                                    }
                                )
                            }
                        }
                    }

                    IconButton(onClick = onExit, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ExitToApp, contentDescription = "Esci", tint = TextMutedOnFelt, modifier = Modifier.size(18.dp))
                    }
                }
            }

            // Other players row (adaptive for 1v1, 2v2, 3P)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                opponents.forEach { player ->
                    val isCurrent = player.playerId == game.currentPlayerId
                    val isPartner = player.teamId == myTeam?.teamId
                    val isSolo3P = game.mode == GameMode.THREE_PLAYERS && game.threePlayerSoloPlayerId == player.playerId
                    val roleTag = when {
                        isSolo3P -> "SOLO 18"
                        game.mode == GameMode.THREE_PLAYERS && game.threePlayerSoloPlayerId != null && isPartner -> "ALLEATO"
                        game.mode == GameMode.THREE_PLAYERS && game.threePlayerSoloPlayerId != null -> "ALLEATO 11"
                        isPartner -> "COMPAGNO"
                        else -> "AVVERSARIO"
                    }
                    OpponentSeatBadge(
                        player = player,
                        isCurrentTurn = isCurrent,
                        isPartner = isPartner,
                        roleTag = roleTag
                    )
                }
            }

            // Center Table Area (scrollable vertically so melds never get clipped)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Draw pile + Pots + Discard pile
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = FeltSurface.copy(alpha = 0.7f),
                    border = BorderStroke(1.dp, FeltBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Tallone
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CardBackView(
                                count = game.drawPileCount,
                                label = "Mazzo",
                                highlightBorder = game.isMyTurn && game.phase == TurnPhase.WAITING_DRAW,
                                onClick = if (game.isMyTurn && game.phase == TurnPhase.WAITING_DRAW) onDrawDeck else null
                            )
                            Text("Tallone", color = TextMutedOnFelt, fontSize = 10.sp, modifier = Modifier.padding(top = 2.dp))
                        }

                        // Pots info
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Pozzetti", color = GoldAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            if (game.remainingPotSizes.isEmpty()) {
                                Text("Tutti presi", color = TextMutedOnFelt, fontSize = 11.sp)
                            } else {
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    game.remainingPotSizes.forEach { size ->
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(if (size == 18) GoldAccent else FeltDark)
                                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                        ) {
                                            Text(
                                                text = "$size",
                                                color = if (size == 18) FeltDark else TextOnFelt,
                                                fontWeight = FontWeight.ExtraBold,
                                                fontSize = 12.sp
                                            )
                                        }
                                    }
                                }
                            }
                            if (game.mode == GameMode.THREE_PLAYERS && game.threePlayerSoloPlayerId != null) {
                                val soloName = game.players.firstOrNull { it.playerId == game.threePlayerSoloPlayerId }?.name.orEmpty()
                                Text("Solo: $soloName", color = GoldAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                        }

                        // Discard pile
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            val topDiscard = game.discardPile.lastOrNull()
                            val canCollect = game.isMyTurn && game.phase == TurnPhase.WAITING_DRAW && topDiscard != null
                            if (topDiscard != null) {
                                Box(
                                    modifier = Modifier.clickable(enabled = canCollect) { onDrawDiscard() }
                                ) {
                                    PlayingCardView(
                                        card = topDiscard,
                                        selected = false,
                                        width = 56.dp,
                                        height = 80.dp
                                    )
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(if (canCollect) GoldAccent else FeltDark)
                                            .padding(horizontal = 5.dp, vertical = 1.dp)
                                    ) {
                                        Text(
                                            text = "${game.discardPile.size}",
                                            color = if (canCollect) FeltDark else TextOnFelt,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            } else {
                                Surface(
                                    modifier = Modifier
                                        .width(56.dp)
                                        .height(80.dp),
                                    shape = RoundedCornerShape(8.dp),
                                    color = FeltDark.copy(alpha = 0.5f),
                                    border = BorderStroke(1.dp, FeltBorder)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text("Vuoto", color = TextMutedOnFelt, fontSize = 10.sp)
                                    }
                                }
                            }
                            Text("Scarti", color = TextMutedOnFelt, fontSize = 10.sp, modifier = Modifier.padding(top = 2.dp))
                        }
                    }
                }

                // Opponent Melds
                otherTeams.forEach { team ->
                    TeamMeldsSection(
                        title = "Giochi: ${team.name}" + if (team.tookPot) " (Pozzetto preso)" else "",
                        team = team,
                        canAttach = false,
                        onAttachToMeld = {}
                    )
                }

                // My Team Melds
                if (myTeam != null) {
                    val canAttachNow = game.isMyTurn && game.phase == TurnPhase.PLAYING && state.selectedCardIds.isNotEmpty()
                    TeamMeldsSection(
                        title = "I tuoi giochi (${myTeam.name})" + if (myTeam.tookPot) " • Pozzetto preso" else "",
                        team = myTeam,
                        canAttach = canAttachNow,
                        onAttachToMeld = onAttachToMeld
                    )
                }
            }

            // Status / Hint Banner
            val hintText = when {
                !game.isMyTurn -> "Turno di ${game.players.firstOrNull { it.playerId == game.currentPlayerId }?.name.orEmpty()}..."
                game.phase == TurnPhase.WAITING_DRAW -> "Tocca il Tallone o gli Scarti per pescare"
                state.selectedCardIds.isEmpty() -> "Seleziona carte per calare, attaccare o 1 carta per scartare"
                state.canPlaySelectedAsMeld -> "Combinazione valida! Premi 'Cala' o tocca un tuo gioco"
                state.selectedCardIds.size == 1 -> "Premi 'Scarta' oppure tocca un tuo gioco per attaccare"
                else -> "${state.selectedCardIds.size} carte selezionate"
            }
            Text(
                text = hintText,
                color = if (game.isMyTurn) GoldAccent else TextMutedOnFelt,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 4.dp)
            )

            // Action Buttons Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onPlayMeld,
                    enabled = state.canPlaySelectedAsMeld,
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = GoldAccent, contentColor = FeltDark)
                ) {
                    Text("Cala", fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
                }

                Button(
                    onClick = onDiscard,
                    enabled = state.canDiscardSelected,
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = DangerRed, contentColor = Color.White)
                ) {
                    Text("Scarta", fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
                }

                if (state.selectedCardIds.isNotEmpty()) {
                    OutlinedButton(
                        onClick = onClearSelection,
                        modifier = Modifier.height(38.dp),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, FeltBorder)
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Deseleziona", tint = TextOnFelt, modifier = Modifier.size(16.dp))
                    }
                }

                OutlinedButton(
                    onClick = onToggleSort,
                    modifier = Modifier.height(38.dp),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, FeltBorder)
                ) {
                    Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = "Ordina", tint = GoldAccent, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(3.dp))
                    Text(state.sortMode.label, color = TextOnFelt, fontSize = 11.sp)
                }
            }

            // Player Hand
            val hand = state.sortedHand
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = FeltDark.copy(alpha = 0.65f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy((-14).dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    hand.forEach { card ->
                        PlayingCardView(
                            card = card,
                            selected = card.id in state.selectedCardIds,
                            onClick = { onToggleCard(card.id) }
                        )
                    }
                }
            }
        }

        // Round summary modal
        val summary = game.lastRoundSummary
        if (summary != null && (game.phase == TurnPhase.ROUND_OVER || game.phase == TurnPhase.MATCH_OVER)) {
            RoundSummaryDialog(
                summary = summary,
                onNextRound = onNextRound,
                onExit = onExit
            )
        }
    }
}

@Composable
private fun OpponentSeatBadge(
    player: ClientPlayerView,
    isCurrentTurn: Boolean,
    isPartner: Boolean,
    roleTag: String
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (isCurrentTurn) GoldAccent.copy(alpha = 0.22f) else FeltSurface,
        border = BorderStroke(if (isCurrentTurn) 1.5.dp else 1.dp, if (isCurrentTurn) GoldAccent else FeltBorder)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column {
                Text(
                    text = roleTag,
                    color = if (isPartner) SuccessGreen else TextMutedOnFelt,
                    fontSize = 8.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Text(
                    text = player.name,
                    color = TextOnFelt,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(FeltDark)
                    .padding(horizontal = 6.dp, vertical = 3.dp)
            ) {
                Text(
                    text = "${player.cardCount}🂠",
                    color = GoldAccent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun TeamMeldsSection(
    title: String,
    team: TeamState,
    canAttach: Boolean,
    onAttachToMeld: (String) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = FeltSurface.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, if (canAttach) GoldAccent.copy(alpha = 0.7f) else FeltBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = title,
                color = TextMutedOnFelt,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
            if (team.melds.isEmpty()) {
                Text(
                    text = "Nessun gioco calato",
                    color = TextMutedOnFelt.copy(alpha = 0.65f),
                    fontSize = 11.sp,
                    modifier = Modifier.padding(vertical = 4.dp)
                )
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    team.melds.forEach { meld ->
                        MeldRow(
                            meld = meld,
                            canAttach = canAttach,
                            onAttachClick = { onAttachToMeld(meld.id) }
                        )
                    }
                }
            }
        }
    }
}
