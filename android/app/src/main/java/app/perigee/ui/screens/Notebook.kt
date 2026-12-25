package app.perigee.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import app.perigee.ui.kit.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.perigee.core.*
import app.perigee.data.Book
import app.perigee.data.Books
import app.perigee.data.HIGHLIGHTS
import app.perigee.data.Marks
import app.perigee.net.Access
import app.perigee.net.Api
import app.perigee.net.Session
import app.perigee.ui.*
import app.perigee.ui.kit.*
import app.perigee.ui.theme.T
import app.perigee.ui.theme.pal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.time.LocalDate

private val NOTE_KINDS = listOf("highlight" to "Highlights", "journal" to "Journal", "bookmark" to "Bookmarks", "review" to "Reviews")
private val ORIGINS = listOf("web" to "Web and apps", "koreader" to "KOReader", "kobo" to "Kobo", "import" to "Import")

/** The user's own names for highlight colours, kept with the account. */
object ColourNames {
    var names by mutableStateOf<Map<String, String>>(emptyMap()); private set
    suspend fun load() { runCatching { names = Api.obj("/user-preferences/annotation-colors").obj("settings").obj("names").mapValues { (it.value as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty() } } }
    fun of(hex: String): String = names.entries.firstOrNull { it.key.equals(hex, true) }?.value?.ifBlank { null } ?: HIGHLIGHTS.firstOrNull { it.second.equals(hex, true) }?.first?.replaceFirstChar(Char::uppercase) ?: "Other"
    suspend fun set(hex: String, name: String) { val next = names.filterKeys { !it.equals(hex, true) } + if (name.isBlank()) emptyMap() else mapOf(hex to name.trim().take(40)); Api.put("/user-preferences/annotation-colors", jo("settings" to jo("names" to next))); names = next }
}

private class NotebookModel(val e: Entry, val book: Int?) {
    var kind by mutableStateOf<String?>(null); var q by mutableStateOf(""); var sort by mutableStateOf("newest"); var starred by mutableStateOf(false); var noted by mutableStateOf(false); var unsure by mutableStateOf(false); var colours by mutableStateOf<Set<String>>(emptySet()); var origins by mutableStateOf<Set<String>>(emptySet()); var only by mutableStateOf<Book?>(null)
    val items = mutableStateListOf<J>(); val books = mutableStateMapOf<Int, J>(); var overview by mutableStateOf(EMPTY); var next: String? = null; var loaded by mutableStateOf(false); var busy by mutableStateOf(false); var error by mutableStateOf<String?>(null); var picked by mutableStateOf<Set<String>?>(null)
    private var job: Job? = null
    val filters: Int get() = listOf(starred, noted, unsure, colours.isNotEmpty(), origins.isNotEmpty(), only != null).count { it }
    fun filter() = arrayOf<Pair<String, Any?>>("starred" to starred.takeIf { it }, "hasNote" to noted.takeIf { it }, "approximate" to unsure.takeIf { it }, "colors" to colours.joinToString(",").ifEmpty { null }, "origins" to origins.joinToString(",").ifEmpty { null }, "bookId" to (book ?: only?.id), "q" to q.trim().ifEmpty { null })
    init { reload(); e.scope.launch { ColourNames.load() }; e.scope.launch { Bus.events.collect { if (it is Event.Marks || it == Event.Resume) { delay(250); reload() } } } }
    private suspend fun page(cursor: String?): J = Api.obj("/notebook/entries", *filter(), "kinds" to kind, "sort" to sort, "cursor" to cursor, "limit" to 40)
    fun reload(wait: Long = 0) { job?.cancel(); job = e.scope.launch { delay(wait); busy = true; try { val r = page(null); overview = Api.obj("/notebook/overview", *filter()); r.obj("books").forEach { (k, v) -> (v as? J)?.let { books[k.toInt()] = it } }; items.clear(); items += r.a("items"); next = r.s("nextCursor"); error = null; loaded = true } catch (x: CancellationException) { throw x } catch (x: Exception) { error = x.say() } finally { busy = false } } }
    fun more() { val c = next ?: return; if (busy) return; job = e.scope.launch { busy = true; try { val r = page(c); r.obj("books").forEach { (k, v) -> (v as? J)?.let { books[k.toInt()] = it } }; items += r.a("items"); next = r.s("nextCursor") } catch (x: CancellationException) { throw x } catch (_: Exception) { } finally { busy = false } } }
    fun drop(x: J) { items.remove(x) }
}
private val J.key: String get() = "${str("kind")}:${str("id")}"
private fun label(b: J) = Book.light(b.int("id"), b.s("title"), listOfNotNull(b.s("author")), b.s("coverVersion"), b.b("hasCover"))
private fun J.words(): String = when (str("kind")) { "highlight" -> str("text"); "bookmark" -> str("title"); else -> str("body") }

fun notebookScreen(bookId: Int? = null, title: String? = null): Screen = Screen("notebook:$bookId") { e -> NotebookPage(e.hold { NotebookModel(e, bookId) }, title) }

/** Opens the book at an entry. */
suspend fun openEntry(nav: Nav, x: J) { try { val b = Book.of(Books.detail(x.int("bookId"))); val sec = x.d("positionSeconds"); if (sec != null) nav.listen(b, (sec * 1000).toLong()) else { val file = b.readable; if (file == null) nav.open(bookScreen(b.id, b)) else nav.read(b, file, x.s("cfi") ?: x.d("positionPercent")?.let { "%$it" }) } } catch (e: Exception) { Toasts.show(e.say()) } }

@Composable
private fun NotebookPage(m: NotebookModel, title: String?) {
    val nav = LocalNav.current; val scope = rememberCoroutineScope(); var filters by remember { mutableStateOf(false) }; var write by remember { mutableStateOf(false) }; var pick by remember { mutableStateOf(false) }; var target by remember { mutableStateOf<Pair<Int, String>?>(m.book?.let { it to title.orEmpty() }) }; var export by remember { mutableStateOf(false) }
    val p = m.picked; val chosen = m.items.filter { p?.contains(it.key) == true }; Session.access.nowState()
    Page(if (p == null) "Notebook" else "${p.size} selected", { if (p != null) m.picked = null else nav.back() }, title.takeIf { p == null }, close = p != null, onRefresh = { m.reload() }, actions = {
        if (p != null) SelectActions(m, chosen) else { if (m.book == null) IconBtn(Lu.BookA, "Vocabulary") { nav.open(vocabularyScreen()) }; IconBtn(Lu.SquarePen, "New journal entry") { if (target == null) pick = true else write = true }
            MenuBtn(Lu.EllipsisVertical, "More", listOf(block(Item("Select entries", Lu.CircleCheck, enabled = m.items.isNotEmpty()) { m.picked = emptySet() }, Item("Export", Lu.FileDown) { export = true }, Item("Trash", Lu.Trash2) { nav.open(trashScreen()) }), if (m.book == null) block(Item("Daily review", Lu.Sparkle) { nav.open(reviewScreen("review")) }, Item("Colour names", Lu.Palette) { nav.open(colourNamesScreen()) }) else block())) }
    }) {
        item {
            if (p == null && m.book == null) Row(Modifier.fillMaxWidth(), Arrangement.End) { TextBtn("Select entries", enabled = m.items.isNotEmpty()) { m.picked = emptySet() } }
            SearchBox(m.q, { m.q = it; m.reload(300) }, "Search entries" + if (m.book == null) " and books" else "")
            if (m.book == null) Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) { TextBtn("Shuffle highlights", icon = Lu.Shuffle, enabled = m.overview.int("highlights") > 0 || !m.loaded) { nav.open(reviewScreen("shuffle")) }; TextBtn("On this day", icon = Lu.CalendarDays) { nav.open(reviewScreen("day")) } } else Gap()
            val o = m.overview; val n = mapOf(null to o.int("total"), "highlight" to o.int("highlights"), "journal" to o.int("journal"), "bookmark" to o.int("bookmarks"), "review" to o.int("reviews"))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) { (listOf(null to "All") + NOTE_KINDS).forEach { (id, t) -> Chip("$t ${n[id]}", m.kind == id, round = true) { m.kind = id; m.reload() } } }
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) { TextBtn("Filters" + if (m.filters > 0) " (${m.filters})" else "", icon = Lu.ListFilter) { filters = true }; DropdownChip(mapOf("newest" to "Newest first", "oldest" to "Oldest first", "edited" to "Recently edited").getValue(m.sort), listOf("newest" to "Newest first", "oldest" to "Oldest first", "edited" to "Recently edited"), m.sort) { m.sort = it; m.reload() } }
            if (m.book == null && m.loaded) Text("Counts cover the library under these filters.", Modifier.fillMaxWidth().padding(4.dp, 0.dp, 4.dp, 10.dp), style = T.small, color = pal.text2)
            if (!m.loaded) { if (m.error != null) { if (Session.access.value != Access.Full) Empty(Lu.KeyRound, "The Notebook needs a full access key", "Highlights inside a book still work. See Account under More.") else Failed(m.error!!) { m.reload() } } else Loading() }
            else if (m.items.isEmpty()) { if (m.q.isNotBlank() || m.filters > 0 || m.kind != null) Empty(Lu.Search, "Nothing found", "No entries fit these filters.") else Empty(Lu.NotebookPen, "No entries yet", "Highlights, journal entries, bookmarks and reviews from ${if (m.book == null) "every book" else "this book"} collect here.") }
        }
        items(m.items, { it.key }) { x -> LaunchedEffect(Unit) { if (m.items.indexOf(x) > m.items.size - 8) m.more() }; EntryCard(x, if (m.book == null) m.books[x.int("bookId")] else null, p?.contains(x.key), { m.drop(x) }) { if (p != null) m.picked = if (x.key in p) p - x.key else p + x.key else if (x.str("kind") == "review") nav.open(bookScreen(x.int("bookId"), null)) else scope.launch { openEntry(nav, x) } } }
        if (m.busy && m.items.isNotEmpty()) item { Loading() }
    }
    if (filters) FiltersSheet(m) { filters = false }
    if (pick) PickBook({ pick = false }) { b -> target = b.id to b.title; pick = false; write = true }
    if (write) target?.let { (id, t) -> NewEntry(id, t) { write = false; if (m.book == null) target = null; scope.launch { delay(900); m.reload() } } }
    if (export) ExportSheet(m) { export = false }
}

