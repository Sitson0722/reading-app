package com.duiye.reader.core

import kotlin.math.ln
import kotlin.math.sqrt

/** 一份文件里同时有中英两种语言时，拆成两个版本，并直接得到段落对应关系。 */
object Bilingual {
    class Result(val en: Edition, val zh: Edition, val beads: List<Bead>)

    private const val MAGIC = "@@DUIYE"

    /** AI 按《处理要求》整理出来的文本：见 docs/AI处理要求.md。 */
    fun isPrepared(text: String) = text.trimStart('\ufeff', ' ', '\n', '\r').let { it.startsWith(MAGIC) || it.lineSequence().take(8).any { l -> l.trim().startsWith(MAGIC) } }

    fun parsePrepared(text: String): Result {
        val en = ArrayList<Block>()
        val zh = ArrayList<Block>()
        val enCh = ArrayList<TocEntry>()
        val zhCh = ArrayList<TocEntry>()
        val beads = ArrayList<Bead>()
        var titleEn = ""
        var titleZh = ""
        var author = ""
        var e0 = 0
        var z0 = 0
        fun close() {
            if (en.size > e0 || zh.size > z0) beads.add(Bead(e0, en.size, z0, zh.size, 100, true))
            e0 = en.size
            z0 = zh.size
        }
        fun pair(s: String): Pair<String, String> {
            val p = s.split("||", limit = 2).map { it.trim() }
            return if (p.size == 2) p[0] to p[1] else if (Text.langOf(s) == Lang.ZH) "" to s.trim() else s.trim() to ""
        }
        var cur: Lang? = null
        for (raw in text.lineSequence()) {
            val l = raw.trim().trimStart('\ufeff')
            when {
                l.startsWith("```") || l.startsWith(MAGIC) -> Unit
                l.isEmpty() -> { close(); cur = null }
                l.startsWith("@@title", true) -> pair(l.substring(7).trim(' ', ':', '：')).let { titleEn = it.first; titleZh = it.second }
                l.startsWith("@@author", true) -> author = l.substring(8).trim(' ', ':', '：')
                l.startsWith("@@chapter", true) -> {
                    close()
                    val (a, b) = pair(l.substring(9).trim(' ', ':', '：'))
                    if (a.isNotEmpty()) { enCh.add(TocEntry(a, en.size, 0)); en.add(Block(BlockType.H2, a)) }
                    if (b.isNotEmpty()) { zhCh.add(TocEntry(b, zh.size, 0)); zh.add(Block(BlockType.H2, b)) }
                    close()
                }
                else -> {
                    val m = TAG.find(l)
                    val body = if (m != null) l.substring(m.range.last + 1).trim() else l
                    val lang = when (m?.groupValues?.get(1)?.uppercase()) {
                        "E", "EN" -> Lang.EN
                        "Z", "ZH", "C", "CN" -> Lang.ZH
                        else -> cur ?: Text.langOf(l) ?: Lang.EN
                    }
                    cur = lang
                    if (body.isNotEmpty()) (if (lang == Lang.EN) en else zh).add(Block(BlockType.P, body))
                }
            }
        }
        close()
        if (en.isEmpty() && zh.isEmpty()) throw BookFormatException("没有在这份双语文本里找到正文")
        return Result(
            Edition(Lang.EN, titleEn.ifEmpty { titleZh }, author, en, Chapters.build(en, enCh, Lang.EN)),
            Edition(Lang.ZH, titleZh.ifEmpty { titleEn }, author, zh, Chapters.build(zh, zhCh, Lang.ZH)),
            beads,
        )
    }

    private val TAG = Regex("^\\[?(E|EN|Z|ZH|C|CN)]?\\s*[:：]\\s*|^\\[(E|EN|Z|ZH)]\\s*", RegexOption.IGNORE_CASE)

