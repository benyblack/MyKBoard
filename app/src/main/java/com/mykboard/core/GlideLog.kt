package com.mykboard.core

import kotlin.math.roundToInt

/**
 * Real glides recorded on the phone, with the word the user settled on. One per line:
 * language, chosen word, word the decoder put first, previous word, trace in 1/100 key units.
 */
object GlideLog {
    class Entry(val lang: Lang, val chosen: String, val first: String, val previous: String?, val xs: FloatArray, val ys: FloatArray)

    fun encode(e: Entry) = buildString {
        append(e.lang.id).append('\t').append(e.chosen).append('\t').append(e.first).append('\t').append(e.previous.orEmpty()).append('\t')
        var lastX = Int.MIN_VALUE
        var lastY = Int.MIN_VALUE
        for (i in e.xs.indices) {
            val x = (e.xs[i] * 100).roundToInt()
            val y = (e.ys[i] * 100).roundToInt()
            if (x == lastX && y == lastY) continue
            if (lastX != Int.MIN_VALUE) append(' ')
            append(x).append(',').append(y)
            lastX = x
            lastY = y
        }
    }

    fun decode(line: String): Entry? {
        val f = line.split('\t')
        if (f.size != 5) return null
        val lang = Lang.entries.firstOrNull { it.id == f[0] } ?: return null
        val points = f[4].split(' ').map { p -> p.split(',').mapNotNull(String::toIntOrNull) }
        if (points.size < 2 || points.any { it.size != 2 }) return null
        return Entry(lang, f[1], f[2], f[3].ifEmpty { null },
            FloatArray(points.size) { points[it][0] / 100f }, FloatArray(points.size) { points[it][1] / 100f })
    }
}
