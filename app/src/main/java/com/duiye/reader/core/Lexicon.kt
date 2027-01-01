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

/** 离线英汉词典：整份载入内存（约 5 MB），按字节序二分查找。数据来自 ECDICT。 */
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
        if ('-' in w) addAll(w.split('-').filter { it.length > 3 })
    }

    private companion object {
        const val NL = '\n'.code.toByte()
        const val TAB = '\t'.code.toByte()
    }
}
