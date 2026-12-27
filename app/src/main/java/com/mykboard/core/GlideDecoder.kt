package com.mykboard.core

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max

/**
 * Finds the words whose key sequence best explains a finger trace.
 *
 * The trace is aligned to a word's keys with dynamic programming: every trace point belongs to the
 * straight line between two consecutive keys, in order. A word pays for how far the trace strays
 * from those lines, how far it passes from each key, and how much its length differs from the
 * ideal path. Word frequency then settles what the trace leaves open ("pit" / "pot" / "put").
 *
 * Stateless, so it can run on several threads at once. Coordinates are key units (see [KeyGeometry]).
 */
object GlideDecoder {
    /** Check changes with GlideReplayTest (real glides) and SentenceTest (simulated ones). */
    class Weights(
        val key: Float = 2.4f,
        val line: Float = 2.6f,
        val length: Float = 7f,
        val prior: Float = 0.48f,
    )

    val DEFAULT = Weights()

    private const val STEP = 0.25f
    private const val MAX_POINTS = 160
    private const val END_RADIUS = 1.7f

    fun decode(
        xs: FloatArray, ys: FloatArray, count: Int, sources: List<Source>, limit: Int = 8, w: Weights = DEFAULT,
    ): List<Candidate> {
        val top = TopK(limit)
        if (count < 2 || sources.isEmpty()) return emptyList()
        var length = 0f
        for (i in 1 until count) length += hypot(xs[i] - xs[i - 1], ys[i] - ys[i - 1])
        if (length < 0.3f) return emptyList()

        val n = ceil(length / STEP).toInt().coerceIn(16, MAX_POINTS)
        val gx = FloatArray(n)
        val gy = FloatArray(n)
        resample(xs, ys, count, length, gx, gy)
        val lineWeight = w.line * length / n

        val geo = sources[0].lexicon.geometry
        val startCost = FloatArray(geo.size) { sq(geo.x[it] - gx[0]) + sq(geo.y[it] - gy[0]) }
        val endCost = FloatArray(geo.size) { sq(geo.x[it] - gx[n - 1]) + sq(geo.y[it] - gy[n - 1]) }
        val keyDist = Array(geo.size) { k -> FloatArray(n) { w.key * (sq(geo.x[k] - gx[it]) + sq(geo.y[k] - gy[it])) } }
        val cost = FloatArray(64)

        for (source in sources) {
            val lex = source.lexicon
            for (first in 0 until geo.size) {
                if (startCost[first] > END_RADIUS * END_RADIUS) continue
                for (id in lex.byFirstKey[first]) {
                    val path = lex.path[id]
                    val m = path.size
                    if (m < 2 || m > cost.size || lex.blocked[id]) continue
                    val last = path[m - 1].toInt()
                    if (endCost[last] > END_RADIUS * END_RADIUS) continue

                    val base = w.prior * source.prior(id)
                    if (base - w.key * (startCost[first] + endCost[last]) <= top.threshold) continue
                    var ideal = 0f
                    for (k in 1 until m) {
                        ideal += hypot(
                            geo.x[path[k].toInt()] - geo.x[path[k - 1].toInt()],
                            geo.y[path[k].toInt()] - geo.y[path[k - 1].toInt()],
                        )
                    }
                    if (abs(ideal - length) > 1.5f + 0.5f * max(ideal, length)) continue
                    val fixed = base - w.length * sq(ln((length + 0.5f) / (ideal + 0.5f)))
                    val budget = fixed - top.threshold
                    if (budget <= 0f) continue

                    val aligned = align(gx, gy, geo, path, keyDist, lineWeight, cost, budget)
                    if (aligned < budget) top.add(Candidate(lex.words[id], fixed - aligned))
                }
            }
        }
        return top.toList()
    }

    /** Cheapest in-order assignment of trace points to the lines between keys, or infinity above [budget]. */
    private fun align(
        gx: FloatArray, gy: FloatArray, geo: KeyGeometry, path: ByteArray, keyDist: Array<FloatArray>,
        lineWeight: Float, cost: FloatArray, budget: Float,
    ): Float {
        val segments = path.size - 1
        cost.fill(Float.POSITIVE_INFINITY, 0, segments)
        for (i in gx.indices) {
            var best = Float.POSITIVE_INFINITY
            for (s in minOf(segments - 1, i) downTo 0) {
                val from = path[s].toInt()
                val enter = when {
                    s > 0 -> cost[s - 1] + keyDist[from][i]
                    i == 0 -> keyDist[from][0]
                    else -> Float.POSITIVE_INFINITY
                }
                val c = minOf(cost[s], enter)
                if (c >= budget) {
                    cost[s] = Float.POSITIVE_INFINITY
                    continue
                }
                val to = path[s + 1].toInt()
                val dx = geo.x[to] - geo.x[from]
                val dy = geo.y[to] - geo.y[from]
                val px = gx[i] - geo.x[from]
                val py = gy[i] - geo.y[from]
                val t = ((px * dx + py * dy) / (dx * dx + dy * dy)).coerceIn(0f, 1f)
                cost[s] = c + lineWeight * (sq(px - t * dx) + sq(py - t * dy))
                if (cost[s] < best) best = cost[s]
            }
            if (best >= budget) return Float.POSITIVE_INFINITY
        }
        return cost[segments - 1] + keyDist[path[segments].toInt()][gx.size - 1]
    }

    private fun resample(xs: FloatArray, ys: FloatArray, count: Int, length: Float, gx: FloatArray, gy: FloatArray) {
        val n = gx.size
        val step = length / (n - 1)
        gx[0] = xs[0]
        gy[0] = ys[0]
        var out = 1
        var walked = 0f
        for (i in 1 until count) {
            val seg = hypot(xs[i] - xs[i - 1], ys[i] - ys[i - 1])
            while (out < n - 1 && seg > 0f && walked + seg >= out * step) {
                val t = (out * step - walked) / seg
                gx[out] = xs[i - 1] + t * (xs[i] - xs[i - 1])
                gy[out] = ys[i - 1] + t * (ys[i] - ys[i - 1])
                out++
            }
            walked += seg
        }
        while (out < n) {
            gx[out] = xs[count - 1]
            gy[out] = ys[count - 1]
            out++
        }
    }

    private fun sq(v: Float) = v * v
}
