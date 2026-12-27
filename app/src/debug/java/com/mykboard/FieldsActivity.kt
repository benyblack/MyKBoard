package com.mykboard

import android.app.Activity
import android.os.Bundle
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.SurroundingText
import android.widget.EditText

/** One text field of the kind named by the "type" extra, for testing. Debug builds only. */
class FieldsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // "deaf": an app that never tells the keyboard what is in the field.
        val deaf = intent.getStringExtra("type") == "deaf"
        setContentView(object : EditText(this) {
            override fun onCreateInputConnection(info: EditorInfo): InputConnection? {
                val real = super.onCreateInputConnection(info)
                return if (!deaf) real else object : InputConnectionWrapper(real, true) {
                    override fun getTextBeforeCursor(n: Int, flags: Int): CharSequence? = null
                    override fun getSurroundingText(before: Int, after: Int, flags: Int): SurroundingText? = null
                }
            }
        }.apply {
            setPadding(60, 400, 60, 60)
            inputType = when (intent.getStringExtra("type")) {
                "password" -> 0x91 // visible password, so that the test can read it
                "email" -> 0x21
                "number" -> 0x2
                "nosuggest" -> 0x80001
                else -> 0x1
            }
            if (intent.getStringExtra("type") == "search") imeOptions = EditorInfo.IME_ACTION_SEARCH
            requestFocus()
        })
    }
}
