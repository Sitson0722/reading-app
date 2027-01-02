package android.os

import java.io.File

object SystemClock {
    /** 单调时钟，含睡眠时间（System.nanoTime 在 Linux 上不含）。 */
    fun elapsedRealtime(): Long =
        runCatching { (File("/proc/uptime").readText().substringBefore(' ').toDouble() * 1000).toLong() }.getOrElse { System.nanoTime() / 1_000_000 }
}
