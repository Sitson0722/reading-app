package com.duiye.reader.core

import kotlin.math.max
import kotlin.math.min

/** 字宽度量。实现方：Android 端用 TextPaint，测试里用等宽假字体。 */
interface Measurer {
    /** 文本 [start, end) 在给定样式下的宽度（像素）。 */
    fun width(text: String, start: Int, end: Int, style: Int): Float
    val em: Float
}

class ParaSpec(
    val width: Float,
    val lang: Lang,
    val indent: Float,
    val justify: Boolean,
    val center: Boolean = false,
    val hyphenator: Hyphenator? = null,
)

/** 一行：若干“字块”（英文单词或单个汉字），各自带有精确横坐标，绘制与点按命中共用。 */
class Line(
    val start: Int,
    val end: Int,
    private val s: IntArray,
    private val e: IntArray,
    private val x: FloatArray,
    private val w: FloatArray,
    private val dx: FloatArray,
    private val st: ByteArray,
    /** 行尾补一个连字符时为其横坐标，否则为负 */
    val hyphenX: Float,
) {
    val size get() = s.size
    fun pieceStart(i: Int) = s[i]
    fun pieceEnd(i: Int) = e[i]
    fun pieceX(i: Int) = x[i]
    fun pieceWidth(i: Int) = w[i]
    fun drawX(i: Int) = x[i] + dx[i]
    fun style(i: Int) = st[i].toInt()
    val right get() = if (s.isEmpty()) 0f else x[s.size - 1] + w[s.size - 1]

    fun pieceAt(px: Float, slop: Float = 0f): Int {
        if (s.isEmpty()) return -1
        if (px < x[0] - slop || px > right + slop) return -1
        var best = 0
        for (i in s.indices) if (x[i] <= px) best = i
        // 落在词间空隙时归到更近的一侧
        if (best + 1 < s.size && px > x[best] + w[best] && x[best + 1] - px < px - x[best] - w[best]) best++
        return best
    }
}

class ParaLayout(val text: String, val lines: List<Line>) {
    fun lineOf(char: Int): Int {
        var lo = 0
        var hi = lines.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (lines[mid].start <= char) lo = mid else hi = mid - 1
        }
        return max(0, lo)
    }
}

/** Liang 断词。 */
class Hyphenator(patterns: Sequence<String>) {
    private val map = HashMap<String, ByteArray>()
    private var maxLen = 0

    init {
        for (p in patterns) {
            if (p.isBlank()) continue
            val letters = StringBuilder()
            val pts = ArrayList<Byte>()
            pts.add(0)
            for (c in p.trim()) {
                if (c.isDigit()) pts[pts.size - 1] = (c - '0').toByte()
                else { letters.append(c); pts.add(0) }
            }
            map[letters.toString()] = pts.toByteArray()
            maxLen = max(maxLen, letters.length)
        }
    }

    /** 返回允许断开的位置（相对词首的下标）。 */
    fun points(word: String): IntArray {
        val w = ".${word.lowercase()}."
        val v = ByteArray(w.length + 1)
        for (i in w.indices) for (len in 1..min(maxLen, w.length - i)) {
            val p = map[w.substring(i, i + len)] ?: continue
            for (k in p.indices) if (p[k] > v[i + k]) v[i + k] = p[k]
        }
        val out = IntList()
        for (i in 2..word.length - 3) if (v[i + 1].toInt() and 1 == 1) out.add(i)
        return IntArray(out.size) { out[it] }
    }
}

/**
 * 段落排版：贪心断行 + 英文断词 + 中文避头尾与标点挤压 + 两端对齐。
 * 不依赖 Android，结果是纯几何数据。
 */
object Typesetter {
    private const val NO_START = "，。、；：？！”’）》」』】〕〗…—～·,.;:?!)]}%‰℃»›々ーぁぃぅぇぉっゃゅょァィゥェォッャュョ"
    private const val NO_END = "“‘（《「『【〔〖([{«‹"
    private const val CLOSE_HALF = "，。、；：？！”’）》」』】〕〗"
    private const val OPEN_HALF = "“‘（《「『【〔〖"

    private const val K_WORD = 0
    private const val K_SPACE = 1
    private const val K_WIDE = 2
    private const val K_NEWLINE = 3

