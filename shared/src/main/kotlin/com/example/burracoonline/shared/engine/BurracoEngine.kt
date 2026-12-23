package com.example.burracoonline.shared.engine

import com.example.burracoonline.shared.model.BurracoGameState
import com.example.burracoonline.shared.model.BurracoType
import com.example.burracoonline.shared.model.Card
import com.example.burracoonline.shared.model.DeckFactory
import com.example.burracoonline.shared.model.GameMode
import com.example.burracoonline.shared.model.Meld
import com.example.burracoonline.shared.model.PlayerSeat
import com.example.burracoonline.shared.model.Pot
import com.example.burracoonline.shared.model.TeamState
import com.example.burracoonline.shared.model.TurnPhase
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.random.Random

@Serializable
sealed class GameAction {
    @Serializable
    @SerialName("draw_deck")
    data object DrawFromDeck : GameAction()

    @Serializable
    @SerialName("draw_discard")
    data object DrawDiscardPile : GameAction()

    @Serializable
    @SerialName("play_new_meld")
    data class PlayNewMeld(val cardIds: List<Int>) : GameAction()

    @Serializable
    @SerialName("add_to_meld")
    data class AddToMeld(val meldId: String, val cardIds: List<Int>) : GameAction()

    @Serializable
    @SerialName("discard")
    data class Discard(val cardId: Int) : GameAction()
}

sealed class EngineResult {
    data class Success(val state: BurracoGameState) : EngineResult()
    data class Error(val message: String) : EngineResult()
}

object BurracoEngine {

    const val HAND_SIZE = 11
    const val STANDARD_POT_SIZE = 11
    const val THREE_PLAYER_SOLO_POT_SIZE = 18
    const val MIN_DRAW_PILE_TO_CONTINUE = 2

    fun startMatch(
        matchId: String,
        mode: GameMode,
        players: List<PlayerSeat>,
        targetScore: Int = 1005,
        showAllDiscards: Boolean = false,
        random: Random = Random.Default
    ): BurracoGameState {
        require(players.size == mode.playerCount) {
            "Expected ${mode.playerCount} players for $mode, got ${players.size}"
        }

        val orderedSeats = players.sortedBy { it.seatIndex }
        val baseIndividualScores = orderedSeats.associate { it.playerId to 0 }
        val initialTeams = createInitialTeams(mode, orderedSeats, previousTeamScores = emptyMap())
        val seatedPlayers = assignSeatTeams(orderedSeats, initialTeams)

        return dealRound(
            matchId = matchId,
            mode = mode,
            targetScore = targetScore,
            roundNumber = 1,
            startingPlayerIndex = 0,
            players = seatedPlayers,
            teams = initialTeams,
            individualScores = baseIndividualScores,
            showAllDiscards = showAllDiscards,
            random = random
        )
    }

    fun startNextRound(
        state: BurracoGameState,
        random: Random = Random.Default
    ): EngineResult {
        if (state.phase != TurnPhase.ROUND_OVER) {
            return EngineResult.Error("Non è possibile iniziare una nuova smazzata ora")
        }

        val nextStarter = (state.startingPlayerIndex + 1) % state.players.size
        val orderedSeats = state.players.sortedBy { it.seatIndex }

        val previousTeamScores = if (state.mode == GameMode.THREE_PLAYERS) {
            emptyMap()
        } else {
            state.teams.associate { it.teamId to it.matchScore }
        }

        val freshTeams = createInitialTeams(state.mode, orderedSeats, previousTeamScores)
        val freshPlayers = assignSeatTeams(orderedSeats, freshTeams)

        val nextState = dealRound(
            matchId = state.matchId,
            mode = state.mode,
            targetScore = state.targetScore,
            roundNumber = state.roundNumber + 1,
            startingPlayerIndex = nextStarter,
            players = freshPlayers,
            teams = freshTeams,
            individualScores = state.individualScores,
            showAllDiscards = state.showAllDiscards,
            random = random
        )
        return EngineResult.Success(nextState)
    }

