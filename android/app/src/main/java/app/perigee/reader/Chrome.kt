package app.perigee.reader

import android.app.Activity
import android.content.pm.ActivityInfo
import android.view.KeyEvent
import android.view.WindowManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.perigee.audio.Player
import app.perigee.core.Prefs
import app.perigee.core.toggle
import app.perigee.keyListener
import app.perigee.speech.Speech
import app.perigee.ui.Lu
import app.perigee.ui.screens.swipeAway
import app.perigee.ui.kit.*
import app.perigee.ui.theme.Palette
import app.perigee.ui.theme.T
import app.perigee.ui.theme.pal
import kotlinx.coroutines.delay

/** Bars and panels in the colours of the page. */
fun Palette.onPage(bg: Color, fg: Color, dark: Boolean): Palette {
    val lift = if (dark) Color.White else Color.Black
    fun up(t: Float) = lerpColor(bg, lift, t)
    return copy(
        dark = dark, accent = if (dark == this.dark) accent else if (dark) lerpColor(accent, Color.White, .4f) else lerpColor(accent, Color.Black, .3f), onAccent = if (dark) Color.Black else Color.White,
        top = bg, middle = bg, bottom = bg, card = up(if (dark) .055f else .045f), text = lerpColor(fg, lift, if (dark) .35f else .25f), text2 = lerpColor(fg, bg, .3f), line = up(.13f), quiet = up(if (dark) .1f else .07f), quietOn = lerpColor(up(.12f), accent, if (dark) .26f else .3f), onQuiet = if (dark) lerpColor(accent, Color.White, .6f) else Color(0xFF201A10), round = up(.12f), field = up(.08f),
    )
}

/** Full screen, screen kept on, orientation and page-turn keys. The same for every kind of book. */
@Composable
fun ReaderFrame(controls: Boolean, darkPage: Boolean, touched: Int, onTurn: (Boolean) -> Unit, onLeave: () -> Unit, onReturn: () -> Unit, light: Float = -1f) {
    val activity = LocalContext.current as? Activity ?: return
    val view = LocalView.current
    val owner = LocalLifecycleOwner.current
    val bar = Prefs.statusBar.now()
    val awake = Prefs.keepAwake.now()
    val turn by rememberUpdatedState(onTurn); val leave by rememberUpdatedState(onLeave); val again by rememberUpdatedState(onReturn)
    LaunchedEffect(controls, bar, darkPage) {
        WindowCompat.getInsetsController(activity.window, view).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            isAppearanceLightStatusBars = !darkPage; isAppearanceLightNavigationBars = !darkPage
            if (controls || bar) show(WindowInsetsCompat.Type.statusBars()) else hide(WindowInsetsCompat.Type.statusBars())
            if (controls) show(WindowInsetsCompat.Type.navigationBars()) else hide(WindowInsetsCompat.Type.navigationBars())
        }
    }
    LaunchedEffect(light) { activity.window.attributes = activity.window.attributes.apply { screenBrightness = if (light < 0) WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE else (light * light).coerceIn(.004f, 1f) } }
    LaunchedEffect(touched, awake) {
        if (!awake) return@LaunchedEffect activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        delay(10 * 60_000L)
        activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
    val lock = Prefs.orientation.now()
    LaunchedEffect(lock) { activity.requestedOrientation = when (lock) { "portrait" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT; "landscape" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE; else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED } }
    DisposableEffect(Unit) {
        val watch = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) leave() else if (e == Lifecycle.Event.ON_START) again() }
        owner.lifecycle.addObserver(watch)
        val keys: (KeyEvent) -> Boolean = keys@{ e ->
            val volume = e.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || e.keyCode == KeyEvent.KEYCODE_VOLUME_UP
            if (volume && (!Prefs.volumeTurns.value || Player.playing || Speech.playing)) return@keys false
            val forward = when (e.keyCode) {
                KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> true
                KeyEvent.KEYCODE_SPACE -> !e.isShiftPressed
                KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_PAGE_UP -> false
                else -> return@keys false
            }
            // A sheet or a text field in front keeps its own keys.
            if (!volume && !activity.hasWindowFocus()) return@keys false
            if (e.action == KeyEvent.ACTION_DOWN) turn(forward)
            true
        }
        keyListener = keys
        onDispose {
            owner.lifecycle.removeObserver(watch)
            if (keyListener === keys) keyListener = null
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            activity.window.attributes = activity.window.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
            WindowCompat.getInsetsController(activity.window, view).show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

/** What a tap does: back, forward, or the controls. */
enum class Zone { Back, Forward, Middle }
fun zoneOf(x: Float, y: Float, choice: String, rtl: Boolean): Zone {
    val z = when (choice) { "one" -> if (y < .16f) Zone.Middle else if (x < .2f) Zone.Back else Zone.Forward; "swipe" -> Zone.Middle; else -> if (x < .27f) Zone.Back else if (x > .73f) Zone.Forward else Zone.Middle }
    return if (rtl && choice != "one") when (z) { Zone.Back -> Zone.Forward; Zone.Forward -> Zone.Back; else -> z } else z
}

@Composable
fun ReaderTop(title: String, sub: String?, onClose: () -> Unit, onTitle: () -> Unit, enabled: Boolean = true, actions: @Composable RowScope.() -> Unit) = Column(Modifier.fillMaxWidth().background(pal.middle).border(androidx.compose.foundation.BorderStroke(.6.dp, pal.line)).statusBarsPadding().displayCutoutPadding()) {
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBtn(Lu.X, "Close book", onClick = onClose)
        Row(Modifier.weight(1f).testTag("reader-title").clip(RoundedCornerShape(12.dp)).clickable(enabled, role = Role.Button, onClickLabel = "Contents", onClick = onTitle).padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f, false)) { Text(title, style = T.rowBold, maxLines = 1, overflow = TextOverflow.Ellipsis); if (!sub.isNullOrBlank()) Text(sub, style = T.small, color = pal.text2, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            Ic(Lu.ChevronDown, null, pal.text2, 17.dp, Modifier.padding(start = 6.dp).size(17.dp))
        }
        actions()
    }
}

