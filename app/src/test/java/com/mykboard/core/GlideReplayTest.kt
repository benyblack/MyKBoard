package com.mykboard.core

import java.io.File
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Replays glides recorded on the phone (Settings, "Export recorded glides") and looks for decoder
 * weights that fit them better: ./gradlew testDebugUnitTest --tests '*GlideReplay*' -Pglides=FILE
 */
class GlideReplayTest {
    private fun hits(engines: Map<Lang, Engine>, log: List<GlideLog.Entry>, w: GlideDecoder.Weights) = log.count { e ->
        engines.getValue(e.lang).glide(e.xs, e.ys, e.xs.size, e.previous, 1, w).firstOrNull().equals(e.chosen, ignoreCase = true)
    }

    @Test fun tune() {
        val file = File(System.getProperty("glides").orEmpty())
        assumeTrue(file.isFile)
        val log = file.readLines().mapNotNull(GlideLog::decode)
        val engines = log.map { it.lang }.distinct().associateWith(Support::engine)
        val usable = log.filter { engines.getValue(it.lang).isOffered(it.chosen) }
        println("GLIDES ${log.size} recorded, ${log.size - usable.size} with words missing from the dictionary: " +
            (log - usable.toSet()).map { it.chosen }.distinct().take(40))
        for ((lang, own) in usable.groupBy { it.lang }) {
            println("GLIDES $lang: ${hits(engines, own, GlideDecoder.DEFAULT)} of ${own.size} right first time with today's weights")
        }
        val grid = buildList {
            for (key in listOf(1.6f, 2.4f, 3.4f)) for (line in listOf(1.6f, 2.6f, 4f)) for (length in listOf(4f, 7f, 11f))
                for (prior in listOf(0.35f, 0.48f, 0.65f)) add(GlideDecoder.Weights(key, line, length, prior))
        }
        val sample = usable.shuffled(Random(1)).take(300)
        grid.parallelStream().map { it to hits(engines, sample, it) }.toList().sortedByDescending { it.second }.take(5).forEach { (w, n) ->
            println("GLIDES $n of ${sample.size} with key=${w.key} line=${w.line} length=${w.length} prior=${w.prior}")
        }
        println("GLIDES Change the defaults only for a clear gain on 200 or more glides.")
    }

    /** The tool itself, on made-up glides. */
    @Test fun replaysALog() {
        val en = Support.engine(Lang.EN)
        val lines = listOf("hello", "keyboard", "tomorrow").map { word ->
            val (x, y) = Support.trace(en.geometryForTest, en.geometryForTest.keysOf(word), Random(2), 0.1f)
            GlideLog.encode(GlideLog.Entry(Lang.EN, word, word, null, x, y))
        }
        assertEquals(3, hits(mapOf(Lang.EN to en), lines.map { GlideLog.decode(it)!! }, GlideDecoder.DEFAULT))
    }
}
