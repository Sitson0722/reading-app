package com.duiye.reader

import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackStack
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.draganddrop.dragData
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.*
import com.duiye.reader.platform.Notice
import com.duiye.reader.platform.Sys
import com.duiye.reader.platform.SystemTheme
import com.duiye.reader.platform.systemDark
import com.duiye.reader.reader.ReaderKey
import com.duiye.reader.ui.DarkPalette
import com.duiye.reader.ui.LightPalette
import com.duiye.reader.ui.isDark
import kotlinx.coroutines.delay
import org.jetbrains.skia.Image
import java.awt.Dimension
import java.awt.GraphicsEnvironment
import java.io.File
import java.net.URI
import java.util.Locale
import kotlin.system.exitProcess

/** duiye [--book 书籍编号] [文件…] */
fun main(args: Array<String>) {
    if ("--version" in args) { println("对页 " + System.getProperty("duiye.version").orEmpty()); return }
    Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
    val app = App()
    // 相对路径以各自启动时的目录为准，交给已开的实例前先换成绝对路径
    val full = args.mapIndexed { i, a -> if (a.startsWith("--") || i > 0 && args[i - 1] == "--book") a else path(a) }
    val single = Single(app.cacheDir)
    if (!single.first()) {
        if (!single.send(full)) System.err.println("对页已经在运行，但没有响应")
        return
    }
    if (GraphicsEnvironment.isHeadless()) { System.err.println("需要在图形桌面里运行"); exitProcess(1) }
    val holder = Holder()
    val raise = mutableIntStateOf(0)
    SystemTheme.watch()
    app.onCreate()
    fun receive(a: List<String>) {
        a.indexOf("--book").takeIf { it >= 0 }?.let { a.getOrNull(it + 1) }?.let { holder.openRequest = it }
        holder.inbox.addAll(a.filterIndexed { i, s -> !s.startsWith("--") && a.getOrNull(i - 1) != "--book" }.map(::File).filter { it.isFile }.map(::Uri))
    }
    receive(full)
    single.listen { a -> java.awt.EventQueue.invokeLater { receive(a); raise.intValue++ } }
    application(exitProcessOnExit = false) { MainWindow(app, holder, raise.intValue, ::exitApplication) }
    app.finish()
    single.release()
    // 图形库偶尔会卡在退出的最后一步，窗口没了进程还在。正常几百毫秒就结束，过几秒还在就强行收掉
    Sys.start("sh", "-c", "sleep 4; kill -9 ${ProcessHandle.current().pid()} 2>/dev/null")
    exitProcess(0)
}

private fun path(a: String): String = (if (a.startsWith("file:")) runCatching { File(URI(a)) }.getOrElse { File(a) } else File(a)).absolutePath

/**
 * 系统设了 125%、200% 这类缩放或放大字体时，Java 多半仍按 100% 画。桌面会把该用的 DPI 告诉程序，
 * 据此补上差的倍数。环境变量 DUIYE_SCALE 可以手动指定总倍数，例如 1.5。
 */
private fun uiScale(): Float {
    val screen = GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration.defaultTransform.scaleX.toFloat()
    val want = System.getenv("DUIYE_SCALE")?.toFloatOrNull()
        ?: (java.awt.Toolkit.getDefaultToolkit().getDesktopProperty("gnome.Xft/DPI") as? Int)?.let { it / 1024f / 96f }
        ?: return 1f
    return (want.coerceIn(1f, 4f) / screen).coerceAtLeast(1f)
}

/** 记住上次的窗口大小与位置；显示器变了就重新居中。 */
private fun restore(app: App, scale: Float): WindowState {
    val v = app.getSharedPreferences("window", Context.MODE_PRIVATE).getString("v", null)?.split(',')?.mapNotNull { it.toIntOrNull() }.orEmpty()
    val screen = GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
    if (v.size != 5) return WindowState(size = DpSize(minOf((1180 * scale).toInt(), screen.width - 40).dp, minOf((820 * scale).toInt(), screen.height - 40).dp), position = WindowPosition(Alignment.Center))
    val (x, y, w, h, max) = v
    val visible = GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.any { it.defaultConfiguration.bounds.contains(x + w / 2, y + 20) }
    return WindowState(
        if (max == 1) WindowPlacement.Maximized else WindowPlacement.Floating, false,
        if (visible) WindowPosition(x.dp, y.dp) else WindowPosition(Alignment.Center), DpSize(w.dp, h.dp),
    )
}

