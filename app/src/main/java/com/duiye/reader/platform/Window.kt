package com.duiye.reader.platform

import android.app.Activity
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.duiye.reader.data.Settings

/** 隐藏或显示系统栏；离开时恢复。 */
@Composable
fun SystemBars(visible: Boolean, darkIcons: Boolean) {
    val view = LocalView.current
    val window = (view.context as? Activity)?.window ?: return
    val ctl = remember(view) { WindowCompat.getInsetsController(window, view) }
    LaunchedEffect(visible, darkIcons) {
        ctl.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        ctl.isAppearanceLightStatusBars = darkIcons
        ctl.isAppearanceLightNavigationBars = darkIcons
        if (visible) ctl.show(WindowInsetsCompat.Type.systemBars()) else ctl.hide(WindowInsetsCompat.Type.systemBars())
    }
    DisposableEffect(Unit) { onDispose { ctl.show(WindowInsetsCompat.Type.systemBars()) } }
}

/** 阅读时的屏幕常亮与亮度。 */
@Composable
fun ReadingWindow(settings: Settings) {
    val window = (LocalView.current.context as? Activity)?.window ?: return
    DisposableEffect(settings.keepScreenOn) {
        if (settings.keepScreenOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    DisposableEffect(settings.brightness) {
        window.attributes = window.attributes.apply { screenBrightness = if (settings.brightness < 0) -1f else settings.brightness.coerceIn(0.01f, 1f) }
        onDispose { window.attributes = window.attributes.apply { screenBrightness = -1f } }
    }
}
