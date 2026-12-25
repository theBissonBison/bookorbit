package app.perigee.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import app.perigee.ui.kit.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.perigee.core.Event
import app.perigee.core.J
import app.perigee.core.Prefs
import app.perigee.core.a
import app.perigee.core.b
import app.perigee.core.count
import app.perigee.core.i
import app.perigee.core.int
import app.perigee.core.jo
import app.perigee.core.obj
import app.perigee.core.s
import app.perigee.core.say
import app.perigee.core.sl
import app.perigee.core.str
import app.perigee.core.toJson
import app.perigee.data.AUDIO
import app.perigee.data.Book
import app.perigee.data.Books
import app.perigee.data.COMICS
import app.perigee.data.Filters
import app.perigee.data.Sort
import app.perigee.data.Status
import app.perigee.data.rule
import app.perigee.net.Api
import app.perigee.net.Session
import app.perigee.ui.*
import app.perigee.ui.kit.*
import app.perigee.ui.theme.T
import app.perigee.ui.theme.pal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

data class Hit(val book: Book, val field: String, val match: String?)
private data class Found(val books: List<Hit>, val bookTotal: Int, val authors: List<J>, val authorTotal: Int, val series: List<J>, val seriesTotal: Int)
private data class Browse(val counts: Map<String, Int>, val genres: List<J>)

/** A list of books made of rules, such as "Reading" or one genre. */
data class BrowseList(val id: String, val name: String, val icon: ImageVector, val rules: List<J>)
val BROWSE = listOf(
    BrowseList("reading", "Reading", Lu.BookOpen, listOf(rule("readStatus", "includesAny", listOf("reading", "rereading")))), BrowseList("finished", "Finished", Lu.CircleCheck, listOf(rule("readStatus", "includesAny", listOf("read")))),
    BrowseList("audio", "Audiobooks", Lu.Headphones, listOf(rule("format", "includesAny", AUDIO.toList()))), BrowseList("comics", "Comics", Lu.MessageCircle, listOf(rule("format", "includesAny", COMICS.toList()))),
)

private class SearchModel(val e: Entry) {
    var q by mutableStateOf(""); var tab by mutableStateOf("all"); var focused by mutableStateOf(false)
    var found by mutableStateOf<Found?>(null); var busy by mutableStateOf(false); var error by mutableStateOf<String?>(null)
    /** What the book sites know when the library has nothing. Null while it is not known. */
    var sources by mutableStateOf<List<J>?>(null); var asking by mutableStateOf(false)
    private var job: Job? = null
    val books = Shelf(e.scope, { "/books/query" }, { Sort("relevance", "desc").takeIf { q.isNotBlank() } })
    val browse = Loader(e.scope, { it is Event.Books || it is Event.Progress || it == Event.Resume }) { coroutineScope {
        val n = BROWSE.map { b -> b.id to async { Books.total(b.rules) } }
        val g = async { Api.obj("/genres", "size" to 14, "page" to 0, "sort" to "bookCount", "order" to "desc").a("items") }
        Browse(n.associate { (id, t) -> id to t.await() }, g.await())
    } }

    fun search(text: String) {
        q = text; job?.cancel()
        val t = text.trim()
        if (t.isEmpty()) { found = null; busy = false; error = null; sources = null; tab = "all"; return }
        job = e.scope.launch {
            busy = true; delay(230)
            try {
                val j = Api.obj("/search", "q" to t)
                found = Found(j.obj("books").a("items").map { Hit(Book.of(it.obj("item")), it.str("matchedField"), it.s("matchedText")) }, j.obj("books").int("total"), j.obj("authors").a("items").map { it.obj("item") }, j.obj("authors").int("total"), j.obj("series").a("items").map { it.obj("item") }, j.obj("series").int("total"))
                error = null; books.q = t; books.reload(); sources = null
                if (found!!.let { it.bookTotal + it.authorTotal + it.seriesTotal } == 0 && canRequest()) { delay(700); ask(t) }
            } catch (x: CancellationException) { throw x } catch (x: Exception) { error = x.say() } finally { busy = false }
        }
    }
    private suspend fun ask(t: String) { asking = true; val out = ArrayList<J>(); try { Api.events("GET", "/metadata-fetch/stream", null, "title" to t).collect { ev -> if (ev.name != "provider-status") Api.parse(ev.data).takeIf { it.s("provider") != null }?.let { out += it } } } catch (x: CancellationException) { throw x } catch (_: Exception) { } finally { asking = false }; sources = out.distinctBy { it.str("title").lowercase() + it.sl("authors").firstOrNull() }.take(4) }
    fun remember() { val t = q.trim(); if (t.length > 1) Prefs.recentSearches.value = JsonArray((listOf(t) + recent().filter { !it.equals(t, true) }).take(12).map { it.toJson() }) }
}
private fun recent() = Prefs.recentSearches.value.mapNotNull { (it as? JsonPrimitive)?.content }
fun canRequest() = Session.can("book_request_access") && showRequests()
fun showRequests() = Session.settings["showBookRequests"].let { it == null || (it as? JsonPrimitive)?.content != "false" }

