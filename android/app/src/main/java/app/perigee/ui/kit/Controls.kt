package app.perigee.ui.kit

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.perigee.ui.Lu
import app.perigee.ui.theme.T
import app.perigee.ui.theme.fit
import app.perigee.ui.theme.pal
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

val CardShape = RoundedCornerShape(20.dp)
val Pill = CircleShape

@Composable
fun Ic(icon: ImageVector, label: String? = null, tint: Color = pal.text, size: Dp = 24.dp, modifier: Modifier = Modifier) = Icon(icon, label, modifier.size(size), tint)

@Composable
fun IconBtn(icon: ImageVector, label: String, enabled: Boolean = true, tint: Color = pal.text, size: Dp = 24.dp, modifier: Modifier = Modifier, onClick: () -> Unit) =
    Box(modifier.size(48.dp).clip(Pill).clickable(enabled, onClickLabel = label, role = Role.Button, onClick = onClick), Alignment.Center) { Ic(icon, label, if (enabled) tint else tint.copy(alpha = .35f), size) }

@Composable
fun RoundBtn(icon: ImageVector, label: String, size: Dp = 40.dp, fill: Color = pal.round, tint: Color = pal.text, iconSize: Dp = 20.dp, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) =
    Box(modifier.sizeIn(48.dp, 48.dp).clip(Pill).clickable(enabled, onClickLabel = label, role = Role.Button, onClick = onClick), Alignment.Center) {
        Box(Modifier.size(size).background(if (enabled) fill else fill.copy(alpha = .4f), Pill), Alignment.Center) { Ic(icon, label, if (enabled) tint else tint.copy(alpha = .4f), iconSize) }
    }

/** The main action of a screen. */
@Composable
fun PrimaryBtn(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, sub: String? = null, enabled: Boolean = true, busy: Boolean = false, fill: Color = pal.accent, on: Color = pal.onAccent, height: Dp = 52.dp, onClick: () -> Unit) =
    Row(
        modifier.defaultMinSize(minHeight = height).clip(Pill).background(if (enabled) fill else pal.quiet.copy(alpha = .7f)).clickable(enabled && !busy, role = Role.Button, onClick = onClick).padding(horizontal = 20.dp, vertical = 8.dp),
        Arrangement.Center, Alignment.CenterVertically,
    ) {
        val c = if (enabled) on else pal.text2.copy(alpha = .55f)
        if (busy) { Blob(22.dp, c); Spacer(Modifier.width(10.dp)) } else if (icon != null) { Ic(icon, null, c, if (sub != null) 26.dp else 20.dp); Spacer(Modifier.width(if (sub != null) 14.dp else 9.dp)) }
        Column(horizontalAlignment = if (sub != null) Alignment.Start else Alignment.CenterHorizontally) {
            Text(text, style = T.button, color = c, maxLines = 2, textAlign = TextAlign.Center)
            if (sub != null) Text(sub, style = T.small, color = c.copy(alpha = .8f), maxLines = 1)
        }
    }

@Composable
fun QuietBtn(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true, fill: Color = pal.quiet, on: Color = pal.accent, onClick: () -> Unit) = PrimaryBtn(text, modifier, icon, null, enabled, false, fill, on, 48.dp, onClick)

@Composable
fun OutlineBtn(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true, color: Color = pal.text, onClick: () -> Unit) =
    Row(modifier.defaultMinSize(minHeight = 48.dp).clip(Pill).border(1.dp, pal.line, Pill).clickable(enabled, role = Role.Button, onClick = onClick).padding(horizontal = 18.dp, vertical = 8.dp), Arrangement.Center, Alignment.CenterVertically) {
        val c = if (enabled) color else color.copy(alpha = .4f)
        if (icon != null) { Ic(icon, null, c, 18.dp); Spacer(Modifier.width(8.dp)) }
        Text(text, style = T.button, color = c)
    }

