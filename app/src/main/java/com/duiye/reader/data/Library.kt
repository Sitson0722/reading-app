package com.duiye.reader.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.duiye.reader.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import java.io.File
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

@Serializable
data class Bookmark(val lang: Lang, val pos: Pos, val text: String, val at: Long)

@Serializable
data class BookMeta(
    val id: String,
    val titleEn: String = "",
    val titleZh: String = "",
    val author: String = "",
    val hasEn: Boolean = false,
    val hasZh: Boolean = false,
    val cover: String? = null,
    val addedAt: Long = 0,
    val readAt: Long = 0,
    val lang: Lang = Lang.EN,
    val pos: Pos = Pos(0),
    /** 左右对照阅读 */
    val parallel: Boolean = false,
    val progress: Float = 0f,
    /** 对齐可信度 0..100；-1 为只有一种语言 */
    val quality: Int = -1,
    val doubts: Int = 0,
    val fixedPairs: Int = 0,
    val bookmarks: List<Bookmark> = emptyList(),
    val sample: Boolean = false,
) {
    val title get() = titleZh.ifEmpty { titleEn }
    val both get() = hasEn && hasZh
}

class OpenBook(val meta: BookMeta, val en: Edition?, val zh: Edition?, val alignment: Alignment?, val dir: File) {
    val sync = SyncMap(en, zh, alignment)
    fun edition(l: Lang) = if (l == Lang.EN) en else zh
    fun image(name: String) = File(File(dir, "img"), name)
}

/** 一份已解析、尚未入库的文件。 */
class Draft(val name: String, val book: ParsedBook, val lang: Lang, val imgDir: File, val bilingual: Bilingual.Result? = null, val prepared: Boolean = false)

class Library(private val context: Context, private val lexicon: suspend () -> Lexicon) {
    private val root = File(context.filesDir, "books").apply { mkdirs() }
    private val _books = MutableStateFlow<List<BookMeta>>(emptyList())
    val books: StateFlow<List<BookMeta>> = _books
    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded
    private val lock = Mutex()

    private fun dir(id: String) = File(root, id)

    private fun <T> write(f: File, s: KSerializer<T>, v: T) {
        val tmp = File(f.path + ".tmp")
        GZIPOutputStream(tmp.outputStream().buffered()).use { AppJson.encodeToStream(s, v, it) }
        check(tmp.renameTo(f)) { "无法写入 ${f.name}" }
    }

    private fun <T> read(f: File, s: KSerializer<T>): T? =
        if (!f.exists()) null else GZIPInputStream(f.inputStream().buffered()).use { AppJson.decodeFromStream(s, it) }

    private fun saveMeta(m: BookMeta) {
        val f = File(dir(m.id), "meta.json")
        val tmp = File(f.path + ".tmp")
        tmp.writeText(AppJson.encodeToString(BookMeta.serializer(), m))
        tmp.renameTo(f)
    }

    suspend fun load() = withContext(Dispatchers.IO) {
        lock.withLock {
            _books.value = root.listFiles().orEmpty().mapNotNull { d ->
                runCatching { AppJson.decodeFromString<BookMeta>(File(d, "meta.json").readText()) }.getOrNull()
            }.sortedByDescending { maxOf(it.readAt, it.addedAt) }
        }
        _loaded.value = true
    }

    fun meta(id: String) = _books.value.firstOrNull { it.id == id }

    suspend fun update(id: String, f: (BookMeta) -> BookMeta) = withContext(Dispatchers.IO) {
        lock.withLock {
            val old = meta(id) ?: return@withLock
            val new = f(old)
            saveMeta(new)
            _books.value = (_books.value.filter { it.id != id } + new).sortedByDescending { maxOf(it.readAt, it.addedAt) }
        }
    }

    suspend fun delete(id: String) = withContext(Dispatchers.IO) {
        lock.withLock {
            dir(id).deleteRecursively()
            _books.value = _books.value.filter { it.id != id }
        }
    }

    suspend fun open(id: String): OpenBook? = withContext(Dispatchers.IO) {
        val m = meta(id) ?: return@withContext null
        val d = dir(id)
        val en = read(File(d, "en.json.gz"), Edition.serializer())
        val zh = read(File(d, "zh.json.gz"), Edition.serializer())
        if (en == null && zh == null) return@withContext null
        OpenBook(m, en, zh, read(File(d, "align.json.gz"), Alignment.serializer()), d)
    }

