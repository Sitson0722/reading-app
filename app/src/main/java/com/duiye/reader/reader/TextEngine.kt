package com.duiye.reader.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.util.LruCache
import com.duiye.reader.core.*
import com.duiye.reader.data.EnFont
import com.duiye.reader.data.OpenBook
import com.duiye.reader.data.Settings
import com.duiye.reader.data.ZhFont
import java.io.File
import java.util.Locale
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** 字体按需加载，进程内共用。 */
class Fonts(private val context: Context) {
    private val cache = HashMap<String, Typeface>()

    @Synchronized
    private fun asset(name: String): Typeface = cache.getOrPut(name) { Typeface.createFromAsset(context.assets, "fonts/$name") }

    fun face(lang: Lang, s: Settings, bold: Boolean, italic: Boolean): Typeface = when (lang) {
        Lang.EN -> when (s.enFont) {
            EnFont.LITERATA -> asset(if (bold) "Literata-Bold.ttf" else if (italic) "Literata-Italic.ttf" else "Literata.ttf")
            EnFont.SERIF -> Typeface.create(Typeface.SERIF, (if (bold) Typeface.BOLD else 0) or (if (italic) Typeface.ITALIC else 0))
            EnFont.SANS -> Typeface.create(Typeface.SANS_SERIF, (if (bold) Typeface.BOLD else 0) or (if (italic) Typeface.ITALIC else 0))
        }
        Lang.ZH -> when (s.zhFont) {
            ZhFont.SONG -> asset("NotoSerifSC.otf")
            ZhFont.KAI -> asset("LXGWWenKai.ttf")
            ZhFont.HEI -> Typeface.create(Typeface.SANS_SERIF, if (bold) Typeface.BOLD else 0)
        }
    }
}

/** 某种语言、某个字号下的一套画笔；同时充当排版用的度量器。 */
class PaintSet(private val fonts: Fonts, private val lang: Lang, private val s: Settings, val size: Float, private val heading: Boolean) : Measurer {
    override val em = size
    private val paints = arrayOfNulls<TextPaint>(8)

    fun paint(style: Int): TextPaint = paints[style and 7] ?: make(style and 7).also { paints[style and 7] = it }

    private fun make(style: Int): TextPaint {
        val bold = heading || style and Span.BOLD != 0
        val italic = style and Span.ITALIC != 0
        return TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
            typeface = fonts.face(lang, s, bold, italic)
            textSize = if (style and Span.SUP != 0) size * 0.62f else size
            textLocale = if (lang == Lang.ZH) Locale.SIMPLIFIED_CHINESE else Locale.ENGLISH
            // 没有对应字重、斜体的字体用合成效果；中文斜体改用不倾斜（中文排版没有斜体）
            if (bold && lang == Lang.ZH && s.zhFont != ZhFont.HEI) isFakeBoldText = true
            if (bold && italic && lang == Lang.EN && s.enFont == EnFont.LITERATA) textSkewX = -0.2f
        }
    }

    override fun width(text: String, start: Int, end: Int, style: Int): Float = synchronized(this) { paint(style).measureText(text, start, end) }

    val ascent: Float by lazy { paint(0).fontMetrics.ascent }
    val descent: Float by lazy { paint(0).fontMetrics.descent }
}

/** 一段的完整版面：段前距 + 若干行 + 段后距。 */
class BlockLayout(
    val index: Int,
    val block: Block,
    val para: ParaLayout,
    val paints: PaintSet,
    val lineH: Float,
    val before: Float,
    val after: Float,
    val x: Float,
    /** 图片段的绘制尺寸；文字段为 0 */
    val imgW: Float = 0f,
    val imgH: Float = 0f,
) {
    val isImage get() = imgH > 0f
    val isRule get() = block.t == BlockType.RULE
    val lineCount get() = if (isImage || isRule) 1 else para.lines.size
    val unit get() = if (isImage) imgH else lineH
    val bodyH get() = lineCount * unit
    val height get() = before + bodyH + after
    val baseline = lineH / 2 - (paints.ascent + paints.descent) / 2

    fun textOf(from: Int, to: Int) = if (para.lines.isEmpty()) "" else para.text.substring(para.lines[from].start, para.lines[to - 1].end)
}

/** 页面上的一截段落：行 [from, to)，y 为首行顶端。 */
class PageItem(val l: BlockLayout, val from: Int, val to: Int, val y: Float)

class Page(val chapter: Int, val index: Int, val items: List<PageItem>, val start: Pos, val end: Pos) {
    operator fun contains(p: Pos) = p >= start && p < end
}

