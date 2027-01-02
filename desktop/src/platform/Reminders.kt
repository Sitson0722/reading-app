package com.duiye.reader.platform

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.duiye.reader.App
import com.duiye.reader.timer.Alarm
import com.duiye.reader.ui.*
import com.duiye.reader.ui.Icons
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** 桌面通知不需要申请权限。 */
@Composable
fun rememberNotifyPermission(): () -> Unit = {}

@Composable
fun Reminders(app: App) {
    var sent by remember { mutableStateOf(false) }
    Spacer(Modifier.height(12.dp))
    Panel {
        if (!Sys.has("notify-send")) SettingRow("系统缺少通知组件", "在终端运行 sudo apt install libnotify-bin，之后才能弹出提醒") { Glyph(Icons.Warn, tint = LocalPalette.current.warn) }
        else SettingRow("发一条测试通知", if (sent) "已发送。没看到的话，检查系统是否开了勿扰模式" else "看看提醒长什么样", onClick = { app.guard.post(); sent = true }) { Glyph(Icons.Bell, tint = LocalPalette.current.soft) }
    }
}

/**
 * 到点提醒交给 systemd 的用户定时器，所以把应用关掉也会提醒。
 * 没有 systemd 用户会话的环境里，退而用一个后台等待的小进程。
 */
class DesktopAlarm(private val app: App) : Alarm {
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "alarm").apply { isDaemon = true } }
    private val script = File(System.getProperty("duiye.remind") ?: "pkg/duiye-remind").absolutePath
    private val pidFile = File(app.cacheDir, "remind.pid")
    @Volatile private var wanted: Long? = null
    private var active: Long? = null

    private fun args(min: Int): Array<String> {
        val books = app.library.books.value
        val b = books.firstOrNull { it.readAt > 0 } ?: books.firstOrNull()
        return arrayOf(script, "可以继续读书了", (if (b != null) "《${b.title}》等着你，" else "") + "这一轮可以读 $min 分钟", b?.id.orEmpty())
    }

    override fun set(at: Long) { wanted = at; worker.execute { sync() } }
    override fun cancel() { wanted = null; worker.execute { sync() } }

    /** 只按最新的要求做一次：连续改设置、反复切窗口时不会堆积进程。 */
    private fun sync() {
        val at = wanted
        if (at == active) return
        clear()
        active = at
        if (at == null || at <= System.currentTimeMillis()) return
        val cmd = args(app.settings.value.timer.sessionMin)
        // 进位到整秒，不早到
        val t = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneOffset.UTC).format(Instant.ofEpochSecond((at + 999) / 1000)) + " UTC"
        val ok = Sys.has("systemd-run") && Sys.run("systemd-run", "--user", "--quiet", "--collect", "--unit=$UNIT", "--on-calendar=$t", "--timer-property=AccuracySec=1s", *cmd) != null
        if (!ok) Sys.start("setsid", "sh", "-c", "sleep \"$1\"; shift; exec \"$@\"", "sh", ((at - System.currentTimeMillis()) / 1000 + 1).toString(), *cmd)?.let { p -> runCatching { pidFile.writeText("${p.pid()}") } }
    }

    private fun clear() {
        if (Sys.has("systemctl")) Sys.run("systemctl", "--user", "stop", "$UNIT.timer")
        // 确认那个进程确实是我们的，再结束它和它的子进程
        runCatching { pidFile.takeIf { it.exists() }?.readText()?.trim()?.toLong() }.getOrNull()?.let { pid ->
            ProcessHandle.of(pid).ifPresent { h -> if (File("/proc/$pid/cmdline").readText().contains(script)) { h.descendants().forEach { it.destroy() }; h.destroy() } }
            pidFile.delete()
        }
    }

    override fun post(sessionMin: Int) { Sys.start(*args(sessionMin)) }
    override fun dismiss() = Unit

    /** 退出前等排队的设置做完。 */
    fun close() { worker.shutdown(); worker.awaitTermination(6, TimeUnit.SECONDS) }

    /** 上次关机前没用完的定时，启动时先清掉再由 guard 重排。 */
    fun reset() = worker.execute { clear(); active = null }

    private companion object { const val UNIT = "duiye-remind" }
}
