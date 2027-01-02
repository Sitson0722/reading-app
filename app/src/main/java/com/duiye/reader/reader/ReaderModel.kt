package com.duiye.reader.reader

import android.app.Application
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.duiye.reader.App
import com.duiye.reader.ai.AiException
import com.duiye.reader.ai.WordPrompt
import com.duiye.reader.core.*
import com.duiye.reader.data.Bookmark
import com.duiye.reader.data.OpenBook
import com.duiye.reader.data.Settings
import com.duiye.reader.data.WordRecord
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 切换语言后，对应句子的短暂提示。 */
class Flash(val lang: Lang, val from: Pos, val to: Pos, val id: Int)

/**
 * 段内选中的词语。
 * base 是扩选的固定点；handles 表示两端带手柄（用手指选的才有，鼠标用 Shift+单击调整）。
 */
data class Selection(val lang: Lang, val block: Int, val start: Int, val end: Int, val base: IntRange = start until end, val handles: Boolean = false)

/** 卡片摆放的位置：避开手指所在的那半边。 */
data class CardSide(val top: Boolean = false, val left: Boolean = false)

/** 查词卡片。 */
data class LookupUi(
    val block: Int,
    val start: Int,
    val end: Int,
    val word: String,
    val sentence: String,
    /** 句子在段内的起点，用来把卡片里点到的词换算回正文 */
    val sentenceStart: Int,
    val zhSentence: String,
    val dict: DictEntry? = null,
    /** 选中的短语没有现成词条时，其中认得的短语和词 */
    val parts: List<DictEntry> = emptyList(),
    val raw: String = "",
    val loading: Boolean = false,
    val error: String? = null,
    val needKey: Boolean = false,
    val record: WordRecord? = null,
    val side: CardSide = CardSide(),
)

/** 中文长按：看英文原句。 */
data class PeekUi(val zh: String, val en: String, val block: Int, val start: Int, val orphan: Boolean, val side: CardSide)

data class NoteUi(val text: String, val side: CardSide)

class ReaderModel(app: Application, private val bookId: String) : AndroidViewModel(app) {
    private val app = app as App
    val fonts = Fonts(app)

    var book by mutableStateOf<OpenBook?>(null)
        private set
    var failed by mutableStateOf(false)
        private set
    var images: Images? = null
        private set

    var lang by mutableStateOf(Lang.EN)
        private set
    var parallel by mutableStateOf(false)
        private set

    /** 当前阅读位置（以 lang 计）。翻页、滚动、跳转时更新。 */
    var anchor by mutableStateOf(Pos(0))
        private set

    /** 每种语言各自的强制分页点：切换后让对应句子落在页首。 */
    private val breaks = HashMap<Lang, Pos>()
    var layoutVersion by mutableIntStateOf(0)
        private set

    /** 刚切换过来、还没有翻动时，记住来处；切回去就精确回到原页。 */
    private class Origin(val lang: Lang, val anchor: Pos, val brk: Pos?)

    private var origin: Origin? = null

    var flash by mutableStateOf<Flash?>(null)
        private set
    private var flashId = 0
    var toast by mutableStateOf<String?>(null)

    /** 滚动模式下要跳到的位置；y 为该行期望的屏幕纵坐标（像素），null 表示页首。 */
    class Jump(val pos: Pos, val y: Float?, val id: Int)

    var jump by mutableStateOf<Jump?>(null)
        private set
    private var jumpId = 0
    /** 已经执行过的跳转；之后重建列表时只按当前位置恢复。 */
    var jumpDone = 0

    /** 页脚上的页码文字。 */
    var pageText by mutableStateOf("")
    /** 后台预排完成的次数，用来触发相邻页的绘制。 */
    var warmTick by mutableIntStateOf(0)
        private set