@Composable
private fun MainWindow(app: App, holder: Holder, raise: Int, exit: () -> Unit) {
    val scale = remember { uiScale() }
    val state = remember { restore(app, scale) }
    val icon = remember { BitmapPainter(Image.makeFromEncoded(app.javaClass.getResourceAsStream("/icon.png")!!.readBytes()).toComposeImageBitmap()) }
    // 平时的位置与大小。窗口管理器要过一会儿才给出最终结果，所以等它稳定了再记；最大化、全屏时不记
    var usual by remember { mutableStateOf(state.size to state.position) }
    // 窗口开出来会比要求的小几个像素（标题栏的厚度事先只能估计），存的时候补回去，免得每开一次就缩一点
    var shrunk by remember { mutableStateOf<DpSize?>(null) }
    var full by remember { mutableStateOf(false) }
    LaunchedEffect(state.size, state.position, state.placement) {
        if (state.placement == WindowPlacement.Fullscreen) { full = true; return@LaunchedEffect }
        if (state.placement != WindowPlacement.Floating) return@LaunchedEffect
        delay(400)
        if (full) {
            // 退出全屏后报上来的位置可能不对，放回原处
            full = false
            val (s, p) = usual
            state.size = s
            if (p is WindowPosition.Absolute) state.position = p
        } else {
            if (shrunk == null) shrunk = (usual.first - state.size).takeIf { it.width.value in 0f..40f && it.height.value in 0f..60f } ?: DpSize.Zero
            usual = state.size to state.position
        }
    }
    val close = {
        val (s0, p) = usual
        val s = s0 + (shrunk ?: DpSize.Zero)
        if (s.width.value > 0 && p is WindowPosition.Absolute)
            app.getSharedPreferences("window", Context.MODE_PRIVATE).edit().putString("v", listOf(p.x.value, p.y.value, s.width.value, s.height.value).joinToString(",") { it.toInt().toString() } + "," + (if (state.placement == WindowPlacement.Maximized) 1 else 0)).apply()
        holder.close()
        exit()
    }
    Window(close, state, title = "对页", icon = icon, onPreviewKeyEvent = { tabKey(app, it) }, onKeyEvent = { key(app, holder, state, it, close) }) {
        LaunchedEffect(Unit) { window.minimumSize = Dimension((420 * scale).toInt(), (520 * scale).toInt()) }
        LaunchedEffect(raise) { if (raise > 0) { state.isMinimized = false; window.toFront(); window.requestFocus() } }
        val d = LocalDensity.current
        CompositionLocalProvider(LocalContext provides app, LocalDensity provides Density(d.density * scale, d.fontScale)) { Content(app, holder) }
    }
}

