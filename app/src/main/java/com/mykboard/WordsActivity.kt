package com.mykboard

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView

/** Learned words, with search. Tapping one forgets it. */
class WordsActivity : Activity() {
    private var all = emptyList<LearnedWord>()
    private var shown = emptyList<LearnedWord>()
    private lateinit var search: EditText
    private lateinit var status: TextView
    private lateinit var adapter: ArrayAdapter<String>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        styleSystemBars()
        val pad = (20 * resources.displayMetrics.density).toInt()
        adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1)
        search = EditText(this).apply {
            hint = "Search all learned words"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            // Looking for a typo must not teach it again.
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) = show()
            })
        }
        status = TextView(this).apply { setPadding(0, pad / 2, 0, pad / 2) }
        val list = ListView(this).apply {
            adapter = this@WordsActivity.adapter
            setOnItemClickListener { _, _, i, _ -> shown.getOrNull(i)?.let(::confirm) }
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(context).apply { text = "Learned words"; textSize = 28f; isAccessibilityHeading = true })
            addView(search)
            addView(status)
            addView(list, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            setOnApplyWindowInsetsListener { v, insets ->
                val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                v.setPadding(i.left + pad, i.top + pad, i.right + pad, i.bottom)
                insets
            }
        })
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    private fun reload() = Dictionaries.learnedWords(this) { all = it.orEmpty(); show() }

    private fun show() {
        val query = search.text.toString().trim()
        shown = if (query.isEmpty()) all.filter { it.own } else all.filter { it.word.contains(query, ignoreCase = true) }
        status.text = when {
            shown.isNotEmpty() && query.isEmpty() -> "Words that aren't in the dictionary. Tap one to forget it."
            shown.isNotEmpty() -> "Tap a word to forget it."
            query.isEmpty() -> "The keyboard hasn't learned any words of your own yet."
            else -> "Nothing learned matches “$query”."
        }
        adapter.clear()
        adapter.addAll(shown.map { "${it.word}  ·  ${it.lang.label}  ·  ${it.count}×" })
    }

    private fun confirm(item: LearnedWord) {
        AlertDialog.Builder(this)
            .setMessage(forgetMessage(item.word, item.own))
            .setPositiveButton("Forget") { _, _ -> Dictionaries.forget(this, item.lang, item.word) { reload() } }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
