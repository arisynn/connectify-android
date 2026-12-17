package id.connectify.android

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import id.connectify.core.*
import kotlin.math.roundToInt

/** Native, offline play screen. No connection to the previous WebView data store. */
class MainActivity : Activity() {
    private lateinit var store: SaveStore
    private lateinit var sound: GameFeel
    private lateinit var root: LinearLayout
    private var board: PuzzleBoardView? = null
    private var active: SaveStore.Run? = null
    private var result: AlertDialog? = null
    private val ink = Color.rgb(20, 23, 48)
    private val panel = Color.rgb(39, 44, 78)
    private val soft = Color.rgb(191, 199, 232)
    private val mint = Color.rgb(99, 233, 212)
    private val amber = Color.rgb(255, 206, 124)
    private val density get() = resources.displayMetrics.density
    private fun dp(value: Int) = (value * density).roundToInt()
    private fun name(mode: Mode) = if (mode == Mode.ONET) "Onet" else "Match 3"
    private fun color(mode: Mode) = if (mode == Mode.ONET) mint else amber
    private fun copy(mode: Mode) = if (mode == Mode.ONET)
        "Sambungkan pasangan yang sama. Maksimal dua belokan, termasuk lewat tepi papan."
    else
        "Geser dua keping bersebelahan. Susun tiga atau lebih, lalu rangkai kombo."

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = SaveStore(this)
        sound = GameFeel(this).also { it.muted = store.muted; it.haptics = store.haptics }
        root = column().apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(ink, Color.rgb(29, 33, 65)))
            setOnApplyWindowInsetsListener { view, windowInsets ->
                if (Build.VERSION.SDK_INT >= 30) {
                    val inset = windowInsets.getInsets(
                        WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                    )
                    view.setPadding(inset.left, inset.top, inset.right, inset.bottom)
                }
                windowInsets
            }
        }
        setContentView(root)
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        root.requestApplyInsets()
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT
            ) {
                val run = active
                if (run == null) finish() else pauseMenu(run)
            }
        }
        val mode = savedInstanceState?.getString("active")?.let { Mode.valueOf(it) }
        val run = mode?.let(store::resume)
        if (run == null) chooser() else play(run)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        active?.let { outState.putString("active", it.mode.name) }
        super.onSaveInstanceState(outState)
    }

    private fun column(horizontal: Boolean = false) = LinearLayout(this).apply {
        orientation = if (horizontal) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        gravity = Gravity.CENTER
    }

    private fun LinearLayout.place(
        child: View, height: Int = 0, weight: Float = 0f, gap: Int = 0
    ) {
        val row = orientation == LinearLayout.HORIZONTAL
        val width = if (row && weight > 0f) 0 else if (row) -2 else -1
        val h = if (height > 0) dp(height) else if (!row && weight > 0f) 0 else -2
        val lp = LinearLayout.LayoutParams(width, h, weight)
        if (row) lp.marginStart = dp(gap) else lp.topMargin = dp(gap)
        addView(child, lp)
    }

    private fun label(value: String, size: Int, textColor: Int = Color.WHITE, bold: Boolean = true) =
        TextView(this).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(textColor)
            typeface = Typeface.create(if (bold) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
            gravity = Gravity.CENTER
            includeFontPadding = false
        }

    private fun pill(fill: Int, radius: Int = 16) = GradientDrawable().apply {
        cornerRadius = dp(radius).toFloat()
        setColor(fill)
    }

    private fun button(text: String, fill: Int = panel, action: () -> Unit): TextView =
        label(text, 15, if (fill == panel) Color.WHITE else ink).apply {
            isFocusable = true
            minimumHeight = dp(48)
            setPadding(dp(10), dp(7), dp(10), dp(7))
            background = RippleDrawable(ColorStateList.valueOf(0x33ffffff), pill(fill), null)
            setOnClickListener { action() }
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(
                    host: View, info: android.view.accessibility.AccessibilityNodeInfo
                ) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = "android.widget.Button"
                }
            }
        }

    private fun detachBoard() {
        board?.onStateChanged = null
        board?.finishAnimations()
        board = null
        active = null
        result?.dismiss()
        result = null
        root.removeAllViews()
    }

    private fun chooser() {
        detachBoard()
        val options = column()
        options.setPadding(dp(24), dp(16), dp(24), dp(16))
        options.place(label("Pilih permainan", 26), gap = 14)
        for (mode in listOf(Mode.ONET, Mode.MATCH3)) {
            val resume = store.resumeLevel(mode)
            val level = resume ?: store.unlocked(mode)
            val accent = color(mode)
            val card = column().apply {
                background = pill(panel, 24)
                setPadding(dp(18), dp(17), dp(18), dp(18))
                val title = column(true).apply {
                    place(label(name(mode), 23, accent).apply { gravity = Gravity.START }, weight = 1f)
                    place(label("Level $level", 15, soft))
                }
                place(title)
                place(label(copy(mode), 15, soft, false).apply { gravity = Gravity.START }, gap = 9)
                place(button(if (resume == null) "Main" else "Lanjutkan", accent) {
                    if (resume == null) newGame(mode, level) else resumeGame(mode, level)
                }, gap = 14)
                if (store.best(mode) > 0) place(label("Skor terbaik  ${store.best(mode)}", 13, soft), gap = 10)
            }
            options.place(card, gap = 16)
        }
        options.place(button("Suara dan gerak") { settings() }, gap = 16)
        root.place(ScrollView(this).apply {
            isFillViewport = true
            addView(options, ViewGroup.LayoutParams(-1, -2))
        }, weight = 1f)
    }

    private fun newGame(mode: Mode, level: Int) =
        play(store.start(mode, level, System.nanoTime() xor System.currentTimeMillis()))

    private fun resumeGame(mode: Mode, level: Int) {
        val saved = store.resume(mode)
        if (saved != null) play(saved) else AlertDialog.Builder(this)
            .setTitle("Papan tidak dapat dipulihkan")
            .setMessage("Mulai lagi dari level $level? Papan lama akan diganti.")
            .setNegativeButton("Batal", null)
            .setPositiveButton("Mulai lagi") { _, _ -> newGame(mode, level) }
            .show()
    }

    private fun play(run: SaveStore.Run) {
        detachBoard()
        active = run
        val mode = run.mode
        val accent = color(mode)
        val topBar = column(true).apply {
            setPadding(dp(12), dp(6), dp(12), 0)
            place(button("Menu") { pauseMenu(run) })
            place(label("${name(mode)} · ${run.level}", 17), weight = 1f)
            place(button("Opsi") { settings() })
        }
        root.place(topBar)
        val score = label("", 15)
        val progress = label("", 15, accent)
        val collect = run.state.goalKind.substringAfter("color:", "").toIntOrNull()
        val fruitNames = listOf("stroberi", "pisang", "bluberi", "alpukat", "anggur", "nanas")
        val fruit = collect?.let { fruitNames.getOrNull(it) }
        if (fruit != null) {
            val image = assets.open("tile/$collect.webp").use { android.graphics.BitmapFactory.decodeStream(it) }
            val icon = android.graphics.drawable.BitmapDrawable(resources, image)
            icon.setBounds(0, 0, dp(28), dp(28))
            progress.compoundDrawablePadding = dp(3)
            progress.setCompoundDrawablesRelative(icon, null, null, null)
        }
        val moves = label("", 15)
        val info = column(true).apply {
            setPadding(dp(6), 0, dp(6), 0)
            place(score, weight = 1f)
            place(progress, weight = 1.15f)
            if (mode == Mode.MATCH3) place(moves, weight = 1f)
        }
        root.place(info, height = 47)
        val playfield = PuzzleBoardView(this, run, sound)
        board = playfield
        playfield.reducedMotion = store.reducedMotion
        root.place(playfield, weight = 1f)
        val help = label("", 14, soft, false).apply { setPadding(dp(14), dp(6), dp(14), dp(6)) }
        root.place(help)
        val controls = column(true).apply {
            setPadding(dp(12), dp(5), dp(12), dp(14))
            place(button("Petunjuk", accent) { playfield.submit(BoardAction.Hint) }, weight = 1f)
            if (mode == Mode.ONET) {
                place(button("Acak") { playfield.submit(BoardAction.Shuffle) }, weight = 1f, gap = 8)
            }
            place(button("Ulang") { confirmRetry(run) }, weight = 1f, gap = 8)
        }
        root.place(controls)
        var fullAlert = false
        fun update(state: BoardState) {
            if (run !== active) return
            score.text = "Skor  ${state.score}"
            val left = state.goalLeft.coerceAtLeast(0)
            moves.text = "Langkah  ${state.movesLeft ?: 0}"
            when {
                mode == Mode.ONET -> {
                    progress.text = "$left pasang"
                    help.text = "Maksimal dua belokan. Boleh lewat tepi."
                }
                fruit != null -> {
                    progress.text = "× $left"
                    progress.contentDescription = "Sisa $left $fruit"
                    help.text = "Kumpulkan $left $fruit lagi."
                }
                state.goalKind == "wood" -> {
                    progress.text = "$left kayu"
                    help.text = "Buat kombo di samping kayu untuk memecahkannya."
                }
                state.goalKind == "metal" -> {
                    progress.text = "$left besi"
                    help.text = "Hantam setiap besi dua kali dengan kombo di sisinya."
                }
                state.goalKind == "ice" -> {
                    progress.text = "$left es"
                    help.text = "Pecahkan semua es sebelum langkah habis."
                }
                else -> {
                    progress.text = "$left poin"
                    help.text = "Kumpulkan sisa poin sebelum langkah habis."
                }
            }
            if (run.checkpointFull && !fullAlert) {
                fullAlert = true
                Toast.makeText(this, "Batas simpan tercapai. Lanjutkan tanpa keluar.", Toast.LENGTH_LONG).show()
            }
            if (state.status != Status.PLAYING && result == null && !isFinishing) {
                showResult(run)
            }
        }
        playfield.onStateChanged = ::update
        update(run.state)
    }

    private fun pauseMenu(run: SaveStore.Run) {
        board?.finishAnimations()
        if (run.state.status != Status.PLAYING) return
        AlertDialog.Builder(this)
            .setTitle("${name(run.mode)} · Level ${run.level}")
            .setMessage(copy(run.mode))
            .setNegativeButton("Pilih mode") { _, _ -> chooser() }
            .setPositiveButton("Lanjutkan", null)
            .show()
    }

    private fun confirmRetry(run: SaveStore.Run) {
        board?.finishAnimations()
        if (run.state.status != Status.PLAYING) return
        AlertDialog.Builder(this)
            .setTitle("Ulangi level ini?")
            .setMessage("Keping akan kembali ke susunan awal.")
            .setNegativeButton("Batal", null)
            .setPositiveButton("Ulangi") { _, _ -> play(store.start(run.mode, run.level, run.seed)) }
            .show()
    }

    private fun settings() {
        board?.finishAnimations()
        if (result != null) return
        AlertDialog.Builder(this)
            .setTitle("Suara dan gerak")
            .setMultiChoiceItems(
                arrayOf("Efek suara", "Getaran", "Kurangi gerakan"),
                booleanArrayOf(!sound.muted, sound.haptics, store.reducedMotion)
            ) { _, index, enabled ->
                when (index) {
                    0 -> { sound.muted = !enabled; store.muted = !enabled }
                    1 -> { sound.haptics = enabled; store.haptics = enabled }
                    2 -> { board?.reducedMotion = enabled; store.reducedMotion = enabled }
                }
            }
            .setPositiveButton("Selesai", null)
            .show()
    }

    private fun showResult(run: SaveStore.Run) {
        val won = run.state.status == Status.WON
        val title = if (won) "Level selesai!" else "Langkah habis"
        result = AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage("${name(run.mode)} · Level ${run.level}\nSkor  ${run.state.score}")
            .setCancelable(false)
            .setNegativeButton("Menu") { _, _ -> chooser() }
            .setNeutralButton("Ulangi") { _, _ -> play(store.start(run.mode, run.level, run.seed)) }
            .apply {
                if (won) setPositiveButton("Lanjut") { _, _ -> newGame(run.mode, run.level + 1) }
                else setPositiveButton("Acak baru") { _, _ -> newGame(run.mode, run.level) }
            }
            .show()
    }

    @Deprecated("Android legacy back dispatch for API 24+")
    override fun onBackPressed() {
        val run = active
        if (run == null) super.onBackPressed() else pauseMenu(run)
    }

    override fun onPause() {
        board?.finishAnimations()
        sound.stop()
        super.onPause()
    }

    override fun onDestroy() {
        detachBoard()
        sound.release()
        super.onDestroy()
    }
}
