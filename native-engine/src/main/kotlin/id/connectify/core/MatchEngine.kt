package id.connectify.core

import kotlin.math.abs
import kotlin.random.Random

/**
 * A turn resolves synchronously into immutable after-images. The view may animate
 * them at any speed; changing frame rate never affects scoring or random draws.
 * Internally match tiles move by identity, while ice belongs to a board square.
 */
class MatchEngine(level: Int, seed: Long) : PuzzleEngine {
    private val level = level.coerceAtLeast(1)
    private val rng = Random(seed)
    private val n = when (this.level) {
        in 1..4 -> 7
        in 5..60 -> 8
        else -> 9
    }
    private val colors = when (this.level) {
        in 1..10 -> 4
        in 11..40 -> 5
        else -> 6
    }
    private var serial = 0L
    private val board = MutableList<Tile?>(n * n) { null }
    private val ice = BooleanArray(n * n)
    private var moves = 24
    private var target = 1600
    private var points = 0
    private var goal = "score"
    private var collectColor = -1
    private var collected = 0
    private var selected: Pos? = null
    private var outcome = Status.PLAYING
    private val frames = ArrayList<BoardFrame>()

    override var state: BoardState
        private set

    init {
        configureLevel()
        generate()
        state = snapshot()
    }

    /** Starts a new deterministic challenge from a captured stable board.
     * The supplied seed controls future refills, not past history. */
    internal constructor(start: BoardState, seed: Long) : this(start.level, seed) {
        require(start.mode == Mode.MATCH3 && start.cols == n && start.rows == n)
        require(start.cells.size == n * n && start.status == Status.PLAYING)
        require(start.cells.map { it?.id }.distinct().size == n * n)
        for (i in board.indices) {
            val t = requireNotNull(start.cells[i])
            require(t.color in 0 until colors)
            ice[i] = t.obstacle == ICE
            board[i] = if (ice[i]) t.copy(obstacle = "") else t
            serial = maxOf(serial, t.id)
        }
        points = start.score
        moves = requireNotNull(start.movesLeft)
        target = start.score + start.goalLeft
        goal = start.goalKind
        collectColor = goal.substringAfter("color:", "").toIntOrNull() ?: -1
        if (collectColor >= 0) target = start.goalLeft
        selected = start.selected
        require(clusters().isEmpty() && moves > 0 && remaining() > 0)
        state = snapshot()
    }

    private fun configureLevel() {
        // Hand-authored introductions use the legacy board sizes, budgets
        // and first two score targets. Later native rounds mix obstacle goals.
        moves = when (level) {
            1 -> 30
            2, 3, 11 -> 28
            4, 5, 7, 8, 9, 16 -> 26
            6 -> 27
            10, 12, 13, 15 -> 25
            else -> 24
        }
        target = when (level) {
            1 -> 1800
            2 -> 2400
            3 -> 2800
            4 -> 3200
            5 -> 3600
            11 -> 4200
            else -> 4000 + 100 * level.coerceAtMost(42)
        }
        if (level in 3..5 || level == 12) {
            collectColor = when (level) { 3 -> 0; 4 -> 1; 5 -> 2; else -> 4 }
            goal = "color:$collectColor"
            target = when (level) { 3 -> 24; 4 -> 26; 5 -> 32; else -> 30 }
        }
        if (level <= 5) return
        if (level in 6..8) {
            goal = ICE
            val frozen = when (level) {
                6 -> intArrayOf(18, 21, 27, 28, 35, 36)
                7 -> intArrayOf(11, 12, 25, 30, 33, 38, 51, 52)
                else -> intArrayOf(18, 19, 20, 21, 27, 28, 42, 43, 44, 45)
            }
            for (at in frozen) ice[at] = true
            return
        }
        if (level == 9 || level == 10) {
            goal = WOOD
            val wood = if (level == 9) intArrayOf(17, 22, 27, 28, 42, 45)
                else intArrayOf(18, 21, 27, 28, 35, 36, 42, 45)
            for (i in wood) board[i] = Tile(++serial, 0, obstacle = WOOD)
            if (level == 10) for (i in intArrayOf(11, 12, 26, 29, 34, 37)) ice[i] = true
            return
        }
        if (level >= 13) goal = when {
            level == 17 || level % 7 == 0 && level > 20 -> "metal"
            level == 14 || level % 3 == 0 -> ICE
            level == 13 || level % 5 == 0 -> WOOD
            else -> "score"
        }
        // The top two rows are free in procedural levels.
        val slots = (2 * n until n * n).shuffled(rng).iterator()
        fun blockers(count: Int, kind: String) {
            repeat(count) {
                val at = slots.next()
                board[at] = Tile(++serial, 0, obstacle = kind)
            }
        }
        blockers(if (level < 11) 6 else 4, WOOD)
        if (level >= 13) blockers(if (level < 20) 1 else 3, METAL)
        if (level >= 17) blockers(2, STONE)
        if (goal == ICE) {
            val pool = (2 * n until board.size).filter { i ->
                // A frozen cell must lie on an available stretch of >=3.
                !solid(i) && (lineRoom(i, 1) >= 3 || lineRoom(i, n) >= 3)
            }.shuffled(rng)
            pool.take((3 + level / 3).coerceAtMost(10)).forEach { ice[it] = true }
        }
    }

