package com.duiye.reader.data

import com.duiye.reader.platform.KeyVault
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

val AppJson = Json { ignoreUnknownKeys = true; encodeDefaults = false; explicitNulls = false }

enum class PageTurn { SLIDE, SCROLL }
enum class WideLayout { TWO_PAGES, ONE_PAGE }
enum class LookupGesture { LONG_PRESS, TAP }
enum class ThemeMode { SYSTEM, LIGHT, DARK }
enum class EnFont { LITERATA, SERIF, SANS }
enum class ZhFont { SONG, KAI, HEI }

@Serializable
data class TimerConfig(
    val enabled: Boolean = false,
    val sessionMin: Int = 20,
    val restMin: Int = 60,
    /** 可以再次阅读时发通知 */
    val notify: Boolean = true,
    /** 严格模式：休息期间不能提前解锁 */
    val strict: Boolean = false,
)

@Serializable
data class Settings(
    val fontSp: Float = 19f,
    val lineHeight: Float = 1.65f,
    val marginDp: Int = 24,
    val paragraphGap: Float = 0.35f,
    val indent: Boolean = true,
    val justify: Boolean = true,
    val enFont: EnFont = EnFont.LITERATA,
    val zhFont: ZhFont = ZhFont.SONG,
    /** 日间、夜间各自的纸张 */
    val paperDay: String = "paper",
    val paperNight: String = "night",
    val theme: ThemeMode = ThemeMode.SYSTEM,
    /** 阅读页亮度，负数为跟随系统 */
    val brightness: Float = -1f,
    val pageTurn: PageTurn = PageTurn.SLIDE,
    val wide: WideLayout = WideLayout.TWO_PAGES,
    val lookup: LookupGesture = LookupGesture.LONG_PRESS,
    val volumeKeys: Boolean = true,
    val keepScreenOn: Boolean = true,
    /** 阅读页上常驻的语言切换钮 */
    val floatingSwitch: Boolean = true,
    /** 正文里给查过的词加下划线 */
    val markLooked: Boolean = true,
    val timer: TimerConfig = TimerConfig(),
    val apiBase: String = "https://api.deepseek.com",
    val apiModel: String = "",
    val seenGuide: Boolean = false,
)

class SettingsStore(context: Context) {
    private val sp = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val vault = KeyVault(context)
    private val _flow = MutableStateFlow(load())
    val flow: StateFlow<Settings> = _flow
    val value: Settings get() = _flow.value

    private val _hasKey = MutableStateFlow(vault.has)
    val hasKey: StateFlow<Boolean> = _hasKey

    private fun load(): Settings = sp.getString("json", null)
        ?.let { runCatching { AppJson.decodeFromString<Settings>(it) }.getOrNull() } ?: Settings()

    @Synchronized
    fun update(f: (Settings) -> Settings) {
        val v = f(_flow.value)
        _flow.value = v
        sp.edit().putString("json", AppJson.encodeToString(Settings.serializer(), v)).apply()
    }

    var apiKey: String
        get() = vault.read()
        set(v) {
            val t = v.trim()
            vault.write(t)
            _hasKey.value = t.isNotEmpty()
        }
}
