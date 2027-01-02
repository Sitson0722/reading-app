package com.duiye.reader.platform

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.duiye.reader.data.Settings
import kotlin.concurrent.thread

/** 桌面窗口没有状态栏、导航栏可藏。 */
@Composable
fun SystemBars(visible: Boolean, darkIcons: Boolean) = Unit

/** 阅读时不让屏幕自动熄灭；窗口不在最前面就不管。 */
@Composable
fun ReadingWindow(settings: Settings) {
    if (!settings.keepScreenOn || !Platform.canKeepAwake) return
    LifecycleResumeEffect(Unit) {
        // 随本进程一起结束：tail 盯着应用的进程号，异常退出也不会一直占着
        val p = Sys.start("gnome-session-inhibit", "--app-id", "duiye", "--reason", "正在阅读", "--inhibit", "idle", "tail", "--pid=${ProcessHandle.current().pid()}", "-f", "/dev/null")
        onPauseOrDispose { p?.descendants()?.forEach { it.destroy() }; p?.destroy() }
    }
}

/** 跟随系统的深色模式，切换时立即生效。 */
object SystemTheme {
    private var known by mutableStateOf<Boolean?>(null)
    val dark get() = known

    fun watch() {
        if (!Sys.has("gsettings")) return
        thread(isDaemon = true, name = "theme") {
            fun parse(s: String?) = s?.let { "dark" in it }
            known = parse(Sys.run("gsettings", "get", "org.gnome.desktop.interface", "color-scheme")) ?: return@thread
            val p = runCatching { ProcessBuilder("gsettings", "monitor", "org.gnome.desktop.interface", "color-scheme").redirectError(ProcessBuilder.Redirect.DISCARD).start() }.getOrNull() ?: return@thread
            Runtime.getRuntime().addShutdownHook(Thread { p.destroy() })
            p.inputStream.bufferedReader().forEachLine { known = parse(it) }
        }
    }
}

@Composable
fun systemDark() = SystemTheme.dark ?: isSystemInDarkTheme()