@OptIn(ExperimentalComposeUiApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun Content(app: App, holder: Holder) {
    val settings by app.settings.flow.collectAsState()
    val p = if (isDark(settings.theme)) DarkPalette else LightPalette
    var over by remember { mutableStateOf(false) }
    val drop = remember {
        object : DragAndDropTarget {
            override fun onEntered(event: DragAndDropEvent) { over = true }
            override fun onExited(event: DragAndDropEvent) { over = false }
            override fun onEnded(event: DragAndDropEvent) { over = false }
            override fun onDrop(event: DragAndDropEvent): Boolean {
                over = false
                val files = (event.dragData() as? DragData.FilesList)?.readFiles().orEmpty().mapNotNull { runCatching { File(URI(it)) }.getOrNull() }.filter { it.isFile }
                holder.inbox.addAll(files.map(::Uri))
                return files.isNotEmpty()
            }
        }
    }
    Box(
        Modifier.fillMaxSize().background(p.bg)
            .dragAndDropTarget({ it.dragData() is DragData.FilesList }, drop)
            .pointerInput(Unit) {
                // 鼠标侧键“后退”
                awaitPointerEventScope { while (true) { val e = awaitPointerEvent(PointerEventPass.Initial); if (e.type == PointerEventType.Press && e.button == PointerButton.Back) { e.changes.forEach { it.consume() }; BackStack.back() } } }
            },
    ) {
        Root(app, holder)
        if (over) Box(Modifier.fillMaxSize().background(p.bg.copy(alpha = 0.86f)).padding(24.dp).border(2.dp, p.soft, RoundedCornerShape(20.dp)), contentAlignment = Alignment.Center) {
            Text("松开鼠标，导入这些书", color = p.ink, fontSize = 20.sp)
        }
        val n = Notice.text
        AnimatedVisibility(n != null, Modifier.align(Alignment.BottomCenter).padding(bottom = 40.dp), enter = fadeIn(), exit = fadeOut()) {
            var keep by remember { mutableStateOf("") }
            if (n != null) keep = n
            Text(keep, Modifier.padding(horizontal = 32.dp).clip(RoundedCornerShape(10.dp)).background(p.ink).padding(horizontal = 16.dp, vertical = 10.dp), color = p.bg, fontSize = 14.sp)
        }
        LaunchedEffect(n) { if (n != null) { delay(3000); if (Notice.text == n) Notice.text = null } }
    }
}

/** Tab 平时用来移动焦点，阅读页里改作切换语言，所以要抢在焦点系统之前处理。 */
private fun tabKey(app: App, e: KeyEvent): Boolean {
    val f = app.readerKeys ?: return false
    if (e.key != Key.Tab || e.isCtrlPressed || e.isAltPressed) return false
    if (e.type == KeyEventType.KeyDown) f(ReaderKey.SWITCH)
    return true
}

/** 输入框等控件没有用掉的按键才会到这里。 */
private fun key(app: App, holder: Holder, state: WindowState, e: KeyEvent, close: () -> Unit): Boolean {
    if (e.type != KeyEventType.KeyDown) return false
    if (e.isCtrlPressed) {
        when (e.key) {
            Key.Q, Key.W -> close()
            Key.Equals, Key.Plus, Key.NumPadAdd -> app.readerKeys?.invoke(ReaderKey.BIGGER)
            Key.Minus, Key.NumPadSubtract -> app.readerKeys?.invoke(ReaderKey.SMALLER)
            else -> return false
        }
        return true
    }
    if (e.key == Key.F11) {
        state.placement = if (state.placement == WindowPlacement.Fullscreen) WindowPlacement.Floating else WindowPlacement.Fullscreen
        return true
    }
    if (e.key == Key.Escape || e.isAltPressed && e.key == Key.DirectionLeft) return BackStack.back()
    val act = app.readerKeys
    if (act == null || e.isAltPressed || e.isMetaPressed) return false
    when (e.key) {
        Key.DirectionRight, Key.DirectionDown, Key.PageDown -> app.pageKeys?.invoke(1)
        Key.DirectionLeft, Key.DirectionUp, Key.PageUp -> app.pageKeys?.invoke(-1)
        Key.Spacebar -> app.pageKeys?.invoke(if (e.isShiftPressed) -1 else 1)
        Key.L -> act(ReaderKey.SWITCH)
        Key.P -> act(ReaderKey.PARALLEL)
        Key.T -> act(ReaderKey.TOC)
        Key.S -> act(ReaderKey.STYLE)
        Key.M -> act(ReaderKey.MENU)
        Key.B -> act(ReaderKey.BOOKMARK)
        Key.N -> act(ReaderKey.NIGHT)
        Key.Equals, Key.Plus, Key.NumPadAdd -> act(ReaderKey.BIGGER)
        Key.Minus, Key.NumPadSubtract -> act(ReaderKey.SMALLER)
        else -> return false
    }
    return true
}
