package com.mykboard

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.text.util.Linkify
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Who made what MyKBoard is built on, and the licences they chose. */
class LicencesActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        styleSystemBars()
        val pad = (20 * resources.displayMetrics.density).toInt()
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(TextView(this).apply { text = "Licences and credits"; textSize = 28f; isAccessibilityHeading = true })
        column.addView(TextView(this).apply {
            autoLinkMask = Linkify.WEB_URLS
            text = read(CREDITS)
            setPadding(0, pad, 0, pad)
        })
        for (file in assets.list(FOLDER).orEmpty().filter { it != CREDITS }) column.addView(Button(this).apply {
            val name = file.removeSuffix(".txt").replace('-', ' ')
            text = name
            setOnClickListener {
                AlertDialog.Builder(this@LicencesActivity).setTitle(name).setMessage(read(file)).setPositiveButton("Close", null).show()
            }
        })
        setContentView(ScrollView(this).apply {
            clipToPadding = false
            addView(column)
            setOnApplyWindowInsetsListener { v, insets ->
                val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(i.left + pad, i.top + pad, i.right + pad, i.bottom + pad)
                insets
            }
        })
    }

    private fun read(file: String) = assets.open("$FOLDER/$file").bufferedReader().use { it.readText() }

    private companion object {
        const val FOLDER = "licenses"
        const val CREDITS = "CREDITS.txt"
    }
}
