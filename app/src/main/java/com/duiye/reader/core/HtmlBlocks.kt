package com.duiye.reader.core

import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/** 把一篇 (X)HTML 拍平成段落。EPUB 与 MOBI 共用。 */
class HtmlBlocks(
    /** 由 src 得到已落盘的图片名；返回 null 表示忽略。 */
    private val image: (src: String) -> String?,
    /** 把 href 归一成全书唯一的锚点键；外部链接返回 null。 */
    private val anchorKey: (href: String) -> String?,
    /** 本文件内 id 对应的锚点键。 */
    private val idKey: (id: String) -> String,
) {
    val blocks = ArrayList<Block>()

    /** 锚点键 → 段落下标 */
    val anchors = HashMap<String, Int>()

    /** 以弹窗形式存在、不进入正文的注释 */
    val notes = HashMap<String, String>()

    private val sb = StringBuilder()
    private val spans = ArrayList<Span>()
    private val pendingIds = ArrayList<String>()
    private var blockType = BlockType.P

    fun add(doc: Document) {
        val body = doc.body()
        walkBlock(body, BlockType.P)
        flush()
        // 章末没有内容的锚点归到最后一段
        pendingIds.forEach { anchors[it] = blocks.size }
        pendingIds.clear()
    }

    private fun walkBlock(el: Element, type: BlockType) {
        noteId(el)
        for (child in el.childNodes()) walk(child, type, 0)
    }

    private fun noteId(el: Element) {
        if (el.hasAttr("id")) pendingIds.add(idKey(el.id()))
        if (el.normalName() == "a" && el.hasAttr("name")) pendingIds.add(idKey(el.attr("name")))
    }

    private fun walk(node: Node, type: BlockType, style: Int) {
        when (node) {
            is TextNode -> text(node.wholeText, style, type)
            is Element -> element(node, type, style)
        }
    }

    private fun element(el: Element, type: BlockType, style: Int) {
        val tag = el.normalName().substringAfter(':')
        when (tag) {
            "script", "style", "head", "title", "rt", "rp", "template", "noscript", "audio", "video", "math" -> return
            "br" -> { sb.append('\n'); noteId(el); return }
            "hr" -> { flush(); blocks.add(Block(BlockType.RULE)); return }
            "img", "image" -> { image(el, type); return }
            "svg" -> { noteId(el); el.select("image").forEach { image(it, type) }; return }
        }
        if (tag == "a") {
            link(el, type, style)
            return
        }
        if (tag in INLINE || (tag !in BLOCKS && el.parent()?.normalName() == "p")) {
            var s = style
            when (tag) {
                "i", "em", "cite", "dfn", "var" -> s = s or Span.ITALIC
                "b", "strong" -> s = s or Span.BOLD
                "sup" -> s = s or Span.SUP
            }
            noteId(el)
            for (c in el.childNodes()) walk(c, type, s)
            return
        }
        // 弹出式脚注：不进入正文，只在点标记时显示
        val epubType = el.attr("epub:type")
        if (tag == "aside" && ("footnote" in epubType || "endnote" in epubType || "note" in el.className())) {
            val txt = el.text().trim()
            (listOf(el) + el.select("[id]")).filter { it.hasAttr("id") }.forEach { notes[idKey(it.id())] = txt }
            return
        }
        flush()
        val t = when (tag) {
            "h1" -> BlockType.H1
            "h2" -> BlockType.H2
            "h3", "h4", "h5", "h6" -> BlockType.H3
            "blockquote" -> BlockType.QUOTE
            else -> type
        }
        if (tag == "tr") {
            noteId(el)
            val row = el.children().joinToString("　") { it.text().trim() }.trim()
            text(row, 0, t)
        } else {
            walkBlock(el, t)
        }
        blockType = t
        flush()
    }

    private fun link(el: Element, type: BlockType, style: Int) {
        val href = el.attr("href")
        val label = el.text().trim()
        val isRef = "noteref" in el.attr("epub:type") || "noteref" in el.attr("role")
        val key = if (href.contains('#')) anchorKey(href) else null
        val hasIcon = el.selectFirst("img") != null
        val short = label.length <= 6 && (hasIcon || label.isEmpty() || NOTE_LABEL.matches(label))
        // 位于段首的短链接是注释正文里的“返回”标记，不是引用
        if (key != null && (isRef || short) && (sb.isNotBlank() || isRef)) {
            noteId(el)
            val s = sb.length
            sb.append(if (label.isEmpty()) "注" else label.trim('[', ']', '〔', '〕', '(', ')', '【', '】').ifEmpty { "注" })
            spans.add(Span(s, sb.length, Span.SUP, key))
            return
        }
        noteId(el)
        for (c in el.childNodes()) walk(c, type, style)
    }

    private fun image(el: Element, type: BlockType) {
        val src = el.attr("src").ifEmpty { el.attr("xlink:href").ifEmpty { el.attr("href") } }
        val cls = el.className()
        val alt = el.attr("alt").ifEmpty { el.attr("zy-footnote") }
        if ("footnote" in cls || el.hasAttr("zy-footnote") || ("note" in cls && alt.length > 8)) {
            if (alt.isNotBlank() && sb.isNotBlank()) {
                val key = "alt:" + alt.hashCode().toUInt().toString(36)
                notes[key] = alt.trim()
                val s = sb.length
                sb.append("注")
                spans.add(Span(s, sb.length, Span.SUP, key))
            }
            return
        }
        if (src.isEmpty()) return
        // 夹在句子中间的小图多是生僻字或装饰符
        val inline = sb.isNotBlank() && el.parent()?.normalName() in setOf("p", "span") && (el.parent()?.ownText()?.isNotBlank() == true)
        if (inline) {
            if (alt.length in 1..2) sb.append(alt) else sb.append('〓')
            return
        }
        val name = image(src) ?: return
        flush()
        noteId(el)
        blocks.add(Block(BlockType.IMAGE, img = name))
        bindIds(blocks.size - 1)
    }

    private fun text(raw: String, style: Int, type: BlockType) {
        blockType = type
        val start = sb.length
        for (c0 in raw) {
            val c = when (c0) {
                '\n', '\r', '\t', '\u00a0', '\u2002', '\u2003', '\u2009' -> ' '
                '\u00ad', '\u200b', '\ufeff', '\u200c', '\u200d' -> continue
                else -> c0
            }
            if (c == ' ') {
                val last = if (sb.isEmpty()) ' ' else sb[sb.length - 1]
                if (last == ' ' || last == '\n') continue
            }
            sb.append(c)
        }
        if (style != 0 && sb.length > start) spans.add(Span(start, sb.length, style))
    }

    private fun bindIds(index: Int) {
        pendingIds.forEach { anchors.putIfAbsent(it, index) }
        pendingIds.clear()
    }

    private fun flush() {
        val s = sb.toString()
        val sp = ArrayList(spans)
        sb.setLength(0)
        spans.clear()
        if (s.isBlank()) return
        bindIds(blocks.size)
        val newlines = s.count { it == '\n' }
        // 整章塞在一个标签里、只用 <br> 换行的书，拆回段落；诗歌之类的短块保持原样
        if (newlines >= 2 && s.length > 240 || "\n\n" in s) {
            var at = 0
            for (part in s.split('\n')) {
                emit(part, at, sp)
                at += part.length + 1
            }
        } else {
            emit(s, 0, sp)
        }
    }

    private fun emit(part: String, offset: Int, sp: List<Span>) {
        var a = 0
        var b = part.length
        while (a < b && (part[a].isWhitespace() || part[a] == '\u3000')) a++
        while (b > a && (part[b - 1].isWhitespace() || part[b - 1] == '\u3000')) b--
        if (a >= b) return
        val lo = offset + a
        val hi = offset + b
        val mapped = sp.mapNotNull {
            val s = maxOf(it.s, lo) - lo
            val e = minOf(it.e, hi) - lo
            if (e > s) it.copy(s = s, e = e) else null
        }
        val txt = part.substring(a, b)
        var t = blockType
        if (t == BlockType.P && Text.looksLikeHeading(txt) && txt.length <= 40) t = BlockType.H2
        if (t.isHeading && txt.length > 160) t = BlockType.P
        blocks.add(Block(t, txt, mapped))
    }

    companion object {
        private val INLINE = setOf(
            "span", "i", "em", "b", "strong", "u", "s", "small", "big", "font", "sup", "sub", "cite", "q", "abbr", "code", "tt", "kbd",
            "ruby", "rb", "label", "dfn", "var", "ins", "del", "mark", "time", "bdi", "bdo", "acronym", "wbr", "samp", "strike",
        )
        private val BLOCKS = setOf("p", "div", "section", "article", "li", "ul", "ol", "table", "tr", "blockquote", "h1", "h2", "h3", "h4", "h5", "h6")
        private val NOTE_LABEL = Regex("[\\[【〔(（]?[0-9０-９①-⑳a-zA-Z*†‡§注]{1,4}[\\]】〕)）]?")
    }
}

