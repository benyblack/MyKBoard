package com.mykboard.core

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.min

/** One language's dictionary, what follows what in it, and common misspellings with the right word. */
class Language(
    val lexicon: Lexicon, val pairs: WordPairs?, val fixes: Map<String, String> = emptyMap(), val triples: WordTriples? = null,
    val rare: RareWords? = null,
) {
    /**
     * Calls [use] with the likely words after [previous], a context as [Engine.context] returns it, and how much
     * more likely each is there: ln(1 + 1.5 * P(word | previous) / P(word)).
     */
    inline fun followers(previous: String, use: (id: Int, gain: Float) -> Unit) {
        val pairs = pairs ?: return
        val b = row(previous.substringAfterLast(' '))
        if (b < 0) return
        val a = if (' ' in previous) row(previous.substringBefore(' ')) else -1
        val both = if (a >= 0) triples?.find(a, b) ?: -1 else -1
        if (both < 0) return pairs.forEach(b, use)
        pairs.forEach(b) { id, gain -> use(id, triples!!.others(both, gain)) }
        triples!!.forEach(both, use) // after the pairs, as it knows better
    }

    fun row(word: String) = if (word == Engine.SENTENCE) pairs?.sentenceStart ?: -1 else lexicon.find(word)


    companion object {
        fun readFixes(lines: Sequence<String>) = lines.map { it.split('\t') }.filter { it.size == 2 }.associate { it[0] to it[1] }
    }
}

/** Suggestions for one keyboard language, optionally mixed with a [secondary] one. */
class Engine(val lang: Lang, private val primary: Language, private val secondary: Language?) {
    internal val geometryForTest get() = primary.lexicon.geometry
    val user = UserWords(geometryForTest)

    @Volatile var mixSecondary = true

    private val words get() = primary.lexicon

    fun isKnown(word: String) = words.find(word) >= 0 || (secondary?.lexicon?.find(word) ?: -1) >= 0

    /** "Hello" at the start of a sentence is "hello"; names and unknown words stay as they are. */
    fun usualForm(text: String): String {
        val id = words.find(text)
        if (id >= 0) return words.words[id]
        val other = secondary?.lexicon ?: return text
        return other.find(text).let { if (it >= 0) other.words[it] else text }
    }

    /** Known, and not a word that is kept out of suggestions. */
    fun isOffered(word: String): Boolean {
        val id = words.find(word)
        if (id >= 0) return !words.blocked[id]
        val other = secondary?.lexicon ?: return false
        return other.find(word).let { it >= 0 && !other.blocked[it] }
    }

    /** [previous] is what [context] returns: the last word or two, or null when unknown. */
    fun learn(word: String, times: Int = 1, previous: String? = null) {
        user.add(word, times, ::isOffered)
        if (previous == null) return
        user.addPair(previous.substringAfterLast(' '), word)
        if (' ' in previous) user.addPair(previous, word)
    }

    /** Takes back [learn] with the same arguments, for a word the user returned to. */
    fun unlearn(word: String, times: Int = 1, previous: String? = null) {
        user.remove(word, times, ::isOffered)
        if (previous == null) return
        user.removePair(previous.substringAfterLast(' '), word)
        if (' ' in previous) user.removePair(previous, word)
    }

    /** The user rejected a correction. Once may be a slip of the finger, so it takes two to learn the word. */
    fun rejectCorrection(typed: String) = learn(typed)

    /** Drops what was learned about [word]; dictionary words stay available. */
    fun forget(word: String) = user.forget(word, ::isOffered)

    // --- Context ----------------------------------------------------------------------------------

    private class Context(val previous: String?, val version: Int, val mixed: Boolean, val sources: List<Source>)

    @Volatile private var cached: Context? = null

    /** How often the user went on with each of [words]; one of them follows with probability count / [total]. */
    private class Habit(val words: Map<String, Int>, val total: Float)

