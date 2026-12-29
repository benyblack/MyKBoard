package com.mykboard.core

/** Where the finger came down for each character of a word, in key units; NaN where that isn't known. */
class Touches(val xs: FloatArray, val ys: FloatArray) {

    /** Collects touches while a word is typed. The word itself may shrink or restart in the meantime. */
    class Recorder {
        private var xs = FloatArray(32)
        private var ys = FloatArray(32)
        private var size = 0

        fun clear() { size = 0 }

        /** The word had [length] characters and gets one more. */
        fun add(length: Int, x: Float, y: Float) {
            if (length >= xs.size) { xs = xs.copyOf(length * 2); ys = ys.copyOf(length * 2) }
            while (size < length) { xs[size] = Float.NaN; ys[size++] = Float.NaN }
            xs[length] = x
            ys[length] = y
            size = length + 1
        }

        /** Touches of a word of [length] characters, or null if they weren't all recorded. */
        fun of(length: Int) = if (length == 0 || length > size) null else Touches(xs.copyOf(length), ys.copyOf(length))
    }
}
