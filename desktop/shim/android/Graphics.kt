@file:Suppress("UNUSED_PARAMETER")

package android.graphics

import android.content.res.AssetManager
import org.jetbrains.skia.Codec
import org.jetbrains.skia.Data
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontEdging
import org.jetbrains.skia.FontHinting
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import org.jetbrains.skia.TextBlob
import org.jetbrains.skia.TextBlobBuilder
import org.jetbrains.skia.Point
import org.jetbrains.skia.shaper.*
import java.io.File
import java.util.Locale
import org.jetbrains.skia.Typeface as SkTypeface

/*
 * 正文排版与绘制用到的一小部分 android.graphics，直接落在 Skia 上。
 * 安卓底层也是 Skia + HarfBuzz，所以两端的字宽、断行和分页结果基本一致。
 */

class Typeface private constructor(val sk: SkTypeface, private val generic: String? = null, private val style: Int = 0) {
    /** 通用无衬线体遇到中文时换成简体黑体，避免落到日文字形。 */
    fun forLocale(l: Locale): SkTypeface = if (generic == "sans-serif" && l.language == "zh") CJK_SANS.firstNotNullOfOrNull { family(it, style) } ?: sk else sk

    companion object {
        const val NORMAL = 0
        const val BOLD = 1
        const val ITALIC = 2
        val CJK_SANS = listOf("Noto Sans CJK SC", "Noto Sans SC", "Source Han Sans SC", "Source Han Sans CN", "WenQuanYi Micro Hei", "WenQuanYi Zen Hei", "Microsoft YaHei")

        private fun generic(name: String) = Typeface(family(name, 0) ?: SkTypeface.makeEmpty(), name)
        val SERIF: Typeface by lazy { generic("serif") }
        val SANS_SERIF: Typeface by lazy { generic("sans-serif") }

        private fun family(name: String, style: Int): SkTypeface? = FontMgr.default.matchFamilyStyle(
            name, when (style) { BOLD or ITALIC -> FontStyle.BOLD_ITALIC; BOLD -> FontStyle.BOLD; ITALIC -> FontStyle.ITALIC; else -> FontStyle.NORMAL },
        )

        /** 系统里是否装有这个字体族。 */
        fun installed(name: String) = FontMgr.default.matchFamily(name).let { it.count() > 0 }

        fun create(t: Typeface, style: Int) = Typeface(family(t.generic!!, style) ?: t.sk, t.generic, style)
        fun createFromAsset(a: AssetManager, path: String) = Typeface(FontMgr.default.makeFromFile(a.file(path).path) ?: error("字体文件损坏：$path"))
    }
}

open class Paint(flags: Int = 0) {
    internal val sk = org.jetbrains.skia.Paint().apply { isAntiAlias = flags and ANTI_ALIAS_FLAG != 0 }
    var color: Int
        get() = sk.color
        set(v) { sk.color = v }
    var alpha: Int
        get() = sk.alpha
        set(v) { sk.alpha = v }

    class FontMetrics(val ascent: Float, val descent: Float)

    companion object {
        const val ANTI_ALIAS_FLAG = 1
        const val FILTER_BITMAP_FLAG = 2
        const val LINEAR_TEXT_FLAG = 64
        const val SUBPIXEL_TEXT_FLAG = 128
    }
}

/** 实际的文字画笔；属性在首次使用前设好。 */
abstract class FontPaint(flags: Int) : Paint(flags) {
    var typeface: Typeface? = null
    var textSize = 12f
    var textLocale: Locale = Locale.ENGLISH
    var isFakeBoldText = false
    var textSkewX = 0f

    private fun font(t: SkTypeface) = Font(t, textSize).apply {
        isSubpixel = true
        hinting = FontHinting.NONE
        edging = FontEdging.ANTI_ALIAS
        isEmboldened = isFakeBoldText
        skewX = textSkewX
    }

    private val font by lazy { font(typeface!!.forLocale(textLocale)) }
    private val others = HashMap<Int, Font>()

    /** 主字体里没有的字，按字符向系统要一个后备字体。 */
    private fun fontFor(cp: Int): Font = if (font.getUTF32Glyph(cp) != 0.toShort()) font else others.getOrPut(cp) {
        val t = FontMgr.default.matchFamilyStyleCharacter(null, FontStyle.NORMAL, arrayOf(textLocale.toLanguageTag()), cp)
        if (t == null) font else others.values.firstOrNull { it.typeface == t } ?: font(t)
    }

    /** 一段整形好的文字。 */
    internal class Shaped(val blob: TextBlob?, val width: Float)

