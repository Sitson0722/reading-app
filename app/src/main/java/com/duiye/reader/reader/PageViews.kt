package com.duiye.reader.reader

import com.duiye.reader.platform.paper
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.duiye.reader.App
import com.duiye.reader.core.Bead
import com.duiye.reader.core.Lang
import com.duiye.reader.core.Pos
import com.duiye.reader.core.Words
import com.duiye.reader.data.LookupGesture
import com.duiye.reader.ui.LocalPalette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import com.duiye.reader.core.Text as Sentences

/** 三种阅读模式共用的触摸逻辑。 */
internal abstract class TouchBase(val env: ReadEnv, private val buzz: (HapticFeedbackType) -> Unit) : ReaderTouch {
    val model get() = env.model

    /** 命中的语言与文字位置 */
    abstract fun hit(at: Offset): Pair<Lang, Hit>?

    /** 选区一端在屏幕上的位置：所在行的底边。不在屏幕上则为 null。 */
    abstract fun edge(s: Selection, end: Boolean): Offset?

    protected fun edgeIn(l: BlockLayout, s: Selection, end: Boolean, x: Float, y: Float, from: Int = 0, to: Int = l.lineCount): Offset? {
        val k = l.para.lineOf(if (end) s.end - 1 else s.start)
        if (k !in from until to) return null
        return Offset(x + l.x + TextDraw.charX(l, l.para.lines[k], if (end) s.end else s.start, end), y + (k - from) * l.unit + l.baseline + l.paints.descent * 0.95f)
    }

    protected var mouse = false
    override fun down(at: Offset, mouse: Boolean) { this.mouse = mouse }
    override fun instant(at: Offset) = false
    override fun dragStart() = Unit
    override fun drag(dx: Float) = Unit
    override fun dragEnd(velocity: Float) = Unit

    private fun haptic() = buzz(HapticFeedbackType.LongPress)
    private var last = Offset.Zero
    /** 抓住手柄时，手指与它所指的那行字的偏移 */
    private var hold = Offset.Zero
    private var before: Selection? = null

    private fun side(at: Offset) = CardSide(top = at.y > env.fullH * 0.5f, left = at.x > env.fullW * 0.5f)

    /** 卡片放在离选区更远的一侧；选了好几行时看哪边空得多。 */
    private fun side(s: Selection): CardSide {
        val a = edge(s, false) ?: return side(last)
        val b = edge(s, true) ?: return side(last)
        return CardSide(top = a.y - env.top > env.fullH - b.y, left = (a.x + b.x) / 2 > env.fullW * 0.5f)
    }

    private fun begin(block: Int, w: IntRange, at: Offset) {
        before = null
        hold = Offset.Zero
        last = at
        model.selection = Selection(Lang.EN, block, w.first, w.last + 1)
    }

    override fun longPress(at: Offset): Boolean {
        if (env.chromeOpen()) return false
        val (l, h) = hit(at) ?: return false
        if (!h.onText) return false
        model.dismissCards()
        if (l == Lang.EN) {
            val w = Words.at(h.layout.para.text, h.char) ?: return false
            haptic()
            begin(h.layout.index, w, at)
            return true
        }
        haptic()
        model.openPeek(h.layout.index, h.char, side(at))
        return false
    }

    override fun select(from: Offset): Boolean {
        if (env.chromeOpen()) return false
        val (l, h) = hit(from) ?: return false
        if (l != Lang.EN) return false
        model.dismissCards()
        val w = Words.at(h.layout.para.text, h.char) ?: return false
        begin(h.layout.index, w, from)
        return true
    }

