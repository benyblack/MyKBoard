package com.mykboard.core

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineTest {
    @Test fun english() {
        val en = Support.engine(Lang.EN)
        assertEquals("the", en.tap("teh").correction)
        assertEquals("The", en.tap("Teh").correction)
        assertEquals("don't", en.tap("dont").correction)
        assertEquals("I'm", en.tap("im").correction)
        assertEquals("I", en.tap("i").correction)
        assertEquals("Monday", en.tap("monday").correction)
        for (w in listOf("hello", "its", "well", "were", "iPhone", "h2o", "NASA", "go", "xkcdq")) assertNull(w, en.tap(w).correction)
    }

    @Test fun swedishMixedWithEnglish() {
        val sv = Support.engine(Lang.SV)
        assertEquals("också", sv.tap("ocksa").correction)
        for (w in listOf("har", "här", "for", "för", "yesterday", "i", "sommarstuga", "hans")) assertNull(w, sv.tap(w).correction)
    }

    @Test fun persian() {
        val fa = Support.engine(Lang.FA)
        assertEquals("می${ZWNJ}خوام", fa.tap("میخوام").correction)
        assertEquals("آب", fa.tap("اب").correction)
        for (w in listOf("سلام", "با", "از", "کتاب", "مریم")) assertNull(w, fa.tap(w).correction)
    }

    @Test fun learnsNewWords() {
        val en = Support.engine(Lang.EN)
        assertTrue("Quillonix" !in en.tap("quill").words)
        en.learn("Quillonix")
        en.learn("Quillonix")
        assertTrue("Quillonix" in en.tap("quill").words)
        assertNull(en.tap("Quillonix").correction)
        val copy = Support.engine(Lang.EN)
        copy.user.load(en.user.dump().lineSequence(), copy::isOffered)
        assertTrue("Quillonix" in copy.tap("quill").words)
    }

    @Test fun alwaysHasANextWord() {
        for (lang in Lang.entries) {
            val engine = Support.engine(lang)
            for (previous in listOf(null, Engine.SENTENCE, "Quillonix", "nerd", "webbref")) {
                val next = engine.next(previous, 3)
                assertEquals("$lang $previous $next", 3, next.distinct().size)
            }
        }
    }

    /** Misspellings listed in LANG.fix must not be dictionary words, and their right words must be. */
    @Test fun correctsCommonMisspellings() {
        for (lang in Lang.entries) {
            val engine = Support.engine(lang)
            val words = Support.lexicon(lang, lang) // "fins" is a word, but not a Swedish one
            val pairs = File("src/main/assets/dict/${lang.id}.fix").readLines().map { it.split('\t') }
            val wrong = pairs.mapNotNull { (typed, right) ->
                val got = engine.tap(typed, Engine.SENTENCE).correction
                if (words.find(typed) >= 0 || right.split(' ').any { words.find(it) < 0 } || !right.equals(got, ignoreCase = true)) "$typed: $got, not $right" else null
            }
            assertTrue("$lang $wrong", wrong.isEmpty())
        }
        assertEquals("weird", Support.engine(Lang.EN).tap("wierd", Engine.SENTENCE).correction)
    }

    @Test fun aCorrectionMustBeRejectedTwice() {
        val en = Support.engine(Lang.EN)
        en.rejectCorrection("teh")
        assertEquals("the", en.tap("teh").correction)
        en.rejectCorrection("teh")
        assertNull(en.tap("teh").correction)
    }

    @Test fun unlearnsAWordTheUserReturnedTo() {
        val en = Support.engine(Lang.EN)
        fun lines() = en.user.dump().lines().filter { it.isNotEmpty() }.toSet()
        en.learn("zorbly", previous = "good morning")
        val before = lines()
        en.learn("zorbly", 2, "good morning")
        en.learn("hello", previous = "<s>")
        assertTrue("zorbly" in en.tap("zorbl").words)
        en.unlearn("hello", previous = "<s>")
        en.unlearn("zorbly", 2, "good morning")
        assertEquals(before, lines())
        assertTrue("zorbly" !in en.tap("zorbl").words)
        en.unlearn("zorbly", 2, "good morning")
        en.unlearn("neverseen", previous = "good")
        assertEquals(emptySet<String>(), lines())
    }

    @Test fun forgetsOneWord() {
        val en = Support.engine(Lang.EN)
        en.learn("teh", 2, "don't")
        en.learn("Teh", 2)
        en.learn("cat", 1, "teh")
        en.learn("Quillonix", 2, "hello")
        assertTrue(en.user.remembers("TEH"))
        assertTrue(en.forget("teh"))
        assertEquals("the", en.tap("teh").correction)
        assertTrue(en.user.dump(), !en.user.dump().contains("teh", ignoreCase = true))
        assertTrue(!en.forget("teh"))
        assertNull(en.tap("Quillonix").correction)
        assertTrue("Quillonix" in en.next("hello"))
        assertEquals(1, en.user.count("cat"))
    }

    @Test fun layoutsFillTheirWidth() {
        for (lang in Lang.entries) for (layout in listOf(Layouts.letters(lang), Layouts.symbols(lang, false), Layouts.symbols(lang, true))) {
            for (row in layout.rows) {
                val width = row.sumOf { it.weight.toDouble() }
                assertTrue("$lang row $width of ${layout.columns}", width <= layout.columns && width >= layout.columns - 1)
            }
        }
    }

    @Test fun contextDecidesBetweenWords() {
        val en = Support.engine(Lang.EN)
        assertEquals("you", en.next("thank").first())
        assertTrue("to" in en.next("going"))
        assertTrue(en.next(Engine.SENTENCE).isNotEmpty())
        val fa = Support.engine(Lang.FA)
        assertEquals("دارم", fa.next("دوست").first())
        // Same path as many shorter words; the previous word settles it.
        val (x, y) = Support.trace(fa.geometryForTest, fa.geometryForTest.keysOf("دارم"), java.util.Random(1), 0.2f)
        assertEquals("دارم", fa.glide(x, y, x.size, "دوست").first())
    }

    @Test fun learnsPairs() {
        val en = Support.engine(Lang.EN)
        repeat(3) { en.learn("keyboard", 1, "glide") }
        assertEquals("keyboard", en.next("glide").first())
        val copy = Support.engine(Lang.EN)
        copy.user.load(en.user.dump().lineSequence(), copy::isOffered)
        assertEquals("keyboard", copy.next("glide").first())
    }

    @Test fun swearWordsAreNeverOfferedUnlessTaught() {
        val en = Support.engine(Lang.EN)
        assertTrue("shit" !in en.tap("shi").words)
        assertTrue("fucking" !in en.tap("fuckin").words.drop(1))
        assertNull(en.tap("shit").correction)
        en.learn("shit", 2)
        assertTrue("shit" in en.tap("shi").words)
    }

    @Test fun swedishCompoundsAndPersianEndingsAreLeftAlone() {
        val sv = Support.engine(Lang.SV)
        for (w in listOf("sommarstugedörr", "tangentbordsapp", "köksbordslampa")) assertNull(w, sv.tap(w).correction)
        val fa = Support.engine(Lang.FA)
        assertEquals("گوشی${ZWNJ}هاتون", fa.tap("گوشیهاتون").correction)
    }

    @Test fun findsThePreviousWord() {
        assertEquals(Engine.SENTENCE, Engine.previousWord(""))
        assertEquals(Engine.SENTENCE, Engine.previousWord("Hello. "))
        assertEquals(Engine.SENTENCE, Engine.previousWord("سلام؟ "))
        assertEquals("don't", Engine.previousWord("I don’t "))
        assertEquals("well", Engine.previousWord("well, "))
        assertEquals("می${ZWNJ}خوام", Engine.previousWord("من می${ZWNJ}خوام "))
        assertNull(Engine.previousWord("room 42 "))
    }

    @Test fun globeSkipsLanguagesThatAreOff() {
        assertEquals(Lang.SV, Lang.after(Lang.EN, Lang.entries.toSet()))
        assertEquals(Lang.EN, Lang.after(Lang.FA, Lang.entries.toSet()))
        assertEquals(Lang.FA, Lang.after(Lang.EN, setOf(Lang.EN, Lang.FA)))
        assertEquals(Lang.FA, Lang.after(Lang.SV, setOf(Lang.EN, Lang.FA))) // the one in use was turned off
        assertEquals(Lang.FA, Lang.after(Lang.FA, setOf(Lang.FA)))
    }

    @Test fun dictionariesHoldRealWords() {
        val en = Support.engine(Lang.EN)
        assertEquals("and", en.tap("amd").correction)
        assertEquals("you", en.tap("yoi").correction)
        assertEquals("Of course", en.tap("Ofcourse").correction)
        val sv = Support.engine(Lang.SV)
        for (w in listOf("bära", "saga", "täck", "rått", "hälla")) assertTrue(w, sv.isOffered(w))
        for (w in listOf("halsa", "ocksa", "frän")) assertTrue(w, !sv.isOffered(w)) // mostly «hälsa», «också» and «från» gone wrong
    }

    @Test fun rareWordsAreLeftAlone() {
        val en = Support.engine(Lang.EN)
        for (w in listOf("taxidermist", "croupier", "seashells", "exude", "Porcupines", "dog's", "taxidermist's")) assertNull(w, en.tap(w).correction)
        assertTrue("seashells" !in en.tap("seashel").words) // recognised, never suggested
        val sv = Support.engine(Lang.SV)
        for (w in listOf("bära", "humorlös", "lejontämjare", "Haralds")) assertNull(w, sv.tap(w).correction)
        assertEquals("också", sv.tap("ocksa").correction)
        val fa = Support.engine(Lang.FA)
        for (w in listOf("لذیذترین", "قتلگاه")) assertNull(w, fa.tap(w).correction)
        // Slips that happen to be rare words, and short forms without their apostrophe.
        assertEquals("name", en.tap("jame").correction)
        assertEquals("can't", en.tap("cant").correction)
        assertEquals("tomorrow", en.tap("tomorow").correction)
    }

    @Test fun contextIsTwoWords() {
        assertEquals("good morning", Engine.context("Say good morning "))
        assertEquals("${Engine.SENTENCE} well", Engine.context("Yes. well, "))
        assertEquals("${Engine.SENTENCE} hi", Engine.context("hi "))
        assertEquals("people", Engine.context("20 people "))
        assertEquals(Engine.SENTENCE, Engine.context("See you. "))
        assertNull(Engine.context("room 42 "))
        assertEquals("you soon", Engine.context("see you", "soon"))
        assertEquals("فکر کردم", Engine.context("من", "فکر کردم"))
        assertEquals("hi", Engine.context(null, "hi"))
    }

    @Test fun twoWordsPredictBetterThanOne() {
        val en = Support.engine(Lang.EN)
        assertEquals("to", en.next("want you").first())
        assertTrue("forward" !in en.next("the look", 3))
        assertTrue("you" in en.next("nice to", 5) || "meet" in en.next("nice to", 5))
    }

    @Test fun habitsGuideTypingAndGlidingGradually() {
        val en = Support.engine(Lang.EN)
        val geo = en.geometryForTest
        val (x, y) = Support.trace(geo, geo.keysOf("our"), java.util.Random(2), 0.1f)
        val before = en.glide(x, y, x.size, "this or").first()
        en.learn("out", 1, "that or") // once, and after another word
        assertEquals(before, en.glide(x, y, x.size, "this or").first())
        assertTrue("skiing" !in en.tap("sk", "we love").words.take(1))
        repeat(3) { en.learn("skiing", 1, "we love") }
        assertEquals("skiing", en.tap("sk", "we love").words.first())
    }

    @Test fun oneUseDoesNotCrowdOutGoodGuesses() {
        val en = Support.engine(Lang.EN)
        val before = en.next("see you", 2)
        en.learn("know", 1, "do you")
        assertEquals(before, en.next("see you", 2))
    }

    @Test fun learnsWhatFollowsTwoWords() {
        val en = Support.engine(Lang.EN)
        repeat(3) { en.learn("skiing", 1, "we love") }
        repeat(3) { en.learn("chess", 1, "they love") }
        assertTrue("skiing" in en.next("we love", 3) && "chess" !in en.next("we love", 3))
        assertTrue("chess" in en.next("they love", 3) && "skiing" !in en.next("they love", 3))
        repeat(20) { en.learn("skiing", 1, "we love") }
        assertEquals("skiing", en.next("we love").first())
        val copy = Support.engine(Lang.EN)
        copy.user.load(en.user.dump().lineSequence(), copy::isOffered)
        assertEquals("skiing", copy.next("we love").first())
        en.forget("love")
        assertTrue(en.user.all().keys.none { "love" in it })
    }

    @Test fun glideLogRoundTrip() {
        val e = GlideLog.Entry(Lang.FA, "سلام", "سلامت", null, floatArrayOf(1f, 1.25f, 3f), floatArrayOf(0.5f, 0.5f, 2.5f))
        val back = GlideLog.decode(GlideLog.encode(e))!!
        assertEquals(listOf(e.chosen, e.first, e.previous), listOf(back.chosen, back.first, back.previous))
        assertTrue(e.xs.contentEquals(back.xs) && e.ys.contentEquals(back.ys))
        assertNull(GlideLog.decode("nonsense"))
    }
}