    private fun createInitialTeams(
        mode: GameMode,
        orderedSeats: List<PlayerSeat>,
        previousTeamScores: Map<String, Int>
    ): List<TeamState> = when (mode) {
        GameMode.ONE_VS_ONE -> {
            orderedSeats.mapIndexed { idx, seat ->
                val teamId = "team_$idx"
                TeamState(
                    teamId = teamId,
                    name = seat.name,
                    memberIds = listOf(seat.playerId),
                    matchScore = previousTeamScores[teamId] ?: 0
                )
            }
        }
        GameMode.TWO_VS_TWO -> {
            val teamA = orderedSeats.filter { it.seatIndex % 2 == 0 }
            val teamB = orderedSeats.filter { it.seatIndex % 2 == 1 }
            listOf(
                TeamState(
                    teamId = "team_0",
                    name = "${teamA[0].name} & ${teamA[1].name}",
                    memberIds = teamA.map { it.playerId },
                    matchScore = previousTeamScores["team_0"] ?: 0
                ),
                TeamState(
                    teamId = "team_1",
                    name = "${teamB[0].name} & ${teamB[1].name}",
                    memberIds = teamB.map { it.playerId },
                    matchScore = previousTeamScores["team_1"] ?: 0
                )
            )
        }
        GameMode.THREE_PLAYERS -> {
            // Official FIBUR: initially each player is an individual team until the first pot (18) is taken
            orderedSeats.mapIndexed { idx, seat ->
                TeamState(
                    teamId = "team_$idx",
                    name = seat.name,
                    memberIds = listOf(seat.playerId),
                    matchScore = 0
                )
            }
        }
    }

    private fun assignSeatTeams(
        seats: List<PlayerSeat>,
        teams: List<TeamState>
    ): List<PlayerSeat> = seats.map { seat ->
        val team = teams.first { seat.playerId in it.memberIds }
        seat.copy(teamId = team.teamId)
    }

    private fun dealRound(
        matchId: String,
        mode: GameMode,
        targetScore: Int,
        roundNumber: Int,
        startingPlayerIndex: Int,
        players: List<PlayerSeat>,
        teams: List<TeamState>,
        individualScores: Map<String, Int>,
        showAllDiscards: Boolean = false,
        random: Random
    ): BurracoGameState {
        val deck = DeckFactory.createFullDeck().shuffled(random).toMutableList()

        val pots = when (mode) {
            GameMode.THREE_PLAYERS -> listOf(
                Pot("pot_18", drawFromTop(deck, THREE_PLAYER_SOLO_POT_SIZE)),
                Pot("pot_11", drawFromTop(deck, STANDARD_POT_SIZE))
            )
            GameMode.ONE_VS_ONE, GameMode.TWO_VS_TWO -> listOf(
                Pot("pot_1", drawFromTop(deck, STANDARD_POT_SIZE)),
                Pot("pot_2", drawFromTop(deck, STANDARD_POT_SIZE))
            )
        }

        val hands = players.associate { seat ->
            seat.playerId to drawFromTop(deck, HAND_SIZE)
        }

        val firstDiscard = drawFromTop(deck, 1)

        return BurracoGameState(
            matchId = matchId,
            mode = mode,
            targetScore = targetScore,
            roundNumber = roundNumber,
            startingPlayerIndex = startingPlayerIndex,
            players = players,
            hands = hands,
            drawPile = deck.toList(),
            discardPile = firstDiscard,
            pots = pots,
            teams = teams,
            currentPlayerIndex = startingPlayerIndex,
            phase = TurnPhase.WAITING_DRAW,
            drewSingleDiscardCardId = null,
            threePlayerSoloPlayerId = null,
            individualScores = individualScores,
            nextMeldSequence = 1,
            showAllDiscards = showAllDiscards,
            lastActionSummary = "Smazzata $roundNumber iniziata. Tocca a ${players[startingPlayerIndex].name}.",
            lastRoundSummary = null
        )
    }

    private fun drawFromTop(deck: MutableList<Card>, count: Int): List<Card> {
        val drawn = deck.take(count)
        repeat(drawn.size) { deck.removeAt(0) }
        return drawn
    }

