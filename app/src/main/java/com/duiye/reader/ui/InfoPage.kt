package com.duiye.reader.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.duiye.reader.App
import com.duiye.reader.core.AiPack
import com.duiye.reader.core.Lang
import com.duiye.reader.data.BookMeta
import com.duiye.reader.data.OpenBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun copyText(context: Context, text: String, done: String = "已复制") {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("对页", text))
    Toast.makeText(context, done, Toast.LENGTH_SHORT).show()
}

fun shareText(context: Context, text: String) =
    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

fun clipText(context: Context): String =
    context.getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()

@Composable
fun InfoPage(app: App, id: String, onBack: () -> Unit, openBook: (String) -> Unit, attach: (String) -> Unit, onChanged: () -> Unit) {
    val p = LocalPalette.current
    val books by app.library.books.collectAsState()
    val b = books.firstOrNull { it.id == id } ?: return
    val scope = rememberCoroutineScope()
    var ask by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        SubBar("书籍信息", onBack)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 32.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Cover(app, b, Modifier.width(96.dp).aspectRatio(0.7f))
                Column(Modifier.weight(1f).padding(start = 20.dp)) {
                    Text(b.title, style = MaterialTheme.typography.titleLarge.copy(fontFamily = LocalSerif.current))
                    if (b.titleEn.isNotEmpty() && b.titleEn != b.title) Text(b.titleEn, style = MaterialTheme.typography.bodyMedium.copy(fontFamily = LocalLatin.current), color = p.soft)
                    if (b.author.isNotEmpty()) Text(b.author, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium, color = p.soft)
                    TextButton({ rename = true }, contentPadding = PaddingValues(vertical = 4.dp)) { Glyph(Icons.Edit, size = 15.dp, tint = p.soft); Text("改书名", Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelMedium, color = p.soft) }
                }
            }
            SolidButton(if (b.readAt > 0) "继续读" else "开始阅读", Modifier.padding(top = 16.dp).fillMaxWidth()) { openBook(b.id) }

            if (!b.both) {
                SectionLabel("语言版本")
                Panel { SettingRow("补上" + (if (b.hasEn) "中文" else "英文") + "版", "补齐后就能在两种语言之间切换，已有的进度和书签保留", onClick = { attach(b.id) }) { Glyph(Icons.Plus) } }
            } else {
                SectionLabel("中英对齐")
                Panel {
                    Column(Modifier.padding(16.dp)) {
                        Text("可信度 ${b.quality}%", style = MaterialTheme.typography.titleMedium)
                        Text(qualityText(b) + if (b.fixedPairs > 0) "其中 ${b.fixedPairs} 组由 AI 核对过。" else "", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium, color = p.soft)
                    }
                }
                if (b.doubts > 0) Refine(app, b, onChanged)
            }
            TextButton({ ask = true }, Modifier.padding(top = 24.dp).align(Alignment.CenterHorizontally)) {
                Glyph(Icons.Trash, size = 16.dp, tint = p.soft); Text("从书架删除", Modifier.padding(start = 6.dp), color = p.soft)
            }
        }
    }
    if (ask) AlertDialog(
        { ask = false }, containerColor = p.surface, title = { Text("删除《${b.title}》？", style = MaterialTheme.typography.titleLarge) },
        text = { Text("会删掉导入的书、阅读进度和书签。生词本里的词会保留，原文件不受影响。") },
        confirmButton = { TextButton({ ask = false; onBack(); app.launchIo { app.library.delete(b.id) } }) { Text("删除") } },
        dismissButton = { TextButton({ ask = false }) { Text("取消") } },
    )
    if (rename) {
        var zh by remember { mutableStateOf(b.titleZh) }
        var en by remember { mutableStateOf(b.titleEn) }
        AlertDialog(
            { rename = false }, containerColor = p.surface, title = { Text("改书名", style = MaterialTheme.typography.titleLarge) },
            text = { Column { OutlinedTextField(zh, { zh = it }, label = { Text("中文书名") }); Spacer(Modifier.height(8.dp)); OutlinedTextField(en, { en = it }, label = { Text("英文书名") }) } },
            confirmButton = { TextButton({ rename = false; scope.launch { app.library.update(b.id) { it.copy(titleZh = zh.trim(), titleEn = en.trim()) } } }, enabled = zh.isNotBlank() || en.isNotBlank()) { Text("保存") } },
            dismissButton = { TextButton({ rename = false }) { Text("取消") } },
        )
    }
}

/** AI 精校：把存疑段落编号后交给任意 AI，再把它的回复贴回来。 */
@Composable
private fun Refine(app: App, b: BookMeta, onChanged: () -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var book by remember { mutableStateOf<OpenBook?>(null) }
    var packs by remember { mutableStateOf<List<String>?>(null) }
    var reply by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(b.id, b.fixedPairs, b.doubts) {
        withContext(Dispatchers.Default) {
            val o = app.library.open(b.id) ?: return@withContext
            val en = o.en ?: return@withContext
            val zh = o.zh ?: return@withContext
            book = o
            packs = AiPack.batches(en, zh, o.alignment ?: return@withContext)
        }
    }
    SectionLabel("请 AI 核对")
    Panel {
        Column(Modifier.padding(16.dp)) {
            Text("存疑的段落已经编好号，连同要求一起打包。发给 Claude、ChatGPT 等任意 AI，再把它的回复粘贴回来。", style = MaterialTheme.typography.bodyMedium, color = p.soft)
            val list = packs
            if (list == null) LinearProgressIndicator(Modifier.padding(top = 16.dp).fillMaxWidth(), color = p.ink, trackColor = p.sunken)
            else list.forEachIndexed { i, t ->
                Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text((if (list.size > 1) "第 ${i + 1} 份，" else "") + "约 ${(t.length + 500) / 1000} 千字", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    IconBtn(Icons.Share, "分享") { shareText(context, t) }
                    LineButton("复制", icon = Icons.Copy) { copyText(context, t, "已复制，去粘贴给 AI 吧") }
                }
            }
            OutlinedTextField(
                reply, { reply = it; result = null }, Modifier.padding(top = 14.dp).fillMaxWidth().heightIn(min = 96.dp, max = 220.dp), shape = RoundedCornerShape(12.dp),
                placeholder = { Text("把 AI 的回复粘贴到这里，例如\nE12=Z15\nE13-14=Z16", color = p.faint) }, textStyle = MaterialTheme.typography.bodyMedium,
            )
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LineButton("粘贴", icon = Icons.Paste) { reply = clipText(context); result = null }
                SolidButton(if (working) "正在重新对齐" else "应用", Modifier.weight(1f), enabled = reply.isNotBlank() && !working && book != null) {
                    val o = book!!
                    val pins = AiPack.parse(reply, o.en!!, o.zh!!)
                    if (pins.isEmpty()) { result = "没有读到对应关系。回复里应该有像 E12=Z15 这样的行。"; return@SolidButton }
                    working = true
                    scope.launch {
                        val before = b.doubts
                        val m = runCatching { app.library.realign(b.id, pins) }.getOrNull()
                        working = false
                        if (m == null) result = "重新对齐失败，请重试" else {
                            reply = ""
                            result = "已采用 ${pins.size} 组对应关系，存疑从 $before 处减到 ${m.doubts} 处"
                            onChanged()
                        }
                    }
                }
            }
            result?.let { Text(it, Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodyMedium, color = p.warn) }
        }
    }
}
