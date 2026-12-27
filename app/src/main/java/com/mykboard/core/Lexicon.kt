package com.mykboard.core

import java.io.BufferedReader
import kotlin.math.ln

/** Letter-key positions of one layout, in key units, plus the mapping from any character to a key. */
class KeyGeometry(layout: Layout) {
    private val index = HashMap<Char, Int>()
    val x: FloatArray
    val y: FloatArray
    val size: Int
    private val base: CharArray
    private val char: CharArray

    init {
        val keys = layout.placed.filter { it.key.isLetter }
        size = keys.size
        x = FloatArray(size) { keys[it].centerX }
        y = FloatArray(size) { keys[it].row + 0.5f }
        keys.forEachIndexed { i, k -> index[k.key.text[0]] = i }
        char = CharArray(size) { keys[it].key.text[0] }
        base = CharArray(size) { i -> keys[i].key.text[0].let { FOLD[it] ?: it } }
    }

    /** Key index for [c], or -1 for characters typed without a key (apostrophe, hyphen, half-space). */
    fun keyOf(c: Char): Int {
        val lower = c.lowercaseChar()
        index[lower]?.let { return it }
        return FOLD[lower]?.let { index[it] } ?: -1
    }

    fun keysOf(word: String): ByteArray {
        val out = ByteArray(word.length)
        var n = 0
        for (c in word) keyOf(c).let { if (it >= 0) out[n++] = it.toByte() }
        return out.copyOf(n)
    }

    fun dist2(a: Int, b: Int): Float {
        val dx = x[a] - x[b]
        val dy = y[a] - y[b]
        return dx * dx + dy * dy
    }

    /** Whether [typed] is what a hurried user types for [meant], as a for å and ä. Nobody types ä for a. */
    fun isPlain(typed: Int, meant: Int) = base[typed] == base[meant] && char[typed] == base[typed]

    private companion object {
        val FOLD: Map<Char, Char> = buildMap {
            for ((base, variants) in listOf(
                'a' to "àáâäåãæ", 'e' to "éèêë", 'i' to "íìîï", 'o' to "óòôöøõ", 'u' to "úùûü",
                'c' to "ç", 'n' to "ñ", 'y' to "ýÿ", 'ا' to "آأإٱ", 'ی' to "ئيى", 'و' to "ؤ",
                'ه' to "ةۀ", 'ک' to "ك",
            )) for (v in variants) put(v, base)
        }
    }
}

/** Words with log-probabilities, indexed by the keys that type them. */
class Lexicon(val geometry: KeyGeometry, entries: List<Pair<String, Float>>, unwanted: Set<Int> = emptySet()) {
    val words = Array(entries.size) { entries[it].first }
    val logp = FloatArray(entries.size) { entries[it].second }

    /** Swear words: recognised when typed, never suggested unless the user has taught them. */
    val blocked = BooleanArray(entries.size) { it in unwanted }

    /** Keys pressed for each word. */
    val keys = Array(entries.size) { geometry.keysOf(words[it]) }

    /** Like [keys] with double letters merged: what a glide traces. */
    val path = Array(entries.size) { merge(keys[it]) }

    /** Word ids by first key; ids keep the entries' order (most frequent first). */
    val byFirstKey: Array<IntArray>

    private val ids = HashMap<String, Int>(entries.size * 2)

    init {
        val buckets = Array(geometry.size) { ArrayList<Int>() }
        for (i in words.indices) {
            ids.putIfAbsent(words[i].lowercase(), i)
            keys[i].firstOrNull()?.let { buckets[it.toInt()].add(i) }
        }
        byFirstKey = Array(geometry.size) { buckets[it].toIntArray() }
    }

    /** Id of [word] ignoring case, or -1. */
    fun find(word: String) = ids[word.lowercase()] ?: -1

    companion object {
        private fun merge(keys: ByteArray): ByteArray {
            val out = ByteArray(keys.size)
            var n = 0
            for (k in keys) if (n == 0 || out[n - 1] != k) out[n++] = k
            return if (n == keys.size) keys else out.copyOf(n)
        }

        fun read(geometry: KeyGeometry, reader: BufferedReader): Lexicon {
            val raw = ArrayList<Pair<String, Long>>(65_000)
            val unwanted = HashSet<Int>()
            reader.forEachLine { line ->
                val tab = line.indexOf('\t')
                if (tab > 0) {
                    if (line.endsWith("\tx")) unwanted.add(raw.size)
                    raw.add(line.substring(0, tab) to line.substring(tab + 1).removeSuffix("\tx").toLong())
                }
            }
            val total = ln(raw.sumOf { it.second }.toDouble())
            return Lexicon(geometry, raw.map { (w, n) -> w to (ln(n.toDouble()) - total).toFloat() }, unwanted)
        }
    }
}

/**
 * A lexicon used with a log-probability [penalty] (0 for the keyboard's own language) and, when the
 * previous word is known, a [gain] per word for how well it follows.
 */
class Source(val lexicon: Lexicon, val penalty: Float = 0f, val gain: FloatArray? = null) {
    fun prior(id: Int) = lexicon.logp[id] - penalty + (gain?.get(id) ?: 0f)
}

class Candidate(val word: String, val score: Float, val editCost: Float = 0f, val completion: Boolean = false)

/** Keeps the best [limit] distinct words. */
class TopK(private val limit: Int) {
    private val items = ArrayList<Candidate>(limit + 1)
    val threshold get() = if (items.size < limit) Float.NEGATIVE_INFINITY else items.last().score

    fun add(c: Candidate) {
        if (c.score <= threshold) return
        val same = items.indexOfFirst { it.word == c.word }
        if (same >= 0) {
            if (items[same].score >= c.score) return
            items.removeAt(same)
        }
        val at = items.indexOfFirst { it.score < c.score }
        items.add(if (at < 0) items.size else at, c)
        if (items.size > limit) items.removeAt(items.size - 1)
    }

    fun toList(): List<Candidate> = items.toList()
}
