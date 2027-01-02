package com.duiye.reader

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModelProvider

class MainActivity : ComponentActivity() {
    private val holder by lazy { ViewModelProvider(this)[Holder::class.java] }
    private val app get() = application as App

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        if (savedInstanceState == null) receive(intent)
        setContent { Root(app, holder) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receive(intent)
    }

    private fun receive(i: Intent) {
        i.getStringExtra(EXTRA_BOOK)?.let { holder.openRequest = it; return }
        @Suppress("DEPRECATION")
        val uris = when (i.action) {
            Intent.ACTION_VIEW -> listOfNotNull(i.data)
            Intent.ACTION_SEND -> listOfNotNull(i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
            Intent.ACTION_SEND_MULTIPLE -> i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
            else -> emptyList()
        }
        // 只接收别的应用授权过来的内容，避免被诱导读取本应用的私有文件
        holder.inbox.addAll(uris.filter { it.scheme == "content" && it.authority?.startsWith(packageName) != true })
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val turn = app.pageKeys
        if (turn != null) {
            val dir = when (e.keyCode) {
                KeyEvent.KEYCODE_VOLUME_DOWN -> if (app.settings.value.volumeKeys) 1 else 0
                KeyEvent.KEYCODE_VOLUME_UP -> if (app.settings.value.volumeKeys) -1 else 0
                KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_SPACE -> 1
                KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_DPAD_LEFT -> -1
                else -> 0
            }
            if (dir != 0 && currentFocus?.onCheckIsTextEditor() != true) {
                if (e.action == KeyEvent.ACTION_DOWN) turn(dir)
                return true
            }
        }
        return super.dispatchKeyEvent(e)
    }

    companion object {
        const val EXTRA_BOOK = "book"
    }
}