/** The letters that match, in the accent colour. */
@Composable
fun marked(text: String, q: String): AnnotatedString { val c = pal.accent; return buildAnnotatedString { var at = 0; val words = q.trim().split(' ').filter { it.isNotBlank() }; while (at < text.length) { val hit = words.mapNotNull { w -> text.indexOf(w, at, true).takeIf { it >= 0 }?.let { it to w.length } }.minByOrNull { it.first }; if (hit == null) { append(text.substring(at)); break }; append(text.substring(at, hit.first)); withStyle(SpanStyle(color = c)) { append(text.substring(hit.first, hit.first + hit.second)) }; at = hit.first + hit.second } } }

fun searchScreen(): Screen = Screen("search") { e -> SearchPage(e.hold { SearchModel(e) }) }

@Composable
private fun SearchPage(m: SearchModel) {
    val nav = LocalNav.current; val list = rememberLazyListState()
    LaunchedEffect(nav.again[Tab.Search]) { if ((nav.again[Tab.Search] ?: 0) > 0) list.animateScrollToItem(0) }
    Page("Search", state = list, onRefresh = if (m.q.isBlank()) ({ m.browse.refresh(pull = true) }) else null, refreshing = m.browse.pulled, actions = { IconBtn(Lu.ScanBarcode, "Scan a book") { nav.open(scannerScreen()) } }, header = {
        Column(Modifier.padding(horizontal = 16.dp)) {
            SearchBox(m.q, { m.search(it) }, "Books, authors and series", onSearch = { m.remember() }, onFocus = { m.focused = it })
            m.found?.takeIf { m.q.isNotBlank() }?.let { f -> Gap(10.dp); Segmented(listOf(Seg("all", "All", count = f.bookTotal + f.authorTotal + f.seriesTotal), Seg("books", "Books", count = f.bookTotal), Seg("authors", "Authors", count = f.authorTotal), Seg("series", "Series", count = f.seriesTotal)), m.tab) { m.tab = it } }
        }
    }) {
        val f = m.found
        when {
            m.q.isBlank() && m.focused && recent().isNotEmpty() -> { item { Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) { GroupLabel("Recent"); TextBtn("Clear") { Prefs.recentSearches.reset(); m.focused = false } } }; items(recent()) { r -> CardRow(r, icon = Lu.History, onClick = { m.search(r); m.remember() }) }; browse(m, nav) }
            m.q.isBlank() -> browse(m, nav)
            m.error != null && f == null -> item { Failed(m.error!!) { m.search(m.q) } }
            f == null -> item { Loading() }
            m.tab == "books" -> bookResults(m.books, nav, m.q)
            m.tab == "authors" || m.tab == "series" -> people(m, f, nav)
            f.bookTotal + f.authorTotal + f.seriesTotal == 0 -> item { Empty(Lu.Search, "No results", "Nothing matched “${m.q.trim()}”."); if (canRequest()) RequestIt(m, nav) }
            else -> all(m, f, nav)
        }
    }
}

