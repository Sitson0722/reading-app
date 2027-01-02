package com.duiye.reader.core

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/** 一组互相对应的段落：en [e0, e1) ↔ zh [z0, z1)；一侧为空表示该处另一版本没有对应内容。 */
@Serializable
data class Bead(
    val e0: Int, val e1: Int, val z0: Int, val z1: Int,
    /** 0..100，越低越可疑 */
    val conf: Int = 100,
    /** 由 AI 或人工指定 */
    val fixed: Boolean = false,
) {
    val isPair get() = e1 > e0 && z1 > z0
}

/**
 * 对齐结果。beads 首尾相接地覆盖两边全部段落；sync 是句子级同步点，
 * 每 4 个数一组：en 段落、en 字符、zh 段落、zh 字符，两侧都单调不减。
 */
@Serializable
data class Alignment(val beads: List<Bead>, val sync: List<Int>) {
    val quality: Int
        get() {
            val p = beads.filter { it.isPair }
            return if (p.isEmpty()) 0 else p.sumOf { it.conf } / p.size
        }
}

/**
 * 本地双语对齐：不联网。
 *
 * 1. 英文词查词典得到中文译法，看译法是否出现在中文段落里 —— 每一对 (词, 段) 给出一个对数似然比；
 * 2. 全书范围找“彼此都是最佳匹配”的段落作锚点，取最长单调链，因此序言、译注、缺章、并章都不会带偏后文；
 * 3. 锚点之间用动态规划求最优的 1-1 / 1-n / n-1 / n-m / 跳过 组合，综合词汇、长度比、标点特征；
 * 4. 每组段落内部再用同一方法对齐到句子。
 */
class Aligner(private val lexicon: Lexicon) {

    /** 一个待对齐单元（段落或句子）的特征。 */
    private class Unit(val text: String, val len: Float, val heading: Boolean) {
        val marks = (if ('?' in text || '？' in text) 1 else 0) or
            (if ('!' in text || '！' in text) 2 else 0) or
            (if (text.any { it == '"' || it == '“' || it == '「' || it == '『' }) 4 else 0)
        val number: Int? = if (heading) Text.chapterNumber(text) else null
    }

    /** 英文词 → 若干中文译法，每个译法以首尾两个二元组表示。 */
    private val probeCache = HashMap<String, IntArray>()

    private fun probes(word: String): IntArray = probeCache.getOrPut(word) {
        val e = lexicon.lookup(word) ?: return@getOrPut EMPTY
        val out = LinkedHashSet<Int>()
        for (piece in e.meaning.split(SPLIT)) {
            val p = piece.replace(BRACKETS, "").trim().trimEnd('的', '地', '了', '着')
            val han = p.filter { Text.isHan(it) }
            if (han.length != p.length || han.length !in 2..6) continue
            out.add(gram(han[0], han[1]))
            if (han.length >= 4) out.add(gram(han[han.length - 2], han[han.length - 1]))
            if (out.size >= 24) break
        }
        out.toIntArray()
    }

