package com.mykboard.core

import kotlin.math.min
import kotlin.math.sqrt

/** Completions and spelling corrections for a word typed key by key. Stateless. */
object TapCorrector {
    private const val COMPLETION_COST = 0.12f
    private const val GAP = 0.9f
    private const val DOUBLE_GAP = 0.4f
    private const val SWAP = 0.6f
    private const val DIACRITIC = 0.35f

    // How much a touch tells about the key that was meant. Checked with TapAccuracyTest, which also
    // watches that names and rare words are left alone.
    private const val EDGE = 0.15f // cost of the neighbour when the touch is on the border between two keys
    private const val SPREAD = 0.42f // how far touches scatter, in key units
    private const val CLEAR_HIT = 0.6f // extra cost of another key when the touch is in the middle of one

    fun suggest(typed: String, sources: List<Source>, limit: Int = 8, touches: Touches? = null): List<Candidate> {
        if (sources.isEmpty()) return emptyList()
        val geo = sources[0].lexicon.geometry
        val keys = geo.keysOf(typed)
        val n = keys.size
        if (n == 0 || n > 30) return emptyList()
        val maxCost = if (n <= 2) 0.7f else if (n <= 4) 1.3f else 2.2f
        val editWeight = if (n <= 2) 8f else 5f
        // From the typed key to the one meant. Hitting the neighbouring key is a likelier slip than a distant one.
        val sub = Array(geo.size) { a ->
            FloatArray(geo.size) { b ->
                if (a == b) 0f
                else if (geo.isPlain(a, b)) DIACRITIC
                else min(1.2f, 0.25f + 0.4f * sqrt(geo.dist2(a, b)))
            }
        }
        // Cost of having meant key b with the j-th touch.
        val meant = Array(n) { sub[keys[it].toInt()] }
        if (touches != null && touches.xs.size == typed.length) {
            var j = 0
            for (i in typed.indices) {
                if (geo.keyOf(typed[i]) < 0) continue
                if (!touches.xs[i].isNaN()) meant[j] = touchCosts(geo, keys[j].toInt(), touches.xs[i], touches.ys[i], meant[j])
                j++
            }
        }
        val top = TopK(limit)
        var before = FloatArray(n + 1) // rows of the edit-distance table for word positions i-2, i-1, i
        var previous = FloatArray(n + 1)
        var row = FloatArray(n + 1)

        for (source in sources) {
            val lex = source.lexicon
            for (first in 0 until geo.size) {
                val near = geo.dist2(first, keys[0].toInt()) < 1.7f
                if (!near && !(n > 2 && first == keys[1].toInt())) continue
                for (id in lex.byFirstKey[first]) {
                    val word = lex.keys[id]
                    val m = word.size
                    if (m < n - 2 || lex.blocked[id]) continue
                    val prior = source.prior(id)
                    if (prior <= top.threshold) continue

                    row[0] = 0f
                    for (j in 1..n) row[j] = row[j - 1] + gap(keys, j - 1)
                    var bestPrefix = Float.POSITIVE_INFINITY
                    var i = 0
                    while (i < m) {
                        i++
                        val recycled = before
                        before = previous
                        previous = row
                        row = recycled
                        val key = word[i - 1].toInt()
                        val skip = gap(word, i - 1)
                        row[0] = previous[0] + skip
                        var least = row[0]
                        for (j in 1..n) {
                            var c = min(
                                previous[j - 1] + meant[j - 1][key],
                                min(previous[j] + skip, row[j - 1] + gap(keys, j - 1)),
                            )
                            if (i > 1 && j > 1 && word[i - 1] == keys[j - 2] && word[i - 2] == keys[j - 1] && word[i - 1] != word[i - 2]) {
                                c = min(c, before[j - 2] + SWAP)
                            }
                            row[j] = c
                            if (c < least) least = c
                        }
                        if (i < m && row[n] <= maxCost) {
                            bestPrefix = min(bestPrefix, row[n] + COMPLETION_COST * (m - i))
                        }
                        if (least > maxCost) break
                    }
                    val full = if (i == m) row[n] else Float.POSITIVE_INFINITY
                    if (full <= maxCost && full <= bestPrefix + 0.2f) {
                        top.add(Candidate(lex.words[id], prior - editWeight * full, full))
                    } else if (bestPrefix.isFinite()) {
                        top.add(Candidate(lex.words[id], prior - editWeight * bestPrefix - 1f, bestPrefix, completion = true))
                    }
                }
            }
        }
        return top.toList()
    }

    /** A touch at the edge of a key says little about which of the two keys was meant; one in the middle, a lot. */
    private fun touchCosts(geo: KeyGeometry, hit: Int, x: Float, y: Float, plain: FloatArray): FloatArray {
        fun dist2(key: Int): Float {
            val dx = x - geo.x[key]
            val dy = y - geo.y[key]
            return dx * dx + dy * dy
        }
        val own = dist2(hit)
        return FloatArray(geo.size) { b ->
            if (b == hit) 0f
            else (EDGE + (dist2(b) - own) / (10 * SPREAD * SPREAD)).coerceIn(0.05f, plain[b] + CLEAR_HIT)
                .let { if (geo.isPlain(hit, b)) min(it, DIACRITIC) else it }
        }
    }

    private fun gap(keys: ByteArray, at: Int) = if (at > 0 && keys[at] == keys[at - 1]) DOUBLE_GAP else GAP
}