    var selection by mutableStateOf<Selection?>(null)
    var lookup by mutableStateOf<LookupUi?>(null)
        private set
    var peek by mutableStateOf<PeekUi?>(null)
    var note by mutableStateOf<NoteUi?>(null)
    private var lookupJob: Job? = null

    init {
        viewModelScope.launch {
            if (!this@ReaderModel.app.library.loaded.value) this@ReaderModel.app.library.load()
            val b = runCatching { this@ReaderModel.app.library.open(bookId) }.getOrNull()
            if (b == null) { failed = true; return@launch }
            images = Images(b)
            lang = if (b.edition(b.meta.lang) != null) b.meta.lang else b.meta.lang.other
            val ed = b.edition(lang)!!
            anchor = if (b.meta.pos.block in ed.blocks.indices) b.meta.pos else Pos(0)
            parallel = b.meta.parallel && b.meta.both
            jump = Jump(anchor, null, ++jumpId)
            book = b
        }
    }

    // ---------- 排版 ----------

    private var engineKey: Any? = null
    private val engines = HashMap<Lang, LangEngine>()
    private var warm: Job? = null

    /** 样式或版心变化时重建；返回当前语言的引擎。 */
    fun engine(l: Lang, s: Settings, frame: Frame): LangEngine? {
        val b = book ?: return null
        val key = listOf(b, frame, s.fontSp, s.lineHeight, s.paragraphGap, s.indent, s.justify, s.enFont, s.zhFont)
        synchronized(engines) {
            if (key != engineKey) { engines.clear(); engineKey = key }
            val ed = b.edition(l) ?: return null
            return engines.getOrPut(l) { LangEngine(ed, b, fonts, s, frame, app.hyphenator) }
        }
    }

    fun breakFor(l: Lang): Pos? = breaks[l]

    /** 预排相邻章节和另一种语言的对应章节，翻页与切换都不用等。 */
    fun prefetch(s: Settings, frame: Frame, chapter: Int, pos: Pos) {
        val b = book ?: return
        val l = lang
        warm?.cancel()
        // 引擎在主线程取好：后台再取的话，遇上转屏会把新版面的缓存冲掉
        val e = engine(l, s, frame) ?: return
        val o = engine(l.other, s, frame)
        val brk = breakFor(l)
        warm = viewModelScope.launch(Dispatchers.Default) {
            delay(120)
            if (chapter + 1 < e.edition.chapters.size) e.chapter(chapter + 1, brk)
            ensureActive()
            if (chapter > 0) e.chapter(chapter - 1, brk)
            withContext(Dispatchers.Main) { warmTick++ }
            if (o == null) return@launch
            val t = b.sync.map(l, pos)
            val c = o.edition.chapters[o.edition.chapterAt(t.block)]
            for (i in c.start until c.end) { ensureActive(); o.block(i) }
        }
    }

    // ---------- 位置 ----------

    /** 用户翻动了页面。 */
    fun moved(pos: Pos) {
        if (pos == anchor) return
        anchor = pos
        origin = null
        scheduleSave()
    }

    /** 跳转前的位置，供“回到跳转前”使用。 */
    var before by mutableStateOf<Pair<Lang, Pos>?>(null)
        private set

    fun goBackBefore() {
        val b = before ?: return
        goTo(b.second, b.first)
        before = null
    }

    /** 跳转（目录、进度条、书签、搜索）。 */
    fun goTo(pos: Pos, l: Lang = lang) {
        commitTime()
        before = lang to anchor
        if (l != lang) lang = l
        breaks.clear()
        origin = null
        anchor = pos
        layoutVersion++
        jump = Jump(pos, null, ++jumpId)
        scheduleSave()
    }

