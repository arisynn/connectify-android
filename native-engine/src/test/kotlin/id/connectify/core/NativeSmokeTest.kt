package id.connectify.core

import org.junit.Test
import kotlin.math.abs

/** Cross-engine checks via the same public actions used by the Android board. */
class NativeSmokeTest {
    private val seeds = listOf(0L, 1L, 411L, 71213L)
    private fun BoardState.positions() = cells.indices.map { Pos(it / cols, it % cols) }
    private fun adjacent(a: Pos, b: Pos) = abs(a.row - b.row) + abs(a.col - b.col) == 1

    private fun inspect(state: BoardState, where: String) {
        check(state.rows > 0 && state.cols > 0 && state.cells.size == state.rows * state.cols) { where }
        check((state.movesLeft ?: 0) >= 0 && state.score >= 0 && state.goalLeft >= 0) { where }
    }

    private fun play(game: PuzzleEngine, action: BoardAction, where: String): List<BoardFrame> {
        val frames = game.act(action)
        val after = game.state
        inspect(after, where)
        check(frames.isEmpty() || frames.last().state == after) { "$where stale final frame after $action" }
        return frames
    }

    private fun hint(game: PuzzleEngine, where: String): List<Pos> {
        val before = game.state
        val unit = play(game, BoardAction.Hint, where).lastOrNull { it.beat == Beat.HINT }
        val points = unit?.affected?.toList().orEmpty()
        check(points.size == 2 && points[0] != points[1]) { "$where missing distinct hint endpoints" }
        check(points.all { it.row in 0 until before.rows && it.col in 0 until before.cols && before[it] != null }) {
            "$where hint included empty/outside cell: $points"
        }
        check(before.movesLeft == game.state.movesLeft && before.score == game.state.score && before.cells == game.state.cells) {
            "$where asking for hint mutated the board, score or move budget"
        }
        return points
    }

    private fun settled(game: PuzzleEngine, where: String) {
        val final = game.state
        check(final.status != Status.PLAYING) { "$where did not settle" }
        for (input in listOf(BoardAction.Hint, BoardAction.Tap(Pos(0, 0)), BoardAction.Swap(Pos(0, 0), Pos(0, 1)))) {
            game.act(input)
            check(game.state == final) { "$where terminal state changed on $input" }
        }
    }

    /** Trace every step, not only the corner coordinates supplied by the engine. */
    private fun trace(board: BoardState, a: Pos, b: Pos, path: List<Pos>, where: String) {
        val owner = mutableMapOf<Pos, Pos>()
        board.cells.forEachIndexed { i, tile ->
            if (tile == null) return@forEachIndexed
            val anchor = Pos(i / board.cols, i % board.cols)
            for (r in 0 until tile.height) for (c in 0 until tile.width) {
                val p = Pos(anchor.row + r, anchor.col + c)
                check(p.row in 0 until board.rows && p.col in 0 until board.cols && owner.put(p, anchor) == null) {
                    "$where overlapping or out-of-bounds footprint $p"
                }
            }
        }
        check(owner[path.first()] == a && owner[path.last()] == b) { "$where wrong route endpoints" }
        fun direction(from: Pos, to: Pos) = when {
            to.row < from.row -> "up"
            to.row > from.row -> "down"
            to.col < from.col -> "left"
            else -> "right"
        }
        check(board[a]!!.openSide in listOf("", direction(path.first(), path[1]))) { "$where wrong exit" }
        check(board[b]!!.openSide in listOf("", direction(path.last(), path[path.lastIndex - 1]))) { "$where wrong entry" }
        for ((from, to) in path.zipWithNext()) {
            val dr = to.row.compareTo(from.row)
            val dc = to.col.compareTo(from.col)
            var p = from
            while (p != to) {
                p = Pos(p.row + dr, p.col + dc)
                check(p == path.last() || p !in owner) { "$where link crosses occupied cell $p" }
            }
        }
    }

    @Test fun onetHintWalkProducesOrthogonalLinksUntilEmpty() {
        for (level in listOf(1, 5, 8, 11, 21, 50)) for (seed in seeds) {
            val game = OnetEngine(level, seed)
            val label = "Onet level=$level seed=$seed"
            check(game.state == OnetEngine(level, seed).state) { "$label not reproducible" }
            var count = 0
            while (game.state.status == Status.PLAYING) {
                val board = game.state
                val where = "$label pair=$count"
                check(++count <= board.cells.size * 2) { "$where possible cycle" }
                val (a, b) = hint(game, where)
                val first = checkNotNull(board[a])
                val second = checkNotNull(board[b])
                check(first.color == second.color && first.width == second.width && first.height == second.height) {
                    "$where unequal pair"
                }
                play(game, BoardAction.Tap(a), where)
                val frames = play(game, BoardAction.Tap(b), where)
                val path = frames.firstOrNull { it.beat == Beat.LINK }?.path.orEmpty()
                check(path.size in 2..4) { "$where invalid corner count $path" }
                check(path.all { it.row in -1..board.rows && it.col in -1..board.cols }) { "$where invalid outside route $path" }
                for ((u, v) in path.zipWithNext()) {
                    check((u.row == v.row) xor (u.col == v.col)) { "$where diagonal or empty segment $path" }
                }
                trace(board, a, b, path, where)
                check(board.cells != game.state.cells && game.state.score > board.score) { "$where hint did not progress" }
                check(board.goalLeft - game.state.goalLeft == 1) { "$where wrong pair budget" }
            }
            check(count > 0 && game.state.status == Status.WON && game.state.cells.all { it == null }) { "$label not cleared" }
            settled(game, label)
        }
    }

