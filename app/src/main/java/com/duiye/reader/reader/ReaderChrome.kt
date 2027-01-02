package com.duiye.reader.reader

import com.duiye.reader.platform.Platform
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.duiye.reader.App
import com.duiye.reader.core.Lang
import com.duiye.reader.core.Pos
import com.duiye.reader.data.*
import com.duiye.reader.timer.GuardView
import com.duiye.reader.ui.*
import com.duiye.reader.ui.Icons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun rememberClock(): String {
    var t by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { t = System.currentTimeMillis(); delay(60_000 - t % 60_000 + 50) } }
    return remember(t / 60_000) { SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(t)) }
}

internal fun percent(f: Float) = "%.1f%%".format(f * 100)

@Composable
internal fun Footer(model: ReaderModel, settings: Settings, pad: Dp, modifier: Modifier) {
    val p = LocalPalette.current
    val st = MaterialTheme.typography.labelSmall
    Row(modifier.fillMaxWidth().height(48.dp).padding(start = pad, end = (pad - 8.dp).coerceAtLeast(8.dp)), verticalAlignment = Alignment.CenterVertically) {
        Text(percent(model.progress()), style = st, color = p.soft)
        Text(model.pageText, Modifier.padding(start = 14.dp).weight(1f), style = st, color = p.soft, maxLines = 1)
        if (model.book?.meta?.both == true && settings.floatingSwitch) LangPill(model)
    }
}

/** 语言切换钮：常驻右下角，点一下就换，始终停在同一处内容。 */
@Composable
private fun LangPill(model: ReaderModel) {
    val p = LocalPalette.current
    val other = if (model.lang == Lang.EN) "中文" else "英文"
    Box(
        Modifier.height(48.dp).clip(RoundedCornerShape(24.dp)).then(if (model.parallel) Modifier else Modifier.clickable { model.switchLang() })
            .then(if (model.parallel) Modifier else Modifier.clearAndSetSemantics { role = Role.Button; contentDescription = "切换到$other"; onClick { model.switchLang(); true } })
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(Modifier.clip(CircleShape).background(p.sunken).padding(2.dp)) {
            for (l in Lang.entries) {
                val on = model.parallel || model.lang == l
                Box(
                    Modifier.size(38.dp, 26.dp).clip(CircleShape).background(if (on && !model.parallel) p.lang(l) else Color.Transparent)
                        .then(if (model.parallel) Modifier.clickable(onClickLabel = "只看" + (if (l == Lang.EN) "英文" else "中文")) { model.leaveParallel(l) } else Modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (l == Lang.EN) "EN" else "中", fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold,
                        color = if (model.parallel) p.lang(l) else if (on) p.onAccent else p.soft,
                    )
                }
            }
        }
    }
}

