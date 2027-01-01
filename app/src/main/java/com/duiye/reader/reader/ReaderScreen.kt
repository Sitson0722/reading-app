package com.duiye.reader.reader

import android.app.Activity
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.duiye.reader.App
import com.duiye.reader.core.Lang
import com.duiye.reader.data.OpenBook
import com.duiye.reader.data.PageTurn
import com.duiye.reader.data.Settings
import com.duiye.reader.data.ThemeMode
import com.duiye.reader.data.WideLayout
import com.duiye.reader.timer.GuardView
import com.duiye.reader.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun ReaderScreen(model: ReaderModel, onBack: () -> Unit, onOpenSettings: () -> Unit, onBookInfo: () -> Unit) {
    val app = LocalContext.current.applicationContext as App
    val settings by app.settings.flow.collectAsState()
    val dark = isDark(settings.theme)
    val paper = paperOf(if (dark) settings.paperNight else settings.paperDay)
    AppTheme(paper.palette) {
        Box(Modifier.fillMaxSize().background(paper.bg)) {
            val book = model.book
            val guard by app.guard.view.collectAsState()
            when {
                model.failed -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("这本书打不开了，文件可能已损坏", color = paper.dim)
                    Spacer(Modifier.height(16.dp))
                    LineButton("返回书架", onClick = onBack)
                }
                guard.locked -> {
                    SystemBars(visible = true, darkIcons = !paper.dark)
                    LaunchedEffect(Unit) { model.stopClock(); model.dismissCards() }
                    RestScreen(guard, settings.timer.strict, onUnlock = { app.guard.unlock() }, onBack = onBack)
                }
                book != null -> ReaderBody(model, book, settings, paper, guard, onBack, onOpenSettings, onBookInfo)
            }
        }
    }
}

/** 隐藏或显示系统栏；离开时恢复。 */
@Composable
fun SystemBars(visible: Boolean, darkIcons: Boolean) {
    val view = LocalView.current
    val window = (view.context as? Activity)?.window ?: return
    val ctl = remember(view) { WindowCompat.getInsetsController(window, view) }
    LaunchedEffect(visible, darkIcons) {
        ctl.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        ctl.isAppearanceLightStatusBars = darkIcons
        ctl.isAppearanceLightNavigationBars = darkIcons
        if (visible) ctl.show(WindowInsetsCompat.Type.systemBars()) else ctl.hide(WindowInsetsCompat.Type.systemBars())
    }
    DisposableEffect(Unit) { onDispose { ctl.show(WindowInsetsCompat.Type.systemBars()) } }
}

