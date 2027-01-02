package com.duiye.reader.ui

import com.duiye.reader.platform.Platform
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.material3.LocalTextStyle
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.duiye.reader.App
import com.duiye.reader.core.Lang
import com.duiye.reader.data.BookMeta
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LibraryPage(app: App, openBook: (String) -> Unit, openImport: () -> Unit, openInfo: (String) -> Unit, openTimer: () -> Unit) {
    val p = LocalPalette.current
    val books by app.library.books.collectAsState()
    val loaded by app.library.loaded.collectAsState()
    val guard by app.guard.view.collectAsState()
    val haptics = LocalHapticFeedback.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { app.guard.refresh(); now = System.currentTimeMillis(); delay(1000) } }
    val recent = books.firstOrNull { it.readAt > 0 }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val cell = if (maxWidth >= 600.dp) 148.dp else 104.dp
        LazyVerticalGrid(
            GridCells.Adaptive(cell), Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 32.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp), verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Row(Modifier.fillMaxWidth().heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("书架", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
                    LineButton("导入", icon = Icons.Plus, onClick = openImport)
                }
            }
            if (guard.locked) item(span = { GridItemSpan(maxLineSpan) }) {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(p.sunken).clickable(onClick = openTimer).padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Glyph(Icons.Coffee, tint = p.soft)
                    Text("休息中，${whenText(guard.lockedUntil)} 可以继续读", Modifier.weight(1f).padding(start = 12.dp), style = MaterialTheme.typography.bodyMedium)
                    Text(clock((guard.lockedUntil - now).coerceAtLeast(0)), style = MaterialTheme.typography.titleMedium, fontFamily = LocalLatin.current)
                }
            }
            if (recent != null) item(span = { GridItemSpan(maxLineSpan) }) { Continue(app, recent) { openBook(recent.id) } }
            items(books, key = { it.id }) { b ->
                Column(
                    Modifier.clip(RoundedCornerShape(8.dp)).secondaryClick(b.id) { openInfo(b.id) }.combinedClickable(
                        onLongClickLabel = "书籍信息", onLongClick = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); openInfo(b.id) }, onClickLabel = "打开",
                    ) { openBook(b.id) }
                ) {
                    Cover(app, b, Modifier.fillMaxWidth().aspectRatio(0.7f))
                    Text(b.title, Modifier.padding(top = 9.dp), style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Row(Modifier.padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (b.hasEn) Dot(p.en, 6.dp)
                        if (b.both) Spacer(Modifier.width(3.dp))
                        if (b.hasZh) Dot(p.zh, 6.dp)
                        Text(
                            if (b.readAt == 0L) (if (b.both) "中英双语" else if (b.hasEn) "只有英文版" else "只有中文版") else "读到 %.0f%%".format(b.progress * 100),
                            Modifier.padding(start = 6.dp), style = MaterialTheme.typography.bodySmall, color = p.soft, maxLines = 1,
                        )
                    }
                }
            }
            if (loaded && books.size <= 1) item(span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.surface).padding(20.dp)) {
                    Text("导入你的第一本双语书", style = MaterialTheme.typography.titleMedium)
                    Text("选同一本书的英文版和中文版，支持 EPUB、MOBI、AZW3、TXT。对齐在${Platform.device}上完成，不需要联网。", Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyMedium, color = p.soft)
                    SolidButton("选择文件", Modifier.padding(top = 14.dp), icon = Icons.Plus, onClick = openImport)
                }
            }
        }
    }
}

