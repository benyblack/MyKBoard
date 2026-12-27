package com.mykboard.core

import java.util.Random
import kotlin.math.abs
import kotlin.math.exp

/** Types words with a synthetic, imprecise finger. */
class TapTyping(val lang: Lang, private val rnd: Random, private val spread: Float, private val shiftX: Float = 0f, private val shiftY: Float = 0f) {
    val lex = Support.lexicon(lang)
    private val geo = lex.geometry
    private val letters = Layouts.letters(lang).placed.filter { it.key.isLetter }
    private val cumulative = FloatArray(lex.words.size)
    private var sum = 0f

    init {
        for (i in cumulative.indices) {
            val w = lex.words[i]
            if (w.length >= 2 && !lex.blocked[i] && w.all { it.isLetter() && letters.any { k -> k.key.text[0] == it } }) sum += exp(0.8f * lex.logp[i])
            cumulative[i] = sum
        }
    }

    class Typed(val meant: String, val text: String, val touches: Touches)

    fun word(): String {
        val at = cumulative.binarySearch(rnd.nextFloat() * sum)
        return lex.words[if (at < 0) -at - 1 else at]
    }

    /** Besides imprecise touches, one word in fifteen has a letter left out, doubled or swapped. */
    fun type(meant: String): Typed {
        var word = meant
        if (word.length > 3 && rnd.nextInt(15) == 0) {
            val i = 1 + rnd.nextInt(word.length - 2)
            word = when (rnd.nextInt(3)) {
                0 -> word.removeRange(i, i + 1)
                1 -> word.substring(0, i) + word[i] + word.substring(i)
                else -> word.substring(0, i) + word[i + 1] + word[i] + word.substring(i + 2)
            }
        }
        val keys = geo.keysOf(word)
        val xs = FloatArray(keys.size) { geo.x[keys[it].toInt()] + shiftX + rnd.nextGaussian().toFloat() * spread }
        val ys = FloatArray(keys.size) { (geo.y[keys[it].toInt()] + shiftY + rnd.nextGaussian().toFloat() * spread * 0.8f).coerceIn(0.01f, 2.99f) }
        val text = String(CharArray(keys.size) { i ->
            letters.filter { it.row == ys[i].toInt() }.minByOrNull { abs(it.centerX - xs[i]) }!!.key.text[0]
        })
        return Typed(meant, text, Touches(xs, ys))
    }
}
