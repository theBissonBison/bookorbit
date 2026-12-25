package app.perigee.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import app.perigee.ui.kit.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.perigee.core.J
import app.perigee.core.Prefs
import app.perigee.core.Toasts
import app.perigee.core.count
import app.perigee.core.d
import app.perigee.core.jo
import app.perigee.core.localDay
import app.perigee.core.monthDayYear
import app.perigee.core.percent
import app.perigee.core.s
import app.perigee.core.say
import app.perigee.core.speed
import app.perigee.core.toggle
import app.perigee.data.Books
import app.perigee.data.HIGHLIGHTS
import app.perigee.data.Highlight
import app.perigee.data.Marks
import app.perigee.data.Status
import app.perigee.net.Api
import app.perigee.reader.*
import app.perigee.speech.Speech
import app.perigee.speech.VoiceInfo
import app.perigee.speech.Voices
import app.perigee.ui.LocalNav
import app.perigee.ui.Lu
import app.perigee.ui.kit.*
import app.perigee.ui.read
import app.perigee.ui.theme.T
import app.perigee.ui.theme.pal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Contents, Search, Notebook, Bookmarks and Timeline of the open book. */
@Composable
fun BookSheet(m: EbookModel, tab: String, onTab: (String) -> Unit, onClose: () -> Unit) = Sheet(onClose, tab.replaceFirstChar(Char::uppercase), m.book.title, tall = true, scroll = false, pad = false) { close ->
    TextTabs(listOf(Triple("contents", "Contents", Lu.List), Triple("search", "Search", Lu.Search), Triple("notebook", "Notebook", Lu.NotebookPen), Triple("bookmarks", "Bookmarks", Lu.Bookmark), Triple("timeline", "Timeline", Lu.Route)), tab, onTab)
    Box(Modifier.weight(1f)) {
        when (tab) {
            "contents" -> Contents(m, close)
            "search" -> SearchTab(m, close)
            "notebook" -> MarksTab(m, close)
            "bookmarks" -> BookmarksTab(m, close)
            else -> {
                var sessions by remember { mutableStateOf<List<J>?>(null) }
                var problem by remember { mutableStateOf<String?>(null) }
                LaunchedEffect(Unit) { m.sitting.touch(); try { sessions = loadSessions(m.book.id) } catch (e: Exception) { problem = e.say() } }
                LazyColumn(contentPadding = PaddingValues(16.dp)) { item {
                    val first = remember { m.sitting.from.coerceAtLeast(0.0) }
                    if (sessions == null && problem != null) Failed(problem!!) { problem = null } else if (sessions == null) Loading()
                    else TimelineContent(sessions!!.filter { it.s("startedAt")?.let { s -> app.perigee.core.instant(s)?.toEpochMilli() } != m.sitting.startedAt / 1000 * 1000 }, LiveSitting(m.sitting.startedAt, m.sitting.seconds, first, m.sitting.to, m.here.chapter, false), m.here.fraction * 100, { p -> m.goFraction((p / 100).toFloat()); close() })
                } }
            }
        }
    }
}

