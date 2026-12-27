package com.mykboard

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.SystemClock

/** Recently copied text. Kept in memory only, for an hour, and never anything marked sensitive. */
class ClipHistory(context: Context, private val enabled: () -> Boolean) {
    private class Item(val text: String, val at: Long)

    private val manager = context.getSystemService(ClipboardManager::class.java)
    private val items = ArrayList<Item>()
    private val listener = ClipboardManager.OnPrimaryClipChangedListener { if (enabled()) manager.primaryClip?.let(::add) }

    fun start() = manager.addPrimaryClipChangedListener(listener)

    fun stop() {
        manager.removePrimaryClipChangedListener(listener)
        items.clear()
    }

    private fun add(clip: ClipData) {
        if (clip.itemCount == 0 || clip.description?.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true) return
        val text = clip.getItemAt(0).text?.toString()?.take(MAX_LENGTH)
        if (text.isNullOrBlank()) return
        items.removeAll { it.text == text }
        items.add(0, Item(text, SystemClock.elapsedRealtime()))
        if (items.size > MAX_ITEMS) items.removeAt(items.size - 1)
    }

    fun list(): List<String> {
        if (!enabled()) items.clear()
        val oldest = SystemClock.elapsedRealtime() - KEEP_MS
        items.removeAll { it.at < oldest }
        return items.map { it.text }
    }

    fun clear() = items.clear()

    private companion object {
        const val MAX_ITEMS = 20
        const val MAX_LENGTH = 20_000
        const val KEEP_MS = 3_600_000L
    }
}