@Composable
internal fun TopChrome(model: ReaderModel, book: OpenBook, meta: BookMeta, onBack: () -> Unit, onBookInfo: () -> Unit) {
    val p = LocalPalette.current
    Surface(Modifier.fillMaxWidth(), color = p.surface, shadowElevation = 4.dp) {
        Row(Modifier.statusBarsPadding().displayCutoutPadding().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBtn(Icons.Back, "返回书架", onClick = onBack)
            Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                Text(if (model.lang == Lang.EN) meta.titleEn.ifEmpty { meta.title } else meta.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val marked = meta.bookmarks.any { model.isHere(book, it) }
            IconBtn(if (marked) Icons.BookmarkFilled else Icons.Bookmark, if (marked) "移除书签" else "添加书签", tint = if (marked) p.warn else p.ink) { model.toggleBookmark() }
            IconBtn(Icons.Info, "书籍信息与对齐", onClick = onBookInfo)
        }
    }
}

@Composable
internal fun BottomChrome(model: ReaderModel, book: OpenBook, paper: Paper, guard: GuardView, open: (Sheet) -> Unit, toggleParallel: () -> Unit, toggleNight: () -> Unit) {
    val p = LocalPalette.current
    var drag by remember { mutableStateOf<Float?>(null) }
    val ed = book.edition(model.lang) ?: return
    val at = drag ?: model.progress()
    val pos = drag?.let { book.sync.atProgress(model.lang, it) } ?: model.anchor
    val ch = ed.chapterAt(pos.block)
    Surface(Modifier.fillMaxWidth(), color = p.surface, shadowElevation = 12.dp) {
        Column(Modifier.navigationBarsPadding().padding(horizontal = 8.dp).widthIn(max = 720.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 8.dp).heightIn(min = 36.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(ed.heading(ch), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (model.before != null && drag == null) TextButton({ model.goBackBefore() }) { Text("回到跳转前", style = MaterialTheme.typography.labelMedium, color = p.soft) }
                Text(percent(at), Modifier.padding(start = 8.dp, end = 8.dp), style = MaterialTheme.typography.bodyMedium, color = p.soft)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBtn(Icons.Left, "上一章", enabled = ch > 0) { model.goTo(Pos(ed.chapters[ch - 1].start)) }
                InkSlider(at, { drag = it }, Modifier.weight(1f), onDone = { drag?.let { model.goTo(book.sync.atProgress(model.lang, it)) }; drag = null })
                IconBtn(Icons.Right, "下一章", enabled = ch < ed.chapters.size - 1) { model.goTo(Pos(ed.chapters[ch + 1].start)) }
            }
            Row(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                Tool(Icons.Toc, "目录") { open(Sheet.TOC) }
                Tool(Icons.Columns, if (model.parallel) "退出对照" else "对照", enabled = book.meta.both, onClick = toggleParallel)
                Tool(Icons.Type, "外观") { open(Sheet.STYLE) }
                Tool(Icons.Timer, if (guard.enabled) clock(guard.leftMs) else "定时") { open(Sheet.TIMER) }
                Tool(if (paper.dark) Icons.Sun else Icons.Moon, if (paper.dark) "日间" else "夜间", onClick = toggleNight)
            }
        }
    }
}

@Composable
private fun RowScope.Tool(icon: ImageVector, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    val p = LocalPalette.current
    Column(
        Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable(enabled, role = Role.Button, onClick = onClick).padding(vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Glyph(icon, tint = if (enabled) p.ink else p.faint)
        Text(label, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelMedium, color = if (enabled) p.soft else p.faint, maxLines = 1)
    }
}

/** 首次打开时的操作说明。 */
@Composable
internal fun Guide(both: Boolean, settings: Settings, onDone: () -> Unit) {
    val p = LocalPalette.current
    Box(Modifier.fillMaxSize().background(p.bg.copy(alpha = 0.72f)).quietClick {}, contentAlignment = Alignment.Center) {
        Surface(Modifier.padding(24.dp).widthIn(max = 420.dp), shape = RoundedCornerShape(20.dp), color = p.surface, shadowElevation = 12.dp) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp)) {
                Text("这样读", style = MaterialTheme.typography.titleLarge)
                if (both) {
                    Tip("双击一句话", "换成另一种语言，从同一句接着读")
                    Tip("点右下角 EN / 中", "从这一页的开头切换；再点一次回到原来那一页")
                }
                Tip(if (settings.lookup == LookupGesture.TAP) "点英文单词" else "${Platform.press}英文单词", Platform.lookupTip)
                if (both) Tip("${Platform.press}中文句子", "看对应的英文原句")
                Tip("点左右两侧", "翻页；点中间打开菜单" + Platform.pageTip)
                SolidButton("开始阅读", Modifier.padding(top = 20.dp).fillMaxWidth(), onClick = onDone)
            }
        }
    }
}

@Composable
private fun Tip(what: String, does: String) {
    Column(Modifier.padding(top = 14.dp)) {
        Text(what, style = MaterialTheme.typography.titleMedium)
        Text(does, style = MaterialTheme.typography.bodyMedium, color = LocalPalette.current.soft)
    }
}

// ---------------- 底部面板 ----------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SheetFrame(onClose: () -> Unit, dim: Boolean = true, full: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    ModalBottomSheet(
        onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), sheetMaxWidth = 600.dp, containerColor = p.surface, contentColor = p.ink,
        scrimColor = if (dim) Color.Black.copy(alpha = 0.32f) else Color.Transparent,
        dragHandle = { Box(Modifier.padding(top = 10.dp, bottom = 6.dp).size(36.dp, 4.dp).background(p.line, CircleShape)) },
    ) { Column(if (full) Modifier.fillMaxHeight(0.86f) else Modifier, content = content) }
}