@Composable
private fun Contents(m: EbookModel, close: () -> Unit) {
    val now = m.here.toc
    val list = rememberLazyListState()
    var page by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { if (now > 3) list.scrollToItem(now - 2) }
    LazyColumn(Modifier.padding(horizontal = 16.dp), list, PaddingValues(top = 12.dp, bottom = 30.dp)) {
        item { Text("Table of contents", Modifier.padding(4.dp), style = T.group, color = pal.text2) }
        itemsIndexed(m.toc) { i, t ->
            val on = i == now
            Column(Modifier.clickable { if (t.href != null) { m.go(t.href); close() } }) {
                Row(Modifier.fillMaxWidth().padding(start = (6 + t.depth * 16).dp, end = 4.dp, top = 14.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text(t.label, style = T.row, color = if (on) pal.accent else pal.text); if (on) Text("${percent(m.here.fraction * 100)} through book · ${m.here.minutesChapter}m left in ch.", style = T.small, color = pal.text2) }
                    if (t.minutes > 0) Text("${t.minutes}m", color = if (on) pal.accent else pal.text2); if (on) Dot(modifier = Modifier.padding(start = 9.dp))
                }
                Line(0.dp)
            }
        }
        if (m.toc.isEmpty()) item { Empty(Lu.List, "No contents", "This book does not include a table of contents.") }
        if (m.landmarks.isNotEmpty()) { item { GroupLabel("Landmarks") }; items(m.landmarks) { (n, h) -> CardRow(n, onClick = { m.go(h); close() }) } }
        item {
            GroupLabel("Go to page or location")
            Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f).height(52.dp).border(1.dp, pal.line, Pill).padding(horizontal = 18.dp), Alignment.CenterStart) { Input(page, { page = it }, "Page or location", Modifier.fillMaxWidth(), action = ImeAction.Go, onAction = { if (page.isNotBlank()) { m.goPage(page); close() } }) }; Spacer(Modifier.width(10.dp)); SheetAction("Go", page.isNotBlank()) { m.goPage(page); close() } }
            Footnote(if (m.printed) "Enter a page label supplied by the book." else "This book has no printed page numbers. Pages are counted for your text size.")
        }
    }
}

@Composable
private fun SearchTab(m: EbookModel, close: () -> Unit) {
    var q by remember { mutableStateOf(m.query) }
    var open by remember { mutableStateOf(false) }
    val options = listOf(Prefs.searchCase, Prefs.searchWords, Prefs.searchAccents).map { it.now() }
    LaunchedEffect(q, options) { if (q == m.query && m.found.isNotEmpty() && options == lastOptions) return@LaunchedEffect; lastOptions = options; delay(380); m.search(q) }
    Column(Modifier.padding(horizontal = 16.dp)) {
        SearchBox(q, { q = it }, "Search in book", Modifier.padding(top = 14.dp, bottom = 8.dp), outlined = true, autoFocus = q.isEmpty()) {
            Box { IconBtn(Lu.CaseSensitive, "Match options", tint = if (options.any { it }) pal.accent else pal.text2) { open = true }; Menu(open, listOf(block(Item("Match case", toggle = options[0]) { Prefs.searchCase.toggle() }, Item("Whole words", toggle = options[1]) { Prefs.searchWords.toggle() }, Item("Match accents", toggle = options[2]) { Prefs.searchAccents.toggle() }))) { open = false } }
        }
        if (q.trim().length < 2) { Empty(Lu.Search, "Search this book", "Enter at least two characters. Search starts as you type."); return }
        Row(Modifier.fillMaxWidth().heightIn(min = 46.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) { Text(count(m.found.size, "match", "matches") + if (m.searching != null) " so far" else "", color = pal.text2); if (m.searching != null) TextBtn("Stop") { m.stopSearch() } }
        m.searching?.let { Bar(it, Modifier.padding(bottom = 8.dp), height = 2.dp) }
        if (m.found.isEmpty() && m.searching == null) Empty(Lu.Search, "No matches", "Try another spelling, or fewer words.")
        LazyColumn(contentPadding = PaddingValues(bottom = 30.dp)) { itemsIndexed(m.found) { i, r -> Column(Modifier.fillMaxWidth().clickable { m.step(i); m.controls = false; close() }.padding(vertical = 12.dp)) { Text(buildAnnotatedString { append(r.pre); withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = pal.accent)) { append(r.hit) }; append(r.post) }, maxLines = 3, overflow = TextOverflow.Ellipsis); if (r.chapter.isNotBlank()) Text(r.chapter, Modifier.padding(top = 4.dp), style = T.small, color = pal.text2) }; Line(0.dp) } }
    }
}
private var lastOptions: List<Boolean> = emptyList()