@Composable
fun TextBtn(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, trailing: ImageVector? = null, enabled: Boolean = true, color: Color = pal.accent, style: TextStyle = T.button, onClick: () -> Unit) =
    Row(modifier.defaultMinSize(minHeight = 48.dp).clip(RoundedCornerShape(12.dp)).clickable(enabled, role = Role.Button, onClick = onClick).padding(horizontal = 8.dp), Arrangement.Center, Alignment.CenterVertically) {
        val c = if (enabled) color else pal.text2.copy(alpha = .5f)
        if (icon != null) { Ic(icon, null, c, 18.dp); Spacer(Modifier.width(7.dp)) }
        Text(text, style = style, color = c, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (trailing != null) { Spacer(Modifier.width(3.dp)); Ic(trailing, null, c, 16.dp) }
    }

/** A thin line that fades to the right, beside a heading. */
@Composable
fun RowScope.FadeLine() = Box(Modifier.weight(1f).padding(horizontal = 12.dp).height(1.dp).background(Brush.horizontalGradient(listOf(pal.accent.copy(alpha = .55f), pal.line.copy(alpha = .1f)))))

/** Heading, a line that takes the room that is left, and something at the right edge. */
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, trailing: @Composable (RowScope.() -> Unit)? = null) {
    val line = Brush.horizontalGradient(listOf(pal.accent.copy(alpha = .55f), pal.line.copy(alpha = .1f)))
    androidx.compose.ui.layout.Layout({
        Text(text, Modifier.semantics { heading() }, style = T.section, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Box(Modifier.height(1.dp).background(line))
        Row(verticalAlignment = Alignment.CenterVertically) { trailing?.invoke(this) }
    }, modifier.fillMaxWidth().padding(top = 18.dp, bottom = 6.dp).heightIn(min = 32.dp)) { m, c ->
        val gap = 12.dp.roundToPx(); val loose = c.copy(minWidth = 0, minHeight = 0)
        val end = m[2].measure(loose.copy(maxWidth = c.maxWidth * 3 / 5))
        val title = m[0].measure(loose.copy(maxWidth = (c.maxWidth - end.width - if (end.width > 0) gap else 0).coerceAtLeast(0)))
        val w = (c.maxWidth - title.width - end.width - gap * 2).coerceAtLeast(0)
        val rule = m[1].measure(androidx.compose.ui.unit.Constraints.fixedWidth(w))
        val h = maxOf(title.height, end.height, c.minHeight)
        layout(c.maxWidth, h) { title.placeRelative(0, (h - title.height) / 2); if (w > gap) rule.placeRelative(title.width + gap, (h - rule.height) / 2); end.placeRelative(c.maxWidth - end.width, (h - end.height) / 2) }
    }
}

/** "18 this month ›" */
@Composable
fun CountLink(text: String, onClick: () -> Unit) =
    Row(Modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClick = onClick).padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = T.small.copy(fontWeight = FontWeight.Medium), color = pal.accent)
        Ic(Lu.ChevronRight, null, pal.accent, 15.dp)
    }

@Composable
fun CountText(text: String) = Text(text, style = T.small, color = pal.text2)

@Composable
fun GroupLabel(text: String, modifier: Modifier = Modifier, trailing: @Composable (RowScope.() -> Unit)? = null) =
    Row(modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 22.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text.uppercase(), Modifier.semantics { heading() }, style = T.group, color = pal.text2)
        FadeLine()
        trailing?.invoke(this)
    }

@Composable
fun Footnote(text: String, modifier: Modifier = Modifier) = Text(text, modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp), style = T.small, color = pal.text2)

@Composable
fun Card(modifier: Modifier = Modifier, pad: PaddingValues = PaddingValues(0.dp), fill: Color = pal.card, shape: Shape = CardShape, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().clip(shape).background(fill).border(1.dp, pal.line, shape).padding(pad), content = content)

@Composable
fun Line(start: Dp = 16.dp) = Box(Modifier.padding(start = start).fillMaxWidth().height(1.dp).background(pal.line.copy(alpha = .7f)))

/** One row of a settings card. Everything a row can hold is optional. */
@Composable
fun CardRow(
    title: String, desc: String? = null, icon: ImageVector? = null, value: String? = null, enabled: Boolean = true, descColor: Color? = null, titleColor: Color? = null,
    modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, role: Role = Role.Button, state: String? = null, trailing: @Composable (RowScope.() -> Unit)? = null,
) = Row(
    modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(enabled, role = role, onClick = onClick) else Modifier).semantics(mergeDescendants = true) { if (state != null) stateDescription = state }
        .alpha(if (enabled) 1f else .42f).defaultMinSize(minHeight = 58.dp).padding(horizontal = 16.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    if (icon != null) { Ic(icon, null, titleColor ?: pal.text2, 21.dp); Spacer(Modifier.width(12.dp)) }
    Column(Modifier.weight(1f)) {
        Text(title, style = T.row, color = titleColor ?: pal.text)
        if (desc != null) Text(desc, style = T.small, color = descColor ?: pal.text2)
    }
    if (value != null) Text(value, Modifier.padding(start = 12.dp).widthIn(max = 190.dp), style = T.body, color = pal.text2, textAlign = TextAlign.End, maxLines = 2, overflow = TextOverflow.Ellipsis)
    trailing?.invoke(this)
}

