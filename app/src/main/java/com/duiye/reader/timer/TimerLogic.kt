package com.duiye.reader.timer

import kotlinx.serialization.Serializable

/** 需要持久化的计时状态。时间都用墙上时钟毫秒。 */
@Serializable
data class TimerState(
    /** 本轮已读时长 */
    val usedMs: Long = 0,
    /** 最近一次还在阅读的时刻 */
    val lastReadAt: Long = 0,
    /** 不为 0 表示正在休息，到此刻解锁 */
    val lockedUntil: Long = 0,
)

/**
 * 计时规则（纯函数，便于测试）：
 *  - 一“轮”阅读的总时长不超过 maxMs；中途离开不清零，回来接着用剩下的时间；
 *  - 离开满 restMs 就算休息够了，开启新的一轮；
 *  - 用完时长（或主动结束）后锁定，从最后阅读时刻起满 restMs 才解锁。
 */
object TimerLogic {
    /** 按当前时间推进状态：到点解锁、休息够了清零。 */
    fun settle(s: TimerState, now: Long, restMs: Long): TimerState = when {
        s.usedMs == 0L && s.lockedUntil == 0L -> s
        // 系统时间被往回调：把最近阅读时刻拉回现在，锁定不会无限延长
        now < s.lastReadAt -> settle(s.copy(lastReadAt = now, lockedUntil = if (s.lockedUntil > 0) now + restMs else 0), now, restMs)
        s.lockedUntil in 1..now -> TimerState()
        s.lockedUntil == 0L && now - s.lastReadAt >= restMs -> TimerState()
        else -> s
    }

    fun tick(s: TimerState, now: Long, deltaMs: Long, maxMs: Long, restMs: Long): TimerState {
        val used = s.usedMs + deltaMs
        return TimerState(used, now, if (used >= maxMs) now + restMs else 0)
    }

    fun finish(s: TimerState, now: Long, restMs: Long): TimerState {
        val last = if (s.lastReadAt == 0L) now else minOf(now, s.lastReadAt)
        return s.copy(lastReadAt = last, lockedUntil = last + restMs)
    }

    /** 到 now 时是否已经休息够、可以开始新的一轮。 */
    fun rested(s: TimerState, now: Long, restMs: Long): Boolean = settle(s, now, restMs).let { it.usedMs == 0L && it.lockedUntil == 0L }

    /** 何时该提醒“又可以读了”；不需要提醒时为 null。 */
    fun notifyAt(s: TimerState, restMs: Long): Long? = when {
        s.lockedUntil > 0 -> s.lockedUntil
        s.usedMs >= 30_000 -> s.lastReadAt + restMs
        else -> null
    }
}