private fun LazyListScope.browse(m: SearchModel, nav: Nav) {
    item {
        SectionTitle("Browse")
        BROWSE.chunked(2).forEach { row -> Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), Arrangement.spacedBy(10.dp)) { row.forEach { b -> Card(Modifier.weight(1f).clickable(onClickLabel = b.name) { nav.open(resultScreen(b.name, b.rules)) }, PaddingValues(16.dp)) { Ic(b.icon, null, pal.accent, 24.dp); Text(b.name, Modifier.padding(top = 14.dp), style = T.rowBold); Text(m.browse.data?.counts?.get(b.id)?.let { count(it, "result") } ?: " ", style = T.small, color = pal.text2) } } } }
        SectionTitle("Genres")
        if (m.browse.error != null && m.browse.data == null) Failed(m.browse.error!!.say()) { m.browse.refresh() }
        Chips(Modifier.fillMaxWidth()) { m.browse.data?.genres?.forEach { g -> Chip("${g.str("name")} · ${g.int("bookCount")}", round = true) { nav.open(resultScreen(g.str("name"), listOf(rule("genre", "includesAny", listOf(g.str("name")))))) } }; Chip("All genres and tags", trailing = Lu.ChevronRight, round = true) { nav.open(genresScreen()) } }
        Footnote("Search titles, authors, series and narrators across every library on this server.")
    }
}

private fun LazyListScope.all(m: SearchModel, f: Found, nav: Nav) {
    f.books.firstOrNull()?.let { h -> item { TopResult(h, m, nav) } }
    if (f.books.isNotEmpty()) { item { SectionTitle("Books") { CountLink(count(f.bookTotal, "result")) { m.tab = "books" } } }; items(f.books, { "b${it.book.id}" }) { h -> HitRow(h, m, nav); Gap(10.dp) } }
    if (f.authors.isNotEmpty()) { item { SectionTitle("Authors") { CountLink(count(f.authorTotal, "result")) { m.tab = "authors" } } }; items(f.authors.take(4), { "a${it.int("id")}" }) { a -> AuthorLine(a, m, nav) } }
    if (f.series.isNotEmpty()) { item { SectionTitle("Series") { CountLink(count(f.seriesTotal, "result")) { m.tab = "series" } } }; items(f.series.take(4), { "s${it.int("id")}" }) { s -> SeriesLine(s, m, nav) } }
    if (canRequest()) item { Gap(16.dp); Card(Modifier.clickable { m.remember(); nav.open(requestsScreen(m.q.trim(), null)) }) { CardRow("Not here? Request a book", "Ask for “${m.q.trim()}” in Book requests", Lu.Inbox) { Ic(Lu.ChevronRight, null, pal.text2, 19.dp) } } }
}

@Composable
private fun TopResult(h: Hit, m: SearchModel, nav: Nav) {
    val b = h.book; var menu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().background(lerpColor(pal.card, pal.accent, .13f), CardShape).padding(16.dp)) {
        Text("TOP RESULT · BOOK", style = T.group.copy(letterSpacing = T.group.letterSpacing), color = pal.accent)
        Row(Modifier.fillMaxWidth().clickable { m.remember(); nav.open(bookScreen(b.id, b)) }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) { Thumb(b, 74.dp); Column(Modifier.padding(start = 16.dp)) { Text(marked(b.title, m.q), style = T.section, maxLines = 3, overflow = TextOverflow.Ellipsis); Text(b.author, Modifier.padding(top = 4.dp), color = pal.text2, maxLines = 1); Text(bookLine(b), Modifier.padding(top = 3.dp), style = T.small, color = pal.text2); why(h, m.q)?.let { Text(it, style = T.small, color = pal.text2) } } }
        if (b.primary != null) PrimaryBtn(readLabel(b), Modifier.fillMaxWidth(), if (b.primary?.kind == app.perigee.data.Kind.Audio) Lu.Headphones else Lu.BookOpen) { m.remember(); nav.read(b) }
        Row(verticalAlignment = Alignment.CenterVertically) { val want = b.status == Status.WantToRead; QuietBtn(if (want) "Wanted" else "Want to read", Modifier.padding(top = 9.dp).weight(1f), if (want) Lu.Check else Lu.Bookmark) { Books.setStatus(b.id, if (want) Status.Unread else Status.WantToRead); m.search(m.q) }; Box(Modifier.padding(top = 9.dp)) { TextBtn("Actions") { menu = true }; Menu(menu, bookMenu(nav, b), 240) { menu = false } } }
    }
}

