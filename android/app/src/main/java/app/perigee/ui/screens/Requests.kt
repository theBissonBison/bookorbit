package app.perigee.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.perigee.core.*
import app.perigee.core.instant
import app.perigee.data.AUDIO
import app.perigee.data.Book
import app.perigee.data.Books
import app.perigee.data.Order
import app.perigee.data.Orders
import app.perigee.net.Api
import app.perigee.net.Session
import app.perigee.ui.*
import app.perigee.ui.kit.*
import app.perigee.ui.theme.T
import app.perigee.ui.theme.pal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray

val manager: Boolean get() = Session.can("manage_book_requests")
val selfServer: Boolean get() = Session.can("book_request_self_fulfill")
/** Managers and people who fetch for themselves use different routes for the same things. */
fun fulfilment(r: J): String = (if (manager) "/admin/book-requests/" else "/book-request-fulfilment/") + r.int("id")
fun mayFetch(r: J): Boolean = manager || selfServer && (r.i("fulfillerUserId") ?: r.int("userId")) == Session.userId

/** One work, with what every book site said about it. */
class Work(val head: J, val all: List<J>) { val title = head.str("title"); val authors = head.sl("authors"); val year = all.firstNotNullOfOrNull { it.i("publishedYear") ?: it.s("publishedDate")?.take(4)?.toIntOrNull() }; val cover = all.firstNotNullOfOrNull { it.s("coverUrl") }; val saved = all.all { it.o("cache") != null }; val key = title + authors.firstOrNull()
    val isbn13 = all.firstNotNullOfOrNull { it.s("isbn13") }; val isbn10 = all.firstNotNullOfOrNull { it.s("isbn10") } }

private fun fold(s: String?): String = java.text.Normalizer.normalize(s.orEmpty().lowercase().substringBefore(':').substringBefore('('), java.text.Normalizer.Form.NFKD).replace(Regex("\\p{M}"), "").replace(Regex("[^\\p{L}\\p{N}]+"), "")
internal fun works(l: List<J>): List<Work> { return l.groupBy { fold(it.s("title")) + "|" + fold(it.sl("authors").firstOrNull()?.split(' ')?.last()) }.values.map { g -> Work(g.maxBy { x -> listOf("coverUrl", "publishedYear", "isbn13", "description").count { x.has(it) } }, g) } }

class RequestsModel(val e: Entry, title: String?, author: String?, kind: String?, val forBook: Book?, first: String, val old: Boolean = false) {
    var part by mutableStateOf(first); var title by mutableStateOf(title.orEmpty()); var author by mutableStateOf(author.orEmpty()); var kind by mutableStateOf(kind ?: Prefs.requestKind.value)
    val found = mutableStateListOf<J>(); val failed = mutableStateListOf<String>(); var state by mutableStateOf("idle"); val known = mutableStateMapOf<String, J>(); private var job: Job? = null
    var view by mutableStateOf("active"); var picked by mutableStateOf<Set<Int>?>(null)
    private val on = { x: Event -> x == Event.Requests || x == Event.Resume }
    val mine = Loader(e.scope, on) { load("/book-requests") }
    val queue by lazy { Loader(e.scope, on) { load("/admin/book-requests") } }
    val counts = Loader(e.scope, on) { Api.obj("/book-requests/view-counts") }
    /** The requests with a chosen version, which have a page of their own. */
    val orders = if (canOrder()) Loader(e.scope, on) { Orders.mine() } else null
    val moving = Moving(e.scope)
    /** While it is not known yet which ones those are, the page of an order finds out, and gives way to the other page. */
    fun page(r: J): Screen { val id = r.int("id"); if (orders == null) return requestScreen(id, r); val l = orders.data; if (l == null) return if (orders.error == null) orderScreen(id) else requestScreen(id, r); return l.firstOrNull { it.id == id }?.let { orderScreen(id, it) } ?: requestScreen(id, r) }
    /** Newest numbers of running downloads, which arrive many times a minute. */
    val live = mutableStateMapOf<Int, J>()
    private suspend fun load(path: String): List<J> { val out = ArrayList<J>(); var page = 1; while (true) { val r = Api.obj(path, "page" to page, "limit" to 100, "view" to view.takeIf { it != "active" && it != "all" && path == "/book-requests" }, "includeDismissed" to if (view == "all") true else null); out += r.a("items"); if (out.size >= r.int("total") || r.a("items").isEmpty() || page++ >= 5) return out } }
    init { e.scope.launch { Bus.events.collect { if (it is Event.RequestProgress) { val d = it.data; val l = d.a("items").ifEmpty { listOf(d) }; l.forEach { x -> (x.i("requestId") ?: x.i("id"))?.let { id -> live[id] = x } } } } }; if (this.title.isNotBlank() && first == "find") search() }

