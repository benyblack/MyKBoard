package com.mykboard.core

import java.io.DataInputStream
import java.io.File
import java.util.Random
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

object Support {
    fun lexicon(dict: Lang, layout: Lang = dict): Lexicon =
        File("src/main/assets/dict/${dict.id}.txt").bufferedReader()
            .use { Lexicon.read(KeyGeometry(Layouts.letters(layout)), it) }

    fun language(dict: Lang, layout: Lang = dict) = Language(
        lexicon(dict, layout),
        DataInputStream(File("src/main/assets/dict/${dict.id}.ctx").inputStream().buffered()).use(WordPairs::read),
        File("src/main/assets/dict/${dict.id}.fix").let { if (it.exists()) it.useLines(block = Language::readFixes) else emptyMap() },
        DataInputStream(File("src/main/assets/dict/${dict.id}.tri").inputStream().buffered()).use(WordTriples::read),
        DataInputStream(File("src/main/assets/dict/${dict.id}.rare").inputStream().buffered()).use(RareWords::read),
    )

    fun engine(lang: Lang) = Engine(lang, language(lang), if (lang == Lang.SV) language(Lang.EN, Lang.SV) else null)

    /**
     * A synthetic finger trace: every key is missed by a random amount, corners are rounded, and the
     * whole line drifts and wobbles. [noise] is the standard deviation of the misses in key widths.
     */
    fun trace(geo: KeyGeometry, keys: ByteArray, rnd: Random, noise: Float): Pair<FloatArray, FloatArray> {
        val driftX = rnd.nextGaussian().toFloat() * noise * 0.4f
        val driftY = rnd.nextGaussian().toFloat() * noise * 0.4f
        val kx = FloatArray(keys.size) { geo.x[keys[it].toInt()] + driftX + rnd.nextGaussian().toFloat() * noise }
        val ky = FloatArray(keys.size) { geo.y[keys[it].toInt()] + driftY + rnd.nextGaussian().toFloat() * noise * 0.8f }
        val px = ArrayList<Float>()
        val py = ArrayList<Float>()
        for (k in 1 until keys.size) {
            val steps = max(1, ceil(hypot(kx[k] - kx[k - 1], ky[k] - ky[k - 1]) / 0.08f).toInt())
            for (s in 0 until steps) {
                px += kx[k - 1] + (kx[k] - kx[k - 1]) * s / steps
                py += ky[k - 1] + (ky[k] - ky[k - 1]) * s / steps
            }
        }
        px += kx.last(); py += ky.last()
        val r = 4 // rounds corners over about 0.7 key widths
        val phase = rnd.nextFloat() * 6f
        fun smooth(p: List<Float>, wobble: Float) = FloatArray(p.size) { i ->
            val half = minOf(r, i, p.size - 1 - i)
            (i - half..i + half).map { p[it] }.average().toFloat() + wobble * sin(phase + i * 0.08f * PI.toFloat() / 2)
        }
        return smooth(px, 0.05f) to smooth(py, 0.05f)
    }
}
