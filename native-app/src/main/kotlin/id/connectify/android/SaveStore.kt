package id.connectify.android

import android.content.Context
import id.connectify.core.*

/**
 * Isolated from the Capacitor profile. A run is the original seed and its exact input
 * transcript, not a screenshot of the board: replay restores selection and PRNG too.
 * Bump the key schema whenever replay semantics change.
 */
internal class SaveStore(context: Context) {
    private val preferences = context.getSharedPreferences("native-gameplay", Context.MODE_PRIVATE)
    private fun key(mode: Mode) = "session-v1-${mode.name}"

    var muted: Boolean
        get() = preferences.getBoolean("mute", false)
        set(v) { preferences.edit().putBoolean("mute", v).apply() }
    var haptics: Boolean
        get() = preferences.getBoolean("vibration", true)
        set(v) { preferences.edit().putBoolean("vibration", v).apply() }
    var reducedMotion: Boolean
        get() = preferences.getBoolean("reduced", false)
        set(v) { preferences.edit().putBoolean("reduced", v).apply() }

    fun resumeLevel(mode: Mode): Int? =
        preferences.getString(key(mode), null)?.substringBefore(':')?.toIntOrNull()

    fun unlocked(mode: Mode) = preferences.getInt("level-${mode.name}", 1)
    fun best(mode: Mode) = preferences.getInt("best-${mode.name}", 0)

    private fun create(mode: Mode, level: Int, seed: Long): PuzzleEngine = when (mode) {
        Mode.ONET -> OnetEngine(level, seed)
        Mode.MATCH3 -> MatchEngine(level, seed)
    }

    fun start(mode: Mode, level: Int, seed: Long): Run {
        val run = Run(mode, level, seed, create(mode, level, seed), StringBuilder())
        run.persist()
        return run
    }

    fun resume(mode: Mode): Run? {
        val saved = preferences.getString(key(mode), null) ?: return null
        // Don't delete an unreadable run: only starting a replacement can overwrite it.
        return try {
            val (l, s, inputs) = saved.split(':', limit = 3)
            val level = l.toInt()
            val seed = s.toLong()
            require(level in 1..unlocked(mode) && inputs.length <= LIMIT)
            val game = create(mode, level, seed)
            var index = 0
            fun point(): Pos {
                val p = Pos(inputs[index++].digitToInt(36), inputs[index++].digitToInt(36))
                require(p.row in 0 until game.state.rows && p.col in 0 until game.state.cols)
                return p
            }
            while (index < inputs.length) {
                val action = when (inputs[index++]) {
                    'T' -> BoardAction.Tap(point())
                    'W' -> BoardAction.Swap(point(), point())
                    'S' -> BoardAction.Shuffle
                    'H' -> BoardAction.Hint
                    else -> return null
                }
                game.act(action)
                require(game.state.status == Status.PLAYING)
            }
            Run(mode, level, seed, game, StringBuilder(inputs))
        } catch (_: RuntimeException) {
            null
        }
    }

    inner class Run(
        val mode: Mode, val level: Int, val seed: Long, private val game: PuzzleEngine,
        private val inputs: StringBuilder
    ) : PuzzleEngine {
        override val state: BoardState get() = game.state
        var checkpointFull = false
            private set

        override fun act(action: BoardAction): List<BoardFrame> {
            if (state.status != Status.PLAYING) return emptyList()
            val frames = game.act(action)
            if (!checkpointFull) {
                fun put(p: Pos) { inputs.append(p.row.digitToChar(36)).append(p.col.digitToChar(36)) }
                when (action) {
                    is BoardAction.Tap -> { inputs.append('T'); put(action.at) }
                    is BoardAction.Swap -> { inputs.append('W'); put(action.from); put(action.to) }
                    BoardAction.Hint -> inputs.append('H')
                    BoardAction.Shuffle -> inputs.append('S')
                }
                // Retain the last valid *complete* checkpoint instead of truncating its prefix.
                checkpointFull = inputs.length > LIMIT
            }
            persist()
            return frames
        }

        internal fun persist() {
            if (state.status == Status.PLAYING && checkpointFull) return
            val edit = preferences.edit()
            if (state.status == Status.PLAYING) {
                edit.putString(key(mode), "$level:$seed:$inputs")
            } else {
                edit.remove(key(mode))
                if (state.status == Status.WON) {
                    edit.putInt("level-${mode.name}", maxOf(unlocked(mode), level + 1))
                    edit.putInt("best-${mode.name}", maxOf(best(mode), state.score))
                }
            }
            edit.apply()
        }
    }

    companion object { private const val LIMIT = 8192 }
}