    override fun grab(at: Offset): Boolean {
        val s = model.selection?.takeIf { it.handles && model.lookup != null } ?: return false
        val reach = HANDLE_REACH * env.frame.density
        val r = HANDLE_R * env.frame.density
        // 圆点画在字的下方外侧
        val end = listOf(false, true).mapNotNull { e -> edge(s, e)?.let { p -> Triple(e, p, (at - p - Offset(if (e) r else -r, r)).getDistance()) } }
            .filter { it.third < reach }.minByOrNull { it.third } ?: return false
        val text = env.book.en?.blocks?.get(s.block)?.s ?: return false
        val range = s.start until s.end
        before = s
        model.holding.value = true
        last = at
        // 手指按在字的下面，算位置时换回那一行字的中间，再往选区里收一点，免得贴着边界来回跳
        hold = end.second - Offset(if (end.first) r / 2 else -r / 2, env.settings.fontSp * env.frame.density * 0.5f) - at
        model.selection = s.copy(base = if (end.first) Words.first(text, range) else Words.last(text, range))
        buzz(HapticFeedbackType.TextHandleMove)
        return true
    }

    override fun extend(at: Offset): Boolean {
        val s = model.selection?.takeIf { it.lang == Lang.EN && model.lookup != null } ?: return false
        val n = reach(s, at) ?: return true
        if (n.start != s.start || n.end != s.end) model.relookup(n, side(n))
        return true
    }

    /** 选区延伸到 at 处的词；at 在别的段落时，延伸到这句话的头或尾。 */
    private fun reach(s: Selection, at: Offset): Selection? {
        val (l, h) = hit(at) ?: return null
        if (l != Lang.EN) return null
        val text = env.book.en?.blocks?.get(s.block)?.s ?: return null
        val char = if (h.layout.index > s.block) text.length - 1 else if (h.layout.index < s.block) 0 else h.char
        val r = Words.span(text, s.base, char)
        return s.copy(start = r.first, end = r.last + 1)
    }

    override fun longDrag(at: Offset) {
        val s = model.selection ?: return
        val n = reach(s, at + hold) ?: return
        if (n.start == s.start && n.end == s.end) return
        if (before != null) model.adjusting = true
        buzz(HapticFeedbackType.TextHandleMove)
        model.selection = n
    }

    override fun longEnd() {
        val s = (model.selection ?: return).copy(handles = !mouse)
        val b = before
        before = null
        if (b == null) model.openLookup(s.block, s.start, s.end, side(s), sel = s)
        else if (b.start != s.start || b.end != s.end) model.relookup(s, side(s))
        else { model.selection = s; model.adjusting = false; model.holding.value = false }
    }

    /** 点击先看有没有别的事要做：收起卡片、收起菜单、打开注释、单击查词。 */
    fun consumeTap(at: Offset): Boolean {
        if (model.cardOpen) { model.dismissCards(); return true }
        if (env.chromeOpen()) { env.toggleChrome(); return true }
        val (l, h) = hit(at) ?: return false
        if (!h.onText) return false
        val note = noteAt(h)
        if (note != null) {
            val body = env.book.edition(l)?.notes?.get(note)
            if (body != null) { model.note = NoteUi(body, side(at)); return true }
        }
        if (env.settings.lookup == LookupGesture.TAP && l == Lang.EN) {
            val w = Words.at(h.layout.para.text, h.char) ?: return false
            model.openLookup(h.layout.index, w.first, w.last + 1, side(at), sel = Selection(l, h.layout.index, w.first, w.last + 1, handles = !mouse))
            return true
        }
        return false
    }

    private fun noteAt(h: Hit) = h.layout.block.sp.firstOrNull { it.note != null && h.char in (it.s - 1)..it.e }?.note

    fun nearNote(at: Offset) = hit(at)?.second?.let { it.onText && noteAt(it) != null } ?: false

    /** 双击落在段间空白时，归到哪一段。 */
    open fun near(at: Offset): Pair<Lang, Hit>? = null

    override fun doubleTap(at: Offset) {
        if (model.cardOpen) { model.dismissCards(); return }
        if (env.chromeOpen()) { env.toggleChrome(); return }
        haptic()
        val (l, h) = hit(at) ?: near(at) ?: return model.switchLang()
        val r = Sentences.sentenceAt(h.layout.para.text, l, h.char)
        val pos = Pos(h.layout.index, r.first)
        // 滚动模式下，译文落在这句话原来所在的那一行
        val unit = h.layout.unit
        val y = (at.y - (h.line - h.layout.para.lineOf(r.first) + 0.5f) * unit).coerceAtLeast(env.top)
        if (model.parallel) model.leaveParallel(l, pos, y) else model.switchLang(pos, y)
    }
}