    fun applyAction(
        state: BurracoGameState,
        playerId: String,
        action: GameAction
    ): EngineResult {
        if (state.phase == TurnPhase.ROUND_OVER || state.phase == TurnPhase.MATCH_OVER) {
            return EngineResult.Error("La smazzata è già terminata")
        }
        val current = state.currentPlayer
        if (current.playerId != playerId) {
            return EngineResult.Error("Non è il tuo turno")
        }

        return when (action) {
            is GameAction.DrawFromDeck -> handleDrawFromDeck(state, current)
            is GameAction.DrawDiscardPile -> handleDrawDiscardPile(state, current)
            is GameAction.PlayNewMeld -> handlePlayNewMeld(state, current, action.cardIds)
            is GameAction.AddToMeld -> handleAddToMeld(state, current, action.meldId, action.cardIds)
            is GameAction.Discard -> handleDiscard(state, current, action.cardId)
        }
    }

    private fun handleDrawFromDeck(state: BurracoGameState, player: PlayerSeat): EngineResult {
        if (state.phase != TurnPhase.WAITING_DRAW) {
            return EngineResult.Error("Hai già pescato in questo turno")
        }
        if (state.drawPile.isEmpty()) {
            return EngineResult.Success(finalizeRound(state, closingPlayerId = null, endedByEmptyDeck = true))
        }
        val card = state.drawPile.first()
        val newDrawPile = state.drawPile.drop(1)
        val newHand = state.handOf(player.playerId) + card

        return EngineResult.Success(
            state.copy(
                hands = state.hands + (player.playerId to newHand),
                drawPile = newDrawPile,
                phase = TurnPhase.PLAYING,
                drewSingleDiscardCardId = null,
                lastActionSummary = "${player.name} ha pescato dal mazzo"
            )
        )
    }

    private fun handleDrawDiscardPile(state: BurracoGameState, player: PlayerSeat): EngineResult {
        if (state.phase != TurnPhase.WAITING_DRAW) {
            return EngineResult.Error("Hai già pescato in questo turno")
        }
        if (state.discardPile.isEmpty()) {
            return EngineResult.Error("Il monte degli scarti è vuoto")
        }
        val collected = state.discardPile
        val singleCardId = if (collected.size == 1) collected.first().id else null
        val newHand = state.handOf(player.playerId) + collected

        return EngineResult.Success(
            state.copy(
                hands = state.hands + (player.playerId to newHand),
                discardPile = emptyList(),
                phase = TurnPhase.PLAYING,
                drewSingleDiscardCardId = singleCardId,
                lastActionSummary = if (collected.size == 1) {
                    "${player.name} ha raccolto lo scarto (${collected.first().shortLabel()})"
                } else {
                    "${player.name} ha raccolto ${collected.size} carte dagli scarti"
                }
            )
        )
    }

