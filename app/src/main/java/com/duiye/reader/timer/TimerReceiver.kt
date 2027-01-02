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
import com.duiye.reader.App
import com.duiye.reader.MainActivity
import com.duiye.reader.R

/** 用系统闹钟和通知实现提醒，应用退出后也能到点触发。 */
class SystemAlarm(private val context: Context) : Alarm {
    private val am get() = context.getSystemService(AlarmManager::class.java)
    private val nm get() = context.getSystemService(NotificationManager::class.java)

    private fun intent() = PendingIntent.getBroadcast(
        context, 1, Intent(context, TimerReceiver::class.java).setAction(ACTION_READY), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    override fun set(at: Long) {
        if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent())
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent())
    }

    override fun cancel() = am.cancel(intent())

    override fun dismiss() = nm.cancel(NOTE_ID)

    override fun post(sessionMin: Int) {
        channel()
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
            .setContentText((if (book != null) "《${book.title}》等着你，" else "") + "这一轮可以读 $sessionMin 分钟")
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_REMINDER)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setShowWhen(true)
            .build()
        nm.notify(NOTE_ID, n)
    }

    private fun channel() = nm.createNotificationChannel(
        NotificationChannel(CHANNEL, "可以阅读提醒", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "休息时间结束、可以再次阅读时提醒"
            enableVibration(true)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
    )

    companion object {
        const val CHANNEL = "ready"
        const val NOTE_ID = 7
        const val ACTION_READY = "com.duiye.reader.READY"
    }
}

/** 闹钟到点、开机、应用更新、改系统时间后都走这里。 */
class TimerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as App
        when (intent.action) {
            SystemAlarm.ACTION_READY -> {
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
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_TIME_CHANGED -> app.guard.catchUp()
        }
    }
}
