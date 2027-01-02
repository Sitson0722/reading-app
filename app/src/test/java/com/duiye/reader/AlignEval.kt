package com.duiye.reader

import com.duiye.reader.core.*
import org.junit.Assume
import org.junit.Test
import java.io.File
import java.util.Random

/** 大样本精度评估，仅在设置 DUIYE_EVAL_DIR（含 hb-en.epub / hb-zh.epub）时运行。 */
class AlignEval {
    private val dir = System.getenv("DUIYE_EVAL_DIR")?.let(::File)

    @Test
    fun handbook() {
        Assume.assumeTrue(dir != null)
        val lex = Lexicon(File("../app/src/main/assets/dict.tsv.gz").inputStream())
        val tmp = File(System.getProperty("java.io.tmpdir"), "imgs")
        val a = Epub.parse(File(dir, "hb-en.epub"), tmp)
        val b = Epub.parse(File(dir, "hb-zh.epub"), tmp)
        val ca = Chapters.build(a.blocks, a.toc, Lang.EN)
        val cb = Chapters.build(b.blocks, b.toc, Lang.ZH)
        println("en ${a.blocks.size} zh ${b.blocks.size} chapters ${ca.size} ${cb.size}")
        // 两版同一篇的段落数一致时，第 k 段对第 k 段即为标准答案
        val gold = ArrayList<Pair<Int, Int>>()
        for (k in 0 until minOf(ca.size, cb.size)) {
            val n = ca[k].end - ca[k].start
            if (n == cb[k].end - cb[k].start) for (i in 0 until n) gold.add(ca[k].start + i to cb[k].start + i)
        }
        println("gold ${gold.size}")
        for (seed in 0..3) run(lex, a.blocks, b.blocks, gold, seed)
        // 抹掉中文里的拉丁字母和数字，近似没有专名可依靠的小说译文
        val bare = b.blocks.map { it.copy(s = it.s.replace(Regex("[A-Za-z0-9./_-]+"), "")) }
        println("-- without latin anchors")
        for (seed in 0..3) run(lex, a.blocks, bare, gold.filter { Text.hanCount(bare[it.second].s) >= 2 }, seed)
    }

    /** 随机并段、拆段、删段、插入译注，再看标准答案里的对应关系恢复了多少。 */
    private fun run(lex: Lexicon, a: List<Block>, b: List<Block>, gold: List<Pair<Int, Int>>, seed: Int) {
        val rnd = Random(seed.toLong())
        fun perturb(src: List<Block>, lang: Lang, noise: Double): Pair<List<Block>, IntArray> {
            val out = ArrayList<Block>()
            val map = IntArray(src.size) { -1 }
            var i = 0
            if (noise > 0 && lang == Lang.ZH) repeat(40) { out.add(Block(s = "译者序第${it}段：" + src[rnd.nextInt(src.size)].s.reversed())) }
            while (i < src.size) {
                val r = rnd.nextDouble()
                if (r < noise * 0.5 && i + 1 < src.size && !src[i].t.isHeading && !src[i + 1].t.isHeading) {
                    map[i] = out.size; map[i + 1] = out.size
                    out.add(Block(s = src[i].s + (if (lang == Lang.EN) " " else "") + src[i + 1].s)); i += 2; continue
                }
                if (r < noise * 0.7) { i++; continue }
                if (r < noise * 0.8) out.add(Block(s = "（译注：此处为译者补充说明，原文无此内容。）"))
                map[i] = out.size
                out.add(src[i]); i++
            }
            return out to map
        }
        val noise = seed * 0.1
        val (eb, em) = perturb(a, Lang.EN, noise)
        val (zb, zm) = perturb(b, Lang.ZH, noise)
        val en = Edition(Lang.EN, "", "", eb, listOf(Chapter("", 0, eb.size)))
        val zh = Edition(Lang.ZH, "", "", zb, listOf(Chapter("", 0, zb.size)))
        val t = System.currentTimeMillis()
        val al = Aligner(lex).align(en, zh)
        val ms = System.currentTimeMillis() - t
        val zOf = Array(eb.size) { IntRange.EMPTY }
        val conf = IntArray(eb.size)
        al.beads.forEach { bd -> for (i in bd.e0 until bd.e1) { zOf[i] = bd.z0 until bd.z1; conf[i] = bd.conf } }
        var ok = 0; var tot = 0; var badHigh = 0; var near = 0
        for ((g, h) in gold) {
            if (em[g] < 0 || zm[h] < 0) continue
            tot++
            if (zm[h] in zOf[em[g]]) ok++ else {
                if (conf[em[g]] >= 60) badHigh++
                if (!zOf[em[g]].isEmpty() && kotlin.math.abs(zOf[em[g]].first - zm[h]) <= 2) near++
                if (seed == 0 && tot - ok < 8) if (false) println("MISS ${eb[em[g]].s.take(60)} | want ${zb[zm[h]].s.take(30)} | got ${zOf[em[g]].firstOrNull()?.let { zb[it].s.take(30) }}")
            }
        }
        for (k in 1 until al.beads.size) check(al.beads[k].e0 == al.beads[k - 1].e1 && al.beads[k].z0 == al.beads[k - 1].z1)
        check(al.beads.last().e1 == eb.size && al.beads.last().z1 == zb.size)
        for (k in 4 until al.sync.size step 4) check(Pos(al.sync[k], al.sync[k + 1]) >= Pos(al.sync[k - 4], al.sync[k - 3]) && Pos(al.sync[k + 2], al.sync[k + 3]) >= Pos(al.sync[k - 2], al.sync[k - 1]))
        println("noise $noise: acc ${"%.2f".format(100.0 * ok / tot)}% of $tot, near-miss $near, wrong-but-confident $badHigh, low-conf beads ${al.beads.count { it.isPair && it.conf < 60 }}, quality ${al.quality}, sync ${al.sync.size / 4}, ${ms}ms")
    }
}
