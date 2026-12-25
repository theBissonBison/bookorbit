package app.perigee.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.perigee.core.AppScope
import app.perigee.core.EMPTY
import app.perigee.core.Prefs
import app.perigee.core.Toasts
import app.perigee.core.count
import app.perigee.core.percent
import app.perigee.core.say
import app.perigee.core.toggle
import app.perigee.data.Book
import app.perigee.data.BookFile
import app.perigee.net.Api
import app.perigee.reader.*
import app.perigee.ui.LocalNav
import app.perigee.ui.Lu
import app.perigee.ui.Screen
import app.perigee.ui.kit.*
import app.perigee.ui.theme.LocalPalette
import app.perigee.ui.theme.T
import app.perigee.ui.theme.isDark
import app.perigee.ui.theme.pal
import app.perigee.work.Downloads
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.math.roundToInt

/** An open PDF, DjVu file or comic: its pages, the place in it, and saving that place. */
class PagesModel(val book: Book, val source: BookFile, private val at: Int?, val scope: CoroutineScope) {
    val comic = source.kind == app.perigee.data.Kind.Comic
    val prefs = if (comic) ReaderPrefs("cbx", source.id, CBX_SERVER, EMPTY, Prefs.none) else ReaderPrefs("pdf", source.id, EMPTY, PDF_PHONE, Prefs.pdfDefaults, false)
    private val places = Places(book.id, source.id)
    val sitting = Sitting(book.id, source.id)
    var store by mutableStateOf<PageStore?>(null); private set
    var loading by mutableStateOf<Float?>(0f); private set
    var error by mutableStateOf<String?>(null); private set
    val mover = PageMover(0)
    var controls by mutableStateOf(!Prefs.openHidden.value)
    var ahead by mutableStateOf<Place?>(null); var back by mutableStateOf<Int?>(null)
    var turned by mutableIntStateOf(0); private set
    val found = mutableStateListOf<PdfMatch>(); var query by mutableStateOf(""); var searching by mutableStateOf(false); var hit by mutableIntStateOf(-1); var pill by mutableStateOf(false)
    var finished by mutableStateOf(false)
    private var search: Job? = null; private var saver: Job? = null
    val total: Int get() = store?.source?.count ?: 0
    val page: Int get() = mover.page
    val pdf: PdfSource? get() = store?.source as? PdfSource
    /** The last page of the pair on screen, which is what counts as read. */
    var showing by mutableIntStateOf(1)
    val done: Double get() = if (total == 0) 0.0 else (page + showing).coerceAtMost(total) * 100.0 / total

    init { open(); Downloads.opened(book); scope.launch { prefs.load() }; turned = app.perigee.core.Db.get("turned:${source.id}")?.toIntOrNull() ?: 0 }

    fun open() = scope.launch {
        error = null; loading = 0f
        try {
            val known = async { places.soon(scope) { mine, theirs -> if (at == null && store != null) late(mine, theirs) } }
            val s = PageStore(openPages(book, source) { loading = it })
            val (mine, theirs) = known.await()
            opened = (at ?: choose(mine, theirs, s.source.count)).coerceIn(0, s.source.count - 1)
            mover.page = opened; store = s; loading = null
            sitting.touch(done)
        } catch (e: CancellationException) { throw e } catch (e: Exception) { loading = null; error = if (Api.offline.value) "This book is not on your phone, and the server can't be reached." else e.say() }
    }

    private var opened = 0
    private fun pageOf(p: Place?, count: Int): Int = p?.page?.let { it - 1 } ?: p?.percent?.takeIf { it > 0 }?.let { (it / 100 * count).roundToInt() - 1 } ?: 0
    /** Where to open. A newer place from another device is offered, not taken, when this phone has one of its own. */
    private fun choose(mine: Place?, theirs: Place?, count: Int): Int = when { mine == null -> pageOf(theirs, count); theirs?.at != null && mine.at != null && theirs.at.isAfter(mine.at.plusSeconds(20)) && pageOf(theirs, count) != pageOf(mine, count) -> { ahead = theirs; pageOf(mine, count) }; else -> pageOf(mine, count) }
    /** The server's answer came after the pages were shown. Whoever has not turned one yet is taken to the right place. */
    private fun late(mine: Place?, theirs: Place?) { val to = choose(mine, theirs, total).coerceIn(0, total - 1); if (mine == null && to != page) { if (mover.moved == 0 && page == opened) { opened = to; mover.page = to; mover.go(to) } else if (theirs != null) ahead = theirs } }