    private fun lineRoom(i: Int, step: Int): Int {
        var count = 1
        for (direction in intArrayOf(-step, step)) {
            var j = i
            while (j + direction in board.indices &&
                (step == n || (j + direction) / n == i / n) && !solid(j + direction)
            ) {
                count++
                j += direction
            }
        }
        return count
    }

    private fun pos(i: Int) = Pos(i / n, i % n)
    private fun idx(p: Pos) = p.row * n + p.col
    private fun inBounds(p: Pos) = p.row in 0 until n && p.col in 0 until n
    private fun adjacent(a: Pos, b: Pos) = abs(a.row - b.row) + abs(a.col - b.col) == 1
    private fun solid(i: Int) = !board[i]?.obstacle.isNullOrEmpty()
    private fun canMove(i: Int) = board[i] != null && !solid(i) && !ice[i]
    private fun color(i: Int): Int {
        val t = board[i] ?: return -1
        return if (t.obstacle.isNotEmpty() || t.special == RAINBOW) -1 else t.color
    }

    private fun remaining(): Int = when (goal) {
        ICE -> ice.count { it }
        WOOD -> board.count { it?.obstacle == WOOD }
        "metal" -> board.count { it?.obstacle == METAL || it?.obstacle == "metal-1" }
        "score" -> (target - points).coerceAtLeast(0)
        else -> (target - collected).coerceAtLeast(0)
    }

    private fun snapshot() = BoardState(
        mode = Mode.MATCH3, rows = n, cols = n,
        cells = board.mapIndexed { i, t -> if (ice[i]) t?.copy(obstacle = ICE) else t },
        score = points, movesLeft = moves, goalLeft = remaining(), status = outcome,
        selected = selected, level = level, goalKind = goal
    )

    private fun emit(beat: Beat, affected: List<Pos> = emptyList(), chain: Int = 0) {
        state = snapshot()
        val path = when (beat) {
            Beat.INVALID, Beat.SWAP, Beat.HINT -> affected
            else -> emptyList()
        }
        frames.add(BoardFrame(state, beat, path = path, affected = affected, chain = chain))
    }

