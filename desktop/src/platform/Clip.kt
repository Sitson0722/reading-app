package com.duiye.reader.platform

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.duiye.reader.App
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection

/** 窗口底部短暂出现的一句话，相当于安卓的 Toast。 */
object Notice {
    var text by mutableStateOf<String?>(null)
}

fun copyText(context: Context, text: String, done: String = "已复制") {
    val ok = runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) }.isSuccess
    Notice.text = if (ok) done else "复制失败，请再试一次"
}

/** 桌面上没有“分享”，存成文本文件更实用。 */
fun shareText(context: Context, text: String) {
    (context.applicationContext as App).launchIo {
        val f = Files.save("发给AI.txt") ?: return@launchIo
        Notice.text = if (runCatching { f.writeText(text) }.isSuccess) "已保存到 ${f.path}" else "这个位置没法写入，换一个文件夹试试"
    }
}

fun clipText(context: Context): String =
    runCatching { Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor) as String }.getOrDefault("")
