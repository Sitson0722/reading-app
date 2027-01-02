package com.duiye.reader.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
fun Glyph(icon: ImageVector, desc: String? = null, modifier: Modifier = Modifier, tint: Color = LocalPalette.current.ink, size: Dp = 22.dp) =
    Icon(icon, desc, modifier.size(size), tint = tint)

@Composable
fun IconBtn(icon: ImageVector, desc: String, modifier: Modifier = Modifier, tint: Color = LocalPalette.current.ink, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick, modifier.size(48.dp), enabled = enabled) { Icon(icon, desc, Modifier.size(22.dp), tint = if (enabled) tint else tint.copy(alpha = 0.35f)) }
}

/** 主按钮：实心墨色。 */
@Composable
fun SolidButton(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true, color: Color = LocalPalette.current.ink, onClick: () -> Unit) {
    val p = LocalPalette.current
    Button(
        onClick, modifier.heightIn(min = 48.dp), enabled = enabled, shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
        colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = p.bg, disabledContainerColor = p.sunken, disabledContentColor = p.faint),
    ) {
        if (icon != null) { Icon(icon, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)) }
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun LineButton(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true, color: Color = LocalPalette.current.ink, onClick: () -> Unit) {
    OutlinedButton(
        onClick, modifier.heightIn(min = 48.dp), enabled = enabled, shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        border = BorderStroke(1.dp, LocalPalette.current.line), colors = ButtonDefaults.outlinedButtonColors(contentColor = color),
    ) {
        if (icon != null) { Icon(icon, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)) }
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun PageTitle(text: String, modifier: Modifier = Modifier, trailing: @Composable RowScope.() -> Unit = {}) {
    Row(modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
        trailing()
    }
}

@Composable
fun SubBar(title: String, onBack: () -> Unit, trailing: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBtn(Icons.Back, "返回", onClick = onBack)
        Text(title, Modifier.weight(1f).padding(start = 4.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        trailing()
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier.padding(start = 4.dp, top = 22.dp, bottom = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleSmall, color = LocalPalette.current.soft)

@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = LocalPalette.current.surface) { Column(content = content) }

@Composable
fun Hairline(modifier: Modifier = Modifier) = HorizontalDivider(modifier, thickness = 1.dp, color = LocalPalette.current.line)

/** 设置行：左侧标题与说明，右侧控件。 */
@Composable
fun SettingRow(
    title: String, desc: String? = null, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: (() -> Unit)? = null, trailing: @Composable () -> Unit = {},
) {
    Row(
        modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(enabled = enabled, onClick = onClick) else Modifier)
            .heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 10.dp).alpha(if (enabled) 1f else 0.45f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Normal))
            if (desc != null) Text(desc, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodySmall, color = LocalPalette.current.soft)
        }
        trailing()
    }
}

@Composable
fun SwitchRow(title: String, desc: String? = null, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    val p = LocalPalette.current
    Row(
        Modifier.fillMaxWidth().toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 10.dp).alpha(if (enabled) 1f else 0.45f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Normal))
            if (desc != null) Text(desc, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodySmall, color = p.soft)
        }
        Switch(
            checked, null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = p.bg, checkedTrackColor = p.ink, uncheckedThumbColor = p.faint, uncheckedTrackColor = p.sunken, uncheckedBorderColor = p.line,
            ),
        )
    }
}

/** 分段选择。 */
@Composable
fun <T> Segments(options: List<Pair<T, String>>, selected: T, modifier: Modifier = Modifier, accent: (T) -> Color? = { null }, onSelect: (T) -> Unit) {
    val p = LocalPalette.current
    Row(modifier.clip(RoundedCornerShape(10.dp)).background(p.sunken).padding(3.dp).selectableGroup()) {
        for ((v, label) in options) {
            val on = v == selected
            val bg by animateColorAsState(if (on) accent(v) ?: p.surface else Color.Transparent, label = "seg")
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(bg)
                    .selectable(on, role = Role.RadioButton) { onSelect(v) }.heightIn(min = 40.dp).padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center, maxLines = 1,
                    color = if (on) (if (accent(v) != null) p.onAccent else p.ink) else p.soft,
                )
            }
        }
    }
}

/** 步进器：− 数值 +。 */
@Composable
fun Stepper(value: String, onMinus: () -> Unit, onPlus: () -> Unit, modifier: Modifier = Modifier, canMinus: Boolean = true, canPlus: Boolean = true, onValue: (() -> Unit)? = null) {
    val p = LocalPalette.current
    Row(modifier.clip(RoundedCornerShape(10.dp)).background(p.sunken), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onMinus, Modifier.size(44.dp), enabled = canMinus) { Icon(Icons.Minus, "减小", Modifier.size(18.dp), tint = if (canMinus) p.ink else p.faint) }
        Text(
            value, Modifier.widthIn(min = 64.dp).then(if (onValue != null) Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClickLabel = "输入数值", onClick = onValue).padding(vertical = 12.dp) else Modifier),
            style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center, maxLines = 1,
        )
        IconButton(onPlus, Modifier.size(44.dp), enabled = canPlus) { Icon(Icons.Plus, "增大", Modifier.size(18.dp), tint = if (canPlus) p.ink else p.faint) }
    }
}

/** 细线滑块。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InkSlider(value: Float, onChange: (Float) -> Unit, modifier: Modifier = Modifier, range: ClosedFloatingPointRange<Float> = 0f..1f, onDone: () -> Unit = {}) {
    val p = LocalPalette.current
    Slider(
        value, onChange, modifier, valueRange = range, onValueChangeFinished = onDone,
        thumb = { Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) { Box(Modifier.size(16.dp).background(p.ink, CircleShape)) } },
        track = {
            val f = ((value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
            Box(Modifier.fillMaxWidth().height(3.dp).clip(CircleShape).background(p.line)) { Box(Modifier.fillMaxWidth(f).fillMaxHeight().background(p.ink)) }
        },
    )
}

@Composable
fun Tag(text: String, color: Color, modifier: Modifier = Modifier) =
    Text(text, modifier.clip(RoundedCornerShape(5.dp)).background(color.copy(alpha = 0.12f)).padding(horizontal = 6.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall, color = color, maxLines = 1)

@Composable
fun Dot(color: Color, size: Dp = 8.dp) = Box(Modifier.size(size).background(color, CircleShape))

@Composable
fun Modifier.quietClick(enabled: Boolean = true, onClick: () -> Unit): Modifier =
    clickable(remember { MutableInteractionSource() }, null, enabled = enabled, onClick = onClick)

/** 鼠标右键，等同于触屏上的长按。 */
fun Modifier.secondaryClick(key: Any?, onClick: () -> Unit): Modifier = pointerInput(key) {
    awaitPointerEventScope {
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            if (e.type == PointerEventType.Press && e.buttons.isSecondaryPressed) { e.changes.forEach { it.consume() }; onClick() }
        }
    }
}

fun Modifier.hairBorder(color: Color, shape: Shape) = border(1.dp, color, shape)

fun clock(ms: Long): String {
    val s = (ms + 999) / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/** 接在汉字后面时，数字开头才空一格。 */
fun String.spaced() = if (firstOrNull()?.isDigit() == true) " $this" else this

fun minutes(ms: Long): String {
    val m = ms / 60_000
    return when {
        m < 1 && ms > 0 -> "不到 1 分钟"
        m < 60 -> "$m 分钟"
        m % 60 == 0L -> "${m / 60} 小时"
        else -> "${m / 60} 小时 ${m % 60} 分"
    }
}