@Composable
private fun MarksTab(m: EbookModel, close: () -> Unit) {
    var q by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf(false) }
    var colour by remember { mutableStateOf<String?>(null) }
    var picked by remember { mutableStateOf<Set<Int>?>(null) }
    val all = m.marks
    val shown = all.filter { (q.isBlank() || it.text.contains(q, true) || it.note?.contains(q, true) == true) && (!notes || it.note != null) && (colour == null || it.color.equals(colour, true)) }.sortedBy { it.at }
    Column(Modifier.padding(horizontal = 16.dp)) {
        Row(Modifier.padding(top = 14.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            SearchBox(q, { q = it }, "Search notebook", Modifier.weight(1f), outlined = true)
            MenuBtn(Lu.ListFilter, "Filter", listOf(block(Item("Only with a note", toggle = notes) { notes = !notes }), Block(listOf(Item("Any colour", checked = colour == null) { colour = null }) + HIGHLIGHTS.map { (n, h) -> Item(n.replaceFirstChar(Char::uppercase), color = Color(android.graphics.Color.parseColor(h)), checked = colour.equals(h, true)) { colour = h } })), tint = if (notes || colour != null) pal.accent else if (all.isEmpty()) pal.text2.copy(alpha = .5f) else pal.text)
            TextBtn(if (picked == null) "Select" else "Done", enabled = all.isNotEmpty()) { picked = if (picked == null) emptySet() else null }
        }
        if (all.isEmpty()) { Empty(Lu.Highlighter, "No highlights or notes", "Select text in the book to highlight it or add a note."); return }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { items(shown, { it.id }) { h -> MarkCard(h, picked?.contains(h.id), if (picked == null) ({ m.unmark(h) }) else null) { if (picked != null) picked = picked!!.let { p -> if (h.id in p) p - h.id else p + h.id } else { h.cfi?.let { m.go(it) }; close() } } } }
        picked?.takeIf { it.isNotEmpty() }?.let { ids -> Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { TextBtn("Delete ${ids.size}", icon = Lu.Trash2, color = pal.danger) { all.filter { it.id in ids }.forEach { m.unmark(it) }; picked = null }; var pick by remember { mutableStateOf(false) }; Box { TextBtn("Colour", icon = Lu.Palette) { pick = true }; Menu(pick, listOf(Block(HIGHLIGHTS.map { (n, h) -> Item(n.replaceFirstChar(Char::uppercase), color = Color(android.graphics.Color.parseColor(h))) { all.filter { it.id in ids }.forEach { m.recolour(it, color = h) }; picked = null } }))) { pick = false } } } }
    }
}

@Composable
fun MarkCard(h: Highlight, picked: Boolean?, onDelete: (() -> Unit)?, onClick: () -> Unit) = Card(Modifier.clickable(onClick = onClick)) {
    Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min)) {
        Box(Modifier.width(5.dp).fillMaxHeight().background(runCatching { Color(android.graphics.Color.parseColor(h.color)) }.getOrDefault(pal.accent)))
        Column(Modifier.weight(1f).padding(14.dp)) { Text(h.text, style = T.body.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Serif), maxLines = 8, overflow = TextOverflow.Ellipsis); h.note?.let { Text(it, Modifier.padding(top = 8.dp), color = pal.text2) }; Text(listOfNotNull(h.chapter, localDay(h.at)?.monthDayYear()).joinToString(" · "), Modifier.padding(top = 8.dp), style = T.small, color = pal.text2) }
        if (picked != null) Box(Modifier.padding(14.dp).size(24.dp).background(if (picked) pal.accent else Color.Transparent, Pill).border(1.5.dp, if (picked) pal.accent else pal.text2, Pill), Alignment.Center) { if (picked) Ic(Lu.Check, "Selected", pal.onAccent, 15.dp) } else if (onDelete != null) IconBtn(Lu.Trash2, "Delete", tint = pal.text2, size = 18.dp, onClick = onDelete)
    }
}