@Composable fun LinkRow(title: String, desc: String? = null, icon: ImageVector? = null, value: String? = null, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) =
    CardRow(title, desc, icon, value, enabled, modifier = modifier, onClick = onClick) { Spacer(Modifier.width(8.dp)); Ic(Lu.ChevronRight, null, pal.text2, 19.dp) }
@Composable fun ExternalRow(title: String, desc: String? = null, icon: ImageVector? = null, onClick: () -> Unit) =
    CardRow(title, desc, icon, onClick = onClick) { Ic(Lu.ExternalLink, null, pal.text2, 18.dp) }
@Composable fun ToggleRow(title: String, on: Boolean, desc: String? = null, icon: ImageVector? = null, enabled: Boolean = true, descColor: Color? = null, onChange: (Boolean) -> Unit) =
    CardRow(title, desc, icon, enabled = enabled, descColor = descColor, onClick = { onChange(!on) }, role = Role.Switch, state = if (on) "On" else "Off") { Spacer(Modifier.width(12.dp)); Switch(on, enabled) }
@Composable fun CheckRow(title: String, on: Boolean, desc: String? = null, icon: ImageVector? = null, enabled: Boolean = true, onClick: () -> Unit) =
    CardRow(title, desc, icon, enabled = enabled, onClick = onClick, role = Role.RadioButton, state = if (on) "Selected" else null) { if (on) { Spacer(Modifier.width(8.dp)); Ic(Lu.Check, null, pal.accent, 20.dp) } }
@Composable fun ActionRow(title: String, icon: ImageVector? = null, desc: String? = null, danger: Boolean = false, enabled: Boolean = true, accent: Boolean = false, onClick: () -> Unit) =
    CardRow(title, desc, icon, enabled = enabled, titleColor = if (danger) pal.danger else if (accent) pal.accent else null, onClick = onClick)

/** The knob only. The row around it is what gets tapped. */
@Composable
fun Switch(on: Boolean, enabled: Boolean = true) {
    val x by animateDpAsState(if (on) 24.dp else 5.dp, label = "knob")
    val fill by animateColorAsState(if (on) pal.accent else pal.sheet.copy(alpha = .35f), label = "track")
    Box(Modifier.size(52.dp, 32.dp).alpha(if (enabled) 1f else .5f).background(fill, Pill).then(if (on) Modifier else Modifier.border(1.5.dp, lerpColor(pal.line, pal.accent, .4f), Pill)), Alignment.CenterStart) {
        Box(Modifier.offset(x = x).size(if (on) 23.dp else 18.dp).background(if (on) pal.onAccent else lerpColor(pal.line, pal.accent, .55f), Pill))
    }
}

fun lerpColor(a: Color, b: Color, t: Float) = androidx.compose.ui.graphics.lerp(a, b, t)

data class Seg<T>(val value: T, val label: String, val icon: ImageVector? = null, val count: Int? = null)