    private fun handlePlayNewMeld(
        state: BurracoGameState,
        player: PlayerSeat,
        cardIds: List<Int>
    ): EngineResult {
        if (state.phase != TurnPhase.PLAYING) {
            return EngineResult.Error("Devi prima pescare una carta")
        }
        if (cardIds.size < 3) {
            return EngineResult.Error("Servono almeno 3 carte per calare un gioco")
        }

        val hand = state.handOf(player.playerId)
        val selectedCards = resolveCardsFromHand(hand, cardIds)
            ?: return EngineResult.Error("Alcune carte selezionate non sono nella tua mano")

        val validated = MeldValidator.validate(selectedCards)
            ?: return EngineResult.Error("Combinazione non valida per il Burraco")

        val team = state.teamOf(player.playerId)
        val remainingHand = hand.filterNot { it.id in cardIds }

        // Cannot empty hand on a meld if team already took the pot (must discard to close)
        if (remainingHand.isEmpty() && team.tookPot) {
            return EngineResult.Error("Devi tenere almeno una carta da scartare per chiudere")
        }

        val meld = Meld(
            id = "meld_${state.nextMeldSequence}",
            ownerTeamId = team.teamId,
            type = validated.type,
            suit = validated.suit,
            cards = validated.orderedCards,
            burracoType = validated.burracoType
        )

        val hasBurracoAfter = meld.burracoType != BurracoType.NONE || team.melds.any { it.burracoType != BurracoType.NONE }
        if (team.tookPot && remainingHand.size == 1) {
            val lastCard = remainingHand.first()
            if (lastCard.isWildcard || !hasBurracoAfter) {
                return EngineResult.Error(
                    if (!hasBurracoAfter) "Non puoi restare con 1 carta senza un Burraco per chiudere"
                    else "Non puoi restare con un jolly o un 2 come ultima carta"
                )
            }
        }

        val updatedTeams = state.teams.map {
            if (it.teamId == team.teamId) it.copy(melds = it.melds + meld) else it
        }

        var nextState = state.copy(
            hands = state.hands + (player.playerId to remainingHand),
            teams = updatedTeams,
            nextMeldSequence = state.nextMeldSequence + 1,
            drewSingleDiscardCardId = if (state.drewSingleDiscardCardId in cardIds) null else state.drewSingleDiscardCardId,
            lastActionSummary = buildMeldSummary(player.name, meld, isNew = true)
        )

        if (remainingHand.isEmpty() && !team.tookPot) {
            nextState = takePotForPlayer(nextState, player.playerId, onTheFly = true)
        }

        return EngineResult.Success(nextState)
    }

    private fun handleAddToMeld(
        state: BurracoGameState,
        player: PlayerSeat,
        meldId: String,
        cardIds: List<Int>
    ): EngineResult {
        if (state.phase != TurnPhase.PLAYING) {
            return EngineResult.Error("Devi prima pescare una carta")
        }
        if (cardIds.isEmpty()) {
            return EngineResult.Error("Seleziona almeno una carta da attaccare")
        }

        val team = state.teamOf(player.playerId)
        val targetMeld = team.melds.firstOrNull { it.id == meldId }
            ?: return EngineResult.Error("Puoi attaccare solo ai giochi della tua squadra")

        val hand = state.handOf(player.playerId)
        val selectedCards = resolveCardsFromHand(hand, cardIds)
            ?: return EngineResult.Error("Alcune carte selezionate non sono nella tua mano")

        val validated = MeldValidator.validate(targetMeld.cards + selectedCards, preferredType = targetMeld.type)
            ?: return EngineResult.Error("Queste carte non si legano al gioco selezionato")

        val remainingHand = hand.filterNot { it.id in cardIds }
        if (remainingHand.isEmpty() && team.tookPot) {
            return EngineResult.Error("Devi tenere almeno una carta da scartare per chiudere")
        }

        val updatedMeld = targetMeld.copy(
            type = validated.type,
            suit = validated.suit,
            cards = validated.orderedCards,
            burracoType = validated.burracoType
        )

        val hasBurracoAfter = updatedMeld.burracoType != BurracoType.NONE ||
            team.melds.any { it.id != meldId && it.burracoType != BurracoType.NONE }
        if (team.tookPot && remainingHand.size == 1) {
            val lastCard = remainingHand.first()
            if (lastCard.isWildcard || !hasBurracoAfter) {
                return EngineResult.Error(
                    if (!hasBurracoAfter) "Non puoi restare con 1 carta senza un Burraco per chiudere"
                    else "Non puoi restare con un jolly o un 2 come ultima carta"
                )
            }
        }

        val updatedTeams = state.teams.map { t ->
            if (t.teamId == team.teamId) {
                t.copy(melds = t.melds.map { if (it.id == meldId) updatedMeld else it })
            } else t
        }

        var nextState = state.copy(
            hands = state.hands + (player.playerId to remainingHand),
            teams = updatedTeams,
            drewSingleDiscardCardId = if (state.drewSingleDiscardCardId in cardIds) null else state.drewSingleDiscardCardId,
            lastActionSummary = buildMeldSummary(player.name, updatedMeld, isNew = false)
        )

        if (remainingHand.isEmpty() && !team.tookPot) {
            nextState = takePotForPlayer(nextState, player.playerId, onTheFly = true)
        }

        return EngineResult.Success(nextState)
    }

