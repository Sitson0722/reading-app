package com.duiye.reader

import com.duiye.reader.core.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class CoreTest {
    private val assets = File("../app/src/main/assets").takeIf { it.exists() } ?: File("src/main/assets")
    private val lex by lazy { Lexicon(File(assets, "dict.tsv.gz").inputStream()) }
    private val hyph by lazy { Hyphenator(File(assets, "hyph-en.txt").readLines().asSequence()) }
    private fun txt(name: String) = Txt.parse(File(assets, "sample/$name").readBytes(), name)

    private val magi by lazy {
        val en = Bilingual.edition(txt("magi_en.txt"), Lang.EN)
        val zh = Bilingual.edition(txt("magi_zh.txt"), Lang.ZH)
        Triple(en, zh, Aligner(lex).align(en, zh))
    }

    @Test fun bookWithoutChaptersShowsItsTitle() {
        val blocks = List(1200) { Block(BlockType.P, "第${it}段，这里只有正文。") }
        val ed = Edition(Lang.ZH, "无章书", "", blocks, Chapters.build(blocks, emptyList(), Lang.ZH))
        assertEquals("无章书", ed.heading(0))
        assertEquals("无章书 (2)", ed.heading(1))
        assertEquals("Text Mining", Edition(Lang.EN, "B", "", blocks, listOf(Chapter("Text Mining", 0, 1200))).heading(0))
    }

    @Test fun hanFoldAsksOncePerCharacter() {
        val t2s = mapOf("書" to "书", "讀" to "读", "發" to "发")
        var asked = 0
        val f = HanFold { asked++; t2s[it] ?: it }
        assertEquals("读书 reading，读书发", f.fold("讀書 reading，讀書發"))
        assertEquals(3, asked)
        val plain = "已经是简体的书"
        assertSame(plain, f.fold(plain))
        f.fold(plain); assertEquals(10, asked)
    }

    /** 选错了书：两本毫不相干的大部头也要能在手机的内存里对完，并且如实给出很低的可信度。 */
    @Test fun unrelatedBooksFinishWithLowQuality() {
        val r = java.util.Random(7)
        val real = magi.first.blocks.flatMap { it.s.split(' ') }.filter { it.length > 2 }
        val unknown = List(3000) { String(CharArray(4 + r.nextInt(6)) { "qxzvkjw"[r.nextInt(7)] }) }
        val zhChars = magi.second.blocks.joinToString("") { it.s }.filter { Text.isHan(it) }
        val zh = List(5000) { Block(BlockType.P, String(CharArray(12 + r.nextInt(50)) { zhChars[r.nextInt(zhChars.length)] }) + "。") }
        for (words in listOf(real, unknown)) {
            val en = List(6000) { Block(BlockType.P, List(8 + r.nextInt(30)) { words[r.nextInt(words.size)] }.joinToString(" ") + ".") }
            val t = System.nanoTime()
            val al = Aligner(lex).align(Edition(Lang.EN, "A", "", en, Chapters.build(en, emptyList(), Lang.EN)), Edition(Lang.ZH, "B", "", zh, Chapters.build(zh, emptyList(), Lang.ZH)))
            println("不相干的书：quality ${al.quality}, ${(System.nanoTime() - t) / 1_000_000}ms")
            assertTrue(al.quality < 50)
            assertEquals(0, al.beads.first().e0); assertEquals(6000, al.beads.last().e1); assertEquals(5000, al.beads.last().z1)
            al.beads.zipWithNext { x, y -> assertEquals(x.e1, y.e0); assertEquals(x.z1, y.z0) }
        }
    }

    @Test fun sentenceBreakAfterInitial() {
        fun parts(t: String): List<String> { val a = Text.sentenceStarts(t, Lang.EN); return a.indices.map { t.substring(a[it], a.getOrElse(it + 1) { t.length }).trim() } }
        assertEquals(2, parts("They were contracting to a modest and unassuming D. But whenever Mr. James came home he was called Jim.").size)
        assertEquals(1, parts("He read A. A. Milne and J. K. Rowling to Mrs. The-Cat at 5 p.m. sharp.").size)
        assertEquals(3, parts("No. It was 5 p.m. He left.").size)
        assertEquals(1, parts("She lived at No. 4 Privet Drive.").size)
    }

    @Test
    fun alignsSampleStory() {
        val (en, zh, al) = magi
        fun z(enStart: String): String {
            val i = en.blocks.indexOfFirst { it.s.startsWith(enStart) }
            val b = al.beads.first { i in it.e0 until it.e1 }
            return (b.z0 until b.z1).joinToString("|") { zh.blocks[it].s.take(6) }
        }
        al.beads.forEach { b -> if (b.e1 - b.e0 != 1 || b.z1 - b.z0 != 1 || b.conf < 60) println("bead E${b.e0}-${b.e1 - 1} Z${b.z0}-${b.z1 - 1} conf ${b.conf} ${en.blocks.getOrNull(b.e0)?.s?.take(40)}") }
        println("quality ${al.quality}, sync ${al.sync.size / 4}")
        assertEquals("“迪林厄姆”|不过，每当詹", z("The \"Dillingham\""))
        assertTrue(z("And then Della leaped").startsWith("接着，德拉像"))
        assertEquals(z("And then Della leaped"), z("Jim had not yet seen"))
        assertTrue(z("The magi, as you know").contains("而我在这里"))
        assertEquals("褐色的瀑布倾", z("Down rippled"))
        assertEquals("“快把钱给我", z("\"Give it to me"))
        assertTrue(al.quality > 75)
    }

    @Test
    fun sentenceSyncRoundTrip() {
        val (en, zh, al) = magi
        val m = SyncMap(en, zh, al)
        val b = en.blocks.indexOfFirst { it.s.startsWith("Della finished her cry") }
        val c = en.blocks[b].s.indexOf("Twenty dollars a week")
        val t = m.map(Lang.EN, Pos(b, c))
        assertTrue(zh.blocks[t.block].s.substring(t.char).startsWith("一周二十块钱"))
        val back = m.map(Lang.ZH, t)
        assertEquals(Pos(b, c), back)
        val (a, e) = m.sentenceRange(Lang.EN, Pos(b, c))!!
        assertEquals("一周二十块钱，实在不经花。", zh.blocks[a.block].s.substring(a.char, e.char))
        // 两种语言同一处的进度一致
        assertEquals(m.progress(Lang.EN, Pos(b, c)), m.progress(Lang.ZH, t), 0.0001f)
        for (i in 0..20) {
            val p = m.atProgress(Lang.ZH, i / 20f)
            assertTrue(kotlin.math.abs(m.progress(Lang.ZH, p) - i / 20f) < 0.08f)
        }
    }

    @Test
    fun sentences() {
        val s = "Mr. Smith paid \$3.50 to J. K. Rowling. \"Really?\" he asked. \"Yes!\" She left at 5 p.m. on Monday… and never returned."
        val st = Text.sentenceStarts(s, Lang.EN)
        assertEquals(listOf("Mr. Smith paid \$3.50 to J. K. Rowling. ", "\"Really?\" he asked. ", "\"Yes!\" ", "She left at 5 p.m. on Monday… and never returned."),
            st.indices.map { s.substring(st[it], st.getOrElse(it + 1) { s.length }) })
        val z = "“你好吗？”他问。我说：“很好……就是有点累。”然后走了！"
        val zs = Text.sentenceStarts(z, Lang.ZH)
        assertEquals("他问。", z.substring(zs[1], zs[2]))
    }

    @Test
    fun chapterNumbers() {
        assertEquals(12, Text.chapterNumber("Chapter XII. The Trial"))
        assertEquals(12, Text.chapterNumber("第十二章 审判"))
        assertEquals(21, Text.chapterNumber("CHAPTER TWENTY-ONE"))
        assertEquals(105, Text.chapterNumber("第一百零五回"))
        assertNull(Text.chapterNumber("The Trial"))
        assertTrue(Text.looksLikeHeading("第三章 风起"))
        assertFalse(Text.looksLikeHeading("第三章里他说过这件事，后来大家都忘了。"))
        assertFalse(Text.looksLikeHeading("Part of the reason was that he could not go."))
    }

    @Test
    fun txtDecoding() {
        val s = "第一章 开始\n　　今天天气很好，我们一起去公园里玩。\n　　他说这是真的。\n"
        assertEquals(3, Txt.parse(s.toByteArray(charset("GB18030")), "x").blocks.size)
        assertEquals("今天天气很好，我们一起去公园里玩。", Txt.parse(s.toByteArray(charset("GB18030")), "x").blocks[1].s)
        val t = "第一章 開始\n　　今天天氣很好，我們一起去公園裡玩。\n　　他說這是真的，大家都來了。\n"
        assertEquals("今天天氣很好，我們一起去公園裡玩。", Txt.parse(t.toByteArray(charset("Big5")), "x").blocks[1].s)
        val g = "*** START OF THE PROJECT GUTENBERG EBOOK X ***\n\nCHAPTER I.\n\nIt was the best of times, it was the worst of times, it was the\nage of wisdom, it was the age of foolishness, it was the epoch of\nbelief, it was the epoch of incredulity.\n\nIt was the season of Light, it was the season of Darkness, it was the\nspring of hope, it was the winter of despair.\n\n*** END OF THE PROJECT GUTENBERG EBOOK X ***\nlicense"
        val p = Txt.parse(g.toByteArray(), "x").blocks
        assertEquals(3, p.size)
        assertEquals(BlockType.H2, p[0].t)
        assertTrue(p[1].s.endsWith("incredulity."))
    }

    @Test
    fun aiPackRoundTrip() {
        val (en, zh, al) = magi
        val w = listOf(AiPack.Window(0, minOf(8, al.beads.size)))
        val pack = AiPack.export(en, zh, al, w)
        assertTrue("E0: One dollar" in pack && "Z0: 一块八毛七" in pack)
        val beads = AiPack.parse("好的：\n```\nE0=Z0\nE4=Z4-5\nE5 = Z6\nE3=Z9\nE999=Z1\n```", en, zh)
        assertEquals(listOf(Bead(0, 1, 0, 1, 100, true), Bead(3, 4, 9, 10, 100, true)), beads)
        val good = AiPack.parse("E0=Z0\nE4=Z4-5\nE5→Z6", en, zh)
        assertEquals(3, good.size)
        val re = Aligner(lex).align(en, zh, good)
        assertTrue(re.beads.any { it.fixed && it.e0 == 4 && it.z1 == 6 })
        assertEquals(1, AiPack.merge(good, listOf(Bead(0, 6, 0, 7, 100, true))).size)
    }

    @Test
    fun preparedBilingualText() {
        val r = Bilingual.parsePrepared("```\n@@DUIYE 1\n@@title The Story || 故事\n@@author Me\n\n@@chapter Chapter One || 第一章\n\nE: Hello there.\nZ: 你好。\n\nE: First.\nE: Second.\nZ: 第一第二。\n\nZ: 译注\n```")
        assertEquals("故事", r.zh.title)
        assertEquals(4, r.en.blocks.size)
        assertEquals(4, r.zh.blocks.size)
        assertEquals(listOf(Bead(0, 1, 0, 1, 100, true), Bead(1, 2, 1, 2, 100, true), Bead(2, 4, 2, 3, 100, true), Bead(4, 4, 3, 4, 100, true)), r.beads)
        val al = Aligner(lex).align(r.en, r.zh, r.beads)
        assertEquals(r.en.blocks.size, al.beads.last().e1)
    }

    @Test
    fun interleavedBook() {
        val (en, zh, _) = magi
        val mix = (0 until 12).flatMap { listOf(en.blocks[it], zh.blocks[it]) }
        val r = Bilingual.split(ParsedBook("x", "", mix, emptyList(), emptyMap(), null))!!
        assertEquals(12, r.en.blocks.size)
        assertEquals(12, r.beads.size)
        assertNull(Bilingual.split(ParsedBook("x", "", en.blocks, emptyList(), emptyMap(), null)))
    }

    /** 等宽假字体：汉字 1em，西文 0.5em。 */
    private object Mono : Measurer {
        override val em = 20f
        override fun width(text: String, start: Int, end: Int, style: Int): Float {
            var w = 0f
            for (i in start until end) w += if (Text.isWide(text[i])) 20f else 10f
            return w
        }
    }

    @Test
    fun typesetting() {
        val (en, zh, _) = magi
        for (ed in listOf(en, zh)) for (width in listOf(200f, 333f, 640f)) for (b in ed.blocks) {
            val p = Typesetter.layout(b.s, emptyList(), ParaSpec(width, ed.lang, 40f, true, hyphenator = hyph), Mono)
            assertEquals(0, p.lines.first().start)
            assertEquals(b.s.length, p.lines.last().end)
            p.lines.zipWithNext().forEach { (x, y) -> assertEquals(x.end, y.start) }
            // 正文一个字都不能丢
            val shown = p.lines.joinToString("") { l -> (0 until l.size).joinToString("") { b.s.substring(l.pieceStart(it), l.pieceEnd(it)) } }
            assertEquals(b.s.filterNot { it.isWhitespace() }, shown)
            for (l in p.lines) {
                assertTrue("overflow ${l.right} > $width: ${b.s.substring(l.start, l.end)}", l.right <= width + 11f)
                if (ed.lang == Lang.ZH && l.size > 0 && l !== p.lines.first()) assertFalse(b.s[l.pieceStart(0)] in "，。、；：？！”’）")
                for (i in 1 until l.size) assertTrue(l.pieceX(i) >= l.pieceX(i - 1) + l.pieceWidth(i - 1) - 0.6f)
            }
        }
    }

    @Test
    fun hyphenation() {
        assertEquals("hy-phen-ation", "hyphenation".let { w -> val p = hyph.points(w); buildString { w.forEachIndexed { i, c -> if (i in p) append('-'); append(c) } } })
    }

    @Test
    fun dictionary() {
        assertEquals("go", lex.lookup("went")!!.word)
        assertTrue(lex.lookup("Parsimony")!!.meaning.contains("吝啬") || lex.lookup("Parsimony")!!.meaning.contains("节俭"))
        assertEquals("instigate", lex.lookup("instigates")!!.word)
        assertNull(lex.lookup("qwertyzz"))
    }
}
