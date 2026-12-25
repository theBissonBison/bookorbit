package app.perigee.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.perigee.core.AppScope
import app.perigee.core.J
import app.perigee.core.Prefs
import app.perigee.core.Toasts
import app.perigee.core.s
import app.perigee.core.toggle
import app.perigee.data.Book
import app.perigee.data.BookFile
import app.perigee.data.Books
import app.perigee.data.Status
import app.perigee.net.Api
import app.perigee.reader.*
import app.perigee.ui.LocalNav
import app.perigee.ui.Lu
import app.perigee.ui.Screen
import app.perigee.ui.kit.*
import app.perigee.ui.read
import app.perigee.ui.theme.LocalPalette
import app.perigee.ui.theme.T
import app.perigee.ui.theme.pal
import app.perigee.work.Downloads
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

fun comicScreen(book: Book, file: BookFile, page: Int? = null): Screen = Screen("read:${book.id}", full = true) { e -> ComicPage(e.hold { PagesModel(book, file, page, e.scope) }) }

private fun cbxName(k: String): Pair<String, (JsonElement?) -> String>? {
    fun of(vararg p: Pair<String, String>) = { v: JsonElement? -> p.toMap()[(v as? JsonPrimitive)?.contentOrNull].orEmpty() }
    return when (k) { "scrollMode" -> "Style" to of("paginated" to "Paged", "infinite" to "Scroll", "long-strip" to "Webtoon"); "direction" -> "Direction" to of("ltr" to "Left to right", "rtl" to "Right to left"); "fitMode" -> "Fit" to of("fit-page" to "Page", "fit-width" to "Width", "fit-height" to "Height", "actual" to "Actual"); "bgColor" -> "Canvas" to of("black" to "Black", "gray" to "Gray", "white" to "White"); "autoAdvance" -> "Auto-advance" to of("true" to "On", "false" to "Off"); else -> null }
}

/** The next book of the series that can be opened the same way. */
suspend fun nextInSeries(b: Book, group: String): Book? = b.seriesId?.let { s -> runCatching { (Api.obj("/series/$s/books/${b.id}/next", "formatGroup" to group)["next"] as? J)?.s("bookId")?.toIntOrNull()?.let { Book.of(Books.detail(it)) } }.getOrNull() }

@Composable
private fun ComicPage(m: PagesModel) {
    val nav = LocalNav.current; val p = m.prefs; val outer = pal
    var panel by remember { mutableStateOf(false) }; var grid by remember { mutableStateOf(false) }; var auto by remember { mutableStateOf(false) }; var paused by remember { mutableStateOf(false) }
    val paged = p.s("scrollMode") == "paginated"; val rtl = p.s("direction") == "rtl"; val ground = when (p.s("bgColor")) { "white" -> Color.White; "gray" -> Color(0xFF3A3A3A); else -> Color.Black }; val dark = p.s("bgColor") != "white"
    val layout = PageLayout(if (paged) "paged" else "vertical", if (paged) p.s("fitMode") else "fit-width", 1f, "none", rtl && paged, 0, if (paged && Prefs.comicCrop.now()) "border" else "none", if (p.s("scrollMode") == "infinite") 14 else 0, lookFilter(Prefs.comicFilter.now()), Prefs.pageTurn.now() != "none", ground)
    val speed = Prefs.comicAutoScroll.now(); val density = LocalDensity.current
    LaunchedEffect(auto, paused, paged, speed) { if (!auto || paused || paged) return@LaunchedEffect; var last = 0L; while (true) { val t = withFrameNanos { it }; if (last > 0) { m.mover.scroll?.invoke(with(density) { 46.dp.toPx() } * speed * (t - last) / 1e9f); m.sitting.touch() }; last = t } }
    fun past() { if (p.b("autoAdvance")) AppScope.launch { val n = nextInSeries(m.book, "cbx"); if (n?.readable != null) { m.close(); Books.setStatus(m.book.id, Status.Read); Toasts.show("Now: ${n.title}"); nav.back(); nav.read(n) } else m.finished = true } else m.finished = true }
    val stored = Downloads.all.nowState()[m.book.id]
    androidx.compose.runtime.CompositionLocalProvider(LocalPalette provides remember(outer, ground) { outer.onPage(if (dark) Color(0xFF141414) else Color(0xFFF6F4F0), if (dark) Color(0xFFECECEC) else Color(0xFF1C1C1C), dark) }) {
        PagesFrame(m, dark, { grid = true }, listOfNotNull(block(Item("Pages", Lu.LayoutGrid, enabled = m.store != null) { grid = true }, if (!paged) Item(if (auto) "Stop auto-scroll" else "Auto-scroll", Lu.ChevronsDown) { auto = !auto; paused = false; m.controls = false } else null), block(if (stored != null) Item(if (stored.stored) "Remove download" else "Cancel download", Lu.Trash2) { Downloads.remove(listOf(m.book.id)) } else Item("Download", Lu.Download) { Downloads.add(listOf(m.book), setOf(m.source.id)) })), null,
            if (panel) ({ ComicPanel(m, p, paged, auto, { auto = it; paused = false; if (it) { panel = false; m.controls = false } }) { panel = false } }) else null, { panel = true }, { panel = false }, rtl, Prefs.comicDim.now(), "Opening the comic",
            extra = { if (auto && !m.controls) Row(Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(12.dp).clip(Pill).background(pal.card).clickable { paused = !paused }.padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) { Ic(if (paused) Lu.Play else Lu.Pause, if (paused) "Go on scrolling" else "Pause scrolling", pal.accent, 16.dp); Text("  %.1f×".format(speed), style = T.small) } }) { touched ->
            PagesView(m.store!!, layout, m.mover, onTap = { x, y -> touched(); when { panel -> panel = false; auto && !m.controls -> paused = !paused; else -> when (if (!paged) Zone.Middle else zoneOf(x, y, Prefs.comicTapZones.value, rtl)) { Zone.Back -> m.mover.turn(false); Zone.Forward -> m.mover.turn(true); Zone.Middle -> m.controls = !m.controls } } }, onPastEnd = ::past)
        }
    }
    if (grid) Sheet({ grid = false }, "Pages", m.book.title, tall = true, scroll = false, pad = false) { close -> PageGrid(m, false, close) }
}