    /** 段落交替出现的中英对照书；不是这种书则返回 null。 */
    fun split(book: ParsedBook): Result? {
        val src = ArrayList<Pair<Block, Lang?>>()
        val back = ArrayList<Int>() // 原段落下标
        book.blocks.forEachIndexed { i, b ->
            val lines = b.s.split('\n')
            val langs = lines.map { Text.langOf(it) }
            if (lines.size > 1 && Lang.EN in langs && Lang.ZH in langs) {
                lines.forEachIndexed { k, s -> if (s.isNotBlank()) { src.add(Block(b.t, s.trim()) to langs[k]); back.add(i) } }
            } else { src.add(b to Text.langOf(b.s)); back.add(i) }
        }
        val seq = src.mapNotNull { it.second }
        if (seq.size < 10) return null
        val en = seq.count { it == Lang.EN }
        val zh = seq.size - en
        if (minOf(en, zh) < seq.size * 0.3) return null
        val turns = (1 until seq.size).count { seq[it] != seq[it - 1] }
        if (turns < seq.size * 0.3) return null

        val lead = seq.first { true }.let { f ->
            // 多数组合里先出现的语言
            val firstEn = (1 until seq.size).count { seq[it - 1] == Lang.EN && seq[it] == Lang.ZH }
            if (firstEn * 2 >= turns) Lang.EN else f
        }
        if (!looksTranslated(src.mapNotNull { (b, l) -> l?.let { b.s to it } }, lead)) return null
        val eb = ArrayList<Block>()
        val zb = ArrayList<Block>()
        val ePos = IntArray(book.blocks.size + 1) { -1 }
        val zPos = IntArray(book.blocks.size + 1) { -1 }
        val beads = ArrayList<Bead>()
        var e0 = 0
        var z0 = 0
        fun close() {
            if (eb.size > e0 || zb.size > z0) beads.add(Bead(e0, eb.size, z0, zb.size, 100, true))
            e0 = eb.size
            z0 = zb.size
        }
        var prev: Lang? = null
        src.forEachIndexed { k, (b, l) ->
            val lang = l ?: prev ?: lead
            if (lang == lead && prev != null && prev != lead) close()
            val list = if (lang == Lang.EN) eb else zb
            val pos = if (lang == Lang.EN) ePos else zPos
            if (pos[back[k]] < 0) pos[back[k]] = list.size
            list.add(b)
            if (b.t == BlockType.IMAGE || b.t == BlockType.RULE) (if (lang == Lang.EN) zb else eb).add(b)
            prev = lang
        }
        close()
        fun fill(p: IntArray, size: Int) {
            p[p.size - 1] = size
            for (i in p.size - 2 downTo 0) if (p[i] < 0) p[i] = p[i + 1]
        }
        fill(ePos, eb.size)
        fill(zPos, zb.size)
        fun toc(pos: IntArray, lang: Lang) = book.toc.filter { it.block < pos.size }.map { t ->
            val parts = t.title.split('\n', '/', '|').map { it.trim() }
            TocEntry(parts.firstOrNull { Text.langOf(it) == lang } ?: t.title, pos[t.block], t.level)
        }
        return Result(
            Edition(Lang.EN, book.title, book.author, eb, Chapters.build(eb, toc(ePos, Lang.EN), Lang.EN), book.notes),
            Edition(Lang.ZH, book.title, book.author, zb, Chapters.build(zb, toc(zPos, Lang.ZH), Lang.ZH), book.notes),
            beads,
        )
    }

    /**
     * 中文技术书里夹着大量英文代码时，段落也会交替出现。真正的对照书有个特点：
     * 一组里英文长，中文也跟着长，而且两者的字数比大致固定。
     */
    private fun looksTranslated(seq: List<Pair<String, Lang>>, lead: Lang): Boolean {
        val x = ArrayList<Double>()
        val y = ArrayList<Double>()
        var lat = 0
        var han = 0
        var prev: Lang? = null
        fun close() {
            if (lat > 0 && han > 0) { x.add(ln(lat.toDouble())); y.add(ln(han.toDouble())) }
            lat = 0
            han = 0
        }
        for ((t, l) in seq) {
            if (l == lead && prev != null && prev != lead) close()
            if (l == Lang.EN) lat += Text.latinCount(t) else han += Text.hanCount(t)
            prev = l
        }
        close()
        if (x.size < 4) return false
        val near = x.indices.count { x[it] - y[it] in 0.2..2.2 }
        if (near < x.size * 0.6) return false
        if (near >= x.size * 0.8) return true
        val mx = x.average()
        val my = y.average()
        var xy = 0.0
        var xx = 0.0
        var yy = 0.0
        for (i in x.indices) { val a = x[i] - mx; val b = y[i] - my; xy += a * b; xx += a * a; yy += b * b }
        return xy / sqrt(xx * yy + 1e-9) > 0.6
    }

    /** 按段落数而不是总字数判断：中文技术书里的代码可能比正文还长。 */
    fun langOf(book: ParsedBook): Lang {
        var han = 0
        var lat = 0
        for (b in book.blocks) when (Text.langOf(b.s)) { Lang.ZH -> han++; Lang.EN -> lat++; null -> Unit }
        return if (han * 3 >= lat) Lang.ZH else Lang.EN
    }

    fun edition(book: ParsedBook, lang: Lang) =
        Edition(lang, book.title, book.author, book.blocks, Chapters.build(book.blocks, book.toc, lang), book.notes)
}