@Composable
private fun BookmarksTab(m: EbookModel, close: () -> Unit) = LazyColumn(contentPadding = PaddingValues(16.dp)) {
    item { OutlineBtn(if (m.bookmarkHere == null) "Bookmark this page" else "Remove the bookmark of this page", Modifier.fillMaxWidth(), if (m.bookmarkHere == null) Lu.BookmarkPlus else Lu.BookmarkMinus) { m.toggleBookmark() }; Gap() }
    if (m.bookmarks.isEmpty()) item { Empty(Lu.Bookmark, "No bookmarks", "Bookmark a page to come back to it here.") }
    items(m.bookmarks, { it.id }) { b -> var edit by remember { mutableStateOf(false) }
        CardRow(b.title, listOfNotNull(b.note, localDay(b.at)?.monthDayYear()).joinToString(" · "), Lu.Bookmark, onClick = { b.cfi?.let { m.go(it) }; close() }) { RoundMenuBtn("Bookmark actions", listOf(block(Item("Rename", Lu.Pencil) { edit = true }), block(Item("Delete", Lu.Trash2, danger = true) { m.removeBookmark(b) }))) }; Line()
        if (edit) AskText("Rename bookmark", b.title, "Name", onClose = { edit = false }) { Marks.editBookmark(m.book.id, b.id, it, null) }
    }
}

/** Shown after the last page. */
@Composable
fun EndPage(m: EbookModel, onBack: () -> Unit, onClose: () -> Unit) {
    val nav = LocalNav.current
    var status by remember { mutableStateOf(m.book.status) }
    var rating by remember { mutableStateOf(m.book.rating) }
    var next by remember { mutableStateOf<app.perigee.data.Book?>(null) }
    LaunchedEffect(Unit) { m.book.seriesId?.let { s -> runCatching { Api.obj("/series/$s/books/${m.book.id}/next", "formatGroup" to "epub")["next"] as? J }.getOrNull()?.s("bookId")?.toIntOrNull()?.let { id -> next = runCatching { app.perigee.data.Book.of(Books.detail(id)) }.getOrNull() } } }
    Back { onBack() }
    Box(Modifier.background(pal.middle)) { Backdrop(); LazyColumn(Modifier.fillMaxWidth().fillMaxHeight(), contentPadding = PaddingValues(26.dp, 70.dp), horizontalAlignment = Alignment.CenterHorizontally) { item {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Cover(m.book, Modifier.width(150.dp), badges = false); Text("The end", Modifier.padding(top = 22.dp), style = T.section); Text(m.book.title, Modifier.padding(top = 5.dp), style = T.bookTitle, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Gap(20.dp)
            if (status == Status.Read) Row(verticalAlignment = Alignment.CenterVertically) { Ic(Lu.CircleCheck, null, pal.good); Text("  Marked as read", color = pal.good, fontWeight = FontWeight.SemiBold) } else PrimaryBtn("Mark as read", Modifier.fillMaxWidth(), Lu.Check) { Books.setStatus(m.book.id, Status.Read); status = Status.Read }
            Gap(24.dp); Stars(rating, 36.dp, gap = 6.dp) { rating = it; Books.rate(m.book.id, it) }; Gap(26.dp)
            next?.let { n -> Card(Modifier.clickable { onClose(); nav.read(n) }, PaddingValues(14.dp)) { Row(verticalAlignment = Alignment.CenterVertically) { Thumb(n, 48.dp); Column(Modifier.weight(1f).padding(horizontal = 14.dp)) { Text("NEXT IN ${n.series?.uppercase()}", style = T.group, color = pal.accent, maxLines = 1); Text(n.title, style = T.rowBold) }; Ic(Lu.ChevronRight, null, pal.text2) } }; Gap() }
            TextBtn("Back to the last page", onClick = onBack); TextBtn("Close the book", color = pal.text2, onClick = onClose)
        }
    } } }
}

// Listening

