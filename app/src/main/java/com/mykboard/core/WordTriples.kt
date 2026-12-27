package com.mykboard.core

import java.io.DataInputStream
import kotlin.math.exp
import kotlin.math.ln

/**
 * Which words tend to follow which two words, where that differs from what [WordPairs] says about the
 * second of them. Written by tools/build_language_data.py.
 */
class WordTriples private constructor(
    private val first: CharArray, private val second: CharArray, private val rest: ByteArray,
    private val start: IntArray, private val next: CharArray, private val gain: ByteArray,
) {
    /** Row for two words, or -1. */
    fun find(a: Int, b: Int): Int {
        var low = 0
        var high = first.size - 1
        while (low <= high) {
            val mid = (low + high) ushr 1
            val order = if (first[mid].code != a) first[mid].code - a else second[mid].code - b
            if (order == 0) return mid
            if (order < 0) low = mid + 1 else high = mid - 1
        }
        return -1
    }

    /** Gain of a word that isn't listed in [row], from its gain after the second word alone. */
    fun others(row: Int, gain: Float) = ln(1 + (rest[row].toInt() and 255) / 255f * (exp(gain) - 1))

    /** Calls [use] with each listed follower and its gain, which means the same as in [WordPairs]. */
    inline fun forEach(row: Int, use: (id: Int, gain: Float) -> Unit) {
        for (i in from(row) until from(row + 1)) use(idAt(i), gainAt(i))
    }

    fun from(row: Int) = start[row]
    fun idAt(i: Int) = next[i].code
    fun gainAt(i: Int) = (gain[i].toInt() and 255) * 12f / 255

    companion object {
        private const val MAGIC = 0x4D4B4232

        fun read(input: DataInputStream): WordTriples {
            require(input.readInt() == MAGIC) { "not a word-triple table" }
            val rows = input.readInt()
            val entries = input.readInt()
            fun bytes(n: Int) = ByteArray(n).also(input::readFully)
            fun chars(n: Int) = bytes(2 * n).let { b ->
                CharArray(n) { (((b[2 * it].toInt() and 255) shl 8) or (b[2 * it + 1].toInt() and 255)).toChar() }
            }
            val first = chars(rows)
            val second = chars(rows)
            val count = bytes(rows)
            val rest = bytes(rows)
            val start = IntArray(rows + 1)
            for (i in 0 until rows) start[i + 1] = start[i] + (count[i].toInt() and 255)
            return WordTriples(first, second, rest, start, chars(entries), bytes(entries))
        }
    }
}
