package app.perigee.ui.kit

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import app.perigee.core.Toast
import app.perigee.core.Toasts
import app.perigee.ui.Lu
import app.perigee.ui.theme.T
import app.perigee.ui.theme.pal
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** One line of a menu. With [sub] it opens another list in place; with [toggle] it flips and the menu stays open. */
data class Item(
    val text: String, val icon: ImageVector? = null, val desc: String? = null, val enabled: Boolean = true, val checked: Boolean = false, val danger: Boolean = false,
    val toggle: Boolean? = null, val sub: List<Block>? = null, val undo: Boolean = false, val stay: Boolean = false, val color: Color? = null, val onClick: () -> Unit = {},
)
/** Related items share a block. A thin gap separates blocks. */
data class Block(val items: List<Item>, val title: String? = null)
fun block(vararg items: Item?, title: String? = null) = Block(items.filterNotNull(), title)

private class Beside(private val margin: Int, private val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val right = anchorBounds.center.x > windowSize.width / 2
        val x = (if (right) anchorBounds.right - popupContentSize.width else anchorBounds.left).coerceIn(margin, maxOf(margin, windowSize.width - popupContentSize.width - margin))
        val below = anchorBounds.bottom + gap
        val above = anchorBounds.top - popupContentSize.height - gap
        val y = when {
            below + popupContentSize.height <= windowSize.height - margin -> below
            above >= margin -> above
            else -> windowSize.height - popupContentSize.height - margin
        }
        return IntOffset(x, y.coerceAtLeast(margin))
    }
}

/** Put this inside the same Box as the button it belongs to. */
@Composable
fun Menu(open: Boolean, blocks: List<Block>, width: Int = 212, onClose: () -> Unit) {
    if (!open) return
    val density = LocalDensity.current
    val place = remember { with(density) { Beside(10.dp.roundToPx(), 4.dp.roundToPx()) } }
    val path = remember { mutableStateListOf<String>() }
    val shown = remember { MutableTransitionState(false).apply { targetState = true } }
    var current = blocks
    var title: String? = null
    for (name in path) { current.flatMap { it.items }.firstOrNull { it.text == name }?.let { current = it.sub.orEmpty(); title = it.text } }
    Popup(place, onClose, PopupProperties(focusable = true)) {
        AnimatedVisibility(shown, enter = fadeIn() + scaleIn(initialScale = .92f, transformOrigin = TransformOrigin(.9f, 0f))) {
            Column(Modifier.widthIn(width.dp, 320.dp).width(androidx.compose.foundation.layout.IntrinsicSize.Max).heightIn(max = (LocalConfiguration.current.screenHeightDp * .72f).dp).shadow(10.dp, RoundedCornerShape(14.dp)).clip(RoundedCornerShape(14.dp)).background(pal.line.compositeOver(pal.sheet)).verticalScroll(rememberScrollState()), Arrangement.spacedBy(1.dp)) {
                if (title != null) Group { Row(Modifier.fillMaxWidth().clickable { path.removeAt(path.lastIndex) }.padding(horizontal = 14.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) { Ic(Lu.ChevronLeft, "Back", pal.text, 19.dp); Text(title!!, Modifier.padding(start = 10.dp), style = T.rowBold) } }
                current.forEach { b ->
                    Group {
                        if (b.title != null) Text(b.title, Modifier.padding(start = 16.dp, top = 11.dp, bottom = 3.dp, end = 16.dp), style = T.small, color = pal.text2)
                        b.items.forEach { i -> MenuRow(i) { if (i.sub != null) path += i.text else { i.onClick(); if (i.toggle == null && !i.stay) onClose() } } }
                    }
                }
            }
        }
    }
}

@Composable
private fun Group(content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxWidth().background(pal.card.compositeOver(pal.sheet)).padding(4.dp), content = content)

@Composable
private fun MenuRow(i: Item, onClick: () -> Unit) {
    val ink = if (i.danger) pal.danger else if (i.checked) pal.onSelectedRow else pal.text
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (i.checked) pal.selectedRow else Color.Transparent).clickable(i.enabled, role = if (i.toggle != null) Role.Switch else Role.Button, onClick = onClick)
            .semantics(true) { selected = i.checked; i.toggle?.let { stateDescription = if (it) "On" else "Off" } }.alpha(if (i.enabled) 1f else .45f).heightIn(min = 46.dp).padding(horizontal = 11.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (i.color != null) Dot(i.color, 14.dp, Modifier.padding(end = 11.dp))
        if (i.icon != null) { Ic(i.icon, null, ink, 20.dp); Spacer(Modifier.width(11.dp)) }
        Column(Modifier.weight(1f)) { Text(i.text, style = T.button.copy(fontWeight = FontWeight.Medium), color = ink); if (i.desc != null) Text(i.desc, style = T.small, color = if (i.checked) ink.copy(alpha = .8f) else pal.text2) }
        if (i.toggle != null) { Spacer(Modifier.width(14.dp)); Switch(i.toggle) }
        if (i.checked) { Spacer(Modifier.width(12.dp)); Ic(Lu.Check, null, pal.accent, 18.dp) }
        if (i.sub != null) { Spacer(Modifier.width(12.dp)); Ic(Lu.ChevronRight, null, pal.text2, 18.dp) }
        if (i.undo) { Spacer(Modifier.width(12.dp)); Ic(Lu.Undo2, null, pal.accent, 17.dp) }
    }
}