    fun moved() {
        sitting.touch(done)
        saver?.cancel(); saver = scope.launch { places.save(Place(done, page = page + 1), false); delay(2000); places.save(Place(done, page = page + 1), true) }
        (store?.source as? PictureSource)?.let { s -> scope.launch { for (i in 1..4) s.fetch(page + i) } }
        if (done >= 100) Downloads.finished(book.id)
    }
    fun saveNow() { if (store != null && mover.moved > 0) AppScope.launch { places.save(Place(done, page = page + 1), true) } }
    fun close() { saveNow(); sitting.pause(); val s = store; store = null; AppScope.launch { delay(600); runCatching { s?.source?.close() } } }
    /** A jump the user may want to undo. */
    fun jump(to: Int) { if (to == page) return; back = page; mover.moved++; mover.go(to) }
    fun turnBy(deg: Int) { turned = (turned + deg + 360) % 360; val t = turned; AppScope.launch(kotlinx.coroutines.Dispatchers.IO) { app.perigee.core.Db.put("turned:${source.id}", "$t") } }
    fun goAhead() { ahead?.let { a -> ahead = null; jump(((a.page ?: ((a.percent / 100 * total).roundToInt())) - 1).coerceIn(0, total - 1)) } }

    fun find(q: String, case: Boolean, whole: Boolean) {
        search?.cancel(); query = q; found.clear(); hit = -1
        val p = pdf; if (q.trim().length < 2 || p == null) { searching = false; return }
        search = scope.launch { searching = true; delay(300); try { for (i in 0 until p.count) { val r = p.work { find(i, q.trim(), case, whole) }; if (r.isNotEmpty()) found += r; if (found.size > 2000) break } } finally { searching = false } }
    }
    fun step(to: Int) { val m = found.getOrNull(to) ?: return; hit = to; pill = true; jump(m.page) }
    fun endSearch() { search?.cancel(); searching = false; pill = false; found.clear(); query = ""; hit = -1 }
}

fun pdfScreen(book: Book, file: BookFile, page: Int? = null): Screen = Screen("read:${book.id}", full = true) { e -> PdfPage(e.hold { PagesModel(book, file, page, e.scope) }) }

private fun JsonElement?.w() = (this as? JsonPrimitive)?.contentOrNull.orEmpty()
private fun pdfName(k: String): Pair<String, (JsonElement?) -> String>? = when (k) {
    "scrollMode" -> "Style" to { v -> v.w().replaceFirstChar(Char::uppercase) }; "spread" -> "Spread" to { v -> SPREADS.firstOrNull { it.first == v.w() }?.second.orEmpty() }; "zoomMode" -> "Zoom" to { v -> mapOf("fit-width" to "Fit width", "fit-page" to "Fit page", "auto" to "Automatic", "custom" to "Custom")[v.w()].orEmpty() }; "customScale" -> "Custom zoom" to { v -> "${((v.w().toDoubleOrNull() ?: 1.0) * 100).roundToInt()}%" }; else -> null
}