    fun search(fresh: Boolean = false) {
        val t = title.trim(); if (t.isEmpty()) return; job?.cancel(); found.clear(); failed.clear(); known.clear(); state = "busy"
        val digits = t.uppercase().filter { it.isDigit() || it == 'X' }; val isbn = digits.takeIf { t.none { c -> c.isLetter() && c !in "xX" } && (isbn13(it) || isbn10(it)) }
        if (isbn == null) Prefs.recentRequests.value = JsonArray((listOf(jo("title" to t, "author" to author.trim(), "kind" to kind)) + Prefs.recentRequests.value.filterIsInstance<J>().filter { !it.str("title").equals(t, true) }).take(10))
        job = e.scope.launch {
            try {
                Api.events("GET", "/metadata-fetch/stream", null, "title" to if (isbn == null) t else null, "author" to author.trim().ifEmpty { null }, "isbn" to isbn, "cache" to if (fresh) "refresh" else null).collect { ev -> val j = Api.parse(ev.data); if (ev.name == "provider-status") { if (j.str("outcome") !in setOf("ok", "success", "empty", "done", "")) failed += providerName(j.str("provider")) } else if (j.s("provider") != null && j.s("title") != null) found += j }
                state = "done"; if (isbn != null) found.firstOrNull()?.let { title = it.str("title"); author = it.sl("authors").firstOrNull().orEmpty() }
                check()
            } catch (x: CancellationException) { throw x } catch (x: Exception) { state = x.say() }
        }
    }
    /** Which results are owned or asked for already. */
    private suspend fun check() { val l = works(found).take(50); if (l.isEmpty()) return; val k = if (kind == "both") "ebook" else kind; runCatching { val r = Api.post("/book-requests/availability", jo("items" to l.map { w -> joSet("title" to w.title, "author" to w.authors.firstOrNull(), "isbn13" to w.isbn13, "mediaKind" to k, "providerKey" to w.head.s("provider"), "providerId" to w.head.s("providerId")) })); val a = (r as? JsonArray)?.filterIsInstance<J>() ?: (r as J).a("items"); l.zip(a).forEach { (w, x) -> known[w.key] = x } } }
    fun reload() { mine.refresh(); if (manager) queue.refresh(); counts.refresh(); orders?.refresh() }
    /** The order that is being answered, and how. */
    var busy by mutableStateOf<Pair<Int, String>?>(null)
    fun reply(o: Order, yes: Boolean) {
        val all = orders ?: return; if (busy != null) return; busy = o.id to if (yes) "yes" else "no"
        e.scope.launch {
            try { answer(o, yes)?.let { n -> all.data = all.data?.map { if (it.id == n.id) n else it }; Toasts.show(if (yes) "Download started" else if (n.asks) "Here is the next one" else "Looking further") }; all.refresh() }
            catch (x: CancellationException) { throw x } catch (x: Exception) { Toasts.show(x.say()) } finally { busy = null }
        }
    }
}

/** With a title this looks for the book. A server that knows versions does that on a page of its own, unless [old] asks for the way by name. */
fun requestsScreen(title: String? = null, author: String? = null, kind: String? = null, forBook: Book? = null, part: String = "find", old: Boolean = false): Screen =
    if (!title.isNullOrBlank() && part == "find" && !old && canOrder()) editionsScreen(title, author, when (kind) { "audiobook" -> true; "ebook" -> false; else -> null })
    else Screen("requests") { e -> RequestsPage(e.hold { RequestsModel(e, title, author, kind, forBook, part, old) }) }

/** The first page of the Requests tab. A server may learn to order versions while the app runs, and somebody may sign in to another one. */
fun requestsTab(): Screen = Screen("requests-tab") { e ->
    Session.info.nowState(); Session.user.nowState()
    if (canRequest()) RequestsPage(e.hold("${canOrder()} $manager") { RequestsModel(e, null, null, null, null, "find") }, root = true)
    else Page("Requests") { item { Empty(Lu.Download, "Requests are switched off", if (Session.can("book_request_access")) "To turn them on, open You > Settings and tap Show book requests." else "Your account can't ask for books on this server.") } }
}