/** A settings row whose value opens a small menu over it. */
@Composable
fun <T> DropdownRow(title: String, options: List<Pair<T, String>>, value: T, desc: String? = null, icon: ImageVector? = null, enabled: Boolean = true, onChange: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        CardRow(title, desc, icon, enabled = enabled, onClick = { open = true }) {
            Box(Modifier.padding(start = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(options.firstOrNull { it.first == value }?.second.orEmpty(), Modifier.widthIn(max = 170.dp), style = app.perigee.ui.theme.T.body.copy(fontWeight = FontWeight.Medium), color = pal.accent, textAlign = TextAlign.End, maxLines = 2)
                    Ic(Lu.ChevronsUpDown, null, pal.accent, 16.dp, Modifier.padding(start = 4.dp).size(16.dp))
                }
                Menu(open, listOf(Block(options.map { (v, name) -> Item(name, checked = v == value) { onChange(v) } })), 160) { open = false }
            }
        }
    }
}

/** A chip that opens a menu under it. */
@Composable
fun <T> DropdownChip(text: String, options: List<Pair<T, String>>, value: T?, on: Boolean = false, icon: ImageVector? = null, round: Boolean = false, onChange: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Chip(text, on, icon, Lu.ChevronDown, round = round) { open = true }
        Menu(open, listOf(Block(options.map { (v, name) -> Item(name, checked = v == value) { onChange(v) } })), 170) { open = false }
    }
}

/** A button and the menu it opens. */
@Composable
fun MenuBtn(icon: ImageVector, label: String, blocks: List<Block>, tint: Color = pal.text, width: Int = 212, onOpen: () -> Unit = {}) {
    var open by remember { mutableStateOf(false) }
    Box { IconBtn(icon, label, tint = tint) { onOpen(); open = true }; Menu(open, blocks, width) { open = false } }
}

@Composable
fun RoundMenuBtn(label: String, blocks: List<Block>, icon: ImageVector = Lu.Ellipsis) {
    var open by remember { mutableStateOf(false) }
    Box { RoundBtn(icon, label, 34.dp, iconSize = 18.dp) { open = true }; Menu(open, blocks) { open = false } }
}

/** Slides up from the bottom. Closes by dragging down, by a tap outside, or with the button at the top right. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheet(
    onClose: () -> Unit, title: String? = null, sub: String? = null, left: (@Composable (close: () -> Unit) -> Unit)? = null, right: (@Composable (close: () -> Unit) -> Unit)? = { close -> TextBtn("Done", onClick = close) },
    tall: Boolean = false, scroll: Boolean = true, pad: Boolean = true, footer: (@Composable ColumnScope.() -> Unit)? = null, canClose: () -> Boolean = { true }, content: @Composable ColumnScope.(close: () -> Unit) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { it != androidx.compose.material3.SheetValue.Hidden || canClose() })
    val close: () -> Unit = { scope.launch { state.hide() }.invokeOnCompletion { onClose() } }
    ModalBottomSheet(
        onClose, Modifier, state, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp), containerColor = pal.sheet, contentColor = pal.text, scrimColor = Color.Black.copy(alpha = .55f), tonalElevation = 0.dp,
        dragHandle = { Box(Modifier.padding(top = 12.dp, bottom = 6.dp).size(34.dp, 4.dp).background(pal.text2.copy(alpha = .7f), Pill)) },
        contentWindowInsets = { WindowInsets(0) }, properties = ModalBottomSheetProperties(shouldDismissOnBackPress = true),
    ) {
        // With the keyboard open a sheet can fill the screen. It must stop below the status bar, where taps do not arrive.
        val room = with(LocalDensity.current) { (androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.height - WindowInsets.statusBars.getTop(this)).toDp() } - 26.dp
        Box(Modifier.fillMaxWidth().heightIn(max = room)) {
        Column(Modifier.fillMaxWidth().then(if (tall) Modifier.fillMaxHeight(.93f) else Modifier).imePadding().navigationBarsPadding()) {
            if (title != null) Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp).heightIn(min = 52.dp)) {
                Box(Modifier.align(Alignment.CenterStart)) { left?.invoke(close) }
                Column(Modifier.align(Alignment.Center).padding(horizontal = 82.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(title, Modifier.semantics { heading() }, style = T.rowBold, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (sub != null) Text(sub, style = T.small, color = pal.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Box(Modifier.align(Alignment.CenterEnd)) { right?.invoke(close) }
            }
            Column(Modifier.fillMaxWidth().then(if (tall) Modifier.weight(1f) else Modifier.weight(1f, false)).then(if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier).then(if (pad) Modifier.padding(start = 16.dp, end = 16.dp, bottom = if (scroll) 22.dp else 0.dp) else Modifier)) { content(close) }
            footer?.invoke(this)
        }
        // A sheet lies over everything else, so what the app has to say is shown on it as well.
        ToastHost(Modifier.align(Alignment.BottomCenter).imePadding().navigationBarsPadding())
        }
    }
}

/** Save, Send or Apply at the top of a sheet: grey until there is something to do. */
@Composable
fun SheetAction(text: String, enabled: Boolean, busy: Boolean = false, onClick: () -> Unit) =
    Box(Modifier.heightIn(min = 42.dp).clip(Pill).background(if (enabled) pal.accent else pal.quiet).clickable(enabled && !busy, role = Role.Button, onClick = onClick).padding(horizontal = 18.dp, vertical = 9.dp), Alignment.Center) {
        if (busy) Busy(20.dp, pal.onAccent) else Text(text, style = T.button, color = if (enabled) pal.onAccent else pal.text2.copy(alpha = .55f))
    }

