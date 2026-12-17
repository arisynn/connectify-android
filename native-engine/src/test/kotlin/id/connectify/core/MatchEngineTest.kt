package id.connectify.core

import org.junit.Assert.*
import org.junit.Test

class MatchEngineTest {
    private val src = Pos(2, 3)
    private val dst = Pos(3, 3)
    private val swap = BoardAction.Swap(src, dst)
    private val three = "1332133 0021003 1102200 3321212 2301302 2002233 1012001"
    private val four = "2230032 2132033 3302320 1221200 1313103 2112212 1032321"
    private val five = "3211332 2322302 1102131 1221220 3201300 3113031 0013131"
    private val tee = "3001321 1230322 0332033 0321212 2212321 0012323 1100100"
    private val fiveAndTee = "1331103 2113011 2322022 3221223 3112012 1012211 2331233"
    private val dead = List(49) { (it / 7 * 2 + it % 7) % 4 }.joinToString("")

    private fun start(
        pattern: String = three, specials: Map<Int, String> = emptyMap(),
        obstacles: Map<Int, String> = emptyMap(), moves: Int = 20,
        target: Int = 100000, goal: String = "score", seed: Long = 99L
    ): MatchEngine {
        val cells = pattern.replace(" ", "").mapIndexed { i, c ->
            Tile(i + 1L, c.digitToInt(), special = specials[i].orEmpty(),
                obstacle = obstacles[i].orEmpty())
        }
        return MatchEngine(BoardState(Mode.MATCH3, 7, 7, cells, movesLeft = moves,
            goalLeft = target, goalKind = goal), seed)
    }

    private fun checkStable(s: BoardState) {
        assertEquals(s.rows * s.cols, s.cells.map { it!!.id }.distinct().size)
        fun color(i: Int): Int? = s.cells[i]!!.let {
            if (it.special == "rainbow" || it.obstacle !in listOf("", "ice")) null else it.color
        }
        for (i in s.cells.indices) {
            val c = color(i) ?: continue
            if (i % s.cols >= 2) assertFalse(color(i - 1) == c && color(i - 2) == c)
            if (i >= 2 * s.cols) assertFalse(color(i - s.cols) == c && color(i - 2 * s.cols) == c)
        }
    }

    @Test fun seedsAreReplayableAndHintsAreLegal() {
        var cascade = false
        for (level in listOf(1, 3, 5, 6, 7, 9, 10, 12, 17, 26, 30, 100)) {
            for (seed in 0L..9L) {
                val game = MatchEngine(level, seed)
                val twin = MatchEngine(level, seed)
                checkStable(game.state)
                var turns = game.state.movesLeft!!
                while (game.state.status == Status.PLAYING) {
                    val old = game.state
                    val hint = game.act(BoardAction.Hint).last()
                    assertEquals(Beat.HINT, hint.beat)
                    assertEquals(old, game.state)
                    val action = BoardAction.Swap(hint.path.first(), hint.path.last())
                    val frames = game.act(action)
                    assertEquals(frames, twin.act(action)) // hint didn't consume a random draw
                    assertTrue(frames.none { it.beat == Beat.INVALID })
                    assertEquals(game.state, frames.last().state)
                    assertEquals(--turns, game.state.movesLeft!!)
                    assertTrue(turns >= 0 && frames.size <= 53)
                    checkStable(game.state)
                    if (frames.any { it.chain >= 2 }) cascade = true
                }
                assertTrue(game.act(swap).isEmpty())
                assertEquals(game.state.goalLeft == 0, game.state.status == Status.WON)
            }
        }
        assertTrue(cascade)
    }

    @Test fun invalidSwapsAndSelectionsNeverCharge() {
        val g = start(dead)
        val original = g.state
        assertEquals(listOf(Beat.SWAP, Beat.INVALID), g.act(swap).map { it.beat })
        assertEquals(original, g.state)
        g.act(BoardAction.Tap(src))
        assertEquals(src, g.state.selected)
        g.act(BoardAction.Tap(src))
        assertEquals(original, g.state)
        for (p in listOf(Pos(-1, 0), Pos(3, 0), Pos(0, 7), src)) {
            assertEquals(Beat.INVALID, g.act(BoardAction.Swap(src, p)).single().beat)
        }
        assertEquals(original, g.state)
        val t = start()
        t.act(BoardAction.Tap(src))
        assertEquals(start().act(swap), t.act(BoardAction.Tap(dst)))
    }

    @Test fun newPowersUseSwapEndpointAndLongestMatchWins() {
        for ((pattern, power) in listOf(
            three to "", four to "striped_v", five to "rainbow",
            tee to "bomb_3x3", fiveAndTee to "rainbow"
        )) {
            val frames = start(pattern).act(swap)
            assertEquals(power, frames[1].state[dst]?.special.orEmpty())
            if (power.isNotEmpty()) {
                assertEquals(Beat.SPECIAL, frames[1].beat)
                assertEquals(frames[0].state[dst]!!.id, frames[1].state[dst]!!.id)
            }
        }
        val chars = four.replace(" ", "")
        val transpose = List(49) { chars[(it % 7) * 7 + it / 7] }.joinToString("")
        val frames = start(transpose).act(BoardAction.Swap(Pos(3, 2), dst))
        assertEquals("striped_h", frames[1].state[dst]!!.special)
    }

