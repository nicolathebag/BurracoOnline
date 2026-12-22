package com.example.burracoonline.shared

import com.example.burracoonline.shared.engine.MeldValidator
import com.example.burracoonline.shared.model.BurracoType
import com.example.burracoonline.shared.model.Card
import com.example.burracoonline.shared.model.MeldType
import com.example.burracoonline.shared.model.Rank
import com.example.burracoonline.shared.model.Suit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class MeldValidatorTest {

    private var nextId = 1
    private fun card(rank: Rank, suit: Suit? = Suit.HEARTS, deck: Int = 0): Card =
        Card(id = nextId++, deckIndex = deck, suit = if (rank == Rank.JOKER) null else suit, rank = rank)

    @Test
    fun `validates clean run and ace high low`() {
        val lowAceRun = listOf(card(Rank.ACE), card(Rank.TWO), card(Rank.THREE))
        val resLow = MeldValidator.validate(lowAceRun)
        assertNotNull(resLow)
        assertEquals(MeldType.RUN, resLow!!.type)
        assertEquals(BurracoType.NONE, resLow.burracoType)

        val highAceRun = listOf(card(Rank.QUEEN), card(Rank.KING), card(Rank.ACE))
        val resHigh = MeldValidator.validate(highAceRun)
        assertNotNull(resHigh)
        assertEquals(MeldType.RUN, resHigh!!.type)
        assertEquals(Rank.ACE, resHigh.orderedCards.last().rank)
    }

    @Test
    fun `rejects wrap around king ace two`() {
        val wrap = listOf(
            card(Rank.QUEEN),
            card(Rank.KING),
            card(Rank.ACE),
            card(Rank.TWO),
            card(Rank.THREE)
        )
        assertNull(MeldValidator.validate(wrap))
    }

    @Test
    fun `classifies clean semi clean and dirty burraco runs`() {
        val clean = listOf(
            card(Rank.THREE, Suit.SPADES),
            card(Rank.FOUR, Suit.SPADES),
            card(Rank.FIVE, Suit.SPADES),
            card(Rank.SIX, Suit.SPADES),
            card(Rank.SEVEN, Suit.SPADES),
            card(Rank.EIGHT, Suit.SPADES),
            card(Rank.NINE, Suit.SPADES)
        )
        assertEquals(BurracoType.CLEAN, MeldValidator.validate(clean)!!.burracoType)

        val naturalTwoClean = listOf(
            card(Rank.ACE, Suit.CLUBS),
            card(Rank.TWO, Suit.CLUBS),
            card(Rank.THREE, Suit.CLUBS),
            card(Rank.FOUR, Suit.CLUBS),
            card(Rank.FIVE, Suit.CLUBS),
            card(Rank.SIX, Suit.CLUBS),
            card(Rank.SEVEN, Suit.CLUBS)
        )
        assertEquals(BurracoType.CLEAN, MeldValidator.validate(naturalTwoClean)!!.burracoType)

        val dirty = listOf(
            card(Rank.THREE, Suit.SPADES),
            card(Rank.FOUR, Suit.SPADES),
            card(Rank.JOKER),
            card(Rank.SIX, Suit.SPADES),
            card(Rank.SEVEN, Suit.SPADES),
            card(Rank.EIGHT, Suit.SPADES),
            card(Rank.NINE, Suit.SPADES)
        )
        assertEquals(BurracoType.DIRTY, MeldValidator.validate(dirty)!!.burracoType)

        val semiClean = clean + card(Rank.TWO, Suit.DIAMONDS)
        assertEquals(BurracoType.SEMI_CLEAN, MeldValidator.validate(semiClean)!!.burracoType)
    }

    @Test
    fun `shifts wildcard when natural card fills gap`() {
        val withGap = listOf(
            card(Rank.FOUR, Suit.DIAMONDS),
            card(Rank.JOKER),
            card(Rank.SIX, Suit.DIAMONDS),
            card(Rank.SEVEN, Suit.DIAMONDS)
        )
        val initial = MeldValidator.validate(withGap)!!
        assertEquals(Rank.JOKER, initial.orderedCards[1].rank)

        val shifted = MeldValidator.validate(initial.orderedCards + card(Rank.FIVE, Suit.DIAMONDS), MeldType.RUN)!!
        assertEquals(listOf(Rank.FOUR, Rank.FIVE, Rank.SIX, Rank.SEVEN, Rank.JOKER), shifted.orderedCards.map { it.rank })
    }

    @Test
    fun `validates sets with duplicate suits and rejects two wildcards`() {
        val setWithDupSuit = listOf(
            card(Rank.KING, Suit.HEARTS, deck = 0),
            card(Rank.KING, Suit.HEARTS, deck = 1),
            card(Rank.KING, Suit.SPADES, deck = 0)
        )
        val validated = MeldValidator.validate(setWithDupSuit)
        assertNotNull(validated)
        assertEquals(MeldType.SET, validated!!.type)

        val twoWilds = listOf(
            card(Rank.KING, Suit.HEARTS),
            card(Rank.KING, Suit.SPADES),
            card(Rank.JOKER),
            card(Rank.TWO, Suit.CLUBS)
        )
        assertNull(MeldValidator.validate(twoWilds))
    }

    @Test
    fun `validates all twos set as clean burraco`() {
        val sevenTwos = listOf(
            card(Rank.TWO, Suit.HEARTS, 0),
            card(Rank.TWO, Suit.HEARTS, 1),
            card(Rank.TWO, Suit.DIAMONDS, 0),
            card(Rank.TWO, Suit.DIAMONDS, 1),
            card(Rank.TWO, Suit.CLUBS, 0),
            card(Rank.TWO, Suit.CLUBS, 1),
            card(Rank.TWO, Suit.SPADES, 0)
        )
        val res = MeldValidator.validate(sevenTwos)
        assertNotNull(res)
        assertEquals(MeldType.SET, res!!.type)
        assertEquals(BurracoType.CLEAN, res.burracoType)
    }
}