    /**
     * What the user does after [previous], and after the last word of it alone. It outweighs the dictionary
     * little by little, and soonest where all of [previous] is the same.
     */
    private fun habits(previous: String) = setOf(previous.substringAfterLast(' '), previous).mapNotNull { context ->
        val words = user.followers(context)
        if (words.isEmpty()) null
        else Habit(words, words.values.sum() + if (context == previous) HABIT_AFTER_TWO else HABIT_AFTER_ONE)
    }

    private fun sources(previous: String?): List<Source> {
        val version = user.version
        val mixed = mixSecondary
        cached?.let { if (it.previous == previous && it.version == version && it.mixed == mixed) return it.sources }
        val habits = previous?.let(::habits).orEmpty()

        fun source(lexicon: Lexicon, language: Language?, penalty: Float): Source {
            if (previous == null) return Source(lexicon, penalty)
            val gain = FloatArray(lexicon.words.size)
            language?.followers(previous) { id, g -> gain[id] = CONTEXT * g }
            val likely = HashMap<Int, Float>()
            for (habit in habits) for ((next, n) in habit.words) {
                lexicon.find(next).let { if (it >= 0) likely.merge(it, n / habit.total, Float::plus) }
            }
            // The same scale as the gains from the dictionary, see [Language.followers].
            for ((id, p) in likely) gain[id] = CONTEXT * ln(exp(gain[id] / CONTEXT) + 1.5f * p / exp(lexicon.logp[id]))
            return Source(lexicon, penalty, gain)
        }
        val sources = buildList {
            add(source(words, primary, 0f))
            if (mixed && secondary != null) add(source(secondary.lexicon, secondary, SECONDARY_PENALTY))
            user.lexicon.let { if (it.words.isNotEmpty()) add(source(it, null, 0f)) }
        }
        cached = Context(previous, version, mixed, sources)
        return sources
    }

    // --- Suggestions --------------------------------------------------------------------------------

    /** Words for a finger trace in key units, best first. */
    fun glide(
        xs: FloatArray, ys: FloatArray, count: Int, previous: String? = null, limit: Int = 5,
        weights: GlideDecoder.Weights = GlideDecoder.DEFAULT,
    ): List<String> =
        GlideDecoder.decode(xs, ys, count, sources(previous), limit + 5, weights)
            .take(limit).map { it.word }

    /** Likely words after [previous], best first; common words where that says too little, or is null. */
    fun next(previous: String?, limit: Int = 5): List<String> {
        val found = if (previous == null) emptyList() else followers(previous, limit)
        if (found.size >= limit) return found
        // The dictionary is sorted by frequency.
        val common = words.words.indices.asSequence().filter { !words.blocked[it] }.map { words.words[it] }
        return (found.asSequence() + common.filter { !it.equals(previous?.substringAfterLast(' '), ignoreCase = true) }).distinct().take(limit).toList()
    }

    private fun followers(previous: String, limit: Int): List<String> {
        val last = previous.substringAfterLast(' ')
        val scores = HashMap<String, Float>()
        fun add(language: Language, weight: Float) {
            val found = HashMap<Int, Float>()
            language.followers(previous) { id, gain -> found[id] = gain }
            for ((id, gain) in found) if (!language.lexicon.blocked[id]) {
                scores.merge(language.lexicon.words[id], weight * (exp(gain) - 1) / 1.5f * exp(language.lexicon.logp[id]), ::maxOf)
            }
        }
        add(primary, 1f)
        if (mixSecondary && secondary != null) add(secondary, if (words.find(last) >= 0) 0.05f else 1f)
        for (habit in habits(previous)) {
            val share = 1 - habit.words.values.sum() / habit.total
            for (e in scores) e.setValue(e.value * share)
            for ((word, n) in habit.words) if (isOffered(word) || user.isLearned(word)) {
                val shown = words.find(word).let { if (it >= 0) words.words[it] else word }
                scores.merge(shown, n / habit.total, Float::plus)
            }
        }
        return scores.entries.sortedByDescending { it.value }.take(limit).map { it.key }
    }

