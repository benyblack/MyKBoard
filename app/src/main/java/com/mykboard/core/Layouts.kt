package com.mykboard.core

enum class Lang(val id: String, val label: String, val rtl: Boolean = false) {
    EN("en", "English"),
    SV("sv", "Svenska"),
    FA("fa", "فارسی", rtl = true);

    companion object {
        fun of(id: String) = entries.first { it.id == id }

        /** The first of the languages [on] that comes after [current], going round; [current] if it is the only one. */
        fun after(current: Lang, on: Set<Lang>) =
            (1..entries.size).map { entries[(current.ordinal + it) % entries.size] }.firstOrNull { it in on } ?: current
    }
}

const val ZWNJ = "\u200c"

enum class Action { TEXT, SHIFT, BACKSPACE, SPACE, ENTER, SYMBOLS, SYMBOLS2, LETTERS, LANGUAGE }

/** [weight] is the key's width measured in letter-key widths. */
class Key(
    val action: Action,
    val text: String = "",
    val weight: Float = 1f,
    val alternates: List<String> = emptyList(),
    val hint: String = "",
) {
    /** True for keys a glide may start on. */
    val isLetter get() = action == Action.TEXT && text.length == 1 && text[0].isLetter()
}

/** [columns] is the row width in letter-key widths; narrower rows are centred. */
class Layout(val rows: List<List<Key>>, val columns: Float) {

    class Placed(val key: Key, val left: Float, val row: Int) {
        val centerX get() = left + key.weight / 2
    }

    /** Keys in "key units": x in letter-key widths, y in rows. */
    val placed: List<Placed> = rows.flatMapIndexed { r, row ->
        var x = (columns - row.sumOf { it.weight.toDouble() }.toFloat()) / 2
        row.map { key -> Placed(key, x, r).also { x += key.weight } }
    }
}

object Layouts {
    private fun alternates(vararg pairs: String) =
        pairs.associate { it[0].toString() to it.drop(1).map(Char::toString) }

    private val latin = alternates("eéèêë", "aáàâäåæ", "oóòôöøœ", "uúùûü", "iíìîï", "cç", "nñ", "sßš", "yýÿ", "zž")
    private val persian = alternates("اآأإء", "یئيى", "هةۀ", "وؤ", "کك", "زژ", "جچ")

    private fun letters(row: String, alts: Map<String, List<String>>, digits: String = "") =
        row.mapIndexed { i, c ->
            val digit = digits.getOrNull(i)?.toString()
            Key(Action.TEXT, c.toString(), 1f, listOfNotNull(digit) + alts[c.toString()].orEmpty(), digit.orEmpty())
        }

    private fun bottom(columns: Float, left: Key, persian: Boolean): List<Key> {
        val comma = if (persian) "،" else ","
        val period = Key(
            Action.TEXT, ".", 1f,
            if (persian) listOf("؟", "!", "؛", ":", "…", "«", "»") else listOf("?", "!", ";", ":", "…", "'", "\"", "-", "@"),
        )
        val keys = mutableListOf(
            left,
            Key(Action.TEXT, comma, 1f, if (persian) listOf("؛", ",") else listOf(";", "'")),
            Key(Action.LANGUAGE),
        )
        if (persian) keys += Key(Action.TEXT, ZWNJ)
        val used = keys.sumOf { it.weight.toDouble() }.toFloat() + 1f + 1.5f
        keys += Key(Action.SPACE, " ", columns - used)
        keys += period
        keys += Key(Action.ENTER, weight = 1.5f)
        return keys
    }

    private fun build(columns: Int, rows: List<String>, alts: Map<String, List<String>>, digits: String, persian: Boolean): Layout {
        val side = (columns - rows[2].length) / 2f
        val third =
            if (persian) letters(rows[2], alts) + Key(Action.BACKSPACE, weight = columns - rows[2].length.toFloat())
            else listOf(Key(Action.SHIFT, weight = side)) + letters(rows[2], alts) + Key(Action.BACKSPACE, weight = side)
        return Layout(
            listOf(
                letters(rows[0], alts, digits), letters(rows[1], alts), third,
                bottom(columns.toFloat(), Key(Action.SYMBOLS, weight = 1.5f), persian),
            ),
            columns.toFloat(),
        )
    }

    private val main = mapOf(
        Lang.EN to build(10, listOf("qwertyuiop", "asdfghjkl", "zxcvbnm"), latin, "1234567890", false),
        Lang.SV to build(11, listOf("qwertyuiopå", "asdfghjklöä", "zxcvbnm"), latin, "1234567890", false),
        Lang.FA to build(11, listOf("ضصثقفغعهخحج", "شسیبلاتنمکگ", "ظطژزرذدپوچ"), persian, "۱۲۳۴۵۶۷۸۹۰", true),
    )

    fun letters(lang: Lang) = main.getValue(lang)

    /** [letters] under a row of digits. */
    fun lettersWithDigits(lang: Lang) = tall.getValue(lang)

    private val tall = Lang.entries.associateWith { lang ->
        val plain = letters(lang)
        val digits = (if (lang == Lang.FA) "۱۲۳۴۵۶۷۸۹۰" else "1234567890").map { Key(Action.TEXT, it.toString()) }
        val first = plain.rows[0].map { Key(it.action, it.text, it.weight, it.alternates.filterNot { a -> a[0].isDigit() }) }
        Layout(listOf(digits, first) + plain.rows.drop(1), plain.columns)
    }

    private fun chars(s: String, alts: Map<String, List<String>> = emptyMap()) =
        s.map { Key(Action.TEXT, it.toString(), 1f, alts[it.toString()].orEmpty()) }

    fun symbols(lang: Lang, second: Boolean): Layout {
        val fa = lang == Lang.FA
        val digits = if (fa) "۱۲۳۴۵۶۷۸۹۰" else "1234567890"
        val alts = if (fa) digits.mapIndexed { i, c -> c.toString() to listOf("1234567890"[i].toString()) }.toMap()
        else alternates("\$€£¥", "-–—", "1½¼¹", "2²", "3³", "0°")
        val rows = when {
            second -> listOf("~`|•√π÷×§∆", "£¥€¢^°={}\\", "%©®™[]<>")
            fa -> listOf(digits, "@#﷼_&-+()/", "*\"«»:؛!؟")
            lang == Lang.SV -> listOf(digits, "@#€_&-+()/", "*\"':;!?=")
            else -> listOf(digits, "@#\$_&-+()/", "*\"':;!?=")
        }
        val toggle = if (second) Action.SYMBOLS else Action.SYMBOLS2
        return Layout(
            listOf(
                chars(rows[0], alts), chars(rows[1], alts),
                listOf(Key(toggle)) + chars(rows[2]) + Key(Action.BACKSPACE),
                bottom(10f, Key(Action.LETTERS, weight = 1.5f), fa),
            ),
            10f,
        )
    }
}
