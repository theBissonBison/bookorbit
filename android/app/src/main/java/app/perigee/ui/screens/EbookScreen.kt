package app.perigee.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.perigee.core.Prefs
import app.perigee.core.Toasts
import app.perigee.core.count
import app.perigee.core.percent
import app.perigee.core.toggle
import app.perigee.core.trim
import app.perigee.data.Book
import app.perigee.data.BookFile
import app.perigee.data.HIGHLIGHTS
import app.perigee.data.Highlight
import app.perigee.reader.*
import app.perigee.speech.Speech
import app.perigee.ui.LocalNav
import app.perigee.ui.Lu
import app.perigee.ui.Screen
import app.perigee.ui.kit.*
import app.perigee.ui.theme.LocalPalette
import app.perigee.ui.theme.T
import app.perigee.ui.theme.isDark
import app.perigee.ui.theme.pal
import app.perigee.work.Downloads
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.abs
import kotlin.math.roundToInt

fun ebookScreen(book: Book, file: BookFile, at: String? = null, heardUpTo: Double? = null) = Screen("read:${book.id}", full = true) { e -> EbookPage(e.hold { EbookModel(book, file, at, e.scope, heardUpTo) }) }

private fun span(minutes: Int) = if (minutes >= 60) "${minutes / 60}h ${minutes % 60}m" else "${minutes}m"

val PLACES = listOf("none" to "Nothing", "chapter" to "Chapter title", "book" to "Book title", "page" to "Page number", "percent" to "Percentage", "chapterLeft" to "Time left in chapter", "bookLeft" to "Time left in book", "percentBook" to "Percentage and book time", "clock" to "Clock")

/** What a corner of the page says. */
fun EbookModel.corner(kind: String): String = when (kind) {
    "chapter" -> here.chapter; "book" -> book.title; "page" -> if (here.page.isEmpty()) "" else "Page ${here.page} of ${here.pages}"; "percent" -> percent(here.fraction * 100); "chapterLeft" -> "${span(here.minutesChapter)} left in chapter"; "bookLeft" -> "${span(here.minutesBook)} left"
    "percentBook" -> "${percent(here.fraction * 100)} · ${span(here.minutesBook)} left"; "clock" -> LocalTime.now().format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)); else -> ""
}

private fun JsonElement?.words() = (this as? JsonPrimitive)?.contentOrNull.orEmpty()
private fun JsonElement?.onOff() = if (words() == "true") "On" else "Off"
/** Names and values for the "differs from your defaults" list. */
private fun epubName(m: EbookModel): (String) -> Pair<String, (JsonElement?) -> String>? = { k ->
    fun em(v: JsonElement?) = v.words().toDoubleOrNull()?.let { "${trim(it)} em" } ?: "Book"
    when (k) {
        "fontSize" -> "Text size" to { v -> v.words() }; "fontFamily" -> "Font" to { v -> fontName(m, v.words()) }; "overrideBookFormatting" -> "Styling" to { v -> if (v.words() == "true") "My settings" else "Publisher's" }
        "mode" -> "Mode" to { v -> v.words().replaceFirstChar(Char::uppercase) }; "themeName" -> "Page colour" to { v -> readerTheme(v.words()).name }; "night" -> "Night theme" to { v -> v.onOff() }; "nightTheme" -> "Night page colour" to { v -> readerTheme(v.words()).name }
        "gap" -> "Margins" to { v -> "${((v.words().toDoubleOrNull() ?: 0.0) * 100).roundToInt()}%" }; "lineHeight" -> "Line height" to { v -> v.words().toDoubleOrNull()?.let { trim(it) }.orEmpty() }; "paragraphSpacing" -> "Paragraph" to { v -> v.words().toDoubleOrNull()?.takeIf { it > 0 }?.let { "${trim(it)} em" } ?: "Book" }
        "letterSpacing" -> "Letter" to ::em; "wordSpacing" -> "Word" to ::em; "textIndent" -> "Indent" to ::em
        "flow" -> "Pages" to { v -> if (v.words() == "scrolled") "Scrolled" else "Paginated" }; "dir" -> "Direction" to { v -> when (v.words()) { "ltr" -> "L to R"; "rtl" -> "R to L"; else -> "Auto" } }; "justify" -> "Justify text" to { v -> v.onOff() }; "hyphenate" -> "Hyphenation" to { v -> v.onOff() }
        "margins" -> "Publisher margins" to { v -> if (v.words() == "true") "Kept" else "Ignored" }; "breaks" -> "Page breaks" to { v -> if (v.words() == "true") "Kept" else "Avoided" }; "maxColumnCount" -> "Two columns in landscape" to { v -> if (v.words() == "1") "Off" else "On" }; "fixedWidth" -> "Fixed layout" to { v -> if (v.words() == "true") "Fit width" else "Fit page" }
        "header" -> "Header" to ::placeName; "footerLeft" -> "Footer left" to ::placeName; "footerRight" -> "Footer right" to ::placeName; "bar" -> "Progress bar" to { v -> v.onOff() }; "numbers" -> "Page numbers" to { v -> if (v.words() == "print") "Print edition" else "This screen" }
        else -> null
    }
}
private fun placeName(v: JsonElement?) = PLACES.firstOrNull { it.first == v.words() }?.second.orEmpty()
fun fontName(m: EbookModel?, id: String): String = when (id) { "" -> "Original"; "serif" -> "Serif"; "sans-serif" -> "Sans serif"; "monospace" -> "Monospace"; else -> m?.families()?.firstOrNull { it.first == id }?.second ?: id.removePrefix("__userfont_").removePrefix("__serverfont_").replace('_', ' ').replaceFirstChar(Char::uppercase) }