/** Pills that touch each other. Gold switches what a page shows; quiet is for options inside reader settings. */
@Composable
fun <T> Segmented(options: List<Seg<T>>, value: T, modifier: Modifier = Modifier, quiet: Boolean = false, height: Dp = 44.dp, weights: Boolean = true, onChange: (T) -> Unit) =
    Row(modifier.then(if (weights) Modifier.fillMaxWidth() else Modifier).height(IntrinsicSize.Min), Arrangement.spacedBy(3.dp)) {
        options.forEachIndexed { i, o ->
            val on = o.value == value
            val first = i == 0; val last = i == options.lastIndex
            val shape = if (on) RoundedCornerShape(50) else RoundedCornerShape(if (first) 22.dp else 7.dp, if (last) 22.dp else 7.dp, if (last) 22.dp else 7.dp, if (first) 22.dp else 7.dp)
            val fill = when { on && quiet -> pal.quietOn; on -> pal.accent; quiet -> pal.quiet; else -> pal.segment }
            val ink = when { on && quiet -> pal.onQuiet; on -> pal.onAccent; else -> pal.text }
            Row(
                (if (weights) Modifier.weight(1f + (o.label.length / 26f)) else Modifier).fillMaxHeight().defaultMinSize(minHeight = height).clip(shape).background(fill)
                    .clickable(role = Role.Tab) { onChange(o.value) }.semantics { selected = on }.padding(horizontal = 8.dp, vertical = 6.dp),
                Arrangement.Center, Alignment.CenterVertically,
            ) {
                if (o.icon != null) { Ic(o.icon, null, ink, 17.dp); Spacer(Modifier.width(6.dp)) }
                Text(o.label + if (o.count != null) " ${o.count}" else "", style = T.button.copy(fontSize = 14.sp, lineHeight = 17.sp), color = ink, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }

/** A label that opens choices or switches a filter. */
@Composable
fun Chip(text: String, on: Boolean = false, icon: ImageVector? = null, trailing: ImageVector? = null, enabled: Boolean = true, round: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = if (round) RoundedCornerShape(50) else RoundedCornerShape(9.dp)
    Row(
        modifier.defaultMinSize(minHeight = 38.dp).clip(shape).background(if (on) pal.quietOn else if (round) pal.quiet else Color.Transparent).border(1.dp, if (on && round) pal.accent.copy(alpha = .5f) else pal.line, shape)
            .clickable(enabled, role = Role.Button, onClick = onClick).semantics { selected = on }.padding(horizontal = 13.dp, vertical = 7.dp),
        Arrangement.Center, Alignment.CenterVertically,
    ) {
        val c = if (on) pal.onQuiet else pal.text
        if (icon != null) { Ic(icon, null, c, 16.dp); Spacer(Modifier.width(6.dp)) }
        Text(text, style = T.button.copy(fontSize = 14.sp), color = if (enabled) c else c.copy(alpha = .4f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (trailing != null) { Spacer(Modifier.width(5.dp)); Ic(trailing, null, c, 15.dp) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Chips(modifier: Modifier = Modifier, gap: Dp = 9.dp, content: @Composable FlowRowScope.() -> Unit) = FlowRow(modifier, Arrangement.spacedBy(gap), Arrangement.spacedBy(gap), content = content)

/** A small label with a colour of its own: a file format, a state. */
@Composable
fun Tag(text: String, color: Color = pal.text2, icon: ImageVector? = null, filled: Boolean = true, modifier: Modifier = Modifier) {
    val tone = pal.fit(color); val ink = if (pal.dark) lerpColor(tone, Color.White, .22f) else lerpColor(tone, Color.Black, .3f)
    Row(modifier.clip(Pill).background(if (filled) tone.copy(alpha = .16f) else Color.Transparent).border(1.dp, tone.copy(alpha = .5f), Pill).padding(horizontal = 9.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { Ic(icon, null, ink, 13.dp); Spacer(Modifier.width(4.dp)) }
        Text(text, style = T.tiny.copy(fontWeight = FontWeight.SemiBold, letterSpacing = .4.sp), color = ink, maxLines = 1)
    }
}

/** A grid cell with a drawing, a name and a line. The chosen one has an accent outline and a check. */
@Composable
fun PickCard(on: Boolean, title: String, desc: String? = null, modifier: Modifier = Modifier, check: Boolean = true, side: Boolean = false, drawing: @Composable BoxScope.() -> Unit) =
    Box(modifier) {
        val shape = RoundedCornerShape(14.dp)
        val body = Modifier.fillMaxWidth().clip(shape).background(if (on) pal.quietOn.copy(alpha = .55f) else pal.quiet.copy(alpha = .6f)).border(if (on) 2.dp else 1.dp, if (on) pal.accent else pal.line.copy(alpha = .6f), shape).padding(9.dp)
        if (side) Row(body.heightIn(min = 76.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(54.dp), Alignment.Center, content = drawing)
            Column(Modifier.padding(start = 9.dp)) { Text(title, style = T.rowBold.copy(fontSize = 15.sp)); if (desc != null) Text(desc, style = T.small, color = pal.text2) }
        } else Column(body, horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.fillMaxWidth(), Alignment.Center, content = drawing)
            Text(title, Modifier.padding(top = 6.dp), style = T.small.copy(fontWeight = FontWeight.SemiBold), textAlign = TextAlign.Center, maxLines = 2)
            if (desc != null) Text(desc, style = T.tiny, color = pal.text2, textAlign = TextAlign.Center)
        }
        if (on && check) Box(Modifier.align(Alignment.TopEnd).padding(5.dp).size(22.dp).background(pal.accent, Pill), Alignment.Center) { Ic(Lu.Check, null, pal.onAccent, 14.dp) }
    }

fun Modifier.pick(on: Boolean, label: String? = null, onClick: () -> Unit): Modifier = this.clip(RoundedCornerShape(16.dp)).clickable(role = Role.RadioButton, onClick = onClick).semantics { selected = on; if (label != null) contentDescription = label }

/** Thin track, tall thin handle. [ticks] are small dots, for chapters. */
@Composable
fun Track(value: Float, onChange: (Float) -> Unit, modifier: Modifier = Modifier, onDone: () -> Unit = {}, ticks: List<Float> = emptyList(), color: Color = pal.accent, back: Color = pal.quietOn.copy(alpha = .8f), label: String = "Slider", enabled: Boolean = true) {
    val change by rememberUpdatedState(onChange); val done by rememberUpdatedState(onDone)
    Canvas(
        modifier.height(44.dp).fillMaxWidth()
            .semantics { contentDescription = label; progressBarRangeInfo = androidx.compose.ui.semantics.ProgressBarRangeInfo(value.coerceIn(0f, 1f), 0f..1f); setProgress { change(it.coerceIn(0f, 1f)); done(); true } }
            .then(if (!enabled) Modifier else Modifier.pointerInput(Unit) { detectTapGestures { change((it.x / size.width).coerceIn(0f, 1f)); done() } }
                .pointerInput(Unit) { detectHorizontalDragGestures(onDragStart = { change((it.x / size.width).coerceIn(0f, 1f)) }, onDragEnd = { done() }, onDragCancel = { done() }) { p, _ -> p.consume(); change((p.position.x / size.width).coerceIn(0f, 1f)) } }),
    ) {
        val y = size.height / 2; val h = 4.dp.toPx(); val v = value.coerceIn(0f, 1f); val gap = 6.dp.toPx(); val x = (v * size.width).coerceIn(2.dp.toPx(), size.width - 2.dp.toPx())
        if (x + gap < size.width) drawRoundRect(back, Offset(x + gap, y - h / 2), Size(size.width - x - gap, h), CornerRadius(h))
        if (x - gap > 0) drawRoundRect(color, Offset(0f, y - h / 2), Size(x - gap, h), CornerRadius(h))
        for (t in ticks) if (kotlin.math.abs(t * size.width - x) > gap) drawCircle(if (t < v) color.copy(alpha = .4f) else lerpColor(back, Color.White, .4f), 1.3.dp.toPx(), Offset(t * size.width, y))
        drawRoundRect(color, Offset(x - 1.75.dp.toPx(), y - 13.dp.toPx()), Size(3.5.dp.toPx(), 26.dp.toPx()), CornerRadius(2.dp.toPx()))
    }
}

/** Name at the left, track, value at the right. */
@Composable
fun SliderRow(title: String, value: Float, range: ClosedFloatingPointRange<Float>, text: String, step: Float = 0f, desc: String? = null, modifier: Modifier = Modifier, onDone: () -> Unit = {}, onChange: (Float) -> Unit) =
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.width(98.dp), style = T.body)
            Track((value - range.start) / (range.endInclusive - range.start), {
                val raw = range.start + it * (range.endInclusive - range.start)
                onChange(if (step > 0) ((raw / step).roundToInt() * step).coerceIn(range) else raw)
            }, Modifier.weight(1f), onDone, label = title)
            Text(text, Modifier.width(58.dp), style = T.body, textAlign = TextAlign.End, maxLines = 1)
        }
        if (desc != null) Text(desc, Modifier.padding(bottom = 8.dp), style = T.small, color = pal.text2)
    }

@Composable
fun Stepper(value: String, label: String? = null, modifier: Modifier = Modifier, minus: ImageVector = Lu.Minus, plus: ImageVector = Lu.Plus, canDown: Boolean = true, canUp: Boolean = true, big: Boolean = false, onDown: () -> Unit, onUp: () -> Unit) =
    Row(modifier.fillMaxWidth().clip(Pill).background(pal.quiet).defaultMinSize(minHeight = 54.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        IconBtn(minus, "Less", canDown, size = 20.dp, modifier = Modifier.padding(start = 8.dp), onClick = onDown)
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(value, style = if (big) T.figure else T.row.copy(fontWeight = FontWeight.SemiBold, fontSize = 19.sp))
            if (label != null) Text(label, style = T.small, color = pal.text2)
        }
        IconBtn(plus, "More", canUp, size = 20.dp, modifier = Modifier.padding(end = 8.dp), onClick = onUp)
    }

/** Jump straight to a value. */
@Composable
fun <T> Presets(options: List<Pair<T, String>>, value: T?, perRow: Int, modifier: Modifier = Modifier, quiet: Boolean = false, onPick: (T) -> Unit) =
    Column(modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        options.chunked(perRow).forEach { row ->
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) {
                row.forEach { (v, name) ->
                    val on = v == value
                    Box(Modifier.weight(1f).defaultMinSize(minHeight = 42.dp).clip(if (on) RoundedCornerShape(50) else RoundedCornerShape(12.dp)).background(if (on) (if (quiet) pal.quietOn else pal.accent) else pal.quiet).clickable(role = Role.Button) { onPick(v) }.semantics { selected = on }, Alignment.Center) {
                        Text(name, style = T.button.copy(fontSize = 14.sp), color = if (on) (if (quiet) pal.onQuiet else pal.onAccent) else pal.text)
                    }
                }
                repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }

/** Plain text entry with a hint, used by every field in the app. */
@Composable
fun Input(
    value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier, style: TextStyle = T.row, single: Boolean = true, lines: Int = 1, keyboard: KeyboardType = KeyboardType.Text,
    action: ImeAction = if (single) ImeAction.Done else ImeAction.Default, onAction: () -> Unit = {}, focus: FocusRequester? = null, secret: VisualTransformation = VisualTransformation.None, enabled: Boolean = true, onFocus: (Boolean) -> Unit = {}, correct: Boolean = true,
) {
    val keys = LocalSoftwareKeyboardController.current
    BasicTextField(
        value, onChange, modifier.then(if (focus != null) Modifier.focusRequester(focus) else Modifier).onFocusChanged { onFocus(it.isFocused) }.semantics { contentDescription = hint }, enabled, textStyle = style.copy(color = if (enabled) pal.text else pal.text2), singleLine = single, minLines = lines,
        cursorBrush = SolidColor(pal.accent), visualTransformation = secret, keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = action, autoCorrectEnabled = correct),
        keyboardActions = KeyboardActions(onAny = { keys?.hide(); onAction() }),
        decorationBox = { inner -> Box { if (value.isEmpty()) Text(hint, style = style, color = pal.text2.copy(alpha = .8f), maxLines = if (single) 1 else 3, overflow = TextOverflow.Ellipsis); inner() } },
    )
}

@Composable
fun SearchBox(value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier, outlined: Boolean = false, autoFocus: Boolean = false, onSearch: () -> Unit = {}, onFocus: (Boolean) -> Unit = {}, trailing: @Composable (RowScope.() -> Unit)? = null) {
    var focused by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    if (autoFocus) LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Row(
        modifier.fillMaxWidth().height(56.dp).clip(Pill).background(if (outlined) Color.Transparent else pal.field).then(if (outlined || focused) Modifier.border(1.dp, if (focused) pal.accent else lerpColor(pal.line, pal.accent, .4f), Pill) else Modifier)
            .pointerInput(Unit) { detectTapGestures { runCatching { focus.requestFocus() } } }.padding(start = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Ic(Lu.Search, null, pal.text2, 21.dp)
        Input(value, onChange, hint, Modifier.weight(1f).padding(start = 13.dp), action = ImeAction.Search, onAction = onSearch, focus = focus, correct = false, onFocus = { focused = it; onFocus(it) })
        trailing?.invoke(this)
        if (value.isNotEmpty()) IconBtn(Lu.X, "Clear", size = 20.dp) { onChange("") } else Spacer(Modifier.width(16.dp))
    }
}

/** A box for longer text with an accent outline while typing. */
@Composable
fun TextArea(value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier, lines: Int = 5, autoFocus: Boolean = false) {
    var focused by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    if (autoFocus) LaunchedEffect(Unit) { kotlinx.coroutines.delay(250); runCatching { focus.requestFocus() } }
    Box(modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).border(if (focused) 2.dp else 1.dp, if (focused) pal.accent else lerpColor(pal.line, pal.accent, .3f), RoundedCornerShape(14.dp)).padding(14.dp)) {
        Input(value, onChange, hint, Modifier.fillMaxWidth(), T.body.copy(fontSize = 16.sp), single = false, lines = lines, focus = focus, onFocus = { focused = it })
    }
}

/** Label above, value below. */
@Composable
fun LabeledInput(label: String, value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier, single: Boolean = false, keyboard: KeyboardType = KeyboardType.Text, trailing: @Composable (RowScope.() -> Unit)? = null, badge: @Composable (RowScope.() -> Unit)? = null, enabled: Boolean = true, action: ImeAction = ImeAction.Default, onAction: () -> Unit = {}) =
    Column(modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 12.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 34.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) { Text(label, style = T.small, color = pal.text2); Row { trailing?.invoke(this) } }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Input(value, onChange, hint, Modifier.weight(1f).padding(end = 12.dp), single = single, keyboard = keyboard, enabled = enabled, action = action, onAction = onAction)
            badge?.invoke(this)
        }
    }

/** The gold shape that keeps changing while something loads. */
@Composable
fun Blob(size: Dp = 46.dp, color: Color = pal.accent) {
    val move = rememberInfiniteTransition(label = "blob")
    val t by move.animateFloat(0f, 1f, infiniteRepeatable(tween(4200, easing = LinearEasing), RepeatMode.Restart), label = "t")
    Canvas(Modifier.size(size).semantics { contentDescription = "Loading" }) {
        val path = Path(); val r = this.size.minDimension / 2; val a = t * 2 * PI
        val lobes = 3 + ((t * 4).toInt() % 4)
        val depth = (.16 * (0.5 - 0.5 * cos((t * 4 % 1) * 2 * PI))).toFloat()
        for (i in 0..72) {
            val th = i / 72.0 * 2 * PI
            val k = r * (.84f + depth * sin(lobes * th + a).toFloat())
            val p = Offset(center.x + k * cos(th + a).toFloat(), center.y + k * sin(th + a).toFloat())
            if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
        }
        path.close()
        drawPath(path, color)
    }
}

@Composable
fun Loading(text: String? = null, modifier: Modifier = Modifier) = Column(modifier.fillMaxWidth().padding(36.dp), Arrangement.Center, Alignment.CenterHorizontally) {
    Blob()
    if (text != null) Text(text, Modifier.padding(top = 16.dp), color = pal.text2, textAlign = TextAlign.Center)
}

/** Says what will appear here, and how. */
@Composable
fun Empty(icon: ImageVector, title: String, text: String? = null, modifier: Modifier = Modifier, action: String? = null, actionIcon: ImageVector? = null, onAction: () -> Unit = {}) =
    Column(modifier.fillMaxWidth().padding(horizontal = 26.dp, vertical = 34.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Ic(icon, null, pal.text2, 34.dp)
        Text(title, Modifier.padding(top = 14.dp), style = T.rowBold, textAlign = TextAlign.Center)
        if (text != null) Text(text, Modifier.padding(top = 6.dp), color = pal.text2, textAlign = TextAlign.Center)
        if (action != null) PrimaryBtn(action, Modifier.padding(top = 18.dp), actionIcon, onClick = onAction)
    }

@Composable
fun Failed(message: String, modifier: Modifier = Modifier, onRetry: () -> Unit) = Empty(Lu.CloudOff, message, null, modifier, "Try again", Lu.RotateCw, onRetry)

/** A message inside the page. */
@Composable
fun Notice(text: String, icon: ImageVector = Lu.Info, modifier: Modifier = Modifier, action: String? = null, actionIcon: ImageVector? = null, onAction: () -> Unit = {}, onClose: (() -> Unit)? = null) =
    Card(modifier) {
        Row(Modifier.padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Ic(icon, null, pal.text2, 19.dp)
            Text(text, Modifier.weight(1f).padding(horizontal = 11.dp, vertical = 4.dp), style = T.body)
            if (action != null) TextBtn(action, icon = actionIcon, onClick = onAction)
            if (onClose != null) IconBtn(Lu.X, "Close", size = 18.dp, onClick = onClose)
        }
    }

/** Five stars. With [onRate] they can be tapped or dragged, in half steps. */
@Composable
fun Stars(value: Double?, size: Dp = 16.dp, color: Color = pal.star, gap: Dp = 2.dp, modifier: Modifier = Modifier, onRate: ((Double) -> Unit)? = null) {
    val rate by rememberUpdatedState(onRate)
    val m = if (onRate == null) modifier else modifier.pointerInput(Unit) {
        fun at(x: Float) = ((x / this.size.width * 10).toInt() + 1).coerceIn(1, 10) / 2.0
        detectTapGestures { rate?.invoke(at(it.x)) }
    }.pointerInput(Unit) { detectHorizontalDragGestures { p, _ -> rate?.invoke(((p.position.x / this.size.width * 10).toInt() + 1).coerceIn(1, 10) / 2.0) } }
    Row(m.semantics { contentDescription = if (value == null) "Not rated" else "${app.perigee.core.trim(value)} of 5 stars"; if (onRate != null) role = Role.Button }, Arrangement.spacedBy(gap)) {
        for (i in 1..5) Star(((value ?: 0.0) - (i - 1)).coerceIn(0.0, 1.0).toFloat(), size, color)
    }
}

private val STAR = lazy { androidx.compose.ui.graphics.vector.PathParser().parsePathString("M11.525 2.295a.53.53 0 0 1 .95 0l2.31 4.679a2.123 2.123 0 0 0 1.595 1.16l5.166.756a.53.53 0 0 1 .294.904l-3.736 3.638a2.123 2.123 0 0 0-.611 1.878l.882 5.14a.53.53 0 0 1-.771.56l-4.618-2.428a2.122 2.122 0 0 0-1.973 0L6.396 21.01a.53.53 0 0 1-.77-.56l.881-5.139a2.122 2.122 0 0 0-.611-1.879L2.16 9.795a.53.53 0 0 1 .294-.906l5.165-.755a2.122 2.122 0 0 0 1.597-1.16z").toPath() }

@Composable
private fun Star(fill: Float, size: Dp, color: Color) = Canvas(Modifier.size(size)) {
    val k = this.size.width / 24f
    drawContext.canvas.save(); drawContext.transform.scale(k, k, Offset.Zero)
    drawPath(STAR.value, color.copy(alpha = .85f), style = androidx.compose.ui.graphics.drawscope.Stroke(1.6f))
    if (fill > 0) { drawContext.transform.clipRect(0f, 0f, 24f * fill, 24f); drawPath(STAR.value, color) }
    drawContext.canvas.restore()
}

/** A ring that fills, for a score or a goal. */
@Composable
fun Ring(value: Float, size: Dp, color: Color = pal.accent, back: Color = pal.quietOn, width: Dp = 3.dp, content: @Composable BoxScope.() -> Unit = {}) = Box(Modifier.size(size), Alignment.Center) {
    Canvas(Modifier.size(size)) {
        val s = androidx.compose.ui.graphics.drawscope.Stroke(width.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round); val o = width.toPx() / 2
        val area = Size(this.size.width - 2 * o, this.size.height - 2 * o)
        drawArc(back, 0f, 360f, false, Offset(o, o), area, style = s)
        if (value > 0) drawArc(color, -90f, 360f * value.coerceIn(0f, 1f), false, Offset(o, o), area, style = s)
    }
    content()
}

@Composable
fun Bar(value: Float, modifier: Modifier = Modifier, color: Color = pal.accent, height: Dp = 4.dp, back: Color = pal.quietOn.copy(alpha = .7f)) =
    Box(modifier.fillMaxWidth().height(height).clip(Pill).background(back)) { Box(Modifier.fillMaxHeight().fillMaxWidth(value.coerceIn(0f, 1f)).background(color, Pill)) }

/** Small tile with a round icon, a name and its state in words. */
@Composable
fun TileToggle(title: String, state: String, icon: ImageVector, on: Boolean, modifier: Modifier = Modifier, onReset: (() -> Unit)? = null, onClick: () -> Unit) =
    Row(modifier.clip(RoundedCornerShape(16.dp)).background(pal.quiet).clickable(role = Role.Switch, onClick = onClick).semantics(true) { stateDescription = state }.defaultMinSize(minHeight = 54.dp).padding(9.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(34.dp).background(if (on) pal.accent else pal.round, Pill), Alignment.Center) { Ic(icon, null, if (on) pal.onAccent else pal.text, 18.dp) }
        Column(Modifier.weight(1f).padding(start = 9.dp)) { Text(title, style = T.small.copy(fontWeight = FontWeight.SemiBold), maxLines = 2); Text(state, style = T.tiny.copy(fontSize = 12.sp), color = pal.text2, maxLines = 1) }
        if (onReset != null) Box(Modifier.size(28.dp).clip(Pill).clickable(onClickLabel = "Reset $title", onClick = onReset), Alignment.Center) { Ic(Lu.Undo2, "Reset $title", pal.accent, 15.dp) }
    }

fun Modifier.quietClick(onClick: () -> Unit): Modifier = this.pointerInput(onClick) { detectTapGestures { onClick() } }

/** Tap and press-and-hold on the same thing, such as a cover. */
@Composable
fun Modifier.press(label: String? = null, onLong: (() -> Unit)? = null, onClick: () -> Unit): Modifier =
    this.combinedClickable(remember { MutableInteractionSource() }, androidx.compose.foundation.LocalIndication.current, onClickLabel = label, onLongClickLabel = if (onLong != null) "Actions" else null, onLongClick = onLong, onClick = onClick)

@Composable
fun Dot(color: Color = pal.accent, size: Dp = 7.dp, modifier: Modifier = Modifier) = Box(modifier.size(size).background(pal.fit(color), Pill))

@Composable
fun Modifier.outlined(on: Boolean, shape: Shape = RoundedCornerShape(14.dp)): Modifier = this.border(BorderStroke(if (on) 2.dp else 1.dp, if (on) pal.accent else pal.line), shape)

@Composable fun Gap(h: Dp = 12.dp) = Spacer(Modifier.height(h))