@Composable
internal fun TocSheet(model: ReaderModel, book: OpenBook, meta: BookMeta, onClose: () -> Unit) {
    val p = LocalPalette.current
    val app = LocalContext.current.applicationContext as App
    var tab by remember { mutableIntStateOf(0) }
    SheetFrame(onClose, full = true) {
        Segments(listOf(0 to "目录", 1 to "书签", 2 to "搜索"), tab, Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth()) { tab = it }
        when (tab) {
            0 -> {
                val ed = book.edition(model.lang)!!
                val now = ed.chapterAt(model.anchor.block)
                val state = rememberLazyListState(maxOf(0, now - 4))
                val other = book.edition(model.lang.other)
                LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PaddingValues(bottom = 32.dp)) {
                    itemsIndexed(ed.chapters) { i, c ->
                        // 另一种语言里恰好也从这里起章，就把它的标题一并列出
                        val sub = remember(i) {
                            other?.let { o -> val t = book.sync.map(model.lang, Pos(c.start)).block; val k = o.chapterAt(t); if (o.chapters[k].start == t && o.heading(k) != ed.heading(i)) o.heading(k) else null }
                        }
                        Row(
                            Modifier.fillMaxWidth().clickable { model.goTo(Pos(c.start)); onClose() }.padding(start = (20 + c.level * 18).dp, end = 20.dp).heightIn(min = 52.dp).padding(vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(ed.heading(i), style = MaterialTheme.typography.bodyLarge, fontWeight = if (i == now) FontWeight.SemiBold else FontWeight.Normal, color = if (i == now) p.lang(model.lang) else p.ink)
                                if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall, color = p.soft)
                            }
                            Text(percent(book.sync.progress(model.lang, Pos(c.start))), Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodySmall, color = p.faint)
                        }
                    }
                }
            }
            1 -> if (meta.bookmarks.isEmpty()) Empty("还没有书签", "打开菜单，点右上角的书签图标就能记下这一页") else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
                itemsIndexed(meta.bookmarks.sortedBy { book.sync.progress(it.lang, it.pos) }) { _, b ->
                    Row(
                        Modifier.fillMaxWidth().clickable { model.goTo(if (b.lang == model.lang) b.pos else book.sync.map(b.lang, b.pos)); onClose() }.padding(start = 20.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(b.text, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(percent(book.sync.progress(b.lang, b.pos)) + " · " + SimpleDateFormat("M 月 d 日 HH:mm", Locale.CHINA).format(Date(b.at)), style = MaterialTheme.typography.bodySmall, color = p.soft)
                        }
                        IconBtn(Icons.Trash, "删除书签", tint = p.faint) { app.launchIo { app.library.update(meta.id) { m -> m.copy(bookmarks = m.bookmarks - b) } } }
                    }
                }
            }
            else -> SearchPane(model, book, onClose)
        }
    }
}

