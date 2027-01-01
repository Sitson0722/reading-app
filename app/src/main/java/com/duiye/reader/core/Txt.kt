package com.duiye.reader.core

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** 纯文本解析：识别编码、合并硬换行、找出章节标题。 */
object Txt {
    fun decode(data: ByteArray): String {
        fun starts(vararg b: Int) = data.size >= b.size && b.indices.all { data[it] == b[it].toByte() }
        if (starts(0xEF, 0xBB, 0xBF)) return String(data, 3, data.size - 3, Charsets.UTF_8)
        if (starts(0xFF, 0xFE)) return String(data, 2, data.size - 2, Charsets.UTF_16LE)
        if (starts(0xFE, 0xFF)) return String(data, 2, data.size - 2, Charsets.UTF_16BE)
        strict(data, Charsets.UTF_8)?.let { return it }
        // 非 UTF-8：在 GB18030 / Big5 / Windows-1252 中挑一个最像样的
        val sample = data.copyOf(minOf(data.size, 60_000))
        val high = sample.count { it < 0 }
        if (high * 20 < sample.size) return String(data, Charset.forName("windows-1252"))
        val best = listOf("GB18030", "Big5").filter { Charset.isSupported(it) }.maxByOrNull { cs ->
            val s = String(sample, Charset.forName(cs))
            var score = 0
            for (c in s) score += when {
                c in COMMON -> 3
                Text.isHan(c) && c <= '\u9fa5' -> 1
                c == '\ufffd' || c in '\ue000'..'\uf8ff' -> -6
                else -> 0
            }
            score
        } ?: "GB18030"
        return String(data, Charset.forName(best))
    }

    private const val COMMON = "的一是不了在人有我他这這个個们們来來到时時大地为為子中你说說生国國年着著就那和要她出也得里裡后後自以会會，。"

    private fun strict(data: ByteArray, cs: Charset): String? = runCatching {
        cs.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(data)).toString()
    }.getOrNull()

    fun parse(data: ByteArray, name: String): ParsedBook {
        var text = decode(data).replace("\r\n", "\n").replace('\r', '\n').replace("\u0000", "")
        text = stripGutenberg(text)
        val paras = paragraphs(text)
        val blocks = paras.map { p -> Block(if (Text.looksLikeHeading(p)) BlockType.H2 else BlockType.P, p) }
        val title = Regex("《(.+?)》").find(name)?.groupValues?.get(1) ?: name
        return ParsedBook(title, "", blocks, emptyList(), emptyMap(), null)
    }

    private fun stripGutenberg(s: String): String {
        val a = Regex("\\*\\*\\* ?START OF (THE|THIS) PROJECT GUTENBERG[^\\n]*\\n").find(s)?.range?.last?.plus(1) ?: 0
        val b = Regex("\\*\\*\\* ?END OF (THE|THIS) PROJECT GUTENBERG").find(s, a)?.range?.first ?: s.length
        return s.substring(a, b)
    }

    private fun paragraphs(text: String): List<String> {
        val lines = text.split('\n').map { it.trim { c -> c.isWhitespace() || c == '\u3000' || c == '\ufeff' } }
        val filled = lines.count { it.isNotEmpty() }
        if (filled == 0) return emptyList()
        // 硬换行文本（如 Gutenberg）：空行分段，段内多行。看“下一行紧接着还是正文”的比例
        var joined = 0
        for (i in 0 until lines.size - 1) if (lines[i].length > 40 && lines[i + 1].isNotEmpty()) joined++
        val hasBlank = lines.size - filled > filled / 20
        val maxLen = lines.maxOf { it.length }
        val typical = lines.filter { it.isNotEmpty() }.map { it.length }.sorted().let { it[it.size * 9 / 10] }
        val wrapped = hasBlank && joined > filled / 4 && typical <= 100 && maxLen < 400
        if (!wrapped) return lines.filter { it.isNotEmpty() }
        val out = ArrayList<String>()
        val cur = StringBuilder()
        fun end() {
            if (cur.isNotEmpty()) out.add(cur.toString())
            cur.setLength(0)
        }
        for (l in lines) {
            if (l.isEmpty()) { end(); continue }
            if (Text.looksLikeHeading(l) && cur.isEmpty()) { out.add(l); continue }
            if (cur.isNotEmpty()) {
                val a = cur.last()
                val b = l.first()
                if (a == '-' && b.isLowerCase() && cur.length > 1 && cur[cur.length - 2].isLetter()) Unit
                else if (!(Text.isWide(a) && Text.isWide(b))) cur.append(' ')
            }
            cur.append(l)
        }
        end()
        // _word_ 是 Gutenberg 的斜体写法
        return out.map { it.replace(Regex("(?<![A-Za-z0-9])_([^_]{1,200})_(?![A-Za-z0-9])"), "$1") }
    }
}