    @Test fun openingAndHintCanBeReplayedAfterSelection() {
        for (mode in listOf(Mode.ONET, Mode.MATCH3)) for (seed in seeds) {
            val game = if (mode == Mode.ONET) OnetEngine(1, seed) else MatchEngine(1, seed)
            val label = "$mode seed=$seed"
            val (a, b) = hint(game, label)
            play(game, BoardAction.Tap(a), label)
            check(game.state.selected == a) { "$label first tap" }
            check(hint(game, label) == listOf(a, b)) { "$label inconsistent hint" }
            check(game.state.selected == null) { "$label stale selection after hint" }
            play(game, BoardAction.Tap(a), label)
            play(game, BoardAction.Tap(b), label)
            check(game.state.score > 0) { "$label first hinted pair failed" }
        }
    }

    @Test fun seededOpeningsHaveAPlayableStart() {
        repeat(1000) { i ->
            val level = 1 + i % 80
            val seed = 1000L + 31L * i
            val label = "level=$level seed=$seed"
            val onet = OnetEngine(level, seed)
            val match = MatchEngine(level, seed)
            for (game in listOf(onet, match)) {
                check(game.state.status == Status.PLAYING) { "$label terminal opening" }
                hint(game, label)
            }
        }
    }

    @Test fun adjacentMatchThatCannotMakeALineIsFree() {
        // Use the simplest board; no specials, blockers, or special-combo side effects.
        for (seed in seeds) {
            val game = MatchEngine(1, seed)
            val start = game.state
            val pair = start.positions().asSequence().flatMap { a ->
                sequenceOf(Pos(a.row + 1, a.col), Pos(a.row, a.col + 1)).map { b -> a to b }
            }.first { (a, b) ->
                if (b.row >= start.rows || b.col >= start.cols || start[a]?.color == start[b]?.color) {
                    false
                } else {
                    fun after(p: Pos) = when (p) {
                        a -> start[b]?.color
                        b -> start[a]?.color
                        else -> if (p.row in 0 until start.rows && p.col in 0 until start.cols) start[p]?.color else null
                    }
                    listOf(a, b).none { center ->
                        listOf(0 to 1, 1 to 0).any { (dr, dc) ->
                            (-2..0).any { offset ->
                                (offset..offset + 2).all { d ->
                                    after(Pos(center.row + dr * d, center.col + dc * d)) == after(center)
                                }
                            }
                        }
                    }
                }
            }
            val where = "Match invalid seed=$seed $pair"
            val frames = play(game, BoardAction.Swap(pair.first, pair.second), where)
            check(frames.any { it.beat == Beat.INVALID }) { "$where no rejection" }
            check(game.state == start) { "$where board, score or moves changed" }
        }
    }

    @Test fun earlyMatchLevelContractsAndFrozenLocks() {
        // Source of truth: src/config/match3.config.ts, first ten primary objectives.
        val goals = listOf("score", "score", "color:0", "color:1", "color:2", "ice", "ice", "ice", "wood", "wood")
        val amounts = listOf(1800, 2400, 24, 26, 32, 6, 8, 10, 6, 8)
        val moves = listOf(30, 28, 28, 26, 26, 27, 26, 26, 26, 25)
        for (i in goals.indices) {
            val game = MatchEngine(i + 1, 129L)
            val s = game.state
            val n = if (i < 4) 7 else 8
            check(s.rows == n && s.cols == n && s.goalKind == goals[i] &&
                  s.goalLeft == amounts[i] && s.movesLeft == moves[i]) { "Legacy primary objective mismatch at level ${i + 1}" }
            val frozen = s.positions().filter { s[it]?.obstacle == "ice" }
            for (p in frozen) {
                val next = Pos(p.row, if (p.col == 0) 1 else p.col - 1)
                val frames = play(game, BoardAction.Swap(p, next), "level=${i + 1} frozen=$p")
                check(frames.any { it.beat == Beat.INVALID } && game.state == s) { "Unlocked ice at $p" }
            }
            play(game, BoardAction.Shuffle, "level=${i + 1} shuffle")
            check(game.state.movesLeft == s.movesLeft && game.state.goalLeft == s.goalLeft)
            check(frozen.all { game.state[it] == s[it] }) { "Frozen tile moved on shuffle at level ${i + 1}" }
            hint(game, "after shuffle level=${i + 1}")
        }
    }

    @Test fun matchHintWalkChargesExactlyOneEvenWhenCascading() {
        var completed = 0
        for (level in listOf(1, 3, 5, 6, 9, 17, 20, 65)) for (seed in seeds) {
            val game = MatchEngine(level, seed)
            val label = "Match level=$level seed=$seed"
            check(game.state == MatchEngine(level, seed).state) { "$label not reproducible" }
            val budget = checkNotNull(game.state.movesLeft)
            var count = 0
            while (game.state.status == Status.PLAYING) {
                val where = "$label move=$count"
                check(++count <= budget) { "$where exceeded move budget" }
                val (a, b) = hint(game, where)
                check(adjacent(a, b)) { "$where non-adjacent hint $a → $b" }
                if (count % 2 == 0) {
                    play(game, BoardAction.Tap(a), where)
                    check(game.state.movesLeft == budget - count + 1) { "$where charged for selection" }
                    play(game, BoardAction.Tap(b), where)
                } else {
                    play(game, BoardAction.Swap(a, b), where)
                }
                check(game.state.movesLeft == budget - count) { "$where not one move" }
            }
            check(count > 0) { "$label generated terminal board" }
            if (game.state.status == Status.WON) completed++
            settled(game, label)
        }
        check(completed > 0) { "No hint-driven victory across campaign samples" }
    }
}