@Composable
private fun why(h: Hit, q: String): AnnotatedString? = when (h.field) { "narrator" -> "Narrator"; "series" -> "Series"; else -> null }?.let { n -> h.match?.let { buildAnnotatedString { append("$n: "); append(marked(it, q)) } } }

@Composable
private fun HitRow(h: Hit, m: SearchModel, nav: Nav) { var menu by remember { mutableStateOf(false) }; Box { BookRowCard(h.book, marked(h.book.title, m.q), note = why(h, m.q), onLong = { menu = true }) { m.remember(); nav.open(bookScreen(h.book.id, h.book)) }; Menu(menu, bookMenu(nav, h.book), 240) { menu = false } } }

@Composable
private fun AuthorLine(a: J, m: SearchModel, nav: Nav) = Row(Modifier.fillMaxWidth().clickable { m.remember(); nav.open(authorScreen(a.int("id"), a.str("name"))) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) { AuthorPicture(a.int("id"), a.str("name"), a.b("hasImage") || a.b("hasPhoto"), Modifier.size(50.dp)); Column(Modifier.weight(1f).padding(start = 14.dp)) { Text(marked(a.str("name"), m.q), style = T.rowBold); (a.i("bookCount"))?.let { Text(count(it, "book"), style = T.small, color = pal.text2) } }; Ic(Lu.ChevronRight, null, pal.text2, 19.dp) }

@Composable
private fun SeriesLine(s: J, m: SearchModel, nav: Nav) = Row(Modifier.fillMaxWidth().clickable { m.remember(); nav.open(seriesScreen(s.int("id"), s.str("name"))) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) { Box(Modifier.width(62.dp)) { CoverStack(s) }; Column(Modifier.weight(1f).padding(start = 14.dp)) { Text(marked(s.str("name"), m.q), style = T.rowBold); (s.i("bookCount"))?.let { Text(count(it, "book"), style = T.small, color = pal.text2) } }; Ic(Lu.ChevronRight, null, pal.text2, 19.dp) }

private fun LazyListScope.people(m: SearchModel, f: Found, nav: Nav) {
    val authors = m.tab == "authors"
    item { People(m, f, authors, nav) }
}
@Composable
private fun People(m: SearchModel, f: Found, authors: Boolean, nav: Nav) {
    var sort by remember(authors) { mutableStateOf("match") }
    var more by remember(m.q, authors) { mutableStateOf<List<J>?>(null) }
    LaunchedEffect(m.q, authors) { more = runCatching { Api.obj(if (authors) "/authors" else "/series", "q" to m.q.trim(), "page" to 0, "size" to 60).a("items") }.getOrNull() }
    val first = if (authors) f.authors else f.series
    val list = (first + more.orEmpty().filter { x -> first.none { it.int("id") == x.int("id") } }).let { l -> when (sort) { "name" -> l.sortedBy { it.str("name").lowercase() }; "books" -> l.sortedByDescending { it.int("bookCount") }; else -> l } }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) { CountText(count(if (authors) f.authorTotal else f.seriesTotal, "result")); MenuBtn(Lu.ArrowUpDown, "Sort", listOf(Block(listOf("match" to "Best match", "name" to "Name", "books" to "Most books").map { (id, n) -> Item(n, checked = sort == id) { sort = id } }))) }
    list.forEach { if (authors) AuthorLine(it, m, nav) else SeriesLine(it, m, nav) }
    if (list.isEmpty()) Empty(if (authors) Lu.UserRound else Lu.Layers, "No results", "Nothing matched “${m.q.trim()}”.")
}

@Composable
private fun RequestIt(m: SearchModel, nav: Nav) {
    SectionTitle("Request it")
    Card {
        val s = m.sources
        if (m.asking || s == null) Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) { Blob(20.dp); Text("Asking the book sites", Modifier.padding(start = 12.dp), color = pal.text2) }
        else if (s.isEmpty()) Text("No sources know “${m.q.trim()}”. Book requests can still take it by name.", Modifier.padding(16.dp), color = pal.text2)
        else s.take(3).forEach { r -> Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) { RemoteCover(r.s("coverUrl"), r.str("title"), r.sl("authors").firstOrNull(), Modifier.size(42.dp, 62.dp)); Column(Modifier.weight(1f).padding(horizontal = 12.dp)) { Text(r.str("title"), style = T.rowBold, maxLines = 2, overflow = TextOverflow.Ellipsis); Text(r.sl("authors").joinToString(", "), style = T.small, color = pal.text2, maxLines = 1) }; SheetAction("Request", true) { m.remember(); nav.open(requestsScreen(r.str("title"), r.sl("authors").firstOrNull())) } }; Line() }
        Line(0.dp); LinkRow("More in Book requests") { m.remember(); nav.open(requestsScreen(m.q.trim(), null)) }
    }
}

