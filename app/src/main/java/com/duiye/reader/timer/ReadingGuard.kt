package com.duiye.reader.timer

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import com.duiye.reader.App
import com.duiye.reader.MainActivity
import com.duiye.reader.R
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

/** 阅读定时：累计本轮时长、到点锁定、休息结束时提醒。 */
class ReadingGuard(private val context: Context, private val settings: SettingsStore) {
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
            cancelAlarm()
            context.getSystemService(NotificationManager::class.java).cancel(NOTE_ID)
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
        cancelAlarm()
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

    private fun alarmIntent() = PendingIntent.getBroadcast(
        context, 1, Intent(context, TimerReceiver::class.java).setAction(ACTION_READY), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun cancelAlarm() = context.getSystemService(AlarmManager::class.java).cancel(alarmIntent())

    fun schedule() {
        cancelAlarm()
        if (!cfg.enabled || !cfg.notify || (reading && state.lockedUntil == 0L)) return
        val at = TimerLogic.notifyAt(state, restMs) ?: return
        if (at <= System.currentTimeMillis()) return
        val am = context.getSystemService(AlarmManager::class.java)
        if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarmIntent())
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarmIntent())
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

    fun post() {
        val nm = context.getSystemService(NotificationManager::class.java)
        channel(nm)
        val app = context.applicationContext as App
        val book = app.library.books.value.firstOrNull { it.readAt > 0 } ?: app.library.books.value.firstOrNull()
        val open = PendingIntent.getActivity(
            context, 2,
            Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra(MainActivity.EXTRA_BOOK, book?.id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notify)
            .setColor(0xFF2B4C7E.toInt())
            .setContentTitle("可以继续读书了")
            .setContentText((if (book != null) "《${book.title}》等着你，" else "") + "这一轮可以读 ${cfg.sessionMin} 分钟")
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_REMINDER)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setShowWhen(true)
            .build()
        nm.notify(NOTE_ID, n)
    }

    companion object {
        const val CHANNEL = "ready"
        const val NOTE_ID = 7
        const val ACTION_READY = "com.duiye.reader.READY"

        fun channel(nm: NotificationManager) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "可以阅读提醒", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "休息时间结束、可以再次阅读时提醒"
                    enableVibration(true)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                }
            )
        }
    }

}

/** 闹钟到点、开机、应用更新、改系统时间后都走这里。 */
class TimerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as App
        when (intent.action) {
            ReadingGuard.ACTION_READY -> {
                val pending = goAsync()
                app.launchIo {
                    try {
                        if (!app.library.loaded.value) app.library.load()
                        app.guard.onAlarm()
                    } finally {
                        pending.finish()
                    }
                }
            }
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_TIME_CHANGED -> {
                app.guard.catchUp()
            }
        }
    }
}