    @Test fun allSevenFusionsAndChainActivation() {
        fun blast(a: String, b: String, extra: Map<Int, String> = emptyMap()): Set<Pos> {
            val frames = start(dead, mapOf(17 to a, 24 to b) + extra).act(swap)
            assertEquals(Beat.SPECIAL, frames[1].beat)
            assertEquals(19, frames[1].state.movesLeft!!)
            return frames[1].affected.toSet()
        }
        assertEquals(13, blast("striped_h", "striped_v").size)
        assertEquals(25, blast("bomb_3x3", "bomb_3x3").size)
        assertEquals(33, blast("striped_h", "bomb_3x3").size)
        val red = blast("rainbow", "")
        assertEquals(1 + dead.count { it == dead[24] }, red.size)
        assertTrue(blast("rainbow", "striped_v").size > red.size)
        assertTrue(blast("rainbow", "bomb_3x3").size > red.size)
        assertEquals(49, blast("rainbow", "rainbow").size)
        assertTrue(Pos(0, 1) in blast("striped_h", "striped_v", mapOf(22 to "striped_v")))
    }

    @Test fun gravityPreservesIdsAndBlockersFollowDamageRules() {
        val g = start(obstacles = mapOf(2 to "ice", 31 to "wood", 30 to "metal-2", 32 to "stone"))
        val before = g.state
        val frames = g.act(swap)
        val clear = frames[1].state
        val fall = frames[2].state
        assertEquals(Beat.FALL, frames[2].beat)
        assertNull(clear.cells[31])
        assertEquals("metal-1", clear.cells[30]!!.obstacle)
        assertEquals("stone", clear.cells[32]!!.obstacle)
        assertEquals(before.cells[16]!!.id, fall.cells[23]!!.id)
        assertEquals(before.cells[30]!!.id, fall.cells[30]!!.id)
        assertEquals(before.cells[37]!!.id, fall.cells[37]!!.id)
        assertEquals("ice", fall.cells[2]!!.obstacle)
        assertEquals(before.cells[2]!!.id, fall.cells[2]!!.id)
        val frozen = start(obstacles = mapOf(24 to "ice"))
        assertEquals(Beat.INVALID, frozen.act(swap).single().beat)
        val blocked = start(obstacles = mapOf(24 to "wood"))
        assertEquals(Beat.INVALID, blocked.act(swap).single().beat)
        val bomb = start(dead, mapOf(17 to "bomb_3x3", 24 to "bomb_3x3"),
            mapOf(31 to "metal-2", 32 to "stone")).act(swap)
        assertNull(bomb[1].state.cells[31])
        assertNull(bomb[1].state.cells[32])
    }

    @Test fun openingChallengesHaveTheirOriginalPrimaryGoals() {
        val cases = listOf("score" to 1800, "score" to 2400,
            "color:0" to 24, "color:1" to 26, "color:2" to 32,
            "ice" to 6, "ice" to 8, "ice" to 10, "wood" to 6, "wood" to 8)
        cases.forEachIndexed { i, (kind, count) ->
            val s = MatchEngine(i + 1, 8L).state
            assertEquals(kind, s.goalKind)
            assertEquals(count, s.goalLeft)
            assertEquals(if (i < 4) 7 else 8, s.rows)
        }
        assertEquals(150, start().act(swap)[1].state.score)
        assertEquals(300, start(four).act(swap)[1].state.score)
        assertEquals(600, start(five).act(swap)[1].state.score)
        val color = start(moves = 1, target = 3, goal = "color:2")
        assertEquals(Beat.WIN, color.act(swap).last().beat)
        val wood = start(moves = 1, obstacles = mapOf(31 to "wood"), goal = "wood")
        assertEquals(Beat.WIN, wood.act(swap).last().beat)
    }

    @Test fun lastMoveResolvesAllCascadesBeforeFinalStatus() {
        val win = start(moves = 1, target = 60)
        assertEquals(Beat.WIN, win.act(swap).last().beat)
        assertEquals(Status.WON, win.state.status)
        assertEquals(0, win.state.movesLeft!!)
        val lose = start(moves = 1)
        assertEquals(Beat.LOSE, lose.act(swap).last().beat)
        assertEquals(Status.LOST, lose.state.status)
        val ice = start(moves = 1, obstacles = mapOf(23 to "ice"), goal = "ice")
        assertEquals(Beat.WIN, ice.act(swap).last().beat)
        assertEquals(0, ice.state.goalLeft)
    }

    @Test fun deadlockRecoveryIsFreeAndShufflingDoesNotEraseObstaclesOrPowers() {
        val g = start(dead)
        val frames = g.act(BoardAction.Hint)
        assertEquals(listOf(Beat.SHUFFLE, Beat.HINT), frames.map { it.beat })
        assertEquals(20, g.state.movesLeft!!)
        checkStable(g.state)
        val h = start(dead, mapOf(2 to "striped_v"), mapOf(18 to "ice", 32 to "stone"))
        val ids = h.state.cells.map { it!!.id }.toSet()
        repeat(25) {
            h.act(BoardAction.Shuffle)
            checkStable(h.state)
            assertEquals(ids, h.state.cells.map { it!!.id }.toSet())
            assertEquals("stone", h.state.cells[32]!!.obstacle)
            assertEquals("ice", h.state.cells[18]!!.obstacle)
            assertEquals(19L, h.state.cells[18]!!.id)
            assertEquals(1, h.state.cells.count { it?.special == "striped_v" })
        }
    }
}