@Composable
private fun rememberHaptic(): (HapticFeedbackType) -> Unit {
    val h = LocalHapticFeedback.current
    return remember(h) { { h.performHapticFeedback(it) } }
}

// 手柄圆点的半径、可按的范围（dp）
private const val HANDLE_R = 9f
private const val HANDLE_REACH = 30f

/** 选区两端的手柄：水滴形，尖角指着选区的边界。 */
@Composable
private fun Handles(touch: TouchBase) {
    val s = touch.model.selection?.takeIf { it.handles } ?: return
    val color = LocalPalette.current.lang(s.lang)
    Canvas(Modifier.fillMaxSize()) {
        val r = HANDLE_R.dp.toPx()
        for (end in listOf(false, true)) {
            val p = touch.edge(s, end) ?: continue
            val c = p + Offset(if (end) r else -r, r)
            drawCircle(color, r, c)
            drawRect(color, if (end) p else Offset(p.x - r, p.y), Size(r, r))
        }
    }
}

/** 音量键、方向键翻页：当前模式把自己的翻页函数挂到 App 上。 */
@Composable
private fun PageKeys(turn: (Int) -> Unit) {
    val app = LocalContext.current.applicationContext as App
    val now by rememberUpdatedState(turn)
    DisposableEffect(Unit) {
        val f: (Int) -> Unit = { now(it) }
        app.pageKeys = f
        onDispose { if (app.pageKeys === f) app.pageKeys = null }
    }
}

// ---------------- 翻页模式 ----------------

/** 某章里一次显示的第一页；双页时可能是 -1（左页留白，右页为首页）。 */
private data class PageRef(val chapter: Int, val page: Int)

/** 翻页的顺序与动画。 */
private class Pager(private val scope: CoroutineScope, private val model: ReaderModel) {
    lateinit var engine: LangEngine
    var brk: Pos? = null
    var n = 1
    var width = 1f
    var cur = PageRef(0, 0)

    val offset = Animatable(0f)
    private var job: Job? = null
    private var target: PageRef? = null

    fun pages(c: Int) = engine.chapter(c, brk).pages

    /** 双页时让强制分页点落在左页：切换语言后对应的句子总在左上角。 */
    private fun phase(c: Int): Int {
        val b = brk ?: return 0
        if (n == 1 || engine.edition.chapterAt(b.block) != c) return 0
        val k = pages(c).indexOfFirst { it.start == b }
        return if (k < 0) 0 else k % n
    }

    private fun lead(c: Int, k: Int) = k - Math.floorMod(k - phase(c), n)

    fun at(p: Pos): PageRef {
        val c = engine.edition.chapterAt(p.block)
        return PageRef(c, lead(c, engine.chapter(c, brk).pageOf(p)))
    }

    fun next(r: PageRef): PageRef? = when {
        r.page + n < pages(r.chapter).size -> PageRef(r.chapter, r.page + n)
        r.chapter + 1 < engine.edition.chapters.size -> PageRef(r.chapter + 1, lead(r.chapter + 1, 0))
        else -> null
    }

    fun prev(r: PageRef): PageRef? = when {
        r.page > 0 -> PageRef(r.chapter, r.page - n)
        r.chapter > 0 -> PageRef(r.chapter - 1, lead(r.chapter - 1, pages(r.chapter - 1).size - 1))
        else -> null
    }

    /** 相邻页是否已经排好；没有就先不画，等后台预排完成。 */
    fun ready(r: PageRef, dir: Int): Boolean {
        val cross = if (dir > 0) r.page + n >= pages(r.chapter).size else r.page <= 0
        val c = r.chapter + dir
        return !cross || c !in engine.edition.chapters.indices || engine.has(c, brk)
    }

    private fun commit(r: PageRef) {
        cur = r
        model.moved(pages(r.chapter)[max(0, r.page)].start)
    }

    /** 手指按下或再次点击时，把没放完的动画直接落定。 */
    fun settle(): Boolean {
        job?.cancel()
        val t = target ?: return false
        target = null
        commit(t)
        return true
    }

