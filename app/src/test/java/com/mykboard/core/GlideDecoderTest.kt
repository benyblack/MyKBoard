package com.mykboard.core

import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GlideDecoderTest {
    private fun glide(lex: Lexicon, word: String, sources: List<Source> = listOf(Source(lex))): List<String> {
        val (x, y) = Support.trace(lex.geometry, lex.geometry.keysOf(word), Random(1), 0f)
        return GlideDecoder.decode(x, y, x.size, sources).map { it.word }
    }

    @Test fun cleanTraces() {
        val en = Support.lexicon(Lang.EN)
        for (w in listOf("hello", "keyboard", "the", "because", "tomorrow", "don't")) assertEquals(w, glide(en, w).first())
        val sv = Support.lexicon(Lang.SV)
        for (w in listOf("också", "människor", "behöver", "språk", "för")) assertEquals(w, glide(sv, w).first())
        val fa = Support.lexicon(Lang.FA)
        for (w in listOf("سلام", "می${ZWNJ}کنم", "خیلی", "دوست")) assertEquals(w, glide(fa, w).first())
    }

    @Test fun englishWordOnSwedishLayout() {
        val sv = Support.lexicon(Lang.SV)
        val sources = listOf(Source(sv), Source(Support.lexicon(Lang.EN, Lang.SV), 2.5f))
        assertEquals("yesterday", glide(sv, "yesterday", sources).first())
        assertEquals("fortfarande", glide(sv, "fortfarande", sources).first())
    }

    @Test fun tooShortToBeAGlide() {
        val en = Support.lexicon(Lang.EN)
        assertTrue(GlideDecoder.decode(floatArrayOf(1f, 1.01f), floatArrayOf(1f, 1f), 2, listOf(Source(en))).isEmpty())
    }
}
