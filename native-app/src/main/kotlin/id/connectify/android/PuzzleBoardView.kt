package id.connectify.android

import android.content.Context
import android.graphics.*
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import id.connectify.core.*
import java.util.ArrayDeque
import kotlin.math.*

/**
 * One Canvas for the entire board. The rules run exactly once per gesture. Each
 * frame is an immutable *after* state; tile identity, not colour, drives travel.
 * No animation is ever authoritative for score, RNG, or a saved game.
 */
class PuzzleBoardView(
    context: Context,
    private val engine: PuzzleEngine,
    private val sound: GameFeel
) : View(context) {
    var onStateChanged: ((BoardState) -> Unit)? = null
    var reducedMotion = false
    val busy: Boolean get() = frame != null

    private var shown = engine.state
    private val queue = ArrayDeque<BoardFrame>()
    private var frame: BoardFrame? = null
    private var started = 0L
    private var duration = 1f
    private var still = false
    private var hint: BoardFrame? = null
    private val commitBeat = Runnable {
        frame?.let {
            shown = it.state
            advance()
        }
    }
    private val clearHint = Runnable { hint = null; invalidate() }

    // Reuse draw primitives; no decoding, shader creation, or layout inside onDraw.
    private val images = Array(6) { i ->
        context.assets.open("tile/$i.webp").use { stream ->
            requireNotNull(BitmapFactory.decodeStream(stream)) { "Unreadable tile $i" }
        }.apply { prepareToDraw() }
    }
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val dst = RectF()
    private val clip = Path()
    private val plate = RectF()
    private val field = RectF()
    private var surface: Shader? = null
    private var glaze: Shader? = null
    private var side = 0f
    private val anchors = Array(shown.rows * shown.cols) { i -> Pos(i / shown.cols, i % shown.cols) }
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var finger = -1
    private var downX = 0f
    private var downY = 0f
    private var press: Pos? = null
    private var focusCell: Pos? = null

    init {
        isFocusable = true
        isClickable = true
        contentDescription = if (shown.mode == Mode.ONET) "Onet" else "Match 3"
    }

    private data class Piece(
        val tile: Tile, val to: Pos, val x: Float, val y: Float,
        val dx: Float = 0f, val dy: Float = 0f,
        val entering: Boolean = false, val leaving: Boolean = false,
        val ceiling: Int = 0
    )
    private val pieces = ArrayList<Piece>()
    private val movers = ArrayList<Piece>()

    /** Precompute origins once per beat; holes above a refill are outside the clip. */
    private fun prepare(next: BoardFrame) {
        pieces.clear()
        movers.clear()
        val old = HashMap<Long, Pos>()
        val after = next.state
        shown.cells.forEachIndexed { i, t ->
            if (t != null) old[t.id] = Pos(i / shown.cols, i % shown.cols)
        }
        // Count refills per open segment, not per column. Spawn a segment's
        // pieces behind its own ledge so they can never fall through a blocker.
        val ceiling = IntArray(after.cells.size)
        val born = IntArray(after.cells.size)
        if (next.beat == Beat.FALL) {
            val firstOpen = IntArray(after.cols)
            after.cells.forEachIndexed { i, t ->
                if (t != null) {
                    val col = i % after.cols
                    if (isSolid(t)) firstOpen[col] = i / after.cols + 1
                    else if (t.id !in old) {
                        ceiling[i] = firstOpen[col]
                        born[ceiling[i] * after.cols + col]++
                    }
                }
            }
        }
        after.cells.forEachIndexed { i, t ->
            if (t == null) return@forEachIndexed
            val p = Pos(i / after.cols, i % after.cols)
            val from = old.remove(t.id)
            val x = p.col + t.width * .5f
            val y = p.row + t.height * .5f
            val dx = if (from == null) 0f else from.col - p.col.toFloat()
            val dy = when {
                from != null -> from.row - p.row.toFloat()
                next.beat == Beat.FALL -> -born[ceiling[i] * after.cols + p.col].toFloat()
                else -> 0f
            }
            val sprite = Piece(t, p, x, y, dx, dy, entering = from == null, ceiling = ceiling[i])
            if (from != p) movers.add(sprite) else pieces.add(sprite)
        }
        for (p in old.values) {
            val t = shown[p] ?: continue
            movers.add(Piece(t, p, p.col + t.width * .5f, p.row + t.height * .5f, leaving = true))
        }
    }

    fun submit(action: BoardAction) {
        if (busy || !isEnabled || shown.status != Status.PLAYING) return
        cancelTouch()
        removeCallbacks(clearHint)
        hint = null
        still = reducedMotion || Settings.Global.getFloat(context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        queue.addAll(engine.act(action))
        advance()
    }

    private fun advance() {
        while (queue.isNotEmpty()) {
            val event = queue.removeFirst()
            sound.play(event.beat, event.chain, this)
            if (event.beat == Beat.HINT) {
                hint = event
                postDelayed(clearHint, 2400L)
            }
            // Hints and selections must not block a quick second tap.
            if (event.beat == Beat.SELECT || event.beat == Beat.HINT) {
                shown = event.state
                continue
            }
            prepare(event)
            started = SystemClock.uptimeMillis()
            duration = if (still) {
                when (event.beat) {
                    Beat.LINK -> 145f
                    Beat.INVALID -> 96f
                    else -> 32f
                }
            } else when (event.beat) {
                Beat.SWAP -> 124f
                Beat.INVALID -> 145f
                Beat.SHUFFLE -> 330f
                Beat.LINK -> 184f
                Beat.CLEAR -> 158f
                Beat.SPECIAL -> 223f
                Beat.FALL -> 182f + min(95f, movers.maxOfOrNull { abs(it.dy) * 15f } ?: 0f)
                Beat.WIN -> 285f
                Beat.LOSE -> 135f
                else -> 90f
            }
            frame = event
            invalidate()
            return
        }
        shown = engine.state
        frame = null
        pieces.clear()
        movers.clear()
        invalidate()
        onStateChanged?.invoke(shown)
    }

    fun finishAnimations() {
        cancelTouch()
        removeCallbacks(clearHint)
        removeCallbacks(commitBeat)
        hint = null
        queue.clear()
        if (busy) advance() else invalidate()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(clearHint)
        removeCallbacks(commitBeat)
        cancelTouch()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val border = if (shown.mode == Mode.ONET) 1.02f else .35f
        val availW = w - paddingLeft - paddingRight
        val availH = h - paddingTop - paddingBottom
        side = min(availW / (shown.cols + border), availH / (shown.rows + border)).coerceAtLeast(0f)
        if (side == 0f) return
        val l = paddingLeft + (availW - shown.cols * side) * .5f
        val t = paddingTop + (availH - shown.rows * side) * .5f
        field.set(l, t, l + shown.cols * side, t + shown.rows * side)
        val rim = (.5f * border - .035f) * side
        plate.set(field)
        plate.inset(-rim, -rim)
        clip.reset()
        clip.addRoundRect(field, side * .16f, side * .16f, Path.Direction.CW)
        surface = LinearGradient(0f, plate.top, 0f, plate.bottom,
            0xff393458.toInt(), 0xff19162e.toInt(), Shader.TileMode.CLAMP)
        glaze = LinearGradient(0f, -side * .46f, 0f, side * .38f,
            0xfffffff7.toInt(), 0xfff5e7d3.toInt(), Shader.TileMode.CLAMP)
    }

    private fun anchorAt(x: Float, y: Float): Pos? {
        if (side <= 0 || !field.contains(x, y)) return null
        val col = ((x - field.left) / side).toInt().coerceIn(0, shown.cols - 1)
        val row = ((y - field.top) / side).toInt().coerceIn(0, shown.rows - 1)
        val at = Pos(row, col)
        if (shown[at] != null || shown.mode == Mode.MATCH3) return at
        // Some Onet pieces occupy multiple cells but only store their top-left anchor.
        shown.cells.forEachIndexed { i, tile ->
            if (tile != null) {
                val left = i % shown.cols
                val top = i / shown.cols
                if (col in left until left + tile.width && row in top until top + tile.height)
                    return Pos(top, left)
            }
        }
        return null
    }

    private fun cancelTouch() {
        finger = -1
        press = null
        parent?.requestDisallowInterceptTouchEvent(false)
        invalidate()
    }

    override fun performClick(): Boolean {
        super.performClick()
        val at = focusCell
        if (at != null && press == null) submit(BoardAction.Tap(at))
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled || busy || shown.status != Status.PLAYING) {
            if (finger != -1) cancelTouch()
            return true
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                focusCell = null
                downX = event.x
                downY = event.y
                press = anchorAt(downX, downY) ?: return true
                finger = event.getPointerId(0)
                parent?.requestDisallowInterceptTouchEvent(true)
                invalidate()
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> cancelTouch()
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                val at = press ?: return true
                val idx = event.findPointerIndex(finger)
                if (idx < 0) { cancelTouch(); return true }
                val dx = event.getX(idx) - downX
                val dy = event.getY(idx) - downY
                val drag = max(abs(dx), abs(dy))
                if (shown.mode == Mode.MATCH3 && drag >= max(slop.toFloat(), side * .32f)) {
                    val to = if (abs(dx) > abs(dy)) Pos(at.row, at.col + dx.sign.toInt())
                             else Pos(at.row + dy.sign.toInt(), at.col)
                    cancelTouch()
                    if (to.row in 0 until shown.rows && to.col in 0 until shown.cols)
                        submit(BoardAction.Swap(at, to))
                } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                    if (drag <= max(slop.toFloat(), side * .42f)) {
                        performClick()
                        submit(BoardAction.Tap(at))
                    } else cancelTouch()
                } else if (shown.mode == Mode.ONET && drag > side * .55f) cancelTouch()
            }
        }
        return true
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val at = focusCell ?: Pos(0, 0)
        val to = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> Pos(at.row - 1, at.col)
            KeyEvent.KEYCODE_DPAD_DOWN -> Pos(at.row + 1, at.col)
            KeyEvent.KEYCODE_DPAD_LEFT -> Pos(at.row, at.col - 1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> Pos(at.row, at.col + 1)
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_SPACE -> {
                focusCell = at
                if (event.repeatCount == 0) performClick()
                return true
            }
            else -> return super.onKeyDown(keyCode, event)
        }
        if (to.row !in 0 until shown.rows || to.col !in 0 until shown.cols)
            return super.onKeyDown(keyCode, event)
        focusCell = to
        invalidate()
        return true
    }

    private fun fill(argb: Long): Paint {
        pen.style = Paint.Style.FILL
        pen.color = argb.toInt()
        return pen
    }

    private fun edge(argb: Long, weight: Float): Paint {
        pen.style = Paint.Style.STROKE
        pen.strokeWidth = side * weight
        pen.color = argb.toInt()
        return pen
    }

    private fun drawPlate(canvas: Canvas) {
        val s = side
        val radius = s * if (shown.mode == Mode.ONET) .50f else .29f
        fill(0xffffffff).shader = surface
        canvas.drawRoundRect(plate, radius, radius, pen)
        pen.shader = null
        canvas.drawRoundRect(plate, radius, radius, edge(0xff565077, .026f))
        val well = s * .14f
        for (r in 0 until shown.rows) for (c in 0 until shown.cols) {
            val x = field.left + c * s
            val y = field.top + r * s
            canvas.drawRoundRect(x + s * .018f, y + s * .018f, x + s * .982f, y + s * .982f,
                well, well, fill(if ((c + r) % 2 == 0) 0x5a100e28 else 0x26100e28))
        }
    }

    private fun isSolid(tile: Tile) =
        tile.obstacle == "wood" || tile.obstacle == "stone" || tile.obstacle.startsWith("metal")

    private fun drawTile(
        canvas: Canvas, tile: Tile, x: Float, y: Float, size: Float,
        accent: Long, pressed: Boolean
    ) {
        if (size < .01f) return
        val s = side
        val w = s * (tile.width * .5f - .041f)
        val h = s * (tile.height * .5f - .043f)
        val r = s * .155f
        val factor = when {
            pressed -> .91f
            accent != 0L -> 1.015f
            else -> 1f
        } * size
        val count = canvas.save()
        canvas.translate(x, y)
        canvas.scale(factor, factor)
        val onet = shown.mode == Mode.ONET
        val covered = isSolid(tile)
        if (onet) {
            canvas.drawRoundRect(-w, -h, w, h, r, r, fill(0xffad8b75))
            fill(0xffffffff).shader = glaze
            canvas.drawRoundRect(-w, -h, w, h - s * .063f, r, r, pen)
            pen.shader = null
        } else if (!covered) {
            canvas.drawOval(-w * .64f, h * .68f, w * .64f, h * .95f, fill(0x64110d26))
            if (accent != 0L) canvas.drawRoundRect(-w, -h, w, h, r, r, fill(0x3bffffff))
        }

        if (!covered) {
            val rad = min(w, h) * (if (onet) .924f else 1.01f)
            val lift = if (onet) -.03f * s else 0f
            dst.set(-rad, -rad + lift, rad, rad + lift)
            canvas.drawBitmap(images[tile.color.mod(images.size)], null, dst, bitmapPaint)
        }
        if (tile.obstacle.isNotEmpty() && tile.obstacle != "ice")
            obstacle(canvas, tile.obstacle, w, h, r)
        if (tile.special.isNotEmpty()) special(canvas, tile.special, w, h, r)
        if (tile.openSide.isNotEmpty()) {
            val angle = when (tile.openSide) { "up" -> 0f; "right" -> 90f; "down" -> 180f; else -> 270f }
            val mark = canvas.save()
            canvas.rotate(angle)
            val y0 = -if (angle == 0f || angle == 180f) h else w
            canvas.drawRoundRect(-.17f*s, y0, .17f*s, y0 + .19f*s, .06f*s, .06f*s, fill(0xff302448))
            path.rewind()
            path.moveTo(-.085f*s, y0 + .126f*s)
            path.lineTo(0f, y0 + .054f*s)
            path.lineTo(.085f*s, y0 + .126f*s)
            canvas.drawPath(path, edge(0xffffdb70, .043f))
            canvas.restoreToCount(mark)
        }
        if (accent != 0L) {
            canvas.drawRoundRect(-w, -h, w, h, r, r, edge(0xff211834, .119f))
            canvas.drawRoundRect(-w, -h, w, h, r, r, edge(accent, .073f))
        }
        canvas.restoreToCount(count)
    }

    private fun obstacle(c: Canvas, type: String, w: Float, h: Float, r: Float) {
        val s = side
        when (type) {
            "ice", "gem" -> {
                c.drawRoundRect(-w, -h, w, h, r, r, fill(0x584ecfff))
                c.drawRoundRect(-w, -h, w, h, r, r, edge(0xff87eaff, .049f))
                c.drawLine(-w + .03f*s, .055f*s, .06f*s, -h + .03f*s, edge(0xa7efffff, .073f))
                c.drawLine(.128f*s, h - .035f*s, w - .04f*s, .14f*s, edge(0xffc5faff, .038f))
                c.drawLine(-w + .075f*s, -.096f*s, -.096f*s, -h + .075f*s, edge(0xffefffff, .04f))
            }
            "wood" -> {
                c.drawRoundRect(-w, -h, w, h, r, r, fill(0xff995737))
                c.drawRoundRect(-w, -h, w, h, r, r, edge(0xffffbc6f, .055f))
                for (i in -1..1) c.drawLine(-w*.8f, h*i*.55f, w*.8f, h*i*.55f, edge(0xff6f402e,.028f))
                c.drawLine(-w*.84f, h*.84f, w*.84f, -h*.84f, edge(0xfffdba6d,.107f))
            }
            "stone", "metal-1", "metal-2" -> {
                c.drawRoundRect(-w, -h, w, h, r, r, fill(0xff595473))
                c.drawRoundRect(-w, -h, w, h, r, r, edge(0xff999bbb, .047f))
                c.drawLine(-.17f*s, 0f, .17f*s, 0f, edge(0xffe0e2f2, .066f))
                if (type == "metal-2") c.drawLine(0f, -.17f*s, 0f, .17f*s, edge(0xffe0e2f2, .066f))
            }
        }
    }

    private fun special(c: Canvas, kind: String, w: Float, h: Float, r: Float) {
        val s = side
        c.drawRoundRect(-w, -h, w, h, r, r, edge(0xffffcb59, .04f))
        val x = .286f*s
        val y = .286f*s
        c.drawCircle(x, y, .183f*s, fill(0xff301f45))
        c.drawCircle(x, y, .18f*s, edge(0xffffd277,.026f))
        when (kind) {
            "striped_h", "striped_v" -> {
                val n = c.save()
                c.translate(x, y)
                if (kind == "striped_v") c.rotate(90f)
                for (i in -1..1)
                    c.drawLine(-.088f*s, .062f*s*i, .088f*s, .062f*s*i, edge(0xffffefca, .032f))
                c.restoreToCount(n)
            }
            "bomb_3x3" -> {
                c.drawCircle(x, y, .064f*s, fill(0xffff9653))
                c.drawCircle(x, y, .112f*s, edge(0xffffedbf,.022f))
            }
            "rainbow" -> for (i in 0..5)
                c.drawArc(x - .1f*s, y - .1f*s, x + .1f*s, y + .1f*s,
                    i * 60f, 48f, false, edge(spectrum[i], .068f))
        }
    }

    private fun highlight(p: Pos, state: BoardState, effect: BoardFrame?): Long {
        if (effect != null && effect.beat != Beat.CLEAR && effect.beat != Beat.SPECIAL && p in effect.affected) {
            when (effect.beat) {
                Beat.LINK -> return 0xff52ffe1
                Beat.INVALID -> return 0xffff605e
                Beat.HINT -> return 0xffffdb62
                else -> Unit
            }
        }
        return when {
            state.selected == p -> 0xff52ffe1
            press == p || (isFocused && focusCell == p) -> 0xfff5ffff
            else -> 0L
        }
    }

    private fun drawPiece(c: Canvas, piece: Piece, event: BoardFrame, t: Float) {
        val beat = event.beat
        val u = if (still) 1f else t
        val ease = u * u * (3 - 2 * u)
        var distance = 1f - ease
        var scale = 1f
        var shake = 0f
        if (!still) {
            when (beat) {
                Beat.FALL -> {
                    val f = (u / .79f).coerceAtMost(1f)
                    distance = 1f - f * f
                    if (u > .79f && (piece.dy != 0f || piece.dx != 0f)) {
                        val bounce = sin((u - .79f) * (PI.toFloat() / .21f))
                        scale = 1f - .055f * bounce
                    }
                }
                Beat.INVALID -> if (piece.to in event.affected && piece.dx == 0f && piece.dy == 0f)
                    shake = sin(u * (PI.toFloat() * 4)) * (1f - u) * .067f
                Beat.SHUFFLE -> scale = 1f - sin(PI.toFloat() * u) * .48f
                else -> Unit
            }
        }
        if (piece.leaving) scale *= if (u <= .22f) 1f + u * .48f
            else 1.1056f * (1f - (u - .22f) / .78f).coerceIn(0f, 1f)
        if (piece.entering && beat != Beat.FALL) scale *= ease
        val x = field.left + side * (piece.x + distance * piece.dx + shake)
        val y = field.top + side * (piece.y + distance * piece.dy)
        val accent = if (piece.leaving) 0L else highlight(piece.to, event.state, event)
        if (piece.ceiling > 0) {
            val n = c.save()
            c.clipRect(field.left, field.top + side * piece.ceiling, field.right, field.bottom)
            drawTile(c, piece.tile, x, y, scale, accent, false)
            c.restoreToCount(n)
        } else drawTile(c, piece.tile, x, y, scale, accent, false)
    }

    // Ice is attached to a square, not to the fruit moving behind it.
    private fun drawIce(c: Canvas, state: BoardState) {
        if (state.mode != Mode.MATCH3) return
        for (i in state.cells.indices) {
            if (state.cells[i]?.obstacle == "ice") {
                val p = anchors[i]
                val save = c.save()
                c.translate(lineX(p), lineY(p))
                obstacle(c, "ice", side * .45f, side * .45f, side * .155f)
                c.restoreToCount(save)
            }
        }
    }

    private fun lineX(p: Pos) = field.left + side * (p.col + .5f).coerceIn(-.25f, shown.cols + .25f)
    private fun lineY(p: Pos) = field.top + side * (p.row + .5f).coerceIn(-.25f, shown.rows + .25f)

    private fun drawRoute(c: Canvas, event: BoardFrame, progress: Float) {
        val points = event.path
        if (points.size < 2 || (event.beat != Beat.LINK && event.beat != Beat.HINT)) return
        val color = if (event.beat == Beat.LINK) 0xff33f7d6 else 0xffffc848
        var length = 0f
        for (i in 1 until points.size)
            length += hypot(lineX(points[i]) - lineX(points[i - 1]), lineY(points[i]) - lineY(points[i - 1]))
        var remaining = length * min(1f, progress * 1.7f)
        var x = lineX(points[0])
        var y = lineY(points[0])
        path.rewind()
        path.moveTo(x, y)
        for (i in 1 until points.size) {
            val dx = lineX(points[i]) - x
            val dy = lineY(points[i]) - y
            val d = hypot(dx, dy)
            if (d <= .0001f) continue
            val q = min(remaining / d, 1f)
            x += dx * q
            y += dy * q
            path.lineTo(x, y)
            remaining -= d
            if (remaining <= 0f) break
        }
        c.drawPath(path, edge(0xb3111133, .16f))
        c.drawPath(path, edge(color, .104f))
        c.drawPath(path, edge(0xfff8ffff, .04f))
        c.drawCircle(x, y, side * .117f, fill(color))
        c.drawCircle(x, y, side * .072f, fill(0xffffffff))
    }

    /**
     * A special's creation and its detonation are different: never sweep a
     * stripe merely because it just appeared. Also check actual affected cells
     * so fusions cannot advertise a clear that did not happen.
     */
    private fun specialWave(c: Canvas, event: BoardFrame, t: Float) {
        val u = (t * 1.5f).coerceAtMost(1f)
        val alpha = (235 * (1f - t)).toInt()
        val spark = sin(t * PI.toFloat())
        val n = c.save()
        c.clipRect(field)
        var budget = 6
        for (i in event.affected.indices) {
            val p = event.affected[i]
            val old = shown[p]?.special ?: continue
            val x = lineX(p)
            val y = lineY(p)
            if (event.state[p]?.special?.isNotEmpty() == true) {
                edge(0xfffed477, .04f).alpha = alpha
                c.drawCircle(x, y, side * (.56f - .2f * u), pen)
                continue
            }
            if (old.isEmpty() || budget-- <= 0) continue
            when (old) {
                "striped_v", "striped_h" -> {
                    val vertical = old == "striped_v"
                    var lo = if (vertical) p.row else p.col
                    var hi = lo
                    for (j in event.affected.indices) {
                        val q = event.affected[j]
                        if (if (vertical) q.col == p.col else q.row == p.row) {
                            val k = if (vertical) q.row else q.col
                            lo = min(k, lo)
                            hi = max(k, hi)
                        }
                    }
                    val pivot = if (vertical) p.row else p.col
                    val a = (lo - pivot - .45f) * side * u
                    val b = (hi - pivot + .45f) * side * u
                    for (pass in 0..1) {
                        if (pass == 0) edge(0xff61dffc, .24f * spark).alpha = alpha / 2
                        else edge(0xfffffff1, .088f * spark).alpha = alpha
                        if (vertical) c.drawLine(x, y + a, x, y + b, pen)
                        else c.drawLine(x + a, y, x + b, y, pen)
                    }
                }
                "rainbow" -> {
                    val count = min(event.affected.size, 12)
                    for (j in 0 until count) {
                        val q = event.affected[j * event.affected.size / count]
                        edge(spectrum[j % spectrum.size], .04f).alpha = alpha
                        c.drawLine(x, y, x + (lineX(q) - x) * u, y + (lineY(q) - y) * u, pen)
                    }
                }
                "bomb_3x3" -> {
                    edge(0xffffba56, .12f * spark).alpha = alpha
                    c.drawCircle(x, y, side * (.2f + 1.38f * u), pen)
                }
            }
        }
        c.restoreToCount(n)
    }

    private val spectrum = longArrayOf(0xffff5b75, 0xffff9133, 0xffffdf67,
        0xff52ffe1, 0xff7faeff, 0xffe78eff)

    // Fixed cost even for a screen-wide special. No particle objects or timers.
    private fun burst(c: Canvas, event: BoardFrame, t: Float) {
        if (still || event.affected.isEmpty()) return
        val big = event.beat == Beat.SPECIAL
        val u = ((t - .18f) / .82f).coerceIn(0f, 1f)
        if (u <= 0f || u >= 1f) return
        val n = min(event.affected.size, 14)
        val step = if (big) 7 else 5
        val distance = side * u * (2 - u) * if (big) .96f else .71f
        val radius = side * (.065f + min(event.chain, 4) * .006f) * (1 - u)
        for (i in 0 until n) {
            val p = event.affected[i * event.affected.size / n]
            val old = shown[p]
            val x = lineX(p) + ((old?.width ?: 1) - 1) * side * .5f
            val y = lineY(p) + ((old?.height ?: 1) - 1) * side * .5f
            if (big && i < 4) {
                edge(0xfff6d780, .044f).alpha = (170 * (1 - u)).toInt()
                c.drawCircle(x, y, side * (.3f + .78f * u), pen)
            }
            for (j in 0 until step) {
                val a = (i * .52 + j * 2 * PI / step).toFloat()
                val col = if (j % 3 == 0) 0xfffffff7 else spectrum[(i + j) % 6]
                c.drawCircle(x + cos(a) * distance, y + sin(a) * distance + side * (.26f * u * u),
                    radius, fill(col))
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (side <= 0f) return
        drawPlate(canvas)
        val event = frame
        if (event == null) {
            val state = shown
            for (i in state.cells.indices) {
                val tile = state.cells[i] ?: continue
                val p = anchors[i]
                val x = field.left + side * (p.col + tile.width * .5f)
                val y = field.top + side * (p.row + tile.height * .5f)
                drawTile(canvas, tile, x, y, 1f, highlight(p, state, hint), press == p)
            }
            drawIce(canvas, state)
            hint?.let { drawRoute(canvas, it, 1f) }
            return
        }
        val t = ((SystemClock.uptimeMillis() - started) / duration).coerceIn(0f, 1f)
        val save = canvas.save()
        if (event.beat == Beat.FALL) canvas.clipPath(clip)
        for (i in pieces.indices) drawPiece(canvas, pieces[i], event, t)
        for (i in movers.indices) drawPiece(canvas, movers[i], event, t)
        canvas.restoreToCount(save)
        drawIce(canvas, event.state)
        if (!still && event.beat == Beat.SPECIAL) specialWave(canvas, event, t)
        drawRoute(canvas, event, if (still) 1f else t)
        if (event.beat == Beat.CLEAR || event.beat == Beat.SPECIAL) burst(canvas, event, t)
        if (t < 1f) postInvalidateOnAnimation()
        else {
            // Never mutate the surrounding view hierarchy during a Canvas traversal.
            removeCallbacks(commitBeat)
            post(commitBeat)
        }
    }
}