    class TapResult(val typed: String, val correction: String?, val words: List<String>)

    /** [touches], if known, tell near misses from clear hits. */
    fun tap(typed: String, previous: String? = null, limit: Int = 5, touches: Touches? = null): TapResult {
        val found = TapCorrector.suggest(typed, sources(previous), limit + 5, touches)
        val correction = correction(typed, found)?.let { matchCase(typed, it) }?.takeIf { it != typed }
        return TapResult(typed, correction, found.map { matchCase(typed, it.word) }.distinct().take(limit))
    }

    /** What to commit instead of [typed] when the word ends, or null to keep it. */
    private fun correction(typed: String, found: List<Candidate>): String? {
        if (user.isLearned(typed) || typed.any { it.isDigit() }) return null
        if (typed.drop(1).any { it.isUpperCase() } && typed.any { it.isLowerCase() }) return null
        primary.fixes[typed.lowercase()]?.let { return it }
        val exact = found.firstOrNull { it.editCost == 0f && !it.completion }

        val id = words.find(typed)
        if (id >= 0) {
            // «اب» is in the corpus, but only as a sloppy «آب».
            if (lang.rtl && exact != null && exact.word != typed) {
                val other = words.find(exact.word)
                if (other >= 0 && words.logp[other] > words.logp[id] + 2f) return exact.word
            }
            return words.words[id]
        }
        if (mixSecondary && secondary != null) {
            secondary.lexicon.find(typed).let { if (it >= 0) return secondary.lexicon.words[it] }
        }
        if (mixSecondary) secondary?.fixes?.get(typed.lowercase())?.let { return it }
        if (isPossessive(typed)) return null
        if (exact != null) return exact.word
        if (lang == Lang.FA) persianForm(typed)?.let { return it }
        if (lang == Lang.SV && isCompound(typed.lowercase())) return null

        val keys = words.geometry.keysOf(typed).size
        val limit = if (lang.rtl) 0.7f else if (keys <= 4) 0.95f else 1.35f
        if (keys < 3) return null
        val whole = found.filter { !it.completion }
        // A slip can hit a rare word too, but only a very likely word is worth the risk of spoiling a right one.
        if (isRare(typed)) return whole.firstOrNull()?.takeIf { it.editCost <= min(limit, SLIP) && it.score > CERTAIN }?.word
        whole.firstOrNull()?.let { if (it.editCost <= limit) return it.word }
        // Context can favour a word that is too different to use, such as "we're" for "wierd".
        return whole.take(3).firstOrNull { it.editCost <= CLOSE }?.word
    }

    /** Whether [word] is right although the dictionary lacks it. */
    private fun isRare(word: String): Boolean {
        if (primary.rare?.contains(word) == true || mixSecondary && secondary?.rare?.contains(word) == true) return true
        // «Haralds»
        return lang == Lang.SV && word.length > 3 && word.endsWith('s') && words.find(word.dropLast(1)) >= 0
    }

    /** "dog's": someone who types the apostrophe means it. */
    private fun isPossessive(typed: String): Boolean {
        val owner = typed.removeSuffix("'s")
        return owner.length > 1 && owner != typed && (isKnown(owner) || isRare(owner))
    }

    private fun isCommon(word: String, atLeast: Float) = words.find(word).let { it >= 0 && words.logp[it] > atLeast }

    /** Swedish builds words like "sommarstugedörr" freely, so two known halves make a known word. */
    private fun isCompound(word: String): Boolean {
        for (i in 3..word.length - 4) {
            if (!isCommon(word.substring(i), -12.5f)) continue
            val left = word.substring(0, i)
            if (isCommon(left, -12.5f)) return true
            // "arbetsplats", "gatukök": a linking s or a changed last vowel
            if (i > 4 && left.last() == 's' && isCommon(left.dropLast(1), -12.5f)) return true
            if (i > 4 && left.last() in "eou" && isCommon(left.dropLast(1) + "a", -12.5f)) return true
        }
        return false
    }

