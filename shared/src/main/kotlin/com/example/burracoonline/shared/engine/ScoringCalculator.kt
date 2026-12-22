package com.example.burracoonline.shared.engine

import com.example.burracoonline.shared.model.BurracoGameState
import com.example.burracoonline.shared.model.GameMode
import com.example.burracoonline.shared.model.RoundScoreEntry
import com.example.burracoonline.shared.model.RoundScoreSummary

object ScoringCalculator {

    fun calculateRoundSummary(
        state: BurracoGameState,
        closingPlayerId: String?,
        endedByEmptyDeck: Boolean
    ): Pair<RoundScoreSummary, Map<String, Int>> {
        val closingPlayer = closingPlayerId?.let { id -> state.players.firstOrNull { it.playerId == id } }
        val closingTeamId = if (!endedByEmptyDeck) closingPlayer?.teamId else null

        val updatedIndividualScores = state.individualScores.toMutableMap()
        val entries = mutableListOf<RoundScoreEntry>()

        for (team in state.teams) {
            val closureBonus = if (team.teamId == closingTeamId) 100 else 0
            val burracoBonus = team.melds.sumOf { it.burracoType.bonusPoints }
            val meldCardPoints = team.melds.sumOf { meld -> meld.cards.sumOf { it.pointValue } }
            val handPenalty = -team.memberIds.sumOf { memberId ->
                state.hands[memberId].orEmpty().sumOf { it.pointValue }
            }
            val noPotPenalty = if (!team.tookPot) -100 else 0
            val rawTeamTotal = closureBonus + burracoBonus + meldCardPoints + handPenalty + noPotPenalty

            val isAlliedSplit = state.mode == GameMode.THREE_PLAYERS && team.memberIds.size == 2
            val awardedPerEntry = if (isAlliedSplit) rawTeamTotal / 2 else rawTeamTotal

            if (state.mode == GameMode.THREE_PLAYERS) {
                for (memberId in team.memberIds) {
                    val memberName = state.players.first { it.playerId == memberId }.name
                    val newTotal = (updatedIndividualScores[memberId] ?: 0) + awardedPerEntry
                    updatedIndividualScores[memberId] = newTotal
                    entries.add(
                        RoundScoreEntry(
                            teamOrPlayerId = memberId,
                            label = if (isAlliedSplit) "$memberName (Alleato)" else "$memberName (Solo)",
                            closureBonus = closureBonus,
                            burracoBonus = burracoBonus,
                            meldCardPoints = meldCardPoints,
                            handPenalty = handPenalty,
                            noPotPenalty = noPotPenalty,
                            rawTeamTotal = rawTeamTotal,
                            awardedPoints = awardedPerEntry,
                            isAlliedSplit = isAlliedSplit
                        )
                    )
                }
            } else {
                entries.add(
                    RoundScoreEntry(
                        teamOrPlayerId = team.teamId,
                        label = team.name,
                        closureBonus = closureBonus,
                        burracoBonus = burracoBonus,
                        meldCardPoints = meldCardPoints,
                        handPenalty = handPenalty,
                        noPotPenalty = noPotPenalty,
                        rawTeamTotal = rawTeamTotal,
                        awardedPoints = rawTeamTotal,
                        isAlliedSplit = false
                    )
                )
            }
        }

        val (matchFinished, winnerName) = if (state.mode == GameMode.THREE_PLAYERS) {
            val topEntry = updatedIndividualScores.maxByOrNull { it.value }
            val finished = topEntry != null && topEntry.value >= state.targetScore
            val winner = if (finished) {
                state.players.firstOrNull { it.playerId == topEntry?.key }?.name
            } else null
            finished to winner
        } else {
            val teamScores = state.teams.map { team ->
                val delta = entries.first { it.teamOrPlayerId == team.teamId }.awardedPoints
                team to (team.matchScore + delta)
            }
            val top = teamScores.maxByOrNull { it.second }
            val finished = top != null && top.second >= state.targetScore
            val winner = if (finished) top?.first?.name else null
            finished to winner
        }

        val summary = RoundScoreSummary(
            roundNumber = state.roundNumber,
            closedByPlayerName = closingPlayer?.name,
            endedByEmptyDeck = endedByEmptyDeck,
            entries = entries,
            matchFinished = matchFinished,
            winnerName = winnerName
        )

        return summary to updatedIndividualScores
    }
}
