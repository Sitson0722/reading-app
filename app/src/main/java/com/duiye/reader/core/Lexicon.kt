package com.duiye.reader.core

import java.io.InputStream
import java.util.zip.GZIPInputStream

data class DictEntry(val word: String, val phonetic: String, val meaning: String) {
    /** 适合直接展示的义项：有通用释义时，略去“[计]”“[网络]”这类专业或网络释义。 */
    fun senses(limit: Int): List<String> {
        val all = meaning.lines().map { it.trim() }.filter { it.isNotEmpty() }
        return all.filterNot { it.startsWith("[") }.ifEmpty { all }.take(limit)
    }
}

/** 短语的离线释义：整个短语有词条就是 whole；没有就逐个列出其中认得的短语和实词。 */
class PhraseEntry(val whole: DictEntry?, val parts: List<DictEntry>)

/** 离线英汉词典：整份载入内存（约 7 MB），按字节序二分查找。数据来自 ECDICT。 */
class Lexicon(gz: InputStream) {
    private val data: ByteArray = GZIPInputStream(gz, 1 shl 16).use { it.readBytes() }
    private val lines: IntArray

    init {
        var n = 0
        for (b in data) if (b == NL) n++
        lines = IntArray(n)
        var k = 0
        var start = 0
        for (i in data.indices) if (data[i] == NL) {
            lines[k++] = start
            start = i + 1
        }
    }