/** The bar while a voice reads, and the options that open from it. */
@Composable
fun ListeningPanel(m: EbookModel) {
    var tab by remember { mutableStateOf<String?>(null) }
    var voices by remember { mutableStateOf(false) }
    FloatingPanel {
        val open = tab
        if (open == null) Box(Modifier.fillMaxWidth().height(22.dp).pointerInput(Unit) { detectVerticalDragGestures { p, d -> if (d < -6) { p.consume(); tab = "voice" } } }.clickable(onClickLabel = "Open") { tab = "voice" }.semantics { contentDescription = "Listening options" }, Alignment.TopCenter) { Box(Modifier.size(38.dp, 4.dp).background(pal.text2.copy(alpha = .55f), Pill)) }
        else {
            TabRow(listOf(PanelTab("voice", "Voice", Lu.AudioLines), PanelTab("speed", "Speed", Lu.Gauge), PanelTab("mark", "Highlight", Lu.Highlighter), PanelTab("chapter", "Chapter", Lu.BookOpen), PanelTab("timer", "Timer", Lu.Moon)), open) { tab = it }
            Column(Modifier.fillMaxWidth().height(minOf(214.dp, panelRoom())).verticalScroll(rememberScrollState()).padding(top = 10.dp), Arrangement.spacedBy(9.dp)) {
                when (open) {
                    "voice" -> VoiceTab(m) { voices = true }
                    "speed" -> SpeedTab(m)
                    "mark" -> MarkTab()
                    "chapter" -> { Text("NOW NARRATING", style = T.group, color = pal.text2); Text(Speech.title, style = T.rowBold); Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) { QuietBtn("Previous chapter", Modifier.weight(1f), Lu.SkipBack, enabled = Speech.chapter > 0) { Speech.previousChapter() }; QuietBtn("Next chapter", Modifier.weight(1f), Lu.SkipForward, enabled = Speech.chapter < m.sections - 1) { Speech.nextChapter() } }; Text("To start somewhere else, select text on the page and choose Listen from here.", style = T.small, color = pal.text2) }
                    else -> TimerTab()
                }
            }
        }
        var drag by remember { mutableStateOf<Float?>(null) }
        val n = Speech.count.coerceAtLeast(1); val at = drag?.let { (it * (n - 1)).toInt() } ?: Speech.sentence
        Row(verticalAlignment = Alignment.CenterVertically) { Text("${at + 1} of $n", Modifier.width(70.dp), style = T.small, color = pal.text2, maxLines = 1); Track(if (n > 1) at / (n - 1f) else 0f, { drag = it }, Modifier.weight(1f), { drag?.let { Speech.jump((it * (n - 1)).toInt()) }; drag = null }, label = "Sentence"); Text("${n - at - 1} left", Modifier.width(56.dp), style = T.small, color = pal.text2, textAlign = androidx.compose.ui.text.style.TextAlign.End, maxLines = 1) }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Box(Modifier.size(52.dp, 48.dp).clip(Pill).clickable(onClickLabel = "Speed") { tab = "speed" }, Alignment.Center) { Text(speed(Speech.speed), style = T.rowBold) }
            IconBtn(Lu.SkipBack, "Previous sentence") { Speech.previous() }
            Box(Modifier.size(58.dp).clip(Pill).background(pal.accent).clickable(onClickLabel = if (Speech.playing) "Pause" else "Play") { Speech.toggle() }, Alignment.Center) { if (Speech.loading) Blob(26.dp, pal.onAccent) else Ic(if (Speech.playing) Lu.Pause else Lu.Play, if (Speech.playing) "Pause" else "Play", pal.onAccent, 27.dp) }
            IconBtn(Lu.SkipForward, "Next sentence") { Speech.next() }
            if (open != null) RoundBtn(Lu.Check, "Close options", 44.dp, pal.quietOn, pal.onQuiet) { tab = null } else Box { IconBtn(Lu.Moon, "Timer", tint = if (Speech.stopAt != null || Speech.stopAtChapterEnd) pal.accent else pal.text) { tab = "timer" } }
        }
    }
    if (voices) VoiceSheet(m.voiceChoice, m.language, { voices = false }) { m.chooseVoice(it, false) }
}

