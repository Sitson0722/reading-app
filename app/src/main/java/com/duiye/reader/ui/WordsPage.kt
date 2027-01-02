package com.duiye.reader.ui

import com.duiye.reader.platform.Speaker
import com.duiye.reader.platform.Platform
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.duiye.reader.App
import com.duiye.reader.ai.WordPrompt
import com.duiye.reader.data.WordRecord
import com.duiye.reader.reader.Empty
import kotlinx.coroutines.launch

@Composable
fun WordsPage(app: App) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val all by app.db.words.collectAsState()
    var starred by remember { mutableStateOf(false) }
    var q by remember { mutableStateOf("") }
    var open by remember { mutableLongStateOf(0L) }
    val list = remember(all, starred, q) { all.filter { (!starred || it.starred) && (q.isBlank() || it.word.contains(q.trim(), true) || it.brief.contains(q.trim())) } }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/tab-separated-values")) { uri: Uri? ->
        if (uri != null) app.launchIo {
            context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { w ->
                for (r in list) {
                    val a = WordPrompt.parse(r.answer)
                    val cols = listOf(r.word, r.phonetic, a.senses.joinToString("；").ifEmpty { r.brief }, listOf(a.inContext, a.structure).filter { it.isNotEmpty() }.joinToString(" 结构："), a.confusion, r.sentence, r.zhSentence, r.bookTitle)
                    w.write(cols.joinToString("\t") { it.replace('\t', ' ').replace('\n', ' ') } + "\n")
                }
            }
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
        item {
            PageTitle("生词") { if (all.isNotEmpty()) IconBtn(Icons.Share, "导出为表格（可导入 Anki）") { save.launch("生词本.tsv") } }
            if (all.isNotEmpty()) Row(Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(q, { q = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text("查找") }, leadingIcon = { Glyph(Icons.Search, tint = p.soft, size = 20.dp) }, shape = RoundedCornerShape(12.dp))
                Spacer(Modifier.width(12.dp))
                Segments(listOf(false to "全部", true to "收藏"), starred, Modifier.width(140.dp)) { starred = it }
            }
        }
        if (all.isEmpty()) item { Empty("还没有查过词", "读英文时${Platform.press}单词，查过的词和它所在的句子会记在这里") }
        else if (list.isEmpty()) item { Empty(if (q.isNotBlank()) "没有找到" else "还没有收藏", if (q.isNotBlank()) "换个拼写试试" else "在查词卡片上点星标，就会出现在这里") }
        items(list, key = { it.id }) { r -> WordRow(app, r, open == r.id) { open = if (open == r.id) 0 else r.id } }
    }
}

@Composable
private fun WordRow(app: App, r: WordRecord, open: Boolean, onToggle: () -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val latin = LocalLatin.current
    Surface(Modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth(), shape = RoundedCornerShape(14.dp), color = p.surface) {
        Column(Modifier.clickable(onClick = onToggle).padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(top = 8.dp)) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(r.word, Modifier.weight(1f, false), style = MaterialTheme.typography.titleMedium.copy(fontFamily = latin), fontWeight = FontWeight.Bold, color = p.en, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (r.phonetic.isNotEmpty()) Text("/${r.phonetic}/", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodySmall, color = p.soft, maxLines = 1)
                    }
                    if (r.brief.isNotEmpty() && !open) Text(r.brief, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconBtn(Icons.Volume, "朗读", tint = p.faint) { Speaker.say(context, r.word) }
                IconBtn(if (r.starred) Icons.StarFilled else Icons.Star, if (r.starred) "取消收藏" else "收藏", tint = if (r.starred) p.warn else p.faint) { scope.launch { app.db.save(r.copy(starred = !r.starred)) } }
            }
            Column(Modifier.padding(end = 12.dp)) {
                if (open) {
                    val a = remember(r.answer) { WordPrompt.parse(r.answer) }
                    for (s in a.senses.ifEmpty { if (a.whole) emptyList() else listOf(r.brief) }) if (s.isNotEmpty()) Text(s, style = MaterialTheme.typography.bodyLarge)
                    if (a.inContext.isNotEmpty()) Text(a.inContext, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium)
                    if (a.structure.isNotEmpty()) Text("句子结构：" + a.structure, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium)
                    if (a.confusion.isNotEmpty()) Text("容易误解：" + a.confusion, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium, color = p.warn)
                }
                val line = remember(r.sentence, r.word) {
                    buildAnnotatedString {
                        append(r.sentence)
                        val i = r.sentence.indexOf(r.word)
                        if (i >= 0) addStyle(SpanStyle(color = p.ink, fontWeight = FontWeight.Bold), i, i + r.word.length)
                    }
                }
                Text(line, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium.copy(fontFamily = latin), color = p.soft, maxLines = if (open) 20 else 2, overflow = TextOverflow.Ellipsis)
                if (open) {
                    if (r.zhSentence.isNotEmpty()) Text(r.zhSentence, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium, color = p.soft)
                    Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (r.bookTitle.isNotEmpty()) "《${r.bookTitle}》" else "", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = p.faint)
                        IconBtn(Icons.Trash, "删除这个词", tint = p.faint) { scope.launch { app.db.remove(r.id) } }
                    }
                }
            }
        }
    }
}
