package com.example.burracoonline.shared.model

import kotlinx.serialization.Serializable

@Serializable
enum class GameMode(val playerCount: Int, val displayName: String, val shortName: String) {
    ONE_VS_ONE(2, "1 vs 1", "1v1"),
    TWO_VS_TWO(4, "2 vs 2", "2v2"),
    THREE_PLAYERS(3, "3 Giocatori (FIBUR 18+11)", "3P")
}

@Serializable
enum class TurnPhase {
    WAITING_DRAW,
    PLAYING,
    ROUND_OVER,
    MATCH_OVER
}

@Serializable
enum class MeldType {
    SET,
    RUN
}

@Serializable
enum class BurracoType(val bonusPoints: Int, val italianLabel: String) {
    NONE(0, ""),
    DIRTY(100, "Sporco"),
    SEMI_CLEAN(150, "Semipulito"),
    CLEAN(200, "Pulito")
}

@Serializable
data class Meld(
    val id: String,
    val ownerTeamId: String,
    val type: MeldType,
    val suit: Suit? = null,
    val cards: List<Card>,
    val burracoType: BurracoType = BurracoType.NONE
)

@Serializable
data class PlayerSeat(
    val playerId: String,
    val name: String,
    val seatIndex: Int,
    val teamId: String,
    val isBot: Boolean = false,
    val connected: Boolean = true,
    val elo: Int = 1200,
    val avatarUrl: String? = null
)

@Serializable
data class TeamState(
    val teamId: String,
    val name: String,
    val memberIds: List<String>,
    val melds: List<Meld> = emptyList(),
    val tookPot: Boolean = false,
    val matchScore: Int = 0
)

@Serializable
data class Pot(
    val id: String,
    val cards: List<Card>
)

@Serializable
data class RoundScoreEntry(
    val teamOrPlayerId: String,
    val label: String,
    val closureBonus: Int,
    val burracoBonus: Int,
    val meldCardPoints: Int,
    val handPenalty: Int,
    val noPotPenalty: Int,
    val rawTeamTotal: Int,
    val awardedPoints: Int,
    val isAlliedSplit: Boolean = false
)

@Serializable
data class RoundScoreSummary(
    val roundNumber: Int,
    val closedByPlayerName: String?,
    val endedByEmptyDeck: Boolean,
    val entries: List<RoundScoreEntry>,
    val matchFinished: Boolean,
    val winnerName: String?
)

@Serializable
data class BurracoGameState(
    val matchId: String,
    val mode: GameMode,
    val targetScore: Int,
    val roundNumber: Int,
    val startingPlayerIndex: Int,
    val players: List<PlayerSeat>,
    val hands: Map<String, List<Card>>,
    val drawPile: List<Card>,
    val discardPile: List<Card>,
    val pots: List<Pot>,
    val teams: List<TeamState>,
    val currentPlayerIndex: Int,
    val phase: TurnPhase,
    val drewSingleDiscardCardId: Int? = null,
    val threePlayerSoloPlayerId: String? = null,
    val individualScores: Map<String, Int> = emptyMap(),
    val nextMeldSequence: Int = 1,
    val showAllDiscards: Boolean = false,
    val lastActionSummary: String = "",
    val lastRoundSummary: RoundScoreSummary? = null
) {
    val currentPlayer: PlayerSeat get() = players[currentPlayerIndex]

    fun teamOf(playerId: String): TeamState {
        val seat = players.first { it.playerId == playerId }
        return teams.first { it.teamId == seat.teamId }
    }

    fun handOf(playerId: String): List<Card> = hands[playerId].orEmpty()

    fun toClientView(viewerPlayerId: String, turnSecondsRemaining: Int = 60): ClientGameState {
        val viewerSeat = players.firstOrNull { it.playerId == viewerPlayerId }
        val viewerHand = if (viewerSeat != null) hands[viewerPlayerId].orEmpty() else emptyList()
        return ClientGameState(
            matchId = matchId,
            mode = mode,
            targetScore = targetScore,
            roundNumber = roundNumber,
            viewerPlayerId = viewerPlayerId,
            myHand = viewerHand,
            players = players.map { seat ->
                ClientPlayerView(
                    playerId = seat.playerId,
                    name = seat.name,
                    seatIndex = seat.seatIndex,
                    teamId = seat.teamId,
                    cardCount = hands[seat.playerId]?.size ?: 0,
                    isBot = seat.isBot,
                    connected = seat.connected,
                    individualScore = individualScores[seat.playerId] ?: 0,
                    elo = seat.elo,
                    avatarUrl = seat.avatarUrl
                )
            },
            drawPileCount = drawPile.size,
            discardPile = if (showAllDiscards) discardPile else discardPile.takeLast(1),
            discardPileCount = discardPile.size,
            showAllDiscards = showAllDiscards,
            remainingPotSizes = pots.map { it.cards.size },
            teams = teams,
            currentPlayerId = currentPlayer.playerId,
            phase = phase,
            drewSingleDiscardCardId = if (currentPlayer.playerId == viewerPlayerId) drewSingleDiscardCardId else null,
            threePlayerSoloPlayerId = threePlayerSoloPlayerId,
            individualScores = individualScores,
            turnSecondsRemaining = turnSecondsRemaining,
            lastActionSummary = lastActionSummary,
            lastRoundSummary = lastRoundSummary
        )
    }
}

@Serializable
data class ClientPlayerView(
    val playerId: String,
    val name: String,
    val seatIndex: Int,
    val teamId: String,
    val cardCount: Int,
    val isBot: Boolean,
    val connected: Boolean,
    val individualScore: Int,
    val elo: Int = 1200,
    val avatarUrl: String? = null
)

@Serializable
data class ClientGameState(
    val matchId: String,
    val mode: GameMode,
    val targetScore: Int,
    val roundNumber: Int,
    val viewerPlayerId: String,
    val myHand: List<Card>,
    val players: List<ClientPlayerView>,
    val drawPileCount: Int,
    val discardPile: List<Card>,
    val discardPileCount: Int = discardPile.size,
    val showAllDiscards: Boolean = false,
    val remainingPotSizes: List<Int>,
    val teams: List<TeamState>,
    val currentPlayerId: String,
    val phase: TurnPhase,
    val drewSingleDiscardCardId: Int? = null,
    val threePlayerSoloPlayerId: String? = null,
    val individualScores: Map<String, Int> = emptyMap(),
    val turnSecondsRemaining: Int = 60,
    val lastActionSummary: String = "",
    val lastRoundSummary: RoundScoreSummary? = null
) {
    val isMyTurn: Boolean get() = currentPlayerId == viewerPlayerId
    val me: ClientPlayerView? get() = players.firstOrNull { it.playerId == viewerPlayerId }
    val myTeam: TeamState? get() = me?.let { seat -> teams.firstOrNull { it.teamId == seat.teamId } }
}
