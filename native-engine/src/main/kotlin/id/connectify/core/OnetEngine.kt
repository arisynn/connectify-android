package id.connectify.core

import kotlin.math.abs
import kotlin.random.Random

/**
 * Pure, deterministic Connectify Onet. Positions are 0-based and only the
 * top-left corner of a large tile is stored. The outer ring is always empty.
 * This gameplay build counts uninterrupted pairs, not wall-clock time.
 */
class OnetEngine(level: Int, seed: Long) : PuzzleEngine {
    private val stage = level.coerceAtLeast(1)
    private val random = Random(seed)
    private var serial = 0L
    private var streak = 0
    private var links = 0
    private val solution = mutableListOf<Pair<Long, Long>>()
    override var state = initialBoard()
        private set

    override fun act(action: BoardAction): List<BoardFrame> {
        if (state.status != Status.PLAYING) return emptyList()
        return when (action) {
            BoardAction.Hint -> {
                state = state.copy(selected = null)
                val map = OnetMap(state)
                // Prefer the proven route (including arrow gates) while available.
                // Manual play and shuffles may move or remove either endpoint.
                val link = solution.getOrNull(links)?.let { map.byId(it) }
                    ?: map.hint() ?: return shuffle()
                listOf(BoardFrame(state, Beat.HINT, link.path, listOf(link.a, link.b)))
            }
            BoardAction.Shuffle -> shuffle()
            is BoardAction.Tap -> {
                val at = OnetMap(state).anchor(action.at)
                val old = state.selected
                if (at == null || old == at || old == null) {
                    if (old == null && at == null) return emptyList()
                    state = state.copy(selected = if (at == old) null else at)
                    listOf(BoardFrame(state, Beat.SELECT, affected = listOfNotNull(state.selected)))
                } else match(old, at)
            }
            is BoardAction.Swap -> {
                val map = OnetMap(state)
                val a = map.anchor(action.from) ?: return emptyList()
                val b = map.anchor(action.to) ?: return emptyList()
                if (a == b) return emptyList()
                match(a, b)
            }
        }
    }

    private fun shuffle(): List<BoardFrame> {
        state = reshuffle(state.copy(selected = null))
        return listOf(BoardFrame(state, Beat.SHUFFLE))
    }

    private fun match(a: Pos, b: Pos): List<BoardFrame> {
        val affected = listOf(a, b)
        val link = OnetMap(state).connect(a, b)
        if (link == null) {
            streak = 0
            state = state.copy(selected = null)
            return listOf(BoardFrame(state, Beat.INVALID, affected = affected))
        }
        streak++
        state = state.copy(selected = null)
        val frames = mutableListOf(BoardFrame(state, Beat.LINK, link.path, affected, streak))
        val tile = checkNotNull(state[a])
        val points = when (tile.width * tile.height) {
            4 -> 200
            2 -> 150
            else -> 100
        } + (streak - 1) * 15
        val cells = state.cells.toMutableList()
        for (p in affected) split(cells, state.cols, p)
        state = state.copy(cells = cells, score = state.score + points, goalLeft = state.goalLeft - 1)
        frames.add(BoardFrame(state, Beat.CLEAR, affected = affected, chain = streak))
        if (state.goalLeft == 0) {
            state = state.copy(status = Status.WON)
            frames.add(BoardFrame(state, Beat.WIN, chain = streak))
        } else {
            val settled = settle(state, links++)
            if (settled != state) {
                state = settled
                frames.add(BoardFrame(state, Beat.FALL, chain = streak))
            }
            if (OnetMap(state).hint() == null) frames.addAll(shuffle())
        }
        return frames
    }

    private fun split(cells: MutableList<Tile?>, cols: Int, p: Pos) {
        val i = p.row * cols + p.col
        val old = checkNotNull(cells[i])
        cells[i] = null
        if (old.width * old.height != 4) return
        // Split the same way on both sides. Every child gets a new animation ID.
        val cutRows = stage % 2 == 0
        val w = if (cutRows) old.width else 1
        val h = if (cutRows) 1 else old.height
        for (child in 0..1) {
            val offset = if (cutRows) cols else 1
            cells[i + child * offset] = Tile(++serial, old.color, width = w, height = h)
        }
    }

    private enum class Shift { NONE, DOWN, UP, LEFT, RIGHT, INWARD, SPLIT }