    fun turn(dir: Int) {
        val jumped = settle()
        val t = if (dir > 0) next(cur) else if (dir < 0) prev(cur) else null
        if (dir != 0 && t == null) model.toast = if (dir > 0) "已经是最后一页" else "已经是第一页"
        target = t
        job = scope.launch {
            if (jumped) offset.snapTo(0f)
            val goal = if (t == null) 0f else -dir * width
            val rest = abs(goal - offset.value) / width
            offset.animateTo(goal, tween((110 + 170 * rest).roundToInt()))
            if (t != null) { target = null; commit(t); offset.snapTo(0f) }
        }
    }

    fun grab() {
        if (settle()) scope.launch { offset.snapTo(0f) }
    }

    fun drag(dx: Float) {
        scope.launch {
            var v = offset.value + dx
            if (v < 0 && next(cur) == null || v > 0 && prev(cur) == null) v = offset.value + dx * 0.25f
            offset.snapTo(v.coerceIn(-width, width))
        }
    }

    fun release(velocity: Float, fling: Float) {
        val x = offset.value
        turn(
            when {
                velocity < -fling && x < 0 -> 1
                velocity > fling && x > 0 -> -1
                velocity > fling || velocity < -fling -> 0
                x < -width * 0.3f -> 1
                x > width * 0.3f -> -1
                else -> 0
            }.let { d -> if (d > 0 && next(cur) == null || d < 0 && prev(cur) == null) 0 else d }
        )
    }
}

@Composable
internal fun PagedView(env: ReadEnv) {
    val model = env.model
    val engine = model.engine(model.lang, env.settings, env.frame) ?: return
    val brk = model.breakFor(model.lang)
    val ver = model.layoutVersion
    val n = env.columns
    val chapter = engine.edition.chapterAt(model.anchor.block)

    // 首次打开的章节在后台排版，不卡界面
    val first = remember(engine, ver, chapter) { mutableStateOf(engine.has(chapter, brk)) }
    LaunchedEffect(first) {
        if (!first.value) { withContext(Dispatchers.Default) { engine.chapter(chapter, brk) }; first.value = true }
    }
    if (!first.value) return

    val scope = rememberCoroutineScope()
    val pager = remember(engine, ver, n, env.fullW) {
        Pager(scope, model).also { it.engine = engine; it.brk = brk; it.n = n; it.width = env.fullW }
    }
    val cur = remember(pager, model.anchor) { pager.at(model.anchor).also { pager.cur = it } }
    LaunchedEffect(pager, cur.chapter) { model.prefetch(env.settings, env.frame, cur.chapter, model.anchor) }
    LaunchedEffect(pager, cur) {
        val total = pager.pages(cur.chapter).size
        model.pageText = "本章 ${max(0, cur.page) + 1} / $total"
        val ps = pager.pages(cur.chapter)
        model.visible = ps[max(0, cur.page)].start..Pos(ps[(cur.page + n - 1).coerceIn(0, total - 1)].end.block, ps[(cur.page + n - 1).coerceIn(0, total - 1)].end.char - 1)
    }
    val turn: (Int) -> Unit = { d -> if (model.cardOpen) model.dismissCards() else pager.turn(d) }
    PageKeys(turn)

    val haptic = rememberHaptic()
    val touch = remember(pager, env.settings.lookup, env.left, env.top, env.palette) {
        object : TouchBase(env, haptic) {
            private fun zone(at: Offset) = if (at.x < env.fullW * 0.27f) -1 else if (at.x > env.fullW * 0.73f) 1 else 0

            override fun instant(at: Offset): Boolean {
                if (model.cardOpen || env.chromeOpen()) return true
                if (env.settings.lookup == LookupGesture.TAP && hit(at)?.second?.onText == true) return false
                // 用鼠标双击时落点很准，翻页区里的文字也应该能双击切换，所以点在字上要等第二击
                return zone(at) != 0 && !nearNote(at) && (!mouse || hit(at)?.second?.onText != true)
            }

            override fun tap(at: Offset) {
                if (consumeTap(at)) return
                val z = zone(at)
                if (z == 0) env.toggleChrome() else pager.turn(z)
            }

            override fun hit(at: Offset): Pair<Lang, Hit>? {
                val w = env.frame.width.toFloat()
                var k = pager.cur.page
                var x = at.x - env.left
                if (n == 2 && x > w + env.gutter / 2) { k++; x -= w + env.gutter }
                val page = pager.pages(pager.cur.chapter).getOrNull(k) ?: return null
                val y = at.y - env.top
                val item = page.items.lastOrNull { it.y <= y } ?: return null
                val h = (item.to - item.from) * item.l.unit
                if (y > item.y + h + item.l.unit * 0.4f) return null
                return TextDraw.hit(item.l, x, (y - item.y).coerceIn(0f, h - 1), item.from)?.let { model.lang to it }
            }

            override fun edge(s: Selection, end: Boolean): Offset? {
                if (s.lang != model.lang) return null
                val pages = pager.pages(pager.cur.chapter)
                for (k in 0 until n) for (it in pages.getOrNull(pager.cur.page + k)?.items.orEmpty()) {
                    if (it.l.index == s.block) edgeIn(it.l, s, end, env.left + k * (env.frame.width + env.gutter), env.top + it.y, it.from, it.to)?.let { p -> return p }
                }
                return null
            }

            override fun dragStart() {
                if (env.chromeOpen()) env.toggleChrome()
                model.dismissCards()
                pager.grab()
            }

            override fun drag(dx: Float) = pager.drag(dx)
            override fun dragEnd(velocity: Float) = pager.release(velocity, 360 * env.frame.density)
        }
    }

    Box(Modifier.fillMaxSize().clipToBounds().pointerInput(touch) { readerGestures(true, touch) }.pointerInput(pager) { wheelTurns(turn) }) {
        val fa = flashAlpha(model)
        val around = remember(pager, cur, model.warmTick) {
            listOf((if (pager.ready(cur, -1)) pager.prev(cur) else null) to -1, cur to 0, (if (pager.ready(cur, 1)) pager.next(cur) else null) to 1)
        }
        for ((r, k) in around) if (r != null) key(pager, r) {
            Box(Modifier.fillMaxSize().graphicsLayer { translationX = pager.offset.value + k * env.fullW }) {
                Spread(env, pager.pages(r.chapter), r.page, if (k == 0) fa else 0f)
            }
        }
        Handles(touch)
    }
}

