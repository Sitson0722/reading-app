package com.duiye.reader.platform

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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.duiye.reader.App
import com.duiye.reader.ui.*
import com.duiye.reader.ui.Icons

/** 需要时申请通知权限。 */
@Composable
fun rememberNotifyPermission(): () -> Unit {
    val context = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    return {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}

/** 通知相关的检查：权限没开就直接说明并给出入口。 */
@Composable
fun Reminders(app: App) {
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
