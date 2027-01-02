package com.duiye.reader.reader

import com.duiye.reader.platform.Speaker
import com.duiye.reader.platform.Platform
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.duiye.reader.App
import com.duiye.reader.ai.WordPrompt
import com.duiye.reader.core.Lang
import com.duiye.reader.core.Pos
import com.duiye.reader.core.Words
import com.duiye.reader.ui.*

/** 查词、原句、注释三种卡片。都不遮住手指按的那半边，也不打断阅读：点卡片外任意处收起。 */
@Composable
internal fun BoxWithConstraintsScope.LookupLayer(model: ReaderModel, wide: Boolean, topPad: Dp, onOpenSettings: () -> Unit) {
    val side = model.lookup?.side ?: model.peek?.side ?: model.note?.side
    var keep by remember { mutableStateOf(CardSide()) }
    if (side != null) keep = side
    val align = when {
        wide -> if (keep.left) Alignment.CenterStart else Alignment.CenterEnd
        keep.top -> Alignment.TopCenter
        else -> Alignment.BottomCenter
    }
    val maxH = if (wide) maxHeight * 0.8f else maxHeight * 0.46f
    AnimatedVisibility(
        side != null && !model.adjusting, Modifier.align(align).padding(start = 12.dp, end = 12.dp, top = if (wide) 12.dp else topPad - 24.dp, bottom = 16.dp),
        enter = fadeIn(tween(120)), exit = fadeOut(tween(100)),
    ) {
        // 收起动画期间继续显示原内容
        val lookup = rememberLast(model.lookup, model.peek == null && model.note == null)
        val peek = rememberLast(model.peek, model.lookup == null && model.note == null)
        val note = rememberLast(model.note, model.lookup == null && model.peek == null)
        Surface(
            Modifier.widthIn(max = if (wide) 400.dp else 520.dp).fillMaxWidth().pointerInput(Unit) { detectTapGestures { } },
            shape = RoundedCornerShape(18.dp), color = LocalPalette.current.surface, shadowElevation = 10.dp,
        ) {
            Box(Modifier.heightIn(max = maxH)) {
                when {
                    lookup != null -> WordCard(model, lookup, onOpenSettings)
                    peek != null -> SentenceCard(model, peek)
                    note != null -> Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp)) {
                        Text("注释", style = MaterialTheme.typography.titleSmall, color = LocalPalette.current.soft)
                        SelectionContainer { Text(note.text, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyLarge) }
                    }
                }
            }
        }
    }
}

/** 值变空后保留最后一次的内容，直到换成别的卡片。 */
@Composable
private fun <T : Any> rememberLast(v: T?, mine: Boolean): T? {
    val last = remember { mutableStateOf<T?>(null) }
    if (v != null) last.value = v else if (!mine) last.value = null
    return v ?: last.value
}

@Composable
private fun WordCard(model: ReaderModel, l: LookupUi, onOpenSettings: () -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val answer = remember(l.raw) { WordPrompt.parse(l.raw) }
    val latin = LocalLatin.current
    val scroll = rememberScrollState()
    LaunchedEffect(l.block, l.start, l.end) { scroll.scrollTo(0) }
    Column(Modifier.verticalScroll(scroll).padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                Text(
                    l.word, style = MaterialTheme.typography.titleLarge.copy(fontFamily = latin, fontSize = if (l.word.length > 60) 15.sp else if (l.word.length > 26) 17.sp else 22.sp, lineHeight = if (l.word.length > 60) 21.sp else 28.sp),
                    color = p.en, maxLines = 3, overflow = TextOverflow.Ellipsis,
                )
                val ph = answer.phonetic.ifEmpty { l.dict?.phonetic?.takeIf { it.isNotEmpty() }?.let { "/$it/" }.orEmpty() }
                val head = (answer.headword.ifEmpty { l.dict?.word.orEmpty() }).takeIf { it.isNotEmpty() && !it.equals(l.word, true) }
                if (ph.isNotEmpty() || head != null) Text(listOfNotNull(head, ph.ifEmpty { null }).joinToString("  "), style = MaterialTheme.typography.bodyMedium, color = p.soft)
            }
            IconBtn(Icons.Volume, "朗读", tint = p.soft) { Speaker.say(context, l.word) }
            if (l.record != null) IconBtn(if (l.record.starred) Icons.StarFilled else Icons.Star, if (l.record.starred) "取消收藏" else "收藏", tint = if (l.record.starred) p.warn else p.soft) { model.toggleStar() }
            IconBtn(Icons.Close, "关闭", tint = p.soft) { model.dismissCards() }
        }
        Column(Modifier.padding(end = 12.dp)) {
            val senses = answer.senses.ifEmpty { l.dict?.senses(3).orEmpty() }
            SelectionContainer {
                Column {
                    for (s in senses) Text(s, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodyLarge, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    // 没有现成词条的短语：先列出其中认得的，等整体的解释出来就让位
                    if (senses.isEmpty() && answer.inContext.isEmpty()) for (d in l.parts) Text(
                        buildAnnotatedString {
                            withStyle(SpanStyle(fontFamily = latin, fontWeight = FontWeight.Medium, color = p.en)) { append(d.word) }
                            append("  " + d.senses(1).firstOrNull().orEmpty())
                        },
                        Modifier.padding(top = 3.dp), style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    if (answer.inContext.isNotEmpty()) Part(if (answer.whole) "说的是" else "在这句话里", p.ink, answer.inContext, Modifier.clip(RoundedCornerShape(12.dp)).background(p.sunken).padding(horizontal = 14.dp, vertical = 11.dp))
                    if (answer.structure.isNotEmpty()) Part("句子结构", p.soft, answer.structure, Modifier.padding(horizontal = 2.dp))
                    if (answer.confusion.isNotEmpty()) Part("容易误解", p.warn, answer.confusion, Modifier.clip(RoundedCornerShape(12.dp)).background(p.warn.copy(alpha = 0.1f)).padding(horizontal = 14.dp, vertical = 11.dp))
                    if (l.zhSentence.isNotEmpty()) Part("中文版这一句", p.zh, l.zhSentence, Modifier.padding(horizontal = 2.dp))
                }
            }
            when {
                l.loading && answer.inContext.isEmpty() -> Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(15.dp), color = p.soft, strokeWidth = 2.dp)
                    Text(if (WordPrompt.kind(l.word, l.sentence) == WordPrompt.Kind.SENTENCE) "正在讲解这句话" else "正在结合上下文解释", Modifier.padding(start = 10.dp), style = MaterialTheme.typography.bodyMedium, color = p.soft)
                }
                l.error != null -> Column(Modifier.padding(top = 12.dp)) {
                    Text(l.error, style = MaterialTheme.typography.bodyMedium, color = p.warn)
                    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LineButton("重试", icon = Icons.Refresh) { model.openLookup(l.block, l.start, l.end, l.side, force = true) }
                        LineButton("查看设置", icon = Icons.Settings, onClick = onOpenSettings)
                    }
                }
                l.needKey -> Column(Modifier.padding(top = 12.dp)) {
                    Text("填好 DeepSeek Key 后，这里会解释它在这句话里的意思和容易误解的地方。", style = MaterialTheme.typography.bodyMedium, color = p.soft)
                    LineButton("填写 Key", Modifier.padding(top = 8.dp), icon = Icons.Key, onClick = onOpenSettings)
                }
                !l.loading && l.raw.isEmpty() && l.dict == null && l.parts.isEmpty() -> Text("词典里没有查到", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium, color = p.soft)
            }
        }
    }
}