    override fun act(action: BoardAction): List<BoardFrame> {
        if (outcome != Status.PLAYING) return emptyList()
        frames.clear()
        when (action) {
            is BoardAction.Tap -> {
                val p = action.at
                val first = selected
                if (!inBounds(p) || !canMove(idx(p))) {
                    selected = null
                    emit(Beat.INVALID, listOf(p).filter(::inBounds))
                } else if (first != null && adjacent(first, p)) {
                    swap(first, p)
                } else {
                    selected = if (first == p) null else p
                    emit(Beat.SELECT, listOfNotNull(selected))
                }
            }
            is BoardAction.Swap -> swap(action.from, action.to)
            BoardAction.Hint -> {
                selected = null
                if (bestSwap() == null) shuffle()
                bestSwap()?.let { emit(Beat.HINT, listOf(pos(it.first), pos(it.second))) }
            }
            BoardAction.Shuffle -> shuffle()
        }
        return frames.toList()
    }

    private fun exchange(i: Int, j: Int) {
        val old = board[i]
        board[i] = board[j]
        board[j] = old
    }

    private fun fusion(i: Int, j: Int): Boolean {
        val s = board[i]!!.special
        val t = board[j]!!.special
        return s == RAINBOW || t == RAINBOW || (s.isNotEmpty() && t.isNotEmpty())
    }

    private fun swap(a: Pos, b: Pos) {
        selected = null
        if (!inBounds(a) || !inBounds(b) || !adjacent(a, b) || !canMove(idx(a)) || !canMove(idx(b))) {
            emit(Beat.INVALID, listOf(a, b).filter(::inBounds))
            return
        }
        val i = idx(a)
        val j = idx(b)
        exchange(i, j)
        var combo = fusion(i, j)
        var groups = clusters()
        if (!combo && groups.none { i in it.cells || j in it.cells }) {
            emit(Beat.SWAP, listOf(a, b))
            exchange(i, j)
            emit(Beat.INVALID, listOf(b, a))
            return
        }
        moves--
        emit(Beat.SWAP, listOf(a, b))
        var depth = 1
        do {
            resolve(groups, depth, i, j, combo)
            drop()
            emit(Beat.FALL, chain = depth)
            combo = false
            groups = clusters()
            depth++
        } while (groups.isNotEmpty() && depth <= MAX_CHAIN)
        // Never hand the player a board containing an unfinished autoplay match.
        if (groups.isNotEmpty() || (remaining() > 0 && moves > 0 && bestSwap() == null)) shuffle()
        when {
            remaining() == 0 -> {
                points += 200 * moves
                outcome = Status.WON
                emit(Beat.WIN)
            }
            moves == 0 -> {
                outcome = Status.LOST
                emit(Beat.LOSE)
            }
        }
    }

    // Fill in row-major order; for every newly placed tile, checking left and
    // above is sufficient to exclude automatic matches in the initial board.
    private fun allowed(i: Int, c: Int): Boolean =
        !(i % n >= 2 && color(i - 1) == c && color(i - 2) == c) &&
            !(i >= 2 * n && color(i - n) == c && color(i - 2 * n) == c)

    private fun generate() {
        for (i in board.indices) {
            if (solid(i)) continue
            var c: Int
            do c = rng.nextInt(colors) while (!allowed(i, c))
            board[i] = Tile(++serial, c)
        }
        if (bestSwap(minimum = 2) == null) redistribute()
    }

    private fun shuffle() {
        selected = null
        redistribute()
        emit(Beat.SHUFFLE)
    }

    // A shuffled piece must also be compatible with fixed ice to its right
    // or below it. Only newly placed and frozen neighbours are considered.
    private fun fits(i: Int, c: Int): Boolean {
        for (step in intArrayOf(1, n)) {
            fun same(offset: Int): Boolean {
                val j = i + offset * step
                return j in board.indices && (step == n || j / n == i / n) && color(j) == c
            }
            if ((same(-1) && (same(-2) || same(1))) || (same(1) && same(2))) return false
        }
        return true
    }

