package com.duiye.reader.ui

import com.duiye.reader.platform.Platform
import com.duiye.reader.platform.copyText
import com.duiye.reader.platform.shareText
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.duiye.reader.App
import com.duiye.reader.data.LookupGesture
import com.duiye.reader.data.Settings
import com.duiye.reader.data.ThemeMode
import com.duiye.reader.reader.StyleControls
import kotlinx.coroutines.launch

@Composable
fun SettingsPage(app: App, open: (String) -> Unit) {
    val p = LocalPalette.current
    val s by app.settings.flow.collectAsState()
    val hasKey by app.settings.hasKey.collectAsState()
    val set: ((Settings) -> Settings) -> Unit = { app.settings.update(it) }
    val arrow: @Composable () -> Unit = { Glyph(Icons.Right, tint = p.soft, size = 18.dp) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
        PageTitle("设置")
        Column(Modifier.padding(horizontal = 16.dp)) {
            Panel {
                SettingRow("DeepSeek 查词", if (hasKey) "已填写 Key" else "填写 Key 后，${Platform.press}单词能看到它在句子里的意思", onClick = { open("key") }) {
                    if (!hasKey) Tag("未设置", p.warn) else arrow()
                }
            }
            SectionLabel("阅读")
            Panel {
                SettingRow("字体、纸张与排版", "也可以在阅读时点“外观”调整", onClick = { open("style") }, trailing = arrow)
                Hairline(Modifier.padding(horizontal = 16.dp))
                Column(Modifier.padding(16.dp)) {
                    Text("夜间模式", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Normal))
                    Segments(listOf(ThemeMode.SYSTEM to "跟随系统", ThemeMode.LIGHT to "日间", ThemeMode.DARK to "夜间"), s.theme, Modifier.padding(top = 10.dp).fillMaxWidth()) { v -> set { it.copy(theme = v) } }
                    Text("查词手势", Modifier.padding(top = 18.dp), style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Normal))
                    Segments(listOf(LookupGesture.LONG_PRESS to "${Platform.press}单词", LookupGesture.TAP to "单击单词"), s.lookup, Modifier.padding(top = 10.dp).fillMaxWidth()) { v -> set { it.copy(lookup = v) } }
                    if (s.lookup == LookupGesture.TAP) Text("单击英文会查词；翻页请点页边空白处，或左右滑动", Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall, color = p.soft)
                }
                Hairline(Modifier.padding(horizontal = 16.dp))
                SwitchRow("右下角显示语言切换钮", "关掉后仍可双击句子切换", s.floatingSwitch) { v -> set { it.copy(floatingSwitch = v) } }
                SwitchRow("给查过的词加下划线", null, s.markLooked) { v -> set { it.copy(markLooked = v) } }
                if (Platform.touch) SwitchRow("音量键翻页", null, s.volumeKeys) { v -> set { it.copy(volumeKeys = v) } }
                if (Platform.canKeepAwake) SwitchRow("阅读时屏幕常亮", null, s.keepScreenOn) { v -> set { it.copy(keepScreenOn = v) } }
            }
            SectionLabel("帮助")
            Panel {
                SettingRow("使用说明", "手势、对齐、定时怎么用", onClick = { open("help") }, trailing = arrow)
                SettingRow("交给 AI 处理的要求", "让 AI 先把两本书整理成一份双语文本", onClick = { open("prompt") }, trailing = arrow)
                SettingRow("开源许可", null, onClick = { open("licences") }, trailing = arrow)
            }
            val context = LocalContext.current
            val v = remember { Platform.version(context) }
            Text("对页 $v", Modifier.padding(top = 20.dp).align(Alignment.CenterHorizontally), style = MaterialTheme.typography.bodySmall, color = p.faint)
        }
    }
}

@Composable
fun StylePage(app: App, onBack: () -> Unit) {
    val s by app.settings.flow.collectAsState()
    var dark by remember { mutableStateOf(s.theme == ThemeMode.DARK) }
    Column(Modifier.fillMaxSize()) {
        SubBar("字体、纸张与排版", onBack)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 32.dp)) {
            Segments(listOf(false to "日间纸张", true to "夜间纸张"), dark, Modifier.fillMaxWidth()) { dark = it }
            StyleControls(app, s, dark)
        }
    }
}