    private class Atoms(cap: Int) {
        var n = 0
        var s = IntArray(cap)
        var e = IntArray(cap)
        var w = FloatArray(cap)
        var dx = FloatArray(cap)
        var k = ByteArray(cap)
        var st = ByteArray(cap)
        var brk = BooleanArray(cap)
        fun add(a: Int, b: Int, width: Float, kind: Int, style: Int, canBreak: Boolean) {
            if (n == s.size) {
                val c = n * 2
                s = s.copyOf(c); e = e.copyOf(c); w = w.copyOf(c); dx = dx.copyOf(c); k = k.copyOf(c); st = st.copyOf(c); brk = brk.copyOf(c)
            }
            s[n] = a; e[n] = b; w[n] = width; k[n] = kind.toByte(); st[n] = style.toByte(); brk[n] = canBreak
            n++
        }
    }

    fun layout(text: String, spans: List<Span>, spec: ParaSpec, m: Measurer): ParaLayout {
        val a = atomize(text, spans, spec.lang, m)
        val lines = ArrayList<Line>()
        var i = 0
        var first = true
        while (i < a.n) {
            if (a.k[i].toInt() == K_NEWLINE) { // 空行
                lines.add(emptyLine(a.s[i], a.e[i])); i++; first = false; continue
            }
            val left = if (first && !spec.center) spec.indent else 0f
            i = line(text, a, i, left, spec, m, lines)
            first = false
        }
        if (lines.isEmpty()) lines.add(emptyLine(0, text.length))
        return ParaLayout(text, lines)
    }

    private fun emptyLine(s: Int, e: Int) = Line(s, e, IntArray(0), IntArray(0), FloatArray(0), FloatArray(0), FloatArray(0), ByteArray(0), -1f)

    private fun isWideIn(text: String, i: Int, lang: Lang): Boolean {
        val c = text[i]
        if (!Text.isWide(c)) return false
        if (c == '“' || c == '”' || c == '‘' || c == '’' || c == '—' || c == '…' || c == '·') {
            if (lang == Lang.EN) return false
            if (c == '’') { // don’t
                val p = text.getOrNull(i - 1)
                val q = text.getOrNull(i + 1)
                if (p != null && q != null && p < '\u0250' && p.isLetter() && q < '\u0250' && q.isLetter()) return false
            }
        }
        return true
    }

    private fun atomize(text: String, spans: List<Span>, lang: Lang, m: Measurer): Atoms {
        val a = Atoms(text.length / (if (lang == Lang.EN) 3 else 1) + 8)
        val n = text.length
        val styles = if (spans.isEmpty()) null else ByteArray(n).also { arr ->
            for (sp in spans) for (q in max(0, sp.s) until min(n, sp.e)) arr[q] = (arr[q].toInt() or sp.k).toByte()
        }
        fun style(i: Int) = styles?.get(i)?.toInt() ?: 0
        val em = m.em
        val hanWidth = m.width("国", 0, 1, 0)
        var i = 0
        var prevKind = -1
        while (i < n) {
            val c = text[i]
            val st = style(i)
            if (c == '\n') {
                a.add(i, i + 1, 0f, K_NEWLINE, 0, true); prevKind = -1; i++; continue
            }
            if (c == ' ' || c == '\t' || c == '\u00a0') {
                a.add(i, i + 1, m.width(text, i, i + 1, st), K_SPACE, st, false); prevKind = K_SPACE; i++; continue
            }
            if (isWideIn(text, i, lang)) {
                val len = if (c.isHighSurrogate() && i + 1 < n) 2 else 1
                val w = if (st == 0 && Text.isHan(c)) hanWidth else m.width(text, i, i + len, st)
                val prev = text.getOrNull(i - 1)
                val can = prevKind != -1 && c !in NO_START && (prev == null || prev !in NO_END) &&
                    !(c == '—' && prev == '—') && !(c == '…' && prev == '…') && st and Span.SUP == 0
                // 中文与紧邻的西文之间留一点空
                if (prevKind == K_WORD && Text.isHan(c) && a.n > 0 && a.st[a.n - 1].toInt() and Span.SUP == 0) a.w[a.n - 1] += em * 0.14f
                a.add(i, i + len, w, K_WIDE, st, can)
                // 标点挤压：连续的全角标点各占半格
                if (w > em * 0.85f && a.n > 1 && prevKind == K_WIDE) {
                    val cur = a.n - 1
                    val pv = cur - 1
                    val pc = text[a.s[pv]]
                    if (pc in CLOSE_HALF && (c in CLOSE_HALF || c in OPEN_HALF) && a.w[pv] > em * 0.85f) a.w[pv] -= em * 0.5f
                    else if (pc in OPEN_HALF && c in OPEN_HALF) { a.w[cur] -= em * 0.5f; a.dx[cur] = -em * 0.5f }
                }
                prevKind = K_WIDE
                i += len
                continue
            }
            // 西文词：到空白、全角字符或样式变化为止；连字符和破折号之后可断
            var j = i
            while (j < n && !text[j].isWhitespace() && text[j] != '\u00a0' && !isWideIn(text, j, lang) && style(j) == st) {
                j++
                val p = text[j - 1]
                if ((p == '-' || p == '—' || p == '–' || p == '/') && j < n && j - i > 1 && text[j].isLetterOrDigit()) break
            }
            if (j == i) j = i + 1
            val prev = text.getOrNull(i - 1)
            val can = when (prevKind) {
                -1 -> false
                K_SPACE -> true
                K_WIDE -> (prev == null || prev !in NO_END) && c !in NO_START && st and Span.SUP == 0
                else -> prev == '-' || prev == '—' || prev == '–' || prev == '/'
            }
            if (prevKind == K_WIDE && prev != null && Text.isHan(prev) && c.isLetterOrDigit() && st and Span.SUP == 0) a.w[a.n - 1] += em * 0.14f
            a.add(i, j, m.width(text, i, j, st), K_WORD, st, can)
            prevKind = K_WORD
            i = j
        }
        return a
    }