/** The top, bottom and messages that PDFs and comics share. */
@Composable
fun PagesFrame(m: PagesModel, darkPage: Boolean, onTitle: () -> Unit, menu: List<Block>, onSearch: (() -> Unit)?, panel: (@Composable () -> Unit)?, onPanel: () -> Unit, onClosePanel: () -> Unit, rtl: Boolean, dim: Float, waiting: String, extra: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit = {}, pages: @Composable (touched: () -> Unit) -> Unit) {
    val nav = LocalNav.current; var touches by remember { mutableIntStateOf(0) }
    fun close() { m.close(); nav.back() }
    Back { when { panel != null -> onClosePanel(); m.pill -> m.endSearch(); else -> close() } }
    ReaderFrame(m.controls, darkPage, touches, { f -> touches++; m.sitting.touch(); m.mover.turn(f) }, { m.saveNow(); m.sitting.pause() }, { m.sitting.resume() })
    LaunchedEffect(m.mover.moved) { if (m.mover.moved > 0) { touches++; m.moved() } }
    LaunchedEffect(m.page) { if (m.back == m.page) m.back = null }
    Box(Modifier.fillMaxSize().background(if (pal.pure || !darkPage) pal.middle else Color(0xFF0D0D0D))) {
        if (m.store != null) { pages { touches++; m.sitting.touch() }; if (dim > .01f) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = dim))) }
        else if (m.error != null) Box(Modifier.fillMaxSize(), Alignment.Center) { Failed(m.error!!) { m.open() } } else Box(Modifier.fillMaxSize(), Alignment.Center) { Loading(waiting + (m.loading?.takeIf { it > 0 }?.let { ", ${(it * 100).toInt()}%" } ?: "")) }
        extra()
        Column(Modifier.align(Alignment.TopCenter)) {
            AnimatedVisibility(m.controls || m.store == null, enter = fadeIn() + slideInVertically { -it / 2 }, exit = fadeOut() + slideOutVertically { -it / 2 }) { ReaderTop(m.book.title, null, ::close, onTitle, m.store != null) { if (onSearch != null) IconBtn(Lu.Search, "Search", m.store != null, onClick = onSearch); MenuBtn(Lu.EllipsisVertical, "Reader menu", menu) } }
            if (m.back != null && (m.controls || panel != null)) ReturnPill("Return to p. ${m.back!! + 1}", { m.mover.moved++; m.mover.go(m.back!!); m.back = null }) { m.back = null }
            m.ahead?.let { a -> Row(Modifier.fillMaxWidth().padding(10.dp).clip(RoundedCornerShape(18.dp)).background(pal.card).border(1.dp, pal.line, RoundedCornerShape(18.dp)).padding(start = 15.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) { Text("You're at ${a.page?.let { "page $it" } ?: percent(a.percent)} on another device. Go there?", Modifier.weight(1f).padding(vertical = 12.dp), style = T.small); TextBtn("Go there") { m.goAhead() }; IconBtn(Lu.X, "Dismiss", size = 17.dp) { m.ahead = null } } }
        }
        Box(Modifier.align(Alignment.BottomCenter)) { when {
            panel != null -> panel()
            m.pill -> Row(Modifier.navigationBarsPadding().padding(bottom = 18.dp).clip(Pill).background(pal.card).border(1.dp, pal.line, Pill).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) { IconBtn(Lu.ArrowUp, "Previous match", m.hit > 0) { m.step(m.hit - 1) }; Text("${m.hit + 1} of ${m.found.size}", Modifier.clickable { onSearch?.invoke() }.padding(12.dp), style = T.button); IconBtn(Lu.ArrowDown, "Next match", m.hit < m.found.lastIndex) { m.step(m.hit + 1) }; IconBtn(Lu.X, "End search") { m.endSearch() } }
            else -> AnimatedVisibility(m.controls && m.store != null, enter = fadeIn() + slideInVertically { it / 2 }, exit = fadeOut() + slideOutVertically { it / 2 }) { FloatingPanel {
                PanelPlayer { nav.player = true }
                var drag by remember { mutableStateOf<Float?>(null) }; val n = m.total.coerceAtLeast(1); val at = drag?.let { (it * (n - 1)).roundToInt() } ?: m.page; val left = n - at - m.showing
                Scrubber(drag ?: if (n > 1) m.page / (n - 1f) else 0f, emptyList(), { drag = it }, { drag?.let { m.jump((it * (n - 1)).roundToInt()) }; drag = null }, m.page > 0, m.page + m.showing < n, { m.mover.turn(false) }, { m.mover.turn(true) }, "Previous page", "Next page", rtl)
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) { Column(Modifier.padding(start = 8.dp)) { Text("Page ${at + 1} of $n", style = T.rowBold); Text("${percent((at + m.showing).coerceAtMost(n) * 100.0 / n)} · ${if (left > 0) count(left, "page") + " left" else "Last page"}", style = T.small, color = pal.text2) }; RoundBtn(Lu.ALargeSmall, "Reading options", 48.dp, pal.quietOn, pal.onQuiet, 24.dp, onClick = onPanel) }
            } }
        } }
    }
    if (m.finished) FinishedPage(m, { m.finished = false }) { close() }
}