    /** 某一层（全书段落，或全书句子共用）的统计量。 */
    private inner class Stats(val en: List<Unit>, val zh: List<Unit>) {
        /** 二元组 → 出现在多少个中文单元里 */
        val df = HashMap<Int, Int>()
        val zhGrams: Array<IntSet> = Array(zh.size) { grams(zh[it].text) }
        val enWords: Array<Array<WordInfo>>
        val avgZh = max(1f, zh.sumOf { it.len.toDouble() }.toFloat() / max(1, zh.size))

        init {
            for (g in zhGrams) g.forEach { df[it] = (df[it] ?: 0) + 1 }
            val wordDf = HashMap<String, Int>()
            val toks = en.map { u -> WORD.findAll(u.text).map { it.value }.filter { it.length > 2 }.distinctBy { it.lowercase() }.toList() }
            toks.forEach { t -> t.forEach { wordDf.merge(it.lowercase(), 1, Int::plus) } }
            val infos = HashMap<String, WordInfo?>()
            enWords = Array(en.size) { i ->
                toks[i].mapNotNull { w ->
                    val lw = w.lowercase()
                    if (lw in STOP) null else infos.getOrPut(lw) { info(lw, wordDf[lw]!!) }
                }.sortedBy { it.rate }.take(60).toTypedArray()
            }
        }

        private fun info(w: String, enDf: Int): WordInfo? {
            val p = probes(w).filter { it in df }.toIntArray()
            val latin = latinKey(w)
            val keys = if (latin in df) p + latin else p
            if (keys.isEmpty()) {
                // 词典有译法但全书中文里一个都没出现：没有信息量
                return null
            }
            val rate = min(0.6f, keys.sumOf { df[it]!! }.toFloat() / max(1, zh.size))
            if (rate > 0.5f || enDf > en.size * 0.4f + 2) return null
            return WordInfo(keys, max(rate, 0.5f / max(1, zh.size)))
        }

        /** 命中掩码 */
        fun hits(i: Int, j: Int): Long {
            var m = 0L
            val g = zhGrams[j]
            val ws = enWords[i]
            for (k in ws.indices) {
                for (key in ws[k].keys) if (g.has(key)) {
                    m = m or (1L shl k)
                    break
                }
            }
            return m
        }

        /** 英文单元 i 对一组中文（命中掩码 mask，总长 zlen）的对数似然比。 */
        fun llr(i: Int, mask: Long, zlen: Float): Float {
            val ws = enWords[i]
            val scale = max(0.3f, zlen / avgZh)
            var s = 0f
            for (k in ws.indices) {
                val p = min(0.3f, ws[k].rate * scale)
                s += if (mask ushr k and 1L != 0L) ln(HIT / max(p, 0.002f)) else MISS - ln(1 - p)
            }
            return s * DAMP
        }
    }

    private class WordInfo(val keys: IntArray, val rate: Float)

    private fun enLen(s: String) = max(1, s.length).toFloat()
    private fun zhLen(s: String) = max(1, s.count { !it.isWhitespace() }).toFloat()

    fun align(en: Edition, zh: Edition, fixed: List<Bead> = emptyList(), progress: (Float) -> kotlin.Unit = {}): Alignment {
        // 只对齐有文字的段落，图片、分隔线最后并入相邻段落
        val eIdx = en.blocks.indices.filter { en.blocks[it].s.isNotBlank() }.toIntArray()
        val zIdx = zh.blocks.indices.filter { zh.blocks[it].s.isNotBlank() }.toIntArray()
        if (eIdx.isEmpty() || zIdx.isEmpty()) return Alignment(listOf(Bead(0, en.blocks.size, 0, zh.blocks.size, 0)), emptyList())
        val eu = eIdx.map { Unit(en.blocks[it].s, enLen(en.blocks[it].s), en.blocks[it].t.isHeading) }
        val zu = zIdx.map { Unit(zh.blocks[it].s.let(::simplify), zhLen(zh.blocks[it].s), zh.blocks[it].t.isHeading) }
        progress(0.05f)
        val st = Stats(eu, zu)
        progress(0.25f)

        // 外部指定的对应关系换算到单元下标
        fun unitRange(idx: IntArray, a: Int, b: Int): IntRange? {
            val lo = lowerBound(idx, a)
            val hi = lowerBound(idx, b)
            return if (hi > lo) lo until hi else null
        }
        val pins = fixed.filter { it.isPair }.mapNotNull { f ->
            val e = unitRange(eIdx, f.e0, f.e1) ?: return@mapNotNull null
            val z = unitRange(zIdx, f.z0, f.z1) ?: return@mapNotNull null
            Bead(e.first, e.last + 1, z.first, z.last + 1, 100, true)
        }.sortedBy { it.e0 }.let(::monotone)

        val out = ArrayList<Bead>()
        var e = 0
        var z = 0
        val regions = pins + Bead(eu.size, eu.size, zu.size, zu.size, 100, true)
        regions.forEachIndexed { k, p ->
            solve(st, e, p.e0, z, p.z0, out)
            if (p.isPair) out.add(p)
            e = p.e1
            z = p.z1
            progress(0.25f + 0.55f * (k + 1) / regions.size)
        }
        val ratio = ratioOf(out, st)
        val trust = trust(st, out)
        val scored = out.map { if (it.fixed || !it.isPair) it else it.copy(conf = (confidence(st, it, ratio) * trust).toInt()) }
        val smooth = smoothConfidence(scored)
        progress(0.85f)

        // 换回全书段落下标，并让 beads 首尾相接
        val beads = ArrayList<Bead>(smooth.size)
        for ((k, b) in smooth.withIndex()) {
            val nx = smooth.getOrNull(k + 1)
            val e0 = if (k == 0) 0 else beads.last().e1
            val z0 = if (k == 0) 0 else beads.last().z1
            val e1 = if (nx == null) en.blocks.size else if (b.e1 > b.e0) (if (b.e1 < eIdx.size) eIdx[b.e1] else en.blocks.size) else e0
            val z1 = if (nx == null) zh.blocks.size else if (b.z1 > b.z0) (if (b.z1 < zIdx.size) zIdx[b.z1] else zh.blocks.size) else z0
            beads.add(b.copy(e0 = e0, e1 = max(e0, e1), z0 = z0, z1 = max(z0, z1)))
        }
        val sync = sentences(en, zh, beads, ratio)
        progress(1f)
        return Alignment(beads, sync)
    }