@Composable
private fun RequestsPage(m: RequestsModel, root: Boolean = false) {
    val list = rememberLazyListState()
    if (m.orders != null) Again(30_000, m.orders.data.orEmpty().any { it.open }) { if (m.busy == null) m.orders.refresh() }
    val nav = LocalNav.current; if (root) LaunchedEffect(nav.again[Tab.Requests]) { if ((nav.again[Tab.Requests] ?: 0) > 0) list.animateScrollToItem(0) }
    val scope = rememberCoroutineScope(); var send by remember { mutableStateOf<Work?>(null) }
    fun bulk(path: String, done: String) { val ids = m.picked.orEmpty().toList(); scope.launch { try { val r = Api.post(path, jo("ids" to ids)) as? J; Toasts.show(r?.a("failed")?.firstOrNull()?.let { "${it.str("title")}: ${it.str("reason")}" } ?: done); m.picked = null; m.reload(); Bus.send(Event.Requests) } catch (e: Exception) { Toasts.show(e.say()) } } }
    val p = m.picked
    Page(if (p == null) "Requests" else "${p.size} selected", if (root && p == null) null else ({ if (p != null) m.picked = null else nav.back() }), close = p != null, state = list, onRefresh = { m.reload() }, refreshing = m.mine.pulled, actions = {
        if (p != null) { val rows = m.mine.data.orEmpty().filter { it.int("id") in p }; IconBtn(Lu.EyeOff, "Hide", rows.isNotEmpty()) { bulk("/book-requests/dismiss", "Hidden") }; IconBtn(Lu.CircleX, "Cancel requests", rows.any { it.str("status") !in DONE }, tint = pal.danger) { bulk("/book-requests/cancel", "Cancelled") } }
        else if (m.part == "mine") { val c = m.counts.data ?: EMPTY; MenuBtn(Lu.EllipsisVertical, "Show and select", listOf(Block(REQUEST_VIEWS.map { (id, n) -> Item(n, desc = c.i(id)?.let { "$it" }, checked = m.view == id) { m.view = id; m.mine.refresh() } }, "Show"), block(Item("Select", Lu.CircleCheck, enabled = !m.mine.data.isNullOrEmpty()) { m.picked = emptySet() })), width = 230) }
    }) {
        item { Segmented(listOfNotNull(Seg("find", "Find"), Seg("mine", "Mine"), if (manager) Seg("queue", "Queue") else null), m.part) { m.part = it; m.picked = null }; Gap(16.dp) }
        when (m.part) { "find" -> if (m.orders != null && !m.old) versionPart(m, nav) else findPart(m, nav) { send = it }; "mine" -> mineList(m, nav); else -> queueList(m, nav) }
    }
    send?.let { w -> SendSheet(m, w) { send = null } }
}
private val DONE = setOf("available", "rejected", "cancelled")
private val REQUEST_VIEWS = listOf("active" to "Everything open", "all" to "All", "needs_action" to "Needs action", "in_progress" to "In progress", "finished" to "Finished", "closed" to "Closed", "hidden" to "Hidden")

// Find

/** Looking for something new, and what became of it so far. For servers that know versions. */
private fun LazyListScope.versionPart(m: RequestsModel, nav: Nav) {
    item {
        fun go() { if (m.title.isNotBlank()) { nav.open(editionsScreen(m.title.trim())); m.title = "" } }
        val scan = remember { scannerScreen { t, a -> nav.open(editionsScreen(t, a)) } }
        SearchBox(m.title, { m.title = it }, FIND, onSearch = ::go, trailing = { if (m.title.isBlank()) IconBtn(Lu.ScanBarcode, "Scan a book", size = 21.dp) { nav.open(scan) } else IconBtn(Lu.ArrowRight, "Look for “${m.title.trim().take(60)}”", tint = pal.accent) { go() } })
    }
    val l = m.orders?.data.orEmpty(); val ask = l.filter { it.asks }; val going = l.filter { it.open && !it.asks || it.state == "failed" && fresh(it) }; val came = l.filter { it.state == "available" && fresh(it) }
    if (m.orders?.data == null && m.orders?.error != null && !Api.offline.value) item { Text("Your requests did not load. Pull down to try once more.", Modifier.padding(top = 14.dp), style = T.small, color = pal.warn) }
    if (ask.isNotEmpty()) { item { SectionTitle("Waits for your answer") { CountText("${ask.size}") } }; items(ask, { "ask${it.id}" }) { o -> Box(Modifier.padding(bottom = 12.dp)) { AskCard(o, m.busy?.let { (id, how) -> if (id == o.id) how else "other" }, { nav.open(orderScreen(o.id, o)) }) { m.reply(o, it) } } } }
    if (going.isNotEmpty()) { item { SectionTitle("On its way") { CountText("${going.size}") } }; items(going, { "go${it.id}" }) { o -> OrderRow(o, m.moving) { nav.open(orderScreen(o.id, o)) } } }
    if (came.isNotEmpty()) { item { SectionTitle("New in your library") { CountText("${came.size}") } }; items(came, { "came${it.id}" }) { o -> OrderRow(o, null) { nav.open(o.book?.let { bookScreen(it, null) } ?: orderScreen(o.id, o)) } } }
    item { val recent = Prefs.recentRequests.now().filterIsInstance<J>(); if (recent.isNotEmpty()) { SectionTitle("Recent") { TextBtn("Clear") { Prefs.recentRequests.reset() } }; Chips { recent.forEach { r -> Chip(r.str("title").take(60), icon = Lu.Clock, round = true) { nav.open(editionsScreen(r.str("title"), r.s("author"))) } } } } }
    arrived(m, nav, came.map { it.id }.toSet())
    item { if (m.orders?.data?.isEmpty() == true && m.mine.data?.isEmpty() == true && Prefs.recentRequests.now().isEmpty()) Empty(Lu.Download, "Ask for a book", "Type a title or an author and choose the version you want. You are asked before anything downloads.") }
}
/** Finished or failed not long ago, so it is still worth a line. */
private fun fresh(o: Order) = (instant(o.updated)?.toEpochMilli() ?: 0) > System.currentTimeMillis() - 2 * 86_400_000L

