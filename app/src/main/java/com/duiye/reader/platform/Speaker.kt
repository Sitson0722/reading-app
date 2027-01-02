package com.duiye.reader.platform

import android.content.Context
import android.speech.tts.TextToSpeech
import android.widget.Toast
import java.util.Locale

/** 单词朗读，用系统自带的语音引擎。 */
object Speaker {
    private var tts: TextToSpeech? = null
    private var ok: Boolean? = null
    private var pending: String? = null

    fun say(context: Context, text: String) {
        val app = context.applicationContext
        val t = tts
        if (t != null && ok == true) { t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "w"); return }
        pending = text
        if (t != null && ok == null) return
        t?.shutdown()
        ok = null
        tts = TextToSpeech(app) { status ->
            val x = tts
            val lang = if (status == TextToSpeech.SUCCESS && x != null) x.setLanguage(Locale.US) else TextToSpeech.LANG_NOT_SUPPORTED
            ok = lang >= TextToSpeech.LANG_AVAILABLE
            if (ok == true) { x!!.setSpeechRate(0.9f); pending?.let { x.speak(it, TextToSpeech.QUEUE_FLUSH, null, "w") } }
            else Toast.makeText(app, "系统没有可用的英文语音，请在系统设置里安装语音引擎", Toast.LENGTH_LONG).show()
            pending = null
        }
    }
}
