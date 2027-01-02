package com.duiye.reader.reader

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.util.VelocityTracker
import kotlin.math.abs

/** 阅读区手势的回调。 */
interface ReaderTouch {
    fun down(at: Offset)
    /** 该处单击无需等待第二击（翻页区），立即生效。 */
    fun instant(at: Offset): Boolean
    fun tap(at: Offset)
    fun doubleTap(at: Offset)
    /** 返回 true 表示接管后续拖动（扩选词语）。 */
    fun longPress(at: Offset): Boolean
    fun longDrag(at: Offset)
    fun longEnd()
    fun dragStart()
    fun drag(dx: Float)
    fun dragEnd(velocity: Float)
}

/**
 * 单击、双击、长按扩选、横向拖动四合一。
 * paged=false 时（滚动模式）不处理拖动，留给列表自己滚。
 */
suspend fun PointerInputScope.readerGestures(paged: Boolean, touch: ReaderTouch) = awaitEachGesture {
    val down = anyDown()
    touch.down(down.position)
    if (currentEvent.buttons.isSecondaryPressed && !currentEvent.buttons.isPrimaryPressed) {
        // 鼠标右键：不用等，直接当作长按
        if (touch.longPress(down.position)) touch.longEnd()
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            e.changes.forEach { it.consume() }
            if (e.changes.none { it.pressed }) break
        }
        return@awaitEachGesture
    }
    val slop = viewConfiguration.touchSlop
    val tracker = VelocityTracker()
    tracker.addPosition(down.uptimeMillis, down.position)
    var moved = false
    var dragging = false
    var up = false
    try {
        withTimeout(viewConfiguration.longPressTimeoutMillis.coerceAtMost(420)) {
            while (true) {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                if (e.changes.size > 1) { moved = true; return@withTimeout }
                val c = e.changes.firstOrNull { it.id == down.id } ?: run { moved = true; return@withTimeout }
                tracker.addPosition(c.uptimeMillis, c.position)
                if (c.changedToUp()) { up = true; return@withTimeout }
                val d = c.position - down.position
                if (abs(d.x) > slop || abs(d.y) > slop) {
                    moved = true
                    dragging = paged && abs(d.x) > abs(d.y) * 0.8f
                    return@withTimeout
                }
            }
        }
    } catch (_: PointerEventTimeoutCancellationException) {
        // 长按
        if (touch.longPress(down.position)) {
            while (true) {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                val c = e.changes.firstOrNull { it.id == down.id } ?: break
                val end = c.changedToUp()
                if (!end) touch.longDrag(c.position)
                e.changes.forEach { it.consume() }
                if (end) break
            }
            touch.longEnd()
        } else {
            while (true) {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                if (e.changes.none { it.pressed }) break
            }
        }
        return@awaitEachGesture
    }
    if (dragging) {
        touch.dragStart()
        var last = down.position
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            val c = e.changes.firstOrNull { it.id == down.id }
            if (c == null) { touch.dragEnd(0f); break }
            tracker.addPosition(c.uptimeMillis, c.position)
            if (c.changedToUp()) { c.consume(); touch.dragEnd(tracker.calculateVelocity().x); break }
            touch.drag(c.position.x - last.x)
            last = c.position
            c.consume()
        }
        return@awaitEachGesture
    }
    if (!up || moved) {
        // 滚动或多指：等全部抬起再接受下一次手势
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            if (e.changes.none { it.pressed }) break
        }
        return@awaitEachGesture
    }
    if (touch.instant(down.position)) { touch.tap(down.position); return@awaitEachGesture }
    val second = try {
        withTimeout(260L) { anyDown() }
    } catch (_: PointerEventTimeoutCancellationException) {
        null
    }
    if (second == null) { touch.tap(down.position); return@awaitEachGesture }
    while (true) {
        val e = awaitPointerEvent(PointerEventPass.Initial)
        e.changes.forEach { it.consume() }
        if (e.changes.none { it.pressed }) break
    }
    if ((second.position - down.position).getDistance() < slop * 8) touch.doubleTap(second.position) else touch.tap(second.position)
}

/** 第一次按下，鼠标左右键都算（桌面上的 awaitFirstDown 只认左键）；其余按键不理会。 */
private suspend fun AwaitPointerEventScope.anyDown(): PointerInputChange {
    while (true) {
        val e = awaitPointerEvent(PointerEventPass.Initial)
        val c = e.changes.first()
        if (e.changes.all { it.changedToDownIgnoreConsumed() } && (c.type != PointerType.Mouse || e.buttons.isPrimaryPressed || e.buttons.isSecondaryPressed)) return c
    }
}

/** 鼠标滚轮翻页：一格翻一页；触控板连续滚动时按时间节流，不会一下翻过好几页。 */
suspend fun PointerInputScope.wheelTurns(turn: (Int) -> Unit) = awaitPointerEventScope {
    var last = 0L
    while (true) {
        val e = awaitPointerEvent()
        if (e.type != PointerEventType.Scroll) continue
        val c = e.changes.firstOrNull() ?: continue
        val d = if (abs(c.scrollDelta.y) >= abs(c.scrollDelta.x)) c.scrollDelta.y else c.scrollDelta.x
        c.consume()
        if (d == 0f || c.uptimeMillis - last < 220) continue
        last = c.uptimeMillis
        turn(if (d > 0) 1 else -1)
    }
}