/** The rounded card that floats above the lower edge. */
@Composable
fun FloatingPanel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Box(modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 8.dp, vertical = 8.dp), Alignment.Center) {
    Column(Modifier.widthIn(max = 620.dp).fillMaxWidth().shadow(10.dp, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp)).background(pal.card).pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }.padding(14.dp), content = content)
}

/** Room for the options. Less when the phone is held sideways, so some of the page stays in view. */
@Composable fun panelRoom(): androidx.compose.ui.unit.Dp = androidx.compose.ui.platform.LocalConfiguration.current.let { if (it.screenWidthDp > it.screenHeightDp) (it.screenHeightDp * .3f).dp else 256.dp }

data class PanelTab(val id: String, val name: String, val icon: ImageVector, val changed: Boolean = false)

/** Options for how a book looks, with the page still visible above. Changes show at once and are saved by themselves. */
@Composable
fun SettingsPanel(tabs: List<PanelTab>, tab: String, onTab: (String) -> Unit, scope: @Composable () -> Unit, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) = FloatingPanel {
    TabRow(tabs, tab, onTab)
    Column(Modifier.fillMaxWidth().height(panelRoom()).verticalScroll(rememberScrollState()).padding(top = 10.dp), Arrangement.spacedBy(10.dp), content = content)
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { scope() }
        RoundBtn(Lu.Check, "Close options", 46.dp, pal.accent, pal.onAccent, 22.dp, onClick = onClose)
    }
}

