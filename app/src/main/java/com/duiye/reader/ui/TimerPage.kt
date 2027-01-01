package com.duiye.reader.ui

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings as Sys
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.duiye.reader.App
import com.duiye.reader.data.TimerConfig
import com.duiye.reader.timer.GuardView
import com.duiye.reader.timer.ReadingGuard
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay

private val sessionSteps = listOf(1, 3, 5, 10, 15, 20, 25, 30, 40, 50, 60, 75, 90, 120, 150, 180)
private val restSteps = listOf(1, 3, 5, 10, 15, 20, 30, 45, 60, 90, 120, 180, 240, 360, 480, 720, 1440)

private fun span(min: Int) = when {
    min < 60 -> "$min 分钟"
    min % 60 == 0 -> "${min / 60} 小时"
    else -> "${min / 60} 小时 ${min % 60} 分"
}

/** 定时的全部选项；阅读页的面板与“定时”页共用。 */
@Composable
fun TimerControls(c: TimerConfig, onChange: (TimerConfig) -> Unit) {
    val context = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val apply: (TimerConfig) -> Unit = { n ->
        if (n.enabled && n.notify && Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
        onChange(n)
    }
    var edit by remember { mutableIntStateOf(0) }
    Column {
        SwitchRow("限制阅读时长", "到时间自动停下，休息够了才能再读", c.enabled) { apply(c.copy(enabled = it)) }
        Hairline(Modifier.padding(horizontal = 16.dp))
        MinuteRow("每次最多读", c.sessionMin, sessionSteps, c.enabled, { edit = 1 }) { apply(c.copy(sessionMin = it)) }
        MinuteRow("读完至少休息", c.restMin, restSteps, c.enabled, { edit = 2 }) { apply(c.copy(restMin = it)) }
        Hairline(Modifier.padding(horizontal = 16.dp))
        SwitchRow("可以再读时通知我", "从上次阅读结束算起，休息够了就弹出通知", c.notify, c.enabled) { apply(c.copy(notify = it)) }
        SwitchRow("严格模式", "休息期间不能提前开始", c.strict, c.enabled) { apply(c.copy(strict = it)) }
    }
    if (edit != 0) NumberDialog(if (edit == 1) "每次最多读多少分钟" else "至少休息多少分钟", if (edit == 1) c.sessionMin else c.restMin, { edit = 0 }) { v ->
        apply(if (edit == 1) c.copy(sessionMin = v) else c.copy(restMin = v))
        edit = 0
    }
}

@Composable
private fun MinuteRow(title: String, v: Int, steps: List<Int>, enabled: Boolean, onEdit: () -> Unit, onChange: (Int) -> Unit) {
    SettingRow(title, "点数字可以直接输入", enabled = enabled) {
        Stepper(
            span(v), { steps.lastOrNull { it < v }?.let(onChange) }, { steps.firstOrNull { it > v }?.let(onChange) },
            canMinus = enabled && v > steps.first(), canPlus = enabled && v < steps.last(), onValue = if (enabled) onEdit else null,
        )
    }
}

@Composable
private fun NumberDialog(title: String, value: Int, onClose: () -> Unit, onDone: (Int) -> Unit) {
    // 打开时全选，直接输入就替换原来的数字
    var t by remember { mutableStateOf(TextFieldValue("$value", TextRange(0, "$value".length))) }
    val n = t.text.toIntOrNull()
    val ok = n != null && n in 1..2880
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    AlertDialog(
        onClose, title = { Text(title, style = MaterialTheme.typography.titleLarge) },
        text = {
            OutlinedTextField(
                t, { v -> v.text.filter(Char::isDigit).take(4).let { t = if (it == v.text) v else TextFieldValue(it, TextRange(it.length)) } }, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true, suffix = { Text("分钟") }, isError = !ok,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions { if (ok) onDone(n) }, supportingText = { Text("1 到 2880 分钟（两天）") },
            )
        },
        confirmButton = { TextButton({ if (ok) onDone(n) }, enabled = ok) { Text("确定") } },
        dismissButton = { TextButton(onClose) { Text("取消") } },
        containerColor = LocalPalette.current.surface,
    )
}

/** “今天 21:05”“明天 08:30”。 */
fun whenText(t: Long): String {
    val a = Calendar.getInstance()
    val b = Calendar.getInstance().apply { timeInMillis = t }
    val hm = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(t))
    val same = a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR) && a.get(Calendar.YEAR) == b.get(Calendar.YEAR)
    if (same) return hm
    a.add(Calendar.DAY_OF_YEAR, 1)
    return if (a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)) "明天 $hm" else SimpleDateFormat("M 月 d 日 HH:mm", Locale.CHINA).format(Date(t))
}