    /** 从第 i 个原子排一行，返回下一行的起始原子。 */
    private fun line(text: String, a: Atoms, from: Int, left: Float, spec: ParaSpec, m: Measurer, out: MutableList<Line>): Int {
        val em = m.em
        var i = from
        while (i < a.n && a.k[i].toInt() == K_SPACE) i++
        if (i >= a.n) return i
        val begin = i
        var width = left
        // 行首的前引号、前括号缩进半格
        var headShift = 0f
        if (spec.lang == Lang.ZH && a.k[i].toInt() == K_WIDE && text[a.s[i]] in OPEN_HALF && a.w[i] > em * 0.85f && left == 0f) {
            headShift = em * 0.5f
            width -= headShift
        }
        var lastBreak = -1
        var widthAtBreak = 0f
        var hyphenAt = -1
        var hyphenW = 0f
        var end = -1          // 行末原子（不含）
        var squeezeTail = 0f
        var hard = false
        while (i < a.n) {
            val kind = a.k[i].toInt()
            if (kind == K_NEWLINE) { end = i; hard = true; break }
            if (i > begin && a.brk[i]) { lastBreak = i; widthAtBreak = width }
            if (kind == K_SPACE) { width += a.w[i]; i++; continue }
            if (width + a.w[i] > spec.width + 0.5f) {
                // 行尾全角标点可只占半格
                if (kind == K_WIDE && text[a.s[i]] in CLOSE_HALF && a.w[i] > em * 0.85f && width + a.w[i] - em * 0.5f <= spec.width + 0.5f &&
                    (i + 1 >= a.n || a.brk[i + 1] || a.k[i + 1].toInt() >= K_SPACE && text[a.s[i + 1]] !in NO_START)
                ) {
                    squeezeTail = em * 0.5f
                    end = i + 1
                    break
                }
                if (kind == K_WORD && spec.hyphenator != null && spec.justify) {
                    val avail = spec.width - width
                    val gaps = (begin until i).count { a.k[it].toInt() == K_SPACE }
                    val slack = spec.width - (if (lastBreak > 0) widthAtBreak else width)
                    val natural = if (lastBreak == i || lastBreak < 0) avail else slack
                    if (a.brk[i] && natural > em * 0.28f * max(1, gaps)) {
                        val (p, pw) = hyphenate(text, a, i, avail, spec.hyphenator, m)
                        if (p > 0) { hyphenAt = p; hyphenW = pw; end = i; break }
                    }
                }
                if (lastBreak > begin) { end = lastBreak; break }
                // 没有可断处：超长词硬拆
                if (i == begin && a.e[i] - a.s[i] > 1) {
                    var cut = a.s[i] + 1
                    while (cut < a.e[i] && width + m.width(text, a.s[i], cut + 1, a.st[i].toInt()) <= spec.width) cut++
                    hyphenAt = -2
                    val rest = a.s[i]
                    val w = m.width(text, rest, cut, a.st[i].toInt())
                    out.add(Line(rest, cut, intArrayOf(rest), intArrayOf(cut), floatArrayOf(left), floatArrayOf(w), floatArrayOf(0f), byteArrayOf(a.st[i]), -1f))
                    a.s[i] = cut
                    a.w[i] = m.width(text, cut, a.e[i], a.st[i].toInt())
                    return i
                }
                end = max(i, begin + 1)
                break
            }
            width += a.w[i]
            i++
        }
        val last = end < 0
        if (last) end = a.n
        // 去掉行尾空格
        var vis = end
        while (vis > begin && a.k[vis - 1].toInt() == K_SPACE) vis--
        val extraPiece = hyphenAt > 0
        val count = (begin until vis).count { a.k[it].toInt() != K_SPACE } + if (extraPiece) 1 else 0

        val ps = IntArray(count)
        val pe = IntArray(count)
        val px = FloatArray(count)
        val pw = FloatArray(count)
        val pd = FloatArray(count)
        val pst = ByteArray(count)
        // 自然宽度
        var nat = left - headShift
        for (q in begin until vis) nat += a.w[q]
        nat -= squeezeTail
        val dash = if (extraPiece) m.width("-", 0, 1, a.st[end].toInt()) else 0f
        if (extraPiece) nat += (if (vis < end) a.w[vis] * (end - vis) else 0f) + hyphenW + dash
        val extra = spec.width - nat
        var spaceGap = 0f
        var wideGap = 0f
        if (spec.justify && !last && !hard && extra > 0.5f) {
            var spaces = 0
            var wides = 0
            for (q in begin until vis - 1) {
                if (a.k[q].toInt() == K_SPACE) spaces++
                else if (a.k[q + 1].toInt() != K_SPACE && (a.k[q].toInt() == K_WIDE || a.k[q + 1].toInt() == K_WIDE)) wides++
            }
            if (extraPiece) spaces += end - vis
            if (spec.lang == Lang.EN) {
                if (spaces > 0 && extra / spaces < em * 1.1f) spaceGap = extra / spaces
            } else if (wides + spaces > 0 && extra < em * 3.5f) {
                wideGap = extra / (wides + spaces)
                spaceGap = wideGap
            }
        }
        var x = if (spec.center) max(0f, (spec.width - nat) / 2) else left
        if (spec.center) headShift = 0f
        var c = 0
        for (q in begin until vis) {
            if (a.k[q].toInt() == K_SPACE) { x += a.w[q] + spaceGap; continue }
            ps[c] = a.s[q]; pe[c] = a.e[q]; pst[c] = a.st[q]
            if (q == begin && headShift > 0f) {
                px[c] = x; pw[c] = a.w[q] - headShift; pd[c] = -headShift
            } else {
                px[c] = x; pw[c] = a.w[q]; pd[c] = a.dx[q]
            }
            x += pw[c]
            if (q + 1 < vis && a.k[q + 1].toInt() != K_SPACE && (a.k[q].toInt() == K_WIDE || a.k[q + 1].toInt() == K_WIDE)) x += wideGap
            c++
        }
        var dashX = -1f
        if (extraPiece) {
            for (q in vis until end) x += a.w[q] + spaceGap
            ps[c] = a.s[end]; pe[c] = hyphenAt; px[c] = x; pw[c] = hyphenW; pst[c] = a.st[end]
            dashX = x + hyphenW
        }
        val lineStart = a.s[begin]
        val lineEnd = if (extraPiece) hyphenAt else if (end < a.n) a.s[end] else text.length
        out.add(Line(lineStart, lineEnd, ps, pe, px, pw, pd, pst, dashX))
        if (extraPiece) {
            a.s[end] = hyphenAt
            a.w[end] = m.width(text, hyphenAt, a.e[end], a.st[end].toInt())
            return end
        }
        return if (hard) end + 1 else end
    }

    /** 返回 (断点下标, 前半宽度)；放不下则断点为 -1。 */
    private fun hyphenate(text: String, a: Atoms, i: Int, avail: Float, h: Hyphenator, m: Measurer): Pair<Int, Float> {
        var s = a.s[i]
        var e = a.e[i]
        while (s < e && !text[s].isLetter()) s++
        while (e > s && !text[e - 1].isLetter()) e--
        if (e - s < 6) return -1 to 0f
        for (q in s until e) if (!text[q].isLetter() || text[q] > '\u024f') return -1 to 0f
        val dash = m.width("-", 0, 1, a.st[i].toInt())
        val pts = h.points(text.substring(s, e))
        for (k in pts.indices.reversed()) {
            val cut = s + pts[k]
            val w = m.width(text, a.s[i], cut, a.st[i].toInt())
            if (w + dash <= avail) return cut to w
        }
        return -1 to 0f
    }
}
