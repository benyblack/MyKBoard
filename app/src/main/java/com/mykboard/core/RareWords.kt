package com.mykboard.core

import java.io.DataInputStream

/**
 * Real words too rare for the dictionary, which only need to be recognised. A Bloom filter written by
 * tools/build_known_words.py: it knows every word on the list, and takes about one other in 300 for one.
 */
class RareWords private constructor(private val size: Int, private val hashes: Int, private val bits: ByteArray) {

    operator fun contains(word: String): Boolean {
        var h = -0x340d631b7bdddcdbL // FNV-1a
        for (c in word) for (letter in fold(c)) h = (h xor letter.code.toLong()) * 0x100000001b3L
        h = h xor (h ushr 32)
        val a = h and 0xffffffffL
        val b = (h ushr 32) or 1
        return (0 until hashes).all { i ->
            val at = ((a + i * b) % size).toInt()
            bits[at ushr 3].toInt() shr (at and 7) and 1 == 1
        }
    }

    /** Small letters without the half-space, as in the list. */
    private fun fold(c: Char) = if (c == ZWNJ[0]) "" else c.lowercase()

    companion object {
        private const val MAGIC = 0x4D4B4233

        fun read(input: DataInputStream): RareWords {
            require(input.readInt() == MAGIC) { "not a rare-word list" }
            val size = input.readInt()
            return RareWords(size, input.readInt(), ByteArray(size / 8).also(input::readFully))
        }
    }
}
