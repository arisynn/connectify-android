package id.connectify.core

data class Pos(val row: Int, val col: Int)
enum class Mode { ONET, MATCH3 }
enum class Status { PLAYING, WON, LOST }
enum class Beat { SELECT, INVALID, LINK, SWAP, CLEAR, FALL, SPECIAL, SHUFFLE, WIN, LOSE, HINT }

data class Tile(
    val id: Long,
    val color: Int,
    val special: String = "",
    val obstacle: String = "",
    val width: Int = 1,
    val height: Int = 1,
    val openSide: String = "",
)

/** Cell entries are row-major. Wide Onet tiles are stored at their top-left anchor. */
data class BoardState(
    val mode: Mode,
    val rows: Int,
    val cols: Int,
    val cells: List<Tile?>,
    val score: Int = 0,
    val movesLeft: Int? = null,
    val goalLeft: Int = 0,
    val status: Status = Status.PLAYING,
    val selected: Pos? = null,
    val level: Int = 1,
    val goalKind: String = "",
) {
    operator fun get(p: Pos): Tile? =
        if (p.row in 0 until rows && p.col in 0 until cols) cells[p.row * cols + p.col] else null
}

sealed interface BoardAction {
    data class Tap(val at: Pos) : BoardAction
    data class Swap(val from: Pos, val to: Pos) : BoardAction
    data object Hint : BoardAction
    data object Shuffle : BoardAction
}

data class BoardFrame(
    val state: BoardState,
    val beat: Beat,
    val path: List<Pos> = emptyList(),
    val affected: List<Pos> = emptyList(),
    val chain: Int = 0,
)

/** Resolves input synchronously. UI consumes snapshots in order, never changes rules. */
interface PuzzleEngine {
    val state: BoardState
    fun act(action: BoardAction): List<BoardFrame>
}