    /** Preserve IDs, specials, anchored blockers and ice. Only recolor when a
     * permutation cannot be found, e.g. after an extreme refill at the cap. */
    private fun redistribute() {
        val slots = board.indices.filter { canMove(it) }
        val pieces = slots.map { board[it]!! }
        repeat(32) {
            val bag = pieces.shuffled(rng).toMutableList()
            for (i in slots) board[i] = null
            for (i in slots) {
                val pick = bag.indexOfLast { it.special == RAINBOW || fits(i, it.color) }
                if (pick < 0) return@repeat
                board[i] = bag.removeAt(pick)
            }
            if (bestSwap(minimum = 2) != null) return
        }
        // No exhaustive search on the UI thread. Restore the known playable
        // footprint and break any matches left by the cascade cap in one pass.
        for ((k, i) in slots.withIndex()) board[i] = pieces[k]
        val unresolved = clusters().flatMap { it.cells }.distinct()
        for (i in unresolved) {
            if (!canMove(i)) continue
            val tile = board[i]!!
            val c = (0 until colors).firstOrNull { fits(i, it) }
            board[i] = if (c == null) tile.copy(special = RAINBOW) else tile.copy(color = c)
        }
        // Every production layout keeps the top row open. In the rare case
        // where all 32 permutations fail, a free prism gives two legal moves
        // without disturbing blockers or burning the player's remaining moves.
        if (bestSwap(minimum = 2) == null) {
            val at = slots.firstOrNull { i ->
                i % n in 1 until n - 1 && canMove(i - 1) && canMove(i + 1)
            } ?: return
            board[at] = board[at]!!.copy(special = RAINBOW)
        }
    }

    // A settled board contains no matches. Only lines through a swapped
    // endpoint can change, so hints don't need to run a full cascade or RNG.
    private fun valueAt(i: Int): Int {
        val c = color(i)
        if (c < 0) return 0
        var value = 0
        for (step in intArrayOf(1, n)) {
            var size = 1
            var frost = if (ice[i]) 1 else 0
            for (dir in intArrayOf(-step, step)) {
                var j = i + dir
                while (j in board.indices && (step == n || j / n == i / n) && color(j) == c) {
                    size++
                    if (ice[j]) frost++
                    j += dir
                }
            }
            if (size >= 3) {
                value += size * size + 70 * frost
                if (board[i]!!.special.isNotEmpty()) value += 50
                if (c == collectColor) value += 8 * size
            }
        }
        return value
    }

    private fun bestSwap(minimum: Int = 1): Pair<Int, Int>? {
        var best: Pair<Int, Int>? = null
        var bestValue = 0
        var count = 0
        for (i in board.indices) {
            if (!canMove(i)) continue
            for (j in intArrayOf(i + 1, i + n)) {
                if (j >= board.size || (j == i + 1 && j % n == 0) || !canMove(j)) continue
                val value = if (fusion(i, j)) {
                    if (board[i]!!.special.isNotEmpty() && board[j]!!.special.isNotEmpty()) 500 else 250
                } else {
                    if (color(i) == color(j)) continue
                    exchange(i, j)
                    val score = valueAt(i) + valueAt(j)
                    exchange(i, j)
                    score
                }
                if (value > bestValue) {
                    best = i to j
                    bestValue = value
                }
                if (value > 0) count++
                if (minimum > 1 && count >= minimum) return best
            }
        }
        return if (count >= minimum) best else null
    }

    private data class Run(val cells: List<Int>, val horizontal: Boolean)
    private class Group {
        val cells = linkedSetOf<Int>()
        val runs = mutableListOf<Run>()
        fun add(run: Run) {
            cells.addAll(run.cells)
            runs.add(run)
        }

        val longest: Run get() = runs.maxBy { it.cells.size }

        fun power(): String = when {
            longest.cells.size >= 5 -> RAINBOW
            runs.size > 1 -> BOMB
            longest.cells.size == 4 -> if (longest.horizontal) V else H
            else -> ""
        }

        fun preferred(): Int = cells.firstOrNull { i -> runs.count { i in it.cells } >= 2 }
            ?: longest.cells[(longest.cells.size - 1) / 2]
    }