    private fun monotone(list: List<Bead>): List<Bead> {
        val out = ArrayList<Bead>()
        for (b in list) if (out.isEmpty() || (b.e0 >= out.last().e1 && b.z0 >= out.last().z1)) out.add(b)
        return out
    }

    // ---------- 锚点 ----------

    private class Anchor(val e: Int, val z: Int, val score: Float)

    /** 在 [e0,e1)×[z0,z1) 内找锚点并递归求解，小区域直接动态规划。 */
    private fun solve(st: Stats, e0: Int, e1: Int, z0: Int, z1: Int, out: MutableList<Bead>) {
        val n = e1 - e0
        val m = z1 - z0
        if (n == 0 && m == 0) return
        if (n == 0) { for (j in z0 until z1) out.add(Bead(e0, e0, j, j + 1)); return }
        if (m == 0) { for (i in e0 until e1) out.add(Bead(i, i + 1, z0, z0)); return }
        if (n.toLong() * m > 2500) {
            val anchors = anchors(st, e0, e1, z0, z1)
            if (anchors.isNotEmpty()) {
                var e = e0
                var z = z0
                // 锚点只用来切分：锚点所在的段留给 DP 决定是 1-1 还是并段
                for (a in anchors) {
                    if (a.e - e < 1 || a.z - z < 1) continue
                    if ((a.e - e).toLong() * (a.z - z) < 900 && (a.e - e) < 30) continue
                    solve(st, e, a.e, z, a.z, out)
                    e = a.e
                    z = a.z
                }
                if (e > e0 || z > z0) {
                    solve(st, e, e1, z, z1, out)
                    return
                }
            }
        }
        dp(st, e0, e1, z0, z1, ratioGuess(st, e0, e1, z0, z1), out)
    }