    private fun raw(word: String): String? {
        val key = word.toByteArray()
        var lo = 0
        var hi = lines.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val c = compare(lines[mid], key)
            if (c == 0) {
                var e = lines[mid]
                while (data[e] != NL) e++
                return String(data, lines[mid], e - lines[mid], Charsets.UTF_8)
            }
            if (c < 0) lo = mid + 1 else hi = mid - 1
        }
        return null
    }

    /** 有没有以它开头的词条。 */
    private fun starts(prefix: String): Boolean {
        val key = prefix.toByteArray()
        var lo = 0
        var hi = lines.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (compare(lines[mid], key) < 0) lo = mid + 1 else hi = mid
        }
        if (lo == lines.size) return false
        val at = lines[lo]
        return key.indices.all { at + it < data.size && data[at + it] == key[it] }
    }

    private fun compare(at: Int, key: ByteArray): Int {
        var i = 0
        while (true) {
            val a = data[at + i]
            val end = a == TAB
            if (i == key.size) return if (end) 0 else 1
            if (end) return -1
            val d = (a.toInt() and 0xff) - (key[i].toInt() and 0xff)
            if (d != 0) return d
            i++
        }
    }

    fun lookup(word: String): DictEntry? {
        val w = word.lowercase().replace('’', '\'').trim('\'', '-', '.')
        if (w.isEmpty()) return null
        return find(w) ?: w.takeIf { it.endsWith("'s") }?.let { find(it.dropLast(2)) }
            ?: guesses(w).firstNotNullOfOrNull { find(it) }
    }

    // ---------- 短语 ----------

    /** 一个词在短语词条里可能的写法：本来的样子、原形、占位的 one's / sb / sth。 */
    private fun forms(w: String): List<String> = buildList {
        add(w)
        raw(w)?.substringAfter('\t')?.takeIf { it.startsWith("=") }?.let { add(it.drop(1)) }
        raw("$w =")?.let { add(it.substringAfter("\t=")) }
        when (w) {
            "my", "your", "his", "her", "its", "our", "their" -> { add("one's"); add("sb's") }
            "myself", "yourself", "himself", "herself", "itself", "ourselves", "yourselves", "themselves" -> add("oneself")
        }
        when (w) {
            "me", "you", "him", "her", "us", "them" -> add("sb")
            "it", "this", "that", "them" -> add("sth")
        }
        if (w.endsWith("'s")) { add("one's"); add("sb's") }
    }.distinct()

    /** 这几个词连起来是不是一个短语词条。 */
    private fun join(ws: List<String>): DictEntry? {
        if (ws.size !in 2..6) return null
        var keys = listOf("")
        for ((i, w) in ws.withIndex()) {
            // 每加一个词就去掉词典里不可能有的开头，组合不会越滚越多
            keys = keys.flatMap { k -> forms(w).map { if (i == 0) it else "$k $it" } }.filter { starts(if (i < ws.size - 1) "$it " else it) }
            if (keys.isEmpty()) return null
        }
        return keys.firstNotNullOfOrNull { find(it) }
    }

    /** 有的词条只写着“burn的过去式”，换成原形的词条才有意思。 */
    private fun base(e: DictEntry): DictEntry = inflected.find(e.meaning)?.let { find(it.groupValues[1].lowercase()) } ?: e

    fun phrase(text: String): PhraseEntry {
        // 短语不会跨过逗号、句号这类标点
        val runs = text.lowercase().replace('’', '\'').split(Regex("[^\\p{L}\\p{Nd}' -]+")).map { r ->
            r.split(' ').map { it.trim('\'', '-') }.filter { it.isNotEmpty() }
        }.filter { it.isNotEmpty() }
        runs.singleOrNull()?.let { r ->
            // 两头多选了 to、the 之类也算
            val t = r.dropWhile { it in edges }.dropLastWhile { it in edges }
            (join(r) ?: join(t))?.let { return PhraseEntry(it, emptyList()) }
        }
        val out = ArrayList<DictEntry>()
        for (r in runs) {
            val used = BooleanArray(r.size)
            val found = arrayOfNulls<DictEntry>(r.size)
            // pick the book up：动词和小词被宾语隔开。小词在这一截的末尾才算，免得把 put the book on the table 认成 put on
            if (r.size > 2 && r.last() in particles) for (i in maxOf(0, r.size - 7)..r.size - 3) {
                if (r[i] in Words.plain) continue
                found[i] = join(listOf(r[i], r.last())) ?: continue
                used[i] = true
                used[r.size - 1] = true
                break
            }
            // 从左往右，每处取最长的短语
            var i = 0
            while (i < r.size) {
                var n = minOf(6, r.size - i)
                while (n > 1) {
                    val ws = r.subList(i, i + n)
                    if ((i until i + n).none { used[it] } && (n > 2 || ws.any { it !in Words.plain })) {
                        val e = join(ws)
                        if (e != null) { found[i] = e; break }
                    }
                    n--
                }
                if (n == 1 && !used[i] && r[i] !in Words.plain && r[i].length > 1) found[i] = lookup(r[i])?.let(::base)
                i += n
            }
            found.filterNotNullTo(out)
        }
        val all = out.distinctBy { it.word }
        if (all.size <= MAX_PARTS) return PhraseEntry(null, all)
        // 整句里的词太多：短语都留下，单词留长的，长词更可能不认识
        val keep = all.sortedByDescending { if (' ' in it.word) 100 else it.word.length }.take(MAX_PARTS).toSet()
        return PhraseEntry(null, all.filter { it in keep })
    }

    private fun find(w: String): DictEntry? {
        var r = raw(w) ?: return null
        var hops = 0
        while (r.substringAfter('\t').startsWith("=")) {
            r = raw(r.substringAfter("\t=")) ?: return null
            if (++hops > 3) return null
        }
        val p = r.split('\t')
        return DictEntry(p[0], p[1], p[2].replace("\\n", "\n"))
    }

    private fun guesses(w: String): List<String> = buildList {
        if (w.endsWith("ies")) add(w.dropLast(3) + "y")
        if (w.endsWith("es")) add(w.dropLast(2))
        if (w.endsWith("s")) add(w.dropLast(1))
        if (w.endsWith("ied")) add(w.dropLast(3) + "y")
        if (w.endsWith("ed")) { add(w.dropLast(2)); add(w.dropLast(1)); if (w.length > 4 && w[w.length - 3] == w[w.length - 4]) add(w.dropLast(3)) }
        if (w.endsWith("ing")) { add(w.dropLast(3)); add(w.dropLast(3) + "e"); if (w.length > 5 && w[w.length - 4] == w[w.length - 5]) add(w.dropLast(4)) }
        if (w.endsWith("ly")) add(w.dropLast(2))
        if ('-' in w && ' ' !in w) addAll(w.split('-').filter { it.length > 3 })
    }

    private companion object {
        const val NL = '\n'.code.toByte()
        const val TAB = '\t'.code.toByte()
        const val MAX_PARTS = 8
        val inflected = Regex("^(?:[a-z]+\\.\\s*)?([A-Za-z]+)\\s*的(?:过去|现在分词|复数|第三人称|比较级|最高级|动名词)")
        val edges = "to a an the".split(' ').toSet()
        val particles = "up down out off on in over away back through around along apart together aside by".split(' ').toSet()
    }
}
