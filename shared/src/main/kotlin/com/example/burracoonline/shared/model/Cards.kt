package com.example.burracoonline.shared.model

import kotlinx.serialization.Serializable

@Serializable
enum class Suit(val symbol: String, val italianName: String, val isRed: Boolean) {
    HEARTS("♥", "Cuori", true),
    DIAMONDS("♦", "Quadri", true),
    CLUBS("♣", "Fiori", false),
    SPADES("♠", "Picche", false)
}

@Serializable
enum class Rank(val order: Int, val pointValue: Int, val symbol: String) {
    JOKER(0, 30, "★"),
    ACE(1, 15, "A"),
    TWO(2, 20, "2"),
    THREE(3, 5, "3"),
    FOUR(4, 5, "4"),
    FIVE(5, 5, "5"),
    SIX(6, 5, "6"),
    SEVEN(7, 5, "7"),
    EIGHT(8, 10, "8"),
    NINE(9, 10, "9"),
    TEN(10, 10, "10"),
    JACK(11, 10, "J"),
    QUEEN(12, 10, "Q"),
    KING(13, 10, "K");

    companion object {
        val standardRanks: List<Rank> = entries.filter { it != JOKER }
    }
}

@Serializable
data class Card(
    val id: Int,
    val deckIndex: Int,
    val suit: Suit?,
    val rank: Rank
) {
    val isJoker: Boolean get() = rank == Rank.JOKER
    val isPinella: Boolean get() = rank == Rank.TWO
    val isWildcard: Boolean get() = isJoker || isPinella
    val pointValue: Int get() = rank.pointValue

    fun shortLabel(): String = when {
        isJoker -> "Jolly"
        else -> "${rank.symbol}${suit?.symbol.orEmpty()}"
    }
}

object DeckFactory {
    fun createFullDeck(): List<Card> {
        val cards = ArrayList<Card>(108)
        var nextId = 0
        for (deckIndex in 0..1) {
            for (suit in Suit.entries) {
                for (rank in Rank.standardRanks) {
                    cards.add(Card(id = nextId++, deckIndex = deckIndex, suit = suit, rank = rank))
                }
            }
            // 2 Jokers per deck -> 4 Jokers total
            repeat(2) {
                cards.add(Card(id = nextId++, deckIndex = deckIndex, suit = null, rank = Rank.JOKER))
            }
        }
        return cards
    }
}