    private fun anchors(st: Stats, e0: Int, e1: Int, z0: Int, z1: Int): List<Anchor> {
        val n = e1 - e0
        val m = z1 - z0
        val index = HashMap<Int, IntList>()
        for (j in z0 until z1) st.zhGrams[j].forEach { g -> index.getOrPut(g) { IntList() }.add(j) }
        val acc = FloatArray(m)
        val bestZ = IntArray(n) { -1 }
        val bestS = FloatArray(n)
        val colBest = FloatArray(m)
        val colArg = IntArray(m) { -1 }
        val maxDf = max(3, m / 12)
        val touched = IntList()
        // seen[j] == word 表示当前这个词已经给第 j 段记过分
        val seen = IntArray(m)
        var word = 0
        for (i in e0 until e1) {
            val words = st.enWords[i]
            val heading = st.en[i].heading
            touched.clear()
            for (w in words) {
                // 同一个词的多个译法对同一段只计一次
                word++
                for (k in w.keys) {
                    val post = index[k] ?: continue
                    if (post.size > maxDf) continue
                    val gain = ln(m.toFloat() / post.size).coerceAtLeast(0.1f)
                    for (q in 0 until post.size) {
                        val j = post[q] - z0
                        if (seen[j] == word) continue
                        seen[j] = word
                        if (acc[j] == 0f) touched.add(j)
                        acc[j] += gain
                    }
                }
            }
            if (heading && st.en[i].number != null) {
                for (j in z0 until z1) if (st.zh[j].number == st.en[i].number) {
                    if (acc[j - z0] == 0f) touched.add(j - z0)
                    acc[j - z0] += 6f
                }
            }
            var b1 = 0f
            var b2 = 0f
            var arg = -1
            for (q in 0 until touched.size) {
                val j = touched[q]
                val lr = ln((st.zh[z0 + j].len + 4) / (st.en[i].len * ratioAll(st) + 4))
                val s = acc[j] * (1f - min(0.7f, abs(lr) * 0.35f))
                if (s > b1) { b2 = b1; b1 = s; arg = j } else if (s > b2) b2 = s
                if (s > colBest[j]) { colBest[j] = s; colArg[j] = i - e0 }
                acc[j] = 0f
            }
            if (arg >= 0 && b1 > ANCHOR_MIN && b1 > b2 * 1.35f) {
                bestZ[i - e0] = arg
                bestS[i - e0] = b1 - b2 * 0.5f
            }
        }
        val cand = ArrayList<Anchor>()
        for (i in 0 until n) {
            val j = bestZ[i]
            if (j >= 0 && colArg[j] == i) cand.add(Anchor(e0 + i, z0 + j, bestS[i]))
        }
        if (cand.isEmpty()) return cand
        // 加权最长递增链
        val f = FloatArray(cand.size)
        val prev = IntArray(cand.size) { -1 }
        val bit = HashMap<Int, Int>()
        val tree = arrayOfNulls<Int>(m + 2)
        fun query(pos: Int): Int {
            var p = pos
            var r = -1
            while (p > 0) {
                val v = tree[p]
                if (v != null && (r < 0 || f[v] > f[r])) r = v
                p -= p and -p
            }
            return r
        }
        fun update(pos: Int, v: Int) {
            var p = pos
            while (p < tree.size) {
                val o = tree[p]
                if (o == null || f[v] > f[o]) tree[p] = v
                p += p and -p
            }
        }
        bit.clear()
        for (k in cand.indices) {
            val zpos = cand[k].z - z0 + 1
            val q = query(zpos - 1)
            f[k] = cand[k].score + (if (q >= 0) f[q] else 0f)
            prev[k] = q
            update(zpos, k)
        }
        var k = f.indices.maxByOrNull { f[it] }!!
        val chain = ArrayList<Anchor>()
        while (k >= 0) { chain.add(cand[k]); k = prev[k] }
        chain.reverse()
        return prune(chain)
    }


    /** 去掉与前后邻居走势明显不合的孤立锚点。 */
    private fun prune(chain: List<Anchor>): List<Anchor> {
        if (chain.size < 5) return chain
        return chain.filterIndexed { i, a ->
            val near = (max(0, i - 3)..min(chain.size - 1, i + 3)).filter { it != i }.map { chain[it] }
            val off = near.map { (a.z - it.z) - (a.e - it.e) }.sorted()
            val spread = near.maxOf { abs(a.e - it.e) } * 0.5f + 6
            abs(off[off.size / 2]) <= spread || a.score > 30f
        }
    }

    // ---------- 动态规划 ----------

