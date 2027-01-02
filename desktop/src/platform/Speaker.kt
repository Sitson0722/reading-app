package com.duiye.reader.platform

import android.content.Context

/** 朗读，用 Ubuntu 自带的语音服务。 */
object Speaker {
    private var last: Process? = null

    fun say(context: Context, text: String) {
        last?.destroy()
        last = when {
            Sys.has("spd-say") -> { Sys.start("spd-say", "-C"); Sys.start("spd-say", "-w", "-l", "en", "-r", "-15", "--", text) }
            Sys.has("espeak-ng") -> Sys.start("espeak-ng", "-v", "en-us", "-s", "150", "--", text)
            else -> null
        }
        if (last == null) Notice.text = "系统没有语音服务。在终端运行 sudo apt install speech-dispatcher 后就能朗读"
    }
}
