package com.duiye.reader.platform

import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.font.FontFamily

/**
 * 安卓端特有的措辞与能力。桌面版在 desktop/ 里有同名的一份，
 * 其余代码两端共用；本目录、App、MainActivity 和 TimerReceiver 只参与安卓构建。
 */
object Platform {
    const val touch = true
    const val canKeepAwake = true
    const val device = "手机"
    const val press = "长按"
    const val lookupTip = "查词；按住后拖动，可以选几个词一起查"
    const val peekTip = "点单词查词，长按拖动选短语"
    const val pageTip = ""
    const val importHint = ""
    const val share = "分享"
    const val keyNote = "加密保存在本机，只会发给下面的接口地址"
    /** 界面字体；为空时用系统默认 */
    val uiFont: FontFamily? = null

    fun version(context: Context) = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()

    val help = """
# 切换语言

双击正文里的任意一句，会换成另一种语言，并停在这一句的译文上，这一句会短暂高亮。

点右下角的 EN / 中，会从这一页的开头切换。没翻页之前再点一次，会回到原来那一页。

如果某一段只在一个版本里有（译者序、删节、注释），会跳到最近的对应处，并提示你。

# 对照阅读

打开菜单点“对照”。平板横屏时左英右中，手机和竖屏时一段英文一段中文。双击某一句，就只用那种语言接着读。

# 查词

长按英文单词查词。内置词典马上给出基本释义；填好 DeepSeek Key 后，还会解释它在这句话里的意思和容易误解的地方。

想查短语，长按后不松手接着拖，几个词会当成一个整体来解释。松手后选区两端有手柄，选少了、选多了都可以拖着改。像 pick the book up 这样被隔开的短语，把整截选上就行。最多可以选到一整句，这时讲的是大意和句子结构。

长按中文句子，会显示对应的英文原句，点里面的单词可以继续查。

查过的词都记在“生词”里，带着原句和译文，可以导出成表格，再导入 Anki。

# 定时

在“定时”里设定每次最多读多久、读完至少休息多久。只有停在阅读页时才计时，离开或锁屏就暂停。

时间用完会停在休息页，书签和进度都已保存。休息够了会弹出通知，点通知直接回到刚才那一页。

打开严格模式后，休息期间不能提前开始。

# 对齐不准怎么办

在书籍信息里能看到对齐的可信度。有存疑的段落时，可以点“复制”，发给任意 AI，再把回复粘贴回来，会按它给的对应关系重新对齐。

如果可信度很低，多半是两个版本不一样，比如一个是节选或缩写本，换一个版本导入最有效。

# 翻页

点左右两侧或左右滑动翻页，音量键也可以。点中间打开菜单。在“外观”里可以改成上下滚动。
"""
}

@Composable
fun systemDark() = isSystemInDarkTheme()

/** 正文直接画在系统画布上。 */
val Canvas.paper: android.graphics.Canvas get() = nativeCanvas