private val TAB_KEYS = mapOf("text" to setOf("fontSize", "fontFamily", "overrideBookFormatting"), "theme" to setOf("mode", "themeName", "night", "nightTheme"), "spacing" to setOf("gap", "lineHeight", "paragraphSpacing", "letterSpacing", "wordSpacing", "textIndent"), "layout" to setOf("flow", "dir", "justify", "hyphenate", "margins", "breaks", "fixedWidth"), "page" to setOf("header", "footerLeft", "footerRight", "bar", "numbers"))

@Composable
private fun EbookPage(m: EbookModel) {
    val nav = LocalNav.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val config = LocalConfiguration.current
    val outer = pal
    val phoneDark = isDark()
    val cut = maxOf(WindowInsets.displayCutout.asPaddingValues().calculateTopPadding(), if (Prefs.statusBar.now()) WindowInsets.statusBars.asPaddingValues().calculateTopPadding() else 0.dp)
    m.phoneDark = phoneDark
    m.landscape = config.screenWidthDp > config.screenHeightDp
    m.topRoom = maxOf(42f, cut.value + 24f).roundToInt()
    val theme = m.theme; val dark = m.dark
    val (fg, bg, link) = theme.let { if (dark) it.dark else it.light }.let { Triple(Color(0xFF000000 or it.first), Color(0xFF000000 or it.second), Color(0xFF000000 or it.third)) }
    val inner = remember(outer, bg, fg, dark) { outer.onPage(bg, fg, dark) }

    var panel by remember { mutableStateOf<String?>(null) }
    var sheet by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<Pair<Selected?, Highlight?>?>(null) }
    var lookUp by remember { mutableStateOf<Selected?>(null) }
    var help by remember { mutableStateOf<Pair<String, Selected?>?>(null) }
    var stars by remember { mutableStateOf(false) }
    var find by remember { mutableStateOf(false) }
    var auto by remember { mutableStateOf<Int?>(null) }
    var autoSheet by remember { mutableStateOf(false) }
    var touches by remember { mutableIntStateOf(0) }
    val curl = remember { Curl() }
    val turnStyle = Prefs.pageTurn.now()
    Prefs.swipeTurns.now(); listOf(Prefs.hlStyle, Prefs.hlUnit, Prefs.hlColour, Prefs.hlStrength, Prefs.hlMargin).forEach { it.now() }
    SideEffect { m.restyle() }

    fun close() { m.close(); nav.back() }
    fun turn(forward: Boolean) { touches++; if (turnStyle == "curl" && m.ready && !m.fixed && m.prefs.s("flow") != "scrolled" && !(forward && m.here.end)) scope.launch { curl.run(m, bg, forward) } else m.turn(forward) }
    Back { when { panel != null -> panel = null; m.pill -> m.endSearch(); m.selection != null || m.tapped != null -> m.deselect(); else -> close() } }
    m.onSwipe = { turn(it) }
    m.onTap = { x, y ->
        touches++
        when {
            m.selection != null || m.tapped != null -> m.deselect()
            panel != null -> panel = null
            else -> when (if (m.prefs.s("flow") == "scrolled") Zone.Middle else zoneOf(x, y, Prefs.tapZones.value, m.prefs.s("dir") == "rtl")) { Zone.Back -> turn(false); Zone.Forward -> turn(true); Zone.Middle -> m.controls = !m.controls }
        }
    }
    ReaderFrame(m.controls, dark, touches, { turn(it) }, { m.saveNow(); m.sitting.pause() }, { m.sitting.resume() }, Prefs.pageLight.now())
    LaunchedEffect(Speech.playing) { if (m.ready) m.js("R.moving(${Speech.playing})") }
    LaunchedEffect(auto, m.here.cfi, m.controls, panel, sheet, m.selection) { val s = auto; if (s != null && !m.controls && panel == null && sheet == null && m.selection == null) { delay(s * 1000L); if (m.here.end) { auto = null; Toasts.show("Auto page turn stopped at the end") } else { m.sitting.touch(); turn(true) } } }

    androidx.compose.runtime.CompositionLocalProvider(LocalPalette provides inner, androidx.compose.material3.LocalContentColor provides inner.text) {
        Box(Modifier.fillMaxSize().background(bg)) {
            AndroidView({ m.attach(it) }, Modifier.fillMaxSize().semantics { contentDescription = "Book page" })
            if (!m.controls && m.ready && m.prefs.s("flow") != "scrolled" && !m.fixed) Corners(m, fg, cut)
            curl.Draw(bg)
            if (m.error != null) Box(Modifier.fillMaxSize().background(bg), Alignment.Center) { Failed(m.error!!) { m.start() } }
            else if (!m.ready) Box(Modifier.fillMaxSize().background(bg), Alignment.Center) { Loading(m.loading?.let { if (it > 0) "Getting the book, ${(it * 100).toInt()}%" else "Opening" } ?: "Opening") }

            // Top
            Column(Modifier.align(Alignment.TopCenter)) {
                AnimatedVisibility(m.controls || m.error != null, enter = fadeIn() + slideInVertically { -it / 2 }, exit = fadeOut() + slideOutVertically { -it / 2 }) {
                    ReaderTop(m.book.title, m.here.chapter, ::close, { sheet = "contents" }, m.ready) {
                        val marked = m.bookmarkHere != null
                        IconBtn(if (marked) app.perigee.ui.BookmarkFilled else Lu.Bookmark, if (marked) "Remove bookmark" else "Add bookmark", m.ready, tint = if (marked) pal.accent else pal.text) { m.toggleBookmark() }
                        val stored = Downloads.all.nowState()[m.book.id]
                        MenuBtn(Lu.EllipsisVertical, "Reader menu", listOf(
                            block(Item("Search in book", Lu.Search) { sheet = "search" }, Item("Find page by photo", Lu.ScanText) { find = true }, Item("Characters and places", Lu.Users) { stars = true }, Item("Notes and highlights", Lu.Highlighter) { sheet = "notebook" }, Item("Bookmarks", Lu.Bookmark) { sheet = "bookmarks" }, Item("Timeline", Lu.Route) { sheet = "timeline" }, if (helpOn()) Item("Story recap", Lu.ScrollText) { help = "recap" to null } else null),
                            block(Item("Auto page turn", Lu.Timer, if (auto != null) "Every $auto seconds" else null) { autoSheet = true }),
                            block(if (stored != null) Item(if (stored.stored) "Remove download" else "Cancel download", Lu.Trash2) { Downloads.remove(listOf(m.book.id)) } else Item("Download", Lu.Download) { Downloads.add(listOf(m.book), setOf(m.source.id)) }),
                        ))
                    }
                }
                if (m.back != null && (m.controls || panel != null)) ReturnPill("Return to p. ${m.back!!.page}", { m.returnBack() }) { m.back = null }
                m.ahead?.let { a -> Banner("You're at ${percent(a.percent)} on another device. Go there?", "Go there", { m.goAhead() }) { m.ahead = null } }
                m.lastHeard?.let { Banner("Listening last stopped somewhere else.", "Go on from there", { m.listenFromLast() }) { m.lastHeard = null } }
                if (Speech.active && Speech.script === m && !m.following) Banner("The voice is on another page.", "Go to the voice", { m.js("R.follow()") }, null)
            }
            // Bottom
            Box(Modifier.align(Alignment.BottomCenter)) {
                when {
                    panel == "look" -> ReadingPanel(m) { panel = null }
                    Speech.active && Speech.script === m -> androidx.compose.animation.AnimatedVisibility(m.controls, enter = fadeIn() + slideInVertically { it / 2 }, exit = fadeOut() + slideOutVertically { it / 2 }) { ListeningPanel(m) }
                    m.pill -> SearchPill(m, { sheet = "search" }, Modifier.align(Alignment.BottomCenter))
                    else -> androidx.compose.animation.AnimatedVisibility(m.controls && m.ready, enter = fadeIn() + slideInVertically { it / 2 }, exit = fadeOut() + slideOutVertically { it / 2 }) { BottomPanel(m, { panel = "look" }) { nav.player = true } }
                }
            }
            if (auto != null && !m.controls) Row(Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(12.dp).clip(Pill).background(inner.card).clickable { auto = null }.padding(horizontal = 13.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) { Ic(Lu.Timer, null, inner.accent, 15.dp); Text("  ${auto}s  ", style = T.small); Ic(Lu.X, "Stop auto page turn", inner.text2, 14.dp) }

            m.selection?.let { s -> Popup(s.top, s.bottom) { SelectionBar(m, s, { note = s to null }, { lookUp = s; m.deselect() }, { m.endSearch(); sheet = "search"; m.search(s.text); m.deselect() }, { help = it to s }) } }
            m.tapped?.let { t -> Popup(t.top, t.bottom) { MarkBar(m, t.mark) { note = null to t.mark } } }
        }
        if (m.finished) EndPage(m, { m.finished = false }) { close() }
    }
    // Sheets keep the colours of the app
    sheet?.let { BookSheet(m, it, { t -> sheet = t }) { sheet = null } }
    note?.let { (s, h) -> NoteSheet(m, s, h) { note = null } }
    lookUp?.let { s -> LookUpSheet(s.text, m.language, s.context, m.book, s.cfi) { lookUp = null } }
    help?.let { (kind, s) -> ReadingHelpSheet(m, kind, s) { help = null } }
    if (stars) ConstellationsSheet(m, { stars = false }) { q -> stars = false; help = "question:$q" to null }
    if (find) FindYourPage(m) { find = false }
    if (autoSheet) Sheet({ autoSheet = false }, "Auto page turn") {
        val v = Prefs.autoTurnSeconds.now()
        val speed = if (m.here.pages.toIntOrNull() != null && m.here.fraction < 1) (m.here.minutesBook * 60.0 / ((1 - m.here.fraction) * m.here.pages.toInt()).coerceAtLeast(1.0)).roundToInt().coerceIn(5, 180) else null
        Stepper("$v seconds", "for each page", big = true, canDown = v > 5, canUp = v < 180, onDown = { Prefs.autoTurnSeconds.value = v - 5 }, onUp = { Prefs.autoTurnSeconds.value = v + 5 })
        Gap(); Presets(listOf(15, 30, 45, 60, 90, 120).map { it to "${it}s" }, v, 3) { Prefs.autoTurnSeconds.value = it }
        if (speed != null) TextBtn("Use my reading speed, about ${speed}s a page") { Prefs.autoTurnSeconds.value = speed }
        Footnote("Pages turn while the controls are hidden.")
        Gap(16.dp)
        PrimaryBtn(if (auto == null) "Start" else "Stop", Modifier.fillMaxWidth(), if (auto == null) Lu.Play else Lu.Pause) { auto = if (auto == null) v else null; m.controls = false; autoSheet = false }
    }
}

