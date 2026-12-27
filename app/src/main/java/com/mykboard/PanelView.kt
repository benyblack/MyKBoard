package com.mykboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Takes the place of the keys to show emoji or copied text. */
@SuppressLint("ViewConstructor")
class PanelView(context: Context, private val prefs: Prefs, private val listener: Listener) : LinearLayout(context) {

    interface Listener {
        fun onPanelText(text: String)
        fun onPanelBackspace()
        fun onPanelClose()
        fun onClearClips()
    }

    private class Group(val name: String, val icon: String, val emoji: List<List<String>>)

    private val colors = Palette(context, prefs.theme)
    private val density = resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()

    private val content = FrameLayout(context)
    private val bar = LinearLayout(context)
    private var selected = 0

    /** Each emoji is a list: the plain one, then its skin tones. */
    private val groups: List<Group> by lazy {
        val paint = Paint()
        val icons = listOf("😀", "👋", "🐻", "🍔", "🚗", "⚽", "💡", "❤️", "🏁")
        val out = ArrayList<Group>()
        var name = ""
        var list = ArrayList<List<String>>()
        fun close() { if (list.isNotEmpty()) out += Group(name, icons.getOrElse(out.size) { "•" }, list) }
        context.assets.open("emoji.txt").bufferedReader().forEachLine { line ->
            if (line.startsWith("# ")) {
                close()
                name = line.substring(2)
                list = ArrayList()
            } else {
                val forms = line.split(' ')
                if (paint.hasGlyph(forms[0])) list.add(forms)
            }
        }
        close()
        out
    }

    init {
        orientation = VERTICAL
        setBackgroundColor(colors.background)
        isClickable = true // touches must not reach the keys underneath
        addView(content, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(bar, LayoutParams(LayoutParams.MATCH_PARENT, dp(48)))
    }

    fun showEmoji(bottomInset: Int) {
        setPadding(0, 0, 0, bottomInset)
        selected = if (prefs.recentEmoji.isEmpty()) 1 else 0
        showGroup()
        visibility = VISIBLE
    }

    private fun showGroup() {
        val list = if (selected == 0) prefs.recentEmoji.map(::listOf) else groups[selected - 1].emoji
        content.removeAllViews()
        if (list.isEmpty()) content.addView(message("Emoji you use appear here."))
        else content.addView(GridView(context).apply {
            numColumns = GridView.AUTO_FIT
            columnWidth = dp(46)
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            isVerticalScrollBarEnabled = false
            adapter = EmojiAdapter(list)
            setOnItemClickListener { _, _, i, _ -> pick(list[i][0]) }
            setOnItemLongClickListener { _, _, i, _ -> (list[i].size > 1).also { if (it) showTones(list[i]) } }
        })
        fillBar(listOf("🕘") + groups.map { it.icon }, listOf("Recent") + groups.map { it.name }, selected) { i ->
            selected = i
            showGroup()
        }
    }

    /** Skin tones take the place of the category tabs until one is picked. */
    private fun showTones(forms: List<String>) = fillBar(forms, forms, -1) { i ->
        pick(forms[i])
        showGroup()
    }

    private fun pick(emoji: String) {
        prefs.recentEmoji = (listOf(emoji) + (prefs.recentEmoji - emoji)).take(40)
        listener.onPanelText(emoji)
    }

    private fun fillBar(tabs: List<String>, names: List<String>, active: Int, onTab: (Int) -> Unit) {
        bar.removeAllViews()
        bar.addView(barText("ABC", 14f, "Letters") { listener.onPanelClose() }, LayoutParams(dp(52), LayoutParams.MATCH_PARENT))
        tabs.forEachIndexed { i, tab ->
            val view = barText(tab, 18f, names[i]) { onTab(i) }
            if (i == active) view.background = rounded(colors.pressed)
            else view.alpha = if (active < 0) 1f else 0.6f
            bar.addView(view, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        }
        bar.addView(backspace(), LayoutParams(dp(52), LayoutParams.MATCH_PARENT))
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun backspace() = ImageView(context).apply {
        setImageResource(R.drawable.ic_backspace)
        setColorFilter(colors.text)
        scaleType = ImageView.ScaleType.CENTER
        contentDescription = "Delete"
        setOnClickListener { listener.onPanelBackspace() }
        val handler = Handler(Looper.getMainLooper())
        val repeat = object : Runnable {
            override fun run() {
                listener.onPanelBackspace()
                handler.postDelayed(this, 55)
            }
        }
        setOnLongClickListener { handler.post(repeat) }
        setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) handler.removeCallbacks(repeat)
            false
        }
    }

    private fun barText(label: String, size: Float, name: String, onClick: () -> Unit) = TextView(context).apply {
        text = label
        textSize = size
        contentDescription = name
        gravity = Gravity.CENTER
        setTextColor(colors.text)
        setOnClickListener { onClick() }
    }

    private fun message(text: String) = TextView(context).apply {
        this.text = text
        textSize = 15f
        gravity = Gravity.CENTER
        setTextColor(colors.hint)
        setPadding(dp(24), dp(24), dp(24), dp(24))
    }

    private fun rounded(color: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = 10 * density
    }

    private inner class EmojiAdapter(private val list: List<List<String>>) : BaseAdapter() {
        override fun getCount() = list.size
        override fun getItem(i: Int) = list[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, old: View?, parent: ViewGroup): View = ((old as? TextView) ?: TextView(context).apply {
            textSize = 26f
            gravity = Gravity.CENTER
            setTextColor(colors.text)
            layoutParams = android.widget.AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46))
        }).apply { text = list[i][0] }
    }

    fun showClips(clips: List<String>, enabled: Boolean, bottomInset: Int) {
        setPadding(0, 0, 0, bottomInset)
        content.removeAllViews()
        if (clips.isEmpty()) {
            content.addView(message(
                if (enabled) "Text you copy appears here for an hour. It is never saved to disk."
                else "Clipboard history is turned off in MyKBoard's settings."
            ))
        } else {
            val column = LinearLayout(context).apply { orientation = VERTICAL; setPadding(dp(8), dp(8), dp(8), dp(8)) }
            for (clip in clips) column.addView(TextView(context).apply {
                text = clip
                textSize = 15f
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(colors.text)
                background = rounded(colors.key)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                setOnClickListener { listener.onPanelText(clip) }
            }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) })
            content.addView(ScrollView(context).apply { addView(column) })
        }
        fillBar(if (clips.isEmpty()) listOf("") else listOf("Clear all"), listOf("Clear all copied text"), -1) {
            if (clips.isNotEmpty()) listener.onClearClips()
        }
        visibility = VISIBLE
    }
}
