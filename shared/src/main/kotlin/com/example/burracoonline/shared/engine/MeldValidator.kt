package com.example.burracoonline.shared.engine

import com.example.burracoonline.shared.model.BurracoType
import com.example.burracoonline.shared.model.Card
import com.example.burracoonline.shared.model.MeldType
import com.example.burracoonline.shared.model.Rank
import com.example.burracoonline.shared.model.Suit

data class ValidatedMeld(
    val type: MeldType,
    val suit: Suit?,
    val orderedCards: List<Card>,
    val burracoType: BurracoType
)

object MeldValidator {

    fun validate(cards: List<Card>, preferredType: MeldType? = null): ValidatedMeld? {
        if (cards.size < 3) return null
        if (cards.distinctBy { it.id }.size != cards.size) return null

        return when (preferredType) {
            MeldType.RUN -> validateRun(cards)
            MeldType.SET -> validateSet(cards)
            null -> {
                val run = validateRun(cards)
                val set = validateSet(cards)
                when {
                    run != null && set != null -> if (run.burracoType.bonusPoints >= set.burracoType.bonusPoints) run else set
                    run != null -> run
                    else -> set
                }
            }
        }
    }

    fun validateSet(cards: List<Card>): ValidatedMeld? {
        if (cards.size < 3) return null

        val jokers = cards.filter { it.isJoker }
        val twos = cards.filter { it.isPinella }
        val naturals = cards.filter { !it.isWildcard }

        // Special case: set of all 2s (pinelle) + optional 1 joker
        if (naturals.isEmpty()) {
            if (twos.isEmpty() || jokers.size > 1) return null
            val ordered = twos.sortedWith(compareBy({ it.suit?.ordinal ?: 99 }, { it.id })) + jokers
            val burracoType = classifySetBurraco(totalSize = ordered.size, wildcardCount = jokers.size)
            return ValidatedMeld(
                type = MeldType.SET,
                suit = null,
                orderedCards = ordered,
                burracoType = burracoType
            )
        }

        // Regular set: all naturals share identical rank, at most 1 wildcard (Joker or 2)
        val targetRank = naturals.first().rank
        if (naturals.any { it.rank != targetRank }) return null

        val wildcards = jokers + twos
        if (wildcards.size > 1) return null

        val ordered = naturals.sortedWith(compareBy({ it.suit?.ordinal ?: 99 }, { it.id })) + wildcards
        val burracoType = classifySetBurraco(totalSize = ordered.size, wildcardCount = wildcards.size)
        return ValidatedMeld(
            type = MeldType.SET,
            suit = null,
            orderedCards = ordered,
            burracoType = burracoType
        )
    }

    fun validateRun(cards: List<Card>): ValidatedMeld? {
        if (cards.size < 3) return null

        val nonJokers = cards.filter { !it.isJoker }
        val nonWildcards = cards.filter { !it.isWildcard }

        // Need at least 2 non-wildcard cards to establish a run cleanly (and to know the suit)
        if (nonWildcards.isEmpty()) return null

        val suit = nonWildcards.first().suit ?: return null
        if (nonWildcards.any { it.suit != suit }) return null

        val jokers = cards.filter { it.isJoker }
        val sameSuitTwos = nonJokers.filter { it.isPinella && it.suit == suit }
        val otherSuitTwos = nonJokers.filter { it.isPinella && it.suit != suit }

        // We can try using 0 or 1 same-suit Two as a NATURAL 2 in position 2.
        // Any remaining Twos + Jokers act as wildcard substitutes.
        val naturalTwoCandidates = if (sameSuitTwos.isNotEmpty()) listOf(true, false) else listOf(false)

        var bestResult: ValidatedMeld? = null

        for (useNaturalTwo in naturalTwoCandidates) {
            val naturalTwo = if (useNaturalTwo) sameSuitTwos.first() else null
            val extraSameSuitTwos = if (useNaturalTwo) sameSuitTwos.drop(1) else sameSuitTwos
            val wildcards = jokers + otherSuitTwos + extraSameSuitTwos

            if (wildcards.size > 1) continue

            val naturals = if (naturalTwo != null) nonWildcards + naturalTwo else nonWildcards
            val candidate = tryBuildRun(suit = suit, naturals = naturals, wildcard = wildcards.firstOrNull())
            if (candidate != null) {
                if (bestResult == null || isBetterRun(candidate, bestResult)) {
                    bestResult = candidate
                }
            }
        }

        return bestResult
    }

