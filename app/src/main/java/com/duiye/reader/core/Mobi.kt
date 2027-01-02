package com.duiye.reader.core

import org.jsoup.Jsoup
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.Charset

/** MOBI / AZW3（无 DRM）解析：PalmDOC、HUFF/CDIC 两种压缩，MOBI6 与 KF8 两种正文。 */
object Mobi {
    fun parse(file: File, imgDir: File): ParsedBook = Session(file.readBytes(), imgDir).run()

    private class Session(val d: ByteArray, val imgDir: File) {
        fun u8(o: Int) = d[o].toInt() and 0xff
        fun u16(o: Int) = (u8(o) shl 8) or u8(o + 1)
        fun u32(o: Int) = (u16(o) shl 16) or u16(o + 2)

        val records = IntArray(u16(76)) { u32(78 + it * 8) }
        fun rec(i: Int): ByteArray = if (i !in records.indices) ByteArray(0) else d.copyOfRange(records[i], if (i + 1 < records.size) records[i + 1] else d.size)

        fun run(): ParsedBook {
            val r0 = records[0]
            val comp = u16(r0)
            if (u16(r0 + 12) != 0) throw BookFormatException("这份 Kindle 文件有 DRM 加密，无法读取")
            val textRecords = u16(r0 + 8)
            val headerLen = u32(r0 + 20)
            val utf8 = u32(r0 + 28) == 65001
            val charset = if (utf8) Charsets.UTF_8 else Charset.forName("windows-1252")
            val version = u32(r0 + 36)
            val firstImage = u32(r0 + 108)
            val extra = if (headerLen >= 228 && version >= 5) u16(r0 + 242) else 0
            val title = String(d, r0 + u32(r0 + 84), u32(r0 + 88), charset)
            var author = ""
            var coverOffset = -1
            if (u32(r0 + 128) and 0x40 != 0) {
                var p = r0 + 16 + headerLen
                if (String(d, p, 4, Charsets.ISO_8859_1) == "EXTH") {
                    val n = u32(p + 8)
                    p += 12
                    repeat(n) {
                        val type = u32(p)
                        val len = u32(p + 4)
                        when (type) {
                            100 -> if (author.isEmpty()) author = String(d, p + 8, len - 8, charset)
                            201 -> coverOffset = u32(p + 8)
                        }
                        p += len
                    }
                }
            }

            val huff = if (comp == 17480) Huff(rec(u32(r0 + 112)), (1 until u32(r0 + 116)).map { rec(u32(r0 + 112) + it) }) else null
            val out = ByteArrayOutputStream(u32(r0 + 4) + 1024)
            for (i in 1..textRecords) {
                val t = trim(rec(i), extra)
                out.write(
                    when (comp) {
                        1 -> t
                        2 -> palm(t)
                        17480 -> huff!!.unpack(t)
                        else -> throw BookFormatException("不认识的 Kindle 压缩格式")
                    }
                )
            }
            var raw = out.toByteArray()
            if (version >= 8) {
                // KF8 的第 0 个 flow 才是正文，其余是样式表
                val fdst = rec(u32(r0 + 192))
                if (fdst.size > 20 && String(fdst, 0, 4, Charsets.ISO_8859_1) == "FDST") {
                    val end = ((fdst[16].toInt() and 0xff) shl 24) or ((fdst[17].toInt() and 0xff) shl 16) or ((fdst[18].toInt() and 0xff) shl 8) or (fdst[19].toInt() and 0xff)
                    if (end in 1 until raw.size) raw = raw.copyOf(end)
                }
            }
            // 目录存在二进制索引里，以正文字节偏移定位：在对应位置插入标记，解析后再换算成段落
            val toc = runCatching { contents(r0, headerLen, version, charset) }.getOrDefault(emptyList())
            if (toc.isNotEmpty()) raw = mark(raw, toc)

            val html = String(raw, charset).replace(Regex("<mbp:pagebreak[^>]*>|<\\?xml[^>]*\\?>|</?(html|body)(\\s[^>]*)?>", RegexOption.IGNORE_CASE), " ")
                .replace(Regex("<head[\\s>].*?</head>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
                .replace(Regex("<img([^>]*?)recindex=\"?0*(\\d+)\"?", RegexOption.IGNORE_CASE), "<img$1src=\"rec:$2\"")

            val saved = HashMap<Int, String?>()
            fun image(index: Int): String? = saved.getOrPut(index) {
                val data = rec(firstImage + index)
                val ext = when {
                    data.size > 3 && data[0] == 0xFF.toByte() && data[1] == 0xD8.toByte() -> "jpg"
                    data.size > 4 && data[1] == 'P'.code.toByte() && data[2] == 'N'.code.toByte() -> "png"
                    data.size > 3 && data[0] == 'G'.code.toByte() && data[1] == 'I'.code.toByte() -> "gif"
                    else -> return@getOrPut null
                }
                imgDir.mkdirs()
                "m$index.$ext".also { File(imgDir, it).writeBytes(data) }
            }

            val hb = HtmlBlocks(
                image = { src ->
                    when {
                        src.startsWith("rec:") -> image(src.substring(4).toInt() - 1)
                        src.startsWith("kindle:embed:") -> src.substring(13).takeWhile { it.isLetterOrDigit() }.toIntOrNull(32)?.let { image(it - 1) }
                        else -> null
                    }
                },
                anchorKey = { null }, idKey = { it },
            )
            hb.add(Jsoup.parse(html))
            val entries = toc.mapIndexedNotNull { i, t -> hb.anchors["duiye-toc-$i"]?.let { TocEntry(t.title, it, t.level) } }
            return ParsedBook(title, author, hb.blocks, entries, emptyMap(), if (coverOffset >= 0) image(coverOffset) else null)
        }

        private class Item(val title: String, val at: Int, val level: Int)

        private fun mark(raw: ByteArray, toc: List<Item>): ByteArray {
            val out = ByteArrayOutputStream(raw.size + toc.size * 40)
            var from = 0
            for ((i, t) in toc.withIndex().sortedBy { it.value.at }) {
                var at = t.at.coerceIn(from, raw.size)
                // 落在标签中间时退到标签之前
                var k = at - 1
                while (k >= from && raw[k] != '<'.code.toByte() && raw[k] != '>'.code.toByte()) k--
                if (k >= from && raw[k] == '<'.code.toByte()) at = k
                out.write(raw, from, at - from)
                out.write("<a id=\"duiye-toc-$i\"></a>".toByteArray())
                from = at
            }
            out.write(raw, from, raw.size - from)
            return out.toByteArray()
        }

        private fun contents(r0: Int, headerLen: Int, version: Int, charset: Charset): List<Item> {
            fun field(o: Int) = if (headerLen + 16 >= o + 4) u32(r0 + o) else -1
            val ncx = Index(field(244), charset)
            if (ncx.entries.isEmpty()) return emptyList()
            // KF8 的位置写成“片段序号 + 片内偏移”，先算出每个片段在正文里的起点
            val fragments = ArrayList<Int>()
            if (version >= 8) {
                val lengths = Index(field(248), charset).entries.map { it.tags[6]?.getOrNull(1) ?: 0 }
                var row = 0
                for (sk in Index(field(252), charset).entries) {
                    val pos = sk.tags[6] ?: continue
                    var at = pos[0] + pos[1]
                    repeat(sk.tags[1]?.firstOrNull() ?: 0) {
                        fragments.add(at)
                        at += lengths.getOrElse(row++) { 0 }
                    }
                }
            }
            return ncx.entries.mapNotNull { e ->
                val title = e.tags[3]?.firstOrNull()?.let { ncx.string(it) }?.trim().orEmpty()
                val fid = e.tags[6]
                val at = if (version >= 8 && fid != null) fragments.getOrNull(fid[0])?.plus(fid.getOrElse(1) { 0 }) else e.tags[1]?.firstOrNull()
                if (title.isEmpty() || at == null) null else Item(title, at, e.tags[4]?.firstOrNull() ?: 0)
            }.sortedBy { it.at }
        }

        private class Entry(val tags: Map<Int, List<Int>>)

        /** INDX 索引：一条主记录、若干数据记录，其后是字符串表。 */
        private inner class Index(first: Int, private val charset: Charset) {
            val entries = ArrayList<Entry>()
            private var strings = 0

            init {
                val m = if (first > 0) rec(first) else ByteArray(0)
                if (m.size > 60 && String(m, 0, 4, Charsets.ISO_8859_1) == "INDX") {
                    val count = int(m, 24)
                    strings = first + count + 1
                    val t = int(m, 4)
                    val tagLen = int(m, t + 4)
                    val control = int(m, t + 8)
                    val table = (12 until tagLen step 4).map { k -> IntArray(4) { m[t + k + it].toInt() and 0xff } }
                    for (r in 1..count) {
                        val b = rec(first + r)
                        val idxt = int(b, 20)
                        val n = int(b, 24)
                        for (i in 0 until n) {
                            val p = short(b, idxt + 4 + i * 2)
                            val end = if (i + 1 < n) short(b, idxt + 6 + i * 2) else idxt
                            entries.add(Entry(tags(b, p + 1 + (b[p].toInt() and 0xff), end, table, control)))
                        }
                    }
                }
            }

            private fun short(b: ByteArray, o: Int) = ((b[o].toInt() and 0xff) shl 8) or (b[o + 1].toInt() and 0xff)
            private fun int(b: ByteArray, o: Int) = (short(b, o) shl 16) or short(b, o + 2)

            private fun tags(b: ByteArray, start: Int, end: Int, table: List<IntArray>, control: Int): Map<Int, List<Int>> {
                var at = start + control
                var ci = 0
                fun next(): Int {
                    var v = 0
                    while (at < end) {
                        val x = b[at++].toInt() and 0xff
                        v = (v shl 7) or (x and 0x7f)
                        if (x and 0x80 != 0) break
                    }
                    return v
                }
                // 先读完控制字节（其中可能夹着长度），再按顺序取值
                class Want(val tag: Int, val values: Int, val bytes: Int)
                val want = ArrayList<Want>()
                for ((tag, per, mask, last) in table.map { it.toList() }) {
                    if (last == 1) { ci++; continue }
                    val v = b[start + ci].toInt() and mask
                    if (v == 0) continue
                    if (v == mask && Integer.bitCount(mask) > 1) want.add(Want(tag, 0, next()))
                    else want.add(Want(tag, (v shr Integer.numberOfTrailingZeros(mask)) * per, 0))
                }
                val out = HashMap<Int, List<Int>>()
                for (w in want) {
                    val vs = ArrayList<Int>()
                    if (w.bytes > 0) { val stop = at + w.bytes; while (at < minOf(stop, end)) vs.add(next()) } else repeat(w.values) { vs.add(next()) }
                    out[w.tag] = vs
                }
                return out
            }

            fun string(offset: Int): String {
                val b = rec(strings + (offset ushr 16))
                var at = offset and 0xffff
                var len = 0
                while (at < b.size) {
                    val x = b[at++].toInt() and 0xff
                    len = (len shl 7) or (x and 0x7f)
                    if (x and 0x80 != 0) break
                }
                return if (at + len <= b.size) String(b, at, len, charset) else ""
            }
        }

        fun trim(t: ByteArray, flags: Int): ByteArray {
            var end = t.size
            var f = flags shr 1
            while (f != 0) {
                if (f and 1 != 0 && end > 0) {
                    var num = 0
                    for (k in maxOf(0, end - 4) until end) {
                        val v = t[k].toInt() and 0xff
                        if (v and 0x80 != 0) num = 0
                        num = (num shl 7) or (v and 0x7f)
                    }
                    end = maxOf(0, end - num)
                }
                f = f shr 1
            }
            if (flags and 1 != 0 && end > 0) end = maxOf(0, end - ((t[end - 1].toInt() and 3) + 1))
            return if (end == t.size) t else t.copyOf(end)
        }

        fun palm(s: ByteArray): ByteArray {
            var o = ByteArray(8192)
            var n = 0
            var i = 0
            fun put(b: Byte) {
                if (n == o.size) o = o.copyOf(n * 2)
                o[n++] = b
            }
            while (i < s.size) {
                val c = s[i++].toInt() and 0xff
                when {
                    c == 0 || c in 9..0x7f -> put(c.toByte())
                    c in 1..8 -> repeat(c) { if (i < s.size) put(s[i++]) }
                    c >= 0xc0 -> { put(' '.code.toByte()); put((c xor 0x80).toByte()) }
                    i < s.size -> {
                        val v = (c shl 8) or (s[i++].toInt() and 0xff)
                        val dist = (v shr 3) and 0x7ff
                        val len = (v and 7) + 3
                        if (dist in 1..n) repeat(len) { put(o[n - dist]) }
                    }
                }
            }
            return o.copyOf(n)
        }
    }

    private class Huff(h: ByteArray, cdics: List<ByteArray>) {
        private fun u32(b: ByteArray, o: Int): Long =
            ((b[o].toLong() and 0xff) shl 24) or ((b[o + 1].toLong() and 0xff) shl 16) or ((b[o + 2].toLong() and 0xff) shl 8) or (b[o + 3].toLong() and 0xff)
        private fun u16(b: ByteArray, o: Int) = ((b[o].toInt() and 0xff) shl 8) or (b[o + 1].toInt() and 0xff)

        private val len1 = IntArray(256)
        private val term1 = BooleanArray(256)
        private val max1 = LongArray(256)
        private val minCode = LongArray(33)
        private val maxCode = LongArray(33)
        private val dict = ArrayList<ByteArray?>()
        private val ready = ArrayList<Boolean>()

        init {
            val a = u32(h, 8).toInt()
            val b = u32(h, 12).toInt()
            for (i in 0 until 256) {
                val v = u32(h, a + i * 4)
                len1[i] = (v and 0x1f).toInt()
                term1[i] = v and 0x80 != 0L
                max1[i] = (((v shr 8) + 1) shl (32 - len1[i])) - 1
            }
            for (i in 1..32) {
                minCode[i] = u32(h, b + (i - 1) * 8) shl (32 - i)
                maxCode[i] = ((u32(h, b + (i - 1) * 8 + 4) + 1) shl (32 - i)) - 1
            }
            for (c in cdics) {
                val phrases = u32(c, 8).toInt()
                val bits = u32(c, 12).toInt()
                val n = minOf(1 shl bits, phrases - dict.size)
                for (i in 0 until n) {
                    val off = u16(c, 16 + i * 2)
                    val bl = u16(c, 16 + off)
                    dict.add(c.copyOfRange(18 + off, 18 + off + (bl and 0x7fff)))
                    ready.add(bl and 0x8000 != 0)
                }
            }
        }

        fun unpack(src: ByteArray): ByteArray {
            val data = src.copyOf(src.size + 12)
            val out = ByteArrayOutputStream()
            var left = src.size * 8
            var bit = 0
            while (true) {
                // 取当前位置起的 32 位
                val p = bit ushr 3
                val s = bit and 7
                val wide = (u32(data, p) shl 8) or (data[p + 4].toLong() and 0xff)
                val code = (wide ushr (8 - s)) and 0xffffffffL
                val t = (code ushr 24).toInt()
                var n = len1[t]
                var mx = max1[t]
                if (!term1[t]) {
                    while (code < minCode[n]) n++
                    mx = maxCode[n]
                }
                left -= n
                if (left < 0) break
                bit += n
                val r = ((mx - code) ushr (32 - n)).toInt()
                var piece = dict[r] ?: throw BookFormatException("Kindle 文件损坏")
                if (!ready[r]) {
                    dict[r] = null
                    piece = unpack(piece)
                    dict[r] = piece
                    ready[r] = true
                }
                out.write(piece)
            }
            return out.toByteArray()
        }
    }
}