@Composable
private fun Continue(app: App, b: BookMeta, onClick: () -> Unit) {
    val p = LocalPalette.current
    Surface(onClick, shape = RoundedCornerShape(18.dp), color = p.surface) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(app, b, Modifier.width(84.dp).aspectRatio(0.7f))
            Column(Modifier.weight(1f).padding(start = 18.dp)) {
                Text(b.title, style = MaterialTheme.typography.titleLarge.copy(fontFamily = LocalSerif.current), maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (b.titleEn.isNotEmpty() && b.titleEn != b.title) Text(b.titleEn, style = MaterialTheme.typography.bodyMedium.copy(fontFamily = LocalLatin.current), color = p.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Box(Modifier.padding(top = 14.dp).fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(p.sunken)) {
                    Box(Modifier.fillMaxWidth(b.progress.coerceIn(0.01f, 1f)).fillMaxHeight().background(p.lang(b.lang), RoundedCornerShape(2.dp)))
                }
                Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("%.1f%%".format(b.progress * 100) + " · 上次读" + (if (b.lang == Lang.EN) "英文" else "中文"), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = p.soft)
                    Text("继续读", style = MaterialTheme.typography.labelLarge)
                    Glyph(Icons.Right, size = 18.dp)
                }
            }
        }
    }
}

private val covers = LruCache<String, ImageBitmap>(40)
private val cloth = listOf(0xFF2F4858, 0xFF5B3A3A, 0xFF3E5641, 0xFF6A5330, 0xFF44405E, 0xFF2E5456, 0xFF6B4226, 0xFF394B6B).map { Color(it) }

/** 封面：有图用图；没有就做一张布面书封，两种文字各据一边。 */
@Composable
fun Cover(app: App, b: BookMeta, modifier: Modifier) {
    val file = remember(b.id, b.cover) { app.library.coverFile(b) }
    var img by remember(file) { mutableStateOf(file?.let { covers.get(it.path) }) }
    LaunchedEffect(file) {
        if (file != null && img == null) img = withContext(Dispatchers.IO) {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, o)
            var k = 1
            while (o.outWidth / (k * 2) >= 360) k *= 2
            runCatching { BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = k })?.asImageBitmap() }.getOrNull()?.also { covers.put(file.path, it) }
        }
    }
    val shape = RoundedCornerShape(topStart = 3.dp, bottomStart = 3.dp, topEnd = 7.dp, bottomEnd = 7.dp)
    val box = modifier.shadow(3.dp, shape).clip(shape)
    val i = img
    if (i != null) Image(i, b.title, box, contentScale = ContentScale.Crop)
    else BoxWithConstraints(box.semantics { contentDescription = b.title }) {
        val tone = cloth[Math.floorMod(b.title.hashCode(), cloth.size)]
        val w: Dp = maxWidth
        val u = w.value / 100f
        Column(
            Modifier.fillMaxSize().background(tone).drawBehind {
                // 书脊的压痕
                drawRect(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.22f), Color.White.copy(alpha = 0.06f), Color.Transparent), endX = size.width * 0.13f))
                drawLine(Color.White.copy(alpha = 0.28f), Offset(size.width * 0.16f, size.height * 0.62f), Offset(size.width * 0.9f, size.height * 0.62f), 1f)
            }.padding(start = (17 * u).dp, end = (9 * u).dp, top = (13 * u).dp, bottom = (10 * u).dp)
        ) {
            // 字号跟封面宽度走，不受系统字体缩放影响；六个字以内的中文名保证一行放下
            val name = b.titleZh.ifEmpty { b.titleEn }
            val size = when {
                b.titleZh.isEmpty() -> if (name.length > 24) 11f else 14f
                name.length <= 4 -> 17f
                name.length <= 6 -> 73f / name.length
                name.length <= 12 -> 14f
                else -> 12f
            }
            val em = with(LocalDensity.current) { u.dp.toSp() }
            Text(
                name, Modifier.weight(0.6f), color = Color(0xFFF4EFE4), fontFamily = LocalSerif.current, fontWeight = FontWeight.Bold,
                fontSize = em * size, lineHeight = em * (size * 1.36f), maxLines = 4, overflow = TextOverflow.Ellipsis, style = LocalTextStyle.current.copy(lineBreak = LineBreak.Heading),
            )
            Column(Modifier.weight(0.36f), verticalArrangement = Arrangement.Bottom) {
                if (b.titleZh.isNotEmpty() && b.titleEn.isNotEmpty()) Text(b.titleEn, color = Color(0xCCF4EFE4), fontFamily = LocalLatin.current, fontSize = em * 9.5f, lineHeight = em * 12.5f, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