@Composable
fun TabRow(tabs: List<PanelTab>, tab: String, onTab: (String) -> Unit) = Row(Modifier.fillMaxWidth()) {
    tabs.forEach { t ->
        val on = t.id == tab
        Box(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(if (on) pal.quietOn else Color.Transparent).clickable(role = Role.Tab) { onTab(t.id) }.semantics(true) { selected = on }.padding(vertical = 7.dp), Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) { Box { Ic(t.icon, null, if (on) pal.onQuiet else pal.text2, 20.dp); if (t.changed) Dot(pal.accent, 6.dp, Modifier.align(Alignment.TopEnd).graphicsLayer { translationX = 10f; translationY = -6f }) }; Text(t.name, Modifier.padding(top = 4.dp), style = T.tiny.copy(fontSize = if (tabs.size > 5) 10.5.sp else 11.5.sp, fontWeight = FontWeight.Medium), color = if (on) pal.onQuiet else pal.text2, maxLines = 1, softWrap = false) }
        }
    }
}

/** Which books a change is for, and what this one does differently. */
@Composable
fun ScopeButton(p: ReaderPrefs, name: (String) -> Pair<String, (kotlinx.serialization.json.JsonElement?) -> String>?, one: String = "This book", many: String = "All books", icon: ImageVector = Lu.Book, choose: Boolean = true) {
    var open by remember { mutableStateOf(false) }
    val changes = p.changes.mapNotNull { k -> name(k)?.let { k to it } }
    Box {
        Row(Modifier.clip(Pill).background(pal.quiet).clickable(role = Role.Button) { open = true }.heightIn(min = 44.dp).padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Ic(icon, null, pal.text2, 17.dp); Spacer(Modifier.width(8.dp))
            if (changes.isEmpty()) Text("Applies to ", style = T.small, color = pal.text2)
            Text(if (p.allBooks && choose) many else one, style = T.small.copy(fontWeight = FontWeight.SemiBold), maxLines = 1)
            if (changes.isNotEmpty()) Text(" · ${app.perigee.core.count(changes.size, "change")}", style = T.small, color = pal.accent, maxLines = 1)
            Ic(Lu.ChevronDown, null, pal.text2, 15.dp, Modifier.padding(start = 5.dp).size(15.dp))
        }
        Menu(open, listOfNotNull(
            if (choose) block(Item(one, icon, checked = !p.allBooks, stay = true) { p.allBooks = false }, Item(many, Lu.Library, checked = p.allBooks, stay = true) { p.allBooks = true }, title = "Changes apply to") else null,
            if (changes.isNotEmpty()) Block(changes.map { (k, n) -> Item(n.first, desc = "${n.second(p[k])}, your default is ${n.second(p.default(k))}", undo = true, stay = true) { p.reset(k) } }, "$one differs from your defaults") else Block(listOf(Item("$one uses your defaults", enabled = false))),
            if (changes.isNotEmpty()) block(Item("Make these the default", Lu.Check) { p.makeDefault() }) else null, if (changes.isNotEmpty()) block(Item("Reset ${one.lowercase()}", Lu.RotateCcw, danger = true) { p.resetBook() }) else null,
        ), 260) { open = false }
    }
}

@Composable
fun PhoneScope() = Row(Modifier.clip(Pill).background(pal.quiet).heightIn(min = 44.dp).padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) { Ic(Lu.Smartphone, null, pal.text2, 17.dp); Text("This phone", Modifier.padding(start = 8.dp), style = T.small.copy(fontWeight = FontWeight.SemiBold)) }

@Composable
private fun RotationTile(modifier: Modifier) { var open by remember { mutableStateOf(false) }; val now = Prefs.orientation.now(); Box(modifier) { TileToggle("Rotation", when (now) { "portrait" -> "Portrait"; "landscape" -> "Landscape"; else -> "Automatic" }, if (now == "auto") Lu.LockOpen else Lu.Lock, now != "auto", Modifier.fillMaxWidth()) { open = true }; Menu(open, listOf(Block(ORIENTATIONS.map { (id, n) -> Item(n, checked = id == now) { Prefs.orientation.value = id } }, "Screen orientation"))) { open = false } } }
val ORIENTATIONS = listOf("auto" to "Automatic", "portrait" to "Lock to portrait", "landscape" to "Lock to landscape")
val TURNS = listOf("slide" to "Slide", "curl" to "Curl", "none" to "None")
val ZONES = listOf(Triple("sides", "Sides turn pages", "The edges turn, the middle shows the controls"), Triple("one", "One-handed", "Most of the page goes forward, the left edge goes back. Tap the top for the controls"), Triple("swipe", "Swipe only", "Taps show the controls. Swiping turns pages"))