    fun coverFile(m: BookMeta): File? = m.cover?.let { File(File(dir(m.id), "img"), it) }?.takeIf { it.exists() }

    // ---------- 导入 ----------

    fun displayName(uri: Uri): String {
        val n = if (uri.scheme == "content") runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull() else null
        return n ?: uri.lastPathSegment?.substringAfterLast('/') ?: "未命名"
    }

    suspend fun parse(uri: Uri): Draft = withContext(Dispatchers.IO) {
        val name = displayName(uri)
        val tmp = File.createTempFile("import", ".bin", context.cacheDir)
        try {
            val input = context.contentResolver.openInputStream(uri) ?: throw BookFormatException("打不开这个文件")
            input.use { i -> tmp.outputStream().use { i.copyTo(it) } }
            parse(tmp, name)
        } finally {
            tmp.delete()
        }
    }

    fun parse(file: File, name: String): Draft {
        val img = File(context.cacheDir, "img-${System.nanoTime()}")
        val base = name.substringBeforeLast('.', name)
        val head = file.inputStream().use { i -> ByteArray(80).also { i.read(it) } }
        val ext = name.substringAfterLast('.', "").lowercase()
        val isZip = head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()
        val isMobi = String(head, 60, 8, Charsets.ISO_8859_1) == "BOOKMOBI"
        val book = when {
            isMobi -> Mobi.parse(file, img)
            isZip && ext == "docx" -> throw BookFormatException("暂不支持 DOCX，请先另存为 TXT 或 EPUB")
            isZip -> Epub.parse(file, img)
            head[0] == '%'.code.toByte() && head[1] == 'P'.code.toByte() ->
                throw BookFormatException("暂不支持 PDF：版式固定、难以按句对应。可先用 Calibre 转成 EPUB")
            ext in setOf("azw", "azw3", "mobi", "kfx") -> throw BookFormatException("这份文件有加密或格式不受支持")
            else -> {
                val data = file.readBytes()
                val text = Txt.decode(data)
                if (Bilingual.isPrepared(text)) {
                    val r = Bilingual.parsePrepared(text)
                    val pb = ParsedBook(r.zh.title, r.zh.author, r.zh.blocks, emptyList(), emptyMap(), null)
                    return Draft(name, pb, Lang.ZH, img, r, prepared = true)
                }
                if (ext in setOf("html", "htm", "xhtml") || text.trimStart().startsWith("<!DOCTYPE html", true) || text.trimStart().startsWith("<html", true)) {
                    val hb = HtmlBlocks({ null }, { null }, { it })
                    hb.add(org.jsoup.Jsoup.parse(text))
                    ParsedBook(org.jsoup.Jsoup.parse(text).title().ifEmpty { base }, "", hb.blocks, emptyList(), emptyMap(), null)
                } else Txt.parse(data, base)
            }
        }
        if (book.blocks.none { it.s.isNotBlank() }) throw BookFormatException("没有读到文字内容（可能是扫描版图片书）")
        val titled = if (book.title.isBlank()) ParsedBook(base, book.author, book.blocks, book.toc, book.notes, book.cover) else book
        val split = Bilingual.split(titled)
        return Draft(name, titled, Bilingual.langOf(titled), img, split)
    }

    /** 两个语言版本合为一本。只给一个也可以，之后再补另一个。 */
    suspend fun create(en: Draft?, zh: Draft?, sample: Boolean = false, progress: (String, Float) -> Unit): BookMeta = withContext(Dispatchers.Default) {
        val both = (en ?: zh)?.bilingual?.takeIf { en == null || zh == null }
        val e = both?.en ?: en?.let { Bilingual.edition(it.book, Lang.EN) }
        val z = both?.zh ?: zh?.let { Bilingual.edition(it.book, Lang.ZH) }
        val id = java.lang.Long.toString(System.currentTimeMillis(), 36)
        store(id, e, z, both?.beads.orEmpty(), listOfNotNull(en, zh), sample, progress)
    }

    /** 给只有一种语言的书补上另一个版本。 */
    suspend fun attach(id: String, draft: Draft, progress: (String, Float) -> Unit): BookMeta = withContext(Dispatchers.Default) {
        val b = open(id) ?: throw BookFormatException("书籍不存在")
        val ed = Bilingual.edition(draft.book, draft.lang)
        val en = if (draft.lang == Lang.EN) ed else b.en
        val zh = if (draft.lang == Lang.ZH) ed else b.zh
        store(id, en, zh, emptyList(), listOf(draft), b.meta.sample, progress)
    }