    /**
     * 切换语言。at 为想要对准的位置（双击处），缺省用当前页首；y 为它在屏幕上的纵坐标，
     * 滚动模式下切换后对应的句子会停在同一高度。
     */
    fun switchLang(at: Pos? = null, y: Float? = null) {
        val b = book ?: return
        if (!b.meta.both) { toast = if (b.en == null) "还没有导入英文版" else "还没有导入中文版"; return }
        commitTime()
        val from = lang
        val to = from.other
        val back = origin
        dismissCards()
        if (at == null && back != null && back.lang == to) {
            origin = Origin(from, anchor, breaks[from])
            lang = to
            anchor = back.anchor
            if (back.brk != null) breaks[to] = back.brk else breaks.remove(to)
            layoutVersion++
            jump = Jump(back.anchor, y, ++jumpId)
            flashAt(to, back.anchor)
        } else {
            val src = at ?: anchor
            val target = b.sync.map(from, src)
            if (b.sync.isOrphan(from, src)) toast = (if (to == Lang.EN) "英文版" else "中文版") + "没有这一段，已跳到最近的对应处"
            origin = Origin(from, anchor, breaks[from])
            lang = to
            anchor = target
            breaks[to] = target
            layoutVersion++
            jump = Jump(target, y, ++jumpId)
            flashAt(to, target)
        }
        save()
    }

    /** 从对照模式回到单语阅读，停在 at（缺省为当前位置）。 */
    fun leaveParallel(l: Lang, at: Pos? = null, y: Float? = null) {
        val b = book ?: return
        commitTime()
        val target = at ?: if (l == lang) anchor else b.sync.map(lang, anchor)
        dismissCards()
        parallel = false
        origin = null
        breaks.clear()
        breaks[l] = target
        lang = l
        anchor = target
        layoutVersion++
        jump = Jump(target, y, ++jumpId)
        flashAt(l, target)
        save()
    }

    private fun flashAt(l: Lang, p: Pos) {
        val b = book ?: return
        val ed = b.edition(l) ?: return
        val blk = ed.blocks.getOrNull(p.block) ?: return
        // 取该句在本语言里的范围
        val r = Text.sentenceAt(blk.s, l, p.char.coerceIn(0, maxOf(0, blk.s.length - 1)))
        flash = Flash(l, Pos(p.block, r.first), Pos(p.block, r.last + 1), ++flashId)
    }

    fun clearFlash(f: Flash) { if (flash === f) flash = null }

    fun setParallelMode(on: Boolean) {
        val b = book ?: return
        if (on && !b.meta.both) { toast = "对照阅读需要中英文两个版本"; return }
        commitTime()
        parallel = on
        origin = null
        breaks.clear()
        if (!on) breaks[lang] = anchor
        layoutVersion++
        jump = Jump(anchor, null, ++jumpId)
        save()
    }

    fun progress(): Float = book?.sync?.progress(lang, anchor) ?: 0f

    // ---------- 存盘与计时 ----------

    private var saveJob: Job? = null
    private fun scheduleSave() {
        saveJob?.cancel()
        saveJob = viewModelScope.launch { delay(800); save() }
    }

    fun save() {
        val b = book ?: return
        val l = lang
        val p = anchor
        val par = parallel
        val pr = b.sync.progress(l, p)
        app.launchIo { app.library.update(b.meta.id) { it.copy(lang = l, pos = p, parallel = par, progress = pr, readAt = System.currentTimeMillis()) } }
    }

    private var since = 0L
    fun startClock() { since = SystemClock.elapsedRealtime() }

    /** 把已读时长按语言记入统计。 */
    fun commitTime() {
        if (since == 0L) return
        val now = SystemClock.elapsedRealtime()
        val ms = now - since
        since = now
        val l = lang
        if (ms > 1000) app.launchIo { app.db.addSession(bookId, l, ms) }
    }

    fun stopClock() {
        commitTime()
        since = 0L
        save()
    }

    // ---------- 书签 ----------

    /** 当前页（翻页模式）或附近（滚动模式）的范围，由界面更新。 */
    var visible: ClosedRange<Pos>? = null