@Composable
private fun Spread(env: ReadEnv, pages: List<Page>, first: Int, fa: Float) {
    val shown = remember(pages, first) { List(env.columns) { pages.getOrNull(first + it) } }
    val names = remember(shown) { shown.flatMap { p -> p?.items.orEmpty().mapNotNull { it.l.block.img } } }
    val image = rememberImages(env, names)
    val marks = env.marks(env.model.lang, fa)
    val desc = remember(shown) { shown.joinToString("\n") { p -> p?.items.orEmpty().joinToString("\n") { it.l.textOf(it.from, it.to) } } }
    Canvas(Modifier.fillMaxSize().semantics { contentDescription = desc }) {
        drawIntoCanvas { c ->
            val nc = c.paper
            shown.forEachIndexed { k, page ->
                nc.save()
                nc.translate(env.left + k * (env.frame.width + env.gutter), env.top)
                for (it in page?.items.orEmpty()) TextDraw.lines(nc, it.l, it.from, it.to, it.y, env.draw, marks, image)
                nc.restore()
            }
        }
        if (env.columns == 2) {
            val x = env.left + env.frame.width + env.gutter / 2
            drawLine(Color(env.draw.dim).copy(alpha = 0.2f), Offset(x, env.top), Offset(x, env.top + env.frame.height), 1f)
        }
    }
}

// ---------------- 滚动模式 ----------------