    private fun handleDiscard(
        state: BurracoGameState,
        player: PlayerSeat,
        cardId: Int
    ): EngineResult {
        if (state.phase != TurnPhase.PLAYING) {
            return EngineResult.Error("Devi prima pescare una carta")
        }

        val hand = state.handOf(player.playerId)
        val card = hand.firstOrNull { it.id == cardId }
            ?: return EngineResult.Error("Carta non presente nella tua mano")

        if (state.drewSingleDiscardCardId == cardId && hand.size > 1) {
            return EngineResult.Error("Non puoi scartare la stessa carta appena presa dagli scarti")
        }

        val team = state.teamOf(player.playerId)
        val remainingHand = hand.filterNot { it.id == cardId }

        // If closing the round (hand becomes empty and team already took pot)
        if (remainingHand.isEmpty() && team.tookPot) {
            if (card.isWildcard) {
                return EngineResult.Error("Non puoi chiudere scartando un jolly o un 2")
            }
            val hasBurraco = team.melds.any { it.burracoType != BurracoType.NONE }
            if (!hasBurraco) {
                return EngineResult.Error("Serve almeno un Burraco per chiudere la smazzata")
            }

            val closedState = state.copy(
                hands = state.hands + (player.playerId to emptyList()),
                discardPile = state.discardPile + card,
                drewSingleDiscardCardId = null,
                lastActionSummary = "${player.name} ha chiuso scartando ${card.shortLabel()}!"
            )
            return EngineResult.Success(finalizeRound(closedState, closingPlayerId = player.playerId, endedByEmptyDeck = false))
        }

        var nextState = state.copy(
            hands = state.hands + (player.playerId to remainingHand),
            discardPile = state.discardPile + card,
            drewSingleDiscardCardId = null,
            lastActionSummary = "${player.name} ha scartato ${card.shortLabel()}"
        )

        // Pot pickup with discard (if team hasn't taken a pot yet)
        if (remainingHand.isEmpty() && !team.tookPot) {
            nextState = takePotForPlayer(nextState, player.playerId, onTheFly = false)
        }

        // FIBUR deck exhaustion check (<= 2 cards left in mazzo)
        if (nextState.drawPile.size <= MIN_DRAW_PILE_TO_CONTINUE) {
            return EngineResult.Success(finalizeRound(nextState, closingPlayerId = null, endedByEmptyDeck = true))
        }

        val nextPlayerIndex = (state.currentPlayerIndex + 1) % state.players.size
        return EngineResult.Success(
            nextState.copy(
                currentPlayerIndex = nextPlayerIndex,
                phase = TurnPhase.WAITING_DRAW
            )
        )
    }