    private fun clusters(): List<Group> {
        val groups = mutableListOf<Group>()
        for (step in intArrayOf(1, n)) {
            for (line in 0 until n) {
                val start = if (step == 1) line * n else line
                var a = 0
                while (a < n) {
                    val c = color(start + a * step)
                    var b = a + 1
                    while (b < n && color(start + b * step) == c) b++
                    if (c >= 0 && b - a >= 3) {
                        val run = Run((a until b).map { start + it * step }, step == 1)
                        // Merge intersections, not merely neighboring equal colors.
                        val connected = groups.filter { g -> run.cells.any { it in g.cells } }
                        val group = connected.firstOrNull() ?: Group().also { groups.add(it) }
                        group.add(run)
                        for (other in connected.drop(1)) {
                            other.runs.forEach { group.add(it) }
                            groups.remove(other)
                        }
                    }
                    a = b
                }
            }
        }
        return groups
    }

    /** A wave deduplicates blast targets and queue entries before changing the
     * board. Thus an ice square clears once, and intersecting beams never loop. */
    private inner class Wave {
        val hit = linkedSetOf<Int>()
        val matched = hashSetOf<Int>()
        val direct = hashSetOf<Int>()
        val doubleHit = hashSetOf<Int>()
        val created = mutableMapOf<Int, Tile>()
        val consumed = hashSetOf<Int>()
        val queue = ArrayDeque<Int>()
        var base = 0
        var special = false

        fun mark(i: Int, blast: Boolean = false) {
            if (blast) direct.add(i)
            if (hit.add(i) && !board[i]?.special.isNullOrEmpty()) queue.addLast(i)
        }

        fun shape(center: Int, test: (Int, Int) -> Boolean) {
            for (i in board.indices) {
                val dr = abs(center / n - i / n)
                val dc = abs(center % n - i % n)
                if (test(dr, dc)) mark(i, true)
            }
        }

        fun expand() {
            while (queue.isNotEmpty()) {
                val i = queue.removeFirst()
                if (!consumed.add(i)) continue
                special = true
                base += 150
                when (board[i]!!.special) {
                    H -> shape(i) { dr, _ -> dr == 0 }
                    V -> shape(i) { _, dc -> dc == 0 }
                    BOMB -> {
                        shape(i) { dr, dc -> dr <= 1 && dc <= 1 }
                    }
                    RAINBOW -> {
                        val frequencies = IntArray(colors)
                        for (j in board.indices) if (color(j) >= 0) frequencies[color(j)]++
                        val c = frequencies.indices.maxBy { frequencies[it] }
                        for (j in board.indices) if (color(j) == c) mark(j, true)
                    }
                }
            }
        }

        fun fuse(i: Int, j: Int) {
            // The two swapped specials are consumed by their joint effect. All
            // unrelated powers reached by it go through the regular blast queue.
            special = true
            consumed.add(i)
            consumed.add(j)
            mark(i, true)
            mark(j, true)
            val first = board[i]!!
            val second = board[j]!!
            val a = first.special
            val b = second.special
            when {
                a == RAINBOW && b == RAINBOW -> {
                    base += 1500
                    for (k in board.indices) mark(k, true)
                }
                a == RAINBOW || b == RAINBOW -> {
                    val other = if (a == RAINBOW) second else first
                    base += when (other.special) { BOMB -> 1000; H, V -> 900; else -> 400 }
                    var count = 0
                    for (k in board.indices) {
                        if (color(k) != other.color) continue
                        mark(k, true)
                        when (other.special) {
                            BOMB -> shape(k) { dr, dc -> dr <= 1 && dc <= 1 }
                            H, V -> if (count++ % 2 == 0) shape(k) { dr, _ -> dr == 0 }
                                else shape(k) { _, dc -> dc == 0 }
                        }
                    }
                }
                a == BOMB && b == BOMB -> {
                    base += 500
                    shape(j) { dr, dc -> dr <= 2 && dc <= 2 }
                    for (k in hit) {
                        if (abs(j / n - k / n) <= 1 && abs(j % n - k % n) <= 1) doubleHit.add(k)
                    }
                }
                a == BOMB || b == BOMB -> {
                    base += 600
                    shape(j) { dr, dc -> dr <= 1 || dc <= 1 }
                }
                else -> {
                    base += 350
                    shape(j) { dr, dc -> dr == 0 || dc == 0 }
                }
            }
        }
    }