private fun LazyListScope.findPart(m: RequestsModel, nav: Nav, onSend: (Work) -> Unit) {
    item {
        val scan = remember { scannerScreen { t, a -> m.title = t; m.author = a.orEmpty(); m.search() } }
        Card(fill = pal.field) { Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) { Ic(Lu.Search, null, pal.text2, 20.dp); Input(m.title, { m.title = it }, "Title", Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 18.dp), action = androidx.compose.ui.text.input.ImeAction.Search, onAction = { m.search() }); if (m.title.isNotEmpty()) IconBtn(Lu.CircleX, "Clear", size = 19.dp) { m.title = "" }; IconBtn(Lu.ScanBarcode, "Scan a barcode") { nav.open(scan) } }; Line(); Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) { Ic(Lu.UserRound, null, pal.text2, 20.dp); Input(m.author, { m.author = it }, "Author (optional)", Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 18.dp), action = androidx.compose.ui.text.input.ImeAction.Search, onAction = { m.search() }) } }
        Gap(); Segmented(listOf(Seg("ebook", "Ebook", Lu.BookOpen), Seg("audiobook", "Audiobook", Lu.Headphones), Seg("both", "Both")), m.kind, quiet = true) { m.kind = it; Prefs.requestKind.value = it }
        Gap(); PrimaryBtn("Search", Modifier.fillMaxWidth(), Lu.Search, enabled = m.title.isNotBlank(), busy = m.state == "busy" && m.found.isEmpty()) { m.search() }
        if (m.state == "busy") Text("Searching book sites", Modifier.fillMaxWidth().padding(10.dp), style = T.small, color = pal.text2, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
    if (m.state == "idle") {
        val open = m.mine.data.orEmpty().filter { it.str("status") !in DONE && it.str("status") != "failed" }; if (open.isNotEmpty()) { item { SectionTitle("Your open requests") { CountText("${open.size} active") } }; items(open.take(4), { "o${it.int("id")}" }) { r -> Column(Modifier.bleed().fillMaxWidth().clickable { nav.open(requestScreen(r.int("id"), r)) }.padding(16.dp, 11.dp)) { Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(r.str("title"), style = T.rowBold, maxLines = 1, overflow = TextOverflow.Ellipsis); Text("${stepName(r.str("status"))} · step ${stepOf(r.str("status")) + 1} of 6", style = T.small, color = pal.accent) }; Ic(Lu.ChevronRight, null, pal.text2, 19.dp) } } } }
        item { val recent = Prefs.recentRequests.now().filterIsInstance<J>(); if (recent.isNotEmpty()) { SectionTitle("Recent") { TextBtn("Clear") { Prefs.recentRequests.reset() } }; Chips { recent.forEach { r -> Chip(r.str("title"), icon = Lu.Clock, round = true) { m.title = r.str("title"); m.author = r.str("author"); m.kind = r.str("kind", "ebook"); m.search() } } } } }
        arrived(m, nav)
        return
    }
    if (m.state !in setOf("busy", "done")) { item { Failed(m.state) { m.search() } }; return }
    val list = works(m.found)
    item { m.found.mapNotNull { it.o("cache")?.s("fetchedAt") }.minOrNull()?.let { Gap(); Notice("Some results came from saved searches (oldest: ${ago(instant(it)?.toEpochMilli() ?: 0)}).", Lu.Clock, action = "Search fresh", actionIcon = Lu.RotateCw, onAction = { m.search(true) }) }
        if (list.isNotEmpty()) SectionTitle("Matches") { CountText("${count(list.size, "work")} · ${count(m.found.size, "source")}") }; if (m.failed.isNotEmpty()) Text("No answer from ${m.failed.joinToString(", ")}.", Modifier.padding(4.dp), style = T.small, color = pal.warn) }
    items(list, { "w${it.key}" }) { w -> val k = m.known[w.key]; val own = k?.i("ownedBookId"); Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        RemoteCover(w.cover, w.title, w.authors.firstOrNull(), Modifier.size(50.dp, 74.dp)); Column(Modifier.weight(1f).padding(horizontal = 13.dp)) { Text(w.title, style = T.rowBold, maxLines = 2, overflow = TextOverflow.Ellipsis); Text(w.authors.joinToString(", ").ifEmpty { w.head.s("publisher").orEmpty() }, style = T.small, color = pal.text2, maxLines = 1); Row(verticalAlignment = Alignment.CenterVertically) { if (w.saved) Ic(Lu.Clock, "From a saved search", pal.text2, 12.dp, Modifier.padding(end = 5.dp).size(12.dp)); Text(listOfNotNull(w.year?.toString(), count(w.all.size, "source")).joinToString(" · "), style = T.small, color = pal.text2) }; if (own != null) Text("In your library", style = T.small, color = pal.good) else if (k?.has("existingRequestId") == true) Text(if (k.b("alreadySubscribed")) "You asked for this" else "Somebody asked for this", style = T.small, color = pal.accent) }
        if (own != null) OutlineBtn("Open") { nav.open(bookScreen(own, null)) } else if (k?.has("existingRequestId") == true && k.b("alreadySubscribed")) OutlineBtn("View") { nav.open(requestScreen(k.int("existingRequestId"), null)) } else SheetAction(if (k?.has("existingRequestId") == true) "Add me too" else "Request", true) { onSend(w) }
    }; Line(63.dp) }
    if (m.state == "done") item { if (list.isEmpty()) Empty(Lu.Search, "No matches"); Gap(); Rows { LinkRow("Ask for “${m.title.trim()}” by name", "Without details from a book site", Lu.PenLine) { onSend(Work(jo("title" to m.title.trim(), "authors" to listOfNotNull(m.author.trim().ifEmpty { null })), emptyList())) } } }
}

