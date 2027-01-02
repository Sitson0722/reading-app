@file:Suppress("UNUSED_PARAMETER")

package android.content

import android.content.res.AssetManager
import android.database.Cursor
import android.net.Uri
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions

/** 共用代码只通过 Context 拿目录、资源和设置，桌面上按 XDG 规范落到用户目录。 */
open class Context {
    open val applicationContext: Context get() = this
    val assets by lazy { AssetManager(File(System.getProperty("duiye.assets"))) }
    val contentResolver = ContentResolver()
    val filesDir: File by lazy { xdg("XDG_DATA_HOME", ".local/share") }
    val cacheDir: File by lazy { xdg("XDG_CACHE_HOME", ".cache") }
    val configDir: File by lazy { xdg("XDG_CONFIG_HOME", ".config") }

    private val prefs = HashMap<String, SharedPreferences>()
    fun getSharedPreferences(name: String, mode: Int): SharedPreferences = synchronized(prefs) { prefs.getOrPut(name) { SharedPreferences(File(configDir, "$name.json")) } }

    private fun xdg(env: String, fallback: String): File {
        val base = System.getenv(env)?.takeIf { it.startsWith("/") }?.let(::File) ?: File(home, fallback)
        return File(base, "duiye").also { d ->
            d.mkdirs()
            runCatching { Files.setPosixFilePermissions(d.toPath(), PosixFilePermissions.fromString("rwx------")) }
        }
    }

    companion object { const val MODE_PRIVATE = 0 }
}

/** 以 HOME 为准；Java 的 user.home 取自系统登记，两者可能不同。 */
val home: String get() = System.getenv("HOME")?.takeIf { it.startsWith("/") } ?: System.getProperty("user.home")

/** 先写临时文件再改名，中途断电也不会留下半个文件。 */
fun replaceFile(f: File, text: String) {
    val dir: Path = f.absoluteFile.parentFile.toPath()
    val tmp = Files.createTempFile(dir, f.name, ".tmp") // 默认只有本人可读写
    try {
        Files.writeString(tmp, text)
        Files.move(tmp, f.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally {
        Files.deleteIfExists(tmp)
    }
}

class SharedPreferences(private val file: File) {
    private var map: Map<String, JsonPrimitive> = runCatching {
        (Json.parseToJsonElement(file.readText()) as JsonObject).mapValues { it.value as JsonPrimitive }
    }.getOrDefault(emptyMap())

    @Synchronized fun contains(k: String) = k in map
    @Synchronized fun getString(k: String, def: String?): String? = map[k]?.content ?: def
    @Synchronized fun getBoolean(k: String, def: Boolean) = map[k]?.content?.toBooleanStrictOrNull() ?: def
    fun edit() = Editor()

    inner class Editor {
        private val put = HashMap<String, JsonPrimitive?>()
        fun putString(k: String, v: String) = apply { put[k] = JsonPrimitive(v) }
        fun putBoolean(k: String, v: Boolean) = apply { put[k] = JsonPrimitive(v) }
        fun remove(k: String) = apply { put[k] = null }
        fun apply() = synchronized(this@SharedPreferences) {
            val m = LinkedHashMap(map)
            for ((k, v) in put) if (v == null) m.remove(k) else m[k] = v
            map = m
            runCatching { replaceFile(file, JsonObject(m).toString()) }.onFailure { System.err.println("无法保存 $file: $it") }
            Unit
        }
    }
}

class ContentResolver {
    fun openInputStream(u: Uri): InputStream? = runCatching { u.file.inputStream() }.getOrNull()
    fun openOutputStream(u: Uri): OutputStream? = u.file.outputStream()
    fun query(u: Uri, cols: Array<String>, where: String?, args: Array<String>?, order: String?): Cursor? = null
}

class ContentValues {
    val map = LinkedHashMap<String, Any?>()
    fun put(k: String, v: String?) { map[k] = v }
    fun put(k: String, v: Int) { map[k] = v }
    fun put(k: String, v: Long) { map[k] = v }
}