@Composable
fun KeyPage(app: App, onBack: () -> Unit) {
    val p = LocalPalette.current
    val s by app.settings.flow.collectAsState()
    val hasKey by app.settings.hasKey.collectAsState()
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    var key by remember { mutableStateOf("") }
    var base by remember { mutableStateOf(s.apiBase) }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var state by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun test() {
        busy = true
        state = null
        scope.launch {
            state = try {
                models = app.ai.models()
                true to "连接正常，可以查词了"
            } catch (e: Throwable) {
                false to (e.message ?: "连接失败")
            }
            busy = false
        }
    }
    Column(Modifier.fillMaxSize()) {
        SubBar("DeepSeek 查词", onBack)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 32.dp)) {
            Text("${Platform.press}英文单词时，把这个词和它所在的句子发给 DeepSeek，得到词义、句中含义和容易误解的地方。没有 Key 也能用内置词典查基本释义。", style = MaterialTheme.typography.bodyMedium, color = p.soft)
            OutlinedTextField(
                key, { key = it; state = null }, Modifier.padding(top = 18.dp).fillMaxWidth(), label = { Text("API Key") }, singleLine = true, shape = RoundedCornerShape(12.dp),
                placeholder = { Text(if (hasKey) "已保存，输入新的可替换" else "sk-…") }, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                supportingText = { Text(Platform.keyNote) },
            )
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SolidButton(if (busy) "正在连接" else if (key.isNotBlank()) "保存并测试" else "测试连接", Modifier.weight(1f), enabled = !busy && (key.isNotBlank() || hasKey)) {
                    if (key.isNotBlank()) { app.settings.apiKey = key; key = "" }
                    app.settings.update { it.copy(apiBase = base.trim().ifEmpty { "https://api.deepseek.com" }) }
                    test()
                }
                if (hasKey) LineButton("清除") { app.settings.apiKey = ""; state = null }
            }
            state?.let { (ok, t) ->
                Row(Modifier.padding(top = 12.dp)) {
                    Glyph(if (ok) Icons.Check else Icons.Warn, tint = if (ok) p.ink else p.warn, size = 18.dp)
                    Text(t, Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium, color = if (ok) p.ink else p.warn)
                }
            }
            TextButton({ uri.openUri("https://platform.deepseek.com/api_keys") }, Modifier.padding(top = 4.dp), contentPadding = PaddingValues(0.dp)) {
                Text("去 DeepSeek 开放平台创建 Key", color = p.en); Spacer(Modifier.width(6.dp)); Glyph(Icons.External, tint = p.en, size = 15.dp)
            }
            SectionLabel("高级")
            OutlinedTextField(base, { base = it }, Modifier.fillMaxWidth(), label = { Text("接口地址") }, singleLine = true, shape = RoundedCornerShape(12.dp), supportingText = { Text("兼容 OpenAI 格式的接口也可以用") })
            var menu by remember { mutableStateOf(false) }
            Box(Modifier.padding(top = 8.dp)) {
                OutlinedTextField(
                    s.apiModel, { v -> app.settings.update { it.copy(apiModel = v.trim()) } }, Modifier.fillMaxWidth(), label = { Text("模型") }, singleLine = true, shape = RoundedCornerShape(12.dp),
                    placeholder = { Text("自动选择") }, supportingText = { Text("留空即可，会自动用响应最快的模型") },
                    trailingIcon = { if (models.isNotEmpty()) IconBtn(Icons.More, "选择模型", tint = p.soft) { menu = true } },
                )
                DropdownMenu(menu, { menu = false }, containerColor = p.surface) {
                    DropdownMenuItem({ Text("自动选择") }, { app.settings.update { it.copy(apiModel = "") }; menu = false })
                    for (m in models) DropdownMenuItem({ Text(m) }, { app.settings.update { it.copy(apiModel = m) }; menu = false })
                }
            }
        }
    }
}

@Composable
fun PromptPage(app: App, onBack: () -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val text = remember { app.assets.open("prepare_prompt.txt").bufferedReader().readText() }
    Column(Modifier.fillMaxSize()) {
        SubBar("交给 AI 处理的要求", onBack)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 32.dp)) {
            Text("一般不需要这一步：直接导入两个版本，${Platform.device}会自动对齐。如果译本改动很大，或者手里的文件很乱，可以把下面的要求和两本书一起发给 AI，再把它输出的文本存成 .txt 导入。", style = MaterialTheme.typography.bodyMedium, color = p.soft)
            Row(Modifier.padding(vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SolidButton("复制全部要求", Modifier.weight(1f), icon = Icons.Copy) { copyText(context, text) }
                LineButton(Platform.share, icon = Icons.Share) { shareText(context, text) }
            }
            Panel { SelectionContainer { Text(text, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium) } }
        }
    }
}

@Composable
fun HelpPage(onBack: () -> Unit) = TextPage("使用说明", onBack, Platform.help)

@Composable
fun LicencePage(app: App, onBack: () -> Unit) {
    val text = remember { app.assets.open("licences.txt").bufferedReader().readText() }
    TextPage("开源许可", onBack, text)
}

/** 以“# ”开头的行是小标题。 */
@Composable
private fun TextPage(title: String, onBack: () -> Unit, text: String) {
    Column(Modifier.fillMaxSize()) {
        SubBar(title, onBack)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 40.dp)) {
            for (para in text.trim().split("\n\n")) {
                if (para.startsWith("# ")) Text(para.removePrefix("# "), Modifier.padding(top = 18.dp), style = MaterialTheme.typography.titleMedium)
                else Text(para, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyLarge, color = LocalPalette.current.soft)
            }
        }
    }
}