    private var ratioCache: Pair<Stats, Float>? = null
    private fun ratioAll(st: Stats): Float {
        ratioCache?.takeIf { it.first === st }?.let { return it.second }
        val r = (st.zh.sumOf { it.len.toDouble() } / max(1.0, st.en.sumOf { it.len.toDouble() })).toFloat().coerceIn(0.2f, 0.6f)
        ratioCache = st to r
        return r
    }

    private fun ratioGuess(st: Stats, e0: Int, e1: Int, z0: Int, z1: Int): Float {
        var a = 0f
        var b = 0f
        for (i in e0 until e1) a += st.en[i].len
        for (j in z0 until z1) b += st.zh[j].len
        val local = b / max(1f, a)
        val global = ratioAll(st)
        return if (local in global * 0.6f..global * 1.6f) (local + global) / 2 else global
    }

    private fun lengthCost(el: Float, zl: Float, ratio: Float): Float {
        val x = ln((zl + 3f) / (el * ratio + 3f))
        // 越长的段落长度比越稳定
        val sigma = 0.22f + 0.5f / (1f + el * ratio / 14f)
        return min(14f, x * x / (2 * sigma * sigma))
    }

    private fun markScore(a: Int, b: Int): Float {
        var s = 0f
        for (bit in intArrayOf(1, 2, 4)) {
            val x = a and bit != 0
            val y = b and bit != 0
            s += if (x && y) 0.9f else if (x != y) -0.7f else 0.05f
        }
        return s
    }

    private fun dp(st: Stats, e0: Int, e1: Int, z0: Int, z1: Int, ratio: Float, out: MutableList<Bead>, maxMerge: Int = 5) {
        val n = e1 - e0
        val m = z1 - z0
        // 表格按面积占内存。大块里找不到锚点（多半是选错了书）时，按篇幅比例对半切开，免得撑爆内存
        if (n.toLong() * m > MAX_CELLS && n > 1 && m > 1) {
            val e = e0 + n / 2
            val total = (e0 until e1).sumOf { st.en[it].len.toDouble() }
            val goal = (e0 until e).sumOf { st.en[it].len.toDouble() } / max(1.0, total) * (z0 until z1).sumOf { st.zh[it].len.toDouble() }
            var z = z0
            var sum = 0.0
            while (z < z1 && sum < goal) sum += st.zh[z++].len
            z = z.coerceIn(z0 + 1, z1 - 1)
            dp(st, e0, e, z0, z, ratio, out, maxMerge)
            dp(st, e, e1, z, z1, ratio, out, maxMerge)
            return
        }
        val w = m + 1
        val neg = -1e9f
        // 两层：上一步是配对 / 上一步是跳过（连续跳过更便宜，适合整篇序言）
        val best = Array(2) { FloatArray((n + 1) * w) { neg } }
        val from = Array(2) { ShortArray((n + 1) * w) }
        best[0][0] = 0f
        val masks = LongArray(n * m)
        val known = BooleanArray(n * m)
        fun mask(i: Int, j: Int): Long {
            val k = i * m + j
            if (!known[k]) { known[k] = true; masks[k] = st.hits(e0 + i, z0 + j) }
            return masks[k]
        }
        fun relax(layer: Int, i: Int, j: Int, v: Float, type: Int) {
            val k = i * w + j
            if (v > best[layer][k]) { best[layer][k] = v; from[layer][k] = type.toShort() }
        }
        for (i in 0..n) {
            for (j in 0..m) {
                val k = i * w + j
                val a = best[0][k]
                val b = best[1][k]
                val cur = max(a, b)
                if (cur <= neg / 2) continue
                val src = if (a >= b) 0 else 1
                val open = a - SKIP_OPEN
                val ext = b - SKIP_MORE
                val skip = max(open, ext)
                val sSrc = if (open >= ext) 0 else 1
                if (i < n) relax(1, i + 1, j, skip, TYPE_SKIP_E or (sSrc shl 8))
                if (j < m) relax(1, i, j + 1, skip, TYPE_SKIP_Z or (sSrc shl 8))
                if (i == n || j == m) continue
                for (de in 1..min(maxMerge, n - i)) {
                    val maxDz = if (de == 1) maxMerge else if (de == 2) 2 else 1
                    var el = 0f
                    var em = 0
                    var eh = false
                    for (x in 0 until de) { el += st.en[e0 + i + x].len; em = em or st.en[e0 + i + x].marks; eh = eh or st.en[e0 + i + x].heading }
                    var zl = 0f
                    var zm = 0
                    var zh = false
                    for (dz in 1..min(maxDz, m - j)) {
                        val u = st.zh[z0 + j + dz - 1]
                        zl += u.len
                        zm = zm or u.marks
                        zh = zh or u.heading
                        var s = -MERGE[de + dz - 2] - lengthCost(el, zl, ratio) + markScore(em, zm)
                        for (x in 0 until de) {
                            var mk = 0L
                            for (y in 0 until dz) mk = mk or mask(i + x, j + y)
                            s += st.llr(e0 + i + x, mk, zl)
                        }
                        if (eh != zh) s -= 2.5f
                        else if (eh) {
                            val p = st.en[e0 + i].number
                            val q = st.zh[z0 + j].number
                            if (p != null && q != null) s += if (p == q) 6f else -6f
                            s += 1f
                        }
                        relax(0, i + de, j + dz, cur + s, (de * 8 + dz) or (src shl 8))
                    }
                }
            }
        }
        // 回溯
        var i = n
        var j = m
        var layer = if (best[0][n * w + m] >= best[1][n * w + m]) 0 else 1
        val rev = ArrayList<Bead>()
        while (i > 0 || j > 0) {
            val t = from[layer][i * w + j].toInt()
            val code = t and 0xff
            layer = t shr 8
            when (code) {
                TYPE_SKIP_E -> { rev.add(Bead(e0 + i - 1, e0 + i, z0 + j, z0 + j)); i-- }
                TYPE_SKIP_Z -> { rev.add(Bead(e0 + i, e0 + i, z0 + j - 1, z0 + j)); j-- }
                0 -> { // 带外不可达，整体并成一组兜底
                    rev.add(Bead(e0, e0 + i, z0, z0 + j, 0)); i = 0; j = 0
                }
                else -> {
                    val de = code / 8
                    val dz = code % 8
                    rev.add(Bead(e0 + i - de, e0 + i, z0 + j - dz, z0 + j)); i -= de; j -= dz
                }
            }
        }
        rev.reverse()
        out.addAll(rev)
    }

