package com.mykboard

import android.content.Context
import com.mykboard.core.Lang

/** Where the keys sit: across the screen, or narrowed towards one thumb. */
enum class Side { FULL, LEFT, RIGHT }

/** Colours of the keyboard: the same as the phone, or always light or dark. */
enum class Theme(val label: String) { PHONE("Same as the phone"), LIGHT("Light"), DARK("Dark") }

class Prefs(context: Context) {
    val store = context.getSharedPreferences("settings", Context.MODE_PRIVATE)!!

    val autocorrect get() = store.getBoolean(AUTOCORRECT, true)
    val mixEnglish get() = store.getBoolean(MIX_ENGLISH, true)
    val haptics get() = store.getBoolean(HAPTICS, true)
    val heightPercent get() = store.getInt(HEIGHT, 100)
    val numberRow get() = store.getBoolean(NUMBER_ROW, false)
    val nextWords get() = store.getBoolean(NEXT_WORDS, true)
    val clipboard get() = store.getBoolean(CLIPBOARD, true)
    val recordGlides get() = store.getBoolean(RECORD_GLIDES, false)
    val longPressMs get() = store.getInt(LONG_PRESS, 320)
    var theme: Theme
        get() = Theme.entries.getOrElse(store.getInt(THEME, 0)) { Theme.PHONE }
        set(value) = store.edit().putInt(THEME, value.ordinal).apply()
    var side: Side
        get() = Side.entries.getOrElse(store.getInt(SIDE, 0)) { Side.FULL }
        set(value) = store.edit().putInt(SIDE, value.ordinal).apply()
    var recentEmoji: List<String>
        get() = store.getString(RECENT_EMOJI, "").orEmpty().split(' ').filter { it.isNotEmpty() }
        set(value) = store.edit().putString(RECENT_EMOJI, value.joinToString(" ")).apply()
    /** The languages the globe key goes through; never empty. */
    var languages: Set<Lang>
        get() {
            val off = store.getString(LANGUAGES_OFF, "").orEmpty().split(' ')
            return Lang.entries.filter { it.id !in off }.toSet().ifEmpty { Lang.entries.toSet() }
        }
        set(value) = store.edit().putString(LANGUAGES_OFF, (Lang.entries - value).joinToString(" ") { it.id }).apply()

    /** The language in use, always one of [languages]. */
    var lang: Lang
        get() = Lang.of(store.getString(LANG, null) ?: Lang.EN.id).let { if (it in languages) it else Lang.after(it, languages) }
        set(value) = store.edit().putString(LANG, value.id).apply()

    companion object {
        const val AUTOCORRECT = "autocorrect"
        const val MIX_ENGLISH = "mix_english"
        const val HAPTICS = "haptics"
        const val HEIGHT = "height"
        const val LANG = "lang"
        const val LANGUAGES_OFF = "languages_off"
        const val NUMBER_ROW = "number_row"
        const val NEXT_WORDS = "next_words"
        const val CLIPBOARD = "clipboard"
        const val RECORD_GLIDES = "record_glides"
        const val LONG_PRESS = "long_press"
        const val SIDE = "side"
        const val THEME = "theme"
        const val RECENT_EMOJI = "recent_emoji"
    }
}
