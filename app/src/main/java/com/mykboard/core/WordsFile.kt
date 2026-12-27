package com.mykboard.core

/** The file learned words are exported to: a header, then one `language<TAB>word<TAB>count` per line.
 * "previous next" in place of a word is a pair, where previous can be two words, see [UserWords]. */
object WordsFile {
    private const val HEADER = "# MyKBoard learned words 1"
    private const val MAX_WORD = 60

    class Entry(val lang: Lang, val word: String, val count: Int) {
        val isPair get() = ' ' in word
    }

    fun write(entries: List<Entry>) = buildString {
        append(HEADER).append('\n')
        for (e in entries) append(e.lang.id).append('\t').append(e.word).append('\t').append(e.count).append('\n')
    }

    /** Entries of an exported file, or null if it isn't one. Damaged lines are skipped. */
    fun read(lines: Sequence<String>): List<Entry>? {
        val all = lines.iterator()
        if (!all.hasNext() || all.next().trim().removePrefix("\uFEFF") != HEADER) return null
        return all.asSequence().mapNotNull(::parse).toList()
    }

    private fun parse(line: String): Entry? {
        val parts = line.trimEnd('\r').split('\t')
        if (parts.size != 3) return null
        val lang = Lang.entries.firstOrNull { it.id == parts[0] } ?: return null
        val word = parts[1]
        val count = parts[2].toIntOrNull() ?: return null
        val words = word.split(' ')
        val valid = words.size == 1 && isWord(word) ||
            words.size in 2..3 && (words[0] == Engine.SENTENCE || isWord(words[0])) && words.drop(1).all(::isWord)
        return if (count >= 1 && valid) Entry(lang, word, count) else null
    }

    private fun isWord(s: String) = s.length in 1..MAX_WORD && s.any { it.isLetter() } && s.none { it.isWhitespace() || it == '<' }
}