@Composable
private fun Banner(text: String, action: String, onAction: () -> Unit, onDismiss: (() -> Unit)?) = Row(Modifier.fillMaxWidth().padding(10.dp).shadow(6.dp, CardShape).clip(CardShape).background(pal.card).border(1.dp, pal.line, CardShape).padding(start = 15.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(text, Modifier.weight(1f).padding(vertical = 12.dp), style = T.small); TextBtn(action, onClick = onAction); if (onDismiss != null) IconBtn(Lu.X, "Dismiss", size = 17.dp, onClick = onDismiss)
}

/** Header, footers and the thin progress bar, only while the controls are hidden. */
@Composable
private fun BoxScope.Corners(m: EbookModel, fg: Color, cut: androidx.compose.ui.unit.Dp) {
    val c = fg.copy(alpha = .62f)
    val p = m.prefs
    val style = T.tiny.copy(fontSize = 12.sp)
    Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(top = cut).height((m.topRoom - cut.value).dp).padding(horizontal = 24.dp), Alignment.Center) { Text(m.corner(p.s("header")), style = style, color = c, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(m.topRoom.dp).padding(horizontal = 22.dp), Arrangement.Center) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Text(m.corner(p.s("footerLeft")), style = style, color = c, maxLines = 1); Text(m.corner(p.s("footerRight")), style = style, color = c, maxLines = 1) }
        if (p.b("bar")) Canvas(Modifier.fillMaxWidth().padding(top = 5.dp).height(5.dp)) { val y = size.height / 2; drawLine(c.copy(alpha = .3f), Offset(0f, y), Offset(size.width, y), 2.dp.toPx()); drawLine(c, Offset(0f, y), Offset(size.width * m.here.fraction.toFloat(), y), 2.dp.toPx()); m.ticks.forEach { drawLine(c, Offset(it * size.width, 0f), Offset(it * size.width, size.height), 1f) } }
    }
}