@Composable
private fun PdfPage(m: PagesModel) {
    val p = m.prefs; val wide = LocalConfiguration.current.let { it.screenWidthDp > it.screenHeightDp }
    var panel by remember { mutableStateOf(false) }; var sheet by remember { mutableStateOf<String?>(null) }
    val look = Prefs.pdfLook.now().let { if (it == "auto") (if (isDark()) "dark" else "original") else it }; val crop = Prefs.pdfCrop.now(); val turn = Prefs.pageTurn.now(); Prefs.pdfDefaults.now()
    val style = p.s("scrollMode"); val spread = p.s("spread")
    val layout = PageLayout(if (style == "page") "paged" else style, p.s("zoomMode"), (p.n("customScale") ?: 1.0).toFloat(), spread, false, m.turned, if (crop) "margins" else "none", 8, lookFilter(look), turn != "none", if (pal.pure) (if (look == "dark") pal.middle else pal.line) else if (look == "dark") Color(0xFF111111) else if (isDark()) Color(0xFF1C1A17) else Color(0xFFD9D4CB))
    m.showing = if (spread == "none" || spread == "auto" && !wide) 1 else spreads(m.total, spread, wide).firstOrNull { m.page in it }?.size ?: 1
    val stored = Downloads.all.nowState()[m.book.id]
    PagesFrame(m, look == "dark" || isDark(), { sheet = "pages" }, listOf(block(Item("Pages", Lu.LayoutGrid, enabled = m.store != null) { sheet = "pages" }, Item("Go to page", Lu.Hash, enabled = m.store != null) { sheet = "go" }), block(if (stored != null) Item(if (stored.stored) "Remove download" else "Cancel download", Lu.Trash2) { Downloads.remove(listOf(m.book.id)) } else Item("Download", Lu.Download) { Downloads.add(listOf(m.book), setOf(m.source.id)) })),
        if (m.source.format == "pdf") ({ sheet = "search" }) else null, if (panel) ({ PdfPanel(m, p) { panel = false } }) else null, { panel = true }, { panel = false }, false, Prefs.pdfDim.now(), if (m.source.format == "pdf") "Downloading PDF" else "Opening") { touched ->
        PagesView(m.store!!, layout, m.mover, if (m.pill) m.found.groupBy { it.page } else emptyMap(), m.found.getOrNull(m.hit), onTap = { x, y -> touched(); if (panel) panel = false else when (if (style != "page") Zone.Middle else zoneOf(x, y, Prefs.tapZones.value, false)) { Zone.Back -> m.mover.turn(false); Zone.Forward -> m.mover.turn(true); Zone.Middle -> m.controls = !m.controls } }, onPastEnd = { m.finished = true })
    }
    sheet?.let { s -> DocumentSheet(m, if (s == "go") "pages" else s, s == "go") { sheet = null } }
}

@Composable
fun Thumbnail(store: PageStore, page: Int, modifier: Modifier = Modifier) { val b by produceState<ImageBitmap?>(null, store, page) { value = try { store.page(page, 240).asImageBitmap() } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } }; Box(modifier.aspectRatio(store.ratio(page, 0, null).coerceIn(.4f, 1.8f)).clip(RoundedCornerShape(6.dp)).background(pal.quiet), Alignment.Center) { b?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) } } }