    private fun tryBuildRun(suit: Suit, naturals: List<Card>, wildcard: Card?): ValidatedMeld? {
        val aces = naturals.filter { it.rank == Rank.ACE }
        val others = naturals.filter { it.rank != Rank.ACE }

        // Duplicate non-ace natural ranks are invalid in a single run
        if (others.distinctBy { it.rank }.size != others.size) return null
        // At most two Aces (one low at 1, one high at 14)
        if (aces.size > 2) return null

        // Determine possible assignments for Aces (1 = low, 14 = high)
        val aceConfigs: List<List<Pair<Int, Card>>> = when (aces.size) {
            0 -> listOf(emptyList())
            1 -> listOf(
                listOf(1 to aces[0]),
                listOf(14 to aces[0])
            )
            2 -> listOf(
                listOf(1 to aces[0], 14 to aces[1])
            )
            else -> return null
        }

        var best: ValidatedMeld? = null

        for (acePositions in aceConfigs) {
            val positioned = (others.map { it.rank.order to it } + acePositions)
                .sortedBy { it.first }
            val posMap = positioned.associate { it.first to it.second }
            if (posMap.size != positioned.size) continue

            val positions = posMap.keys.sorted()
            val minPos = positions.first()
            val maxPos = positions.last()
            val internalGaps = (minPos..maxPos).filter { it !in posMap }

            val orderedCards: List<Card>
            val wildcardIndex: Int?

            if (wildcard == null) {
                if (internalGaps.isNotEmpty()) continue
                orderedCards = (minPos..maxPos).map { posMap.getValue(it) }
                wildcardIndex = null
            } else {
                when (internalGaps.size) {
                    1 -> {
                        val gap = internalGaps.first()
                        orderedCards = (minPos..maxPos).map { pos ->
                            if (pos == gap) wildcard else posMap.getValue(pos)
                        }
                        wildcardIndex = gap - minPos
                    }
                    0 -> {
                        // Prefer placing wildcard on the high end (e.g., 5-6-7-★ or A-2-3-★),
                        // or low end if maxPos == 14 (e.g., ★-Q-K-A) so we don't exceed Ace high.
                        if (maxPos < 14) {
                            orderedCards = (minPos..maxPos).map { posMap.getValue(it) } + wildcard
                            wildcardIndex = orderedCards.lastIndex
                        } else if (minPos > 1) {
                            orderedCards = listOf(wildcard) + (minPos..maxPos).map { posMap.getValue(it) }
                            wildcardIndex = 0
                        } else {
                            // Span already 1..14 (all 14 slots full) -> cannot add a wildcard
                            continue
                        }
                    }
                    else -> continue
                }
            }

            if (orderedCards.size < 3) continue
            val burracoType = classifyRunBurraco(orderedCards.size, wildcardIndex)
            val candidate = ValidatedMeld(
                type = MeldType.RUN,
                suit = suit,
                orderedCards = orderedCards,
                burracoType = burracoType
            )
            if (best == null || isBetterRun(candidate, best)) {
                best = candidate
            }
        }

        return best
    }

    private fun classifySetBurraco(totalSize: Int, wildcardCount: Int): BurracoType = when {
        totalSize < 7 -> BurracoType.NONE
        wildcardCount == 0 -> BurracoType.CLEAN
        totalSize >= 8 && wildcardCount == 1 -> BurracoType.SEMI_CLEAN
        else -> BurracoType.DIRTY
    }

    private fun classifyRunBurraco(totalSize: Int, wildcardIndex: Int?): BurracoType = when {
        totalSize < 7 -> BurracoType.NONE
        wildcardIndex == null -> BurracoType.CLEAN
        totalSize >= 8 && (wildcardIndex >= 7 || (totalSize - 1 - wildcardIndex) >= 7) -> BurracoType.SEMI_CLEAN
        else -> BurracoType.DIRTY
    }

    private fun isBetterRun(candidate: ValidatedMeld, current: ValidatedMeld): Boolean {
        if (candidate.burracoType.bonusPoints != current.burracoType.bonusPoints) {
            return candidate.burracoType.bonusPoints > current.burracoType.bonusPoints
        }
        return candidate.orderedCards.size > current.orderedCards.size
    }
}