@Composable
private fun BottomPanel(m: EbookModel, onLook: () -> Unit, onPlayer: () -> Unit) = FloatingPanel {
    PanelPlayer(onPlayer)
    var drag by remember { mutableStateOf<Float?>(null) }
    val rtl = m.prefs.s("dir") == "rtl"
    Scrubber(drag ?: m.here.fraction.toFloat(), m.ticks, { drag = it }, { drag?.let { m.goFraction(it) }; drag = null }, !m.here.start, !m.here.end, { m.chapter(-1) }, { m.chapter(1) }, "Previous chapter", "Next chapter", rtl)
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        RoundBtn(Lu.Headphones, "Listen", 48.dp, pal.accent, pal.onAccent, 22.dp, modifier = Modifier.testTag("listen-aloud")) { m.listen() }
        Column(horizontalAlignment = Alignment.CenterHorizontally) { Text(drag?.let { d -> m.toc.lastOrNull { t -> t.depth == 0 && (m.ticks.getOrNull(m.toc.filter { it.depth == 0 }.indexOf(t)) ?: 2f) <= d }?.label } ?: m.corner("page"), Modifier.testTag("reader-page"), style = T.rowBold, maxLines = 1); Text(percent((drag?.toDouble() ?: m.here.fraction) * 100), style = T.small, color = pal.text2) }
        RoundBtn(Lu.ALargeSmall, "Reading options", 48.dp, pal.quietOn, pal.onQuiet, 24.dp, onClick = onLook)
    }
}

/** A popup above or below what is selected, inside the page. */
@Composable
private fun BoxScope.Popup(top: Float, bottom: Float, content: @Composable ColumnScope.() -> Unit) {
    var h by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val screen = LocalConfiguration.current.screenHeightDp
    val low = with(density) { h.toDp().value }
    val y = when { top - low - 14 > 34 -> top - low - 14; bottom + low + 50 < screen -> bottom + 32; else -> (screen - low) / 2 }
    Column(Modifier.align(Alignment.TopCenter).offset { IntOffset(0, with(density) { y.dp.roundToPx() }) }.widthIn(max = 372.dp).padding(horizontal = 12.dp).onSizeChanged { h = it.height }.shadow(12.dp, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp)).background(lerpColor(pal.card, pal.text, .05f)).border(1.dp, pal.line, RoundedCornerShape(16.dp)).padding(8.dp).testTag("selection-bar"), content = content)
}

@Composable
private fun Colours(now: String?, onPick: (String) -> Unit) = Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp), Arrangement.SpaceBetween) {
    HIGHLIGHTS.forEach { (name, hex) -> val c = Color(android.graphics.Color.parseColor(hex)); Box(Modifier.size(33.dp).clip(Pill).clickable(onClickLabel = "Highlight in $name") { onPick(hex) }.semantics { contentDescription = name }, Alignment.Center) { Box(Modifier.size(25.dp).background(c, Pill).then(if (now.equals(hex, true)) Modifier.border(2.5.dp, pal.text, Pill) else Modifier)) } }
}

private val STYLES = listOf("highlight", "underline", "strikethrough", "squiggly")
@Composable
private fun StyleRow(now: String, onPick: (String) -> Unit) = Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
    STYLES.forEach { s -> Box(Modifier.weight(1f).clip(Pill).background(if (s == now) pal.quietOn else Color.Transparent).clickable(onClickLabel = s) { onPick(s) }.semantics { contentDescription = s }.heightIn(min = 42.dp), Alignment.Center) {
        when (s) { "highlight" -> Text(" Ab ", Modifier.background(pal.accent.copy(alpha = .55f), RoundedCornerShape(3.dp)), fontWeight = FontWeight.Medium); "underline" -> Text("Ab", textDecoration = TextDecoration.Underline); "strikethrough" -> Text("Ab", textDecoration = TextDecoration.LineThrough); else -> Column(horizontalAlignment = Alignment.CenterHorizontally) { Text("Ab"); val c = pal.text; Canvas(Modifier.size(24.dp, 4.dp)) { val p = Path(); p.moveTo(0f, 2f); for (i in 1..12) p.lineTo(size.width * i / 12, if (i % 2 == 0) 2f else size.height - 1); drawPath(p, c, style = androidx.compose.ui.graphics.drawscope.Stroke(1.4.dp.toPx())) } } }
    } }
}

