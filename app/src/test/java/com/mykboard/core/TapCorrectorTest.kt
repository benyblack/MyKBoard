package com.mykboard.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TapCorrectorTest {
    private fun suggest(lex: Lexicon, typed: String) = TapCorrector.suggest(typed, listOf(Source(lex))).also { list ->
        println("TAP $typed -> " + list.take(5).joinToString { "${it.word}(%.1f/%.2f%s)".format(it.score, it.editCost, if (it.completion) "+" else "") })
    }.map { it.word }

    @Test fun english() {
        val en = Support.lexicon(Lang.EN)
        assertEquals("the", suggest(en, "teh").first())
        assertEquals("don't", suggest(en, "dont").first())
        assertEquals("tomorrow", suggest(en, "tomorow").first())
        assertEquals("I", suggest(en, "i").first())
        assertTrue("keyboard" in suggest(en, "keyb"))
        suggest(en, "hwllo"); suggest(en, "becuase"); suggest(en, "yesterdsy")
    }

    @Test fun swedish() {
        val sv = Support.lexicon(Lang.SV)
        assertEquals("också", suggest(sv, "ocksa").first())
        assertTrue("förstår" in suggest(sv, "först"))
    }

    @Test fun persian() {
        val fa = Support.lexicon(Lang.FA)
        assertEquals("می${ZWNJ}کنم", suggest(fa, "میکنم").first())
        assertEquals("آب", suggest(fa, "اب").first())
        suggest(fa, "سلا")
    }
}
