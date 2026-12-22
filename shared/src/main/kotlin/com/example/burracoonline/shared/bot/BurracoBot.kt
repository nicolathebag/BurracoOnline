package com.example.burracoonline.shared.bot

import com.example.burracoonline.shared.engine.BurracoEngine
import com.example.burracoonline.shared.engine.GameAction
import com.example.burracoonline.shared.engine.MeldValidator
import com.example.burracoonline.shared.model.BurracoGameState
import com.example.burracoonline.shared.model.Card
import com.example.burracoonline.shared.model.Rank
import com.example.burracoonline.shared.model.Suit
import com.example.burracoonline.shared.model.TurnPhase

object BurracoBot {

    fun chooseNextAction(state: BurracoGameState, botPlayerId: String): GameAction {
        return when (state.phase) {
            TurnPhase.WAITING_DRAW -> chooseDrawAction(state, botPlayerId)
            TurnPhase.PLAYING -> choosePlayAction(state, botPlayerId)
            else -> GameAction.DrawFromDeck
        }
    }

    private fun chooseDrawAction(state: BurracoGameState, botPlayerId: String): GameAction {
        if (state.discardPile.isNotEmpty() && state.discardPile.size <= 4) {
            val hand = state.handOf(botPlayerId)
            val combined = hand + state.discardPile
            val team = state.teamOf(botPlayerId)

            val canAttach = state.discardPile.any { discarded ->
                team.melds.any { meld ->
                    MeldValidator.validate(meld.cards + discarded, preferredType = meld.type) != null
                }
            }
            if (canAttach) return GameAction.DrawDiscardPile

            val hasUsefulMeld = findBestNewMeld(combined, requireAtLeastOneFrom = state.discardPile.map { it.id }.toSet()) != null
            if (hasUsefulMeld) return GameAction.DrawDiscardPile
        }
        return GameAction.DrawFromDeck
    }

    private fun choosePlayAction(state: BurracoGameState, botPlayerId: String): GameAction {
        val hand = state.handOf(botPlayerId)
        val team = state.teamOf(botPlayerId)
        val mustKeepOneCard = team.tookPot
        val alreadyHasBurraco = team.melds.any { it.burracoType != com.example.burracoonline.shared.model.BurracoType.NONE }

        fun isLegalRemainingHand(remaining: List<Card>, hasBurracoAfter: Boolean): Boolean {
            if (!mustKeepOneCard) return true
            if (remaining.isEmpty()) return false
            if (remaining.size == 1) {
                val last = remaining.first()
                return hasBurracoAfter && !last.isWildcard && last.id != state.drewSingleDiscardCardId
            }
            return true
        }

        // 1. Try attaching a card to an existing team meld
        val sortedHand = hand.sortedBy { if (it.isWildcard) 1 else 0 }
        for (card in sortedHand) {
            if (card.isWildcard && team.melds.all { it.cards.size < 6 }) continue
            val remaining = hand.filterNot { it.id == card.id }
            for (meld in team.melds) {
                val validated = MeldValidator.validate(meld.cards + card, preferredType = meld.type)
                if (validated != null) {
                    val hasBurracoAfter = alreadyHasBurraco || validated.burracoType != com.example.burracoonline.shared.model.BurracoType.NONE
                    if (isLegalRemainingHand(remaining, hasBurracoAfter)) {
                        return GameAction.AddToMeld(meld.id, listOf(card.id))
                    }
                }
            }
        }

        // 2. Try playing a new valid meld
        val candidateMeld = findBestNewMeld(hand, requireAtLeastOneFrom = null)
        if (candidateMeld != null) {
            val candidateIds = candidateMeld.map { it.id }.toSet()
            val remaining = hand.filterNot { it.id in candidateIds }
            val validated = MeldValidator.validate(candidateMeld)
            val hasBurracoAfter = alreadyHasBurraco || (validated?.burracoType != com.example.burracoonline.shared.model.BurracoType.NONE)
            if (validated != null && isLegalRemainingHand(remaining, hasBurracoAfter)) {
                return GameAction.PlayNewMeld(candidateMeld.map { it.id })
            }
        }

        // 3. Discard
        return chooseDiscardAction(state, botPlayerId, hand)
    }

