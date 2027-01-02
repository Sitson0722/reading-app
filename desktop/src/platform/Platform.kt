package com.duiye.reader.platform

import android.content.Context
import android.graphics.Typeface
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.SystemFont

/** 桌面端的措辞与能力，与安卓端 platform/Platform.kt 同名同形。 */
object Platform {
    const val touch = false
    const val device = "电脑"
    const val press = "右键点"
    const val lookupTip = "查词；按住左键拖动，可以选几个词一起查"
    const val peekTip = "点单词查词，按住拖动选短语"
    const val pageTip = "。滚轮、空格和方向键也能翻页"
    const val importHint = "也可以把文件直接拖进窗口。"
    const val share = "存为文件"
    const val keyNote = "保存在本机，只有当前用户能读取，只会发给下面的接口地址"
    val canKeepAwake get() = Sys.has("gnome-session-inhibit")

    /** 界面字体：系统里的简体黑体。一个都没有时退回应用自带的宋体，至少不会满屏方块。 */
    @OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
    val uiFont: FontFamily? by lazy {
        Typeface.CJK_SANS.firstOrNull { Typeface.installed(it) }?.let { n ->
            FontFamily(listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold).map { SystemFont(n, it) })
        } ?: bundled
    }
    var bundled: FontFamily? = null

    fun version(context: Context): String = System.getProperty("duiye.version").orEmpty()

    val help = """
# 切换语言

双击正文里的任意一句，会换成另一种语言，并停在这一句的译文上，这一句会短暂高亮。

按 Tab，或者点右下角的 EN / 中，会从这一页的开头切换。没翻页之前再按一次，会回到原来那一页。

如果某一段只在一个版本里有（译者序、删节、注释），会跳到最近的对应处，并提示你。

# 对照阅读

打开菜单点“对照”，或者按 P。窗口够宽时左英右中，窄窗口里一段英文一段中文。双击某一句，就只用那种语言接着读。

# 查词

右键点英文单词查词。内置词典马上给出基本释义；填好 DeepSeek Key 后，还会解释它在这句话里的意思和容易误解的地方。

想查短语，按住左键拖过这几个词，它们会当成一个整体来解释。选少了、选多了，按住 Shift 再单击要停的那个词就能改。像 pick the book up 这样被隔开的短语，把整截选上就行。最多可以选到一整句，这时讲的是大意和句子结构。

右键点中文句子，会显示对应的英文原句，点里面的单词可以继续查。

查过的词都记在“生词”里，带着原句和译文，可以导出成表格，再导入 Anki。

# 定时

在“定时”里设定每次最多读多久、读完至少休息多久。只有阅读窗口在最前面时才计时，切到别的窗口、最小化或锁屏就暂停。

时间用完会停在休息页，书签和进度都已保存。休息够了会弹出系统通知，点“继续读”直接回到刚才那一页。把对页关掉也会提醒；但注销或重启电脑后，这一次的提醒就没有了。

打开严格模式后，休息期间不能提前开始。

# 快捷键

翻页：空格、方向键、PageUp / PageDown，或滚轮

切换语言：Tab 或 L　　对照：P　　菜单：M　　目录：T

书签：B　　外观：S　　日间 / 夜间：N　　字号：加号和减号

全屏：F11　　返回、关闭卡片：Esc　　退出：Ctrl+Q

# 对齐不准怎么办

在书籍信息里能看到对齐的可信度，在书架上右键点封面也能打开。有存疑的段落时，可以点“复制”，发给任意 AI，再把回复粘贴回来，会按它给的对应关系重新对齐。

如果可信度很低，多半是两个版本不一样，比如一个是节选或缩写本，换一个版本导入最有效。

# 数据放在哪里

书和生词在 ~/.local/share/duiye，设置和 Key 在 ~/.config/duiye。卸载软件不会删除它们；想换电脑，把这两个文件夹一起拷过去就行。
"""
}

/** 正文直接画在 Skia 画布上。 */
val Canvas.paper: android.graphics.Canvas get() = android.graphics.Canvas(nativeCanvas)
