package com.duiye.reader

import com.duiye.reader.timer.TimerLogic
import com.duiye.reader.timer.TimerState
import org.junit.Assert.*
import org.junit.Test

class TimerTest {
    private val min = 60_000L
    private val max = 20 * min
    private val rest = 60 * min
    private val t0 = 1_800_000_000_000L

    private fun read(s: TimerState, from: Long, ms: Long): TimerState {
        var x = TimerLogic.settle(s, from, rest)
        var t = from
        while (t < from + ms && x.lockedUntil == 0L) { t += 1000; x = TimerLogic.tick(x, t, 1000, max, rest) }
        return x
    }

    @Test
    fun locksAfterMaxAndUnlocksAfterRest() {
        val s = read(TimerState(), t0, 30 * min)
        assertEquals(max, s.usedMs)
        assertEquals(t0 + max + rest, s.lockedUntil)
        assertEquals(s, TimerLogic.settle(s, s.lockedUntil - 1, rest))
        assertEquals(TimerState(), TimerLogic.settle(s, s.lockedUntil, rest))
        assertEquals(s.lockedUntil, TimerLogic.notifyAt(s, rest))
    }

    @Test
    fun shortBreakKeepsRemainingTime() {
        val a = read(TimerState(), t0, 15 * min)
        assertEquals(0L, a.lockedUntil)
        val b = read(a, t0 + 25 * min, 10 * min)
        assertEquals(t0 + 30 * min + rest, b.lockedUntil)
    }

    @Test
    fun longBreakStartsNewRound() {
        val a = read(TimerState(), t0, 15 * min)
        assertEquals(t0 + 15 * min + rest, TimerLogic.notifyAt(a, rest))
        assertEquals(0L, TimerLogic.settle(a, t0 + 15 * min + rest, rest).usedMs)
        assertEquals(15 * min, TimerLogic.settle(a, t0 + 15 * min + rest - 1, rest).usedMs)
    }

    @Test
    fun finishEarlyLocksFromLastRead() {
        val a = read(TimerState(), t0, 5 * min)
        val f = TimerLogic.finish(a, t0 + 6 * min, rest)
        assertEquals(t0 + 5 * min + rest, f.lockedUntil)
    }

    @Test
    fun clockMovedBackDoesNotLockForever() {
        val s = read(TimerState(), t0, 30 * min)
        val back = t0 - 24 * 60 * min
        val r = TimerLogic.settle(s, back, rest)
        assertEquals(back + rest, r.lockedUntil)
    }

    /** 闹钟响时人可能还在读，不能当成休息够了。 */
    @Test
    fun stillReadingIsNotRested() {
        val s = read(TimerState(), t0, 5 * min)
        val now = t0 + 5 * min
        assertFalse(TimerLogic.rested(s, now, rest))
        assertFalse(TimerLogic.rested(s, now + rest - 1, rest))
        assertTrue(TimerLogic.rested(s, now + rest, rest))
        val locked = TimerLogic.finish(s, now, rest)
        assertFalse(TimerLogic.rested(locked, locked.lockedUntil - 1, rest))
        assertTrue(TimerLogic.rested(locked, locked.lockedUntil, rest))
    }
}