@Composable
fun AppDialog(onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) = Dialog(onClose) {
    Column(Modifier.widthIn(max = 420.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(pal.card.compositeOver(pal.sheet)).verticalScroll(rememberScrollState()).padding(22.dp), content = content)
}

/** Asks before anything that cannot be undone. */
@Composable
fun Confirm(title: String, text: String?, action: String, danger: Boolean = true, onClose: () -> Unit, extra: @Composable (ColumnScope.() -> Unit)? = null, onYes: () -> Unit) = AppDialog(onClose) {
    Text(title, style = T.rowBold.copy(fontSize = androidx.compose.ui.unit.TextUnit(18f, androidx.compose.ui.unit.TextUnitType.Sp)))
    if (text != null) Text(text, Modifier.padding(top = 9.dp), color = pal.text2)
    extra?.invoke(this)
    Row(Modifier.fillMaxWidth().padding(top = 16.dp), Arrangement.End) {
        TextBtn("Cancel", onClick = onClose)
        Spacer(Modifier.width(6.dp))
        TextBtn(action, color = if (danger) pal.danger else pal.accent) { onClose(); onYes() }
    }
}

/** One line of text asked in a dialog: a new name, a link. */
@Composable
fun AskText(title: String, initial: String, hint: String, action: String = "Save", onClose: () -> Unit, long: Boolean = false, onText: (String) -> Unit) = AppDialog(onClose) {
    var value by remember { mutableStateOf(initial) }
    Text(title, style = T.rowBold)
    Gap()
    TextArea(value, { value = it }, hint, lines = if (long) 4 else 1, autoFocus = true)
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.End) {
        TextBtn("Cancel", onClick = onClose)
        TextBtn(action, enabled = value.isNotBlank() || initial.isNotBlank()) { onClose(); onText(value.trim()) }
    }
}

/** Light bar near the bottom that goes away by itself. */
@Composable
fun ToastHost(modifier: Modifier = Modifier) {
    var toast by remember { mutableStateOf<Toast?>(null) }
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { Toasts.flow.collect { toast = it; visible = true } }
    LaunchedEffect(toast) { if (toast != null) { delay(if (toast?.action != null) 6500 else 3200); visible = false } }
    AnimatedVisibility(visible, modifier, enter = fadeIn() + slideInVertically { it / 2 }, exit = fadeOut() + slideOutVertically { it / 2 }) {
        val t = toast ?: return@AnimatedVisibility
        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp).widthIn(max = 560.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (pal.dark) lerpColor(pal.text, pal.card, .06f) else pal.text).solid().semantics { liveRegion = LiveRegionMode.Polite }.padding(start = 16.dp, end = 6.dp).heightIn(min = 50.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(t.text, Modifier.weight(1f).padding(vertical = 12.dp), color = if (pal.pure && pal.dark) pal.onAccent else if (pal.dark) Color(0xFF1A1712) else pal.sheet)
            if (t.action != null) TextBtn(t.action, color = if (pal.dark) lerpColor(pal.accent, Color.Black, .55f) else lerpColor(pal.accent, Color.White, .55f)) { visible = false; t.run?.invoke() }
        }
    }
}

@Composable
fun Back(enabled: Boolean = true, onBack: () -> Unit) = BackHandler(enabled, onBack)