@Composable
private fun SelectionBar(m: EbookModel, s: Selected, onNote: () -> Unit, onLookUp: () -> Unit, onSearch: () -> Unit, onHelp: (String) -> Unit) {
    val context = LocalContext.current
    val style = Prefs.annotationStyle.now()
    var more by remember { mutableStateOf(false) }
    Colours(null) { m.highlight(s, it, style) }
    StyleRow(style) { Prefs.annotationStyle.value = it }
    Line(0.dp)
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        TextBtn("Note", onClick = onNote)
        TextBtn("Copy") { (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(m.book.title, s.text)); m.deselect(); if (android.os.Build.VERSION.SDK_INT < 33) Toasts.show("Copied") }
        TextBtn("Look up", onClick = onLookUp); TextBtn("Search", onClick = onSearch)
        Box { IconBtn(Lu.Ellipsis, "More actions", tint = pal.accent) { more = true }; val apps = remember { otherApps(context) }; Menu(more, listOf(Block(apps.map { (name, intent) -> Item(name, Lu.ExternalLink) { runCatching { context.startActivity(intent(s.text)) }; m.deselect() } }.ifEmpty { listOf(Item("No other app offers an action", enabled = false)) }, "Other apps")), 230) { more = false } }
    }
    Line(0.dp)
    Row(verticalAlignment = Alignment.CenterVertically) { TextBtn("Listen from here", icon = Lu.AudioLines) { m.listen(s.index, s.sentence); m.deselect() }; if (helpOn()) { Spacer(Modifier.weight(1f)); TextBtn("Explain", icon = Lu.Sparkles) { onHelp("term") } } }
}

/** What other apps on the phone can do with text. Different on every phone. */
fun otherApps(context: Context): List<Pair<String, (String) -> Intent>> {
    val ask = Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain")
    return context.packageManager.queryIntentActivities(ask, 0).filter { it.activityInfo.exported }.map { r -> r.loadLabel(context.packageManager).toString() to { t: String -> Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain").putExtra(Intent.EXTRA_PROCESS_TEXT, t).putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true).setClassName(r.activityInfo.packageName, r.activityInfo.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) } }
}

@Composable
private fun MarkBar(m: EbookModel, h: Highlight, onNote: () -> Unit) {
    val context = LocalContext.current
    if (h.note != null) { Text(h.note, Modifier.padding(horizontal = 9.dp, vertical = 7.dp), maxLines = 6, overflow = TextOverflow.Ellipsis); Line(0.dp); Gap(5.dp) }
    Colours(h.color) { m.recolour(h, color = it) }
    StyleRow(h.style) { m.recolour(h, style = it) }
    Line(0.dp)
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        TextBtn(if (h.note == null) "Add note" else "Edit note", onClick = onNote); TextBtn("Copy") { (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(m.book.title, h.text)); m.deselect() }; TextBtn("Delete", color = pal.danger) { m.unmark(h) }
    }
}

@Composable
private fun NoteSheet(m: EbookModel, s: Selected?, h: Highlight?, onClose: () -> Unit) {
    var text by remember { mutableStateOf(h?.note.orEmpty()) }
    Sheet({ onClose(); m.deselect() }, if (h?.note == null) "Add note" else "Edit note", left = { c -> TextBtn("Cancel", onClick = c) }, right = { c ->
        SheetAction("Save", text.trim() != h?.note.orEmpty()) { if (h != null) m.recolour(h, note = text.trim().ifEmpty { null }) else if (s != null) m.highlight(s, HIGHLIGHTS[0].second, Prefs.annotationStyle.value, text.trim()); c() }
    }) {
        SectionTitle("Selected text"); Body { Text(s?.text ?: h?.text.orEmpty(), style = T.body.copy(fontFamily = FontFamily.Serif), maxLines = 7, overflow = TextOverflow.Ellipsis) }
        SectionTitle("Note"); TextArea(text, { text = it }, "Add a note", lines = 5, autoFocus = true)
    }
}

@Composable
private fun SearchPill(m: EbookModel, onList: () -> Unit, modifier: Modifier) = Row(modifier.navigationBarsPadding().padding(bottom = 18.dp).shadow(10.dp, Pill).clip(Pill).background(pal.card).border(1.dp, pal.line, Pill).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
    IconBtn(Lu.ArrowUp, "Previous match", m.stepAt > 0) { m.step(m.stepAt - 1) }
    Row(Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = "All matches", onClick = onList).padding(horizontal = 10.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) { Ic(Lu.Search, null, pal.text2, 16.dp); Text("  " + if (m.stepAt < 0) count(m.found.size, "match", "matches") else "${m.stepAt + 1} of ${m.found.size}", style = T.button) }
    IconBtn(Lu.ArrowDown, "Next match", m.stepAt < m.found.lastIndex) { m.step(m.stepAt + 1) }
    Box(Modifier.width(1.dp).height(24.dp).background(pal.line)); IconBtn(Lu.X, "End search") { m.endSearch() }
}

// The options behind "Aa": what people change at night first, everything else behind "More"

/** Whether what was changed is for all books. That is asked once, after a change; a book that differs says so. */
@Composable
private fun EbookScope(m: EbookModel) {
    val p = m.prefs
    if (p.fresh.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) { Text("For all books", style = T.small, color = pal.text2); TextBtn("Only this book") { p.onlyHere() } }
    else if (p.changes.isNotEmpty()) ScopeButton(p, epubName(m), choose = false)
}

@Composable
private fun LightRow() {
    val context = LocalContext.current; val v = Prefs.pageLight.now()
    val phone = remember { runCatching { android.provider.Settings.System.getInt(context.contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS) / 255f }.getOrDefault(.5f).coerceIn(0f, 1f).let { kotlin.math.sqrt(it) } }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Ic(Lu.Sun, null, pal.text2, 20.dp); Spacer(Modifier.width(12.dp))
        app.perigee.ui.kit.Track(if (v < 0) phone else v, { Prefs.pageLight.value = it }, Modifier.weight(1f), label = "Brightness"); Spacer(Modifier.width(8.dp))
        Chip("As phone", v < 0, round = true) { Prefs.pageLight.value = if (v < 0) phone else -1f }
    }
}

