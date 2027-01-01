package com.duiye.reader

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.duiye.reader.data.PageTurn
import com.duiye.reader.reader.ReaderModel
import com.duiye.reader.reader.ReaderScreen
import com.duiye.reader.reader.SystemBars
import com.duiye.reader.ui.*
import com.duiye.reader.ui.Icons

/** 随 Activity 存活的页面状态：打开的书、进行中的导入。 */
class Holder : ViewModel() {
    private val stores = HashMap<String, Pair<String, ViewModelStore>>()
    val inbox = mutableStateListOf<Uri>()
    var openRequest by mutableStateOf<String?>(null)
    var importId by mutableIntStateOf(0)

    /** 同一类页面只留一个实例，键变了就换新的。 */
    fun <T : ViewModel> get(kind: String, key: String, type: Class<T>, make: () -> T): T {
        val old = stores[kind]
        if (old != null && old.first != key) old.second.clear()
        val store = (if (old?.first == key) old else (key to ViewModelStore()).also { stores[kind] = it }).second
        return ViewModelProvider(store, object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <V : ViewModel> create(modelClass: Class<V>): V = make() as V
        })[type]
    }

    fun drop(kind: String) { stores.remove(kind)?.second?.clear() }

    override fun onCleared() { stores.values.forEach { it.second.clear() } }
}

class MainActivity : ComponentActivity() {
    private val holder by lazy { ViewModelProvider(this)[Holder::class.java] }
    private val app get() = application as App

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        if (savedInstanceState == null) receive(intent)
        setContent { Root(app, holder) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receive(intent)
    }

    private fun receive(i: Intent) {
        i.getStringExtra(EXTRA_BOOK)?.let { holder.openRequest = it; return }
        @Suppress("DEPRECATION")
        val uris = when (i.action) {
            Intent.ACTION_VIEW -> listOfNotNull(i.data)
            Intent.ACTION_SEND -> listOfNotNull(i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
            Intent.ACTION_SEND_MULTIPLE -> i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
            else -> emptyList()
        }
        // 只接收别的应用授权过来的内容，避免被诱导读取本应用的私有文件
        holder.inbox.addAll(uris.filter { it.scheme == "content" && it.authority?.startsWith(packageName) != true })
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val turn = app.pageKeys
        if (turn != null) {
            val dir = when (e.keyCode) {
                KeyEvent.KEYCODE_VOLUME_DOWN -> if (app.settings.value.volumeKeys) 1 else 0
                KeyEvent.KEYCODE_VOLUME_UP -> if (app.settings.value.volumeKeys) -1 else 0
                KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_SPACE -> 1
                KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_DPAD_LEFT -> -1
                else -> 0
            }
            if (dir != 0 && currentFocus?.onCheckIsTextEditor() != true) {
                if (e.action == KeyEvent.ACTION_DOWN) turn(dir)
                return true
            }
        }
        return super.dispatchKeyEvent(e)
    }

    companion object {
        const val EXTRA_BOOK = "book"
    }
}

private class Tab(val id: String, val label: String, val icon: ImageVector)

private val tabs = listOf(Tab("library", "书架", Icons.Library), Tab("words", "生词", Icons.Words), Tab("timer", "定时", Icons.Timer), Tab("settings", "设置", Icons.Settings))

private val stackSaver = listSaver<SnapshotStateList<String>, String>({ it.toList() }, { it.toMutableStateList() })

@Composable
private fun Root(app: App, holder: Holder) {
    val settings by app.settings.flow.collectAsState()
    val dark = isDark(settings.theme)
    val palette = if (dark) DarkPalette else LightPalette
    // 简单的页面栈：首项是主页，其余为“种类:参数”
    val stack = rememberSaveable(saver = stackSaver) { mutableStateListOf("home") }
    var tab by rememberSaveable { mutableStateOf("library") }

    fun pop() {
        if (stack.size <= 1) return
        when (stack.removeAt(stack.size - 1).substringBefore(':')) {
            "reader" -> if (stack.none { it.startsWith("reader") }) holder.drop("reader")
            "import" -> holder.drop("import")
        }
    }
    fun push(s: String) { if (stack.last() != s) stack.add(s) }
    fun read(id: String) {
        if (stack.last() == "reader:$id") return
        // 清掉中间页面，返回键直接到书架；书可能刚补了语言或重新对齐，重新载入
        holder.drop("reader")
        while (stack.size > 1) stack.removeAt(stack.size - 1)
        holder.drop("import")
        stack.add("reader:$id")
    }
    fun import(target: String?) { holder.importId++; push("import:${target.orEmpty()}#${holder.importId}") }

    val books by app.library.books.collectAsState()
    val loaded by app.library.loaded.collectAsState()
    LaunchedEffect(holder.openRequest, loaded) {
        val id = holder.openRequest ?: return@LaunchedEffect
        if (!loaded) return@LaunchedEffect
        holder.openRequest = null
        if (books.any { it.id == id }) read(id)
    }
    LaunchedEffect(holder.inbox.size) { if (holder.inbox.isNotEmpty() && !stack.last().startsWith("import")) import(null) }

    BackHandler(stack.size > 1) { pop() }
    BackHandler(stack.size == 1 && tab != "library") { tab = "library" }

    AppTheme(palette) {
        val top = stack.last()
        val inReader = top.startsWith("reader")
        if (!inReader) SystemBars(true, !dark)
        AnimatedContent(top, Modifier.fillMaxSize().background(palette.bg), transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(90)) }, label = "page") { s ->
            val kind = s.substringBefore(':')
            val arg = s.substringAfter(':', "").substringBefore('#')
            when (kind) {
                "home" -> Home(app, tab, { tab = it }, ::read, { import(null) }, { push("info:$it") }, ::push)
                "reader" -> {
                    val m = remember(s) { holder.get("reader", arg, ReaderModel::class.java) { ReaderModel(app, arg) } }
                    ReaderScreen(m, onBack = ::pop, onOpenSettings = { push("key") }, onBookInfo = { push("info:$arg") })
                }
                else -> Page {
                    when (kind) {
                        "import" -> {
                            val m = remember(s) { holder.get("import", s, ImportModel::class.java) { ImportModel(app, arg.ifEmpty { null }) } }
                            LaunchedEffect(holder.inbox.size) { if (holder.inbox.isNotEmpty()) { m.add(holder.inbox.toList()); holder.inbox.clear() } }
                            ImportPage(m, ::pop, ::read, { pop(); push("info:$it") }) { push("prompt") }
                        }
                        "info" -> InfoPage(app, arg, {
                            pop()
                            // 在阅读页里把书删了，就一路退回书架
                            if (app.library.meta(arg) == null) while (stack.size > 1) pop()
                        }, ::read, { import(it) }) { holder.drop("reader") }
                        "key" -> KeyPage(app, ::pop)
                        "style" -> StylePage(app, ::pop)
                        "help" -> HelpPage(::pop)
                        "prompt" -> PromptPage(app, ::pop)
                        "licences" -> LicencePage(app, ::pop)
                    }
                }
            }
        }
    }
}