    // Mirrors the campaign gravity cycle (including breather and boss rounds).
    private fun shift(turn: Int): Shift {
        val alternating = if (turn % 2 == 0) Shift.DOWN else Shift.LEFT
        return when {
            stage <= 6 -> Shift.NONE
            stage % 10 == 0 -> if (stage >= 20) alternating else Shift.INWARD
            stage % 5 == 1 -> if (stage >= 20) Shift.DOWN else Shift.NONE
            stage < 10 -> if (stage % 2 == 1) Shift.DOWN else Shift.LEFT
            stage < 20 -> listOf(Shift.DOWN, Shift.LEFT, Shift.INWARD, Shift.UP)[stage % 4]
            else -> listOf(Shift.DOWN, Shift.LEFT, Shift.RIGHT, Shift.INWARD, Shift.SPLIT, alternating)[stage % 6]
        }
    }

    /** Move units through gaps only; large footprints remain fixed ledges. */
    private fun settle(board: BoardState, turn: Int): BoardState {
        val direction = shift(turn)
        if (direction == Shift.NONE) return board
        val out = board.cells.toMutableList()
        val map = OnetMap(board)
        fun slide(indices: IntProgression, offset: Int, step: Int) {
            var write = indices.first
            for (index in indices) {
                val i = offset + index * step
                val owner = map.owner[i]
                if (owner == -1) continue
                val tile = checkNotNull(board.cells[owner])
                if (tile.width * tile.height != 1) {
                    write = index + indices.step
                    continue
                }
                out[i] = null
                out[offset + write * step] = tile
                write += indices.step
            }
        }
        val rows = board.rows
        val cols = board.cols
        when (direction) {
            Shift.NONE -> return board
            Shift.DOWN, Shift.UP -> {
                val order = if (direction == Shift.DOWN) rows - 1 downTo 0 else 0 until rows
                for (c in 0 until cols) slide(order, c, cols)
            }
            Shift.INWARD -> for (c in 0 until cols) {
                slide(rows / 2 - 1 downTo 0, c, cols)
                slide(rows / 2 until rows, c, cols)
            }
            Shift.LEFT, Shift.RIGHT -> {
                val order = if (direction == Shift.RIGHT) cols - 1 downTo 0 else 0 until cols
                for (r in 0 until rows) slide(order, r * cols, 1)
            }
            Shift.SPLIT -> for (r in 0 until rows) {
                slide(cols / 2 - 1 downTo 0, r * cols, 1)
                slide(cols / 2 until cols, r * cols, 1)
            }
        }
        return board.copy(cells = out)
    }

    private fun initialBoard(): BoardState {
        val rows = when {
            stage <= 5 -> 6
            stage <= 10 -> 8
            else -> 10
        }
        val cols = if (stage <= 2) 4 else 6
        val cells = MutableList<Tile?>(rows * cols) { null }
        val reserved = BooleanArray(cells.size)
        var pairs = rows * cols / 2

        fun group(row: Int, w: Int, h: Int, color: Int) {
            for (col in intArrayOf(0, cols - w)) {
                val start = row * cols + col
                cells[start] = Tile(++serial, color, width = w, height = h)
                for (r in 0 until h) for (c in 0 until w) reserved[start + r * cols + c] = true
            }
            // TS clears dominoes and resolves a quad pair as one split + two domino pairs.
            pairs += (if (w * h == 4) 3 else 1) - w * h
        }
        // Keep onboarding rounds regular, then introduce the legacy shapes gradually.
        // Distinct footprints have distinct colors on each starting board.
        val groupColors = (0 until 6).shuffled(random)
        val breather = stage > 5 && stage % 5 == 1
        val twoQuads = stage >= 10 && !breather
        if (stage >= 4) group(0, 2, 2, groupColors[0])
        if (twoQuads) group(rows - 2, 2, 2, groupColors[1])
        if (stage >= 3) group(if (twoQuads) 2 else rows - 1, 2, 1, groupColors[2])
        if (stage >= 16) group(rows - 3, 2, 1, groupColors[3])
        if (stage >= 12) group(3, 1, 2, groupColors[4])
        if (stage >= 36) group(5, 1, 2, groupColors[5])
        val unitCells = cells.indices.filterNot { reserved[it] }
        val anchors = mutableMapOf<Long, Int>()
        for (i in unitCells) {
            val tile = Tile(++serial, 0)
            cells[i] = tile
            anchors[tile.id] = i
        }
        val template = BoardState(
            mode = Mode.ONET, rows = rows, cols = cols, cells = cells.toList(),
            goalLeft = pairs, level = stage
        )

        // Peel the probe first. Track by ID so a moving piece gets the color
        // and arrow it needs at the future step, not at the initial location.
        var probe = template
        val colors = mutableListOf<Int>()
        var arrows = when {
            stage < 8 -> 0
            stage < 12 -> 1
            stage < 16 -> 2
            stage <= 35 -> minOf(4, 2 + (stage - 16) / 8)
            else -> minOf(6, 4 + (stage - 36) / 12)
        }
        if (breather) arrows = maxOf(0, arrows - 1)
        if (stage % 10 == 0) arrows = minOf(6, arrows + 1)
        repeat(unitCells.size / 2) { turn ->
            val map = OnetMap(probe)
            val choices = probe.cells.indices.filter { index ->
                probe.cells[index]?.let { it.width * it.height == 1 } == true
            }.shuffled(random)
            var link: OnetLink? = null
            val distance = when {
                stage == 1 && turn == 0 -> 1
                stage <= 5 -> 2
                else -> 3
            }
            search@ for (i in choices) {
                val a = Pos(i / cols, i % cols)
                for (j in choices) {
                    if (i == j) continue
                    val b = Pos(j / cols, j % cols)
                    val next = map.connect(a, b) ?: continue
                    if (link == null) link = next
                    val gap = abs(a.row - b.row) + abs(a.col - b.col)
                    if (if (stage == 1 && turn == 0) gap == 1 else gap >= distance) {
                        link = next
                        break@search
                    }
                }
            }
            if (link == null) {
                // A singleton pocket can be surrounded by large pieces. Seed
                // its remaining pairs, leaving those accessible groups intact.
                for ((a, b) in choices.chunked(2)) {
                    val color = random.nextInt(6)
                    for (i in listOf(a, b)) {
                        val index = anchors.getValue(checkNotNull(probe.cells[i]).id)
                        cells[index] = checkNotNull(cells[index]).copy(color = color)
                    }
                }
                return template.copy(cells = cells)
            }
            val pair = checkNotNull(link)
            solution.add(checkNotNull(probe[pair.a]).id to checkNotNull(probe[pair.b]).id)
            if (colors.isEmpty()) colors.addAll((0 until 6).shuffled(random))
            val color = colors.removeAt(colors.lastIndex)
            val cleared = probe.cells.toMutableList()
            for (p in listOf(pair.a, pair.b)) {
                val index = anchors.getValue(checkNotNull(probe[p]).id)
                val side = when {
                    arrows == 0 -> ""
                    p == pair.a -> OnetMap.direction(p, pair.path[1])
                    else -> OnetMap.direction(p, pair.path[pair.path.lastIndex - 1])
                }
                cells[index] = checkNotNull(cells[index]).copy(color = color, openSide = side)
                cleared[p.row * cols + p.col] = null
            }
            if (arrows > 0) arrows--
            probe = settle(probe.copy(cells = cleared), turn)
        }
        return template.copy(cells = cells)
    }