class ChapterPages(val chapter: Int, val pages: List<Page>) {
    fun pageOf(p: Pos): Int {
        var k = pages.indexOfLast { it.start <= p }
        if (k < 0) k = 0
        return k
    }
}

/** 点按命中的文字位置。 */
class Hit(val layout: BlockLayout, val line: Int, val char: Int, val onText: Boolean)

/** 版心尺寸与样式；任何一项变化都要重新排版。 */
data class Frame(val width: Int, val height: Int, val density: Float, val fontScale: Float)

/** 一种语言版本的排版与分页。线程安全：后台预排、前台取用。 */
class LangEngine(
    val edition: Edition,
    private val book: OpenBook,
    private val fonts: Fonts,
    private val s: Settings,
    val frame: Frame,
    private val hyphenator: Hyphenator,
    private val scale: Float = 1f,
) {
    private val lang = edition.lang
    private val size = s.fontSp * frame.density * min(frame.fontScale, 1.3f) * scale
    private val body = PaintSet(fonts, lang, s, size, false)
    private val small = PaintSet(fonts, lang, s, size * 0.94f, false)
    private val heads = mapOf(
        BlockType.H1 to PaintSet(fonts, lang, s, size * 1.5f, true),
        BlockType.H2 to PaintSet(fonts, lang, s, size * 1.3f, true),
        BlockType.H3 to PaintSet(fonts, lang, s, size * 1.1f, true),
    )

    /** 西文字面偏小，行距略收一点，两种语言看起来才一样松紧。 */
    val lineH = size * s.lineHeight * (if (lang == Lang.EN) 0.93f else 1f)
    private val gap = lineH * s.paragraphGap

    private val cache = object : LinkedHashMap<Int, BlockLayout>(256, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<Int, BlockLayout>?) = size > 2400
    }
    private val chapters = object : LinkedHashMap<Pair<Int, Pos?>, ChapterPages>(16, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<Pair<Int, Pos?>, ChapterPages>?) = size > 10
    }

    @Synchronized
    fun block(i: Int): BlockLayout = cache.getOrPut(i) { build(i) }

    private fun build(i: Int): BlockLayout {
        val b = edition.blocks[i]
        val w = frame.width.toFloat()
        if (b.t == BlockType.IMAGE) {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            b.img?.let { BitmapFactory.decodeFile(book.image(it).path, o) }
            val iw = max(1, o.outWidth).toFloat()
            val ih = max(1, o.outHeight).toFloat()
            val want = min(w, iw * frame.density)
            var k = want / iw
            if (ih * k > frame.height * 0.92f) k = frame.height * 0.92f / ih
            return BlockLayout(i, b, EMPTY, body, lineH, gap + lineH * 0.3f, gap + lineH * 0.3f, (w - iw * k) / 2, iw * k, max(8f, ih * k))
        }
        if (b.t == BlockType.RULE) return BlockLayout(i, b, EMPTY, body, lineH, gap, gap, 0f)
        val head = heads[b.t]
        if (head != null) {
            val lh = head.size * 1.4f
            val first = edition.chapters.getOrNull(edition.chapterAt(i))?.start == i
            val p = Typesetter.layout(b.s, b.sp, ParaSpec(w, lang, 0f, justify = false), head)
            val prevHead = i > 0 && edition.blocks[i - 1].t.isHeading
            return BlockLayout(i, b, p, head, lh, if (prevHead) lh * 0.15f else if (first) lineH * 1.1f else lineH * 0.9f, lineH * (if (b.t == BlockType.H3) 0.35f else 0.7f), 0f)
        }
        val quote = b.t == BlockType.QUOTE
        val inset = if (quote) size * 1.4f else 0f
        val ps = if (quote) small else body
        val indent = if (s.indent && '\n' !in b.s) (if (lang == Lang.ZH) ps.size * 2 else ps.size * 1.5f) else 0f
        val p = Typesetter.layout(b.s, b.sp, ParaSpec(w - inset, lang, indent, s.justify, hyphenator = hyphenator), ps)
        return BlockLayout(i, b, p, ps, lineH, gap / 2, gap / 2, inset)
    }

    private fun breakIn(ch: Chapter, p: Pos?) = p?.takeIf { it.block in ch.start until ch.end && it > Pos(ch.start, 0) }

    /** 该章是否已经排好。 */
    fun has(c: Int, breakAt: Pos?): Boolean = synchronized(chapters) { (c to breakIn(edition.chapters[c], breakAt)) in chapters }

    /** 某章的分页。breakAt 不为空时，该位置所在的行强制另起一页——切换语言后正好从这一句读起。 */
    fun chapter(c: Int, breakAt: Pos? = null): ChapterPages {
        val ch = edition.chapters[c]
        val br = breakIn(ch, breakAt)
        synchronized(chapters) { chapters[c to br] }?.let { return it }
        val built = paginate(c, ch, br)
        synchronized(chapters) { chapters[c to br] = built }
        return built
    }

    private fun paginate(c: Int, ch: Chapter, br: Pos?): ChapterPages {
        val pageH = frame.height.toFloat()
        val pages = ArrayList<Page>()
        var items = ArrayList<PageItem>()
        var y = 0f
        var start: Pos? = null
        fun close(next: Pos) {
            if (items.isEmpty()) return
            pages.add(Page(c, pages.size, items, start!!, next))
            items = ArrayList()
            y = 0f
            start = null
        }
        fun place(l: BlockLayout, from: Int, to: Int) {
            if (start == null) start = Pos(l.index, if (l.para.lines.isEmpty()) 0 else l.para.lines[from].start)
            items.add(PageItem(l, from, to, y))
            y += (to - from) * l.unit
        }
        for (i in ch.start until ch.end) {
            val l = block(i)
            val breakLine = if (br?.block == i) l.para.lineOf(br.char) else -1
            if (breakLine == 0) close(Pos(i, 0))
            // 页首不留段前距，章首标题例外
            y += if (items.isNotEmpty()) l.before else if (i == ch.start && l.block.t.isHeading) l.before else 0f
            if (l.isImage || l.isRule) {
                if (y + l.bodyH > pageH && items.isNotEmpty()) close(Pos(i, 0))
                place(l, 0, 1)
                y += l.after
                continue
            }
            // 标题不落在页末
            if (l.block.t.isHeading && items.isNotEmpty() && y + l.bodyH + l.after + lineH * 2 > pageH) close(Pos(i, 0))
            var k = 0
            while (k < l.lineCount) {
                if (k == breakLine && k > 0) close(Pos(i, l.para.lines[k].start))
                var fit = floor((pageH - y + 0.5f) / l.unit).toInt()
                if (fit <= 0) {
                    if (items.isEmpty()) fit = 1 else { close(Pos(i, l.para.lines[k].start)); continue }
                }
                var n = min(fit, l.lineCount - k)
                if (breakLine > k) n = min(n, breakLine - k)
                place(l, k, k + n)
                k += n
            }
            y += l.after
        }
        close(Pos(ch.end, 0))
        if (pages.isEmpty()) pages.add(Page(c, 0, emptyList(), Pos(ch.start), Pos(ch.end)))
        return ChapterPages(c, pages)
    }

    private companion object {
        val EMPTY = ParaLayout("", emptyList())
    }
}