@Composable
private fun SelectActions(m: NotebookModel, l: List<J>) {
    val context = LocalContext.current; val scope = rememberCoroutineScope(); val marks = l.filter { it.str("kind") == "highlight" }; var colour by remember { mutableStateOf(false) }; var gone by remember { mutableStateOf(false) }
    fun bulk(action: String, color: String? = null) { scope.launch { try { Api.post("/annotations/bulk", joSet("ids" to marks.map { it.int("id") }, "action" to action, "color" to color)); m.picked = null; m.reload() } catch (e: Exception) { Toasts.show(e.say()) } } }
    IconBtn(Lu.Star, "Star", marks.isNotEmpty()) { bulk(if (marks.all { it.has("starredAt") }) "unstar" else "star") }
    Box { IconBtn(Lu.Palette, "Change colour", marks.isNotEmpty()) { colour = true }; Menu(colour, listOf(Block(HIGHLIGHTS.map { (_, h) -> Item(ColourNames.of(h), color = Color(android.graphics.Color.parseColor(h))) { bulk("restyle", h) } }))) { colour = false } }
    IconBtn(Lu.Copy, "Copy", l.isNotEmpty()) { copy(context, l.joinToString("\n\n") { it.words() }); m.picked = null }; IconBtn(Lu.Trash2, "Delete", l.isNotEmpty(), tint = pal.danger) { gone = true }
    if (gone) Confirm("Delete ${count(l.size, "entry", "entries")}?", "Highlights and journal entries go to the trash, where you can put them back.", "Delete", onClose = { gone = false }) { scope.launch { try { if (marks.isNotEmpty()) Api.post("/annotations/bulk", jo("ids" to marks.map { it.int("id") }, "action" to "trash")); l.filter { it !in marks }.forEach { remove(it) }; m.picked = null; m.reload() } catch (e: Exception) { Toasts.show(e.say()) } } }
}
private fun copy(c: Context, t: String) { (c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Notebook", t)); if (android.os.Build.VERSION.SDK_INT < 33) Toasts.show("Copied") }

private suspend fun remove(x: J) { val b = x.int("bookId"); when (x.str("kind")) { "highlight" -> Api.delete("/books/$b/annotations/${x.int("id")}"); "journal" -> Api.delete("/books/$b/journal/${x.str("clientId")}"); "bookmark" -> Api.delete(if (x.has("positionSeconds")) "/audiobooks/$b/bookmarks/${x.s("clientId") ?: x.str("id")}" else "/books/$b/bookmarks/${x.str("id")}"); else -> Api.patch("/books/$b/personal-note", jo("note" to null)) } }

@Composable
fun EntryCard(x: J, b: J?, picked: Boolean?, onGone: () -> Unit, onClick: () -> Unit) {
    val nav = LocalNav.current; val context = LocalContext.current; val scope = rememberCoroutineScope(); val kind = x.str("kind"); val hl = kind == "highlight"; var edit by remember { mutableStateOf(false) }; var colour by remember(x.s("color")) { mutableStateOf(x.s("color")) }; var note by remember(x.s("note")) { mutableStateOf(x.s("note")) }; var body by remember(x.s("body")) { mutableStateOf(x.s("body")) }; var star by remember(x.s("starredAt")) { mutableStateOf(x.has("starredAt")) }
    val bar = colour?.let { runCatching { Color(android.graphics.Color.parseColor(it)) }.getOrNull() } ?: pal.quietOn; val base = "/books/${x.int("bookId")}"
    fun send(change: J) = scope.launch { try { Api.patch("$base/annotations/${x.int("id")}", change) } catch (e: Exception) { Toasts.show(e.say()) } }
    Card(Modifier.padding(bottom = 11.dp).clickable(onClick = onClick)) { Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Box(Modifier.width(5.dp).fillMaxHeight().background(bar))
        Column(Modifier.weight(1f).padding(start = 14.dp, top = 13.dp, bottom = 13.dp)) {
            if (!hl) Row(verticalAlignment = Alignment.CenterVertically) { Ic(when (kind) { "journal" -> Lu.NotebookPen; "bookmark" -> Lu.Bookmark; else -> Lu.Star }, null, pal.accent, 14.dp); Text("  ${when (kind) { "journal" -> "JOURNAL"; "bookmark" -> "BOOKMARK"; else -> "REVIEW" }}", style = T.group.copy(fontSize = 10.5.sp), color = pal.text2) }
            x.s("quote")?.let { Text("“$it”", Modifier.padding(vertical = 5.dp), style = T.body.copy(fontFamily = FontFamily.Serif, fontStyle = FontStyle.Italic), color = pal.text2, maxLines = 8, overflow = TextOverflow.Ellipsis) }
            Text(if (hl) x.str("text") else body ?: x.str("title"), style = if (hl) T.body.copy(fontFamily = FontFamily.Serif, fontSize = 16.sp, lineHeight = 23.sp) else T.body, maxLines = 12, overflow = TextOverflow.Ellipsis); if (kind == "review") x.d("rating")?.let { Stars(it, 14.dp, modifier = Modifier.padding(top = 6.dp)) }
            note?.ifBlank { null }?.let { Text(it, Modifier.padding(top = 8.dp), color = pal.text2) }
            Text(listOfNotNull(b?.s("title"), x.s("chapterTitle"), x.d("positionPercent")?.let { percent(it) }, localDay(x.s("createdAt"))?.monthDayYear()).joinToString(" · "), Modifier.padding(top = 9.dp), style = T.small, color = pal.text2)
        }
        if (picked != null) Box(Modifier.padding(14.dp)) { Ic(if (picked) Lu.CircleCheck else Lu.Circle, if (picked) "Selected" else "Not selected", if (picked) pal.accent else pal.text2) }
        else Column { RoundMenuBtn("Entry actions", listOf(block(if (kind != "bookmark") Item(if (hl) (if (note == null) "Add note" else "Edit note") else "Edit", Lu.Pencil) { edit = true } else null, if (hl) Item("Change colour", Lu.Palette, sub = listOf(Block(HIGHLIGHTS.map { (_, h) -> Item(ColourNames.of(h), color = Color(android.graphics.Color.parseColor(h)), checked = h.equals(colour, true)) { colour = h; send(jo("color" to h)) } }))) else null, if (hl) Item(if (star) "Remove star" else "Star", Lu.Star) { star = !star; send(jo("starred" to star)) } else null),
            block(Item("Copy", Lu.Copy) { copy(context, x.words()) }, if (kind != "bookmark") Item("Share as picture", Lu.Image) { savePicture(context, card(x.words(), listOfNotNull(b?.s("title"), b?.s("author")).joinToString("\n"), bar), "quote-${x.int("id")}") } else null, Item("Book page", Lu.Info) { nav.open(bookScreen(x.int("bookId"), null)) }), block(Item("Delete", Lu.Trash2, danger = true) { scope.launch { try { remove(x); onGone(); Toasts.show("Deleted", if (hl) "Undo" else null) { AppScope.launch { runCatching { Api.post("/annotations/${x.int("id")}/restore") }; Bus.send(Event.Marks) } } } catch (e: Exception) { Toasts.show(e.say()) } } }))); if (star) Box(Modifier.padding(start = 13.dp)) { Ic(Lu.Star, "Starred", pal.star, 17.dp) } }
    } }
    if (edit) AskText(if (hl) "Note" else "Edit", if (hl) note.orEmpty() else body.orEmpty(), if (hl) "Add a note" else "What are you thinking?", onClose = { edit = false }, long = true) { t -> if (hl) { note = t.ifBlank { null }; send(jo("note" to note)) } else { body = t; scope.launch { try { if (kind == "journal") Api.patch("$base/journal/${x.str("clientId")}", jo("body" to t)) else Api.patch("$base/personal-note", jo("note" to t)) } catch (e: Exception) { Toasts.show(e.say()) } } } }
}

/** A quote as a picture. */
private fun card(text: String, from: String, bar: Color): Bitmap {
    val w = 1080; val pad = 96; val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF3EEE4.toInt(); typeface = android.graphics.Typeface.SERIF; textSize = if (text.length < 160) 62f else if (text.length < 420) 48f else 36f }; val f = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFB8B0A2.toInt(); textSize = 34f }
    val a = StaticLayout.Builder.obtain("“${text.take(1500)}”", 0, minOf(text.length, 1500) + 2, p, w - pad * 2).setLineSpacing(0f, 1.25f).build(); val b = StaticLayout.Builder.obtain(from, 0, from.length, f, w - pad * 2).setLineSpacing(0f, 1.2f).setAlignment(Layout.Alignment.ALIGN_NORMAL).build(); val h = maxOf(1080, a.height + b.height + pad * 2 + 90)
    return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { m -> Canvas(m).apply { drawColor(0xFF1A150D.toInt()); val top = (h - a.height - b.height - 70) / 2f; drawRect(44f, top, 54f, top + a.height, Paint().apply { color = bar.toArgb() }); save(); translate(pad.toFloat(), top); a.draw(this); translate(0f, a.height + 60f); b.draw(this); restore() } }
}