    /** Reorder whole tiles only. Never lose a split, recolor, or award a free match. */
    private fun reshuffle(board: BoardState): BoardState {
        val groups = board.cells.indices.filter { board.cells[it] != null }
            .groupBy { i -> board.cells[i]!!.let { it.width to it.height } }
        repeat(6) { attempt ->
            val out = board.cells.toMutableList()
            for (indices in groups.values) {
                val order = indices.shuffled(random)
                for ((k, at) in indices.withIndex()) {
                    val tile = checkNotNull(board.cells[order[k]])
                    out[at] = if (attempt < 4) tile else tile.copy(openSide = "")
                }
            }
            val candidate = board.copy(cells = out)
            if (candidate != board && OnetMap(candidate).hint() != null) return candidate
        }

        // Every (size, color) population stays even. Pack pairs into 2x2 blocks:
        // two quads take two blocks, a domino pair one, and singles half a block.
        // The first pair is then adjacent in a row/column or exposed at the rim.
        val out = MutableList<Tile?>(board.cells.size) { null }
        var half = 0
        fun index(slot: Int): Int {
            val block = slot / 2
            return (block / (board.cols / 2) * 2 + slot % 2) * board.cols + 2 * (block % (board.cols / 2))
        }
        val pairs = board.cells.filterNotNull()
            .groupBy { Triple(it.width, it.height, it.color) }
            .values.flatMap { it.chunked(2) }.shuffled(random)
            .sortedByDescending { it[0].width * it[0].height }
        for ((a, b) in pairs) {
            val i = index(half)
            val area = a.width * a.height
            out[i] = a.copy(openSide = "")
            val j = when {
                area == 4 -> index(half + 2)
                a.width == 2 -> i + board.cols
                else -> i + 1
            }
            out[j] = b.copy(openSide = "")
            half += area
        }
        return board.copy(cells = out)
    }
}

internal data class OnetLink(val a: Pos, val b: Pos, val path: List<Pos>)

/** Indexed footprint occupancy shared by hit tests, hints, gravity and links. */
internal class OnetMap(private val board: BoardState) {
    private val rows = board.rows
    private val cols = board.cols
    val owner = IntArray(rows * cols) { -1 }