/** 把首个可见行换算成正文位置；有跳转请求或版面变化时滚到当前位置。 */
@Composable
private fun TrackList(env: ReadEnv, state: LazyListState, posAt: (index: Int, offset: Float) -> Pos?, place: (Pos) -> Pair<Int, Float>) {
    val model = env.model
    val jump = model.jump
    var settled by remember(state) { mutableStateOf(false) }
    LaunchedEffect(state, jump) {
        settled = false
        val (i, off) = place(model.anchor)
        // y 为空时目标行放在页首，否则停在屏幕上同一高度
        val y = jump?.takeIf { model.jumpDone != it.id }?.y ?: env.top
        state.scrollToItem(i, (off - (y - env.top)).roundToInt())
        if (jump != null) model.jumpDone = jump.id
        settled = true
    }
    LaunchedEffect(state) {
        snapshotFlow { Triple(state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset, state.isScrollInProgress) }
            .distinctUntilChanged().collect { (i, o, moving) ->
                // 只有用户自己滚动才更新位置，跳转造成的变化不算
                if (moving && settled) posAt(i, o.toFloat())?.let { model.moved(it) }
            }
    }
}

private fun LazyListState.pageBy(scope: CoroutineScope, px: Float) {
    scope.launch {
        scroll {
            var last = 0f
            animate(0f, px, animationSpec = tween(260)) { v, _ -> scrollBy(v - last); last = v }
        }
    }
}

/** 滚动中按住是为了停下来，抬手不应触发菜单。 */
private abstract class ListTouch(env: ReadEnv, haptic: (HapticFeedbackType) -> Unit, private val state: LazyListState) : TouchBase(env, haptic) {
    private var wasMoving = false
    override fun down(at: Offset, mouse: Boolean) { super.down(at, mouse); wasMoving = state.isScrollInProgress }
    override fun tap(at: Offset) { if (!wasMoving && !consumeTap(at)) env.toggleChrome() }

    /** 命中的列表项与项内纵坐标 */
    fun itemAt(at: Offset): Pair<Int, Float>? {
        val y = at.y - env.top
        val item = state.layoutInfo.visibleItemsInfo.firstOrNull { y >= it.offset && y < it.offset + it.size } ?: return null
        return item.index to y - item.offset
    }

    /** 列表项在屏幕上的纵坐标；没显示则为 null */
    protected fun topOf(index: Int): Float? = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }?.let { env.top + it.offset }

    /** 滚到页眉页脚后面的不算在屏幕上 */
    protected fun shown(p: Offset?) = p?.takeIf { it.y > env.top && it.y < env.top + env.frame.height + env.frame.density * 8 }
}

@Composable
internal fun ScrollView(env: ReadEnv, topPad: Dp, bottomPad: Dp) {
    val model = env.model
    val engine = model.engine(model.lang, env.settings, env.frame) ?: return
    val state = remember(engine) { LazyListState(model.anchor.block) }
    val scope = rememberCoroutineScope()
    val haptic = rememberHaptic()
    val density = LocalDensity.current
    val blocks = engine.edition.blocks.size

    TrackList(env, state, { i, o ->
        val l = engine.block(i.coerceIn(0, blocks - 1))
        Pos(l.index, l.para.lines.getOrNull(((o - l.before) / l.unit).roundToInt().coerceAtLeast(0))?.start ?: l.para.lines.lastOrNull()?.start ?: 0)
    }) { p ->
        val l = engine.block(p.block)
        p.block to (if (l.para.lines.isEmpty() || p.char == 0) 0f else l.before + l.para.lineOf(p.char) * l.unit)
    }
    val chapter = engine.edition.chapterAt(model.anchor.block)
    LaunchedEffect(engine, chapter) { model.prefetch(env.settings, env.frame, chapter, model.anchor); model.pageText = ""; model.visible = null }
    PageKeys { d -> state.pageBy(scope, d * env.frame.height * 0.9f) }

    val touch = remember(engine, state, env.settings.lookup, env.left, env.top, env.palette) {
        object : ListTouch(env, haptic, state) {
            override fun hit(at: Offset): Pair<Lang, Hit>? {
                val (i, y) = itemAt(at) ?: return null
                val l = engine.block(i)
                return TextDraw.hit(l, at.x - env.left, (y - l.before).coerceIn(0f, l.bodyH - 1))?.let { model.lang to it }
            }

            override fun edge(s: Selection, end: Boolean): Offset? {
                if (s.lang != model.lang) return null
                val y = topOf(s.block) ?: return null
                val l = engine.block(s.block)
                return shown(edgeIn(l, s, end, env.left, y + l.before))
            }
        }
    }
    val marks = env.marks(model.lang, flashAlpha(model))
    Box(Modifier.fillMaxSize().pointerInput(touch) { readerGestures(false, touch) }) {
        LazyColumn(Modifier.fillMaxSize().padding(top = topPad, bottom = bottomPad), state, PaddingValues(bottom = 200.dp)) {
            items(blocks) { i ->
                val l = engine.block(i)
                val image = rememberImages(env, listOfNotNull(l.block.img))
                Canvas(Modifier.fillMaxWidth().height(with(density) { l.height.toDp() }).semantics { contentDescription = l.para.text }) {
                    drawIntoCanvas { c ->
                        c.paper.save()
                        c.paper.translate(env.left, 0f)
                        TextDraw.lines(c.paper, l, 0, l.lineCount, l.before, env.draw, marks, image)
                        c.paper.restore()
                    }
                }
            }
        }
        Handles(touch)
    }
}

