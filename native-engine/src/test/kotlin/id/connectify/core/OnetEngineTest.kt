package id.connectify.core

import org.junit.Assert.*
import org.junit.Test

class OnetEngineTest {
    private fun board(rows: Int, cols: Int, vararg tiles: Pair<Pos, Tile>): BoardState {
        val map = MutableList<Tile?>(rows * cols) { null }
        for ((p, t) in tiles) map[p.row * cols + p.col] = t
        return BoardState(Mode.ONET, rows, cols, map)
    }

    @Test fun routesRespectBorderBlockersAndBothArrows() {
        val l = Pos(0, 0)
        val r = Pos(0, 2)
        fun map(exit: String, entry: String) = OnetMap(
            board(2, 3, l to Tile(1, 0, openSide = exit), r to Tile(2, 0, openSide = entry),
                Pos(0, 1) to Tile(3, 1), Pos(1, 1) to Tile(4, 1))
        )
        assertEquals(listOf(l, Pos(-1, 0), Pos(-1, 2), r), map("up", "up").connect(l, r)?.path)
        assertNull(map("right", "up").connect(l, r))
        assertNull(map("up", "down").connect(l, r))
        assertNull(map("", "").connect(l, l))
        assertNull(map("", "").connect(l, Pos(-1, 2)))
    }

    @Test fun aThirdCornerIsNotAllowed() {
        // Across the top and down the right: possible in three turns only.
        val a = Pos(0, 1)
        val b = Pos(1, 2)
        val map = OnetMap(board(3, 3,
            a to Tile(1, 0, openSide = "up"), b to Tile(2, 0, openSide = "right")))
        assertNull(map.connect(a, b))
    }

    @Test fun quadChildTapsSplitAtomicallyAndReceiveUniqueIds() {
        val engine = OnetEngine(6, 52L)
        val old = engine.state
        val a = Pos(1, 1)
        val b = Pos(1, old.cols - 1)
        engine.act(BoardAction.Tap(a))
        assertEquals(Pos(0, 0), engine.state.selected)
        val frames = engine.act(BoardAction.Tap(b))
        assertEquals(Beat.LINK, frames.first().beat)
        val after = frames.single { it.beat == Beat.CLEAR }.state
        assertEquals(200, after.score)
        assertEquals(old.goalLeft - 1, after.goalLeft)
        assertEquals(2, old.cells.filterNotNull().count { it.width * it.height == 4 })
        assertEquals(6, after.cells.filterNotNull().count { it.width * it.height == 2 })
        assertBoardInvariant(after)
    }

    @Test fun sameColorDifferentDimensionsDoNotConnect() {
        val a = Pos(0, 0)
        val b = Pos(0, 2)
        val map = OnetMap(board(2, 3, a to Tile(1, 0, width = 2), b to Tile(2, 0)))
        assertNull(map.connect(a, b))
        assertEquals(a, map.anchor(Pos(0, 1)))
        assertEquals(null, map.anchor(Pos(0, 3)))
    }

    @Test fun seededPlaythroughsEndInExactlyTheExpectedNumberOfLinks() {
        for (level in listOf(1, 3, 4, 6, 8, 11, 18, 19, 20, 21, 29, 31, 72, 100)) {
            for (seed in 0L until 4L) {
                val e = OnetEngine(level, seed)
                val replay = OnetEngine(level, seed)
                val expected = e.state.goalLeft
                assertEquals(e.state, replay.state)
                repeat(expected) { n ->
                    assertBoardInvariant(e.state)
                    if (n % 9 == 3) {
                        val beforeShuffle = e.state.cells.filterNotNull().map { it.id }.sorted()
                        val action = BoardAction.Shuffle
                        assertEquals(e.act(action), replay.act(action))
                        assertEquals(beforeShuffle, e.state.cells.filterNotNull().map { it.id }.sorted())
                    }
                    val hint = e.act(BoardAction.Hint).single()
                    assertEquals(Beat.HINT, hint.beat)
                    assertTrue(hint.path.size in 2..4)
                    assertEquals(2, hint.affected.size)
                    assertEquals(expected - n, e.state.goalLeft)
                    for (p in hint.affected) {
                        assertEquals(e.act(BoardAction.Tap(p)), replay.act(BoardAction.Tap(p)))
                    }
                }
                assertEquals(Status.WON, e.state.status)
                assertTrue(e.state.cells.all { it == null })
                assertTrue(e.act(BoardAction.Shuffle).isEmpty())
            }
        }
    }

    @Test fun hintClearsSelectionAndProgressionAddsRoomForNewMechanics() {
        for ((level, shape) in listOf(1 to (6 to 4), 3 to (6 to 6), 7 to (8 to 6), 15 to (10 to 6))) {
            val e = OnetEngine(level, 91L)
            assertEquals(shape, e.state.rows to e.state.cols)
            val hint = e.act(BoardAction.Hint).single()
            e.act(BoardAction.Tap(hint.affected.first()))
            assertNotNull(e.state.selected)
            assertEquals(hint, e.act(BoardAction.Hint).single())
            assertNull(e.state.selected)
        }
    }

    @Test fun firstHintTeachesAnAdjacentPairAndArrowsArePlayable() {
        for (seed in 0L..24L) {
            val intro = OnetEngine(1, seed)
            val (a, b) = intro.act(BoardAction.Hint).single().affected
            assertEquals(1, kotlin.math.abs(a.row - b.row) + kotlin.math.abs(a.col - b.col))
            val gated = OnetEngine(8, seed)
            val move = gated.act(BoardAction.Hint).single()
            assertTrue(move.affected.all { gated.state[it]!!.openSide.isNotEmpty() })
            assertEquals(Beat.LINK, gated.act(BoardAction.Swap(move.affected[0], move.affected[1])).first().beat)
        }
    }

    @Test fun wrongPairAndSelectionCancelCannotChangeScoreOrConsumePieces() {
        val e = OnetEngine(1, 95)
        val initial = e.state
        val a = Pos(0, 0)
        val b = initial.cells.indices.first { initial.cells[it]?.color != initial[a]?.color }
            .let { Pos(it / initial.cols, it % initial.cols) }
        e.act(BoardAction.Tap(a))
        e.act(BoardAction.Tap(a))
        assertEquals(initial, e.state)
        e.act(BoardAction.Tap(a))
        assertEquals(Beat.INVALID, e.act(BoardAction.Tap(b)).single().beat)
        assertEquals(initial.cells, e.state.cells)
        assertEquals(0, e.state.score)
    }

    private fun assertBoardInvariant(s: BoardState) {
        val tokens = s.cells.filterNotNull()
        assertEquals(tokens.size, tokens.distinctBy { it.id }.size)
        assertEquals(s.goalLeft * 2, tokens.size + 2 * tokens.count { it.width * it.height == 4 })
        assertTrue(tokens.groupBy { Triple(it.width, it.height, it.color) }.values.all { it.size % 2 == 0 })
        val occupied = mutableSetOf<Pos>()
        for ((i, t) in s.cells.withIndex()) if (t != null) {
            for (dr in 0 until t.height) for (dc in 0 until t.width) {
                val p = Pos(i / s.cols + dr, i % s.cols + dc)
                assertTrue(p.row in 0 until s.rows && p.col in 0 until s.cols)
                assertTrue(occupied.add(p))
            }
        }
    }
}