@Composable
private fun FiltersSheet(m: NotebookModel, onClose: () -> Unit) {
    val o = m.overview; var pick by remember { mutableStateOf(false) }; val known = o.a("colors").map { it.str("color") }.ifEmpty { HIGHLIGHTS.map { it.second } }
    Sheet(onClose, "Filters", left = { TextBtn("Clear", enabled = m.filters > 0) { m.starred = false; m.noted = false; m.unsure = false; m.colours = emptySet(); m.origins = emptySet(); m.only = null; m.reload() } }) {
        Card { ToggleRow("Starred", m.starred, "${o.int("starred")}", Lu.Star) { m.starred = it; m.reload() }; Line(); ToggleRow("With a note", m.noted, "${o.int("withNotes")}", Lu.NotebookPen) { m.noted = it; m.reload() }; Line(); ToggleRow("Uncertain position", m.unsure, "Highlights whose exact place could not be found", Lu.MapPin) { m.unsure = it; m.reload() } }
        GroupLabel("Colours"); Chips { known.distinctBy { it.uppercase() }.forEach { h -> val on = m.colours.any { it.equals(h, true) }; Row(Modifier.background(if (on) pal.quietOn else pal.quiet, Pill).clickable { m.colours = if (on) m.colours.filter { !it.equals(h, true) }.toSet() else m.colours + h; m.reload() }.padding(horizontal = 13.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) { Dot(runCatching { Color(android.graphics.Color.parseColor(h)) }.getOrDefault(pal.accent), 14.dp); Text("  ${ColourNames.of(h)}", style = T.small); if (on) Ic(Lu.Check, "On", pal.accent, 14.dp, Modifier.padding(start = 6.dp).size(14.dp)) } } }
        GroupLabel("Made in"); Chips { ORIGINS.forEach { (id, n) -> Chip(n, id in m.origins, round = true) { m.origins = m.origins.flip(id); m.reload() } } }
        if (m.book == null) { GroupLabel("Book"); Card { CardRow(m.only?.title ?: "Any book", icon = Lu.BookOpen, onClick = { pick = true }) { if (m.only != null) IconBtn(Lu.X, "Any book", size = 18.dp) { m.only = null; m.reload() } else Ic(Lu.ChevronRight, null, pal.text2, 18.dp) } } }
    }
    if (pick) PickBook({ pick = false }) { m.only = it; pick = false; m.reload() }
}

@Composable
fun PickBook(onClose: () -> Unit, onPick: (Book) -> Unit) = Sheet(onClose, "Choose a book", tall = true) {
    var q by remember { mutableStateOf("") }; var l by remember { mutableStateOf<List<Book>?>(null) }
    LaunchedEffect(q) { delay(if (q.isEmpty()) 0 else 250); l = runCatching { Books.page("/books/query", Books.body(0, app.perigee.data.Sort(if (q.isBlank()) "lastReadAt" else "relevance", "desc"), q = q, size = 40)).items }.getOrDefault(emptyList()) }
    SearchBox(q, { q = it }, "Search books", outlined = true); Gap(); if (l == null) Loading(); l.orEmpty().forEach { b -> Row(Modifier.fillMaxWidth().clickable { onPick(b) }.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) { Thumb(b, 42.dp); Column(Modifier.padding(start = 14.dp)) { Text(b.title, style = T.rowBold, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(b.author, style = T.small, color = pal.text2, maxLines = 1) } } }
}

private suspend fun chapterNames(book: Int): List<String> {
    val text = runCatching { flat(Api.obj("/epub/$book/info").let { it.a("toc").ifEmpty { it.obj("toc").a("children") } }) }.getOrDefault(emptyList())
    return text.ifEmpty { runCatching { Api.obj("/audiobooks/$book/manifest").a("chapters").map { it.str("title") } }.getOrDefault(emptyList()) }
}
private fun flat(l: List<J>): List<String> = l.flatMap { x -> listOf(x.s("label") ?: x.str("title")) + flat(x.a("children").ifEmpty { x.a("subitems") }) }

@Composable
fun NewEntry(book: Int, title: String, onClose: () -> Unit) {
    var text by remember { mutableStateOf("") }; var quote by remember { mutableStateOf<String?>(null) }; var about by remember { mutableStateOf<ChapterRow?>(null) }; var place by remember { mutableStateOf<Double?>(null) }; var chapters by remember { mutableStateOf<List<String>>(emptyList()) }; var menu by remember { mutableStateOf(false) }; var chapter by remember { mutableStateOf<String?>(null) }; var progress by remember { mutableStateOf<Double?>(null) }
    LaunchedEffect(Unit) { val d = runCatching { Books.detail(book) }.getOrNull(); progress = d?.d("readingProgress"); chapters = chapterNames(book) }
    Sheet(onClose, "New entry", title, left = { c -> TextBtn("Cancel", onClick = c) }, right = { c -> SheetAction("Save", text.isNotBlank()) { Marks.journal(book, text.trim().take(10_000), quote?.take(5000), chapter, place, null); Toasts.show("Saved to your notebook"); c() } }) {
        Row(verticalAlignment = Alignment.CenterVertically) { Box { Chip(chapter ?: if (place != null) "Where I am" else "The whole book", true, trailing = Lu.ChevronDown, round = true) { menu = true }; Menu(menu, listOf(block(Item("The whole book", checked = chapter == null && place == null) { chapter = null; place = null }, progress?.takeIf { it > 0 }?.let { p -> Item("Where I am", desc = percent(p), checked = place != null) { place = p; chapter = null } }), Block(chapters.filter { it.isNotBlank() }.map { c -> Item(c, checked = chapter == c) { chapter = c; place = null } }, "A chapter")), 280) { menu = false } }; if (chapter == null && place == null) Text("  Not tied to a place in the book", style = T.small, color = pal.text2) }
        Gap(); TextArea(text, { text = it.take(10_000) }, "What are you thinking?", lines = 7, autoFocus = true)
        if (quote == null) TextBtn("Add a passage", icon = Lu.Quote) { quote = "" } else { GroupLabel("Passage") { TextBtn("Remove") { quote = null } }; TextArea(quote!!, { quote = it.take(5000) }, "The words from the book", lines = 3) }
    }
}

@Composable
private fun ExportSheet(m: NotebookModel, onClose: () -> Unit) { val context = LocalContext.current; val scope = rememberCoroutineScope(); Sheet(onClose, "Export") { close -> Text("Highlights and notes that fit the filters.", Modifier.padding(6.dp), color = pal.text2); Card { listOf("md" to "Markdown", "csv" to "CSV, for a spreadsheet", "json" to "JSON").forEachIndexed { i, (f, n) -> if (i > 0) Line(); LinkRow(n) { scope.launch { try { val b = Api.bytes("/annotations/export", "format" to f, "bookId" to (m.book ?: m.only?.id), "search" to m.q.trim().ifEmpty { null }, "colors" to m.colours.joinToString(",").ifEmpty { null }, "hasNote" to m.noted.takeIf { it }); val out = File(File(context.cacheDir, "shared").apply { mkdirs() }, "highlights.$f"); out.writeBytes(b); share(context, out, mapOf("md" to "text/markdown", "csv" to "text/csv", "json" to "application/json").getValue(f), out.name); close() } catch (e: Exception) { Toasts.show(e.say()) } } } } } } }

fun trashScreen(): Screen = Screen("trash") { e ->
    val nav = LocalNav.current; val scope = rememberCoroutineScope(); val l = e.hold { Loader(e.scope, { it is Event.Marks || it == Event.Resume }) { Api.obj("/notebook/trash", "limit" to 100) } }; var gone by remember { mutableStateOf<List<J>?>(null) }
    fun act(what: suspend () -> Unit) { scope.launch { try { what() } catch (x: Exception) { Toasts.show(x.say()) }; l.refresh(); Bus.send(Event.Marks) } }
    suspend fun purge(x: J) { if (x.str("kind") == "journal") Api.delete("/books/${x.int("bookId")}/journal/${x.str("clientId")}/permanent") else Api.delete("/annotations/${x.int("id")}") }
    val list = l.data?.a("items").orEmpty()
    Page("Trash", { nav.back() }, actions = { if (list.isNotEmpty()) TextBtn("Empty", color = pal.danger) { gone = list } }) {
        if (l.data == null) item { if (l.error != null) Failed(l.error!!.say()) { l.refresh() } else Loading() } else if (list.isEmpty()) item { Empty(Lu.Trash2, "The trash is empty", "Deleted highlights and journal entries wait here until you remove them for good.") }
        items(list, { it.key }) { x -> Card(Modifier.padding(bottom = 11.dp), PaddingValues(15.dp)) { Text(x.words(), maxLines = 6, overflow = TextOverflow.Ellipsis); Text(listOfNotNull(l.data!!.obj("books").o(x.str("bookId"))?.s("title"), localDay(x.s("deletedAt"))?.let { "deleted ${it.relative().lowercase()}" }).joinToString(" · "), Modifier.padding(top = 7.dp), style = T.small, color = pal.text2); Row { TextBtn("Restore", icon = Lu.Undo2) { act { if (x.str("kind") == "journal") Api.post("/books/${x.int("bookId")}/journal/${x.str("clientId")}/restore") else Api.post("/annotations/${x.int("id")}/restore") } }; TextBtn("Delete for good", color = pal.danger) { gone = listOf(x) } } } }
    }
    gone?.let { g -> Confirm(if (g.size == 1) "Delete this for good?" else "Delete ${g.size} entries for good?", "This can't be undone.", "Delete", onClose = { gone = null }) { act { g.forEach { purge(it) } } } }
}

/** Highlights one at a time, full screen: today's ten, a shuffle, or entries from this date in earlier years. */
fun reviewScreen(kind: String): Screen = Screen("review:$kind", full = true) { e ->
    val nav = LocalNav.current; val scope = rememberCoroutineScope(); val context = LocalContext.current
    val l = e.hold { Loader(e.scope, { false }) { when (kind) { "day" -> Api.obj("/notebook/on-this-day", "date" to LocalDate.now(), "tz" to java.util.TimeZone.getDefault().id).let { d -> jo("books" to d.obj("books"), "items" to d.a("years").flatMap { y -> y.a("items").map { it.with("year" to y.int("year")) } }) }; "review" -> Api.obj("/notebook/review", "date" to LocalDate.now()); else -> Api.obj("/notebook/review", "seed" to (System.currentTimeMillis() % 1_000_000)) } } }
    val name = when (kind) { "day" -> "On this day"; "review" -> "Daily review"; else -> "Shuffle highlights" }; val list = l.data?.a("items").orEmpty()
    Back { nav.back() }
    Box(Modifier.fillMaxSize()) { Backdrop(); Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        TopBar(name, { nav.back() }, close = true) { if (kind == "shuffle") IconBtn(Lu.Shuffle, "Shuffle again") { nav.replace(reviewScreen("shuffle")) } }
        if (l.data == null) { if (l.error != null) Failed(l.error!!.say()) { l.refresh() } else Loading() } else if (list.isEmpty()) Empty(if (kind == "day") Lu.CalendarDays else Lu.Highlighter, if (kind == "day") "Nothing on this day" else "No highlights yet", if (kind == "day") "Entries you made on this date in earlier years show up here." else "Highlight something while reading and it comes back here.")
        else { val pager = rememberPagerState { list.size }; HorizontalPager(pager, Modifier.weight(1f)) { i -> val x = list[i]; val b = l.data!!.obj("books").o(x.str("bookId")); Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(28.dp), Arrangement.Center, Alignment.CenterHorizontally) { if (kind == "day") Text("${LocalDate.now().year - x.int("year")} ${if (LocalDate.now().year - x.int("year") == 1) "YEAR" else "YEARS"} AGO", Modifier.padding(bottom = 18.dp), style = T.group, color = pal.accent); Box(Modifier.width(54.dp).height(5.dp).background(runCatching { Color(android.graphics.Color.parseColor(x.str("color"))) }.getOrDefault(pal.accent), Pill)); Text(x.words(), Modifier.padding(vertical = 26.dp), style = T.bookTitle.copy(fontWeight = FontWeight.Normal, fontSize = if (x.words().length < 240) 25.sp else 19.sp, lineHeight = if (x.words().length < 240) 36.sp else 28.sp), textAlign = TextAlign.Center); x.s("note")?.let { Text(it, color = pal.text2, textAlign = TextAlign.Center) }; Text(listOfNotNull(b?.s("title"), x.s("chapterTitle")).joinToString(" · "), Modifier.padding(top = 16.dp), style = T.small, color = pal.text2, textAlign = TextAlign.Center) } }
            Row(Modifier.fillMaxWidth().padding(16.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) { val x = list[pager.currentPage]; TextBtn("Open", icon = Lu.BookOpen) { scope.launch { openEntry(nav, x) } }; Text("${pager.currentPage + 1} of ${list.size}", style = T.small, color = pal.text2); TextBtn("Share", icon = Lu.Image) { val b = l.data!!.obj("books").o(x.str("bookId")); savePicture(context, card(x.words(), listOfNotNull(b?.s("title"), b?.s("author")).joinToString("\n"), runCatching { Color(android.graphics.Color.parseColor(x.str("color"))) }.getOrDefault(Color(0xFFE6C275))), "quote") } } }
    } }
}

fun colourNamesScreen(): Screen = Screen("colour-names") { _ -> val nav = LocalNav.current; val scope = rememberCoroutineScope(); var edit by remember { mutableStateOf<String?>(null) }; LaunchedEffect(Unit) { ColourNames.load() }
    Page("Colour names", { nav.back() }) { item { Text("Give highlight colours a meaning of your own, such as Questions or Quotes. The names are kept with your account.", Modifier.padding(4.dp, 0.dp, 4.dp, 14.dp), color = pal.text2); Card { HIGHLIGHTS.forEachIndexed { i, (n, h) -> if (i > 0) Line(); CardRow(ColourNames.of(h), if (ColourNames.of(h).equals(n, true)) null else n.replaceFirstChar(Char::uppercase), onClick = { edit = h }) { Dot(Color(android.graphics.Color.parseColor(h)), 22.dp) } } } } }
    edit?.let { h -> AskText("Name this colour", if (HIGHLIGHTS.first { it.second == h }.first.equals(ColourNames.of(h), true)) "" else ColourNames.of(h), "Questions", onClose = { edit = null }) { t -> scope.launch { try { ColourNames.set(h, t) } catch (x: Exception) { Toasts.show(x.say()) } } } }
}