/** What came lately, as covers. */
private fun LazyListScope.arrived(m: RequestsModel, nav: Nav, above: Set<Int> = emptySet()) {
    val came = m.mine.data.orEmpty().filter { it.str("status") == "available" && it.has("matchedBookId") && it.int("id") !in above }; if (came.isNotEmpty()) item { SectionTitle("Arrived"); Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(14.dp)) { came.take(12).forEach { r -> val b = Book.light(r.int("matchedBookId"), r.str("title"), r.sl("authors")); Column(Modifier.width(112.dp).clickable { nav.open(bookScreen(b.id, null)) }) { Cover(b, Modifier.fillMaxWidth(), badges = false); Text(b.title, Modifier.padding(top = 7.dp), style = T.small, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(if (r.str("mediaKind") == "audiobook") "Ready to listen" else "Ready to read", style = T.small, color = pal.good) } } } }
}

private val BOOK_FORMATS = listOf("epub", "mobi", "azw3", "azw", "fb2", "pdf", "kepub", "djvu", "cbz", "cbr", "cb7", "cbx")
private val LANGUAGES = listOf("en", "de", "fr", "es", "it", "nl", "pt", "pl", "sv", "da", "no", "fi", "cs", "hu", "ro", "bg", "el", "tr", "ru", "uk", "ar", "he", "hi", "zh", "ja", "ko")

