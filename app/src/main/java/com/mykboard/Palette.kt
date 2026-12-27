package com.mykboard

import android.content.Context
import android.content.res.Configuration

/** Colours from the phone's own Material theme, light or dark. */
class Palette(context: Context, theme: Theme) {
    val dark = when (theme) {
        Theme.PHONE -> context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        Theme.LIGHT -> false
        Theme.DARK -> true
    }
    private val get = { light: Int, night: Int -> context.getColor(if (dark) night else light) }
    val background = get(android.R.color.system_neutral1_100, android.R.color.system_neutral1_900)
    val key = get(android.R.color.system_neutral1_0, android.R.color.system_neutral1_800)
    val special = get(android.R.color.system_accent2_100, android.R.color.system_neutral2_700)
    val pressed = get(android.R.color.system_accent2_200, android.R.color.system_neutral2_600)
    val accent = get(android.R.color.system_accent1_600, android.R.color.system_accent1_200)
    val onAccent = get(android.R.color.system_accent1_0, android.R.color.system_accent1_800)
    val text = get(android.R.color.system_neutral1_900, android.R.color.system_neutral1_50)
    val hint = get(android.R.color.system_neutral2_600, android.R.color.system_neutral2_300)
}