@Composable
fun PageGrid(m: PagesModel, focus: Boolean, close: () -> Unit) {
    var text by remember { mutableStateOf("") }; val grid = rememberLazyGridState(); val store = m.store ?: return
    fun go() { val n = text.toIntOrNull(); if (n != null && n in 1..m.total) { m.jump(n - 1); close() } else Toasts.show("There are ${m.total} pages") }
    LaunchedEffect(Unit) { grid.scrollToItem((m.page / 3 * 3).coerceAtLeast(0)) }
    Column(Modifier.padding(horizontal = 16.dp)) {
        val f = remember { androidx.compose.ui.focus.FocusRequester() }; if (focus) LaunchedEffect(Unit) { delay(250); runCatching { f.requestFocus() } }
        Row(Modifier.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f).height(52.dp).border(1.dp, pal.line, Pill).padding(horizontal = 18.dp), Alignment.CenterStart) { Input(text, { text = it.filter(Char::isDigit).take(6) }, "Go to page", Modifier.fillMaxWidth(), keyboard = KeyboardType.Number, action = ImeAction.Go, onAction = ::go, focus = f) }; Spacer(Modifier.width(10.dp)); SheetAction("Go", text.isNotEmpty(), onClick = ::go) }
        LazyVerticalGrid(GridCells.Fixed(3), Modifier.fillMaxSize(), grid, PaddingValues(bottom = 30.dp), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) { items(m.total) { i -> Column(Modifier.clickable(onClickLabel = "Page ${i + 1}") { m.jump(i); close() }, horizontalAlignment = Alignment.CenterHorizontally) { Thumbnail(store, i, Modifier.fillMaxWidth().then(if (i == m.page) Modifier.border(2.5.dp, pal.accent, RoundedCornerShape(6.dp)) else Modifier)); Text("${i + 1}", Modifier.padding(top = 4.dp), style = T.tiny, color = if (i == m.page) pal.accent else pal.text2) } } }
    }
}

@Composable
private fun DocumentSheet(m: PagesModel, first: String, focus: Boolean, onClose: () -> Unit) {
    var tab by remember { mutableStateOf(first) }
    Sheet(onClose, "Document", m.book.title, tall = true, scroll = false, pad = false) { close ->
        TextTabs(listOfNotNull(Triple("pages", "Pages", null), if (m.pdf != null) Triple("contents", "Contents", null) else null, if (m.pdf != null) Triple("search", "Search", null) else null), tab) { tab = it }
        when (tab) {
            "pages" -> PageGrid(m, focus, close)
            "contents" -> { val list by produceState<List<Outline>?>(null) { value = runCatching { m.pdf!!.work { outline } }.getOrDefault(emptyList()) }; val l = list; if (l == null) Loading() else if (l.isEmpty()) Empty(Lu.List, "No contents", "This PDF does not include a document outline.") else { val now = l.indexOfLast { it.page <= m.page }; LazyColumn(contentPadding = PaddingValues(16.dp)) { itemsIndexed(l) { i, o -> Row(Modifier.fillMaxWidth().clickable { m.jump(o.page); close() }.padding(start = (6 + o.depth * 16).dp, end = 4.dp, top = 14.dp, bottom = 14.dp)) { Text(o.title, Modifier.weight(1f), style = T.row, color = if (i == now) pal.accent else pal.text); Text("${o.page + 1}", color = pal.text2) }; Line(0.dp) } } } }
            else -> {
                var q by remember { mutableStateOf(m.query) }; val case = Prefs.searchCase.now(); val whole = Prefs.searchWords.now(); LaunchedEffect(q, case, whole) { if (q != m.query || m.found.isEmpty()) m.find(q, case, whole) }
                Column(Modifier.padding(horizontal = 16.dp)) {
                    SearchBox(q, { q = it }, "Search this PDF", Modifier.padding(vertical = 12.dp), outlined = true, autoFocus = true); Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) { Chip("Match case", case, if (case) Lu.Check else null, round = true) { Prefs.searchCase.toggle(); m.query = "" }; Chip("Whole word", whole, if (whole) Lu.Check else null, round = true) { Prefs.searchWords.toggle(); m.query = "" } }
                    if (q.trim().length >= 2) Text(count(m.found.size, "match", "matches") + if (m.searching) " so far" else "", Modifier.padding(vertical = 10.dp), color = pal.text2)
                    if (q.trim().length >= 2 && m.found.isEmpty() && !m.searching) Empty(Lu.Search, "No matches", "A scanned document may hold pictures of text only.")
                    LazyColumn(contentPadding = PaddingValues(bottom = 30.dp)) { itemsIndexed(m.found) { i, r -> Column(Modifier.fillMaxWidth().clickable { m.step(i); m.controls = false; close() }.padding(vertical = 12.dp)) { Text(buildAnnotatedString { append(r.before); withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = pal.accent)) { append(r.hit) }; append(r.after) }, maxLines = 3, overflow = TextOverflow.Ellipsis); Text("Page ${r.page + 1}", Modifier.padding(top = 4.dp), style = T.small, color = pal.text2) }; Line(0.dp) } }
                }
            }
        }
    }
}

