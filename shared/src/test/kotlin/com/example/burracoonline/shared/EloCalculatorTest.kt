package com.example.burracoonline.shared

import com.example.burracoonline.shared.engine.EloCalculator
import com.example.burracoonline.shared.model.GameMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EloCalculatorTest {

    @Test
    fun `1v1 equal rating win and loss are symmetric`() {
        val deltas = EloCalculator.calculateMatchDeltas(
            mode = GameMode.ONE_VS_ONE,
            finalScoresByPlayer = mapOf("a" to 1050, "b" to 800),
            teamByPlayer = mapOf("a" to "t0", "b" to "t1"),
            teamScores = mapOf("t0" to 1050, "t1" to 800),
            currentElos = mapOf("a" to 1200, "b" to 1200),
            gamesPlayedByPlayer = mapOf("a" to 0, "b" to 0),
            isBotByPlayer = mapOf("a" to false, "b" to false)
        )
        assertEquals(true to 20, deltas["a"])
        assertEquals(false to -20, deltas["b"])
    }

    @Test
    fun `upset win grants more elo than expected win`() {
        val upset = EloCalculator.calculateMatchDeltas(
            mode = GameMode.ONE_VS_ONE,
            finalScoresByPlayer = mapOf("underdog" to 1100, "fav" to 700),
            teamByPlayer = mapOf("underdog" to "t0", "fav" to "t1"),
            teamScores = mapOf("t0" to 1100, "t1" to 700),
            currentElos = mapOf("underdog" to 1000, "fav" to 1400),
            gamesPlayedByPlayer = mapOf("underdog" to 25, "fav" to 25),
            isBotByPlayer = mapOf("underdog" to false, "fav" to false)
        )
        val expectedWin = EloCalculator.calculateMatchDeltas(
            mode = GameMode.ONE_VS_ONE,
            finalScoresByPlayer = mapOf("underdog" to 700, "fav" to 1100),
            teamByPlayer = mapOf("underdog" to "t0", "fav" to "t1"),
            teamScores = mapOf("t0" to 700, "t1" to 1100),
            currentElos = mapOf("underdog" to 1000, "fav" to 1400),
            gamesPlayedByPlayer = mapOf("underdog" to 25, "fav" to 25),
            isBotByPlayer = mapOf("underdog" to false, "fav" to false)
        )
        assertTrue(upset.getValue("underdog").second > expectedWin.getValue("fav").second)
    }

    @Test
    fun `2v2 uses team average elo and awards both partners`() {
        val deltas = EloCalculator.calculateMatchDeltas(
            mode = GameMode.TWO_VS_TWO,
            finalScoresByPlayer = mapOf("p0" to 1200, "p1" to 900, "p2" to 1200, "p3" to 900),
            teamByPlayer = mapOf("p0" to "t0", "p2" to "t0", "p1" to "t1", "p3" to "t1"),
            teamScores = mapOf("t0" to 1200, "t1" to 900),
            currentElos = mapOf("p0" to 1200, "p2" to 1200, "p1" to 1200, "p3" to 1200),
            gamesPlayedByPlayer = mapOf("p0" to 30, "p2" to 30, "p1" to 30, "p3" to 30),
            isBotByPlayer = mapOf("p0" to false, "p2" to false, "p1" to false, "p3" to false)
        )
        assertEquals(true to 12, deltas["p0"])
        assertEquals(true to 12, deltas["p2"])
        assertEquals(false to -12, deltas["p1"])
        assertEquals(false to -12, deltas["p3"])
    }

    @Test
    fun `3p awards positive to first and negative to last`() {
        val deltas = EloCalculator.calculateMatchDeltas(
            mode = GameMode.THREE_PLAYERS,
            finalScoresByPlayer = mapOf("p0" to 1100, "p1" to 850, "p2" to 400),
            teamByPlayer = mapOf("p0" to "t0", "p1" to "t1", "p2" to "t2"),
            teamScores = emptyMap(),
            currentElos = mapOf("p0" to 1200, "p1" to 1200, "p2" to 1200),
            gamesPlayedByPlayer = mapOf("p0" to 5, "p1" to 5, "p2" to 5),
            isBotByPlayer = mapOf("p0" to false, "p1" to false, "p2" to false)
        )
        assertTrue(deltas.getValue("p0").first)
        assertTrue(deltas.getValue("p0").second > 0)
        assertEquals(0, deltas.getValue("p1").second)
        assertTrue(!deltas.getValue("p2").first)
        assertTrue(deltas.getValue("p2").second < 0)
    }

    @Test
    fun `bot match uses reduced k factor and excludes bots from result`() {
        val deltas = EloCalculator.calculateMatchDeltas(
            mode = GameMode.ONE_VS_ONE,
            finalScoresByPlayer = mapOf("human" to 1050, "bot" to 700),
            teamByPlayer = mapOf("human" to "t0", "bot" to "t1"),
            teamScores = mapOf("t0" to 1050, "t1" to 700),
            currentElos = mapOf("human" to 1200, "bot" to 1100),
            gamesPlayedByPlayer = mapOf("human" to 2, "bot" to 0),
            isBotByPlayer = mapOf("human" to false, "bot" to true)
        )
        assertTrue(deltas.containsKey("human"))
        assertTrue(!deltas.containsKey("bot"))
        assertTrue(deltas.getValue("human").second in 1..10)
    }
}