/** 插图缓存。 */
class Images(private val book: OpenBook) {
    private val cache = object : LruCache<String, Bitmap>(48 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    fun get(name: String): Bitmap? = cache.get(name)

    fun load(name: String, targetW: Int): Bitmap? {
        cache.get(name)?.let { return it }
        val f: File = book.image(name)
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        if (o.outWidth <= 0) return null
        var k = 1
        while (o.outWidth / (k * 2) >= targetW) k *= 2
        val b = runCatching { BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = k }) }.getOrNull() ?: return null
        cache.put(name, b)
        return b
    }
}

/** 文字上的着色范围：查词选中、切换后的提示、书签等。 */
class Mark(val block: Int, val start: Int, val end: Int, val color: Int)

data class DrawStyle(val ink: Int, val dim: Int, val note: Int, val underline: Int, val looked: Set<String>, val night: Boolean)

object TextDraw {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val imgPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    /** 绘制一截段落，(0, y) 为首行左上角。 */
    fun lines(c: Canvas, l: BlockLayout, from: Int, to: Int, y: Float, st: DrawStyle, marks: List<Mark>, image: (String) -> Bitmap?) {
        if (l.isImage) {
            rect.set(l.x, y, l.x + l.imgW, y + l.imgH)
            val b = l.block.img?.let(image)
            if (b != null) {
                imgPaint.alpha = if (st.night) 200 else 255
                c.drawBitmap(b, null, rect, imgPaint)
            } else {
                fill.color = st.dim and 0x22ffffff
                c.drawRoundRect(rect, 8f, 8f, fill)
            }
            return
        }
        if (l.isRule) {
            fill.color = st.dim
            val cx = l.x + rectWidth(l) / 2
            val r = l.lineH * 0.045f
            for (k in -1..1) c.drawCircle(cx + k * l.lineH * 0.7f, y + l.lineH / 2, r * 1.6f, fill)
            return
        }
        val text = l.para.text
        for (m in marks) if (m.block == l.index) {
            fill.color = m.color
            for (k in from until to) {
                val ln = l.para.lines[k]
                if (ln.end <= m.start || ln.start >= m.end || ln.size == 0) continue
                val a = charX(l, ln, max(m.start, ln.start), false)
                val b = charX(l, ln, min(m.end, ln.end), true)
                val top = y + (k - from) * l.lineH
                val pad = l.paints.size * 0.1f
                rect.set(l.x + a - pad, top + l.baseline + l.paints.ascent * 0.92f, l.x + b + pad, top + l.baseline + l.paints.descent * 0.95f)
                c.drawRoundRect(rect, pad * 2, pad * 2, fill)
            }
        }
        for (k in from until to) {
            val ln = l.para.lines[k]
            val base = y + (k - from) * l.lineH + l.baseline
            for (p in 0 until ln.size) {
                val style = ln.style(p)
                val paint = l.paints.paint(style)
                val sup = style and Span.SUP != 0
                paint.color = if (sup) st.note else st.ink
                c.drawText(text, ln.pieceStart(p), ln.pieceEnd(p), l.x + ln.drawX(p), if (sup) base - l.paints.size * 0.36f else base, paint)
                if (st.looked.isNotEmpty() && !sup) {
                    val w = key(text, ln.pieceStart(p), ln.pieceEnd(p))
                    if (w != null && w in st.looked) {
                        fill.color = st.underline
                        val uy = base + l.paints.descent * 0.55f
                        c.drawRect(l.x + ln.pieceX(p), uy, l.x + ln.pieceX(p) + ln.pieceWidth(p), uy + max(1.5f, l.paints.size * 0.05f), fill)
                    }
                }
            }
            if (ln.hyphenX >= 0f) {
                val paint = l.paints.paint(0)
                paint.color = st.ink
                c.drawText("-", l.x + ln.hyphenX, base, paint)
            }
        }
    }