    /** «گوشیهامون» is «گوشی‌هامون»; «گوشیمون» is right as it is. Null if [typed] is neither. */
    private fun persianForm(typed: String): String? {
        PLURAL.matchEntire(typed)?.let { m ->
            if (words.find(m.groupValues[1]) >= 0) return m.groupValues[1] + ZWNJ + m.groupValues[2]
        }
        for (ending in ENDINGS) {
            if (typed.length - ending.length >= 3 && typed.endsWith(ending) && isCommon(typed.dropLast(ending.length), -12f)) return typed
        }
        return null
    }

    companion object {
        /** How near a guess below the best one must be to be used: about one swapped or missing letter.
         *  Looser values fix more typos but damage more names and rare words. */
        private const val CLOSE = 0.61f

        /** What it takes to replace a rare word: a slip no bigger than one neighbouring key or two swapped ones, and
         *  a guess with this score. Of rare words typed right, two in a hundred are then changed (Persian: ten). */
        private const val SLIP = 0.7f
        private const val CERTAIN = -11f

        /** Stands for the word before the first word of a sentence. */
        const val SENTENCE = "<s>"

        // How often the user must have gone on after some words before that counts as much as the dictionary, for
        // the last two words and for the last one alone. Smaller values make one-off phrases crowd out good guesses.
        private const val HABIT_AFTER_TWO = 8f
        private const val HABIT_AFTER_ONE = 120f
        private const val SECONDARY_PENALTY = 2.5f

        /** Weight of the previous word; the best value on held-out sentences (see SentenceTest). */
        private const val CONTEXT = 1.4f
        private val PLURAL = Regex("(.{3,}?)$ZWNJ?(ها|های|هایی|هام|هات|هاش|هامون|هاتون|هاشون|هایم|هایت|هایش|هایمان|هایتان|هایشان)")
        private val ENDINGS = listOf("مون", "تون", "شون", "مان", "تان", "شان", "ام", "م", "ت", "ش", "ی", "و")

        fun matchCase(typed: String, word: String) = when {
            typed.length > 1 && typed.all { !it.isLowerCase() } && typed.any { it.isUpperCase() } -> word.uppercase()
            typed.firstOrNull()?.isUpperCase() == true -> word.replaceFirstChar { it.uppercase() }
            else -> word
        }

        private val LAST_WORD = Regex("""[\p{L}\p{M}'’\-$ZWNJ]+$""")

        /**
         * What text ending in [before] says about the next word: the last two words, as "good morning" or
         * "$SENTENCE hello", or one word or [SENTENCE] where that is all there is, or null.
         */
        fun context(before: String): String? {
            val last = previousWord(before)
            if (last == null || last == SENTENCE) return last
            val end = LAST_WORD.find(trimmed(before))!!.range.first
            return listOfNotNull(previousWord(before.substring(0, end)), last).joinToString(" ")
        }

        /** The context after [text], one or more words, is added to [previous]. */
        fun context(previous: String?, text: String) =
            (previous?.split(' ').orEmpty() + text.split(' ')).takeLast(2).joinToString(" ")

        private fun trimmed(before: String) = before.trimEnd(' ', '\t', ',', '،', ';', '؛', ':', '"', '»', ')')

        internal fun previousWord(before: String): String? {
            val text = trimmed(before)
            if (text.isEmpty()) return if (before.isBlank()) SENTENCE else null
            if (text.last() in ".!?؟…\n") return SENTENCE
            return LAST_WORD.find(text)?.value?.trim('\'', '-')?.replace('’', '\'')?.ifEmpty { null }
        }
    }
}
