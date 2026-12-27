package com.mykboard.core

import java.io.File
import java.util.Random
import org.junit.Assume.assumeTrue
import org.junit.Test

class SentenceEnTest : Sentences(Lang.EN)
class SentenceSvTest : Sentences(Lang.SV)
class SentenceFaTest : Sentences(Lang.FA)

/**
 * Glides every word of real sentences, with and without the words before as context, and checks next-word suggestions.
 * Run with -Psentences=DIR, the folder given to tools/build_language_data.py, which writes heldout_en.txt and so on there; skipped otherwise.
 */
abstract class Sentences(private val lang: Lang) {
    @Test fun accuracy() {
        val file = File(System.getProperty("sentences").orEmpty(), "heldout_${lang.id}.txt")
        assumeTrue(file.exists())
        val engine = Support.engine(lang)
        val geo = engine.geometryForTest
        val rnd = Random(5)
        val hits = IntArray(4)
        var n = 0
        val next = IntArray(6) // guessed among three from two words, one, none; the same after typing one letter
        var m = 0
        for ((at, line) in file.readLines().withIndex()) {
            var before = ""
            for (raw in line.replace('’', '\'').split(' ')) {
                val word = raw.trim('.', ',', '!', '?', '"', '-', '؟', '،', ':', ';', '…')
                val previous = Engine.context(before)
                before += "$raw "
                val keys = geo.keysOf(word)
                fun same(s: String) = s.equals(word, ignoreCase = true)
                if (previous != null && engine.isOffered(word)) {
                    val last = previous.substringAfterLast(' ')
                    for ((i, context) in listOf(previous, last, null).withIndex()) {
                        if (engine.next(context, 3).any(::same)) next[i]++
                        if (engine.tap(word.take(1), context, 3).words.any(::same)) next[3 + i]++
                    }
                    m++
                }
                if (at >= 300 || !engine.isOffered(word) || keys.size < 2 || keys.distinct().size < 2) continue
                val (x, y) = Support.trace(geo, keys, rnd, 0.25f)
                val plain = engine.glide(x, y, x.size, null, 3)
                val context = engine.glide(x, y, x.size, previous, 3)
                if (same(plain.firstOrNull().orEmpty())) hits[0]++
                if (plain.any(::same)) hits[1]++
                if (same(context.firstOrNull().orEmpty())) hits[2]++
                if (context.any(::same)) hits[3]++
                n++
            }
        }
        val p = hits.map { "%.1f%%".format(100.0 * it / n) }
        println("SENTENCES $lang, $n words: alone ${p[0]} (top 3 ${p[1]}), with context ${p[2]} (top 3 ${p[3]})")
        val q = next.map { "%.1f%%".format(100.0 * it / m) }
        println("NEXT $lang, $m words, top 3 from two words / one / none: ${q.take(3)}, after one letter: ${q.drop(3)}")
    }
}