    private fun takePotForPlayer(
        state: BurracoGameState,
        playerId: String,
        onTheFly: Boolean
    ): BurracoGameState {
        if (state.pots.isEmpty()) return state

        val player = state.players.first { it.playerId == playerId }
        val pot = state.pots.first()
        val remainingPots = state.pots.drop(1)
        val newHand = state.handOf(playerId) + pot.cards

        // Official FIBUR 3-player dynamic alliance rule!
        if (state.mode == GameMode.THREE_PLAYERS && state.threePlayerSoloPlayerId == null) {
            val soloTeamOld = state.teamOf(playerId)
            val otherTeams = state.teams.filter { it.teamId != soloTeamOld.teamId }
            val alliedMemberIds = otherTeams.flatMap { it.memberIds }
            val alliedMembers = alliedMemberIds.map { id -> state.players.first { it.playerId == id } }
            val alliedTeamId = "team_allies"

            val mergedMelds = otherTeams.flatMap { it.melds }.map { meld ->
                meld.copy(ownerTeamId = alliedTeamId)
            }

            val soloTeamUpdated = soloTeamOld.copy(
                name = "${player.name} (Solo)",
                tookPot = true
            )
            val alliedTeam = TeamState(
                teamId = alliedTeamId,
                name = "${alliedMembers[0].name} & ${alliedMembers[1].name}",
                memberIds = alliedMemberIds,
                melds = mergedMelds,
                tookPot = false,
                matchScore = 0
            )

            val updatedPlayers = state.players.map { seat ->
                if (seat.playerId in alliedMemberIds) seat.copy(teamId = alliedTeamId) else seat
            }

            val pickupText = if (onTheFly) "al volo" else "con scarto"
            return state.copy(
                players = updatedPlayers,
                hands = state.hands + (playerId to newHand),
                pots = remainingPots,
                teams = listOf(soloTeamUpdated, alliedTeam),
                threePlayerSoloPlayerId = playerId,
                lastActionSummary = "${player.name} prende il pozzetto da ${pot.cards.size} ($pickupText)! ${alliedMembers[0].name} e ${alliedMembers[1].name} diventano alleati."
            )
        }

        val updatedTeams = state.teams.map { t ->
            if (t.teamId == player.teamId) t.copy(tookPot = true) else t
        }
        val pickupText = if (onTheFly) "al volo" else "con scarto"
        return state.copy(
            hands = state.hands + (playerId to newHand),
            pots = remainingPots,
            teams = updatedTeams,
            lastActionSummary = "${player.name} ha preso il pozzetto da ${pot.cards.size} carte ($pickupText)!"
        )
    }

    private fun finalizeRound(
        state: BurracoGameState,
        closingPlayerId: String?,
        endedByEmptyDeck: Boolean
    ): BurracoGameState {
        val (summary, updatedIndividualScores) = ScoringCalculator.calculateRoundSummary(
            state = state,
            closingPlayerId = closingPlayerId,
            endedByEmptyDeck = endedByEmptyDeck
        )

        val updatedTeams = if (state.mode == GameMode.THREE_PLAYERS) {
            state.teams
        } else {
            state.teams.map { team ->
                val delta = summary.entries.first { it.teamOrPlayerId == team.teamId }.awardedPoints
                team.copy(matchScore = team.matchScore + delta)
            }
        }

        val endReason = if (endedByEmptyDeck) {
            "Mazzo terminato: smazzata conclusa senza chiusura."
        } else {
            val winner = state.players.firstOrNull { it.playerId == closingPlayerId }?.name.orEmpty()
            "$winner ha chiuso la smazzata ${state.roundNumber}!"
        }

        return state.copy(
            teams = updatedTeams,
            individualScores = updatedIndividualScores,
            phase = if (summary.matchFinished) TurnPhase.MATCH_OVER else TurnPhase.ROUND_OVER,
            lastRoundSummary = summary,
            lastActionSummary = endReason
        )
    }

    private fun resolveCardsFromHand(hand: List<Card>, cardIds: List<Int>): List<Card>? {
        if (cardIds.distinct().size != cardIds.size) return null
        val byId = hand.associateBy { it.id }
        val result = ArrayList<Card>(cardIds.size)
        for (id in cardIds) {
            val card = byId[id] ?: return null
            result.add(card)
        }
        return result
    }

    private fun buildMeldSummary(playerName: String, meld: Meld, isNew: Boolean): String {
        val base = if (isNew) {
            "$playerName ha calato ${meld.cards.size} carte"
        } else {
            "$playerName ha attaccato carte a un gioco (${meld.cards.size})"
        }
        return if (meld.burracoType != BurracoType.NONE) {
            "$base — Burraco ${meld.burracoType.italianLabel}!"
        } else base
    }

    fun canCloseWithCard(state: BurracoGameState, playerId: String, cardId: Int): Boolean {
        val hand = state.handOf(playerId)
        if (hand.size != 1 || hand.first().id != cardId) return false
        val team = state.teamOf(playerId)
        if (!team.tookPot) return false
        if (hand.first().isWildcard) return false
        return team.melds.any { it.burracoType != BurracoType.NONE }
    }
}
