package com.duiye.reader.core

/** 与语言有关的文本工具：字符分类、语言判断、断句、数字归一。 */
object Text {
    fun isHan(c: Char) = c in '\u4e00'..'\u9fff' || c in '\u3400'..'\u4dbf' || c in '\uf900'..'\ufaff'

    /** 占一个汉字宽度的字符（含全角标点、假名）。 */
    fun isWide(c: Char) = isHan(c) || c in '\u3000'..'\u30ff' || c in '\uff00'..'\uffef' ||
        c.isSurrogate() || c == '“' || c == '”' || c == '‘' || c == '’' || c == '—' || c == '…' || c == '·'

    fun hanCount(s: CharSequence): Int {
        var n = 0
        for (c in s) if (isHan(c)) n++
        return n
    }

    fun latinCount(s: CharSequence): Int {
        var n = 0
        for (c in s) if (c in 'a'..'z' || c in 'A'..'Z') n++
        return n
    }

    /** 中文一个字的信息量大约相当于三个多英文字母，按此折算后比较。 */
    fun langOf(s: CharSequence): Lang? {
        val han = hanCount(s)
        val lat = latinCount(s)
        if (han == 0 && lat == 0) return null
        return if (han * 3 >= lat) Lang.ZH else Lang.EN
    }

    private val abbreviations = setOf(
        "mr", "mrs", "ms", "dr", "st", "prof", "rev", "hon", "capt", "col", "gen", "lt", "sgt", "maj", "messrs", "mme", "mlle",
        "jr", "sr", "vs", "etc", "e.g", "i.e", "no", "vol", "fig", "ch", "pp", "cf", "al", "inc", "ltd", "co", "corp", "ave",
        "mt", "ft", "esq", "gov", "sen", "rep", "pres", "a.m", "p.m", "u.s", "u.k", "jan", "feb", "mar", "apr", "jun", "jul",
        "aug", "sep", "sept", "oct", "nov", "dec",
    )
    /** 后面必定跟人名地名的缩写。 */
    private val titles = setOf("mr", "mrs", "ms", "dr", "st", "prof", "rev", "hon", "capt", "col", "gen", "lt", "sgt", "maj", "messrs", "mme", "mlle", "mt", "gov", "sen", "rep", "pres")

    /** 常见的句首词：缩写后面跟着它们，说明那个点同时也是句号。 */
    private val openers = ("the a an and but or so yet then now he she it they we you i his her its their our my your this that these those there here " +
        "when while where what who why how if as at in on by for from with after before once not no yes").split(' ').toSet()

    private fun opensSentence(s: String, at: Int): Boolean {
        var e = at
        while (e < s.length && (s[e].isLetter() || s[e] == '\'' || s[e] == '’')) e++
        if (e == at || e < s.length && s[e] == '.') return false
        return s.substring(at, e).lowercase() in openers
    }

    private const val CLOSERS = "\"'”’»)]）】」』〉》"

    /** 返回每句的起始下标（总是以 0 开头）。 */
    fun sentenceStarts(s: String, lang: Lang): IntArray {
        val out = ArrayList<Int>()
        out.add(0)
        val n = s.length
        var i = 0
        while (i < n) {
            val c = s[i]
            val hard = c == '。' || c == '！' || c == '？' || c == '\n'
            val soft = c == '.' || c == '!' || c == '?' || c == '…'
            if (!hard && !soft) {
                i++
                continue
            }
            var j = i + 1
            while (j < n && (s[j] in "。！？.!?…" )) j++
            while (j < n && s[j] in CLOSERS) j++
            val endsSentence = when {
                hard -> true
                lang == Lang.ZH -> c != '.' && (c != '…' || j >= n || s[j - 1] in CLOSERS)
                else -> isEnglishBreak(s, i, j)
            }
            if (endsSentence) {
                while (j < n && (s[j] == ' ' || s[j] == '\u00a0' || s[j] == '\u3000' || s[j] == '\n')) j++
                if (j < n && j > out.last()) out.add(j)
            }
            i = maxOf(j, i + 1)
        }
        return out.toIntArray()
    }

    private fun isEnglishBreak(s: String, dot: Int, after: Int): Boolean {
        if (after >= s.length) return true
        if (!s[after].isWhitespace() && s[after] != '—') return false
        var k = after
        while (k < s.length && s[k].isWhitespace()) k++
        if (k >= s.length) return true
        val next = s[k]
        if (next.isLowerCase()) return false
        if (s[dot] == '.') {
            var b = dot
            while (b > 0 && (s[b - 1].isLetter() || s[b - 1] == '.')) b--
            val word = s.substring(b, dot).lowercase()
            // “No.” 只有后面跟数字才是“第几号”
            if (word == "no" && !next.isDigit()) return true
            val doubtful = word in abbreviations || word.length == 1 && word != "i" && next.isUpperCase()
            if (doubtful) return word !in titles && opensSentence(s, k)
        }
        return true
    }

    /** 给定位置所在的句子区间 [start, end)。 */
    fun sentenceAt(s: String, lang: Lang, at: Int): IntRange {
        val starts = sentenceStarts(s, lang)
        var k = starts.size - 1
        while (k > 0 && starts[k] > at) k--
        val end = if (k + 1 < starts.size) starts[k + 1] else s.length
        return starts[k] until end
    }

