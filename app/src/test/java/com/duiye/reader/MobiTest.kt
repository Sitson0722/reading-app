package com.duiye.reader

import com.duiye.reader.core.Bilingual
import com.duiye.reader.core.Epub
import com.duiye.reader.core.Lang
import com.duiye.reader.core.Mobi
import com.duiye.reader.core.ParsedBook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** 同一本书的 EPUB 与 MOBI/AZW3 应解析出同样的正文。需要样书：DUIYE_EVAL_DIR 指向含 hb-*.{epub,mobi,azw3} 的目录。 */
class MobiTest {
    private val dir = System.getenv("DUIYE_EVAL_DIR")?.let { File(it) }

    private fun compare(mobi: String, epub: String) {
        assumeTrue(dir != null)
        val tmp = File.createTempFile("img", "").apply { delete() }
        val t = System.nanoTime()
        val m = Mobi.parse(File(dir, mobi), File(tmp, "m"))
        val ms = (System.nanoTime() - t) / 1_000_000
        val e = Epub.parse(File(dir, epub), File(tmp, "e"))
        fun text(b: ParsedBook) = b.blocks.filter { it.s.isNotBlank() }.map { it.s.replace(Regex("\\s+"), "") }
        val a = text(m)
        val b = text(e)
        val common = a.toSet().intersect(b.toSet()).size.toFloat() / b.toSet().size
        println("$mobi: ${ms}ms title=${m.title} blocks=${a.size}/${b.size} same=$common toc=${m.toc.size}/${e.toc.size} img=${m.blocks.count { it.img != null }}/${e.blocks.count { it.img != null }}")
        println((b.toSet() - a.toSet()).take(12))
        // 每个目录项都应和 EPUB 落在同一处
        fun here(b: ParsedBook, k: Int) = (k..k + 7).joinToString("") { b.blocks.getOrNull(it)?.s.orEmpty().filter(Char::isLetterOrDigit) }.take(80)
        fun name(s: String) = s.filter(Char::isLetterOrDigit)
        val want = e.toc.groupBy({ name(it.title) }) { here(e, it.block) }
        val hit = m.toc.count { here(m, it.block) in want[name(it.title)].orEmpty() }
        println("目录命中 $hit/${m.toc.size}")
        assertTrue(hit > m.toc.size * 0.9)
        assertTrue("目录只有 ${m.toc.size} 项", m.toc.size > 20)
        assertTrue(common > 0.93f)
        tmp.deleteRecursively()
    }

    /** 夹着大量英文代码的中文书，不能当成中英对照书拆开。 */
    @Test fun codeHeavyBookIsNotBilingual() {
        assumeTrue(dir != null)
        val tmp = File.createTempFile("img", "").apply { delete() }
        val zh = Epub.parse(File(dir, "hb-zh.epub"), tmp)
        assertNull(Bilingual.split(zh))
        assertEquals(Lang.ZH, Bilingual.langOf(zh))
        assertEquals(Lang.EN, Bilingual.langOf(Epub.parse(File(dir, "hb-en.epub"), tmp)))
        tmp.deleteRecursively()
    }

    @Test fun mobi6() = compare("hb-en.mobi", "hb-en.epub")
    @Test fun kf8() = compare("hb-zh.azw3", "hb-zh.epub")
}