@Composable
private fun ReadingWindow(settings: Settings) {
    val window = (LocalView.current.context as? Activity)?.window ?: return
    DisposableEffect(settings.keepScreenOn) {
        if (settings.keepScreenOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    DisposableEffect(settings.brightness) {
        window.attributes = window.attributes.apply { screenBrightness = if (settings.brightness < 0) -1f else settings.brightness.coerceIn(0.01f, 1f) }
        onDispose { window.attributes = window.attributes.apply { screenBrightness = -1f } }
    }
}

enum class Sheet { NONE, TOC, STYLE, TIMER }

@Composable
private fun ReaderBody(
    model: ReaderModel, book: OpenBook, settings: Settings, paper: Paper, guard: GuardView,
    onBack: () -> Unit, onOpenSettings: () -> Unit, onBookInfo: () -> Unit,
) {
    val app = LocalContext.current.applicationContext as App
    val p = LocalPalette.current
    var chrome by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf(Sheet.NONE) }
    val words by app.db.words.collectAsState()
    val metas by app.library.books.collectAsState()
    val meta = metas.firstOrNull { it.id == book.meta.id } ?: book.meta

    SystemBars(visible = chrome || sheet != Sheet.NONE, darkIcons = !paper.dark)
    ReadingWindow(settings)

    // 计时：只有阅读页在前台时才走
    LifecycleResumeEffect(Unit) {
        app.guard.resume()
        model.startClock()
        onPauseOrDispose { app.guard.pause(); model.stopClock() }
    }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) { owner.repeatOnLifecycle(Lifecycle.State.RESUMED) { while (true) { delay(1000); app.guard.tick() } } }
    val warnNow = guard.enabled && guard.leftMs in 1..60_000 && settings.timer.sessionMin > 2
    LaunchedEffect(warnNow) { if (warnNow) model.toast = "还剩 1 分钟，读完这一段就休息吧" }

    BackHandler { if (model.cardOpen) model.dismissCards() else if (chrome) chrome = false else onBack() }

    val looked = remember(words, settings.markLooked) {
        if (settings.markLooked) words.filter { it.bookId == book.meta.id }.map { it.word.lowercase() }.filterNot { it in Plain }.toHashSet() else HashSet()
    }
    val draw = remember(paper, looked) {
        DrawStyle(paper.ink.toArgb(), paper.dim.toArgb(), p.en.toArgb(), p.en.copy(alpha = 0.45f).toArgb(), looked, paper.dark)
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val cut = WindowInsets.displayCutout.asPaddingValues()
        val wide = maxWidth >= 720.dp && maxWidth > maxHeight
        // 平板上按比例放宽页边距
        val roomy = if (minOf(maxWidth, maxHeight) >= 600.dp) 1.6f else 1f
        val margin = (settings.marginDp * roomy).dp.coerceAtMost(maxWidth / 6)
        // 版心：单栏不超过约 38 个汉字宽，平板竖屏不至于一行太长
        val maxText = (settings.fontSp * 36).dp
        val topPad = maxOf(cut.calculateTopPadding(), 12.dp) + 30.dp
        val bottomPad = 48.dp
        val sidePad = maxOf(
            cut.calculateLeftPadding(androidx.compose.ui.unit.LayoutDirection.Ltr),
            cut.calculateRightPadding(androidx.compose.ui.unit.LayoutDirection.Ltr),
        )
        val availW = maxWidth - sidePad * 2
        val twoPages = wide && settings.wide == WideLayout.TWO_PAGES && settings.pageTurn == PageTurn.SLIDE && !model.parallel
        val gutter = if (twoPages) maxOf(56.dp, margin * 2) else 0.dp
        val colW: Dp = if (twoPages) minOf((availW - margin * 2 - gutter) / 2, maxText) else minOf(availW - margin * 2, maxText)
        val areaH = maxHeight - topPad - bottomPad
        val frame = with(density) { Frame(colW.roundToPx(), areaH.roundToPx(), density.density, density.fontScale) }
        val left = with(density) { ((maxWidth - (if (twoPages) colW * 2 + gutter else colW)) / 2).toPx() }
        val top = with(density) { topPad.toPx() }
        val fullW = with(density) { maxWidth.toPx() }
        val fullH = with(density) { maxHeight.toPx() }

        val parallelW = minOf(availW - margin * 2, if (wide) maxText * 2 + 40.dp else maxText)

        // 换语言、换模式时新内容从淡到浓，位置不动
        val fade = remember(model.lang, model.parallel) { Animatable(0.1f) }
        LaunchedEffect(fade) { fade.animateTo(1f, tween(240)) }

        val env = ReadEnv(
            model, book, settings, frame, draw, left, top, fullW, fullH, with(density) { gutter.toPx() }, if (twoPages) 2 else 1,
            toggleChrome = { chrome = !chrome }, chromeOpen = { chrome }, p,
        )
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = fade.value }) {
            when {
                model.parallel -> ParallelView(env, wide, topPad, bottomPad, parallelW)
                settings.pageTurn == PageTurn.SLIDE -> PagedView(env)
                else -> ScrollView(env, topPad, bottomPad)
            }
        }

        // 页眉、页脚
        val ed = book.edition(model.lang)!!
        val ch = ed.chapterAt(model.anchor.block)
        val headPad = maxOf(if (model.parallel) (maxWidth - parallelW) / 2 else with(density) { left.toDp() }, 16.dp)
        Row(Modifier.fillMaxWidth().padding(start = headPad, end = headPad, top = topPad - 27.dp).height(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(ed.chapters[ch].title, Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = p.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (guard.enabled) "还可读 ${clock(guard.leftMs)}" else rememberClock(), Modifier.padding(start = 12.dp),
                style = MaterialTheme.typography.labelSmall, color = if (warnNow) p.warn else p.soft,
            )
        }
        Footer(model, settings, headPad, Modifier.align(Alignment.BottomCenter))

        // 菜单
        AnimatedVisibility(chrome, enter = slideInVertically { -it } + fadeIn(), exit = slideOutVertically { -it } + fadeOut()) {
            TopChrome(model, book, meta, onBack, onBookInfo)
        }
        AnimatedVisibility(chrome, Modifier.align(Alignment.BottomCenter), enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
            BottomChrome(model, book, paper, guard, { sheet = it; chrome = false }, { model.setParallelMode(!model.parallel); chrome = false }) { app.settings.update { s -> s.copy(theme = if (paper.dark) ThemeMode.LIGHT else ThemeMode.DARK) } }
        }

        LookupLayer(model, wide, topPad, onOpenSettings)

        // 提示
        val msg = model.toast
        AnimatedVisibility(msg != null, Modifier.align(Alignment.BottomCenter).padding(bottom = 72.dp), enter = fadeIn(), exit = fadeOut()) {
            var keep by remember { mutableStateOf("") }
            if (msg != null) keep = msg
            Text(
                keep, Modifier.padding(horizontal = 32.dp).clip(RoundedCornerShape(10.dp)).background(p.ink).padding(horizontal = 16.dp, vertical = 10.dp),
                style = MaterialTheme.typography.bodyMedium, color = p.bg,
            )
        }
        LaunchedEffect(msg) { if (msg != null) { delay(2600); if (model.toast == msg) model.toast = null } }

        if (!settings.seenGuide) Guide(book.meta.both, settings) { app.settings.update { it.copy(seenGuide = true) } }
    }

    when (sheet) {
        Sheet.TOC -> TocSheet(model, book, meta) { sheet = Sheet.NONE }
        Sheet.STYLE -> StyleSheet(settings, paper) { sheet = Sheet.NONE }
        Sheet.TIMER -> TimerSheet(guard, onFinish = { app.guard.finish() }) { sheet = Sheet.NONE }
        Sheet.NONE -> Unit
    }
}

