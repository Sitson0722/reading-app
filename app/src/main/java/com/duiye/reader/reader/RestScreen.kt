package com.duiye.reader.reader

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.duiye.reader.App
import com.duiye.reader.timer.GuardView
import com.duiye.reader.ui.*
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 休息中：倒计时，到点自动回到正文。 */
@Composable
internal fun RestScreen(guard: GuardView, strict: Boolean, onUnlock: () -> Unit, onBack: () -> Unit) {
    val p = LocalPalette.current
    val app = LocalContext.current.applicationContext as App
    val stats by app.db.stats.collectAsState()
    val settings by app.settings.flow.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); app.guard.refresh(); delay(500) } }
    val left = (guard.lockedUntil - now).coerceAtLeast(0)
    val at = remember(guard.lockedUntil) { SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(guard.lockedUntil)) }

    Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.Center) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(32.dp).widthIn(max = 360.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(228.dp), contentAlignment = Alignment.Center) {
                val done = if (guard.restMs > 0) 1f - left.toFloat() / guard.restMs else 1f
                Canvas(Modifier.fillMaxSize().padding(6.dp)) {
                    val w = 5.dp.toPx()
                    drawCircle(p.line, style = Stroke(w))
                    drawArc(p.ink, -90f, 360f * done.coerceIn(0f, 1f), false, Offset.Zero, Size(size.width, size.height), style = Stroke(w, cap = StrokeCap.Round))
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("休息中", style = MaterialTheme.typography.titleSmall, color = p.soft)
                    Text(clock(left), fontFamily = LocalLatin.current, fontWeight = FontWeight.Normal, fontSize = if (left >= 3_600_000) 42.sp else 52.sp, lineHeight = 64.sp)
                    Text("$at 可以继续", style = MaterialTheme.typography.bodyMedium, color = p.soft)
                }
            }
            Text("这一轮读完了", Modifier.padding(top = 28.dp), style = MaterialTheme.typography.titleLarge)
            Text(
                "今天一共读了${minutes(stats.todayMs).spaced()}。起来走走，看看远处" + if (settings.timer.notify) "，到点会通知你。" else "。",
                Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyLarge, color = p.soft, textAlign = TextAlign.Center,
            )
            SolidButton("回书架", Modifier.padding(top = 28.dp).fillMaxWidth(), onClick = onBack)
            if (!strict) HoldButton("按住 3 秒，提前开始", onUnlock)
        }
    }
}

/** 需要持续按住才触发，避免随手就跳过休息。 */
@Composable
private fun HoldButton(text: String, onDone: () -> Unit) {
    val p = LocalPalette.current
    val k = remember { Animatable(0f) }
    val done by rememberUpdatedState(onDone)
    Box(
        Modifier.padding(top = 10.dp).fillMaxWidth().height(48.dp).clip(RoundedCornerShape(12.dp)).drawBehind { drawRect(p.sunken, size = Size(size.width * k.value, size.height)) }
            .semantics { onLongClick(text) { done(); true } }
            .pointerInput(Unit) {
                coroutineScope {
                    awaitEachGesture {
                        awaitFirstDown()
                        val job = launch { k.animateTo(1f, tween((3000 * (1 - k.value)).toInt(), easing = LinearEasing)); done() }
                        waitForUpOrCancellation()
                        job.cancel()
                        launch { k.animateTo(0f, tween(250)) }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) { Text(text, style = MaterialTheme.typography.labelLarge, color = p.soft) }
}