    // ---------- 可信度 ----------

    private fun ratioOf(beads: List<Bead>, st: Stats): Float {
        var a = 0f
        var b = 0f
        for (x in beads) if (x.isPair) {
            for (i in x.e0 until x.e1) a += st.en[i].len
            for (j in x.z0 until x.z1) b += st.zh[j].len
        }
        return if (a < 50) ratioAll(st) else (b / a).coerceIn(0.15f, 0.8f)
    }

    private fun confidence(st: Stats, b: Bead, ratio: Float): Int {
        var el = 0f
        var zl = 0f
        for (i in b.e0 until b.e1) el += st.en[i].len
        for (j in b.z0 until b.z1) zl += st.zh[j].len
        var s = 1.2f - 0.8f * lengthCost(el, zl, ratio)
        for (i in b.e0 until b.e1) {
            var mk = 0L
            for (j in b.z0 until b.z1) mk = mk or st.hits(i, j)
            s += st.llr(i, mk, zl)
        }
        val p = 1f / (1f + kotlin.math.exp(-(s + 0.6f) * 0.7f))
        return (p * 100).toInt()
    }

    /** 整本书有多少成段的配对能找到互译的词。几乎没有时，篇幅再接近也不能算对上，多半是选错了书。 */
    private fun trust(st: Stats, beads: List<Bead>): Float {
        var total = 0
        var backed = 0
        for (b in beads) {
            if (!b.isPair || b.fixed || (b.e0 until b.e1).sumOf { st.en[it].len.toInt() } < 60) continue
            total++
            if ((b.e0 until b.e1).any { i -> (b.z0 until b.z1).any { j -> st.hits(i, j) != 0L } }) backed++
        }
        return if (total < 5) 1f else min(1f, 0.3f + 1.4f * backed / total)
    }