@Composable
fun ZoneArt(id: String, w: Int = 26, h: Int = 38) { val ink = pal.text2; val gold = pal.accent; Canvas(Modifier.size(w.dp, h.dp)) {
    val r = CornerRadius(4.dp.toPx()); drawRoundRect(ink.copy(alpha = .25f), cornerRadius = r)
    when (id) { "sides" -> { drawRoundRect(ink.copy(alpha = .8f), size = Size(size.width * .3f, size.height), cornerRadius = r); drawRoundRect(gold, Offset(size.width * .7f, 0f), Size(size.width * .3f, size.height), r) }
        "one" -> { drawRoundRect(gold, Offset(size.width * .24f, 0f), Size(size.width * .76f, size.height), r); drawRoundRect(ink.copy(alpha = .8f), size = Size(size.width * .2f, size.height), cornerRadius = r) }
        else -> { val y = size.height / 2; drawLine(gold, Offset(size.width * .22f, y), Offset(size.width * .78f, y), 2.dp.toPx()); drawLine(gold, Offset(size.width * .55f, y - 5.dp.toPx()), Offset(size.width * .78f, y), 2.dp.toPx()); drawLine(gold, Offset(size.width * .55f, y + 5.dp.toPx()), Offset(size.width * .78f, y), 2.dp.toPx()) } }
    drawRoundRect(ink.copy(alpha = .6f), cornerRadius = r, style = Stroke(1.dp.toPx()))
} }

/** Controls that are kept on the phone for all books. */
@Composable
fun ColumnScope.ControlsTab(curl: Boolean, zones: app.perigee.core.Pref<String>, volume: Boolean) {
    val turn = Prefs.pageTurn.now()
    Segmented((if (curl) TURNS else TURNS.filter { it.first != "curl" }).map { (id, n) -> Seg(id, n, when (id) { "slide" -> Lu.GalleryHorizontal; "curl" -> Lu.StickyNote; else -> Lu.Square }) }, if (!curl && turn == "curl") "slide" else turn, quiet = true) { Prefs.pageTurn.value = it }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { val z = zones.now(); ZONES.forEach { (id, n, _) -> Row(Modifier.weight(1f).height(62.dp).outlined(z == id).background(pal.quiet.copy(alpha = .5f), RoundedCornerShape(14.dp)).pick(z == id, n) { zones.value = id }.padding(8.dp), verticalAlignment = Alignment.CenterVertically) { ZoneArt(id, 22, 34); Text(n, Modifier.padding(start = 7.dp), style = T.tiny.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), maxLines = 3) } } }
    val tiles = buildList<@Composable (Modifier) -> Unit> {
        if (volume) add { m -> Prefs.volumeTurns.now().let { TileToggle("Volume buttons", if (it) "Turn pages" else "Off", Lu.Volume2, it, m) { Prefs.volumeTurns.toggle() } } }
        add { m -> Prefs.keepAwake.now().let { TileToggle("Keep awake", if (it) "On" else "Off", Lu.Sun, it, m) { Prefs.keepAwake.toggle() } } }
        add { m -> Prefs.statusBar.now().let { TileToggle("Status bar", if (it) "Always" else "With controls", Lu.PanelTop, it, m) { Prefs.statusBar.toggle() } } }
        add { m -> Prefs.openHidden.now().let { TileToggle("Controls on open", if (it) "Hidden" else "Shown", if (it) Lu.EyeOff else Lu.Eye, it, m) { Prefs.openHidden.toggle() } } }
        add { m -> RotationTile(m) }
    }
    tiles.chunked(2).forEach { row -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { row.forEach { it(Modifier.weight(1f)) }; if (row.size == 1) Spacer(Modifier.weight(1f)) } }
}

