package com.duiye.reader.ui

import com.duiye.reader.platform.Platform
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.duiye.reader.App
import com.duiye.reader.core.BookFormatException
import com.duiye.reader.core.Lang
import com.duiye.reader.data.BookMeta
import com.duiye.reader.data.Draft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 导入流程的状态；放在 ViewModel 里，转屏不丢。 */
class ImportModel(private val app: App, private val attachTo: String?) : ViewModel() {
    var en by mutableStateOf<Draft?>(null)
    var zh by mutableStateOf<Draft?>(null)
    var reading by mutableStateOf("")
    var message by mutableStateOf<String?>(null)
    var step by mutableStateOf("")
    var progress by mutableFloatStateOf(-1f)
    var done by mutableStateOf<BookMeta?>(null)
    val target = attachTo?.let { app.library.meta(it) }
    val busy get() = progress >= 0f && done == null

    /** 一个文件里就有两种语言 */
    val merged get() = listOfNotNull(en, zh).firstOrNull { it.bilingual != null && (en == null || zh == null || en === zh) }

    fun add(uris: List<Uri>, want: Lang? = null) {
        if (busy) return
        viewModelScope.launch {
            message = null
            for (u in uris.take(4)) {
                reading = app.library.displayName(u)
                try {
                    place(app.library.parse(u), want.takeIf { uris.size == 1 })
                } catch (e: Throwable) {
                    message = "$reading：" + ((e as? BookFormatException)?.message ?: "读取失败，文件可能已损坏")
                }
            }
            reading = ""
        }
    }

    private fun place(d: Draft, want: Lang?) {
        // 已经另选了一份别的语言的文件时，按两个版本处理，不再拆这一份
        val paired = en !== zh && (if (d.lang == Lang.EN) zh else en) != null
        if (d.bilingual != null && target == null && (d.prepared || !paired)) { en = d; zh = d; return }
        if (target != null) {
            val need = if (target.hasEn) Lang.ZH else Lang.EN
            if (d.lang != need) { message = "这份文件是" + name(d.lang) + "版，这本书缺的是" + name(need) + "版"; return }
        }
        if (want != null && want != d.lang) message = "识别为" + name(d.lang) + "，已放到对应位置"
        if (en === zh) {
            val old = en?.takeIf { !it.prepared && it.lang != d.lang }
            en = old?.takeIf { it.lang == Lang.EN }
            zh = old?.takeIf { it.lang == Lang.ZH }
        }
        if (d.lang == Lang.EN) { if (en != null) message = "两份都是英文，用后选的替换了前一份"; en = d } else { if (zh != null) message = "两份都是中文，用后选的替换了前一份"; zh = d }
    }

    private fun name(l: Lang) = if (l == Lang.EN) "英文" else "中文"

    fun clear(l: Lang) { if (merged != null) { en = null; zh = null } else if (l == Lang.EN) en = null else zh = null }

    fun start() {
        if (busy) return
        progress = 0f
        step = "正在准备"
        message = null
        viewModelScope.launch {
            try {
                val report: (String, Float) -> Unit = { s, f -> viewModelScope.launch(Dispatchers.Main) { if (done == null) { step = s; progress = f } } }
                val m = if (target != null) app.library.attach(target.id, (en ?: zh)!!, report)
                else if (merged != null) app.library.create(merged, null, progress = report)
                else app.library.create(en, zh, progress = report)
                done = m
            } catch (e: Throwable) {
                progress = -1f
                message = (e as? BookFormatException)?.message ?: "导入失败：${e.message ?: e.javaClass.simpleName}"
            }
        }
    }
}