@Composable
private fun ReadingPanel(m: EbookModel, onClose: () -> Unit) {
    var more by remember { mutableStateOf(false) }
    val p = m.prefs
    androidx.compose.runtime.DisposableEffect(p) { p.settle(); onDispose { p.settle() } }
    if (more) { AllOptions(m, onClose); return }
    app.perigee.reader.FloatingPanel {
        val size = p.n("fontSize")?.toInt() ?: 16
        Stepper("$size", "Text size", canDown = size > 6, canUp = size < 32, less = "Smaller text", more = "Larger text", onDown = { p.set("fontSize", size - 1) }, onUp = { p.set("fontSize", size + 1) })
        Gap(12.dp)
        val dark = m.dark; val key = if (p.b("night") && dark) "nightTheme" else "themeName"
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) { READER_THEMES.forEach { t -> val c = if (dark) t.dark else t.light; ThemeDot(t.name, Color(0xFF000000 or c.first), Color(0xFF000000 or c.second), p.s(key) == t.id, false, Modifier) { p.set(key, t.id) } } }
        Gap(4.dp); LightRow(); Gap(4.dp)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f)) { EbookScope(m) }; TextBtn("More", trailing = Lu.ChevronRight) { more = true }; Spacer(Modifier.width(6.dp)); RoundBtn(Lu.Check, "Close options", 46.dp, pal.accent, pal.onAccent, 22.dp, onClick = onClose) }
    }
}

@Composable
private fun AllOptions(m: EbookModel, onClose: () -> Unit) {
    var tab by remember { mutableStateOf(lastTab) }
    val p = m.prefs
    val changes = p.changes
    fun dot(t: String) = changes.any { it in TAB_KEYS[t].orEmpty() }
    SettingsPanel(
        listOf(PanelTab("text", "Text", Lu.ALargeSmall, dot("text")), PanelTab("theme", "Theme", Lu.Contrast, dot("theme")), PanelTab("spacing", "Spacing", Lu.SeparatorHorizontal, dot("spacing")), PanelTab("layout", "Layout", Lu.FileText, dot("layout")), PanelTab("page", "Page", Lu.PanelBottom, dot("page")), PanelTab("controls", "Controls", Lu.Hand)),
        tab, { tab = it; lastTab = it }, { if (tab == "controls") PhoneScope() else EbookScope(m) }, onClose,
    ) { EpubOptions(m, p, tab) }
}
private var lastTab = "text"

/** The options themselves, shared by the panel in the reader. */
@Composable
private fun ColumnScope.EpubOptions(m: EbookModel, p: ReaderPrefs, tab: String) {
    @Composable fun Undo(key: String) { if (p.differs(key)) IconBtn(Lu.Undo2, "Back to your default", tint = pal.accent, size = 16.dp) { p.reset(key); if (key == "dir") m.reopen() } }
    when (tab) {
        "text" -> {
            var fonts by remember { mutableStateOf(false) }
            val size = p.n("fontSize")?.toInt() ?: 16
            // The arrow sits next to the number. Beside the buttons it would push "+" away from the finger.
            Box(Modifier.fillMaxWidth()) { Stepper("$size", "Text size", canDown = size > 6, canUp = size < 32, less = "Smaller text", more = "Larger text", onDown = { p.set("fontSize", size - 1) }, onUp = { p.set("fontSize", size + 1) }); Box(Modifier.align(Alignment.Center).offset(x = 62.dp)) { Undo("fontSize") } }
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) { Text("Font", style = T.label, color = pal.text2); Undo("fontFamily"); TextBtn("All fonts", trailing = Lu.ChevronRight) { fonts = true } }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf("" to FontFamily.Serif, "serif" to FontFamily.Serif, "sans-serif" to FontFamily.SansSerif, "monospace" to FontFamily.Monospace).forEach { (id, f) -> val on = p.s("fontFamily") == id; Column(Modifier.weight(1f).outlined(on).background(pal.quiet.copy(alpha = .5f), RoundedCornerShape(14.dp)).pick(on, fontName(m, id)) { p.set("fontFamily", id.ifEmpty { null }) }.padding(vertical = 9.dp), horizontalAlignment = Alignment.CenterHorizontally) { Text("Aa", style = TextStyle(fontSize = 22.sp, fontFamily = f, color = pal.text)); Text(fontName(m, id), style = T.tiny, maxLines = 1, softWrap = false) } } }
            Row(verticalAlignment = Alignment.CenterVertically) { Text("Styling", Modifier.weight(.7f)); Undo("overrideBookFormatting"); Segmented(listOf(Seg(true, "My settings"), Seg(false, "Publisher's")), p.b("overrideBookFormatting"), Modifier.weight(2f), quiet = true) { p.set("overrideBookFormatting", it) } }
            if (fonts) FontSheet(m, p) { fonts = false }
        }
        "theme" -> ThemeOptions(p, m.dark)
        "spacing" -> SpacingOptions(p) { Undo(it) }
        "layout" -> {
            Row(verticalAlignment = Alignment.CenterVertically) { Text("Pages", Modifier.weight(.6f)); Segmented(listOf(Seg("paginated", "Paginated"), Seg("scrolled", "Scrolled")), p.s("flow"), Modifier.weight(2f), quiet = true) { p.set("flow", it) } }
            Row(verticalAlignment = Alignment.CenterVertically) { Text("Direction", Modifier.weight(.6f)); Segmented(listOf(Seg("auto", "Auto"), Seg("ltr", "L to R"), Seg("rtl", "R to L")), p.s("dir"), Modifier.weight(2f), quiet = true) { p.set("dir", it); m.reopen() } }
            LayoutTiles(p)
            if (m.fixed) Row(verticalAlignment = Alignment.CenterVertically) { Text("Fixed layout", Modifier.weight(.8f)); Segmented(listOf(Seg(false, "Fit page"), Seg(true, "Fit width")), p.b("fixedWidth"), Modifier.weight(2f), quiet = true) { p.set("fixedWidth", it) } }
        }
        "page" -> PageOptions(p) { m.corner(it) }
        else -> { ControlsTab(true, Prefs.tapZones, true); Prefs.swipeTurns.now().let { TileToggle("Swipe to turn pages", if (it) "On" else "Off", Lu.MoveHorizontal, it, Modifier.fillMaxWidth()) { Prefs.swipeTurns.toggle() } } }
    }
}

