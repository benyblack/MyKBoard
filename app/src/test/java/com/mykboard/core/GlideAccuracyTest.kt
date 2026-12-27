package com.mykboard.core

import java.util.Random
import kotlin.math.exp
import org.junit.Assert.assertTrue
import org.junit.Test

class GlideAccuracyEnTest : GlideAccuracy(Lang.EN)
class GlideAccuracySvTest : GlideAccuracy(Lang.SV)
class GlideAccuracyFaTest : GlideAccuracy(Lang.FA)

abstract class GlideAccuracy(private val lang: Lang) {
    /** Words drawn by frequency, traced with sloppy synthetic fingers. */
    @Test fun noisyAccuracy() {
        val lex = Support.lexicon(lang)
        val cumulative = FloatArray(lex.words.size)
        var sum = 0f
        for (i in cumulative.indices) {
            if (lex.path[i].size >= 2) sum += exp(0.7f * lex.logp[i]) // flattened, to favour longer words
            cumulative[i] = sum
        }
        for (noise in listOf(0.15f, 0.25f, 0.35f)) {
            val rnd = Random(42)
            var top1 = 0
            var top4 = 0
            var worst = 0L
            val n = 600
            val start = System.nanoTime()
            repeat(n) {
                val at = cumulative.binarySearch(rnd.nextFloat() * sum)
                val id = if (at < 0) -at - 1 else at
                val (x, y) = Support.trace(lex.geometry, lex.keys[id], rnd, noise)
                val t = System.nanoTime()
                val found = GlideDecoder.decode(x, y, x.size, listOf(Source(lex))).map { it.word }
                worst = maxOf(worst, System.nanoTime() - t)
                if (found.firstOrNull() == lex.words[id]) top1++
                if (lex.words[id] in found.take(4)) top4++
            }
            val ms = (System.nanoTime() - start) / 1e6 / n
            println("GLIDE %s noise %.2f: top1 %.1f%%  top4 %.1f%%  avg %.2f ms  worst %.1f ms".format(
                lang, noise, 100.0 * top1 / n, 100.0 * top4 / n, ms, worst / 1e6))
            if (noise < 0.2f) assertTrue("$lang top4", top4 > n * 0.9)
        }
    }
}
