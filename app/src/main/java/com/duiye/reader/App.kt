package com.duiye.reader

import com.duiye.reader.timer.SystemAlarm
import com.duiye.reader.reader.ReaderKey
import android.app.Application
import android.icu.text.Transliterator
import android.os.Build
import androidx.profileinstaller.ProfileInstaller
import com.duiye.reader.ai.AiConfig
import com.duiye.reader.ai.DeepSeek
import com.duiye.reader.core.Aligner
import com.duiye.reader.core.HanFold
import com.duiye.reader.core.Hyphenator
import com.duiye.reader.core.Lexicon
import com.duiye.reader.data.Db
import com.duiye.reader.data.Library
import com.duiye.reader.data.SettingsStore
import com.duiye.reader.timer.ReadingGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineStart

/** 进程级单例都挂在这里。 */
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

    /** 当前阅读页的翻页函数，供音量键和方向键使用。 */
    var pageKeys: ((Int) -> Unit)? = null

    /** 阅读页的快捷动作，供键盘使用。 */
    var readerKeys: ((ReaderKey) -> Unit)? = null

    private val lexiconAsync = scope.async(Dispatchers.IO, CoroutineStart.LAZY) { Lexicon(assets.open("dict.tsv.gz")) }
    suspend fun lexicon(): Lexicon = lexiconAsync.await()

    val hyphenator: Hyphenator by lazy { assets.open("hyph-en.txt").bufferedReader().useLines { Hyphenator(it) } }

    override fun onCreate() {
        super.onCreate()
        settings = SettingsStore(this)
        db = Db(this)
        library = Library(this) { lexicon() }
        ai = DeepSeek { AiConfig(settings.value.apiBase, settings.apiKey, settings.value.apiModel) }
        guard = ReadingGuard(this, settings, SystemAlarm(this))
        if (Build.VERSION.SDK_INT >= 29) {
            // 繁体中文版也能用简体词典对齐
            val t by lazy { runCatching { Transliterator.getInstance("Traditional-Simplified") }.getOrNull() }
            Aligner.simplifier = HanFold { c -> t?.transliterate(c) ?: c }
        }
        launchIo {
            library.load()
            val sp = getSharedPreferences("state", MODE_PRIVATE)
            if (!sp.getBoolean("sample", false)) {
                runCatching { library.installSample() }
                sp.edit().putBoolean("sample", true).apply()
            }
            db.refresh()
            // 侧载安装没有应用商店代为编译，自己写入基线配置，冷启动和翻页更顺
            runCatching { ProfileInstaller.writeProfile(this@App) }
        }
    }

    fun launchIo(block: suspend CoroutineScope.() -> Unit) = scope.launch(Dispatchers.IO, block = block)
}