@Composable
private fun SendSheet(m: RequestsModel, w: Work, onClose: () -> Unit) {
    val nav = LocalNav.current; val scope = rememberCoroutineScope(); val both = m.kind == "both"; val audio = m.kind == "audiobook"; var libs by remember { mutableStateOf<List<J>>(emptyList()) }; var defaults by remember { mutableStateOf(EMPTY) }; var library by remember { mutableStateOf<Int?>(null) }; var formats by remember { mutableStateOf(setOf<String>()) }; var language by remember { mutableStateOf<String?>(null) }; var note by remember { mutableStateOf("") }; var self by remember { mutableStateOf(false) }; var busy by remember { mutableStateOf(false) }; var pick by remember { mutableStateOf(false) }; var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { libs = runCatching { Books.libraries() }.getOrDefault(emptyList()); defaults = runCatching { Api.obj("/book-requests/default-destinations") }.getOrDefault(EMPTY) }
    fun body(): J { val src = w.all.filter { it.s("providerId") != null }.take(10).map { jo("providerKey" to it.str("provider"), "providerId" to it.str("providerId"), "providerLabel" to providerName(it.str("provider")), "isbn10" to it.s("isbn10"), "isbn13" to it.s("isbn13")) }
        return joSet("title" to w.title.take(500), "authors" to w.authors.ifEmpty { null }, "subtitle" to w.head.s("subtitle"), "seriesName" to w.head.s("seriesName"), "seriesIndex" to w.head.d("seriesIndex"), "isbn10" to w.isbn10, "isbn13" to w.isbn13, "publishedYear" to w.year, "language" to language, "coverUrl" to w.cover?.takeIf { it.startsWith("http") }, "providerKey" to w.head.s("provider"), "providerId" to w.head.s("providerId"), "metadataSources" to src.ifEmpty { null }, "note" to note.trim().ifEmpty { null }, "selfServe" to if (self) true else null) }
    fun send(close: () -> Unit) { busy = true; problem = null; scope.launch { try {
        val r: J = if (both) (Api.post("/book-requests/pairs", J(body() + mapOf("ebook" to joSet("targetLibraryId" to library, "preferredFormats" to formats.toList().ifEmpty { null }), "audiobook" to joSet("targetLibraryId" to library)))) as J).obj("ebook").obj("request")
            else (Api.post("/book-requests", J(body() + joSet("mediaKind" to m.kind, "targetLibraryId" to library, "preferredFormats" to formats.toList().ifEmpty { null }, "targetBookId" to m.forBook?.id))) as J).let { it.o("request") ?: it }
        Bus.send(Event.Requests); close()
        if (r.str("status") == "approved" && mayFetch(r)) nav.open(releasesScreen(r)) else { m.part = "mine"; m.reload(); Toasts.show(if (r.str("status") == "pending") "Request sent. It waits for approval." else "Request sent") }
    } catch (e: Exception) { problem = e.say() } finally { busy = false } } }
    Sheet(onClose, "Send request", left = { c -> TextBtn("Cancel", onClick = c) }, right = { c -> SheetAction("Send", true, busy) { send(c) } }, tall = true) {
        Row(verticalAlignment = Alignment.CenterVertically) { RemoteCover(w.cover, w.title, w.authors.firstOrNull(), Modifier.size(62.dp, 92.dp)); Column(Modifier.padding(start = 16.dp)) { Text(w.title, style = T.page); Text(listOfNotNull(w.authors.firstOrNull(), w.year?.toString(), if (both) "Ebook and audiobook" else if (audio) "Audiobook" else "Ebook").joinToString(" · "), Modifier.padding(top = 5.dp), color = pal.text2) } }
        m.forBook?.let { Gap(); Notice("The file is added to ${it.title}.", Lu.BookPlus) }
        val d = defaults.obj(if (audio) "audiobook" else "ebook").s("libraryName"); SectionTitle("Destination"); Rows { DropdownRow("Library", listOf<Pair<Int?, String>>(null to "Default" + (d?.let { ": $it" } ?: "")) + libs.map { it.int("id") to it.str("name") }, library) { library = it } }
        SectionTitle("Preferred formats (optional)"); Chips(gap = 8.dp) { (if (audio) AUDIO.toList() else BOOK_FORMATS).forEach { f -> Chip(f.uppercase(), f in formats, round = true) { formats = formats.flip(f) } } }
        SectionTitle("Details"); Rows { LinkRow("Language", value = languageName(language) ?: "Any language") { pick = true }; Line(); Box(Modifier.padding(16.dp)) { Input(note, { note = it.take(1000) }, "Optional note", Modifier.fillMaxWidth(), single = false) }; if (selfServer || manager) { Line(); ToggleRow("Fulfil this request myself", self, null) { self = it } } }
        Footnote(if (self || manager) "Pick a release next, within six hours." else "It waits for approval.")
        problem?.let { Gap(); Notice(it, Lu.CircleAlert) }
    }
    if (pick) Sheet({ pick = false }, "Language", tall = true) { c -> Rows { CheckRow("Any language", language == null) { language = null; c() }; LANGUAGES.map { it to (languageName(it) ?: it) }.sortedBy { it.second }.forEach { (id, n) -> Line(); CheckRow(n, language == id) { language = id; c() } } } }
}

// Mine

val STEPS = listOf("Requested", "Approved", "Finding", "Downloading", "Processing", "Available")
fun stepOf(s: String): Int = when (s) { "pending" -> 0; "approved" -> 1; "searching", "grabbed" -> 2; "downloading" -> 3; "importing", "needs_review" -> 4; "available" -> 5; else -> 0 }
fun stepName(s: String): String = when (s) { "needs_review" -> "Needs review"; "failed" -> "Failed"; "rejected" -> "Rejected"; "cancelled" -> "Cancelled"; "pending" -> "Requested"; else -> STEPS[stepOf(s)] }

/** The server says so of a download without anything new for an hour. */
fun stalledSince(r: J) = instant(r.o("download")?.s("stalledSince")).takeIf { r.str("status") in setOf("grabbed", "downloading") }

@Composable
fun StatusPill(s: String, stalled: Boolean = false) = if (stalled) Tag("Stalled", pal.warn, Lu.Hourglass) else Tag(stepName(s), when (s) { "available" -> pal.good; "failed", "rejected" -> pal.danger; "needs_review" -> pal.warn; "cancelled" -> pal.text2; else -> pal.accent }, when (s) { "available" -> Lu.Check; "failed", "needs_review" -> Lu.TriangleAlert; "downloading" -> Lu.ArrowDownToLine; else -> null })