    private fun resolve(groups: List<Group>, depth: Int, i: Int, j: Int, combo: Boolean) {
        val wave = Wave()
        if (combo) wave.fuse(i, j)
        for (group in groups) {
            val power = group.power()
            wave.matched.addAll(group.cells)
            for (at in group.cells) wave.mark(at)
            if (power.isNotEmpty()) {
                val at = when {
                    depth == 1 && !combo && j in group.cells -> j
                    depth == 1 && !combo && i in group.cells -> i
                    else -> group.preferred()
                }
                if (at !in wave.consumed) {
                    wave.base += when (power) { RAINBOW -> 350; BOMB -> 200; else -> 100 }
                    wave.created[at] = board[at]!!.copy(special = power)
                    wave.special = true
                }
            }
        }
        wave.expand()
        val affected = linkedSetOf<Int>()
        val blockers = linkedSetOf<Int>()
        for (k in wave.hit) {
            if (solid(k)) {
                if (k in wave.direct) blockers.add(k)
                continue
            }
            if (k in wave.matched) for (neighbor in intArrayOf(k - 1, k + 1, k - n, k + n)) {
                if (neighbor in board.indices && adjacent(pos(k), pos(neighbor)) &&
                    solid(neighbor) && board[neighbor]!!.obstacle != STONE
                ) blockers.add(neighbor)
            }
            if (ice[k]) {
                wave.base += 25
                ice[k] = false
            }
            wave.base += if (k in wave.matched) 50 else 60
            if (collectColor >= 0 && color(k) == collectColor) collected++
            board[k] = wave.created[k]
            affected.add(k)
        }
        for (k in blockers) {
            val t = board[k]!!
            board[k] = if (t.obstacle == METAL && k !in wave.doubleHit)
                t.copy(obstacle = "metal-1") else null
            affected.add(k)
            wave.base += when (t.obstacle) {
                METAL -> if (k in wave.doubleHit) 125 else 50
                "metal-1" -> 75
                WOOD -> 35
                else -> 100
            }
        }
        val quarterUnits = (4 + depth - 1).coerceAtMost(16)
        points += ((wave.base + 25 * (depth - 1)) * quarterUnits + 2) / 4
        emit(if (wave.special) Beat.SPECIAL else Beat.CLEAR, affected.map(::pos), depth)
    }

    /** Compact each vertical segment independently so no sprite passes through
     * a stationary blocker. A refilled slot receives a fresh animation ID. */
    private fun drop() {
        for (col in 0 until n) {
            var write = (n - 1) * n + col
            for (row in n - 1 downTo 0) {
                val at = row * n + col
                if (solid(at) || ice[at]) {
                    write = at - n
                } else if (board[at] != null) {
                    if (write != at) {
                        board[write] = board[at]
                        board[at] = null
                    }
                    write -= n
                }
            }
        }
        for (i in board.indices) {
            if (board[i] == null) board[i] = Tile(++serial, rng.nextInt(colors))
        }
    }

    companion object {
        private const val H = "striped_h"
        private const val V = "striped_v"
        private const val BOMB = "bomb_3x3"
        private const val RAINBOW = "rainbow"
        private const val ICE = "ice"
        private const val WOOD = "wood"
        private const val METAL = "metal-2"
        private const val STONE = "stone"
        private const val MAX_CHAIN = 25
    }
}