/** 目录项：标题、对应的段落下标、层级。 */
data class TocEntry(val title: String, val block: Int, val level: Int)

object Chapters {
    /** 整本书没有章节时，唯一一章的占位名。 */
    const val WHOLE_ZH = "正文"
    const val WHOLE_EN = "Text"

    private const val MAX_BLOCKS = 500

    /** 由目录（或标题段落）切出章节，保证首尾相接、覆盖全书，且单章不会过长。 */
    fun build(blocks: List<Block>, toc: List<TocEntry>, lang: Lang): List<Chapter> {
        if (blocks.isEmpty()) return listOf(Chapter("", 0, 0))
        var entries = toc.filter { it.block in blocks.indices && it.title.isNotBlank() }.sortedBy { it.block }
        if (entries.size < 2) {
            val heads = blocks.withIndex().filter { it.value.t.isHeading }
            val top = heads.minOfOrNull { it.value.t.ordinal } ?: 0
            entries = mergeAdjacent(heads, blocks).map { (i, title) -> TocEntry(title, i, blocks[i].t.ordinal - top) }
        }
        // 同一位置的多个目录项（如“第一部”紧跟“第一章”）合并
        val merged = ArrayList<TocEntry>()
        for (e in entries) {
            val last = merged.lastOrNull()
            if (last != null && last.block == e.block) {
                if (last.title != e.title) merged[merged.size - 1] = last.copy(title = last.title + " " + e.title)
            } else merged.add(e)
        }
        val out = ArrayList<Chapter>()
        if (merged.isEmpty() || merged[0].block > 0) {
            val end = merged.firstOrNull()?.block ?: blocks.size
            val title = if (merged.isEmpty()) (if (lang == Lang.ZH) Chapters.WHOLE_ZH else Chapters.WHOLE_EN) else (if (lang == Lang.ZH) "卷首" else "Front matter")
            out.add(Chapter(title, 0, end))
        }
        merged.forEachIndexed { i, e ->
            out.add(Chapter(e.title.trim().take(80), e.block, merged.getOrNull(i + 1)?.block ?: blocks.size, e.level.coerceIn(0, 3)))
        }
        return out.flatMap { c ->
            val n = c.end - c.start
            if (n <= MAX_BLOCKS) listOf(c) else {
                val parts = (n + MAX_BLOCKS - 1) / MAX_BLOCKS
                (0 until parts).map { k ->
                    Chapter(if (k == 0) c.title else "${c.title} (${k + 1})", c.start + n * k / parts, c.start + n * (k + 1) / parts, if (k == 0) c.level else c.level + 1)
                }
            }
        }
    }

    /** 连续的标题段（“第一章”+“章名”）合成一条。 */
    private fun mergeAdjacent(heads: List<IndexedValue<Block>>, blocks: List<Block>): List<Pair<Int, String>> {
        val out = ArrayList<Pair<Int, String>>()
        var prev = -2
        for (h in heads) {
            if (h.index == prev + 1 && out.isNotEmpty() && out.last().second.length + h.value.s.length < 80) {
                out[out.size - 1] = out.last().first to (out.last().second + " " + h.value.s)
            } else out.add(h.index to h.value.s)
            prev = h.index
        }
        return out
    }
}