@Composable
private fun VoiceTab(m: EbookModel, onAll: () -> Unit) {
    var phone by remember { mutableStateOf<List<VoiceInfo>>(emptyList()) }
    var keep by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { phone = Voices.phone().filter { it.locale.take(2).equals(m.language.take(2), true) } }
    Text(if (Speech.narrated) "The narration that comes with this book." else "A voice reads the text of this book.", style = T.small, color = pal.text2)
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) { Text("VOICE", style = T.group, color = pal.text2); TextBtn("All voices", trailing = Lu.ChevronRight, onClick = onAll) }
    val now = m.voiceChoice
    val cards = listOfNotNull(now) + phone.filter { it.id != now?.id }.take(12)
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (m.overlay) item { VoiceCard("Narrator", "In this book", Speech.narrated) { m.useNarration = true; m.listen(Speech.chapter, Speech.sentence) } }
        items(cards, { it.id + it.provider }) { v -> VoiceCard(v.name, if (v.onPhone) "On this phone" else v.providerName, !Speech.narrated && v.id == now?.id) { m.chooseVoice(v, false); keep = "" } }
    }
    if (!Speech.narrated && now != null) Row(verticalAlignment = Alignment.CenterVertically) { Text("Keep for", Modifier.weight(.6f)); for ((id, n) in listOf("book" to "This book", "all" to "All books")) { Box(Modifier.weight(1f).padding(start = 8.dp)) { Chip(n, keep == id, round = true, modifier = Modifier.fillMaxWidth()) { keep = id; m.chooseVoice(now, id == "all"); Toasts.show(if (id == "all") "${now.name} reads every book" else "${now.name} reads this book") } } } }
}

@Composable
private fun VoiceCard(name: String, sub: String, on: Boolean, onClick: () -> Unit) = Column(Modifier.outlined(on).background(pal.quiet.copy(alpha = .5f), RoundedCornerShape(14.dp)).pick(on, name, onClick).padding(horizontal = 16.dp, vertical = 11.dp), horizontalAlignment = Alignment.CenterHorizontally) { Text(name, style = T.button.copy(fontWeight = FontWeight.SemiBold)); Text(sub, style = T.tiny, color = pal.text2) }

@Composable
private fun SpeedTab(m: EbookModel) {
    val v = Speech.speed
    Stepper(speed(v), "Speed for this book", canDown = v > .5f, canUp = v < 4f, onDown = { m.chooseSpeed(((v - .05f) * 20).let { Math.round(it) / 20f }) }, onUp = { m.chooseSpeed(((v + .05f) * 20).let { Math.round(it) / 20f }) })
    Presets(listOf(.75f, 1f, 1.25f, 1.5f, 1.75f, 2f).map { it to speed(it) }, v, 6, quiet = true) { m.chooseSpeed(it) }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Text("PAUSE BETWEEN PARAGRAPHS", style = T.group.copy(fontSize = 11.sp), color = pal.text2); Text("All books", style = T.small, color = pal.text2) }
    Presets(PAUSES, Prefs.paragraphPause.now(), 6, quiet = true) { Prefs.paragraphPause.value = it }
}
val PAUSES = listOf(0f to "Off", .25f to "0.25s", .5f to "0.5s", 1f to "1s", 1.5f to "1.5s", 2f to "2s")

val HL_STYLES = listOf(Triple("glide", "Glide", "Slides word to word"), Triple("highlighter", "Highlighter", "Strokes each line"), Triple("lamplight", "Lamplight", "Lights the sentence"), Triple("ink", "Ink Trail", "Inks spoken words"))
val HL_UNITS = listOf("word" to "Word", "sentence" to "Sentence", "paragraph" to "Paragraph")
fun unitText(u: String) = when (u) { "word" -> "Marks each word as it is spoken."; "sentence" -> "Marks the sentence that is being read."; else -> "Marks the paragraph that is being read." }

@Composable
private fun ColumnScope.MarkTab() {
    Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) { val now = Prefs.hlStyle.now(); HL_STYLES.forEach { (id, n, _) -> Column(Modifier.weight(1f).outlined(now == id).background(pal.quiet.copy(alpha = .5f), RoundedCornerShape(14.dp)).pick(now == id, n) { Prefs.hlStyle.value = id }.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) { HlArt(id); Text(n, Modifier.padding(top = 5.dp), style = T.tiny, maxLines = 1, softWrap = false) } } }
    MarkOptions()
}