    private const val CN_DIGITS = "零一二三四五六七八九"

    /** 解析中文数字（到万以内），失败返回 null。 */
    fun parseChineseNumber(s: String): Int? {
        if (s.isEmpty()) return null
        val t = s.replace('〇', '零').replace('两', '二').replace("廿", "二十").replace("卅", "三十")
        if (t.all { it in CN_DIGITS }) return t.map { CN_DIGITS.indexOf(it) }.joinToString("").toIntOrNull()
        var total = 0
        var cur = 0
        for (c in t) {
            val d = CN_DIGITS.indexOf(c)
            when {
                d >= 0 -> cur = d
                c == '十' -> { total += (if (cur == 0) 1 else cur) * 10; cur = 0 }
                c == '百' -> { total += cur * 100; cur = 0 }
                c == '千' -> { total += cur * 1000; cur = 0 }
                else -> return null
            }
        }
        return total + cur
    }

    fun parseRoman(s: String): Int? {
        if (s.isEmpty()) return null
        val v = mapOf('I' to 1, 'V' to 5, 'X' to 10, 'L' to 50, 'C' to 100)
        var sum = 0
        for (i in s.indices) {
            val a = v[s[i].uppercaseChar()] ?: return null
            val b = s.getOrNull(i + 1)?.let { v[it.uppercaseChar()] } ?: 0
            sum += if (a < b) -a else a
        }
        return sum
    }

    private val enUnits = listOf(
        "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve", "thirteen",
        "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen",
    )
    private val enTens = listOf("", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")
    private val enOrdinals = mapOf(
        "first" to 1, "second" to 2, "third" to 3, "fourth" to 4, "fifth" to 5, "sixth" to 6, "seventh" to 7, "eighth" to 8,
        "ninth" to 9, "tenth" to 10, "eleventh" to 11, "twelfth" to 12,
    )

    fun parseEnglishNumber(s: String): Int? {
        val w = s.lowercase()
        enUnits.indexOf(w).takeIf { it >= 0 }?.let { return it }
        enOrdinals[w]?.let { return it }
        val parts = w.split('-', ' ')
        val t = enTens.indexOf(parts[0])
        if (t < 2) return null
        if (parts.size == 1) return t * 10
        val u = enUnits.indexOf(parts[1])
        return if (u in 1..9) t * 10 + u else null
    }

    private val zhChapter = Regex("^\\s*第\\s*([零〇一二两三四五六七八九十百千廿卅]+|\\d+)\\s*([章节節回卷部篇集幕话話讲講])")
    private val zhBare = Regex("^\\s*([零〇一二两三四五六七八九十百]+|\\d{1,3})\\s*[、.．]?\\s*$")
    private val enChapter = Regex("^\\s*(chapter|part|book|section|act|scene|volume|letter|stave)\\s+([ivxlc]+|\\d+|[a-z]+(?:[- ][a-z]+)?)\\b", RegexOption.IGNORE_CASE)
    private val enBare = Regex("^\\s*([IVXLC]+|\\d{1,3})\\s*[.:]?\\s*$")

    /** 标题里的章号，如 "Chapter XII" 与 "第十二章" 都得到 12；没有则为 null。 */
    fun chapterNumber(title: String): Int? {
        zhChapter.find(title)?.let { m -> return m.groupValues[1].let { it.toIntOrNull() ?: parseChineseNumber(it) } }
        zhBare.find(title)?.let { m -> return m.groupValues[1].let { it.toIntOrNull() ?: parseChineseNumber(it) } }
        enChapter.find(title)?.let { m ->
            val w = m.groupValues[2]
            return w.toIntOrNull() ?: parseRoman(w) ?: parseEnglishNumber(w) ?: parseEnglishNumber(w.substringBefore(' ').substringBefore('-'))
        }
        enBare.find(title)?.let { m -> return m.groupValues[1].let { it.toIntOrNull() ?: parseRoman(it) } }
        return null
    }

    private val zhFront = Regex("^(序|序言|序章|自序|前言|引子|引言|楔子|尾声|后记|跋|附录|目录|致谢|译后记|译者序|译序|番外|终章)([ 　:：].{0,30}|[一二三四五六七八九十])?$")
    private val enFront = Regex("^(prologue|epilogue|preface|foreword|introduction|afterword|acknowledg(e)?ments|contents|appendix|conclusion|dedication)\\b.{0,40}$", RegexOption.IGNORE_CASE)

    /** 纯文本里的一行是否像章节标题。 */
    fun looksLikeHeading(line: String): Boolean {
        val s = line.trim()
        if (s.isEmpty() || s.length > 80) return false
        if (zhChapter.containsMatchIn(s)) return s.length <= 40 && s.last() !in "。，；,;"
        if (zhFront.matches(s)) return true
        if (enFront.matches(s)) return true
        val m = enChapter.find(s) ?: return false
        val w = m.groupValues[2]
        val numbered = w.toIntOrNull() != null || (parseRoman(w) != null && w.uppercase() == w) ||
            parseEnglishNumber(w) != null || parseEnglishNumber(w.substringBefore(' ')) != null
        return numbered && s.length <= 70 && s.last() !in ",;"
    }
}