    /** 短句自身证据少，向前后邻居借可信度：两侧都可靠的短段落也可靠。 */
    private fun smoothConfidence(b: List<Bead>): List<Bead> = b.mapIndexed { i, x ->
        if (!x.isPair || x.fixed) x else {
            var sum = 0f
            var w = 0f
            for (k in max(0, i - 3)..min(b.size - 1, i + 3)) {
                val g = when (abs(k - i)) { 0 -> 1f; 1 -> 0.8f; 2 -> 0.5f; else -> 0.3f }
                sum += g * (if (b[k].isPair) b[k].conf else 25)
                w += g
            }
            x.copy(conf = (sum / w).toInt().coerceIn(1, 99))
        }
    }

    // ---------- 句子级 ----------

    private fun sentences(en: Edition, zh: Edition, beads: List<Bead>, ratio: Float): List<Int> {
        class Ref(val block: Int, val char: Int)

        val eu = ArrayList<Unit>()
        val zu = ArrayList<Unit>()
        val er = ArrayList<Ref>()
        val zr = ArrayList<Ref>()
        val spans = ArrayList<IntArray>()
        fun collect(ed: Edition, a: Int, b: Int, units: MutableList<Unit>, refs: MutableList<Ref>) {
            for (k in a until b) {
                val s = ed.blocks[k].s
                if (s.isBlank()) continue
                val st = Text.sentenceStarts(s, ed.lang)
                for (q in st.indices) {
                    val t = s.substring(st[q], if (q + 1 < st.size) st[q + 1] else s.length)
                    units.add(if (ed.lang == Lang.EN) Unit(t, enLen(t), false) else Unit(simplify(t), zhLen(t), false))
                    refs.add(Ref(k, st[q]))
                }
            }
        }
        for (b in beads) {
            if (!b.isPair) continue
            val e0 = eu.size
            val z0 = zu.size
            collect(en, b.e0, b.e1, eu, er)
            collect(zh, b.z0, b.z1, zu, zr)
            spans.add(intArrayOf(e0, eu.size, z0, zu.size, b.e0, b.z0))
        }
        val st = Stats(eu, zu)
        val sync = ArrayList<Int>()
        fun add(e: Ref, z: Ref) { sync.add(e.block); sync.add(e.char); sync.add(z.block); sync.add(z.char) }
        val tmp = ArrayList<Bead>()
        for (s in spans) {
            val (e0, e1, z0, z1) = s
            if (e1 == e0 || z1 == z0) { add(Ref(s[4], 0), Ref(s[5], 0)); continue }
            if (e1 - e0 == 1 || z1 - z0 == 1) { add(er[e0], zr[z0]); continue }
            tmp.clear()
            dp(st, e0, e1, z0, z1, ratio, tmp, 4)
            add(er[e0], zr[z0])
            for (b in tmp) if (b.isPair && (b.e0 > e0 && b.z0 > z0)) add(er[b.e0], zr[b.z0])
        }
        return sync
    }

