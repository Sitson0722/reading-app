package com.duiye.reader.timer

import android.content.Context
import android.os.SystemClock
import com.duiye.reader.data.AppJson
import com.duiye.reader.data.SettingsStore
import com.duiye.reader.data.TimerConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** 对外展示的计时状态。 */
data class GuardView(
    val enabled: Boolean,
    val usedMs: Long,
    val maxMs: Long,
    val restMs: Long,
    val lockedUntil: Long,
) {
    val locked get() = enabled && lockedUntil > 0
    val leftMs get() = (maxMs - usedMs).coerceAtLeast(0)
}

/** 到点提醒的系统接口，由各平台实现。 */
interface Alarm {
    fun set(at: Long)
    fun cancel()
    /** 发出“可以继续读了”的通知 */
    fun post(sessionMin: Int)
    /** 撤掉已经显示的通知 */
    fun dismiss()
}

/** 阅读定时：累计本轮时长、到点锁定、休息结束时提醒。 */
class ReadingGuard(context: Context, private val settings: SettingsStore, private val alarm: Alarm) {
    private val sp = context.getSharedPreferences("timer", Context.MODE_PRIVATE)
    private var state: TimerState = sp.getString("s", null)?.let { runCatching { AppJson.decodeFromString<TimerState>(it) }.getOrNull() } ?: TimerState()
    private var lastTick = 0L
    private var savedAt = 0L

    /** 阅读页正开着。这时不算休息，不能排提醒。 */
    private var reading = false

    private val _view = MutableStateFlow(view())
    val view: StateFlow<GuardView> = _view

    private val cfg: TimerConfig get() = settings.value.timer
    private val maxMs get() = cfg.sessionMin * 60_000L
    private val restMs get() = cfg.restMin * 60_000L

    private fun view() = GuardView(cfg.enabled, state.usedMs, maxMs, restMs, state.lockedUntil)

    private fun set(s: TimerState, persist: Boolean) {
        state = s
        if (persist) sp.edit().putString("s", AppJson.encodeToString(TimerState.serializer(), s)).apply()
        _view.value = view()
    }

    /** 界面上定期调用：到点自动解锁。 */
    @Synchronized
    fun refresh() {
        if (!cfg.enabled) {
            if (state != TimerState()) set(TimerState(), true) else _view.value = view()
            return
        }
        val s = TimerLogic.settle(state, System.currentTimeMillis(), restMs)
        if (s != state) set(s, true) else _view.value = view()
    }

    /** 开始（或回到）阅读。 */
    @Synchronized
    fun resume() {
        reading = true
        refresh()
        lastTick = SystemClock.elapsedRealtime()
        if (cfg.enabled && state.lockedUntil == 0L) {
            alarm.cancel()
            alarm.dismiss()
        }
    }

    /** 阅读中每秒调用一次。用单调时钟计差，休眠或改系统时间都不会多算。 */
    @Synchronized
    fun tick() {
        val t = SystemClock.elapsedRealtime()
        val d = (t - lastTick).coerceIn(0, 5_000)
        lastTick = t
        if (!cfg.enabled || state.lockedUntil > 0) return
        val s = TimerLogic.tick(state, System.currentTimeMillis(), d, maxMs, restMs)
        val persist = t - savedAt > 10_000 || s.lockedUntil > 0
        if (persist) savedAt = t
        set(s, persist)
        if (s.lockedUntil > 0) schedule()
    }

    @Synchronized
    fun pause() {
        reading = false
        if (!cfg.enabled) return
        set(state, true)
        schedule()
    }

    /** 主动结束本轮，开始休息。 */
    @Synchronized
    fun finish() {
        if (!cfg.enabled) return
        set(TimerLogic.finish(state, System.currentTimeMillis(), restMs), true)
        schedule()
    }

    /** 提前结束休息。 */
    @Synchronized
    fun unlock() {
        set(TimerState(), true)
        alarm.cancel()
    }

    /** 修改设置后重新计算锁定时刻与提醒。 */
    @Synchronized
    fun configure(c: TimerConfig) {
        settings.update { it.copy(timer = c) }
        if (!c.enabled) set(TimerState(), true)
        else if (state.lockedUntil > 0) set(state.copy(lockedUntil = state.lastReadAt + restMs), true)
        refresh()
        schedule()
    }

    // ---------- 提醒 ----------

    fun schedule() {
        alarm.cancel()
        if (!cfg.enabled || !cfg.notify || (reading && state.lockedUntil == 0L)) return
        val at = TimerLogic.notifyAt(state, restMs) ?: return
        if (at <= System.currentTimeMillis()) return
        alarm.set(at)
    }

    /** 关机或应用更新期间闹钟会丢：已经过点就补发提醒，没到点就重新定。 */
    fun catchUp() {
        val waiting = cfg.enabled && state.lockedUntil > 0
        refresh()
        if (waiting && state.lockedUntil == 0L && cfg.notify) post() else schedule()
    }

    /** 闹钟到点：此刻若已可以阅读就发通知。 */
    @Synchronized
    fun onAlarm() {
        if (!cfg.enabled || !cfg.notify || (reading && state.lockedUntil == 0L)) return
        // 某些系统会让闹钟略早到，给两秒余量
        if (!TimerLogic.rested(state, System.currentTimeMillis() + 2_000, restMs)) { schedule(); return }
        set(TimerState(), true)
        post()
    }

    fun post() = alarm.post(cfg.sessionMin)
}
