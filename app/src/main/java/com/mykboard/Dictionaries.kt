package com.mykboard

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.mykboard.core.Engine
import com.mykboard.core.KeyGeometry
import com.mykboard.core.GlideLog
import com.mykboard.core.Lang
import com.mykboard.core.Language
import com.mykboard.core.Layouts
import com.mykboard.core.Lexicon
import com.mykboard.core.UserWords
import com.mykboard.core.WordPairs
import com.mykboard.core.RareWords
import com.mykboard.core.WordTriples
import com.mykboard.core.WordsFile
import java.io.DataInputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** A word the user has typed. [own] ones are suggested only because they were learned. */
class LearnedWord(val lang: Lang, val word: String, val count: Int, val own: Boolean)

/** Loads one engine per language and keeps learned words on disk. Shared by the service and settings. */
object Dictionaries {
    private val engines = ConcurrentHashMap<Lang, Engine>()
    private val io: ExecutorService = Executors.newSingleThreadExecutor()
    private var started = false

    fun engine(lang: Lang): Engine? = engines[lang]

    /** Loads [first] before the others; [onLoaded] runs on a background thread after each one. */
    @Synchronized fun load(context: Context, first: Lang, onLoaded: () -> Unit) {
        if (started) return
        started = true
        val app = context.applicationContext
        for (lang in listOf(first) + (Lang.entries - first)) io.execute {
            val geometry = KeyGeometry(Layouts.letters(lang))
            fun read(dict: Lang) = Language(
                app.assets.open("dict/${dict.id}.txt").bufferedReader().use { Lexicon.read(geometry, it) },
                DataInputStream(app.assets.open("dict/${dict.id}.ctx").buffered()).use(WordPairs::read),
                if ("${dict.id}.fix" !in app.assets.list("dict").orEmpty()) emptyMap()
                else app.assets.open("dict/${dict.id}.fix").bufferedReader().useLines(Language::readFixes),
                DataInputStream(app.assets.open("dict/${dict.id}.tri").buffered()).use(WordTriples::read),
                DataInputStream(app.assets.open("dict/${dict.id}.rare").buffered()).use(RareWords::read),
            )
            val engine = Engine(lang, read(lang), if (lang == Lang.SV) read(Lang.EN) else null)
            val file = file(app, lang)
            if (file.exists()) file.useLines { engine.user.load(it, engine::isOffered) }
            engines[lang] = engine
            onLoaded()
        }
    }

    fun save(context: Context) {
        val app = context.applicationContext
        io.execute { engines.forEach { (lang, engine) -> write(file(app, lang), engine.user.dump()) } }
    }

    /** Writes learned words of all languages to [target]. [done] gets the word count, or null on failure. */
    fun export(context: Context, target: Uri, done: (Int?) -> Unit) = background(context, done) { app ->
        val entries = Lang.entries.flatMap { lang ->
            engines.getValue(lang).user.all().entries.sortedByDescending { it.value }
                .map { WordsFile.Entry(lang, it.key, it.value) }
        }
        app.contentResolver.openOutputStream(target, "wt")!!.bufferedWriter().use { it.write(WordsFile.write(entries)) }
        entries.count { !it.isPair }
    }

    /** Merges an exported file into the learned words. [done] gets the word count, or null if it can't be read. */
    fun import(context: Context, source: Uri, done: (Int?) -> Unit) = background(context, done) { app ->
        val entries = app.contentResolver.openInputStream(source)!!.bufferedReader().useLines { WordsFile.read(it) }
        entries?.groupBy { it.lang }?.forEach { (lang, words) ->
            val engine = engines.getValue(lang)
            engine.user.merge(words.associate { it.word to it.count }, engine::isOffered)
            write(file(app, lang), engine.user.dump())
        }
        entries?.count { !it.isPair }
    }

    fun learnedWords(context: Context, done: (List<LearnedWord>?) -> Unit) = background(context, done) {
        engines.values.flatMap { engine ->
            engine.user.words().map { (word, n) -> LearnedWord(engine.lang, word, n, n >= UserWords.LEARNED && !engine.isOffered(word)) }
        }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.word })
    }

    /** Forgets one word and saves at once. */
    fun forget(context: Context, lang: Lang, word: String, done: () -> Unit = {}) = background(context, { _: Unit? -> done() }) { app ->
        val engine = engines.getValue(lang)
        engine.forget(word)
        write(file(app, lang), engine.user.dump())
    }

    // --- Recorded glides, only when the user has switched recording on -------------------------------

    fun record(context: Context, glide: GlideLog.Entry) {
        val app = context.applicationContext
        io.execute {
            val file = glides(app)
            if (file.length() < MAX_GLIDE_BYTES) file.appendText(GlideLog.encode(glide) + "\n")
        }
    }

    fun countGlides(context: Context, done: (Int?) -> Unit) =
        background(context, done) { app -> glides(app).let { f -> if (f.exists()) f.useLines { it.count() } else 0 } }

    fun exportGlides(context: Context, target: Uri, done: (Int?) -> Unit) = background(context, done) { app ->
        val lines = glides(app).let { if (it.exists()) it.readLines() else emptyList() }
        app.contentResolver.openOutputStream(target, "wt")!!.bufferedWriter().use { out -> lines.forEach { out.write(it + "\n") } }
        lines.size
    }

    fun deleteGlides(context: Context, done: (Int?) -> Unit) = background(context, done) { app ->
        glides(app).delete()
        0
    }

    private fun glides(context: Context) = File(context.filesDir, "glides.tsv")
    private const val MAX_GLIDE_BYTES = 5_000_000L

    /** Runs [work] after the dictionaries have loaded. */
    private fun <T> background(context: Context, done: (T?) -> Unit, work: (Context) -> T?) {
        val app = context.applicationContext
        load(app, Prefs(app).lang) {}
        io.execute {
            val result = try {
                work(app)
            } catch (e: Exception) { // the file belongs to another app, which can fail in any way
                Log.w("MyKBoard", "Learned words file failed", e)
                null
            }
            Handler(Looper.getMainLooper()).post { done(result) }
        }
    }

    fun clearLearned(context: Context) {
        val app = context.applicationContext
        io.execute {
            engines.values.forEach { it.user.clear() }
            Lang.entries.forEach { file(app, it).delete() }
        }
    }

    private fun write(file: File, text: String) {
        val temp = File(file.path + ".tmp")
        temp.writeText(text)
        temp.renameTo(file)
    }

    private fun file(context: Context, lang: Lang) = File(context.filesDir, "learned_${lang.id}.txt")
}