@Composable
fun ColumnScope.ThemeOptions(p: ReaderPrefs, dark: Boolean) {
    var night by remember { mutableStateOf(false) }
    val on = p.b("night")
    val key = if (on && night) "nightTheme" else "themeName"
    Segmented(listOf(Seg("auto", "Auto", Lu.Contrast), Seg("light", "Light", Lu.Sun), Seg("dark", "Dark", Lu.Moon)), p.s("mode"), quiet = true) { p.set("mode", it); if (it != "auto") p.set("isDark", it == "dark") }
    val side = if (on) night else dark
    READER_THEMES.chunked(7).forEach { row -> Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(3.dp)) { row.forEach { t -> val c = if (side) t.dark else t.light; ThemeDot(t.name, Color(0xFF000000 or c.first), Color(0xFF000000 or c.second), p.s(key) == t.id, (p.default(key) as? JsonPrimitive)?.content == t.id, Modifier.weight(1f)) { p.set(key, t.id) } }; repeat(7 - row.size) { Spacer(Modifier.weight(1f)) } } }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        if (on) Segmented(listOf(Seg(false, readerTheme(p.s("themeName")).name, Lu.Sun), Seg(true, readerTheme(p.s("nightTheme")).name, Lu.Moon)), night, Modifier.weight(1f), quiet = true) { night = it }
        else Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) { Text(readerTheme(p.s("themeName")).name, style = T.rowBold); Dashed(12.dp, Modifier.padding(start = 10.dp, end = 5.dp)); Text("Your default", style = T.small, color = pal.text2) }
        Row(Modifier.clickable { if (!on && !p.differs("nightTheme")) p.set("nightTheme", p.s("themeName")); p.set("night", !on); night = !on }.padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) { Text("Night theme  ", style = T.small.copy(fontWeight = FontWeight.SemiBold)); Switch(on) }
    }
}

@Composable
private fun Dashed(size: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier) { val c = pal.accent; Canvas(modifier.size(size)) { drawCircle(c, this.size.minDimension / 2 - 1.dp.toPx(), style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx(), pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(6f, 5f)))) } }

@Composable
private fun ThemeDot(name: String, fg: Color, bg: Color, on: Boolean, default: Boolean, modifier: Modifier, onClick: () -> Unit) = Box(modifier.pick(on, name, onClick).padding(vertical = 2.dp), Alignment.Center) {
    if (default && !on) Dashed(46.dp)
    Box(Modifier.size(46.dp).then(if (on) Modifier.border(2.5.dp, pal.accent, Pill) else Modifier).padding(4.dp).background(bg, Pill).border(1.dp, pal.text2.copy(alpha = .35f), Pill), Alignment.Center) { Text("Aa", style = T.button.copy(fontSize = 14.sp), color = fg) }
}

@Composable
fun ColumnScope.SpacingOptions(p: ReaderPrefs, undo: @Composable (String) -> Unit) {
    @Composable fun Row1(key: String, name: String, range: ClosedFloatingPointRange<Float>, step: Float, text: (Float) -> String, book: Boolean = false) {
        // The leftmost place means "as the book has it".
        val low = if (book) range.start - step else range.start
        var drag by remember(key) { mutableStateOf<Float?>(null) }
        val v = drag ?: p.n(key)?.toFloat()?.takeIf { !(key == "paragraphSpacing" && it == 0f) } ?: low
        Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f)) { SliderRow(name, v, low..range.endInclusive, if (book && v < range.start) "Book" else text(v), step, onDone = { drag?.let { d -> p.set(key, if (book && d < range.start) (if (key == "paragraphSpacing") 0 else null) else (d / step).roundToInt() * step.toDouble().let { s -> Math.round(s * 1000) / 1000.0 }) }; drag = null }) { drag = it } }; undo(key) }
    }
    Row1("gap", "Margins", 0f..(.5f), .01f, { "${(it * 100).roundToInt()}%" }); Row1("lineHeight", "Line height", .8f..3f, .1f, { trim(it.toDouble(), 1) }); Row1("paragraphSpacing", "Paragraph", .1f..2f, .1f, { trim(it.toDouble(), 1) }, true)
    Row1("letterSpacing", "Letter", 0f..(.2f), .01f, { trim(it.toDouble()) }, true); Row1("wordSpacing", "Word", 0f..(.5f), .05f, { trim(it.toDouble()) }, true); Row1("textIndent", "Indent", 0f..4f, .25f, { trim(it.toDouble()) }, true)
}

@Composable
fun LayoutTiles(p: ReaderPrefs) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    fun undo(k: String): (() -> Unit)? = if (p.differs(k)) ({ p.reset(k) }) else null
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { TileToggle("Justify text", if (p.b("justify")) "On" else "Off", Lu.AlignJustify, p.b("justify"), Modifier.weight(1f), undo("justify")) { p.set("justify", !p.b("justify")) }; TileToggle("Hyphenation", if (p.b("hyphenate")) "On" else "Off", Lu.WrapText, p.b("hyphenate"), Modifier.weight(1f), undo("hyphenate")) { p.set("hyphenate", !p.b("hyphenate")) } }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { TileToggle("Publisher margins", if (p.b("margins")) "Kept" else "Ignored", Lu.SquareDashed, !p.b("margins"), Modifier.weight(1f), undo("margins")) { p.set("margins", !p.b("margins")) }; TileToggle("Page breaks", if (p.b("breaks")) "Kept" else "Avoided", Lu.SeparatorHorizontal, !p.b("breaks"), Modifier.weight(1f), undo("breaks")) { p.set("breaks", !p.b("breaks")) } }
}