    companion object {
        private const val HIT = 0.38f
        private val MISS = ln(1 - HIT)
        private const val DAMP = 0.62f
        /** 一次动态规划最多算多少格，约占 20 MB。 */
        private const val MAX_CELLS = 1_000_000L
        private const val SKIP_OPEN = 4.2f
        private const val SKIP_MORE = 1.6f
        private val MERGE = floatArrayOf(0f, 2.6f, 4.2f, 5.6f, 6.8f, 7.6f, 8f, 9f)
        private const val TYPE_SKIP_E = 1
        private const val TYPE_SKIP_Z = 2
        private const val ANCHOR_MIN = 9f
        private val EMPTY = IntArray(0)
        private val SPLIT = Regex("[,;，；、\\n\\s/]+|[a-z]+\\.")
        private val BRACKETS = Regex("[\\(（\\[【<〈].*?[\\)）\\]】>〉]")
        private val WORD = Regex("[A-Za-z]+(?:['’][a-z]+)?|\\d+")
        private val STOP = setOf(
            "the", "and", "for", "are", "but", "not", "you", "all", "any", "can", "had", "her", "was", "one", "our", "out", "has",
            "him", "his", "how", "its", "may", "now", "she", "that", "this", "with", "from", "they", "them", "then", "than", "have",
            "been", "were", "will", "would", "there", "their", "what", "which", "when", "who", "whom", "into", "upon", "such", "very",
            "some", "more", "most", "your", "yours", "mine", "could", "should", "shall", "did", "does", "done", "doing", "being",
            "over", "only", "also", "just", "about", "after", "before", "because", "where", "why", "here", "these", "those",
        )

        private fun gram(a: Char, b: Char) = (a.code shl 16) or b.code
        private fun latinKey(w: String) = w.hashCode() or Int.MIN_VALUE

        private fun grams(s: String): IntSet {
            val set = IntSet(s.length + 8)
            for (i in 0 until s.length - 1) if (Text.isHan(s[i]) && Text.isHan(s[i + 1])) set.add(gram(s[i], s[i + 1]))
            for (m in WORD.findAll(s)) if (m.value.length > 1) set.add(latinKey(m.value.lowercase()))
            return set
        }

        /** 繁体转简体（只用于匹配，不改动正文）。由平台层注入，JVM 测试里保持原样。 */
        @Volatile
        var simplifier: HanFold? = null
        private fun simplify(s: String) = simplifier?.fold(s) ?: s

        private fun lowerBound(a: IntArray, v: Int): Int {
            var lo = 0
            var hi = a.size
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (a[mid] < v) lo = mid + 1 else hi = mid
            }
            return lo
        }
    }
}

/** 开放寻址的 int 集合，省去装箱。0 不作为键使用。 */
class IntSet(expected: Int) {
    private var tab = IntArray(Integer.highestOneBit(max(8, expected) * 2 - 1) * 2)
    private var size = 0

    private fun slot(k: Int): Int {
        var i = (k * -0x61c88647) ushr 7 and (tab.size - 1)
        while (tab[i] != 0 && tab[i] != k) i = (i + 1) and (tab.size - 1)
        return i
    }

    fun add(k: Int) {
        val i = slot(k)
        if (tab[i] == k) return
        tab[i] = k
        if (++size * 2 > tab.size) {
            val old = tab
            tab = IntArray(old.size * 2)
            for (x in old) if (x != 0) tab[slot(x)] = x
        }
    }

    fun has(k: Int) = tab[slot(k)] == k
    fun forEach(f: (Int) -> kotlin.Unit) { for (x in tab) if (x != 0) f(x) }
}

class IntList {
    private var a = IntArray(8)
    var size = 0
        private set

    fun add(v: Int) {
        if (size == a.size) a = a.copyOf(size * 2)
        a[size++] = v
    }

    operator fun get(i: Int) = a[i]
    fun clear() { size = 0 }
}

/**
 * 逐字折叠汉字，每个字只问一次 [convert]。
 * 系统的繁简转换对长文本很慢，整本书送进去要等很久；一本书用到的不同汉字只有几千个，记下来查表就快了。
 */
class HanFold(private val convert: (String) -> String) {
    private val table = CharArray(0xA000 - 0x3400)

    @Synchronized
    fun fold(s: String): String {
        var out: CharArray? = null
        for (i in s.indices) {
            val c = s[i]
            if (c < '\u3400' || c >= '\uA000') continue
            val k = c - '\u3400'
            if (table[k] == '\u0000') table[k] = convert(c.toString()).singleOrNull() ?: c
            if (table[k] != c) (out ?: s.toCharArray().also { out = it })[i] = table[k]
        }
        return out?.concatToString() ?: s
    }
}
