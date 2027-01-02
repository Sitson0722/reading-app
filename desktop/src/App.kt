package com.duiye.reader

import android.app.Application
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import com.duiye.reader.ai.AiConfig
import com.duiye.reader.ai.DeepSeek
import com.duiye.reader.core.Aligner
import com.duiye.reader.core.HanFold
import com.duiye.reader.core.Hyphenator
import com.duiye.reader.core.Lexicon
import com.duiye.reader.data.Db
import com.duiye.reader.data.Library
import com.duiye.reader.data.SettingsStore
import com.duiye.reader.platform.DesktopAlarm
import com.duiye.reader.platform.Platform
import com.duiye.reader.reader.ReaderKey
import com.duiye.reader.timer.ReadingGuard
import kotlinx.coroutines.*

/** 桌面版的进程级单例，与安卓端同名同形。 */
class App : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    lateinit var settings: SettingsStore
        private set
    lateinit var library: Library
        private set
    lateinit var db: Db
        private set
    lateinit var guard: ReadingGuard
        private set
    lateinit var ai: DeepSeek
        private set
    private lateinit var alarm: DesktopAlarm

    /** 当前阅读页的翻页函数与快捷动作；有面板挡着时 readerKeys 为空。 */
    var pageKeys: ((Int) -> Unit)? = null
    var readerKeys: ((ReaderKey) -> Unit)? = null

    private val lexiconAsync = scope.async(Dispatchers.IO, CoroutineStart.LAZY) { Lexicon(assets.open("dict.tsv.gz")) }
    suspend fun lexicon(): Lexicon = lexiconAsync.await()

    val hyphenator: Hyphenator by lazy { assets.open("hyph-en.txt").bufferedReader().useLines { Hyphenator(it) } }

    override fun onCreate() {
        Platform.bundled = FontFamily(Font("fonts/NotoSerifSC.otf", assets))
        settings = SettingsStore(this)
        db = Db(this)
        library = Library(this) { lexicon() }
        ai = DeepSeek { AiConfig(settings.value.apiBase, settings.apiKey, settings.value.apiModel) }
        alarm = DesktopAlarm(this)
        guard = ReadingGuard(this, settings, alarm)
        // 繁体中文版也能用简体词典对齐
        val simple by lazy { javaClass.getResourceAsStream("/t2s.txt")!!.bufferedReader().readText().lines().filter { it.length == 2 }.associate { it[0] to it[1].toString() } }
        Aligner.simplifier = HanFold { c -> c.firstOrNull()?.let { simple[it] } ?: c }
        launchIo {
            // 上次异常退出可能留下导入用的临时文件
            cacheDir.listFiles()?.forEach { if (it.name.startsWith("import") || it.name.startsWith("img-")) it.deleteRecursively() }
            library.load()
            val sp = getSharedPreferences("state", MODE_PRIVATE)
            if (!sp.getBoolean("sample", false)) {
                runCatching { library.installSample() }.onSuccess { sp.edit().putBoolean("sample", true).apply() }
            }
            db.refresh()
            alarm.reset()
            guard.refresh()
            guard.schedule()
        }
    }

    fun launchIo(block: suspend CoroutineScope.() -> Unit) = scope.launch(Dispatchers.IO, block = block)

    /** 关窗后把还在保存的进度写完再退出。 */
    fun finish() {
        runBlocking { withTimeoutOrNull(4_000) { scope.coroutineContext.job.children.filter { it.isActive }.toList().joinAll() } }
        alarm.close()
    }
}