@Composable
private fun SearchPane(model: ReaderModel, book: OpenBook, onClose: () -> Unit) {
    val p = LocalPalette.current
    var q by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<Triple<Lang, Pos, String>>?>(null) }
    LaunchedEffect(q) {
        if (q.isBlank()) { hits = null; return@LaunchedEffect }
        delay(250)
        val k = q.trim()
        // 输入中文搜中文版，输入英文搜英文版，不必先切换语言
        val l = if (k.any { com.duiye.reader.core.Text.isHan(it) }) Lang.ZH else Lang.EN
        hits = withContext(Dispatchers.Default) {
            buildList {
                val ed = book.edition(l) ?: return@buildList
                for ((i, b) in ed.blocks.withIndex()) {
                    var at = b.s.indexOf(k, ignoreCase = true)
                    while (at >= 0 && size < 300) { add(Triple(l, Pos(i, at), b.s)); at = b.s.indexOf(k, at + k.length, ignoreCase = true) }
                    if (size >= 300) break
                }
            }
        }
    }
    OutlinedTextField(
        q, { q = it }, Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth(), placeholder = { Text("输入中文或英文，在对应版本里查找") }, singleLine = true,
        leadingIcon = { Glyph(Icons.Search, tint = p.soft, size = 20.dp) }, shape = RoundedCornerShape(12.dp),
        trailingIcon = { if (q.isNotEmpty()) IconBtn(Icons.Close, "清空", tint = p.soft) { q = "" } },
    )
    val h = hits
    if (h != null) {
        if (h.isEmpty()) Empty("没有找到", "换个说法试试")
        else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
            itemsIndexed(h) { _, (l, pos, s) ->
                val from = maxOf(0, pos.char - 24)
                val text = remember(s, pos, q) {
                    androidx.compose.ui.text.buildAnnotatedString {
                        if (from > 0) append("…")
                        val tail = minOf(s.length, pos.char + q.trim().length + 60)
                        append(s.substring(from, tail).replace('\n', ' '))
                        val a = pos.char - from + (if (from > 0) 1 else 0)
                        addStyle(androidx.compose.ui.text.SpanStyle(color = p.lang(l), fontWeight = FontWeight.SemiBold), a, minOf(length, a + q.trim().length))
                    }
                }
                Column(
                    Modifier.fillMaxWidth().clickable { model.goTo(if (l == model.lang) pos else book.sync.map(l, pos)); onClose() }.padding(horizontal = 20.dp, vertical = 10.dp)
                ) {
                    Text(text, style = MaterialTheme.typography.bodyLarge, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Text(percent(book.sync.progress(l, pos)), style = MaterialTheme.typography.bodySmall, color = p.faint)
                }
            }
        }
    }
}

@Composable
fun Empty(title: String, hint: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(hint, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyMedium, color = LocalPalette.current.soft, textAlign = TextAlign.Center)
    }
}

@Composable
internal fun StyleSheet(s: Settings, paper: Paper, onClose: () -> Unit) {
    val app = LocalContext.current.applicationContext as App
    SheetFrame(onClose, dim = false) { Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 28.dp)) { StyleControls(app, s, paper.dark) } }
}