    private fun rectWidth(l: BlockLayout) = l.lineH * 12

    /** 去掉首尾标点后的小写词；不是英文词则为 null。 */
    fun key(s: String, a: Int, b: Int): String? {
        var x = a
        var y = b
        while (x < y && !s[x].isLetter()) x++
        while (y > x && !s[y - 1].isLetter()) y--
        if (y - x < 2 || s[x] > '\u024f') return null
        return s.substring(x, y).lowercase()
    }

    fun charX(l: BlockLayout, ln: Line, char: Int, end: Boolean): Float {
        for (p in 0 until ln.size) {
            if (char < ln.pieceStart(p) || (char == ln.pieceStart(p) && !end)) return ln.pieceX(p)
            if (char <= ln.pieceEnd(p)) {
                if (char == ln.pieceEnd(p)) { if (end) return ln.pieceX(p) + ln.pieceWidth(p) else continue }
                if (char == ln.pieceStart(p)) return if (p > 0) ln.pieceX(p - 1) + ln.pieceWidth(p - 1) else ln.pieceX(p)
                return ln.pieceX(p) + l.paints.width(l.para.text, ln.pieceStart(p), char, ln.style(p))
            }
        }
        return ln.right
    }

    /** 段内坐标 (x, 距首行顶端 dy) 命中的字符。 */
    fun hit(l: BlockLayout, x: Float, dy: Float, firstLine: Int = 0): Hit? {
        if (l.isImage || l.isRule || l.para.lines.isEmpty()) return null
        val k = (firstLine + floor(dy / l.lineH).toInt()).coerceIn(0, l.lineCount - 1)
        val ln = l.para.lines[k]
        val px = x - l.x
        val p = ln.pieceAt(px, l.paints.size * 0.4f)
        if (p < 0) return Hit(l, k, if (px <= 0 || ln.size == 0) ln.start else max(ln.start, ln.end - 1), false)
        // 块内精确到字符
        var ch = ln.pieceStart(p)
        val rel = px - ln.pieceX(p)
        while (ch + 1 < ln.pieceEnd(p) && l.paints.width(l.para.text, ln.pieceStart(p), ch + 1, ln.style(p)) <= rel) ch++
        return Hit(l, k, ch, true)
    }
}