@Composable
private fun ComicPanel(m: PagesModel, p: ReaderPrefs, paged: Boolean, auto: Boolean, onAuto: (Boolean) -> Unit, onClose: () -> Unit) {
    var tab by remember { mutableStateOf("layout") }
    SettingsPanel(listOf(PanelTab("layout", "Layout", Lu.FileText, p.changes.isNotEmpty()), PanelTab("night", "Night", Lu.Moon), PanelTab("controls", "Controls", Lu.Hand)), tab, { tab = it }, { if (tab == "layout") ScopeButton(p, ::cbxName, "This comic", "All comics", Lu.MessageCircle) else PhoneScope() }, onClose) {
        when (tab) {
            "layout" -> {
                Segmented(listOf(Seg("paginated", "Paged"), Seg("infinite", "Scroll"), Seg("long-strip", "Webtoon")), p.s("scrollMode"), quiet = true) { p.set("scrollMode", it) }
                Segmented(listOf(Seg("ltr", "Left to right"), Seg("rtl", "Right to left")), p.s("direction"), quiet = true) { p.set("direction", it) }
                Text("FIT", style = T.group, color = pal.text2); Segmented(listOf(Seg("fit-page", "Page"), Seg("fit-width", "Width"), Seg("fit-height", "Height"), Seg("actual", "Actual")), p.s("fitMode"), quiet = true) { p.set("fitMode", it) }; if (!paged) Text("Fit applies in paged mode. Scroll and Webtoon fill the width.", style = T.small, color = pal.text2)
                Text("CANVAS", style = T.group, color = pal.text2); Segmented(listOf(Seg("black", "Black"), Seg("gray", "Gray"), Seg("white", "White")), p.s("bgColor"), quiet = true) { p.set("bgColor", it) }
                TileToggle("Auto-advance", if (p.b("autoAdvance")) "Opens the next issue" else "Off", Lu.StepForward, p.b("autoAdvance"), Modifier.fillMaxWidth(), if (p.differs("autoAdvance")) ({ p.reset("autoAdvance") }) else null) { p.set("autoAdvance", !p.b("autoAdvance")) }
            }
            "night" -> { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { FILTERS.forEach { (id, n) -> FilterCard(id, n, Modifier.weight(1f)) } }; DimRow(Prefs.comicDim) }
            else -> {
                val s = Prefs.comicAutoScroll.now(); SliderRow("Auto-scroll", s, .25f..5f, "%.1f×".format(s), .1f) { Prefs.comicAutoScroll.value = it }
                if (!paged) QuietBtn(if (auto) "Stop auto-scroll" else "Start auto-scroll", Modifier.fillMaxWidth(), if (auto) Lu.Pause else Lu.Play) { onAuto(!auto) } else Text("Moves Scroll and Webtoon by itself.", style = T.small, color = pal.text2)
                TileToggle("Crop margins", if (Prefs.comicCrop.now()) "On" else "Off", Lu.Scissors, Prefs.comicCrop.now(), Modifier.fillMaxWidth()) { Prefs.comicCrop.toggle() }
                ControlsTab(false, Prefs.comicTapZones, true)
            }
        }
    }
}

/** Shown past the last page of a PDF or comic. */
@Composable
fun FinishedPage(m: PagesModel, onBack: () -> Unit, onClose: () -> Unit) {
    val nav = LocalNav.current; var status by remember { mutableStateOf(m.book.status) }; var rating by remember { mutableStateOf(m.book.rating) }; var next by remember { mutableStateOf<Book?>(null) }
    LaunchedEffect(Unit) { next = nextInSeries(m.book, if (m.comic) "cbx" else "pdf") }
    Back { onBack() }
    Box(Modifier.background(pal.middle)) { Backdrop(); LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(26.dp, 70.dp)) { item { Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Cover(m.book, Modifier.width(150.dp), badges = false); Text("The end", Modifier.padding(top = 22.dp), style = T.section); Text(m.book.title, Modifier.padding(top = 5.dp), style = T.bookTitle, textAlign = TextAlign.Center); Gap(20.dp)
        if (status == Status.Read) Row(verticalAlignment = Alignment.CenterVertically) { Ic(Lu.CircleCheck, null, pal.good); Text("  Marked as read", color = pal.good) } else PrimaryBtn("Mark as read", Modifier.fillMaxWidth(), Lu.Check) { Books.setStatus(m.book.id, Status.Read); status = Status.Read }
        Gap(24.dp); Stars(rating, 36.dp, gap = 6.dp) { rating = it; Books.rate(m.book.id, it) }; Gap(26.dp)
        next?.let { n -> Card(Modifier.clickable { onClose(); nav.read(n) }, PaddingValues(14.dp)) { Row(verticalAlignment = Alignment.CenterVertically) { Thumb(n, 48.dp); Column(Modifier.weight(1f).padding(horizontal = 14.dp)) { Text("NEXT IN ${n.series?.uppercase()}", style = T.group, color = pal.accent, maxLines = 1); Text(n.title, style = T.rowBold) }; Ic(Lu.ChevronRight, null, pal.text2) } }; Gap() }
        TextBtn("Back to the last page", onClick = onBack); TextBtn("Close the book", color = pal.text2, onClick = onClose)
    } } } }
}
