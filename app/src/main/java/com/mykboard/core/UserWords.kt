package com.mykboard.core

import kotlin.math.ln
import kotlin.math.min

/**
 * Words the user has typed and which words followed them, with counts. Used from several threads.
 *
 * On disk and in exports a pair is a line like "good morning<TAB>3"; words never contain spaces. What came
 * before can also be two words, as in "see you soon<TAB>2".
 */
class UserWords(private val geometry: KeyGeometry) {
    private val counts = HashMap<String, Int>()
    private val pairs = HashMap<String, HashMap<String, Int>>()
    private var pairCount = 0

    /** Goes up with every change, so that cached results can be dropped. */
    @Volatile var version = 0
        private set

    /** Learned words the dictionary doesn't offer, ready to be suggested. */
    @Volatile var lexicon = Lexicon(geometry, emptyList())
        private set

    @Synchronized fun count(word: String) = counts[word] ?: 0

    fun isLearned(word: String) = count(word) >= LEARNED

    @Synchronized fun add(word: String, times: Int, offered: (String) -> Boolean) {
        val before = count(word)
        counts[word] = min(before + times, MAX_COUNT)
        version++
        if (!offered(word) && before + times >= LEARNED) rebuild(offered)
    }

    @Synchronized fun addPair(previous: String, next: String) {
        putPair(previous.lowercase(), next, followersOf(previous)[next]?.plus(1) ?: 1)
        version++
    }

    /** Takes back [add]. */
    @Synchronized fun remove(word: String, times: Int, offered: (String) -> Boolean) {
        val before = counts[word] ?: return
        if (before > times) counts[word] = before - times else counts.remove(word)
        version++
        if (before >= LEARNED && !offered(word)) rebuild(offered)
    }

    /** Takes back [addPair]. */
    @Synchronized fun removePair(previous: String, next: String) {
        val followers = pairs[previous.lowercase()] ?: return
        val n = followers[next] ?: return
        if (n > 1) {
            followers[next] = n - 1
        } else {
            followers.remove(next)
            pairCount--
            if (followers.isEmpty()) pairs.remove(previous.lowercase())
        }
        version++
    }

    /** Words that followed [previous], with counts. */
    @Synchronized fun followers(previous: String): Map<String, Int> = HashMap(followersOf(previous))

    private fun followersOf(previous: String): Map<String, Int> = pairs[previous.lowercase()].orEmpty()

    private fun putPair(previous: String, next: String, n: Int) {
        if (pairCount >= MAX_PAIRS) {
            pairs.values.forEach { it.values.removeAll { n -> n < 2 } }
            pairs.values.removeAll { it.isEmpty() }
            pairCount = pairs.values.sumOf { it.size }
            if (pairCount >= MAX_PAIRS) return
        }
        if (pairs.getOrPut(previous) { HashMap() }.put(next, min(n, MAX_COUNT)) == null) pairCount++
    }

    /** Adds words and pairs from another copy. Keeps the larger count, so importing twice changes nothing. */
    @Synchronized fun merge(entries: Map<String, Int>, offered: (String) -> Boolean) {
        for ((key, n) in entries) {
            val space = key.lastIndexOf(' ')
            if (space < 0) counts[key] = min(maxOf(count(key), n), MAX_COUNT)
            else {
                val next = key.substring(space + 1)
                val previous = key.substring(0, space)
                putPair(previous, next, maxOf(followersOf(previous)[next] ?: 0, n))
            }
        }
        version++
        rebuild(offered)
    }

    fun load(lines: Sequence<String>, offered: (String) -> Boolean) = merge(
        lines.mapNotNull { line ->
            val tab = line.indexOf('\t')
            if (tab <= 0) null else line.substring(tab + 1).toIntOrNull()?.let { line.substring(0, tab) to it }
        }.toMap(),
        offered,
    )

    /** Words, and pairs as "previous next", where previous is one or two words. */
    @Synchronized fun all(): Map<String, Int> = HashMap(counts).also { all ->
        for ((previous, next) in pairs) for ((word, n) in next) all["$previous $word"] = n
    }

    fun dump() = all().entries.joinToString("") { "${it.key}\t${it.value}\n" }

    /** Removes [word] in any capitalisation, and every pair with it. False if there was nothing to remove. */
    @Synchronized fun forget(word: String, offered: (String) -> Boolean): Boolean {
        fun same(other: String) = other.equals(word, ignoreCase = true)
        var found = counts.keys.removeAll(::same)
        found = pairs.keys.removeAll { it.split(' ').any(::same) } || found
        for (next in pairs.values) found = next.keys.removeAll(::same) || found
        if (!found) return false
        pairs.values.removeAll { it.isEmpty() }
        pairCount = pairs.values.sumOf { it.size }
        version++
        rebuild(offered)
        return true
    }

    /** Whether [forget] would remove anything. */
    @Synchronized fun remembers(word: String): Boolean {
        fun same(other: String) = other.equals(word, ignoreCase = true)
        return counts.keys.any(::same) || pairs.any { (previous, next) -> previous.split(' ').any(::same) || next.keys.any(::same) }
    }

    @Synchronized fun words(): Map<String, Int> = HashMap(counts)

    @Synchronized fun clear() {
        counts.clear()
        pairs.clear()
        pairCount = 0
        version++
        lexicon = Lexicon(geometry, emptyList())
    }

    private fun rebuild(offered: (String) -> Boolean) {
        lexicon = Lexicon(geometry, counts.entries
            .filter { it.value >= LEARNED && !offered(it.key) }
            .sortedByDescending { it.value }
            .map { it.key to min(-6f, -11f + ln(it.value.toFloat())) })
    }

    companion object {
        /** Uses before an unknown word counts as a real one. */
        const val LEARNED = 2
        private const val MAX_COUNT = 10_000
        private const val MAX_PAIRS = 50_000
    }
}
