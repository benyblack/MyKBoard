package com.mykboard.core

import java.util.Random
import org.junit.Assert.assertTrue
import org.junit.Test

class TapAccuracyEnTest : TapAccuracy(Lang.EN)
class TapAccuracySvTest : TapAccuracy(Lang.SV)
class TapAccuracyFaTest : TapAccuracy(Lang.FA)

abstract class TapAccuracy(private val lang: Lang) {
    private val engine = Support.engine(lang)

    /** Share of [words] that end up as meant after space, in percent. */
    private fun right(words: List<TapTyping.Typed>, withTouches: Boolean) = 100.0 / words.size * words.count {
        val result = engine.tap(it.text, touches = if (withTouches) it.touches else null)
        (result.correction ?: it.text).equals(it.meant, ignoreCase = true)
    }

    @Test fun touchesHelp() {
        for (spread in listOf(0.18f, 0.25f, 0.32f)) {
            val typing = TapTyping(lang, Random(11), spread)
            val words = List(1000) { typing.type(typing.word()) }
            val plain = right(words, false)
            val touched = right(words, true)
            println("TAP %s spread %.2f: %.1f%% right without touches, %.1f%% with".format(lang, spread, plain, touched))
            assertTrue("$lang $spread", touched >= plain)
        }
    }

    /** Made-up words typed cleanly: knowing the touches must not make autocorrect more eager. */
    @Test fun unknownWordsAreLeftAlone() {
        val typing = TapTyping(lang, Random(12), 0.12f)
        val rnd = Random(13)
        val words = generateSequence { typing.word() + typing.word() }.filter { it.length in 5..10 && !engine.isKnown(it) }
            .take(600).map { typing.type(it) }.filter { it.text == it.meant && rnd.nextInt(2) == 0 }.toList()
        val plain = right(words, false)
        val touched = right(words, true)
        println("TAP %s unknown words kept: %.1f%% without touches, %.1f%% with".format(lang, plain, touched))
        assertTrue("$lang", touched >= plain - 1) // one or two words touched at the edge of a key
    }

    @Test fun touchesFollowTheWord() {
        val r = Touches.Recorder()
        r.add(0, 1f, 1f); r.add(1, 2f, 1f); r.add(2, 3f, 1f)
        r.add(1, 9f, 1f) // two letters deleted, one typed
        assertTrue(r.of(2)!!.xs.contentEquals(floatArrayOf(1f, 9f)))
        assertTrue(r.of(3) == null)
        r.add(0, 5f, 1f) // a new word
        assertTrue(r.of(1)!!.xs.contentEquals(floatArrayOf(5f)))
    }
}