    fun isHere(b: OpenBook, m: Bookmark): Boolean {
        val p = if (m.lang == lang) m.pos else b.sync.map(m.lang, m.pos)
        val r = visible ?: return p.block == anchor.block
        return p in r
    }

    fun toggleBookmark() {
        val b = book ?: return
        val l = lang
        val at = anchor
        app.launchIo {
            app.library.update(b.meta.id) { m ->
                val hit = m.bookmarks.filter { isHere(b, it) }
                if (hit.isNotEmpty()) m.copy(bookmarks = m.bookmarks - hit.toSet())
                else {
                    val s = b.edition(l)!!.blocks.getOrNull(at.block)?.s.orEmpty()
                    val t = s.substring(at.char.coerceIn(0, s.length)).take(60)
                    m.copy(bookmarks = m.bookmarks + Bookmark(l, at, t, System.currentTimeMillis()))
                }
            }
        }
    }

    // ---------- 查词 ----------

    /** 正在拖选区的手柄：先藏起卡片，露出下面的字。 */
    var adjusting by mutableStateOf(false)
    /** 手指正按着手柄：选区还没定，先不联网。 */
    val holding = MutableStateFlow(false)

    /** 这一轮查词（含改选）新记入生词本的条目；改选后只留最后一次的，选错的不留。 */
    private val fresh = LinkedHashSet<Pair<String, String>>()

    /** 在 s 的基础上改选后重新查。 */
    fun relookup(s: Selection, side: CardSide) {
        openLookup(s.block, s.start, s.end, side, sel = s, again = true)
    }

    /**
     * sel 为空时按起止位置新建选区。again 表示是对刚才那次查词的修正。
     */
    fun openLookup(block: Int, start: Int, end: Int, side: CardSide = CardSide(), force: Boolean = false, sel: Selection? = null, again: Boolean = false) {
        val b = book ?: return
        val en = b.en ?: return
        val text = en.blocks[block].s
        val word = text.substring(start, end).trim()
        if (word.isEmpty()) return
        val sr = Text.sentenceAt(text, Lang.EN, start)
        val from = sr.first
        val to = maxOf(sr.last + 1, end)
        val sentence = text.substring(from, to).trim()
        val zh = zhFor(block, start)
        peek = null
        note = null
        adjusting = false
        selection = sel ?: selection?.takeIf { force } ?: Selection(Lang.EN, block, start, end)
        val rec = app.db.find(word, sentence)
        if (!again && !force) fresh.clear()
        val undo = fresh - (word to sentence)
        if (rec == null) fresh.add(word to sentence)
        val cached = rec?.answer?.takeIf { it.isNotEmpty() && !force }
        val hasKey = app.settings.hasKey.value
        lookup = LookupUi(block, start, end, word, sentence, from, zh, raw = cached.orEmpty(), loading = cached == null && hasKey, needKey = !hasKey && cached == null, record = rec, side = side)
        val before = lookupJob
        before?.cancel()
        holding.value = false // 必须在取消之后，不然旧选区的请求会趁机发出去
        lookupJob = viewModelScope.launch {
            val kind = WordPrompt.kind(word, sentence)
            val found = withContext(Dispatchers.IO) { app.lexicon().let { if (kind == WordPrompt.Kind.WORD) PhraseEntry(it.lookup(word), emptyList()) else it.phrase(word) } }
            val dict = found.whole
            lookup = lookup?.copy(dict = dict, parts = found.parts)
            if (undo.isNotEmpty()) {
                before?.join()
                for ((w, s) in undo) app.db.find(w, s)?.takeIf { !it.starred }?.let { app.db.remove(it.id) }
            }
            // 用手指选的多半还要调一下两端：稍等一会儿再记录、再联网，这期间改选就不算数
            if (selection?.handles == true && cached == null && !force) {
                delay(500)
                holding.first { !it }
            }
            var record = rec ?: WordRecord(word = word, sentence = sentence, zhSentence = zh, bookId = bookId, bookTitle = b.meta.title)
            record = record.copy(phonetic = dict?.phonetic ?: record.phonetic, brief = brief(dict) ?: brief(found.parts) ?: record.brief)
            if (rec == null && (dict != null || found.parts.isNotEmpty() && kind == WordPrompt.Kind.PHRASE)) record = app.db.save(record).also { r -> lookup = lookup?.copy(record = r) }
            if (cached != null || !hasKey) return@launch
            try {
                var last = ""
                app.ai.stream(WordPrompt.system(kind), WordPrompt.user(word, sentence, text.substring(0, from), zh, b.meta.titleEn)).collect { t ->
                    last = t
                    lookup = lookup?.copy(raw = t)
                }
                val a = WordPrompt.parse(last)
                val gist = a.senses.firstOrNull() ?: a.inContext.take(40)
                record = record.copy(
                    answer = last, phonetic = record.phonetic.ifEmpty { a.phonetic.trim('/') },
                    // 有词条就用词条的；逐词列出的只是垫底，有了整体的解释就换掉
                    brief = if (dict != null) record.brief.ifEmpty { gist } else gist.ifEmpty { record.brief },
                )
                record = app.db.save(record)
                lookup = lookup?.copy(loading = false, record = record)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // 已经换成查别的词了，旧请求的错误不能写进新卡片
                ensureActive()
                lookup = lookup?.copy(loading = false, error = (e as? AiException)?.message ?: "查询失败，请重试")
            }
        }
    }