    init {
        board.cells.forEachIndexed { i, tile ->
            if (tile != null) {
                for (r in 0 until tile.height) for (c in 0 until tile.width) {
                    owner[i + r * cols + c] = i
                }
            }
        }
    }

    private fun pos(i: Int) = Pos(i / cols, i % cols)

    fun anchor(p: Pos): Pos? {
        if (p.row !in 0 until rows || p.col !in 0 until cols) return null
        val i = owner[p.row * cols + p.col]
        return if (i < 0) null else pos(i)
    }

    fun byId(pair: Pair<Long, Long>): OnetLink? {
        val a = board.cells.indexOfFirst { it?.id == pair.first }
        val b = board.cells.indexOfFirst { it?.id == pair.second }
        return if (a < 0 || b < 0) null else connect(pos(a), pos(b))
    }

    fun hint(): OnetLink? {
        val cells = board.cells
        for (i in cells.indices) {
            val a = cells[i] ?: continue
            for (j in i + 1 until cells.size) {
                val b = cells[j] ?: continue
                if (a.color != b.color || a.width != b.width || a.height != b.height) continue
                connect(pos(i), pos(j))?.let { return it }
            }
        }
        return null
    }

    fun connect(from: Pos, to: Pos): OnetLink? {
        val a = anchor(from) ?: return null
        val b = anchor(to) ?: return null
        if (a == b) return null
        val u = board[a] ?: return null
        val v = board[b] ?: return null
        if (u.color != v.color || u.width != v.width || u.height != v.height) return null
        var answer: OnetLink? = null
        for (dr in 0 until u.height) for (dc in 0 until u.width) {
            val start = Pos(a.row + dr, a.col + dc)
            for (er in 0 until v.height) for (ec in 0 until v.width) {
                val end = Pos(b.row + er, b.col + ec)
                val path = route(start, end, u.openSide, v.openSide) ?: continue
                if (path.size == 2) return OnetLink(a, b, path)
                if (answer == null || path.size < answer.path.size) answer = OnetLink(a, b, path)
            }
        }
        return answer
    }

    private fun vacant(p: Pos): Boolean = p.row !in 0 until rows || p.col !in 0 until cols ||
        owner[p.row * cols + p.col] == -1

    private fun clear(a: Pos, b: Pos): Boolean {
        if (a.row == b.row) {
            if (a.row !in 0 until rows) return true
            for (c in minOf(a.col, b.col) + 1 until maxOf(a.col, b.col)) {
                if (owner[a.row * cols + c] != -1) return false
            }
        } else {
            if (a.col !in 0 until cols) return true
            for (r in minOf(a.row, b.row) + 1 until maxOf(a.row, b.row)) {
                if (owner[r * cols + a.col] != -1) return false
            }
        }
        return true
    }

    // Every orthogonal route with <= 2 turns is straight, L, H-V-H or V-H-V.
    // Enumerating the middle line includes one legal lane outside each edge.
    private fun route(a: Pos, b: Pos, startSide: String, endSide: String): List<Pos>? {
        fun valid(first: Pos, last: Pos) =
            (startSide.isEmpty() || direction(a, first) == startSide) &&
                (endSide.isEmpty() || direction(b, last) == endSide)
        if ((a.row == b.row || a.col == b.col) && valid(b, a) && clear(a, b)) return listOf(a, b)
        if (a.row != b.row && a.col != b.col) {
            for (corner in arrayOf(Pos(a.row, b.col), Pos(b.row, a.col))) {
                if (vacant(corner) && valid(corner, corner) && clear(a, corner) && clear(corner, b))
                    return listOf(a, corner, b)
            }
        }
        var best: List<Pos>? = null
        var shortest = Int.MAX_VALUE
        fun tryLine(c: Pos, d: Pos, distance: Int) {
            if (distance < shortest && vacant(c) && vacant(d) && valid(c, d) &&
                clear(a, c) && clear(c, d) && clear(d, b)) {
                best = listOf(a, c, d, b)
                shortest = distance
            }
        }
        if (a.row != b.row) for (x in -1..cols) {
            if (x == a.col || x == b.col) continue
            tryLine(Pos(a.row, x), Pos(b.row, x), abs(a.col - x) + abs(x - b.col) + abs(a.row - b.row))
        }
        if (a.col != b.col) for (y in -1..rows) {
            if (y == a.row || y == b.row) continue
            tryLine(Pos(y, a.col), Pos(y, b.col), abs(a.row - y) + abs(y - b.row) + abs(a.col - b.col))
        }
        return best
    }

    companion object {
        fun direction(a: Pos, b: Pos): String = when {
            a.row < b.row -> "down"
            a.row > b.row -> "up"
            a.col < b.col -> "right"
            else -> "left"
        }
    }
}
