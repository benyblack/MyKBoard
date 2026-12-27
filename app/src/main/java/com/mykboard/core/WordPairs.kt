package com.mykboard.core

import java.io.DataInputStream

/** Which words tend to follow which. Written by tools/build_language_data.py; ids are [Lexicon] ids. */
class WordPairs private constructor(private val start: IntArray, private val next: CharArray, private val gain: ByteArray) {

    /** Row for the beginning of a sentence. */
    val sentenceStart get() = start.size - 2

    /** Calls [use] with each likely follower and ln(1 + 1.5 * P(next | previous) / P(next)). */
    inline fun forEach(previous: Int, use: (id: Int, gain: Float) -> Unit) {
        for (i in from(previous) until from(previous + 1)) use(idAt(i), gainAt(i))
    }

    fun from(row: Int) = start[row]
    fun idAt(i: Int) = next[i].code
    fun gainAt(i: Int) = (gain[i].toInt() and 255) * 12f / 255

    companion object {
        private const val MAGIC = 0x4D4B4231

        fun read(input: DataInputStream): WordPairs {
            require(input.readInt() == MAGIC) { "not a word-pair table" }
            val size = input.readInt()
            val pairs = input.readInt()
            val head = ByteArray(4 * (size + 1)).also(input::readFully)
            val ids = ByteArray(2 * pairs).also(input::readFully)
            val gain = ByteArray(pairs).also(input::readFully)
            fun at(b: ByteArray, i: Int) = b[i].toInt() and 255
            return WordPairs(
                IntArray(size + 1) { i ->
                    (at(head, 4 * i) shl 24) or (at(head, 4 * i + 1) shl 16) or (at(head, 4 * i + 2) shl 8) or at(head, 4 * i + 3)
                },
                CharArray(pairs) { i -> ((at(ids, 2 * i) shl 8) or at(ids, 2 * i + 1)).toChar() },
                gain,
            )
        }
    }
}
