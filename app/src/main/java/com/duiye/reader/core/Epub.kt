package com.duiye.reader.core

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.parser.Parser
import java.io.File
import java.net.URLDecoder
import java.util.zip.ZipFile

class BookFormatException(message: String) : Exception(message)

/** 解析结果：正文尚未区分语言。 */
class ParsedBook(
    val title: String,
    val author: String,
    val blocks: List<Block>,
    val toc: List<TocEntry>,
    val notes: Map<String, String>,
    /** 封面在 imgDir 里的文件名 */
    val cover: String?,
)

/** EPUB 2/3 解析。 */
object Epub {
    fun parse(file: File, imgDir: File): ParsedBook = ZipFile(file).use { Session(it, imgDir).run() }

    private class Session(val zip: ZipFile, val imgDir: File) {
        val names: Map<String, String> = zip.entries().asSequence().map { it.name }.associateBy { it.lowercase() }
        val saved = HashMap<String, String?>()

        fun bytes(path: String): ByteArray? {
            val entry = zip.getEntry(path) ?: names[path.lowercase()]?.let { zip.getEntry(it) } ?: return null
            return zip.getInputStream(entry).use { it.readBytes() }
        }

        fun xml(path: String): Document? = bytes(path)?.let { Jsoup.parse(it.inputStream(), null, "", Parser.xmlParser()) }

        fun resolve(base: String, href: String): String {
            val clean = runCatching { URLDecoder.decode(href.substringBefore('#').replace("+", "%2B"), "UTF-8") }.getOrDefault(href)
            val parts = ArrayList<String>()
            val full = if (clean.startsWith("/")) clean else base.substringBeforeLast('/', "") + "/" + clean
            for (p in full.split('/')) when (p) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
                else -> parts.add(p)
            }
            return parts.joinToString("/")
        }

        fun saveImage(path: String): String? = saved.getOrPut(path) {
            val ext = path.substringAfterLast('.', "").lowercase()
            if (ext !in setOf("jpg", "jpeg", "png", "gif", "webp", "bmp")) return@getOrPut null
            val data = bytes(path) ?: return@getOrPut null
            imgDir.mkdirs()
            val name = "${Integer.toHexString(path.hashCode())}.$ext"
            File(imgDir, name).writeBytes(data)
            name
        }