// ---------------- 对照模式 ----------------

/** 一组对应段落的版面：每段的语言、左上角与排版结果。 */
private class Cell(val lang: Lang, val x: Float, val y: Float, val l: BlockLayout)
private class RowLayout(val cells: List<Cell>, val height: Float)

@Composable
internal fun ParallelView(env: ReadEnv, sideBySide: Boolean, topPad: Dp, bottomPad: Dp, width: Dp) {
    val model = env.model
    val beads = env.book.alignment?.beads ?: return
    val density = LocalDensity.current
    val gap = with(density) { 40.dp.toPx() }
    val full = with(density) { width.toPx() }
    val colW = if (sideBySide) (full - gap) / 2 else full
    val frame = env.frame.copy(width = colW.roundToInt())
    val en = model.engine(Lang.EN, env.settings, frame) ?: return
    val zh = model.engine(Lang.ZH, env.settings, frame) ?: return
    val left = (env.fullW - full) / 2
    val lead = model.lang
    val state = remember(en, lead) { LazyListState(env.book.sync.beadAt(lead, model.anchor.block)) }
    val scope = rememberCoroutineScope()
    val haptic = rememberHaptic()
    val rule = Color(env.draw.dim).copy(alpha = 0.18f)

    val row = remember(en, zh, lead, sideBySide) {
        fun build(b: Bead): RowLayout {
            val cells = ArrayList<Cell>()
            val pad = en.lineH * 0.35f
            fun column(lang: Lang, x: Float, y0: Float): Float {
                var y = y0
                val e = if (lang == Lang.EN) en else zh
                for (i in if (lang == Lang.EN) b.e0 until b.e1 else b.z0 until b.z1) {
                    val l = e.block(i)
                    cells.add(Cell(lang, x, y + l.before, l))
                    y += l.height
                }
                return y
            }
            if (sideBySide) {
                val h = max(column(Lang.EN, left, pad), column(Lang.ZH, left + colW + gap, pad))
                return RowLayout(cells, h + pad)
            }
            var y = column(lead, left, pad)
            // 标题的段前距是给章首用的，上下排列时两个标题应当挨在一起
            val second = if (lead == Lang.EN) b.z0 until b.z1 else b.e0 until b.e1
            if (!second.isEmpty() && cells.isNotEmpty()) (if (lead == Lang.EN) zh else en).block(second.first).let { if (it.block.t.isHeading) y -= cells.last().l.after + it.before * 0.9f }
            return RowLayout(cells, column(lead.other, left, y) + pad * 1.6f)
        }
        val cache = object : LinkedHashMap<Int, RowLayout>(64, 0.75f, true) {
            override fun removeEldestEntry(e: MutableMap.MutableEntry<Int, RowLayout>?) = size > 200
        };
        { i: Int -> cache.getOrPut(i) { build(beads[i]) } }
    }

    TrackList(env, state, { i, o ->
        val cells = row(i.coerceIn(0, beads.size - 1)).cells
        val c = cells.lastOrNull { it.lang == lead && it.y <= o + it.l.unit / 2 } ?: cells.firstOrNull { it.lang == lead }
        if (c == null) cells.firstOrNull()?.let { env.book.sync.map(lead.other, Pos(it.l.index)) }
        else Pos(c.l.index, c.l.para.lines.getOrNull(((o - c.y) / c.l.unit).roundToInt().coerceIn(0, max(0, c.l.lineCount - 1)))?.start ?: 0)
    }) { p ->
        val i = env.book.sync.beadAt(lead, p.block)
        val c = row(i).cells.firstOrNull { it.lang == lead && it.l.index == p.block }
        i to (if (c == null || p.char == 0 && c.l.index == (if (lead == Lang.EN) beads[i].e0 else beads[i].z0)) 0f else c.y + c.l.para.lineOf(p.char) * c.l.unit)
    }
    LaunchedEffect(Unit) { model.pageText = ""; model.visible = null }
    PageKeys { d -> state.pageBy(scope, d * env.frame.height * 0.9f) }

    val touch = remember(row, state, env.settings.lookup, env.palette) {
        object : ListTouch(env, haptic, state) {
            override fun hit(at: Offset): Pair<Lang, Hit>? {
                val (i, y) = itemAt(at) ?: return null
                val c = row(i).cells.firstOrNull { y >= it.y - it.l.before && y < it.y + it.l.bodyH + it.l.after && (!sideBySide || (at.x < env.fullW / 2) == (it.lang == Lang.EN)) } ?: return null
                return at(c, at, y)
            }
            private fun at(c: Cell, at: Offset, y: Float) = TextDraw.hit(c.l, at.x - c.x, (y - c.y).coerceIn(0f, c.l.bodyH - 1))?.let { c.lang to it }
            override fun edge(s: Selection, end: Boolean): Offset? {
                val i = env.book.sync.beadAt(s.lang, s.block)
                val y = topOf(i) ?: return null
                val c = row(i).cells.firstOrNull { it.lang == s.lang && it.l.index == s.block } ?: return null
                return shown(edgeIn(c.l, s, end, c.x, y + c.y))
            }
            override fun near(at: Offset): Pair<Lang, Hit>? {
                val (i, y) = itemAt(at) ?: return null
                val cells = row(i).cells.filter { !sideBySide || (at.x < env.fullW / 2) == (it.lang == Lang.EN) }
                return (cells.lastOrNull { it.y <= y } ?: cells.firstOrNull())?.let { at(it, at, y) }
            }
        }
    }
    val fa = flashAlpha(model)
    val marks = mapOf(Lang.EN to env.marks(Lang.EN, fa), Lang.ZH to env.marks(Lang.ZH, fa))
    // 上下排列时，第二语言用浅一档的墨色，主次分明
    val second = remember(env.draw) { env.draw.copy(ink = env.palette.soft.toArgb()) }
    Box(Modifier.fillMaxSize().pointerInput(touch) { readerGestures(false, touch) }) {
        LazyColumn(Modifier.fillMaxSize().padding(top = topPad, bottom = bottomPad), state, PaddingValues(bottom = 200.dp)) {
            items(beads.size) { i ->
                val r = row(i)
                val image = rememberImages(env, r.cells.mapNotNull { it.l.block.img })
                val desc = remember(r) { r.cells.joinToString("\n") { it.l.para.text } }
                Canvas(Modifier.fillMaxWidth().height(with(density) { r.height.toDp() }).semantics { contentDescription = desc }) {
                    drawIntoCanvas { c ->
                        for (x in r.cells) {
                            c.paper.save()
                            c.paper.translate(x.x, 0f)
                            TextDraw.lines(c.paper, x.l, 0, x.l.lineCount, x.y, if (sideBySide || x.lang == lead) env.draw else second, marks.getValue(x.lang), image)
                            c.paper.restore()
                        }
                    }
                    if (sideBySide) drawLine(rule, Offset(size.width / 2, 0f), Offset(size.width / 2, size.height), 1f)
                    else drawLine(rule, Offset(left, size.height - 1), Offset(left + full, size.height - 1), 1f)
                }
            }
        }
        Handles(touch)
    }
}