@Composable
fun RequestCard(r: J, m: RequestsModel?, picked: Boolean? = null, by: Boolean = false, onLong: (() -> Unit)? = null, extra: @Composable (() -> Unit)? = null, onClick: () -> Unit) = Rows(Modifier.testTag("request-card")) { Column(Modifier.press(r.str("title"), onLong, onClick).padding(16.dp, 11.dp)) { Row(verticalAlignment = Alignment.CenterVertically) {
    if (picked != null) Box(Modifier.padding(end = 12.dp)) { Ic(if (picked) Lu.CircleCheck else Lu.Circle, if (picked) "Selected" else "Not selected", if (picked) pal.accent else pal.text2) }
    RemoteCover(r.s("coverUrl"), r.str("title"), r.sl("authors").firstOrNull(), Modifier.size(48.dp, 71.dp))
    Column(Modifier.weight(1f).padding(horizontal = 13.dp), Arrangement.spacedBy(4.dp)) { Text(r.str("title"), style = T.rowBold, maxLines = 2, overflow = TextOverflow.Ellipsis); Text(r.sl("authors").joinToString(", ").ifEmpty { "Unknown author" }, style = T.small, color = pal.text2, maxLines = 1); Row(verticalAlignment = Alignment.CenterVertically) { val a = r.str("mediaKind") == "audiobook"; Ic(if (a) Lu.Headphones else Lu.BookOpen, null, pal.text2, 13.dp); Text(if (a) "  Audiobook  " else "  Ebook  ", style = T.small, color = pal.text2); StatusPill(r.str("status"), stalledSince(r) != null) }; if (by) Text("${if (r.int("userId") == Session.userId) "You" else r.s("requesterName") ?: r.str("requesterUsername")} · ${localDay(r.s("createdAt"))?.relative().orEmpty()}", style = T.small, color = pal.text2); r.s("statusReason")?.takeIf { r.str("status") in setOf("failed", "needs_review") }?.let { Text(it, style = T.small, color = pal.warn, maxLines = 3) } }
    Ic(Lu.ChevronRight, null, pal.text2, 19.dp) }
    if (r.str("status") == "downloading") { val pr = progressOf(r, m); Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) { Bar((pr / 100).toFloat(), Modifier.weight(1f), if (stalledSince(r) != null) pal.warn else pal.accent); Text(percent(pr), Modifier.padding(start = 10.dp), style = T.small, color = pal.text2) } }
    extra?.invoke()
}; Line(77.dp) }
private fun progressOf(r: J, m: RequestsModel?): Double = m?.live?.get(r.int("id"))?.d("progressPercent") ?: r.o("download")?.d("progressPercent") ?: 0.0

private fun LazyListScope.mineList(m: RequestsModel, nav: Nav) {
    val l = m.mine.data
    if (l == null) { item { if (m.mine.error != null) Failed(m.mine.error!!.say()) { m.mine.refresh() } else Loading() }; return }
    if (m.view != "active") item { Chip(REQUEST_VIEWS.first { it.first == m.view }.second, true, trailing = Lu.X, round = true) { m.view = "active"; m.mine.refresh() }; Gap() }
    if (l.isEmpty()) item { Empty(Lu.Inbox, "No requests", if (m.view == "active") null else "Nothing in this list.", action = "Find a book") { m.part = "find" } }
    items(l, { "r${it.int("id")}" }) { r -> val p = m.picked; val o = m.orders?.data?.firstOrNull { it.id == r.int("id") }; RequestCard(r, m, p?.contains(r.int("id")), onLong = { m.picked = setOf(r.int("id")) }, extra = o?.takeIf { it.asks || it.state == "waiting" }?.let { { Text(it.line(), Modifier.padding(top = 8.dp), style = T.small, color = if (it.asks) pal.accent else pal.warn) } }) { if (p != null) m.picked = if (r.int("id") in p) p - r.int("id") else p + r.int("id") else nav.open(m.page(r)) } }
}

// Queue