@Composable
private fun Part(title: String, color: Color, body: String, modifier: Modifier) {
    Column(Modifier.padding(top = 10.dp).fillMaxWidth().then(modifier)) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = color)
        Text(body, Modifier.padding(top = 3.dp), style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun SentenceCard(model: ReaderModel, k: PeekUi) {
    val p = LocalPalette.current
    val context = LocalContext.current
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var picked by remember(k) { mutableStateOf<IntRange?>(null) }
    // 单击查一个词；按住拖动选短语，与正文里一样
    val pick = remember(k) {
        object : ReaderTouch {
            private var base: IntRange? = null
            private fun char(at: Offset) = layout?.getOffsetForPosition(at)?.coerceIn(0, maxOf(0, k.en.length - 1)) ?: 0
            private fun begin(at: Offset): Boolean { base = Words.at(k.en, char(at)); picked = base; return base != null }
            override fun down(at: Offset, mouse: Boolean) = Unit
            override fun grab(at: Offset) = false
            override fun select(from: Offset) = begin(from)
            override fun extend(at: Offset) = false
            override fun instant(at: Offset) = true
            override fun tap(at: Offset) { if (begin(at)) longEnd() }
            override fun doubleTap(at: Offset) = tap(at)
            override fun longPress(at: Offset) = begin(at)
            override fun longDrag(at: Offset) { base?.let { picked = Words.span(k.en, it, char(at)) } }
            override fun longEnd() { picked?.let { model.openLookup(k.block, k.start + it.first, k.start + it.last + 1, k.side) } }
            override fun dragStart() = Unit
            override fun drag(dx: Float) = Unit
            override fun dragEnd(velocity: Float) = Unit
        }
    }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 8.dp, top = 6.dp, bottom = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("英文原句", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = p.en)
            if (!k.orphan) IconBtn(Icons.Volume, "朗读", tint = p.soft) { Speaker.say(context, k.en) }
            IconBtn(Icons.Close, "关闭", tint = p.soft) { model.dismissCards() }
        }
        if (k.orphan) {
            Text("这一段是中文版独有的，英文版里没有对应的内容。", Modifier.padding(end = 12.dp, bottom = 6.dp), style = MaterialTheme.typography.bodyLarge)
        } else {
            Text(
                buildAnnotatedString {
                    append(k.en)
                    picked?.let { addStyle(SpanStyle(background = p.en.copy(alpha = 0.26f)), it.first, it.last + 1) }
                },
                Modifier.padding(end = 12.dp).pointerInput(k) { readerGestures(false, pick) },
                style = MaterialTheme.typography.bodyLarge.copy(fontFamily = LocalLatin.current, fontSize = 18.sp, lineHeight = 28.sp), onTextLayout = { layout = it },
            )
            Row(Modifier.padding(top = 10.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(Platform.peekTip, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = p.faint)
                LineButton("从这句读英文", icon = Icons.Swap, color = p.en) {
                    val at = Pos(k.block, k.start)
                    if (model.parallel) model.leaveParallel(Lang.EN, at) else model.switchLang(model.selection?.let { Pos(it.block, it.start) })
                }
            }
        }
    }
}
