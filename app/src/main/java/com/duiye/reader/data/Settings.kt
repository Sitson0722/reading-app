package com.duiye.reader.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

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
    private val secret = context.getSharedPreferences("secret", Context.MODE_PRIVATE)
    private val _flow = MutableStateFlow(load())
    val flow: StateFlow<Settings> = _flow
    val value: Settings get() = _flow.value

    private val _hasKey = MutableStateFlow(secret.contains("k"))
    val hasKey: StateFlow<Boolean> = _hasKey

    private fun load(): Settings = sp.getString("json", null)
        ?.let { runCatching { AppJson.decodeFromString<Settings>(it) }.getOrNull() } ?: Settings()

    @Synchronized
    fun update(f: (Settings) -> Settings) {
        val v = f(_flow.value)
        _flow.value = v
        sp.edit().putString("json", AppJson.encodeToString(Settings.serializer(), v)).apply()
    }

    // ---- API Key：用系统密钥库里的 AES 密钥加密后再落盘 ----

    private fun aes(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey("duiye", null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder("duiye", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build()
            )
        }.generateKey()
    }

    var apiKey: String
        get() {
            val v = secret.getString("k", null) ?: return ""
            return runCatching {
                val (iv, data) = v.split(':').map { Base64.decode(it, Base64.NO_WRAP) }
                val c = Cipher.getInstance("AES/GCM/NoPadding")
                c.init(Cipher.DECRYPT_MODE, aes(), GCMParameterSpec(128, iv))
                String(c.doFinal(data))
            }.getOrDefault("")
        }
        set(v) {
            val t = v.trim()
            if (t.isEmpty()) secret.edit().remove("k").apply() else {
                val c = Cipher.getInstance("AES/GCM/NoPadding")
                c.init(Cipher.ENCRYPT_MODE, aes())
                val b64 = { b: ByteArray -> Base64.encodeToString(b, Base64.NO_WRAP) }
                secret.edit().putString("k", b64(c.iv) + ":" + b64(c.doFinal(t.toByteArray()))).apply()
            }
            _hasKey.value = t.isNotEmpty()
        }
}