    private fun chooseDiscardAction(
        state: BurracoGameState,
        botPlayerId: String,
        hand: List<Card>
    ): GameAction {
        if (hand.size == 1) {
            return GameAction.Discard(hand.first().id)
        }

        val forbiddenId = state.drewSingleDiscardCardId
        val candidates = hand.filter { it.id != forbiddenId }.ifEmpty { hand }

        val bestDiscard = candidates.minByOrNull { card ->
            cardKeepScore(card, hand)
        } ?: candidates.first()

        return GameAction.Discard(bestDiscard.id)
    }

    private fun cardKeepScore(card: Card, hand: List<Card>): Int {
        if (card.isJoker) return 1000
        if (card.isPinella) return 800

        var score = 0
        val sameRankCount = hand.count { it.id != card.id && !it.isWildcard && it.rank == card.rank }
        score += sameRankCount * 35

        val sameSuit = hand.filter { it.id != card.id && !it.isWildcard && it.suit == card.suit }
        val cardOrder = card.rank.order
        for (other in sameSuit) {
            val diff = kotlin.math.abs(other.rank.order - cardOrder)
            val aceDiff = if (card.rank == Rank.ACE || other.rank == Rank.ACE) {
                val cPos = if (card.rank == Rank.ACE) 14 else cardOrder
                val oPos = if (other.rank == Rank.ACE) 14 else other.rank.order
                kotlin.math.abs(cPos - oPos)
            } else 99
            val bestDiff = minOf(diff, aceDiff)
            when (bestDiff) {
                1 -> score += 30
                2 -> score += 15
            }
        }

        // Slightly prefer discarding higher point-value lone cards to avoid hand penalty
        score -= card.pointValue / 2
        return score
    }

    private fun findBestNewMeld(
        hand: List<Card>,
        requireAtLeastOneFrom: Set<Int>?
    ): List<Card>? {
        val naturals = hand.filter { !it.isWildcard }
        val wildcards = hand.filter { it.isWildcard }
        var best: List<Card>? = null

        fun consider(cards: List<Card>) {
            if (cards.size < 3) return
            if (requireAtLeastOneFrom != null && cards.none { it.id in requireAtLeastOneFrom }) return
            if (MeldValidator.validate(cards) != null) {
                if (best == null || cards.size > best!!.size) {
                    best = cards
                }
            }
        }

        // Search natural runs by suit
        for (suit in Suit.entries) {
            val suitCards = naturals.filter { it.suit == suit }
                .distinctBy { it.rank }
                .sortedBy { it.rank.order }
            if (suitCards.size >= 3) {
                for (i in 0 until suitCards.size) {
                    val seq = mutableListOf(suitCards[i])
                    for (j in i + 1 until suitCards.size) {
                        if (suitCards[j].rank.order == seq.last().rank.order + 1) {
                            seq.add(suitCards[j])
                            if (seq.size >= 3) consider(seq.toList())
                        }
                    }
                }
            }
            // High ace sequence (Q-K-A, J-Q-K-A, ...)
            val ace = suitCards.firstOrNull { it.rank == Rank.ACE }
            if (ace != null) {
                val high = suitCards.filter { it.rank.order >= 11 }.sortedBy { it.rank.order }
                if (high.size >= 2) {
                    consider(high + ace)
                }
            }
            // 2 naturals + 1 wildcard run if gap <= 2
            if (wildcards.isNotEmpty() && suitCards.size >= 2) {
                val wc = wildcards.first()
                for (i in 0 until suitCards.size) {
                    for (j in i + 1 until suitCards.size) {
                        val gap = suitCards[j].rank.order - suitCards[i].rank.order
                        if (gap in 1..2) {
                            consider(listOf(suitCards[i], suitCards[j], wc))
                        }
                    }
                }
                if (ace != null) {
                    for (high in suitCards.filter { it.rank.order >= 12 }) {
                        consider(listOf(high, ace, wc))
                    }
                }
            }
        }

        // Search sets by rank (natural 3+)
        val byRank = naturals.groupBy { it.rank }
        for ((_, group) in byRank) {
            if (group.size >= 3) {
                consider(group)
            }
        }

        // Natural pair + wildcard (only for rank >= 8 or Ace to keep wildcards valuable)
        if (wildcards.isNotEmpty()) {
            val wc = wildcards.first()
            for ((rank, group) in byRank) {
                if (group.size == 2 && (rank == Rank.ACE || rank.order >= 8)) {
                    consider(group + wc)
                }
            }
        }

        return best
    }
}
