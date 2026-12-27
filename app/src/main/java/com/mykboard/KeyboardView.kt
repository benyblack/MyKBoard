package com.mykboard

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.text.TextPaint
import android.text.TextUtils
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import com.mykboard.core.Action
import com.mykboard.core.Key
import com.mykboard.core.Layout
import com.mykboard.core.Layouts
import com.mykboard.core.Lang
import com.mykboard.core.ZWNJ
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

enum class Shift { OFF, ON, CAPS }

/** Buttons beside the keys and suggestions. */
enum class Tool(val icon: Int, val label: String) {
    EMOJI(R.drawable.ic_emoji, "Emoji"),
    MORE(R.drawable.ic_more, "More tools"),
    CLIPBOARD(R.drawable.ic_clipboard, "Clipboard"),
    VOICE(R.drawable.ic_mic, "Voice typing"),
    ONE_HANDED(R.drawable.ic_onehand, "One-handed keyboard"),
    SETTINGS(R.drawable.ic_settings, "Keyboard settings"),
    FULL_WIDTH(R.drawable.ic_expand, "Full-width keyboard"),
    OTHER_SIDE(R.drawable.ic_left, "Move to the other side"),
}

/** Draws the suggestion strip and the keys, and turns touches into key presses and glides. */
@SuppressLint("ViewConstructor")
class KeyboardView(context: Context, theme: Theme) : View(context) {

    interface Listener {
        /** [x] and [y] say where it was touched, in key units of the plain letters page; NaN if unknown. */
        fun onKey(key: Key, x: Float = Float.NaN, y: Float = Float.NaN)
        fun onText(text: String)
        fun onLongPress(key: Key)
        fun onRepeat(key: Key)
        fun onMoveCursor(steps: Int)
        fun onSuggestion(index: Int)
        fun onSuggestionHeld(word: String)
        fun onTool(tool: Tool)

        /** Words to have deleted since the finger began sliding left from backspace; may go down again. */
        fun onDeleteWords(total: Int)
        fun onDeleteWordsEnd()
        fun onGlideStart()

        /** Trace in key units. Returns false if it matched no word. */
        fun onGlide(xs: FloatArray, ys: FloatArray, count: Int): Boolean
        fun onGlideProgress(xs: FloatArray, ys: FloatArray, count: Int)
    }

    private val accessibility = KeyAccessibility(this)

    lateinit var listener: Listener
    var glideEnabled = true
    var haptics = true
    var longPressMs = 320L
    var side = Side.FULL
        set(value) { if (field != value) { field = value; arrange() } }

    /** Rows on the letters page; other pages stretch to the same height. */
    var letterRows = 4
        set(value) { if (field != value) { field = value; requestLayout() } }

    var layout: Layout = Layouts.letters(Lang.EN)
        set(value) { field = value; cancelTouches(); arrange() }
    var lang = Lang.EN
    var oneLanguage = false
        set(value) {
            field = value
            label.typeface = font(bold = false)
            invalidate()
        }
    var shift = Shift.OFF
        set(value) { if (field != value) { field = value; invalidate() } }
    var enterIcon = R.drawable.ic_enter
        set(value) { field = value; invalidate() }
    var heightPercent = 100
        set(value) { if (field != value) { field = value; requestLayout() } }

    private var suggestions = emptyList<String>()
    private var emphasised = false

    /** [emphasise] marks the first word as the one space will commit. */
    fun setSuggestions(words: List<String>, emphasise: Boolean) {
        if (words.isNotEmpty()) showTools = false
        if (words == suggestions && emphasise == emphasised) return
        suggestions = words
        emphasised = emphasise
        contentChanged()
    }

    /** The strip shows tools instead of suggestions; also whenever there is nothing to suggest. */
    private var showTools = false
    private val toolbar = listOf(Tool.CLIPBOARD, Tool.VOICE, Tool.ONE_HANDED, Tool.SETTINGS)

    // --- Geometry -------------------------------------------------------------------------------