    // 同一个词反复出现，整形结果留着：度量与绘制共用，位置必然一致
    private val done = object : LinkedHashMap<String, Shaped>(256, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Shaped>?) = size > 4000
    }

    @Synchronized
    internal fun shaped(s: String): Shaped = done.getOrPut(s) { shape(s) }

    private fun shape(s: String): Shaped {
        val out = Runs()
        var i = 0
        while (i < s.length) {
            val f = fontFor(s.codePointAt(i))
            var j = i + Character.charCount(s.codePointAt(i))
            while (j < s.length) { val cp = s.codePointAt(j); if (!Character.getType(cp).let { it == Character.NON_SPACING_MARK.toInt() } && fontFor(cp) !== f) break; j += Character.charCount(cp) }
            val run = s.substring(i, j)
            // TextLine.make 每次都要重建系统字体管理器，要 3 毫秒多；自己给出分段就只需几微秒
            val zh = textLocale.language == "zh"
            synchronized(shaper) { shaper.shape(
                run, TrivialFontRunIterator(run, f), TrivialBidiRunIterator(run, 0), TrivialScriptRunIterator(run, if (zh) "Hani" else "Latn"),
                TrivialLanguageRunIterator(run, if (zh) "zh-Hans" else "en"), ShapingOptions.DEFAULT, Float.POSITIVE_INFINITY, out,
            ) }
            i = j
        }
        return Shaped(out.build(), out.x)
    }

    private class Runs : RunHandler {
        private val b = TextBlobBuilder()
        private var any = false
        var x = 0f
        override fun beginLine() = Unit
        override fun runInfo(info: RunInfo?) = Unit
        override fun commitRunInfo() = Unit
        override fun runOffset(info: RunInfo?) = Point(x, 0f)
        override fun commitRun(info: RunInfo?, glyphs: ShortArray?, positions: Array<Point?>?, clusters: IntArray?) {
            if (glyphs!!.isNotEmpty()) { b.appendRunPos(info!!.font, glyphs, Array(glyphs.size) { positions!![it]!! }); any = true }
            x += info!!.advanceX
        }
        override fun commitLine() = Unit
        fun build() = if (any) b.build() else null
    }

    fun measureText(t: String, start: Int, end: Int): Float = if (start >= end) 0f else shaped(t.substring(start, end)).width

    val fontMetrics: FontMetrics get() = font.metrics.let { FontMetrics(it.ascent, it.descent) }
}

// 内部有一块反复使用的缓冲区，两个线程同时进去会让进程崩溃，所以每次使用都要锁住它
private val shaper by lazy { Shaper.makeShapeDontWrapOrReorder() }

class RectF {
    internal var r = Rect(0f, 0f, 0f, 0f)
    fun set(l: Float, t: Float, rr: Float, b: Float) { r = Rect(l, t, rr, b) }
}

class Bitmap(val image: Image) {
    val byteCount get() = image.width * image.height * 4
}

object BitmapFactory {
    class Options {
        var inJustDecodeBounds = false
        var inSampleSize = 1
        var outWidth = -1
        var outHeight = -1
    }

    fun decodeFile(path: String, o: Options): Bitmap? {
        val f = File(path)
        if (!f.exists()) return null
        if (o.inJustDecodeBounds) {
            runCatching {
                Data.makeFromBytes(f.readBytes()).use { d ->
                    Codec.makeFromData(d).use { c ->
                        val turned = c.encodedOrigin.swapsWidthHeight()
                        o.outWidth = if (turned) c.height else c.width
                        o.outHeight = if (turned) c.width else c.height
                    }
                }
            }
            return null
        }
        val full = runCatching { Image.makeFromEncoded(f.readBytes()) }.getOrNull() ?: return null
        val k = o.inSampleSize.coerceAtLeast(1)
        val w = (full.width / k).coerceAtLeast(1)
        val h = (full.height / k).coerceAtLeast(1)
        // 画到内存位图上：既缩小，也把解码提前做掉，翻页时不卡
        return Surface.makeRaster(ImageInfo.makeN32Premul(w, h)).use { s ->
            s.canvas.drawImageRect(full, Rect.makeWH(full.width.toFloat(), full.height.toFloat()), Rect.makeWH(w.toFloat(), h.toFloat()), SamplingMode.MITCHELL, null, true)
            full.close()
            Bitmap(s.makeImageSnapshot())
        }
    }
}

class Canvas(private val c: org.jetbrains.skia.Canvas) {
    fun save() { c.save() }
    fun restore() { c.restore() }
    fun translate(x: Float, y: Float) { c.translate(x, y) }
    fun drawRect(l: Float, t: Float, r: Float, b: Float, p: Paint) { c.drawRect(Rect(l, t, r, b), p.sk) }
    fun drawRoundRect(r: RectF, x: Float, y: Float, p: Paint) { c.drawRRect(org.jetbrains.skia.RRect.makeLTRB(r.r.left, r.r.top, r.r.right, r.r.bottom, x, y), p.sk) }
    fun drawCircle(x: Float, y: Float, r: Float, p: Paint) { c.drawCircle(x, y, r, p.sk) }
    fun drawBitmap(b: Bitmap, src: Any?, r: RectF, p: Paint) {
        c.drawImageRect(b.image, Rect.makeWH(b.image.width.toFloat(), b.image.height.toFloat()), r.r, SamplingMode.MITCHELL, p.sk, true)
    }
    fun drawText(t: String, start: Int, end: Int, x: Float, y: Float, p: FontPaint) {
        if (start < end) p.shaped(t.substring(start, end)).blob?.let { c.drawTextBlob(it, x, y, p.sk) }
    }
    fun drawText(t: String, x: Float, y: Float, p: FontPaint) = drawText(t, 0, t.length, x, y, p)
}