@Composable
fun TimerPage(app: App) {
    val p = LocalPalette.current
    val s by app.settings.flow.collectAsState()
    val g by app.guard.view.collectAsState()
    val stats by app.db.stats.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { app.guard.refresh(); now = System.currentTimeMillis(); delay(1000) } }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
        PageTitle("定时")
        Column(Modifier.padding(horizontal = 16.dp)) {
            Panel {
                Column(Modifier.padding(20.dp)) {
                    Status(g, now)
                    Row(Modifier.padding(top = 18.dp)) {
                        Stat("今天", minutes(stats.todayMs), Modifier.weight(1f))
                        Stat("近 7 天", minutes(stats.weekMs), Modifier.weight(1f))
                    }
                    if (stats.todayMs > 0) Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Dot(p.en); Text("英文 ${minutes(stats.todayEnMs)}", Modifier.padding(start = 6.dp, end = 16.dp), style = MaterialTheme.typography.bodySmall, color = p.soft)
                        Dot(p.zh); Text("中文 ${minutes(stats.todayZhMs)}", Modifier.padding(start = 6.dp), style = MaterialTheme.typography.bodySmall, color = p.soft)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Panel { TimerControls(s.timer) { app.guard.configure(it) } }
            if (s.timer.enabled && s.timer.notify) Reminders(app)
            Text(
                "中途离开时不清零：休息不到规定时间就回来，接着用剩下的时长；离开满规定时间，就算新的一轮。",
                Modifier.padding(horizontal = 4.dp, vertical = 14.dp), style = MaterialTheme.typography.bodySmall, color = p.soft,
            )
        }
    }
}

@Composable
private fun Status(g: GuardView, now: Long) {
    val p = LocalPalette.current
    val (big, small) = when {
        !g.enabled -> "不限时" to "打开下面的开关，就会按你定的时长提醒休息"
        g.locked -> clock((g.lockedUntil - now).coerceAtLeast(0)) to "休息中，${whenText(g.lockedUntil)} 可以继续"
        else -> clock(g.leftMs) to if (g.usedMs > 0) "这一轮还能读的时间" else "现在可以开始新的一轮"
    }
    Text(big, fontFamily = if (g.enabled) LocalLatin.current else LocalSerif.current, fontWeight = FontWeight.Normal, fontSize = 40.sp, lineHeight = 50.sp)
    Text(small, style = MaterialTheme.typography.bodyMedium, color = p.soft)
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier) = Column(modifier) {
    Text(label, style = MaterialTheme.typography.bodySmall, color = LocalPalette.current.soft)
    Text(value, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.titleMedium)
}

/** 通知相关的检查：权限没开就直接说明并给出入口。 */
@Composable
private fun Reminders(app: App) {
    val context = LocalContext.current
    val nm = context.getSystemService(NotificationManager::class.java)
    var on by remember { mutableStateOf(nm.areNotificationsEnabled()) }
    LifecycleResumeEffect(Unit) { on = nm.areNotificationsEnabled(); onPauseOrDispose { } }
    var sent by remember { mutableStateOf(false) }
    Spacer(Modifier.height(12.dp))
    Panel {
        if (!on) SettingRow("通知权限没有打开", "打开后才能在可以再读时提醒你", onClick = {
            context.startActivity(Intent(Sys.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Sys.EXTRA_APP_PACKAGE, context.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }) { Text("去打开", style = MaterialTheme.typography.labelLarge, color = LocalPalette.current.warn) }
        else SettingRow("发一条测试通知", if (sent) "已发送，请看通知栏" else "看看提醒长什么样", onClick = { app.guard.post(); sent = true }) { Glyph(Icons.Bell, tint = LocalPalette.current.soft) }
        Hairline(Modifier.padding(horizontal = 16.dp))
        SettingRow("收不到提醒？", "小米、华为、OPPO、vivo 等手机请允许本应用自启动，并把省电策略设为不限制", onClick = {
            context.startActivity(Intent(Sys.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }) { Glyph(Icons.External, tint = LocalPalette.current.soft, size = 18.dp) }
    }
}
