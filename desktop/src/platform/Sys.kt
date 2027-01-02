package com.duiye.reader.platform

import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** 调用系统自带的小工具。参数逐个传递，不经过 shell。 */
object Sys {
    private val found = ConcurrentHashMap<String, Boolean>()
    fun has(cmd: String) = found.getOrPut(cmd) { System.getenv("PATH").orEmpty().split(':').any { it.isNotEmpty() && File(it, cmd).canExecute() } }

    private fun builder(cmd: List<String>) = ProcessBuilder(cmd).apply {
        // 打包后的启动器会设置这些变量，不能传给系统程序
        environment().keys.removeAll { it == "LD_LIBRARY_PATH" || it.startsWith("_JPACKAGE") }
        redirectError(ProcessBuilder.Redirect.DISCARD)
    }

    /** 运行并取回输出；失败或超时为 null。timeout 为 0 表示一直等（等用户操作）。 */
    fun run(vararg cmd: String, timeout: Long = 5): String? = runCatching {
        val p = builder(cmd.toList()).start()
        p.outputStream.close()
        if (timeout > 0) thread(isDaemon = true) { if (!p.waitFor(timeout, TimeUnit.SECONDS)) p.destroy() }
        val out = p.inputStream.bufferedReader().readText()
        out.takeIf { p.waitFor() == 0 }
    }.getOrNull()

    /** 启动后不管。 */
    fun start(vararg cmd: String): Process? = runCatching {
        builder(cmd.toList()).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectInput(ProcessBuilder.Redirect.from(File("/dev/null"))).start()
    }.getOrNull()
}

/** 打开、保存文件的对话框。优先用 Ubuntu 自带的 zenity，外观与系统一致。 */
object Files {
    private const val KINDS = "*.epub *.mobi *.azw3 *.azw *.txt *.html *.htm *.xhtml"

    fun open(): List<File> {
        if (Sys.has("zenity")) {
            val out = Sys.run(
                "zenity", "--file-selection", "--multiple", "--separator=\n", "--title=选择英文版和中文版", "--file-filter=电子书 | " + KINDS + " " + KINDS.uppercase(), "--file-filter=所有文件 | *", timeout = 0,
            ) ?: return emptyList()
            return out.lines().filter { it.isNotBlank() }.map(::File)
        }
        val d = FileDialog(null as Frame?, "选择英文版和中文版", FileDialog.LOAD).apply { isMultipleMode = true; isVisible = true }
        return d.files.toList()
    }

    fun save(name: String): File? {
        if (Sys.has("zenity")) {
            val out = Sys.run("zenity", "--file-selection", "--save", "--confirm-overwrite", "--title=保存", "--filename=" + File(android.content.home, name).path, timeout = 0) ?: return null
            return out.trimEnd('\n').takeIf { it.isNotBlank() }?.let(::File)
        }
        val d = FileDialog(null as Frame?, "保存", FileDialog.SAVE).apply { file = name; isVisible = true }
        return d.file?.let { File(d.directory, it) }
    }
}