/** Unit, colour, strength and margin icon. The settings page shows the same. */
@Composable
fun MarkOptions() {
    val unit = Prefs.hlUnit.now()
    Segmented(HL_UNITS.map { Seg(it.first, it.second) }, unit, quiet = true) { Prefs.hlUnit.value = it }
    Text(unitText(unit), style = T.small, color = pal.text2)
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) { Text("Colour"); val now = Prefs.hlColour.now(); Chip("Theme", now == "theme", round = true) { Prefs.hlColour.value = "theme" }; listOf("yellow", "green", "blue", "pink", "orange", "purple").forEach { n -> val c = Color(android.graphics.Color.parseColor(HIGHLIGHTS.first { it.first == n }.second)); Box(Modifier.size(34.dp).pick(now == n, n) { Prefs.hlColour.value = n }, Alignment.Center) { Box(Modifier.size(24.dp).background(c, Pill).then(if (now == n) Modifier.border(2.5.dp, pal.text, Pill) else Modifier)) } } }
    Text("Strength"); Segmented(listOf(Seg("subtle", "Subtle"), Seg("standard", "Standard"), Seg("strong", "Strong")), Prefs.hlStrength.now(), quiet = true) { Prefs.hlStrength.value = it }
    Text("Margin icon"); Segmented(listOf(Seg("animated", "Animated"), Seg("still", "Still"), Seg("hidden", "Hidden")), Prefs.hlMargin.now(), quiet = true) { Prefs.hlMargin.value = it }
    Text("Bars beside the line being read move with the voice.", style = T.small, color = pal.text2)
}

@Composable
fun HlArt(id: String) { val ink = pal.text2; val gold = pal.accent; Canvas(Modifier.fillMaxWidth().height(26.dp)) {
    fun l(y: Float, w: Float, c: Color = ink.copy(alpha = .55f), h: Float = .13f) = drawRoundRect(c, Offset(0f, size.height * y), Size(size.width * w, size.height * h), CornerRadius(9f))
    when (id) { "glide" -> { l(.1f, .8f); drawRoundRect(gold.copy(alpha = .3f), Offset(0f, size.height * .38f), Size(size.width, size.height * .26f), CornerRadius(9f)); l(.44f, .9f); drawRoundRect(gold, Offset(size.width * .4f, size.height * .36f), Size(size.width * .26f, size.height * .3f), CornerRadius(12f)); l(.8f, .55f) }
        "highlighter" -> { l(.06f, .9f, gold, .26f); l(.42f, .75f, gold, .26f); l(.82f, .55f) }; "lamplight" -> { l(.1f, .85f, ink.copy(alpha = .25f)); drawCircle(gold.copy(alpha = .35f), size.height * .42f, Offset(size.width * .5f, size.height * .5f)); l(.44f, .95f, Color.White); l(.8f, .5f, ink.copy(alpha = .25f)) }
        else -> { l(.1f, .85f, gold); l(.44f, .5f, gold); drawRoundRect(ink.copy(alpha = .55f), Offset(size.width * .54f, size.height * .44f), Size(size.width * .36f, size.height * .13f), CornerRadius(9f)); l(.8f, .55f) } }
} }

@Composable
private fun TimerTab() {
    Text("STOP PLAYING AFTER", style = T.group, color = pal.text2)
    Presets(listOf(15 to "15 minutes", 30 to "30 minutes", 45 to "45 minutes", 60 to "1 hour"), null, 2, quiet = true) { Speech.timer(it) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Chip("End of chapter", Speech.stopAtChapterEnd, round = true, modifier = Modifier.weight(1f)) { Speech.timerChapter() }; if (Speech.stopAt != null) Chip("${app.perigee.core.clock(Speech.timeLeft)} left", true, trailing = Lu.X, round = true, modifier = Modifier.weight(1f)) { Speech.timer(null) } }
    TextBtn("Stop listening", Modifier.fillMaxWidth(), color = pal.danger) { Speech.stop() }
}

