package com.mykboard.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WordsFileTest {
    private fun flat(entries: List<WordsFile.Entry>?) = entries?.map { Triple(it.lang, it.word, it.count) }

    @Test fun roundTrip() {
        val entries = listOf(
            WordsFile.Entry(Lang.EN, "Quillonix", 2), WordsFile.Entry(Lang.SV, "sommarstuga", 5),
            WordsFile.Entry(Lang.SV, "god morgon", 4), WordsFile.Entry(Lang.SV, "<s> hej", 4), WordsFile.Entry(Lang.EN, "<s> see you", 2),
            WordsFile.Entry(Lang.FA, "می${ZWNJ}خوام", 9),
        )
        assertEquals(flat(entries), flat(WordsFile.read(WordsFile.write(entries).lineSequence())))
        assertEquals(flat(entries), flat(WordsFile.read(WordsFile.write(entries).replace("\n", "\r\n").lineSequence())))
    }

    @Test fun rejectsOtherFilesAndSkipsDamagedLines() {
        assertNull(WordsFile.read(emptySequence()))
        assertNull(WordsFile.read(sequenceOf("hello", "en\tword\t3")))
        val text = WordsFile.write(emptyList()) + "en\tgood\t3\nxx\tbad\t3\nen\tfour words are wrong\t3\nen\tbad\t-1\nen\tbad\nen\t123\t4\n"
        assertEquals(listOf("good"), WordsFile.read(text.lineSequence())!!.map { it.word })
    }

    @Test fun mergeKeepsLargerCounts() {
        val en = Support.engine(Lang.EN)
        en.learn("Quillonix", 5)
        repeat(2) { en.user.merge(mapOf("Quillonix" to 3, "Kboardy" to 2), en::isOffered) }
        assertEquals(mapOf("Quillonix" to 5, "Kboardy" to 2), en.user.all())
        assertTrue("Kboardy" in en.tap("kboard").words)
    }
}
