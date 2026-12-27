package com.mykboard

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Typeface
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.mykboard.core.Lang
import java.time.LocalDate

fun Activity.styleSystemBars() {
    actionBar?.hide()
    val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
    window.decorView.windowInsetsController?.setSystemBarsAppearance(if (night) 0 else light, light)
}

fun forgetMessage(word: String, own: Boolean) =
    if (own) "Forget “$word”? The keyboard will stop suggesting it."
    else "Forget how you use “$word”? It stays in the dictionary."

class SettingsActivity : Activity() {
    private val prefs by lazy { Prefs(this) }
    private val manager by lazy { getSystemService(InputMethodManager::class.java) }
    private lateinit var enable: Button
    private lateinit var choose: Button
    private lateinit var glides: Button
    private lateinit var tryIt: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        styleSystemBars()
        val pad = (20 * resources.displayMetrics.density).toInt()
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        column.addView(TextView(this).apply { text = getString(R.string.app_name); textSize = 28f; setPadding(0, 0, 0, pad / 2) })
        enable = Button(this).apply { setOnClickListener { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) } }
        choose = Button(this).apply { setOnClickListener { manager.showInputMethodPicker() } }
        column.addView(enable)
        column.addView(choose)
        tryIt = EditText(this).apply {
            hint = "Try it here"
            minLines = 3
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setPadding(paddingLeft, pad, paddingRight, pad)
        }
        column.addView(tryIt)

        column.addView(header("Languages"))
        column.addView(TextView(this).apply { text = "The globe key goes through the languages that are on. One always stays on. Words learned in the others are kept." })
        languages().forEach(column::addView)

        column.addView(header("Typing"))
        column.addView(toggle("Autocorrect", Prefs.AUTOCORRECT, prefs.autocorrect))
        column.addView(toggle("Suggest the next word", Prefs.NEXT_WORDS, prefs.nextWords))
        column.addView(toggle("Suggest English words on the Swedish keyboard", Prefs.MIX_ENGLISH, prefs.mixEnglish))
        column.addView(toggle("Clipboard history (one hour, never saved to disk)", Prefs.CLIPBOARD, prefs.clipboard))

        column.addView(header("Look and feel"))
        column.addView(themes())
        column.addView(toggle("Number row", Prefs.NUMBER_ROW, prefs.numberRow))
        column.addView(toggle("Vibrate on key press", Prefs.HAPTICS, prefs.haptics))
        slider(column, "Keyboard height", "%", Prefs.HEIGHT, prefs.heightPercent, 80, 130, 1)
        slider(column, "Hold a key for", " ms", Prefs.LONG_PRESS, prefs.longPressMs, 200, 600, 20)

        column.addView(header("Learned words"))
        column.addView(TextView(this).apply {
            text = "Learned words exist only on this phone. Export them to keep a copy; the file is plain text and lists words you have typed. Importing adds to the words already here."
            setPadding(0, pad, 0, pad / 4)
        })
        column.addView(Button(this).apply {
            text = "See or forget single words"
            setOnClickListener { startActivity(Intent(this@SettingsActivity, WordsActivity::class.java)) }
        })
        column.addView(Button(this).apply {
            text = "Export learned words"
            setOnClickListener {
                pickFile(Intent(Intent.ACTION_CREATE_DOCUMENT).setType("text/plain")
                    .putExtra(Intent.EXTRA_TITLE, "mykboard-words-${LocalDate.now()}.txt"), EXPORT)
            }
        })
        column.addView(Button(this).apply {
            text = "Import learned words"
            setOnClickListener { pickFile(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*"), IMPORT) }
        })
        column.addView(Button(this).apply {
            text = "Forget all learned words"
            setOnClickListener {
                AlertDialog.Builder(this@SettingsActivity)
                    .setMessage("Delete every word the keyboard has learned from you?")
                    .setPositiveButton("Delete") { _, _ -> Dictionaries.clearLearned(this@SettingsActivity) }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        })

        column.addView(header("Glide tuning"))
        column.addView(TextView(this).apply {
            text = "While this is on, your glides and the words you settle on are saved on this phone, except in password and private fields. Export them to tune the keyboard to your finger. The file shows what you wrote, so share it with care."
            setPadding(0, 0, 0, pad / 4)
        })
        column.addView(toggle("Record my glides", Prefs.RECORD_GLIDES, prefs.recordGlides))
        glides = Button(this).apply {
            setOnClickListener {
                pickFile(Intent(Intent.ACTION_CREATE_DOCUMENT).setType("text/tab-separated-values")
                    .putExtra(Intent.EXTRA_TITLE, "mykboard-glides-${LocalDate.now()}.tsv"), EXPORT_GLIDES)
            }
        }
        column.addView(glides)
        column.addView(Button(this).apply {
            text = "Delete recorded glides"
            setOnClickListener {
                AlertDialog.Builder(this@SettingsActivity)
                    .setMessage("Delete all recorded glides from this phone?")
                    .setPositiveButton("Delete") { _, _ -> Dictionaries.deleteGlides(this@SettingsActivity, ::showGlides) }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        })

        column.addView(header("About"))
        column.addView(Button(this).apply {
            text = "Licences and credits"
            setOnClickListener { startActivity(Intent(this@SettingsActivity, LicencesActivity::class.java)) }
        })

        setContentView(ScrollView(this).apply {
            clipToPadding = false
            addView(column)
            setOnApplyWindowInsetsListener { v, insets ->
                val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                v.setPadding(i.left + pad, i.top + pad, i.right + pad, i.bottom + pad)
                insets
            }
        })
    }

    @Suppress("DEPRECATION") // the replacement needs the AndroidX libraries
    private fun pickFile(intent: Intent, request: Int) =
        startActivityForResult(intent.addCategory(Intent.CATEGORY_OPENABLE), request)

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        val file = data?.data
        if (result != RESULT_OK || file == null) return
        when (request) {
            EXPORT -> Dictionaries.export(this, file) { n -> say(if (n == null) "Couldn't write that file" else "Exported $n words") }
            EXPORT_GLIDES -> Dictionaries.exportGlides(this, file) { n -> say(if (n == null) "Couldn't write that file" else "Exported $n glides") }
            IMPORT -> Dictionaries.import(this, file) { n -> say(if (n == null) "That isn't a MyKBoard words file" else "Imported $n words") }
        }
    }

    private fun say(text: String) = Toast.makeText(applicationContext, text, Toast.LENGTH_LONG).show()

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        val enabled = manager.enabledInputMethodList.any { it.packageName == packageName }
        val current = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        val selected = enabled && ComponentName.unflattenFromString(current.orEmpty())?.packageName == packageName
        enable.text = if (enabled) "✓  Keyboard is turned on" else "1.  Turn the keyboard on"
        choose.text = if (selected) "✓  Keyboard is in use" else "2.  Switch to MyKBoard"
        choose.isEnabled = enabled
        Dictionaries.countGlides(this, ::showGlides)
    }

    private fun showGlides(count: Int?) {
        glides.text = "Export recorded glides (${count ?: 0})"
        glides.isEnabled = (count ?: 0) > 0
    }

    private fun header(title: String) = TextView(this).apply {
        text = title
        textSize = 18f
        typeface = Typeface.DEFAULT_BOLD
        isAccessibilityHeading = true
        setPadding(0, (24 * resources.displayMetrics.density).toInt(), 0, (6 * resources.displayMetrics.density).toInt())
    }

    private fun slider(column: LinearLayout, label: String, unit: String, key: String, value: Int, from: Int, to: Int, step: Int) {
        val title = TextView(this).apply { textSize = 16f; text = "$label: $value$unit" }
        column.addView(title)
        column.addView(SeekBar(this).apply {
            max = (to - from) / step
            progress = (value - from) / step
            contentDescription = label
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, at: Int, fromUser: Boolean) {
                    val now = from + at * step
                    title.text = "$label: $now$unit"
                    prefs.store.edit().putInt(key, now).apply()
                }
                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = Unit
            })
        })
    }

    private fun languages(): List<Switch> {
        val switches = Lang.entries.associateWith { switch(it.label, it in prefs.languages).apply { textDirection = View.TEXT_DIRECTION_LTR } }
        fun update() = switches.forEach { (lang, switch) -> switch.isEnabled = prefs.languages != setOf(lang) }
        for ((lang, switch) in switches) switch.setOnCheckedChangeListener { _, on ->
            prefs.languages = if (on) prefs.languages + lang else prefs.languages - lang
            update()
            manager.restartInput(tryIt)
        }
        update()
        return switches.values.toList()
    }

    private fun themes() = RadioGroup(this).apply {
        contentDescription = "Keyboard theme"
        for (theme in Theme.entries) addView(RadioButton(context).apply { id = theme.ordinal + 1; text = theme.label; textSize = 16f })
        check(prefs.theme.ordinal + 1)
        setOnCheckedChangeListener { _, id ->
            prefs.theme = Theme.entries[id - 1]
            manager.restartInput(tryIt) // shows the new colours at once if the keyboard is open
        }
    }

    private fun toggle(label: String, key: String, value: Boolean): View = switch(label, value).apply {
        setOnCheckedChangeListener { _, on -> prefs.store.edit().putBoolean(key, on).apply() }
    }

    private fun switch(label: String, value: Boolean) = Switch(this).apply {
        text = label
        textSize = 16f
        isChecked = value
        val pad = (12 * resources.displayMetrics.density).toInt()
        setPadding(0, pad, 0, pad)
    }

    private companion object {
        const val EXPORT = 1
        const val IMPORT = 2
        const val EXPORT_GLIDES = 3
    }
}
