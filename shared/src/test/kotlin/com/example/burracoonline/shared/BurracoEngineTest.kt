package com.example.burracoonline.shared

import com.example.burracoonline.shared.bot.BurracoBot
import com.example.burracoonline.shared.engine.BurracoEngine
import com.example.burracoonline.shared.engine.EngineResult
import com.example.burracoonline.shared.engine.GameAction
import com.example.burracoonline.shared.model.BurracoGameState
import com.example.burracoonline.shared.model.BurracoType
import com.example.burracoonline.shared.model.Card
import com.example.burracoonline.shared.model.GameMode
import com.example.burracoonline.shared.model.Meld
import com.example.burracoonline.shared.model.MeldType
import com.example.burracoonline.shared.model.PlayerSeat
import com.example.burracoonline.shared.model.Rank
import com.example.burracoonline.shared.model.Suit
import com.example.burracoonline.shared.model.TurnPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class BurracoEngineTest {

    private fun seats(mode: GameMode): List<PlayerSeat> = (0 until mode.playerCount).map { idx ->
        PlayerSeat(
            playerId = "p$idx",
            name = "Player $idx",
            seatIndex = idx,
            teamId = "tmp_$idx",
            isBot = true
        )
    }

    @Test
    fun `three player setup creates 18 and 11 pots and merges allies when first pot is taken`() {
        var state = BurracoEngine.startMatch("m3", GameMode.THREE_PLAYERS, seats(GameMode.THREE_PLAYERS), random = Random(42))
        assertEquals(listOf(18, 11), state.pots.map { it.cards.size })
        assertEquals(3, state.teams.size)

        // Give p1 an existing meld before p0 takes the 18-card pot
        val p1Meld = Meld(
            id = "m_p1",
            ownerTeamId = state.teamOf("p1").teamId,
            type = MeldType.SET,
            cards = listOf(
                Card(501, 0, Suit.HEARTS, Rank.FOUR),
                Card(502, 0, Suit.SPADES, Rank.FOUR),
                Card(503, 0, Suit.CLUBS, Rank.FOUR)
            ),
            burracoType = BurracoType.NONE
        )
        val p0Cards = listOf(
            Card(601, 0, Suit.HEARTS, Rank.SEVEN),
            Card(602, 0, Suit.HEARTS, Rank.EIGHT),
            Card(603, 0, Suit.HEARTS, Rank.NINE)
        )
        state = state.copy(
            phase = TurnPhase.PLAYING,
            hands = state.hands + ("p0" to p0Cards),
            teams = state.teams.map {
                if (it.teamId == state.teamOf("p1").teamId) it.copy(melds = listOf(p1Meld)) else it
            }
        )

        // p0 plays all 3 cards on-the-fly -> gets 18-card pot, p1 and p2 merge!
        val result = BurracoEngine.applyAction(state, "p0", GameAction.PlayNewMeld(p0Cards.map { it.id }))
        assertTrue(result is EngineResult.Success)
        val after = (result as EngineResult.Success).state

        assertEquals("p0", after.threePlayerSoloPlayerId)
        assertEquals(18, after.handOf("p0").size)
        assertEquals(TurnPhase.PLAYING, after.phase)
        assertEquals(listOf(11), after.pots.map { it.cards.size })
        assertEquals(2, after.teams.size)

        val alliedTeam = after.teams.first { it.teamId == "team_allies" }
        assertEquals(setOf("p1", "p2"), alliedTeam.memberIds.toSet())
        assertEquals(1, alliedTeam.melds.size)
        assertEquals("team_allies", alliedTeam.melds.first().ownerTeamId)
    }

    @Test
    fun `blocks closure without burraco or with wildcard discard`() {
        var state = BurracoEngine.startMatch("m1", GameMode.ONE_VS_ONE, seats(GameMode.ONE_VS_ONE), random = Random(7))
        val closingCard = Card(701, 0, Suit.HEARTS, Rank.FIVE)
        val jokerCard = Card(702, 0, null, Rank.JOKER)
        val team0 = state.teamOf("p0")

        // Took pot, NO burraco yet
        state = state.copy(
            phase = TurnPhase.PLAYING,
            hands = state.hands + ("p0" to listOf(closingCard)),
            teams = state.teams.map { if (it.teamId == team0.teamId) it.copy(tookPot = true) else it }
        )
        assertTrue(BurracoEngine.applyAction(state, "p0", GameAction.Discard(closingCard.id)) is EngineResult.Error)

        // Has burraco, but tries closing with Joker
        val burraco = Meld(
            id = "b1",
            ownerTeamId = team0.teamId,
            type = MeldType.RUN,
            suit = Suit.SPADES,
            cards = listOf(
                Card(801, 0, Suit.SPADES, Rank.THREE),
                Card(802, 0, Suit.SPADES, Rank.FOUR),
                Card(803, 0, Suit.SPADES, Rank.FIVE),
                Card(804, 0, Suit.SPADES, Rank.SIX),
                Card(805, 0, Suit.SPADES, Rank.SEVEN),
                Card(806, 0, Suit.SPADES, Rank.EIGHT),
                Card(807, 0, Suit.SPADES, Rank.NINE)
            ),
            burracoType = BurracoType.CLEAN
        )
        state = state.copy(
            hands = state.hands + ("p0" to listOf(jokerCard)),
            teams = state.teams.map { if (it.teamId == team0.teamId) it.copy(melds = listOf(burraco)) else it }
        )
        assertTrue(BurracoEngine.applyAction(state, "p0", GameAction.Discard(jokerCard.id)) is EngineResult.Error)

        // Legal closure with normal card
        state = state.copy(hands = state.hands + ("p0" to listOf(closingCard)))
        val closed = BurracoEngine.applyAction(state, "p0", GameAction.Discard(closingCard.id))
        assertTrue(closed is EngineResult.Success)
        val finalState = (closed as EngineResult.Success).state
        assertTrue(finalState.phase == TurnPhase.ROUND_OVER || finalState.phase == TurnPhase.MATCH_OVER)
        assertNotNull(finalState.lastRoundSummary)
    }

    @Test
    fun `client view hides opponent hands`() {
        val state = BurracoEngine.startMatch("m2", GameMode.TWO_VS_TWO, seats(GameMode.TWO_VS_TWO), random = Random(99))
        val view = state.toClientView("p0")
        assertEquals(11, view.myHand.size)
        assertEquals(4, view.players.size)
        assertTrue(view.players.all { it.cardCount == 11 })
    }

    @Test
    fun `client view respects showAllDiscards table rule`() {
        val discards = listOf(
            Card(901, 0, Suit.HEARTS, Rank.FOUR),
            Card(902, 0, Suit.CLUBS, Rank.NINE),
            Card(903, 0, Suit.SPADES, Rank.KING)
        )
        val hiddenState = BurracoEngine.startMatch(
            "m_hidden",
            GameMode.ONE_VS_ONE,
            seats(GameMode.ONE_VS_ONE),
            showAllDiscards = false,
            random = Random(5)
        ).copy(discardPile = discards)
        val hiddenView = hiddenState.toClientView("p0")
        assertTrue(!hiddenView.showAllDiscards)
        assertEquals(1, hiddenView.discardPile.size)
        assertEquals(903, hiddenView.discardPile.first().id)
        assertEquals(3, hiddenView.discardPileCount)

        val visibleState = hiddenState.copy(showAllDiscards = true)
        val visibleView = visibleState.toClientView("p0")
        assertTrue(visibleView.showAllDiscards)
        assertEquals(3, visibleView.discardPile.size)
        assertEquals(3, visibleView.discardPileCount)
    }

    @Test
    fun `bots complete full rounds cleanly in all three modes`() {
        for (mode in GameMode.entries) {
            var state: BurracoGameState = BurracoEngine.startMatch(
                matchId = "sim_$mode",
                mode = mode,
                players = seats(mode),
                targetScore = 2005,
                random = Random(123 + mode.ordinal)
            )
            var steps = 0
            while (state.phase != TurnPhase.ROUND_OVER && state.phase != TurnPhase.MATCH_OVER && steps < 600) {
                val action = BurracoBot.chooseNextAction(state, state.currentPlayer.playerId)
                val result = BurracoEngine.applyAction(state, state.currentPlayer.playerId, action)
                assertTrue("Mode $mode step $steps failed for action $action: $result", result is EngineResult.Success)
                state = (result as EngineResult.Success).state
                steps++
            }
            assertTrue("Mode $mode did not finish within 600 steps", state.phase == TurnPhase.ROUND_OVER || state.phase == TurnPhase.MATCH_OVER)
            assertNotNull("Mode $mode should produce round summary", state.lastRoundSummary)
        }
    }
}
