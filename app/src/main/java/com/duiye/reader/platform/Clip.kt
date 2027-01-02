package com.duiye.reader.platform

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast

fun copyText(context: Context, text: String, done: String = "已复制") {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("对页", text))
    Toast.makeText(context, done, Toast.LENGTH_SHORT).show()
}

fun shareText(context: Context, text: String) =
    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

fun clipText(context: Context): String =
    context.getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