/** Every voice, by language. The speaker button plays a sample. */
@Composable
fun VoiceSheet(now: VoiceInfo?, language: String, onClose: () -> Unit, onPick: (VoiceInfo) -> Unit) {
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    var all by remember { mutableStateOf<List<VoiceInfo>?>(null) }
    var provider by remember { mutableStateOf<String?>(null) }
    var lang by remember { mutableStateOf<String?>(null) }
    var choice by remember { mutableStateOf(now) }
    var sampling by remember { mutableStateOf<String?>(null) }
    val player = remember { android.media.MediaPlayer() }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { player.release() } }
    LaunchedEffect(Unit) { all = (runCatching { Voices.server() }.getOrDefault(emptyList()) + if (Prefs.systemVoices.value) Voices.phone() else emptyList()) }
    fun sample(v: VoiceInfo) = scope.launch {
        sampling = v.id
        try { Speech.pause(); val f = Voices.speak(sampleText(v.locale), v, java.io.File(context.cacheDir, "samples").apply { mkdirs() }).file; player.reset(); player.setDataSource(f.path); withContext(Dispatchers.IO) { player.prepare() }; player.start() } catch (e: Exception) { Toasts.show(e.say()) } finally { sampling = null }
    }
    Sheet(onClose, "Voice", tall = true, scroll = false) {
        val list = all
        if (list == null) { Loading("Looking for voices"); return@Sheet }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DropdownChip(provider ?: "All providers", listOf(null to "All providers") + list.map { it.providerName }.distinct().map { it to it }, provider, provider != null) { provider = it }
            DropdownChip(lang ?: "All languages", listOf(null to "All languages") + list.map { it.group }.distinct().sorted().map { it to it }, lang, lang != null) { lang = it }
        }
        val shown = list.filter { (provider == null || it.providerName == provider) && (lang == null || it.group == lang) }
        if (list.isEmpty()) Empty(Lu.AudioLines, "No voices", "Install a voice in the phone's text-to-speech settings, or ask an administrator to add a speech service to the server.")
        @Composable fun One(v: VoiceInfo) = CardRow(v.name, v.line, onClick = { choice = v; onPick(v) }) { if (v.id == choice?.id && v.provider == choice?.provider) Ic(Lu.Check, "In use", pal.accent, 20.dp); if (sampling == v.id) Box(Modifier.size(48.dp), Alignment.Center) { Blob(20.dp) } else IconBtn(Lu.Volume2, "Play a sample of ${v.name}", size = 20.dp) { sample(v) } }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 24.dp)) {
            choice?.let { c -> item { GroupLabel("In use"); Card { One(c) } } }
            shown.groupBy { it.group }.toList().sortedWith(compareBy({ !it.second.first().locale.take(2).equals(language.take(2), true) }, { it.first })).forEach { (g, vs) -> item(g) { GroupLabel(g); Card { vs.sortedBy { !it.onPhone }.forEachIndexed { i, v -> if (i > 0) Line(); One(v) } } } }
        }
    }
}

private fun sampleText(locale: String) = when (locale.take(2).lowercase()) { "de" -> "Es war einmal ein kleiner Leuchtturm am Meer."; "fr" -> "Il était une fois un petit phare au bord de la mer."; "es" -> "Había una vez un pequeño faro junto al mar."; "it" -> "C'era una volta un piccolo faro in riva al mare."; "nl" -> "Er was eens een kleine vuurtoren aan zee."; "pt" -> "Era uma vez um pequeno farol à beira-mar."; "pl" -> "Dawno temu nad morzem stała mała latarnia."; "ja" -> "昔々、海辺に小さな灯台がありました。"; "zh" -> "从前，海边有一座小灯塔。"; else -> "Once there was a small lighthouse by the sea, and somebody always kept the lamp." }