@Composable
fun ImportPage(m: ImportModel, onBack: () -> Unit, openBook: (String) -> Unit, openInfo: (String) -> Unit, openPrompt: () -> Unit) {
    val p = LocalPalette.current
    var want by remember { mutableStateOf<Lang?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { if (it.isNotEmpty()) m.add(it, want) }
    val choose: (Lang?) -> Unit = { want = it; pick.launch(arrayOf("*/*")) }
    BackHandler(m.busy) { }

    Column(Modifier.fillMaxSize()) {
        SubBar(if (m.target != null) "补充另一种语言" else "导入书籍", { if (!m.busy) onBack() })
        val done = m.done
        if (done != null) Done(done, { openBook(done.id) }, { openInfo(done.id) })
        else Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 32.dp)) {
            Text("同一本书的英文版和中文版合成一本，之后就能随时切换、停在同一处。可以一次选两个文件，语言会自动识别。" + Platform.importHint, style = MaterialTheme.typography.bodyMedium, color = p.soft)
            Spacer(Modifier.height(18.dp))
            val t = m.target
            BoxWithConstraints {
                val row = maxWidth >= 560.dp
                val slots: @Composable (Modifier) -> Unit = { mod ->
                    Slot(Lang.EN, m.en, t?.takeIf { it.hasEn }?.titleEn, m.busy, mod, { choose(Lang.EN) }) { m.clear(Lang.EN) }
                    Spacer(Modifier.size(12.dp))
                    Slot(Lang.ZH, m.zh, t?.takeIf { it.hasZh }?.titleZh, m.busy, mod, { choose(Lang.ZH) }) { m.clear(Lang.ZH) }
                }
                if (row) Row { slots(Modifier.weight(1f)) } else Column { slots(Modifier.fillMaxWidth()) }
            }
            if (m.reading.isNotEmpty()) Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = p.soft)
                Text("正在读取 ${m.reading}", Modifier.padding(start = 10.dp), style = MaterialTheme.typography.bodyMedium, color = p.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            m.message?.let {
                Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.Top) {
                    Glyph(Icons.Warn, tint = p.warn, size = 18.dp)
                    Text(it, Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium, color = p.warn)
                }
            }
            if (m.busy) Column(Modifier.padding(top = 24.dp)) {
                LinearProgressIndicator({ m.progress }, Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)), color = p.ink, trackColor = p.sunken, drawStopIndicator = {}, gapSize = 0.dp)
                Text(m.step, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium, color = p.soft)
            } else {
                val n = listOfNotNull(m.en, m.zh).distinct().size
                if (n == 0) SolidButton("选择文件", Modifier.padding(top = 20.dp).fillMaxWidth(), icon = Icons.Plus, enabled = m.reading.isEmpty()) { choose(null) }
                else {
                    SolidButton(if (t != null || n == 2 || m.merged != null) "对齐并导入" else "先只导入这一版", Modifier.padding(top = 20.dp).fillMaxWidth(), enabled = m.reading.isEmpty()) { m.start() }
                    if (t == null && n == 1 && m.merged == null) Text("另一种语言可以以后再补", Modifier.padding(top = 8.dp).align(Alignment.CenterHorizontally), style = MaterialTheme.typography.bodySmall, color = p.soft)
                }
            }
            if (t == null) {
                SectionLabel("想先交给 AI 处理？")
                Panel {
                    SettingRow("把处理要求发给任意 AI", "Claude、ChatGPT 等都行。AI 按要求整理出一份双语文本，导入它就不用再对齐", onClick = openPrompt) { Glyph(Icons.Right, tint = p.soft, size = 18.dp) }
                }
                Text("支持 EPUB、MOBI、AZW3、TXT、HTML，以及中英对照的单个文件。加密的电子书和 PDF 读不了。", Modifier.padding(top = 14.dp, start = 4.dp), style = MaterialTheme.typography.bodySmall, color = p.soft)
            }
        }
    }
}

@Composable
private fun Slot(lang: Lang, d: Draft?, have: String?, busy: Boolean, modifier: Modifier, onPick: () -> Unit, onClear: () -> Unit) {
    val p = LocalPalette.current
    val c = p.lang(lang)
    val filled = d != null || have != null
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier.clip(shape).background(if (filled) p.surface else p.bg).border(1.dp, if (filled) c.copy(alpha = 0.5f) else p.line, shape)
            .clickable(!busy && have == null, onClick = onPick).heightIn(min = 92.dp).padding(start = 18.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(if (lang == Lang.EN) "英文版" else "中文版", style = MaterialTheme.typography.labelLarge, color = c)
            if (d != null) {
                val ed = d.bilingual?.let { if (lang == Lang.EN) it.en else it.zh }
                Text((ed?.title ?: d.book.title).ifEmpty { d.name }, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val n = (ed?.blocks ?: d.book.blocks).count { it.s.isNotBlank() }
                Text("$n 段 · ${d.name}", Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodySmall, color = p.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else Text(have ?: "点这里选择文件", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyLarge, color = if (have != null) p.ink else p.soft)
        }
        if (d != null && !busy) IconBtn(Icons.Close, "移除", tint = p.soft, onClick = onClear)
        else if (have != null) Glyph(Icons.Check, tint = c, modifier = Modifier.padding(end = 12.dp))
        else Glyph(Icons.Plus, tint = p.soft, modifier = Modifier.padding(end = 12.dp))
    }
}

@Composable
private fun Done(b: BookMeta, onRead: () -> Unit, onInfo: () -> Unit) {
    val p = LocalPalette.current
    Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp)) {
        Text("《${b.title}》已放进书架", style = MaterialTheme.typography.titleLarge)
        if (b.both) {
            Text(qualityText(b), Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodyLarge, color = p.soft)
            if (b.doubts > 0 || b.quality < 60) LineButton("用 AI 核对存疑的段落", Modifier.padding(top = 20.dp).fillMaxWidth(), icon = Icons.Sparkles, onClick = onInfo)
        } else Text("目前只有" + (if (b.hasEn) "英文" else "中文") + "版。在书籍信息里可以随时补上另一种语言。", Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodyLarge, color = p.soft)
        SolidButton("开始阅读", Modifier.padding(top = 12.dp).fillMaxWidth(), onClick = onRead)
    }
}

/** 用人话说明对齐得怎么样。 */
fun qualityText(b: BookMeta): String = when {
    b.quality < 0 -> ""
    b.quality < 50 -> "两个版本差别很大，很多段落对不上。请确认是不是同一本书、同一个版本。"
    b.doubts == 0 -> "两个版本对得很齐，切换时会落在同一句。"
    b.doubts < 20 -> "两个版本基本对齐，有 ${b.doubts} 处译文差别较大，切换时可能偏一两句。"
    else -> "大部分段落对得上，有 ${b.doubts} 处存疑。切换时偶尔会偏几句，可以请 AI 核对一遍。"
}
