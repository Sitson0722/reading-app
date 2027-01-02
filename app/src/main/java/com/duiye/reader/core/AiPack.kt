package com.duiye.reader.core

/**
 * “AI 精校包”：把存疑的段落编号后导出成一段纯文本，交给任意 AI（Claude、ChatGPT……），
 * AI 只需回一份编号对照，贴回来即可修正对齐。
 */
object AiPack {
    /** 一段待核对的连续区域，用 beads 的下标表示 [from, to)。 */
    class Window(val from: Int, val to: Int)

    /** 圈出可信度低的区域，并向两侧扩到可靠的段落为止。 */
    fun doubtful(al: Alignment, threshold: Int = 60): List<Window> {
        val b = al.beads
        val out = ArrayList<Window>()
        var i = 0
        while (i < b.size) {
            val bad = !b[i].fixed && (b[i].isPair && b[i].conf < threshold || !b[i].isPair && nearPair(b, i))
            if (!bad) { i++; continue }
            val from = maxOf(out.lastOrNull()?.to ?: 0, i - 2)
            var to = i + 1
            var calm = 0
            while (to < b.size && calm < 3) {
                val x = b[to]
                calm = if (x.fixed || x.isPair && x.conf >= threshold) calm + 1 else 0
                to++
            }
            out.add(Window(from, to))
            i = to
        }
        return out
    }

    /** 大段独有内容（序言、译后记）不算可疑，零星的跳过才算。 */
    private fun nearPair(b: List<Bead>, i: Int): Boolean {
        var a = i
        var z = i
        while (a > 0 && !b[a - 1].isPair) a--
        while (z < b.size - 1 && !b[z + 1].isPair) z++
        return z - a < 6
    }

    fun export(en: Edition, zh: Edition, al: Alignment, windows: List<Window>): String = buildString {
        append(PROMPT)
        windows.forEachIndexed { k, w ->
            val first = al.beads[w.from]
            val last = al.beads[w.to - 1]
            append("\n===== 第 ${k + 1} 部分 / 共 ${windows.size} 部分 =====\n【英文】\n")
            for (i in first.e0 until last.e1) line('E', i, en.blocks[i].s, 260, 80)
            append("【中文】\n")
            for (i in first.z0 until last.z1) line('Z', i, zh.blocks[i].s, 120, 40)
        }
        append("\n===== 内容结束，请按上面的要求输出对照表 =====\n")
    }

    /** 分成每份不超过 limit 字的若干包，方便粘贴。 */
    fun batches(en: Edition, zh: Edition, al: Alignment, limit: Int = 24_000): List<String> {
        val out = ArrayList<List<Window>>()
        var cur = ArrayList<Window>()
        var size = 0
        for (w in doubtful(al)) {
            var n = 0
            for (i in al.beads[w.from].e0 until al.beads[w.to - 1].e1) n += minOf(360, en.blocks[i].s.length) + 8
            for (i in al.beads[w.from].z0 until al.beads[w.to - 1].z1) n += minOf(180, zh.blocks[i].s.length) + 8
            if (cur.isNotEmpty() && size + n > limit) { out.add(cur); cur = ArrayList(); size = 0 }
            cur.add(w)
            size += n
        }
        if (cur.isNotEmpty()) out.add(cur)
        return out.map { export(en, zh, al, it) }
    }

    private fun StringBuilder.line(tag: Char, i: Int, s: String, head: Int, tail: Int) {
        if (s.isBlank()) return
        val t = s.replace('\n', ' ')
        append(tag).append(i).append(": ")
        if (t.length <= head + tail + 20) append(t) else append(t, 0, head).append(" …… ").append(t, t.length - tail, t.length)
        append('\n')
    }

    private val PAIR = Regex("E\\s*(\\d+)(?:\\s*[-–—~到至]\\s*E?\\s*(\\d+))?\\s*(?:=|＝|→|->|<->|↔|:|：|\\|)+\\s*Z\\s*(\\d+)(?:\\s*[-–—~到至]\\s*Z?\\s*(\\d+))?", RegexOption.IGNORE_CASE)

    /** 从 AI 的回复里提取对应关系，容忍多余的说明文字。越界或互相矛盾的条目会被丢弃。 */
    fun parse(reply: String, en: Edition, zh: Edition): List<Bead> {
        val all = PAIR.findAll(reply).mapNotNull { m ->
            val (a, b, c, d) = m.destructured
            val e0 = a.toIntOrNull() ?: return@mapNotNull null
            val e1 = (b.toIntOrNull() ?: e0) + 1
            val z0 = c.toIntOrNull() ?: return@mapNotNull null
            val z1 = (d.toIntOrNull() ?: z0) + 1
            if (e0 < 0 || e1 > en.blocks.size || e1 <= e0 || z0 < 0 || z1 > zh.blocks.size || z1 <= z0) null
            else Bead(e0, e1, z0, z1, 100, true)
        }.distinctBy { it.e0 }.sortedBy { it.e0 }.toList()
        val out = ArrayList<Bead>()
        for (x in all) if (out.isEmpty() || x.e0 >= out.last().e1 && x.z0 >= out.last().z1) out.add(x)
        return out
    }

    /** 新的指定关系与已有的合并：被新关系碰到的旧关系作废。 */
    fun merge(old: List<Bead>, new: List<Bead>): List<Bead> {
        val keep = old.filter { it.fixed && it.isPair && new.none { n -> n.e0 < it.e1 && it.e0 < n.e1 || n.z0 < it.z1 && it.z0 < n.z1 } }
        val all = (keep + new).sortedBy { it.e0 }
        val out = ArrayList<Bead>()
        for (x in all) {
            val last = out.lastOrNull()
            if (last == null || x.e0 >= last.e1 && x.z0 >= last.z1) out.add(x)
            else if (x in new && last !in new) out[out.size - 1] = x
        }
        return out
    }

    private val PROMPT = """
你是一名中英双语编辑。下面是同一本书的英文原版和中文译本中的若干片段，段落已经编号（E 开头为英文，Z 开头为中文；很长的段落只保留了开头和结尾）。请判断哪些段落互相对应。

要求：
1. 只按内容判断对应关系。译者可能合并、拆分、增删段落，不要假设编号差值固定。
2. 每行写一组对应关系，格式严格如下：
   E12=Z15          一段对一段
   E12-13=Z15       两段英文合译成一段中文
   E12=Z15-17       一段英文拆成三段中文
3. 顺序必须单调：后面的编号不能比前面的小，同一段不能出现在两行里。
4. 某段在另一种语言里没有对应内容（如译者注、删节），直接跳过，不要写。
5. 只使用下文出现过的编号，不要编造。拿不准的宁可不写。
6. 把所有部分的结果合在一个代码块里输出，除此之外不要任何解释。
""".trimStart()
}