@Composable
private fun PageOptions(p: ReaderPrefs, real: (String) -> String) {
    @Composable fun Spot(key: String) = DropdownChip(real(p.s(key)).ifEmpty { "Nothing" }.take(22), PLACES, p.s(key), round = true) { v -> p.set(key, v) }
    Column(Modifier.fillMaxWidth().outlined(false).padding(9.dp), Arrangement.spacedBy(7.dp), Alignment.CenterHorizontally) {
        Spot("header"); repeat(3) { Box(Modifier.fillMaxWidth(if (it == 2) .6f else 1f).align(Alignment.Start).height(3.dp).background(pal.quietOn, Pill)) }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Spot("footerLeft"); Spot("footerRight") }
        if (p.b("bar")) Bar(.3f, height = 3.dp)
    }
    Text("Shown while the controls are hidden. Tap a place to change it.", style = T.small, color = pal.text2)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        var open by remember { mutableStateOf(false) }
        Box(Modifier.weight(1f)) { TileToggle("Page numbers", if (p.s("numbers") == "print") "Print edition" else "This screen", Lu.Hash, false, Modifier.fillMaxWidth(), if (p.differs("numbers")) ({ p.reset("numbers") }) else null) { open = true }; Menu(open, listOf(block(Item("Print edition", desc = "The numbers of the printed book, when the file has them", checked = p.s("numbers") == "print") { p.set("numbers", "print") }, Item("This screen", desc = "Counted for your text size", checked = p.s("numbers") != "print") { p.set("numbers", "screen") }))) { open = false } }
        TileToggle("Progress bar", if (p.b("bar")) "On" else "Off", Lu.Minus, p.b("bar"), Modifier.weight(1f), if (p.differs("bar")) ({ p.reset("bar") }) else null) { p.set("bar", !p.b("bar")) }
    }
}

@Composable
fun FontSheet(m: EbookModel?, p: ReaderPrefs, families: List<Pair<String, String>> = m?.families().orEmpty(), onClose: () -> Unit) = Sheet(onClose, "Font") {
    val now = p.s("fontFamily")
    SectionTitle("Family")
    Rows { listOf("", "serif", "sans-serif", "monospace").forEachIndexed { i, id -> if (i > 0) Line(); CheckRow(fontName(m, id), id == now) { p.set("fontFamily", id.ifEmpty { null }) } } }
    for ((title, start) in listOf("Your fonts" to "__userfont_", "From the server" to "__serverfont_")) families.filter { it.first.startsWith(start) }.takeIf { it.isNotEmpty() }?.let { list -> SectionTitle(title); Rows { list.forEachIndexed { i, (id, n) -> if (i > 0) Line(); CheckRow(n, id == now) { p.set("fontFamily", id) } } } }
}

/** A page that curls over. The turn itself happens at once underneath, and a picture of the old page rolls away. */
class Curl {
    private var picture by mutableStateOf<Bitmap?>(null)
    private var under by mutableStateOf<Bitmap?>(null)
    private val at = Animatable(0f)
    private var busy = false

    private fun take(m: EbookModel, bg: Color): Bitmap? { val w = m.web ?: return null; if (w.width == 0) return null; return runCatching { Bitmap.createBitmap(w.width, w.height, Bitmap.Config.ARGB_8888).also { b -> android.graphics.Canvas(b).apply { drawColor(android.graphics.Color.rgb((bg.red * 255).toInt(), (bg.green * 255).toInt(), (bg.blue * 255).toInt())); translate(-w.scrollX.toFloat(), -w.scrollY.toFloat()); w.draw(this) } } }.getOrNull() }

    suspend fun run(m: EbookModel, bg: Color, forward: Boolean) {
        if (busy) return
        busy = true
        try {
            val old = take(m, bg)
            if (old == null) { m.turn(forward); return }
            if (forward) { at.snapTo(0f); picture = old; m.turn(true); delay(90); at.animateTo(1f, tween(430)) }
            else { at.snapTo(1f); under = old; m.turn(false); delay(170); picture = take(m, bg); at.animateTo(0f, tween(430)) }
        } finally { picture = null; under = null; busy = false }
    }

    @Composable
    fun Draw(bg: Color) {
        val p = picture; val u = under
        if (p == null && u == null) return
        Canvas(Modifier.fillMaxSize()) {
            if (u != null) drawImage(u.asImageBitmap())
            if (p == null) return@Canvas
            val w = size.width; val h = size.height
            // The fold runs from the lower right corner to the left, a little slanted.
            val fold = w * (1f - at.value * 1.32f); val lean = w * .16f * (1f - abs(at.value - .5f))
            val a = Offset(fold + lean, 0f); val b = Offset(fold - lean * .4f, h)
            val flat = Path().apply { moveTo(-1f, 0f); lineTo(a.x, a.y); lineTo(b.x, b.y); lineTo(-1f, h); close() }
            clipPath(flat) { drawImage(p.asImageBitmap()) }
            val roll = w * .17f
            val back = Path().apply { moveTo(a.x, a.y); lineTo(a.x - roll * .3f, a.y); lineTo(b.x - roll, b.y); lineTo(b.x, b.y); close() }
            clipPath(back) { drawRect(lerpColor(bg, Color.White, .07f)); drawRect(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = .05f), Color.Black.copy(alpha = .0f), Color.Black.copy(alpha = .26f)), b.x - roll, a.x)) }
            val shade = Path().apply { moveTo(a.x, a.y); lineTo(a.x + roll * .5f, a.y); lineTo(b.x + roll * .5f, b.y); lineTo(b.x, b.y); close() }
            clipPath(shade) { drawRect(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = .28f), Color.Transparent), minOf(a.x, b.x), maxOf(a.x, b.x) + roll * .5f)) }
        }
    }
}
