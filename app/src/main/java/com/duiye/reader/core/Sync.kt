package com.duiye.reader.core

/**
 * 两个版本之间的位置换算。进度统一以英文字符数为刻度，
 * 因此同一处内容无论用哪种语言读，显示的百分比都一样。
 */
class SyncMap(private val en: Edition?, private val zh: Edition?, private val al: Alignment?) {
    private val sync = al?.sync?.toIntArray() ?: IntArray(0)
    private val n = sync.size / 4
    private val master = en ?: zh!!
    private val cum: IntArray = IntArray(master.blocks.size + 1).also { c ->
        master.blocks.forEachIndexed { i, b -> c[i + 1] = c[i] + b.s.length + 1 }
    }
    val total get() = cum.last()
    val linked get() = n > 0

    private fun side(lang: Lang) = if (lang == Lang.EN) 0 else 2
    private fun at(k: Int, lang: Lang) = Pos(sync[k * 4 + side(lang)], sync[k * 4 + side(lang) + 1])

    /** 最后一个不晚于 pos 的同步点。 */
    private fun floor(lang: Lang, pos: Pos): Int {
        var lo = 0
        var hi = n - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (at(mid, lang) <= pos) lo = mid else hi = mid - 1
        }
        return lo
    }

    /** 换算到另一种语言中对应句子的起点。没有对齐数据时按比例估算。 */
    fun map(from: Lang, pos: Pos): Pos {
        if (n == 0) return proportional(from, pos)
        val k = floor(from, pos)
        return at(k, from.other)
    }

    /** pos 所在句子在另一种语言里的完整范围。 */
    fun sentenceRange(from: Lang, pos: Pos): Pair<Pos, Pos>? {
        if (n == 0) return null
        val k = floor(from, pos)
        val a = at(k, from.other)
        var q = k + 1
        while (q < n && at(q, from.other) <= a) q++
        val ed = (if (from == Lang.EN) zh else en) ?: return null
        val endOfBlock = Pos(a.block, ed.blocks[a.block].s.length)
        val b = if (q < n) at(q, from.other) else endOfBlock
        // 跨段时截在段尾
        return a to (if (b.block > a.block && b.char == 0) Pos(b.block - 1, ed.blocks[b.block - 1].s.length) else b)
    }

    /** pos 是否落在另一版本没有对应内容的段落里。 */
    fun isOrphan(lang: Lang, pos: Pos): Boolean {
        val beads = al?.beads ?: return false
        val b = beads.getOrNull(beadAt(lang, pos.block)) ?: return false
        return !b.isPair
    }

    fun beadAt(lang: Lang, block: Int): Int {
        val beads = al?.beads ?: return 0
        var lo = 0
        var hi = beads.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            val s = if (lang == Lang.EN) beads[mid].e0 else beads[mid].z0
            if (s <= block) lo = mid else hi = mid - 1
        }
        // 起点相同的空组让位给真正包含该段的那组
        while (lo > 0) {
            val b = beads[lo]
            val inside = if (lang == Lang.EN) block in b.e0 until b.e1 else block in b.z0 until b.z1
            if (inside) break
            lo--
        }
        return lo
    }

    private fun proportional(from: Lang, pos: Pos): Pos {
        val a = (if (from == Lang.EN) en else zh) ?: return pos
        val b = (if (from == Lang.EN) zh else en) ?: return pos
        val t = (pos.block.toLong() * b.blocks.size / maxOf(1, a.blocks.size)).toInt().coerceIn(0, maxOf(0, b.blocks.size - 1))
        return Pos(t, 0)
    }

    fun progress(lang: Lang, pos: Pos): Float {
        val p = if (lang == master.lang) pos else map(lang, pos)
        val b = p.block.coerceIn(0, master.blocks.size)
        return ((cum[b] + p.char).toFloat() / maxOf(1, total)).coerceIn(0f, 1f)
    }

    fun atProgress(lang: Lang, f: Float): Pos {
        val target = (f.coerceIn(0f, 1f) * total).toInt()
        var lo = 0
        var hi = master.blocks.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (cum[mid] <= target) lo = mid else hi = mid - 1
        }
        val p = Pos(lo, 0)
        return if (lang == master.lang) p else map(master.lang, p)
    }
}