        fun run(): ParsedBook {
            if (bytes("META-INF/encryption.xml")?.decodeToString()?.contains("adept", ignoreCase = true) == true ||
                bytes("META-INF/rights.xml") != null
            ) throw BookFormatException("这本 EPUB 有 DRM 加密，无法读取")
            val opfPath = xml("META-INF/container.xml")?.selectFirst("rootfile")?.attr("full-path")
                ?: names.values.firstOrNull { it.endsWith(".opf", true) }
                ?: throw BookFormatException("不是有效的 EPUB 文件")
            val opf = xml(opfPath) ?: throw BookFormatException("EPUB 缺少内容清单")

            class Item(val id: String, val path: String, val type: String, val props: String)

            val items = opf.select("manifest > item, *|manifest > *|item").distinct()
                .map { Item(it.attr("id"), resolve(opfPath, it.attr("href")), it.attr("media-type"), it.attr("properties")) }
                .associateBy { it.id }
            val spineEl = opf.selectFirst("spine, *|spine")
            val spine = opf.select("spine > itemref, *|spine > *|itemref").distinct()
                .mapNotNull { items[it.attr("idref")] }
                .filter { it.type.contains("html") || it.path.endsWith("html", true) || it.path.endsWith("htm", true) }
            if (spine.isEmpty()) throw BookFormatException("EPUB 里没有正文")

            val blocks = ArrayList<Block>()
            val anchors = HashMap<String, Int>()
            val notes = HashMap<String, String>()
            val navPath = items.values.firstOrNull { "nav" in it.props.split(' ') }?.path
            for (item in spine) {
                if (item.path == navPath) continue
                val data = bytes(item.path) ?: continue
                val doc = Jsoup.parse(data.inputStream(), null, "")
                val hb = HtmlBlocks(
                    image = { saveImage(resolve(item.path, it)) },
                    anchorKey = { href ->
                        if (href.startsWith("http", true)) null
                        else (if (href.startsWith("#")) item.path else resolve(item.path, href)) + "#" + href.substringAfter('#')
                    },
                    idKey = { item.path + "#" + it },
                )
                hb.add(doc)
                anchors.putIfAbsent(item.path, blocks.size)
                hb.anchors.forEach { (k, v) -> anchors[k] = blocks.size + v }
                notes.putAll(hb.notes)
                blocks.addAll(hb.blocks)
            }

            val toc = navToc(navPath, anchors) ?: ncxToc(spineEl?.attr("toc")?.let { items[it]?.path }
                ?: items.values.firstOrNull { it.type == "application/x-dtbncx+xml" }?.path, anchors) ?: emptyList()

            // 注释标记只保留能找到内容的
            val kept = HashMap<String, String>()
            for ((i, b) in blocks.withIndex()) {
                if (b.sp.none { it.note != null }) continue
                blocks[i] = b.copy(sp = b.sp.map { s ->
                    val key = s.note ?: return@map s
                    val body = notes[key] ?: anchors[key]?.takeIf { it != i }?.let { blocks.getOrNull(it)?.s }
                    if (body.isNullOrBlank()) s.copy(note = null) else {
                        kept[key] = body
                        s
                    }
                })
            }

            val coverId = opf.select("meta[name=cover], *|meta[name=cover]").firstOrNull()?.attr("content")
            val coverItem = items.values.firstOrNull { "cover-image" in it.props.split(' ') } ?: items[coverId]
                ?: items.values.firstOrNull { it.type.startsWith("image/") && "cover" in (it.id + it.path.substringAfterLast('/')).lowercase() }
            val cover = coverItem?.takeIf { it.type.startsWith("image/") }?.let { saveImage(it.path) }
                ?: blocks.take(3).firstOrNull { it.t == BlockType.IMAGE }?.img
            fun meta(name: String) = opf.getElementsByTag("dc:$name").firstOrNull()?.text()?.trim().orEmpty()
            return ParsedBook(meta("title"), meta("creator"), blocks, toc, kept, cover)
        }

        fun navToc(path: String?, anchors: Map<String, Int>): List<TocEntry>? {
            if (path == null) return null
            val doc = bytes(path)?.let { Jsoup.parse(it.inputStream(), null, "") } ?: return null
            val nav = doc.select("nav").firstOrNull { "toc" in it.attr("epub:type") } ?: doc.selectFirst("nav") ?: return null
            val out = ArrayList<TocEntry>()
            for (a in nav.select("a[href]")) {
                val level = a.parents().count { it.normalName() == "ol" } - 1
                target(path, a.attr("href"), anchors)?.let { out.add(TocEntry(a.text().trim(), it, level)) }
            }
            return out.takeIf { it.size >= 2 }
        }

        fun ncxToc(path: String?, anchors: Map<String, Int>): List<TocEntry>? {
            if (path == null) return null
            val doc = xml(path) ?: return null
            val out = ArrayList<TocEntry>()
            for (p in doc.getElementsByTag("navPoint")) {
                val level = p.parents().count { it.tagName().equals("navPoint", true) }
                val title = p.children().firstOrNull { it.tagName().equals("navLabel", true) }?.text()?.trim().orEmpty()
                val src = p.children().firstOrNull { it.tagName().equals("content", true) }?.attr("src").orEmpty()
                target(path, src, anchors)?.let { out.add(TocEntry(title, it, level)) }
            }
            return out.takeIf { it.size >= 2 }
        }

        fun target(base: String, href: String, anchors: Map<String, Int>): Int? {
            val p = resolve(base, href)
            if ('#' in href) anchors[p + "#" + href.substringAfter('#')]?.let { return it }
            return anchors[p]
        }
    }
}