@Composable
private fun PdfPanel(m: PagesModel, p: ReaderPrefs, onClose: () -> Unit) {
    var tab by remember { mutableStateOf("zoom") }; val ch = p.changes
    SettingsPanel(listOf(PanelTab("zoom", "Zoom", Lu.ZoomIn, ch.any { it == "zoomMode" || it == "customScale" }), PanelTab("theme", "Theme", Lu.Contrast), PanelTab("layout", "Layout", Lu.FileText, ch.any { it == "scrollMode" || it == "spread" }), PanelTab("controls", "Controls", Lu.Hand)), tab, { tab = it }, { if (tab == "zoom" || tab == "layout") ScopeButton(p, ::pdfName, "This document", "All PDFs", Lu.FileText) else PhoneScope() }, onClose) {
        when (tab) {
            "zoom" -> {
                val z = p.s("zoomMode"); val now = if (z == "custom") (p.n("customScale") ?: 1.0).toFloat() else m.mover.percent
                fun to(v: Float) { p.set("customScale", Math.round(v.coerceIn(.25f, 4f) * 20) / 20.0); p.set("zoomMode", "custom") }
                Stepper("${(now * 100).roundToInt()}%", "Zoom", canDown = now > .26f, canUp = now < 3.99f, onDown = { to(now - .1f) }, onUp = { to(now + .1f) })
                Text("FIT", style = T.group, color = pal.text2); Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf(Triple("auto", "Auto", Lu.Sparkle), Triple("fit-page", "Page", Lu.FileText), Triple("fit-width", "Width", Lu.MoveHorizontal), Triple("custom", "Custom", Lu.SlidersHorizontal)).forEach { (id, n, i) -> Column(Modifier.weight(1f).outlined(z == id).pick(z == id, n) { if (id == "custom") to(now) else p.set("zoomMode", id) }.padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) { Ic(i, null, if (z == id) pal.accent else pal.text2, 21.dp); Text(n, Modifier.padding(top = 5.dp), style = T.tiny) } } }
                Segmented(listOf(Seg(false, "Full page"), Seg(true, "Cropped")), Prefs.pdfCrop.now(), quiet = true) { Prefs.pdfCrop.value = it }; Text("Margins apply to all PDFs on this phone.", style = T.small, color = pal.text2)
            }
            "theme" -> { val s = m.store; val small by produceState<ImageBitmap?>(null, s, m.page) { value = s?.let { runCatching { it.page(m.page, 240).asImageBitmap() }.getOrNull() } }; Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) { LOOKS.forEach { (id, n) -> LookCard(id, n, 48.dp, page = small) } }; DimRow(Prefs.pdfDim) }
            "layout" -> {
                Segmented(listOf(Seg("page", "Page"), Seg("vertical", "Vertical"), Seg("horizontal", "Horizontal")), p.s("scrollMode"), quiet = true) { p.set("scrollMode", it) }
                Text("SPREAD", style = T.group, color = pal.text2); Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { SPREADS.forEach { (id, n) -> val on = p.s("spread") == id; Column(Modifier.weight(1f).outlined(on).pick(on, n) { p.set("spread", id) }.padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) { Ic(if (id == "none") Lu.Square else if (id == "auto") Lu.Sparkle else Lu.Columns2, null, if (on) pal.accent else pal.text2, 21.dp); Text(n, Modifier.padding(top = 5.dp), style = T.tiny) } } }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Text("Rotation", Modifier.weight(1f)); RoundBtn(Lu.RotateCcw, "Turn left", 42.dp) { m.turnBy(-90) }; Text("${m.turned}°", Modifier.width(62.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center, style = T.rowBold); RoundBtn(Lu.RotateCw, "Turn right", 42.dp) { m.turnBy(90) } }
                Text("Rotation always applies to this document alone.", style = T.small, color = pal.text2)
            }
            else -> ControlsTab(false, Prefs.tapZones, false)
        }
    }
}