/** "‹ ---•--- ›" with the chapters as dots. */
@Composable
fun Scrubber(value: Float, ticks: List<Float>, onMove: (Float) -> Unit, onDone: () -> Unit, back: Boolean, forward: Boolean, onBack: () -> Unit, onForward: () -> Unit, backLabel: String, forwardLabel: String, rtl: Boolean = false) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    IconBtn(Lu.ChevronLeft, if (rtl) forwardLabel else backLabel, if (rtl) forward else back, onClick = if (rtl) onForward else onBack)
    Track(if (rtl) 1 - value else value, { onMove(if (rtl) 1 - it else it) }, Modifier.weight(1f), onDone, if (rtl) ticks.map { 1 - it } else ticks, label = "Place in the book")
    IconBtn(Lu.ChevronRight, if (rtl) backLabel else forwardLabel, if (rtl) back else forward, onClick = if (rtl) onBack else onForward)
}

/** The audiobook that is loaded, inside the reader's panel. */
@Composable
fun PanelPlayer(onOpen: () -> Unit) {
    val b = Player.book ?: return
    Row(Modifier.fillMaxWidth().swipeAway { Player.close() }.clip(RoundedCornerShape(16.dp)).background(pal.quiet).clickable(onClickLabel = "Open player", onClick = onOpen).padding(7.dp), verticalAlignment = Alignment.CenterVertically) {
        Thumb(b, 36.dp); Column(Modifier.weight(1f).padding(horizontal = 11.dp)) { Text(b.title, style = T.small.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis); Text(Player.line, style = T.tiny, color = pal.text2, maxLines = 1) }
        app.perigee.ui.screens.MiniBack(); IconBtn(if (Player.playing) Lu.Pause else Lu.Play, if (Player.playing) "Pause" else "Play") { Player.toggle() }
    }
    Gap(6.dp)
}

/** Words in a row with a line under the chosen one. */
@Composable
fun TextTabs(tabs: List<Triple<String, String, ImageVector?>>, tab: String, onTab: (String) -> Unit) = Column {
    // Names that do not fit side by side scroll instead.
    val wide = tabs.size > 5 || tabs.all { it.third == null } && tabs.sumOf { it.second.length } > 36
    Row(Modifier.fillMaxWidth().then(if (wide) Modifier.horizontalScroll(rememberScrollState()) else Modifier)) {
        tabs.forEach { (id, n, icon) ->
            val on = id == tab
            Column((if (wide) Modifier else Modifier.weight(1f)).clickable(role = Role.Tab) { onTab(id) }.semantics(true) { selected = on }.padding(horizontal = if (wide) 13.dp else 1.dp).padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (icon != null) Ic(icon, null, if (on) pal.accent else pal.text2, 20.dp)
                Text(n, Modifier.padding(vertical = 7.dp), style = T.tiny.copy(fontSize = if (icon != null) 11.5.sp else 15.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium), color = if (on) pal.accent else pal.text2, maxLines = 1, softWrap = false)
                Box(Modifier.width(if (icon != null) 34.dp else 46.dp).height(3.dp).background(if (on) pal.accent else Color.Transparent, Pill))
            }
        }
    }
    Line(0.dp)
}

@Composable
fun ReturnPill(text: String, onBack: () -> Unit, onDismiss: () -> Unit) = Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    Row(Modifier.clip(RoundedCornerShape(12.dp)).background(pal.middle).border(1.dp, pal.text2.copy(alpha = .6f), RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onBack).heightIn(min = 40.dp).padding(horizontal = 13.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) { Ic(Lu.Undo2, null, pal.text, 16.dp); Text(text, Modifier.padding(start = 8.dp), style = T.button) }
    IconBtn(Lu.X, "Dismiss", size = 19.dp, onClick = onDismiss)
}