    private fun brief(d: DictEntry?) = d?.senses(1)?.firstOrNull()?.take(60)
    private fun brief(parts: List<DictEntry>) = parts.take(3).joinToString("；") { d -> d.word + " " + d.senses(1).firstOrNull().orEmpty().take(24) }.ifEmpty { null }

    private fun zhFor(block: Int, char: Int): String {
        val b = book ?: return ""
        val zh = b.zh ?: return ""
        if (b.sync.isOrphan(Lang.EN, Pos(block, char))) return ""
        val (a, e) = b.sync.sentenceRange(Lang.EN, Pos(block, char)) ?: return ""
        return (a.block..e.block).joinToString("") { k ->
            val s = zh.blocks[k].s
            s.substring(if (k == a.block) a.char.coerceAtMost(s.length) else 0, if (k == e.block) e.char.coerceIn(0, s.length) else s.length)
        }.trim()
    }

    /** 中文处长按：取出对应的英文原句。 */
    fun openPeek(block: Int, char: Int, side: CardSide) {
        val b = book ?: return
        val zh = b.zh ?: return
        val en = b.en ?: run { toast = "还没有导入英文版"; return }
        val s = zh.blocks[block].s
        val r = Text.sentenceAt(s, Lang.ZH, char)
        lookup = null
        note = null
        selection = Selection(Lang.ZH, block, r.first, r.last + 1)
        val orphan = b.sync.isOrphan(Lang.ZH, Pos(block, char))
        val (a, e) = b.sync.sentenceRange(Lang.ZH, Pos(block, char)) ?: return
        val t = en.blocks[a.block].s
        val end = if (e.block == a.block) e.char.coerceIn(a.char, t.length) else t.length
        peek = PeekUi(s.substring(r.first, r.last + 1).trim(), t.substring(a.char.coerceAtMost(t.length), end), a.block, a.char, orphan, side)
    }

    fun toggleStar() {
        val l = lookup ?: return
        val r = l.record ?: return
        viewModelScope.launch {
            val n = app.db.save(r.copy(starred = !r.starred))
            lookup = lookup?.copy(record = n)
        }
    }

    fun dismissCards() {
        lookupJob?.cancel()
        holding.value = false
        lookup = null
        peek = null
        note = null
        selection = null
        adjusting = false
    }

    val cardOpen get() = lookup != null || peek != null || note != null

    override fun onCleared() {
        app.guard.pause()
    }
}