/** 二级页面：内容限宽居中，避免平板上一行拉得过长。 */
@Composable
private fun Page(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().background(LocalPalette.current.bg).safeDrawingPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.widthIn(max = 680.dp).fillMaxSize()) { content() }
    }
}

@Composable
private fun Home(app: App, tab: String, onTab: (String) -> Unit, read: (String) -> Unit, import: () -> Unit, info: (String) -> Unit, push: (String) -> Unit) {
    val p = LocalPalette.current
    BoxWithConstraints(Modifier.fillMaxSize().background(p.bg)) {
        val rail = maxWidth >= 600.dp
        val body: @Composable (Modifier) -> Unit = { mod ->
            Box(mod, contentAlignment = Alignment.TopCenter) {
                Box(Modifier.widthIn(max = if (tab == "library") 1100.dp else 680.dp).fillMaxSize()) {
                    when (tab) {
                        "words" -> WordsPage(app)
                        "timer" -> TimerPage(app)
                        "settings" -> SettingsPage(app, push)
                        else -> LibraryPage(app, read, import, info) { onTab("timer") }
                    }
                }
            }
        }
        if (rail) Row(Modifier.fillMaxSize()) {
            NavigationRail(containerColor = p.surface, windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start)) {
                Spacer(Modifier.weight(1f))
                for (t in tabs) NavigationRailItem(
                    tab == t.id, { onTab(t.id) }, { Icon(t.icon, null, Modifier.size(22.dp)) }, Modifier.padding(vertical = 6.dp), label = { Text(t.label) },
                    colors = NavigationRailItemDefaults.colors(selectedIconColor = p.ink, selectedTextColor = p.ink, indicatorColor = p.sunken, unselectedIconColor = p.soft, unselectedTextColor = p.soft),
                )
                Spacer(Modifier.weight(1f))
            }
            body(Modifier.weight(1f).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.End)).imePadding())
        } else Column(Modifier.fillMaxSize()) {
            body(Modifier.weight(1f).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)))
            NavigationBar(containerColor = p.surface, tonalElevation = 0.dp) {
                for (t in tabs) NavigationBarItem(
                    tab == t.id, { onTab(t.id) }, { Icon(t.icon, null, Modifier.size(22.dp)) }, label = { Text(t.label) },
                    colors = NavigationBarItemDefaults.colors(selectedIconColor = p.ink, selectedTextColor = p.ink, indicatorColor = p.sunken, unselectedIconColor = p.soft, unselectedTextColor = p.soft),
                )
            }
        }
    }
}
