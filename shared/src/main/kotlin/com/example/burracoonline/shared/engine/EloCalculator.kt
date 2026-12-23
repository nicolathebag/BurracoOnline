package com.example.burracoonline.shared.engine

import com.example.burracoonline.shared.model.GameMode
import kotlin.math.pow
import kotlin.math.roundToInt

object EloCalculator {
    const val INITIAL_ELO = 1200
    const val BOT_ELO = 1100
    const val MIN_ELO = 100

    fun expectedScore(ratingA: Double, ratingB: Double): Double =
        1.0 / (1.0 + 10.0.pow((ratingB - ratingA) / 400.0))

    fun kFactor(gamesPlayed: Int, isBotMatch: Boolean): Double = when {
        isBotMatch -> 10.0
        gamesPlayed < 20 -> 40.0
        else -> 24.0
    }

    /**
     * Returns a map of human `playerId -> (won, eloDelta)`.
     */
    fun calculateMatchDeltas(
        mode: GameMode,
        finalScoresByPlayer: Map<String, Int>,
        teamByPlayer: Map<String, String>,
        teamScores: Map<String, Int>,
        currentElos: Map<String, Int>,
        gamesPlayedByPlayer: Map<String, Int>,
        isBotByPlayer: Map<String, Boolean>
    ): Map<String, Pair<Boolean, Int>> {
        val playerIds = finalScoresByPlayer.keys.ifEmpty { teamByPlayer.keys }
        val isBotMatch = playerIds.any { isBotByPlayer[it] == true }
        val result = mutableMapOf<String, Pair<Boolean, Int>>()

        if (mode == GameMode.THREE_PLAYERS) {
            val maxScore = playerIds.maxOfOrNull { finalScoresByPlayer[it] ?: 0 } ?: 0
            for (playerId in playerIds) {
                if (isBotByPlayer[playerId] == true) continue
                val myScore = finalScoresByPlayer[playerId] ?: 0
                val myElo = (currentElos[playerId] ?: INITIAL_ELO).toDouble()
                val k = kFactor(gamesPlayedByPlayer[playerId] ?: 0, isBotMatch)

                var scoreSum = 0.0
                for (otherId in playerIds) {
                    if (otherId == playerId) continue
                    val otherScore = finalScoresByPlayer[otherId] ?: 0
                    val otherElo = (currentElos[otherId] ?: if (isBotByPlayer[otherId] == true) BOT_ELO else INITIAL_ELO).toDouble()
                    val actual = when {
                        myScore > otherScore -> 1.0
                        myScore < otherScore -> 0.0
                        else -> 0.5
                    }
                    scoreSum += (actual - expectedScore(myElo, otherElo))
                }
                val delta = ((k / 2.0) * scoreSum).roundToInt()
                result[playerId] = (myScore == maxScore) to delta
            }
            return result
        }

        // 1v1 and 2v2 team-based ELO
        val teamMembers = teamByPlayer.entries.groupBy({ it.value }, { it.key })
        val maxTeamScore = teamScores.values.maxOrNull() ?: 0

        for ((teamId, members) in teamMembers) {
            val myTeamScore = teamScores[teamId] ?: 0
            val opponentTeams = teamMembers.keys.filter { it != teamId }
            val oppTeamId = opponentTeams.firstOrNull() ?: continue
            val oppTeamScore = teamScores[oppTeamId] ?: 0
            val oppMembers = teamMembers[oppTeamId].orEmpty()

            val myAvgElo = members.map {
                (currentElos[it] ?: if (isBotByPlayer[it] == true) BOT_ELO else INITIAL_ELO).toDouble()
            }.average()
            val oppAvgElo = oppMembers.map {
                (currentElos[it] ?: if (isBotByPlayer[it] == true) BOT_ELO else INITIAL_ELO).toDouble()
            }.average()

            val actual = when {
                myTeamScore > oppTeamScore -> 1.0
                myTeamScore < oppTeamScore -> 0.0
                else -> 0.5
            }
            val expected = expectedScore(myAvgElo, oppAvgElo)
            val won = myTeamScore == maxTeamScore && myTeamScore >= oppTeamScore

            for (playerId in members) {
                if (isBotByPlayer[playerId] == true) continue
                val k = kFactor(gamesPlayedByPlayer[playerId] ?: 0, isBotMatch)
                val delta = (k * (actual - expected)).roundToInt()
                result[playerId] = won to delta
            }
        }
        return result
    }
}