class ReadEnv(
    val model: ReaderModel, val book: OpenBook, val settings: Settings, val frame: Frame, val draw: DrawStyle,
    val left: Float, val top: Float, val fullW: Float, val fullH: Float, val gutter: Float, val columns: Int,
    val toggleChrome: () -> Unit, val chromeOpen: () -> Boolean, val palette: Palette,
) {
    fun marks(l: Lang, flashAlpha: Float): List<Mark> = buildList {
        val f = model.flash
        if (f != null && f.lang == l && flashAlpha > 0f) add(Mark(f.from.block, f.from.char, f.to.char, palette.lang(l).copy(alpha = 0.2f * flashAlpha).toArgb()))
        val s = model.selection
        if (s != null && s.lang == l) add(Mark(s.block, s.start, s.end, palette.lang(l).copy(alpha = 0.26f).toArgb()))
    }
}

@Composable
internal fun flashAlpha(model: ReaderModel): Float {
    val f = model.flash ?: return 0f
    val a = remember(f) { Animatable(1f) }
    LaunchedEffect(f) { delay(900); a.animateTo(0f, tween(900)); model.clearFlash(f) }
    return a.value
}

/** 太常见的虚词，查过也不划线，否则满页都是。 */
private val Plain = ("a an the and or but nor so yet if as at by for from in into of off on onto out over to up upon with without than then that this these those there here " +
    "i me my you your he him his she her it its we us our they them their who whom whose which what when where why how be am is are was were been being do does did done " +
    "have has had having will would shall should can could may might must not no all any some such one only very just now too more most much many").split(' ').toSet()

/** 插图异步解码，完成后触发重绘。 */
@Composable
internal fun rememberImages(env: ReadEnv, names: List<String>): (String) -> android.graphics.Bitmap? {
    var tick by remember { mutableIntStateOf(0) }
    val images = env.model.images
    LaunchedEffect(names) {
        for (n in names) if (images?.get(n) == null) { withContext(Dispatchers.IO) { images?.load(n, env.frame.width) }; tick++ }
    }
    return remember(tick, images) { { n: String -> images?.get(n) } }
}