/** 外观设置，阅读页和设置页共用。 */
@Composable
internal fun StyleControls(app: App, s: Settings, dark: Boolean) {
    val p = LocalPalette.current
    val set: ((Settings) -> Settings) -> Unit = { app.settings.update(it) }

    @Composable
    fun Item(label: String, content: @Composable () -> Unit) = Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(76.dp), style = MaterialTheme.typography.bodyLarge)
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { content() }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val cur = if (dark) s.paperNight else s.paperDay
        for (x in Papers.filter { it.dark == dark }) {
            Column(Modifier.clip(RoundedCornerShape(12.dp)).clickable { set { if (dark) it.copy(paperNight = x.id) else it.copy(paperDay = x.id) } }.padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier.size(62.dp, 44.dp).clip(RoundedCornerShape(10.dp)).background(x.bg).border(if (x.id == cur) 2.dp else 1.dp, if (x.id == cur) p.ink else p.line, RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center,
                ) { Text("Aa 文", fontSize = 13.sp, color = x.ink, fontFamily = LocalSerif.current) }
                Text(x.name, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelMedium, color = if (x.id == cur) p.ink else p.soft)
            }
        }
    }
    Item("字号") { Stepper("%.0f".format(s.fontSp), { set { it.copy(fontSp = it.fontSp - 1) } }, { set { it.copy(fontSp = it.fontSp + 1) } }, canMinus = s.fontSp > 12, canPlus = s.fontSp < 36) }
    Item("行距") { Stepper("%.2f".format(s.lineHeight), { set { it.copy(lineHeight = ((it.lineHeight - 0.1f) * 20).toInt() / 20f) } }, { set { it.copy(lineHeight = ((it.lineHeight + 0.101f) * 20).toInt() / 20f) } }, canMinus = s.lineHeight > 1.25f, canPlus = s.lineHeight < 2.4f) }
    Item("页边距") { Stepper("${s.marginDp}", { set { it.copy(marginDp = it.marginDp - 4) } }, { set { it.copy(marginDp = it.marginDp + 4) } }, canMinus = s.marginDp > 8, canPlus = s.marginDp < 64) }
    Item("段距") { Segments(listOf(0f to "无", 0.35f to "适中", 0.8f to "宽"), s.paragraphGap, Modifier.fillMaxWidth()) { v -> set { it.copy(paragraphGap = v) } } }
    Item("英文字体") { Segments(listOf(EnFont.LITERATA to "Literata", EnFont.SERIF to "衬线", EnFont.SANS to "无衬线"), s.enFont, Modifier.fillMaxWidth()) { v -> set { it.copy(enFont = v) } } }
    Item("中文字体") { Segments(listOf(ZhFont.SONG to "宋体", ZhFont.KAI to "楷体", ZhFont.HEI to "黑体"), s.zhFont, Modifier.fillMaxWidth()) { v -> set { it.copy(zhFont = v) } } }
    Item("翻页方式") { Segments(listOf(PageTurn.SLIDE to "左右翻页", PageTurn.SCROLL to "上下滚动"), s.pageTurn, Modifier.fillMaxWidth()) { v -> set { it.copy(pageTurn = v) } } }
    Item(if (Platform.touch) "平板横屏" else "宽窗口") { Segments(listOf(WideLayout.TWO_PAGES to "双页", WideLayout.ONE_PAGE to "单页"), s.wide, Modifier.fillMaxWidth()) { v -> set { it.copy(wide = v) } } }
    if (Platform.touch) Item("亮度") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            InkSlider(if (s.brightness < 0) 0.5f else s.brightness, { v -> set { it.copy(brightness = v) } }, Modifier.weight(1f), range = 0.01f..1f)
            val auto = s.brightness < 0
            Text(
                "跟随系统", Modifier.padding(start = 8.dp).clip(RoundedCornerShape(8.dp)).background(if (auto) p.sunken else Color.Transparent)
                    .clickable { set { it.copy(brightness = if (auto) 0.5f else -1f) } }.padding(horizontal = 10.dp, vertical = 12.dp),
                style = MaterialTheme.typography.labelMedium, color = if (auto) p.ink else p.soft,
            )
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Toggle("首行缩进", s.indent, Modifier.weight(1f)) { v -> set { it.copy(indent = v) } }
        Toggle("两端对齐", s.justify, Modifier.weight(1f)) { v -> set { it.copy(justify = v) } }
    }
}

@Composable
private fun Toggle(label: String, on: Boolean, modifier: Modifier, onChange: (Boolean) -> Unit) {
    val p = LocalPalette.current
    Row(
        modifier.clip(RoundedCornerShape(12.dp)).border(1.dp, if (on) p.ink else p.line, RoundedCornerShape(12.dp)).clickable(role = Role.Checkbox) { onChange(!on) }.heightIn(min = 46.dp).padding(horizontal = 14.dp)
            .semantics { contentDescription = label + if (on) "，已开启" else "，已关闭" },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
    ) {
        if (on) { Glyph(Icons.Check, size = 16.dp); Spacer(Modifier.width(6.dp)) }
        Text(label, style = MaterialTheme.typography.labelLarge, color = if (on) p.ink else p.soft)
    }
}

@Composable
internal fun TimerSheet(guard: GuardView, onFinish: () -> Unit, onClose: () -> Unit) {
    val app = LocalContext.current.applicationContext as App
    val s by app.settings.flow.collectAsState()
    SheetFrame(onClose) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Text("阅读定时", Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.titleLarge)
            TimerControls(s.timer) { app.guard.configure(it) }
            if (guard.enabled) {
                Text("这一轮读了${minutes(guard.usedMs).spaced()}，还可以读 ${clock(guard.leftMs)}", Modifier.padding(horizontal = 16.dp, vertical = 12.dp), style = MaterialTheme.typography.bodyMedium, color = LocalPalette.current.soft)
                LineButton("现在就休息", Modifier.padding(horizontal = 16.dp).fillMaxWidth(), icon = Icons.Coffee) { onFinish(); onClose() }
            }
        }
    }
}