private fun LazyListScope.queueList(m: RequestsModel, nav: Nav) {
    val l = m.queue.data; if (l == null) { item { if (m.queue.error != null) Failed(m.queue.error!!.say()) { m.queue.refresh() } else Loading() }; return }
    val wait = l.filter { it.str("status") == "pending" }; val check = l.filter { it.str("status") in setOf("needs_review", "failed", "approved") }; val run = l.filter { it.str("status") in setOf("searching", "grabbed", "downloading", "importing") }; val done = l.filter { it.str("status") == "available" && !it.b("dismissed") }
    if (l.isEmpty() || wait.isEmpty() && check.isEmpty() && run.isEmpty() && done.isEmpty()) item { Empty(Lu.CheckCheck, "Nothing to decide") }
    if (wait.isNotEmpty()) { item { val scope = rememberCoroutineScope(); SectionTitle("To decide") { CountText("${wait.size}"); if (wait.size > 1) TextBtn("Approve all") { scope.launch { try { Api.post("/admin/book-requests/approve", jo("ids" to wait.map { it.int("id") }.take(100))); Bus.send(Event.Requests); Toasts.show("Approved ${wait.size} requests") } catch (e: Exception) { Toasts.show(e.say()) } } } } }; items(wait, { "p${it.int("id")}" }) { r -> var decide by remember { mutableStateOf<Boolean?>(null) }; RequestCard(r, m, by = true, extra = { r.s("note")?.let { Text("“$it”", Modifier.padding(top = 8.dp), style = T.small, color = pal.text2) }; Row(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.spacedBy(10.dp)) { QuietBtn("Reject", Modifier.weight(1f), Lu.X, on = pal.danger) { decide = false }; PrimaryBtn("Approve", Modifier.weight(1f), Lu.Check, height = 48.dp) { decide = true } } }) { nav.open(requestScreen(r.int("id"), r)) }; decide?.let { DecideSheet(r, it) { decide = null } } } }
    if (check.isNotEmpty()) { item { SectionTitle("Needs attention") { CountText("${check.size}") } }; items(check, { "c${it.int("id")}" }) { r -> RequestCard(r, m, by = true, extra = { if (r.str("status") != "needs_review") TextBtn("Find a release", icon = Lu.Search) { nav.open(releasesScreen(r)) } else TextBtn("Review the import", icon = Lu.ShieldCheck) { nav.open(importScreen(r)) } }) { nav.open(requestScreen(r.int("id"), r)) } } }
    if (run.isNotEmpty()) { item { SectionTitle("In progress") { CountText("${run.size}") } }; items(run, { "w${it.int("id")}" }) { r -> RequestCard(r, m, by = true) { nav.open(requestScreen(r.int("id"), r)) } } }
    if (done.isNotEmpty()) { item { val scope = rememberCoroutineScope(); SectionTitle("Done today") { CountText("${done.size}"); TextBtn("Hide all") { scope.launch { try { Api.post("/book-requests/dismiss", jo("ids" to done.map { it.int("id") }.take(100))); Bus.send(Event.Requests) } catch (e: Exception) { Toasts.show(e.say()) } } } } }; items(done, { "d${it.int("id")}" }) { r -> Row(Modifier.fillMaxWidth().clickable { nav.open(requestScreen(r.int("id"), r)) }.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) { RemoteCover(r.s("coverUrl"), r.str("title"), null, Modifier.size(44.dp, 65.dp)); Column(Modifier.weight(1f).padding(horizontal = 13.dp)) { Text(r.str("title"), style = T.rowBold, maxLines = 1, overflow = TextOverflow.Ellipsis); Text("${if (r.int("userId") == Session.userId) "You" else r.str("requesterName")} · ${localDay(r.s("updatedAt"))?.relative().orEmpty()}", style = T.small, color = pal.text2); Text("✓ Filed" + (r.s("targetLibraryName")?.let { " in $it" } ?: ""), style = T.small, color = pal.good) }; r.i("matchedBookId")?.let { id -> OutlineBtn("Open") { nav.open(bookScreen(id, null)) } } } } }
}

@Composable
fun DecideSheet(r: J, yes: Boolean, onClose: () -> Unit) {
    val scope = rememberCoroutineScope(); var note by remember { mutableStateOf("") }; var library by remember { mutableStateOf(r.i("targetLibraryId")) }; var libs by remember { mutableStateOf<List<J>>(emptyList()) }; var busy by remember { mutableStateOf(false) }; var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { if (yes) libs = runCatching { Books.libraries() }.getOrDefault(emptyList()) }
    Sheet(onClose, if (yes) "Approve" else "Reject", r.str("title"), left = { c -> TextBtn("Cancel", onClick = c) }, right = { c -> SheetAction(if (yes) "Approve" else "Reject", true, busy) { busy = true; scope.launch { try { Api.post("/admin/book-requests/${r.int("id")}/${if (yes) "approve" else "reject"}", joSet("decisionNote" to note.trim().ifEmpty { null }, "targetLibraryId" to if (yes) library else null)); Bus.send(Event.Requests); c() } catch (e: Exception) { problem = e.say() } finally { busy = false } } } }) {
        if (yes) Rows { DropdownRow("Library", listOf<Pair<Int?, String>>(null to "Default") + libs.map { it.int("id") to it.str("name") }, library) { library = it } }; SectionTitle("Note"); TextArea(note, { note = it.take(1000) }, "Optional. The requester sees it", lines = 3); problem?.let { Gap(); Notice(it, Lu.CircleAlert) }
    }
}