// Result list

/** Books found by rules, with chips for the most used filters. */
fun resultScreen(name: String, rules: List<J>): Screen = Screen("results:$name") { e ->
    val nav = LocalNav.current
    var sort by remember { mutableStateOf<Sort?>(null) }
    val m = e.hold { ResultModel(e, rules) }
    Page(name, { nav.back() }, onRefresh = { m.shelf.reload() }) { bookResults(m.shelf, nav, "", m) }
}
class ResultModel(e: Entry, rules: List<J>) { var sort by mutableStateOf(Sort("title", "asc")); val shelf: Shelf = Shelf(e.scope, { "/books/query" }, { sort }, base = rules) }

private fun LazyListScope.bookResults(shelf: Shelf, nav: Nav, q: String, m: ResultModel? = null) {
    item { ResultHead(shelf, m) }
    if (shelf.books.isEmpty()) item { if (shelf.error != null) Failed(shelf.error!!.say()) { shelf.reload() } else if (shelf.total < 0 || shelf.busy) Loading() else Empty(Lu.Search, "No results", if (shelf.filters.count > 0) "No books fit these filters." else null, action = if (shelf.filters.count > 0) "Clear filters" else null) { shelf.filters = Filters(); shelf.reload() } }
    items(shelf.books, { it.id }) { b -> var menu by remember { mutableStateOf(false) }; LaunchedEffect(b.id) { if (b === shelf.books.lastOrNull() || shelf.books.indexOf(b) > shelf.books.size - 12) shelf.more() }; Box(Modifier.padding(bottom = 10.dp)) { BookRowCard(b, if (q.isBlank()) null else marked(b.title, q), weak = q.isNotBlank() && q.trim().split(' ').none { w -> b.title.contains(w, true) || b.author.contains(w, true) || b.series?.contains(w, true) == true || b.narrators.any { it.contains(w, true) } }, onLong = { menu = true }) { nav.open(bookScreen(b.id, b)) }; Menu(menu, bookMenu(nav, b), 240) { menu = false } } }
    if (shelf.books.isNotEmpty()) item { if (shelf.busy && shelf.books.size < shelf.total) Loading() else if (shelf.books.size >= shelf.total) Text(if (shelf.total == 1) "The only result" else "All ${shelf.total} results shown", Modifier.padding(16.dp), style = T.small, color = pal.text2) }
}

@Composable
private fun ResultHead(shelf: Shelf, m: ResultModel?) = Column {
    var filter by remember { mutableStateOf(false) }; var pick by remember { mutableStateOf<String?>(null) }
    val f = shelf.filters
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) { CountText(if (shelf.total >= 0) count(shelf.total, "result") else ""); Box { IconBtn(Lu.ListFilter, "Filter", tint = if (f.count > 0) pal.accent else pal.text) { filter = true }; if (f.count > 0) Badge(f.count) } }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 12.dp), Arrangement.spacedBy(9.dp)) {
        if (m != null) DropdownChip(sortName(m.sort.field), SORTS, m.sort.field, true, Lu.ArrowUpDown, round = true) { m.sort = Sort(it, if (it in setOf("title", "author", "series")) "asc" else "desc"); shelf.reload() } else Chip("Relevance", true, round = true) { }
        Chip("Format", f.formats.isNotEmpty(), trailing = Lu.ChevronDown, round = true) { filter = true }; Chip("Status", f.statuses.isNotEmpty(), trailing = Lu.ChevronDown, round = true) { filter = true }
        Chip("Audio", f.audio, Lu.Headphones, round = true) { shelf.filters = f.copy(audio = !f.audio); shelf.reload() }
    }
    if (filter) FilterSheet(f, { filter = false }) { shelf.filters = it; shelf.reload() }
}
