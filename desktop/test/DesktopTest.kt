package com.duiye.reader

import android.content.ContentValues
import android.content.Context
import android.graphics.Typeface
import android.text.TextPaint
import org.junit.Assert.*
import org.junit.Test

class DesktopTest {
    private val assets = Context().assets

    private fun paint(font: String) = TextPaint(1).apply { typeface = Typeface.createFromAsset(assets, "fonts/$font"); textSize = 30f }

    @Test
    fun measuringIsFast() {
        val words = assets.open("sample/magi_en.txt").reader().readText().split(Regex("\\s+"))
        val p = paint("Literata.ttf")
        p.measureText("warm", 0, 4)
        val t = System.nanoTime()
        val w = words.sumOf { p.measureText(it, 0, it.length).toDouble() }
        val first = (System.nanoTime() - t) / 1_000_000
        println("    ${words.size} 个词，首次 $first ms，合计 $w")
        assertTrue(first < 600)
        // 与 Skia 自己的整形结果一致（字距、连字都在）
        val f = org.jetbrains.skia.Font(Typeface.createFromAsset(assets, "fonts/Literata.ttf").sk, 30f).apply { isSubpixel = true; hinting = org.jetbrains.skia.FontHinting.NONE }
        for (x in listOf("AVAIL", "Office", "The", "sniffles,")) assertEquals(x, org.jetbrains.skia.TextLine.make(x, f).width, p.measureText(x, 0, x.length), 0.01f)
    }

    @Test
    fun missingGlyphsFallBack() {
        val p = paint("Literata.ttf")
        assertEquals(60f, p.measureText("中文", 0, 2), 6f)
        assertTrue(p.measureText("a中b", 0, 3) > p.measureText("ab", 0, 2) + 20)
        assertEquals(0f, p.measureText("abc", 1, 1), 0f)
    }

    /** 后台排版与界面同时度量文字；各自的结果要和单独度量时一致，也不能把进程弄崩。 */
    @Test fun measuringFromSeveralThreads() {
        fun paint(size: Float) = android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { typeface = android.graphics.Typeface.SERIF; textSize = size }
        val words = List(3000) { "word$it" + "abcdefghij".take(it % 10) }
        fun total(size: Float) = paint(size).let { p -> words.sumOf { w -> p.measureText(w, 0, w.length).toDouble() } }
        val sizes = List(4) { 14f + it }
        val alone = sizes.map(::total)
        repeat(4) {
            val got = DoubleArray(sizes.size)
            sizes.mapIndexed { i, z -> kotlin.concurrent.thread { got[i] = total(z) } }.forEach { it.join() }
            assertEquals(alone, got.toList())
        }
    }
}
