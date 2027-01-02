package com.duiye.reader.core

/** 在英文正文里取词、扩选。下标都是段内的字符位置。 */
object Words {
    /** 太常见的虚词：单独查没有意义，也不给它们划线。 */
    val plain = ("a an the and or but nor so yet if as at by for from in into of off on onto out over to up upon with without than then that this these those there here " +
        "i me my you your he him his she her it its we us our they them their who whom whose which what when while where why how because though although until before after again also be am is are was were been being do does did done " +
        "have has had having will would shall should can could may might must not no all any some such one only very just now too more most much many").split(' ').toSet()

    /** 以 char 为中心取出一个英文词的范围；不是词则为 null。 */
    fun at(s: String, char: Int): IntRange? {
        fun part(i: Int) = i in s.indices && (s[i].isLetter() && s[i] < '\u0250' ||
            (s[i] == '\'' || s[i] == '’' || s[i] == '-') && i > 0 && i + 1 < s.length && s[i - 1].isLetter() && s[i + 1].isLetter())
        return around(char, ::part)
    }

    private inline fun around(char: Int, part: (Int) -> Boolean): IntRange? {
        var c = char
        if (!part(c)) { if (part(c - 1)) c-- else if (part(c + 1)) c++ else return null }
        var a = c
        var b = c
        while (part(a - 1)) a--
        while (part(b + 1)) b++
        return a..b
    }

    /** 扩选时数字也算词，否则选不到“in 1905”这样的结尾。 */
    private fun solid(s: String, i: Int): Boolean {
        fun plain(k: Int) = k in s.indices && s[k].isLetterOrDigit() && s[k] < '\u0250'
        return plain(i) || i in s.indices && plain(i - 1) && plain(i + 1) && (s[i] == '\'' || s[i] == '’' || s[i] == '-' || (s[i] == '.' || s[i] == ',') && s[i - 1].isDigit() && s[i + 1].isDigit())
    }

    /**
     * 从已选中的 base 扩选（或收回）到 char 所在的词。按整词取，不出 base 所在的那句话；
     * 落在标点、空白上时，取靠近 base 一侧的词。
     */
    fun span(s: String, base: IntRange, char: Int): IntRange {
        val sen = Text.sentenceAt(s, Lang.EN, base.first)
        var i = char.coerceIn(sen.first, sen.last)
        val step = if (i < base.first) 1 else -1
        while (i in sen && !solid(s, i)) i += step
        if (i !in sen) return base
        val w = around(i) { k -> solid(s, k) } ?: return base
        return minOf(base.first, w.first)..maxOf(base.last, w.last)
    }

    /** 选区里的第一个词与最后一个词，拖动一端时另一端就是固定点。 */
    fun first(s: String, r: IntRange) = around(r.first) { k -> k in r && solid(s, k) } ?: r
    fun last(s: String, r: IntRange) = around(r.last) { k -> k in r && solid(s, k) } ?: r

    private val word = Regex("[\\p{L}\\p{Nd}]+(?:['’.,-][\\p{L}\\p{Nd}]+)*")
    fun count(s: String) = word.findAll(s).count()
}