    private class Cell(val key: Key, val rect: RectF)

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density
    private val stripHeight = dp(46f)
    private val sidePad = dp(3f)
    private var keysHeight = 0f
    private var rowHeight = 0f
    private var unit = 1f
    var bottomInset = 0
        private set
    private var keysLeft = 0f
    private var cells = emptyList<Cell>()

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        keysHeight = dp(if (landscape) 42f else 62f) * heightPercent / 100f * letterRows
        // Read here as well: a view rebuilt after a display change may not get a new insets callback.
        rootWindowInsets?.let { bottomInset = bottomOf(it) }
        val height = stripHeight + keysHeight + dp(4f) + bottomInset
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), height.roundToInt())
    }

    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) = arrange()

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        if (bottomOf(insets) != bottomInset) requestLayout()
        return insets
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        requestApplyInsets()
    }

    private fun bottomOf(insets: WindowInsets) =
        insets.getInsets(WindowInsets.Type.navigationBars() or WindowInsets.Type.displayCutout()).bottom

    private fun arrange() {
        val keysWidth = if (side == Side.FULL) width.toFloat() else width * ONE_HANDED_WIDTH
        val shift = if (side == Side.RIGHT) width - keysWidth else 0f
        keysLeft = shift + sidePad
        unit = (keysWidth - 2 * sidePad) / layout.columns
        rowHeight = keysHeight / layout.rows.size
        cells = layout.placed.map {
            val left = keysLeft + it.left * unit
            val top = stripHeight + it.row * rowHeight
            Cell(it.key, RectF(left, top, left + it.key.weight * unit, top + rowHeight))
        }
        val margin = if (side == Side.LEFT) keysWidth else 0f
        sideButtons = if (side == Side.FULL) emptyList() else listOf(Tool.FULL_WIDTH, Tool.OTHER_SIDE).mapIndexed { i, tool ->
            val top = stripHeight + keysHeight * (0.2f + 0.35f * i)
            ToolButton(tool, RectF(margin, top, margin + width - keysWidth, top + keysHeight * 0.25f))
        }
        contentChanged()
    }

    private class ToolButton(val tool: Tool, val rect: RectF)

    /** Shown in the free space of the one-handed keyboard. */
    private var sideButtons = emptyList<ToolButton>()

    private val stripEnd get() = dp(44f)

    /** What the strip shows now, left to right. */
    private fun stripButtons(): List<ToolButton> {
        val ends = listOf(
            ToolButton(Tool.EMOJI, RectF(0f, 0f, stripEnd, stripHeight)),
            ToolButton(Tool.MORE, RectF(width - stripEnd, 0f, width.toFloat(), stripHeight)),
        )
        if (!showTools && suggestions.isNotEmpty()) return ends
        val w = (width - 2 * stripEnd) / toolbar.size
        return ends + toolbar.mapIndexed { i, tool -> ToolButton(tool, RectF(stripEnd + i * w, 0f, stripEnd + (i + 1) * w, stripHeight)) }
    }

    /** The key at a point, or the nearest one in that row (rows may be indented). */
    private fun cellAt(x: Float, y: Float): Cell? {
        val row = ((y - stripHeight) / rowHeight).toInt().coerceIn(0, layout.rows.size - 1)
        val top = stripHeight + row * rowHeight
        return cells.filter { abs(it.rect.top - top) < 1f }
            .minByOrNull { maxOf(it.rect.left - x, x - it.rect.right, 0f) }
    }

    // --- Touch ----------------------------------------------------------------------------------

    private class Touch(val id: Int, val cell: Cell, val x: Float, val y: Float) {
        var popup = -1
        var repeating = false
        var consumed = false
        var cursorX = Float.NaN
        var deleted = -1 // words, once sliding left from backspace
    }

    private val handler = Handler(Looper.getMainLooper())
    private var touch: Touch? = null
    private var stripTouch = -1
    private var toolTouch: Tool? = null
    private var gliding = false
    private var traceX = FloatArray(512)
    private var traceY = FloatArray(512)
    private var traceCount = 0
    private var lastProgress = 0L

    private val longPress = Runnable { onLongPress() }
    private var stripWord = ""
    private val stripHold = Runnable {
        if (stripTouch < 0) return@Runnable
        stripTouch = -1
        if (haptics) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        invalidate()
        listener.onSuggestionHeld(stripWord)
    }
    private val repeat = object : Runnable {
        override fun run() {
            val t = touch ?: return
            t.repeating = true
            listener.onRepeat(t.cell.key)
            handler.postDelayed(this, 55)
        }
    }

    private fun cancelTouches() {
        handler.removeCallbacksAndMessages(null)
        touch = null
        stripTouch = -1
        toolTouch = null
        gliding = false
        traceCount = 0
        invalidate()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        cancelTouches()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val i = e.actionIndex
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> down(e.getPointerId(i), e.getX(i), e.getY(i))
            MotionEvent.ACTION_MOVE -> if (stripTouch >= 0) {
                if (e.y > stripHeight || suggestionAt(e.x) != stripTouch) handler.removeCallbacks(stripHold)
            } else touch?.let { t ->
                val p = e.findPointerIndex(t.id)
                if (p >= 0) {
                    for (h in 0 until e.historySize) move(t, e.getHistoricalX(p, h), e.getHistoricalY(p, h))
                    move(t, e.getX(p), e.getY(p))
                    if (gliding) reportProgress(e.eventTime)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> up(e.getPointerId(i), e.getX(i), e.getY(i))
            MotionEvent.ACTION_CANCEL -> cancelTouches()
        }
        return true
    }

    private fun down(id: Int, x: Float, y: Float) {
        if (gliding) return
        toolTouch = toolAt(x, y)
        if (toolTouch != null || y < stripHeight) {
            stripTouch = if (toolTouch == null) suggestionAt(x) else -1
            handler.removeCallbacks(stripHold)
            if (stripTouch >= 0) {
                stripWord = suggestions[stripTouch]
                handler.postDelayed(stripHold, longPressMs + 130)
            }
            invalidate()
            return
        }
        // Typing with two thumbs: the next key goes down before the previous one is up.
        touch?.let { finish(it) }
        val cell = cellAt(x, y) ?: return
        touch = Touch(id, cell, x, y)
        traceCount = 0
        addPoint(x, y)
        if (haptics) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        when (cell.key.action) {
            Action.BACKSPACE -> handler.postDelayed(repeat, 380)
            Action.LANGUAGE -> handler.postDelayed(longPress, longPressMs + 130)
            else -> if (cell.key.alternates.isNotEmpty()) handler.postDelayed(longPress, longPressMs)
        }
        invalidate()
    }

    private fun onLongPress() {
        val t = touch ?: return
        if (gliding) return
        if (haptics) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        if (t.cell.key.action == Action.LANGUAGE) {
            t.consumed = true
            listener.onLongPress(t.cell.key)
        } else {
            t.popup = popupIndex(t, t.x)
        }
        invalidate()
    }

    private fun move(t: Touch, x: Float, y: Float) {
        if (t.popup >= 0) {
            val index = popupIndex(t, x)
            if (index != t.popup) { t.popup = index; invalidate() }
            return
        }
        if (t.repeating || t.consumed && t.cursorX.isNaN()) return
        if (t.cell.key.action == Action.SPACE) {
            moveCursor(t, x)
            return
        }
        if (t.cell.key.action == Action.BACKSPACE) {
            slideDelete(t, x)
            return
        }
        if (!glideEnabled || !t.cell.key.isLetter) return
        addPoint(x, y)
        if (!gliding && hypot((x - t.x) / unit, (y - t.y) / rowHeight) > GLIDE_START) {
            gliding = true
            handler.removeCallbacks(longPress)
            listener.onGlideStart()
        }
        if (gliding) invalidate()
    }

    private fun slideDelete(t: Touch, x: Float) {
        val words = ((t.x - x - dp(12f)) / dp(26f)).toInt().coerceAtLeast(0)
        if (t.deleted < 0) {
            if (words == 0) return
            handler.removeCallbacks(repeat)
        }
        if (words == t.deleted) return
        t.deleted = words
        if (haptics) performHapticFeedback(HapticFeedbackConstants.TEXT_HANDLE_MOVE)
        listener.onDeleteWords(words)
    }

    private fun moveCursor(t: Touch, x: Float) {
        if (t.cursorX.isNaN()) {
            if (abs(x - t.x) < dp(18f)) return
            t.cursorX = x
            t.consumed = true
        }
        val step = dp(11f)
        val steps = ((x - t.cursorX) / step).toInt()
        if (steps != 0) {
            t.cursorX += steps * step
            if (haptics) performHapticFeedback(HapticFeedbackConstants.TEXT_HANDLE_MOVE)
            listener.onMoveCursor(steps)
        }
    }

    private fun up(id: Int, x: Float, y: Float) {
        handler.removeCallbacks(stripHold)
        toolTouch?.let { tool ->
            toolTouch = null
            invalidate()
            if (toolAt(x, y) == tool) {
                if (haptics) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                press(tool)
            }
            return
        }
        if (stripTouch >= 0 && y < stripHeight * 1.3f) {
            val index = stripTouch
            stripTouch = -1
            invalidate()
            if (index == suggestionAt(x)) {
                if (haptics) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                listener.onSuggestion(index)
            }
            return
        }
        stripTouch = -1
        touch?.let { if (it.id == id) finish(it) }
    }

    private fun finish(t: Touch) {
        handler.removeCallbacksAndMessages(null)
        touch = null
        val wasGliding = gliding
        gliding = false
        invalidate()
        when {
            t.popup >= 0 -> listener.onText(shifted(t.cell.key.alternates[t.popup]))
            t.deleted >= 0 -> listener.onDeleteWordsEnd()
            t.repeating || t.consumed -> Unit
            wasGliding -> {
                val (xs, ys) = trace()
                if (!listener.onGlide(xs, ys, xs.size) && isNear(t)) tapped(t)
            }
            else -> tapped(t)
        }
    }

    private fun tapped(t: Touch) = listener.onKey(t.cell.key, unitX(t.x), unitY(t.y))

    private fun unitX(x: Float) = (x - keysLeft) / unit
    private fun unitY(y: Float) = (y - stripHeight) / rowHeight - (layout.rows.size - 4)

    private fun toolAt(x: Float, y: Float) = (stripButtons() + sideButtons).firstOrNull { it.rect.contains(x, y) }?.tool

    private fun press(tool: Tool) {
        if (tool == Tool.MORE) {
            showTools = !showTools
            contentChanged()
        } else {
            listener.onTool(tool)
        }
    }

    /** A sloppy tap can look like the start of a glide. */
    private fun isNear(t: Touch): Boolean {
        val last = traceCount - 1
        return last >= 0 && hypot((traceX[last] - t.x) / unit, (traceY[last] - t.y) / rowHeight) < 1f
    }

    private fun addPoint(x: Float, y: Float) {
        if (traceCount == traceX.size) {
            traceX = traceX.copyOf(traceCount * 2)
            traceY = traceY.copyOf(traceCount * 2)
        }
        traceX[traceCount] = x
        traceY[traceCount++] = y
    }

    /** The trace in key units of the plain letters page, whatever rows are above it. */
    private fun trace() = FloatArray(traceCount) { unitX(traceX[it]) } to
        FloatArray(traceCount) { unitY(traceY[it]) }

    private fun reportProgress(now: Long) {
        if (now - lastProgress < 90) return
        lastProgress = now
        val (xs, ys) = trace()
        listener.onGlideProgress(xs, ys, xs.size)
    }

    private fun shifted(s: String) = if (shift == Shift.OFF) s else s.uppercase()

    // --- Popup with alternates --------------------------------------------------------------------

    private fun popupRect(t: Touch): RectF {
        val n = t.cell.key.alternates.size
        val w = maxOf(unit, dp(38f)) * n
        val h = rowHeight * 0.95f
        val left = (t.cell.rect.centerX() - w / n / 2).coerceIn(sidePad, maxOf(sidePad, width - sidePad - w))
        val top = maxOf(0f, t.cell.rect.top - h)
        return RectF(left, top, left + w, top + h)
    }

    private fun popupIndex(t: Touch, x: Float): Int {
        val r = popupRect(t)
        val n = t.cell.key.alternates.size
        return ((x - r.left) / (r.width() / n)).toInt().coerceIn(0, n - 1)
    }

    // --- Drawing ----------------------------------------------------------------------------------

    private val colors = Palette(context, theme)
    val dark get() = colors.dark
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val persianFont by lazy { resources.getFont(R.font.vazirmatn_medium) }
    private val persianBold by lazy { resources.getFont(R.font.vazirmatn_bold) }

    private fun font(bold: Boolean): Typeface = when {
        lang.rtl -> if (bold) persianBold else persianFont
        else -> if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }

    private val trail = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(6f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = colors.accent
        alpha = 170
    }
    private val trailPath = Path()
    private val icons = HashMap<Int, Drawable>()

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(colors.background)
        drawSuggestions(canvas)
        val active = touch
        for (b in stripButtons() + sideButtons) drawTool(canvas, b)
        for (cell in cells) drawKey(canvas, cell, pressed = active?.cell === cell && !gliding)
        if (gliding) drawTrail(canvas)
        else if (active != null) {
            if (active.popup >= 0) drawPopup(canvas, active)
            else if (active.cell.key.isLetter) drawPreview(canvas, active.cell)
        }
    }

    private fun suggestionAt(x: Float): Int {
        if (showTools || suggestions.isEmpty() || x < stripEnd || x > width - stripEnd) return -1
        return ((x - stripEnd) / ((width - 2 * stripEnd) / suggestions.size)).toInt().coerceIn(0, suggestions.size - 1)
    }

    private fun drawTool(canvas: Canvas, b: ToolButton) {
        if (b.tool == toolTouch) {
            fill.color = colors.pressed
            canvas.drawRoundRect(b.rect.left + dp(4f), b.rect.top + dp(4f), b.rect.right - dp(4f), b.rect.bottom - dp(4f), dp(10f), dp(10f), fill)
        }
        val icon = if (b.tool == Tool.OTHER_SIDE && side == Side.LEFT) R.drawable.ic_right else b.tool.icon
        drawIcon(canvas, icon, b.rect.centerX(), b.rect.centerY(), if (b.tool == Tool.MORE && showTools) colors.accent else colors.hint)
    }

    private fun drawSuggestions(canvas: Canvas) {
        if (showTools || suggestions.isEmpty()) return
        val w = (width - 2 * stripEnd) / suggestions.size
        suggestions.forEachIndexed { i, word ->
            val left = stripEnd + i * w
            if (i == stripTouch) {
                fill.color = colors.pressed
                canvas.drawRoundRect(left + dp(4f), dp(5f), left + w - dp(4f), stripHeight - dp(5f), dp(10f), dp(10f), fill)
            }
            if (i > 0) {
                fill.color = colors.pressed
                canvas.drawRect(left - dp(0.5f), stripHeight * 0.3f, left + dp(0.5f), stripHeight * 0.7f, fill)
            }
            val strong = i == 0 && emphasised
            label.color = if (strong) colors.accent else colors.text
            label.typeface = font(bold = strong)
            label.textSize = dp(17f)
            val text = TextUtils.ellipsize(word, label, w - dp(12f), TextUtils.TruncateAt.MIDDLE).toString()
            drawCentered(canvas, text, left + w / 2, stripHeight / 2)
        }
        label.typeface = font(bold = false)
    }

    private fun drawKey(canvas: Canvas, cell: Cell, pressed: Boolean) {
        val key = cell.key
        val r = cell.rect
        val gapX = dp(2.5f)
        val gapY = dp(4f)
        val enter = key.action == Action.ENTER
        fill.color = when {
            pressed -> colors.pressed
            enter -> colors.accent
            key.action == Action.TEXT && key.text != ZWNJ || key.action == Action.SPACE -> colors.key
            else -> colors.special
        }
        val radius = if (enter) r.height() / 2 else dp(8f)
        canvas.drawRoundRect(r.left + gapX, r.top + gapY, r.right - gapX, r.bottom - gapY, radius, radius, fill)

        label.color = colors.text
        val cx = r.centerX()
        val cy = r.centerY()
        when (key.action) {
            Action.TEXT -> if (key.text == ZWNJ) {
                label.textSize = dp(13f)
                drawCentered(canvas, "نیم", cx, cy)
            } else {
                val text = if (key.isLetter) shifted(key.text) else key.text
                label.textSize = dp(if (lang.rtl) 21f else 22f)
                val room = r.width() - 2 * gapX - dp(6f)
                val wide = label.measureText(text)
                if (wide > room) label.textSize *= room / wide // «﷼»
                // Wide Persian letters would touch the digit in the corner.
                drawCentered(canvas, text, cx, if (lang.rtl && key.hint.isNotEmpty()) cy + dp(3f) else cy)
                if (key.hint.isNotEmpty()) {
                    label.textSize = dp(10f)
                    label.color = colors.hint
                    canvas.drawText(key.hint, r.right - dp(9f), r.top + dp(if (lang.rtl) 13.5f else 15f), label)
                }
            }
            Action.SPACE -> {
                label.textSize = dp(13f)
                label.color = colors.hint
                drawCentered(canvas, lang.label, cx, cy)
            }
            Action.SHIFT -> drawIcon(canvas, when (shift) {
                Shift.OFF -> R.drawable.ic_shift
                Shift.ON -> R.drawable.ic_shift_on
                Shift.CAPS -> R.drawable.ic_caps
            }, cx, cy, colors.text)
            Action.BACKSPACE -> drawIcon(canvas, R.drawable.ic_backspace, cx, cy, colors.text)
            Action.LANGUAGE -> drawIcon(canvas, R.drawable.ic_globe, cx, cy, colors.text)
            Action.ENTER -> drawIcon(canvas, enterIcon, cx, cy, if (pressed) colors.text else colors.onAccent)
            Action.SYMBOLS, Action.SYMBOLS2, Action.LETTERS -> {
                label.textSize = dp(14f)
                drawCentered(canvas, when (key.action) {
                    Action.SYMBOLS -> if (lang.rtl) "؟۱۲۳" else "?123"
                    Action.SYMBOLS2 -> "=\\<"
                    else -> if (lang.rtl) "الف" else "ABC"
                }, cx, cy)
            }
        }
    }

    private fun drawPreview(canvas: Canvas, cell: Cell) {
        val r = cell.rect
        val w = maxOf(r.width(), dp(38f)) / 2 + dp(4f)
        val h = rowHeight * 0.95f
        val top = maxOf(0f, r.top - h)
        val cx = r.centerX().coerceIn(w + dp(1f), width - w - dp(1f))
        fill.color = colors.pressed
        canvas.drawRoundRect(cx - w, top, cx + w, top + h, dp(12f), dp(12f), fill)
        label.color = colors.text
        label.textSize = dp(30f)
        drawCentered(canvas, shifted(cell.key.text), cx, top + h / 2)
    }

    private fun drawPopup(canvas: Canvas, t: Touch) {
        val r = popupRect(t)
        val options = t.cell.key.alternates
        val w = r.width() / options.size
        fill.color = colors.special
        canvas.drawRoundRect(r, dp(12f), dp(12f), fill)
        options.forEachIndexed { i, option ->
            val left = r.left + i * w
            if (i == t.popup) {
                fill.color = colors.accent
                canvas.drawRoundRect(left, r.top, left + w, r.bottom, dp(12f), dp(12f), fill)
            }
            label.color = if (i == t.popup) colors.onAccent else colors.text
            label.textSize = dp(24f)
            drawCentered(canvas, shifted(option), left + w / 2, r.centerY())
        }
    }

    private fun drawTrail(canvas: Canvas) {
        val from = maxOf(0, traceCount - 60)
        if (traceCount - from < 2) return
        trailPath.rewind()
        trailPath.moveTo(traceX[from], traceY[from])
        for (i in from + 1 until traceCount) trailPath.lineTo(traceX[i], traceY[i])
        canvas.drawPath(trailPath, trail)
    }

    private fun drawCentered(canvas: Canvas, text: String, x: Float, y: Float) =
        canvas.drawText(text, x, y - (label.ascent() + label.descent()) / 2, label)

    private fun drawIcon(canvas: Canvas, id: Int, x: Float, y: Float, color: Int) {
        val icon = icons.getOrPut(id) { context.getDrawable(id)!!.mutate() }
        val half = dp(11f).toInt()
        icon.setTint(color)
        icon.setBounds(x.toInt() - half, y.toInt() - half, x.toInt() + half, y.toInt() + half)
        icon.draw(canvas)
    }

    // --- Accessibility: every key and button is a separate element for TalkBack ----------------------

    /** Rebuilt on each use; [id] stays the same for the same key while the page doesn't change. */
    class Element(val id: Int, val rect: RectF, val label: String, val isKey: Boolean, val click: () -> Unit, val longClick: (() -> Unit)?)

    fun elements(): List<Element> {
        val strip = stripButtons() + sideButtons
        val buttons = strip.map { b -> Element(1000 + b.tool.ordinal, b.rect, b.tool.label, false, { press(b.tool) }, null) }
        val w = if (suggestions.isEmpty()) 0f else (width - 2 * stripEnd) / suggestions.size
        val words = if (showTools) emptyList() else suggestions.mapIndexed { i, word ->
            Element(2000 + i, RectF(stripEnd + i * w, 0f, stripEnd + (i + 1) * w, stripHeight), word, false, { listener.onSuggestion(i) }, { listener.onSuggestionHeld(word) })
        }
        val keys = cells.mapIndexed { i, cell ->
            val key = cell.key
            val first = key.alternates.firstOrNull()
            val long: (() -> Unit)? = when {
                key.action == Action.LANGUAGE -> ({ listener.onLongPress(key) })
                first != null -> ({ listener.onText(shifted(first)) })
                else -> null
            }
            Element(i, cell.rect, spoken(key), true, { listener.onKey(key) }, long)
        }
        return buttons + words + keys
    }

    private fun spoken(key: Key) = when (key.action) {
        Action.TEXT -> if (key.text == ZWNJ) "Half-space" else if (key.isLetter) shifted(key.text) else key.text
        Action.SPACE -> "Space, ${lang.label}"
        Action.SHIFT -> when (shift) { Shift.OFF -> "Shift"; Shift.ON -> "Shift, on"; Shift.CAPS -> "Caps lock, on" }
        Action.BACKSPACE -> "Delete"
        Action.LANGUAGE -> if (oneLanguage) "Choose keyboard" else "Next language"
        Action.ENTER -> when (enterIcon) { R.drawable.ic_search -> "Search"; R.drawable.ic_done -> "Done"; R.drawable.ic_go -> "Go"; else -> "Enter" }
        Action.SYMBOLS -> "Symbols"
        Action.SYMBOLS2 -> "More symbols"
        Action.LETTERS -> "Letters"
    }

    override fun getAccessibilityNodeProvider() = accessibility

    override fun dispatchHoverEvent(event: MotionEvent) = accessibility.onHover(event) || super.dispatchHoverEvent(event)

    private fun contentChanged() {
        invalidate()
        accessibility.contentChanged()
    }

    private companion object {
        const val ONE_HANDED_WIDTH = 0.8f

        /** Finger travel, in key units, that turns a press into a glide. */
        const val GLIDE_START = 0.65f
    }
}