    private suspend fun store(
        id: String, en: Edition?, zh: Edition?, beads: List<Bead>, drafts: List<Draft>, sample: Boolean, progress: (String, Float) -> Unit,
    ): BookMeta {
        val d = dir(id)
        val img = File(d, "img")
        try {
            img.mkdirs()
            for (x in drafts) {
                x.imgDir.listFiles()?.forEach { it.copyTo(File(img, it.name), overwrite = true) }
                x.imgDir.deleteRecursively()
            }
            val al = if (en != null && zh != null) {
                progress("正在加载词典", 0.02f)
                val aligner = Aligner(lexicon())
                aligner.align(en, zh, beads) { p -> progress("正在逐段对齐", 0.05f + p * 0.85f) }
            } else null
            progress("正在保存", 0.93f)
            withContext(Dispatchers.IO) {
                en?.let { write(File(d, "en.json.gz"), Edition.serializer(), it) }
                zh?.let { write(File(d, "zh.json.gz"), Edition.serializer(), it) }
                al?.let { write(File(d, "align.json.gz"), Alignment.serializer(), it) }
            }
            val old = meta(id)
            val m = describe(old ?: BookMeta(id, addedAt = System.currentTimeMillis(), lang = if (en != null) Lang.EN else Lang.ZH, sample = sample), en, zh, al)
                .copy(cover = old?.cover ?: drafts.firstNotNullOfOrNull { it.book.cover })
            lock.withLock {
                withContext(Dispatchers.IO) { saveMeta(m) }
                _books.value = (_books.value.filter { it.id != id } + m).sortedByDescending { maxOf(it.readAt, it.addedAt) }
            }
            progress("完成", 1f)
            return m
        } catch (e: Throwable) {
            if (meta(id) == null) d.deleteRecursively()
            throw e
        }
    }

    private fun describe(m: BookMeta, en: Edition?, zh: Edition?, al: Alignment?) = m.copy(
        titleEn = m.titleEn.ifEmpty { en?.title.orEmpty() }, titleZh = m.titleZh.ifEmpty { zh?.title.orEmpty() },
        author = m.author.ifEmpty { zh?.author?.ifEmpty { null } ?: en?.author.orEmpty() },
        hasEn = en != null, hasZh = zh != null,
        quality = al?.quality ?: -1,
        doubts = al?.let { a -> AiPack.doubtful(a).sumOf { w -> (w.from until w.to).count { a.beads[it].isPair && a.beads[it].conf < 60 } } } ?: 0,
        fixedPairs = al?.beads?.count { it.fixed } ?: 0,
    )

    /** 按新的指定关系（来自 AI 或人工）重新对齐。 */
    suspend fun realign(id: String, pins: List<Bead>, progress: (Float) -> Unit = {}): BookMeta = withContext(Dispatchers.Default) {
        val b = open(id) ?: throw BookFormatException("书籍不存在")
        val en = b.en ?: throw BookFormatException("缺少英文版")
        val zh = b.zh ?: throw BookFormatException("缺少中文版")
        val merged = AiPack.merge(b.alignment?.beads.orEmpty(), pins)
        val al = Aligner(lexicon()).align(en, zh, merged, progress)
        withContext(Dispatchers.IO) { write(File(b.dir, "align.json.gz"), Alignment.serializer(), al) }
        update(id) { describe(it, en, zh, al) }
        meta(id)!!
    }

    /** 首次启动放一本样书，装好就能试切换。 */
    suspend fun installSample() {
        val tmp = File(context.cacheDir, "sample").apply { mkdirs() }
        fun draft(asset: String, title: String, author: String, lang: Lang): Draft {
            val text = context.assets.open("sample/$asset").use { it.readBytes() }
            val p = Txt.parse(text, title)
            val blocks = listOf(Block(BlockType.H1, title)) + p.blocks
            return Draft(title, ParsedBook(title, author, blocks, emptyList(), emptyMap(), null), lang, File(tmp, lang.name))
        }
        create(draft("magi_en.txt", "The Gift of the Magi", "O. Henry", Lang.EN), draft("magi_zh.txt", "麦琪的礼物", "欧·亨利", Lang.ZH), sample = true) { _, _ -> }
    }
}
