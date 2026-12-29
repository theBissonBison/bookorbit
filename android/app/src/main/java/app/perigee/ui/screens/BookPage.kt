package app.perigee.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import app.perigee.ui.kit.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.perigee.core.Bus
import app.perigee.core.Event
import app.perigee.core.J
import app.perigee.core.Prefs
import app.perigee.core.Toasts
import app.perigee.core.a
import app.perigee.core.b
import app.perigee.core.bytes
import app.perigee.core.clock
import app.perigee.core.count
import app.perigee.core.d
import app.perigee.core.dbl
import app.perigee.core.has
import app.perigee.core.i
import app.perigee.core.int
import app.perigee.core.jo
import app.perigee.core.l
import app.perigee.core.languageName
import app.perigee.core.localDay
import app.perigee.core.long
import app.perigee.core.middle
import app.perigee.core.monthDay
import app.perigee.core.monthDayYear
import app.perigee.core.o
import app.perigee.core.obj
import app.perigee.core.objects
import app.perigee.core.percent
import app.perigee.core.plain
import app.perigee.core.s
import app.perigee.core.say
import app.perigee.core.short
import app.perigee.core.sl
import app.perigee.core.span
import app.perigee.core.spanSeconds
import app.perigee.core.str
import app.perigee.core.trim
import app.perigee.data.Book
import app.perigee.data.BookFile
import app.perigee.data.Books
import app.perigee.data.Kind
import app.perigee.data.Status
import app.perigee.data.Versions
import app.perigee.data.formatColour
import app.perigee.net.Api
import app.perigee.net.Session
import app.perigee.ui.Ask
import app.perigee.ui.Entry
import app.perigee.ui.Loader
import app.perigee.ui.LocalNav
import app.perigee.ui.Lu
import app.perigee.ui.Nav
import app.perigee.ui.Screen
import app.perigee.ui.ShelfBook
import app.perigee.ui.bookPageMenu
import app.perigee.ui.kit.*
import app.perigee.ui.listen
import app.perigee.ui.read
import app.perigee.ui.statusBlocks
import app.perigee.ui.theme.T
import app.perigee.ui.theme.pal
import app.perigee.ui.theme.wash
import app.perigee.work.Downloads
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import java.time.LocalDate

data class ChapterRow(val title: String, val length: String, val start: Long?, val href: String?)

class BookModel(val id: Int, first: Book?, e: Entry) {
    private val mine: (Event) -> Boolean = { it is Event.Books && (it.ids == null || id in it.ids) || it is Event.Progress && (it.book == null || it.book == id) || it is Event.Shelves || it is Event.Transfers || it is Event.Marks || it == Event.Resume }
    /** What the page shows before the server answered. */
    val early = first
    /** The version that stood for this book when the page was opened. */
    val chosen = Versions.of(id)?.let { Versions.chosen(it.ids) }
    val detail = Loader(e.scope, mine) {
        // A change that is still waiting to be sent already counts here.
        var j = Books.detail(id)
        j.also { Downloads.note(Book.of(it)) }
    }
    val progress = Loader(e.scope, mine) { Api.get("/books/$id/progress") }
    val sessions = Loader(e.scope, mine) { Api.obj("/books/$id/sessions", "pageSize" to 50) }
    val chapters = Loader(e.scope, { it is Event.Books && it.ids?.contains(id) == true }) { loadChapters() }
    val similar = Loader(e.scope, { false }) { Api.get("/books/$id/recommendations").objects().map(::light).let(::others) }
    val series = Loader(e.scope, { false }) { Api.get("/books/$id/series-books").objects().map(::light).let(::others) }
    val author = Loader(e.scope, { false }) { Api.get("/books/$id/author-books").objects().map(::light).let(::others) }

    /** Without the other versions of this book. */
    private fun others(l: List<Book>) = Versions.tidy(l.filter { it.id != id && Versions.of(id)?.ids?.contains(it.id) != true })
    private fun light(j: J) = Book.of(j).let { b -> if (b.files.isEmpty()) b.copy(files = listOfNotNull(if (j.b("isAudiobook")) BookFile(0, "m4b", "primary", 0, null, null, false) else null)) else b }

    private suspend fun loadChapters(): List<ChapterRow> {
        val b = Book.of(Books.detail(id))
        if (b.hasAudio) return Api.obj("/audiobooks/$id/manifest").a("chapters").map { c -> ChapterRow(c.str("title"), clock(c.long("endMs") - c.long("startMs")), c.long("startMs"), null) }
        val f = b.files.firstOrNull { it.kind == Kind.Ebook && it.format in setOf("epub", "kepub") } ?: return emptyList()
        val info = Api.obj("/epub/$id/info", "fileId" to f.id)
        return buildList { fun walk(items: List<J>, depth: Int) { for (t in items) { if (t.s("label") != null) add(ChapterRow("   ".repeat(depth) + t.str("label").trim(), "", null, t.s("href"))); walk(t.a("children"), depth + 1) } }; info.o("toc")?.let { root -> walk(if (root.s("label").isNullOrBlank() || root.s("href") == null) root.a("children") else listOf(root), 0) } }
    }
}

fun bookScreen(id: Int, first: Book?): Screen = Screen("book:$id") { e -> BookPage(e.hold { BookModel(id, first, e) }) }

@Composable
private fun BookPage(m: BookModel) {
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val d = m.detail.data
    // Another version was chosen since, here, in the player or in the car: the page goes along.
    val group = Versions.groups.nowState()[m.id]; Prefs.versions.now(); val chosen = group?.let { Versions.chosen(it.ids) }
    LaunchedEffect(chosen) { if (chosen != null && chosen != m.chosen && chosen != m.id) nav.replace(bookScreen(chosen, group.books.firstOrNull { it.id == chosen })) }
    val b = (d?.let(Book::of) ?: m.early)?.let(Versions::named)
    val list = rememberLazyListState()
    val past by remember { derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 1500 } }
    if (b == null) { Page(null, { nav.back() }) { item { if (m.detail.error != null) Failed(m.detail.error!!.say()) { m.detail.refresh() } else Loading() } }; return }
    val tint = coverColour(b)
    var unfolded by remember { mutableStateOf(false) }; var everyFile by remember { mutableStateOf(false) }
    var build by remember { mutableStateOf(false) }; var review by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> if (uris.isNotEmpty()) nav.open(uploadsScreen(uris, b)) }
    val requests = Session.can("book_request_access") && Session.settings["showBookRequests"]?.toString() != "false"
    val main = mainAction(b)

    Page(
        null, { nav.back() }, state = list, tint = tint?.wash(pal.dark), pad = 0.dp, solidWhenScrolled = past, onRefresh = { m.detail.refresh(pull = true); m.sessions.refresh() }, refreshing = m.detail.pulled,
        titleContent = {
            if (past) { Thumb(b, 28.dp); Text(b.title, Modifier.weight(1f).padding(horizontal = 11.dp), style = T.rowBold, maxLines = 1, overflow = TextOverflow.Ellipsis); if (main != null) PrimaryBtn(main.short, height = 40.dp) { nav.go(b, main) } } else Spacer(Modifier.weight(1f))
        },
        actions = { MenuBtn(Lu.EllipsisVertical, "Book menu", bookPageMenu(b, { nav.open(editScreen(b.id)) }, { build = true }, { review = true }) { scope.launch { Toasts.show("Refreshing"); try { Api.post("/books/${b.id}/refresh-metadata"); Bus.send(Event.Books(setOf(b.id))); Toasts.show("Details refreshed") } catch (x: Exception) { Toasts.show(x.say()) } } }) },
    ) {
        item("head") { Inset { Head(m, b, d, main) } }
        // What the book is about, then how far one is in it. The chapters stay folded until somebody wants them.
        val text = plain(d?.s("description"))
        if (text.isNotEmpty() || d?.a("genreRefs")?.isNotEmpty() == true || d?.a("tagRefs")?.isNotEmpty() == true) item("about") { Inset { About(text, d!!) } }
        val kept = m.sessions.data
        if (b.started || (kept?.int("total") ?: 0) > 0 && b.status?.inProgress == true) item("reading") { Inset { YourReadingCard(m, b, kept) } }
        val chapters = m.chapters.data.orEmpty()
        if (chapters.isNotEmpty()) {
            item("chapters") { Inset { ChaptersTitle(chapters, b, unfolded) { unfolded = !unfolded } } }
            // One by one, because some books have thousands.
            if (unfolded) items(chapters.size, { "chapter$it" }, { "chapter" }) { i -> Inset { Chapter(i, chapters[i], b) } }
        }
        val ratings = d?.a("communityRatings").orEmpty()
        if (ratings.isNotEmpty() && Prefs.communityRatings.value) item("ratings") { Inset { SectionTitle("Community ratings"); ratings.take(20).forEach { r -> CommunityCard(r, d!!) } } }
        if (d != null) {
            // Other recordings are behind the button under the title.
            val editions = d.a("linkedBooks").filter { x -> !b.hasAudio || Versions.of(b.id)?.ids?.contains(x.int("bookId")) != true }
            if (editions.isNotEmpty()) item("editions") { Inset { Editions(editions, b) } }
            if (Session.can("library_edit_metadata") && !d.b("libraryReadOnly")) item("suggestions") { Inset { EditionSuggestions(b, editions.size) } }
            val files = b.files.filter { it.kind != Kind.None || it.content }
            item("files") { Inset { FilesTitle(files.size, !d.b("libraryReadOnly")) { pick.launch(arrayOf("*/*")) } } }
            // An audiobook may come as hundreds of files.
            val some = if (everyFile || files.size <= 8) files else files.take(5)
            items(some.size, { "file$it" }, { "file" }) { i -> Inset { FileRow(i, some[i], b) } }
            if (some.size < files.size) item("every file") { Inset { TextBtn("Show all ${files.size} files") { everyFile = true } } }
            if (requests && files.isNotEmpty()) item("missing") { Inset { Missing(b) } }
            item("details") { Inset { Details(d, b) } }
            if (d.a("collections").isNotEmpty()) item("collections") { Inset {
                SectionTitle("Collections")
                Body { Chips { d.a("collections").take(60).forEach { c -> Chip(c.str("name"), icon = Lu.Folder) { nav.open(shelfScreen("collection", c.int("id"), c.str("name"))) } }; Chip("Add to collection", icon = Lu.Plus) { Ask.collections = listOf(b.id) } } }
            } }
            if (!d.s("personalNote").isNullOrBlank()) item("review") { Inset { Review(d) { review = true } } }
            item("notebook") { Inset { NotebookLink(b) } }
        }
        m.series.data?.filter { it.id != b.id }?.takeIf { it.isNotEmpty() }?.let { r -> item("series") { Shelf("More in this series", r, b.seriesId?.let { id -> { nav.open(seriesScreen(id, b.series.orEmpty())) } }) } }
        m.author.data?.filter { it.id != b.id }?.takeIf { it.isNotEmpty() }?.let { r -> item("author") { Shelf("More by this author", r, null) } }
        m.similar.data?.takeIf { it.isNotEmpty() }?.let { r -> item("similar") { Shelf("Similar books", r, null) } }
        if (d == null && m.detail.error != null) item { Failed(m.detail.error!!.say()) { m.detail.refresh() } }
    }
    if (build) BuildSheet(b) { build = false }
    if (review) ReviewSheet(m.detail.data?.s("personalNote")?.ifBlank { null }, b) { review = false }
}

@Composable
private fun Inset(content: @Composable () -> Unit) = Column(Modifier.widthIn(max = WIDE).fillMaxWidth().padding(horizontal = 16.dp)) { content() }

@Composable
private fun Shelf(title: String, books: List<Book>, onAll: (() -> Unit)?) = Column {
    SectionTitle(title, Modifier.padding(horizontal = 16.dp)) { if (onAll != null) CountLink("See all", onAll) }
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) { items(books, { it.id }) { ShelfBook(it, titles = true, authors = false) } }
}

private data class Main(val label: String, val sub: String?, val short: String, val file: BookFile?, val audio: Boolean)

private fun mainAction(b: Book): Main? {
    val audio = b.heard; val f = if (audio) b.files.firstOrNull { it.kind == Kind.Audio } else b.readable ?: b.primary
    if (f == null) return null
    val started = b.started
    val length = if (audio) b.files.sumOf { (it.seconds ?: 0.0) }.takeIf { it > 0 }?.let { span((it * 1000).toLong()) } else null
    val pages = b.raw.i("pageCount")?.let { count(it, "page") }
    val format = f.format?.uppercase()?.takeIf { it != "EPUB" && it != "KEPUB" }
    return when {
        audio -> Main(if (started) "Continue listening" else "Listen", listOfNotNull(length, b.progress?.takeIf { started }?.let(::percent)).joinToString(" · ").ifEmpty { null }, if (started) "Continue" else "Listen", f, true)
        else -> Main(if (started) "Continue reading" else "Read", listOfNotNull(format, if (started) percent(b.progress!!) else pages).joinToString(" · ").ifEmpty { null }, if (started) "Continue" else "Read", f, false)
    }
}
private fun Nav.go(b: Book, m: Main) = if (m.audio) listen(b) else read(b, m.file)

@Composable
private fun Head(m: BookModel, b: Book, d: J?, main: Main?) {
    val nav = LocalNav.current
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        var ratio by remember(b.id, b.coverVersion) { mutableStateOf(if (b.square) 1f else 2f / 3f) }
        Box(Modifier.padding(top = 8.dp, bottom = 22.dp).then(if (ratio > 1.15f) Modifier.fillMaxWidth(.86f) else Modifier.fillMaxWidth(if (ratio > .9f) .62f else .52f).widthIn(max = minOf(300.dp, (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * .56f * ratio).dp)))) {
            Box(Modifier.clip(RoundedCornerShape(10.dp)).background(pal.card)) { CoverFull(b, ratio) { ratio = it } }
        }
        Text(b.title, Modifier.testTag("book-title"), style = T.bookTitle, textAlign = TextAlign.Center)
        b.subtitle?.ifBlank { null }?.let { Text(it, Modifier.padding(top = 8.dp), style = T.row, color = pal.text2, textAlign = TextAlign.Center) }
        val authors = d?.a("authors").orEmpty()
        if (authors.isEmpty() && b.authors.isEmpty()) Text("Unknown author", Modifier.padding(vertical = 12.dp), color = pal.text2)
        // A collection of stories may name dozens.
        var everybody by remember { mutableStateOf(false) }; val some = if (everybody) 300 else if (authors.size > 6) 5 else 6
        authors.take(some).forEach { a -> LinkLine(a.str("name")) { nav.open(authorScreen(a.int("id"), a.str("name"))) } }
        if (authors.size > some && !everybody) TextBtn("and ${authors.size - some} more") { everybody = true }
        if (authors.isEmpty()) b.authors.take(6).forEach { Text(it, Modifier.padding(vertical = 10.dp), style = T.rowBold, color = pal.accent) }
        if (b.series != null) LinkLine(b.series + (b.seriesNo?.let { ", book $it" } ?: "")) { b.seriesId?.let { nav.open(seriesScreen(it, b.series)) } }
        if (b.hasAudio) VersionRow(b) { Ask.version = b to false }
        Gap(12.dp)
        val ebook = b.readable
        if (main == null) PrimaryBtn("No files", Modifier.fillMaxWidth(), Lu.BookOpen, enabled = false) { }
        else if (b.hasAudio && ebook != null) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
            val seconds = b.files.filter { it.kind == Kind.Audio }.sumOf { it.seconds ?: 0.0 }
            val done = b.raw.obj("fileProgress"); val going = b.status?.finished != true
            val read = done.d("${ebook.id}")?.takeIf { going }; val heard = b.files.filter { it.kind == Kind.Audio }.mapNotNull { done.d("${it.id}") }.maxOrNull()?.takeIf { going }
            PrimaryBtn(if (read != null) "Continue" else "Read", Modifier.weight(1f).testTag("read"), Lu.BookOpen, listOfNotNull(ebook.format?.uppercase(), read?.let(::percent)).joinToString(" · ").ifEmpty { null }, height = 60.dp) { nav.read(b, ebook) }
            PrimaryBtn(if (heard != null) "Resume" else "Listen", Modifier.weight(1f).testTag("listen"), Lu.Play, listOfNotNull(if (seconds > 0) span((seconds * 1000).toLong()) else null, heard?.let(::percent)).joinToString(" · ").ifEmpty { null }, height = 60.dp) { nav.listen(b) }
        } else PrimaryBtn(main.label, Modifier.fillMaxWidth().testTag(if (main.audio) "listen" else "read"), if (main.audio) Lu.Play else Lu.BookOpen, main.sub, height = 60.dp) { nav.go(b, main) }
        Gap(12.dp)
        ThreeButtons(b)
        Gap(18.dp)
        Figures(b, d)
    }
}

@Composable
private fun CoverFull(b: Book, ratio: Float, onRatio: (Float) -> Unit) = Box(Modifier.fillMaxWidth().aspectRatio(ratio.coerceIn(.45f, 2.4f))) { CoverArt(b, Modifier.fillMaxWidth().fillMaxHeight(), large = true, onRatio = onRatio) }

@Composable
private fun LinkLine(text: String, onClick: () -> Unit) = Row(Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(text, Modifier.weight(1f, false), style = T.rowBold, color = pal.accent, textAlign = TextAlign.Center); Ic(Lu.ChevronRight, null, pal.accent, 18.dp, Modifier.padding(start = 4.dp).size(18.dp))
}

@Composable
private fun ThreeButtons(b: Book) {
    var status by remember { mutableStateOf(false) }
    var which by remember { mutableStateOf(false) }
    val dl = Downloads.all.nowState()[b.id]
    app.perigee.work.Net.metered.nowState()
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(9.dp)) {
        @Composable fun Square(label: String, modifier: Modifier, onClick: () -> Unit, icon: @Composable () -> Unit) = Column(
            modifier.fillMaxHeight().clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onClick).semantics(true) { }.heightIn(min = 64.dp).padding(8.dp), Arrangement.Center, Alignment.CenterHorizontally,
        ) { icon(); Text(label, Modifier.padding(top = 7.dp), style = T.small.copy(fontWeight = FontWeight.Medium), textAlign = TextAlign.Center) }
        Box(Modifier.weight(1f)) {
            val set = b.status?.takeIf { it != Status.Unread }
            Square(set?.label ?: "Set status", Modifier.fillMaxWidth(), { status = true }) { Ic(statusIcon(set), null, if (set != null) pal.accent else pal.text) }
            Menu(status, statusBlocks(b.status) { Books.setStatus(b.id, it) }, 180) { status = false }
        }
        if (Session.can("library_download") && b.primary != null) Box(Modifier.weight(1f)) {
            val files = b.files.filter { it.content && it.kind != Kind.None }
            val both = files.any { it.kind == Kind.Audio } && files.any { it.kind != Kind.Audio }
            val label = when (dl?.state) { null -> "Download"; "done" -> "Downloaded"; "failed" -> "Try again"; "queued" -> if (Downloads.waitingForWifi) "Waiting" else "Saving"; else -> "Saving" }
            Square(label, Modifier.fillMaxWidth(), { when (dl?.state) { null -> if (both) which = true else Downloads.add(listOf(b)); "failed" -> Downloads.retry(b.id); "done" -> which = true; else -> Downloads.remove(listOf(b.id)) } }) {
                when (dl?.state) { "done" -> Ic(Lu.CircleCheck, null, pal.good); null -> Ic(Lu.Download); "failed" -> Ic(Lu.RotateCw, null, pal.warn); else -> Ring(dl.fraction, 24.dp) { Box(Modifier.size(8.dp).background(pal.accent, RoundedCornerShape(2.dp))) } }
            }
            val ebooks = files.filter { it.kind != Kind.Audio }; val audio = files.filter { it.kind == Kind.Audio }
            Menu(which, if (dl != null) listOf(block(Item("Remove download", Lu.Trash2, "Your progress and notes are kept", danger = true) { Downloads.remove(listOf(b.id)) })) else listOf(Block(
                listOf(Item("Everything", Lu.Download, bytes(b.size)) { Downloads.add(listOf(b)) }) + ebooks.map { f -> Item("Only the ${f.format?.uppercase()}", Lu.BookOpen, bytes(f.size)) { Downloads.add(listOf(b), setOf(f.id)) } } + Item("Only the audiobook", Lu.Headphones, bytes(audio.sumOf { it.size })) { Downloads.add(listOf(b), audio.map { it.id }.toSet()) }))) { which = false }
        }
        Square("Collections", Modifier.weight(1f), { Ask.collections = listOf(b.id) }) { Ic(Lu.Folder) }
    }
}

/** The few facts that help to choose. Everything else is under Details. */
@Composable
private fun Figures(b: Book, d: J?) {
    val community = d?.a("communityRatings").orEmpty().maxByOrNull { it.l("ratingCount") ?: 0 }
    val seconds = b.files.filter { it.kind == Kind.Audio }.sumOf { it.seconds ?: 0.0 }; val big = T.rowBold.copy(fontSize = 19.sp)
    val cells = buildList<@Composable () -> Unit> {
        add { Figure("Your rating", { Box(Modifier.heightIn(min = 24.dp), Alignment.Center) { Stars(b.rating, 15.dp) } }, Modifier.testTag("rate").clickable(onClickLabel = "Rate") { Ask.rate = b }) }
        if (community != null && Prefs.communityRatings.value) add { Figure("Readers", { Text(trim(community.dbl("rating"), 1), style = big) }) }
        val pages = d?.i("pageCount")
        if (seconds > 0) add { Figure("Length", { Text(span((seconds * 1000).toLong()), style = big) }) } else if (pages != null) add { Figure("Pages", { Text("$pages", style = big) }) }
        d?.i("publishedYear")?.let { y -> add { Figure("Published", { Text("$y", style = big) }) } }
    }
    // With large text four words do not fit beside each other.
    val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
        val across = (maxWidth / (82.dp * scale)).toInt().coerceIn(1, cells.size).let { n -> if (n < cells.size) minOf(n, 2) else n }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { cells.chunked(across).forEach { row -> Row(Modifier.fillMaxWidth()) { row.forEach { c -> Box(Modifier.weight(1f), Alignment.TopCenter) { c() } }; repeat(across - row.size) { Spacer(Modifier.weight(1f)) } } } }
    }
}

@Composable
private fun Figure(label: String, figure: @Composable () -> Unit, modifier: Modifier = Modifier) = Column(modifier.fillMaxWidth().semantics(true) { }.padding(horizontal = 2.dp, vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    figure(); Text(label, Modifier.padding(top = 2.dp), style = T.small, color = pal.text2, textAlign = TextAlign.Center)
}

@Composable
private fun YourReadingCard(m: BookModel, b: Book, s: J?) {
    val nav = LocalNav.current
    val stats = s?.obj("stats")
    val today = LocalDate.now().toString()
    val todaySeconds = s?.a("items").orEmpty().filter { localDay(it.s("startedAt"))?.toString() == today }.sumOf { it.long("durationSeconds") }
    SectionTitle("Your reading") { CountLink("Timeline") { nav.open(timelineScreen(b.id, b)) } }
    Column(Modifier.bleed().fillMaxWidth().clickable { nav.open(timelineScreen(b.id, b)) }.padding(16.dp, 8.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.Bottom) { Text(percent(b.progress ?: 0.0), style = T.figure); if (todaySeconds > 0) Text("${spanSeconds(todaySeconds)} today", color = pal.text2) }
        Bar(((b.progress ?: 0.0) / 100).toFloat(), Modifier.padding(vertical = 10.dp), height = 6.dp)
        Text(listOfNotNull(localDay(stats?.s("firstSessionAt"))?.let { "Since ${it.monthDay()}" }, stats?.takeIf { it.int("totalSessions") > 0 }?.let { "${spanSeconds(it.long("totalSeconds"))} in ${count(it.int("totalSessions"), "session")}" }).joinToString(" · ").ifEmpty { return@Column }, style = T.small, color = pal.text2)
    }
}

@Composable
private fun ChaptersTitle(rows: List<ChapterRow>, b: Book, open: Boolean, onFold: () -> Unit) {
    val seconds = b.files.filter { it.kind == Kind.Audio }.sumOf { it.seconds ?: 0.0 }
    Row(Modifier.bleed().fillMaxWidth().clickable(onClickLabel = if (open) "Fold the chapters" else "Show the chapters", onClick = onFold).padding(horizontal = 16.dp)) { SectionTitle("Chapters") { CountText(listOfNotNull("${rows.size}", if (seconds > 0) span((seconds * 1000).toLong()) else null).joinToString(" · ")); Ic(if (open) Lu.ChevronUp else Lu.ChevronDown, null, pal.text2, 20.dp, Modifier.padding(start = 6.dp).size(20.dp)) } }
}

@Composable
private fun Chapter(i: Int, c: ChapterRow, b: Book) {
    val nav = LocalNav.current
    Rows {
        Row(Modifier.fillMaxWidth().clickable { if (c.start != null) nav.listen(b, c.start) else nav.read(b, b.readable, c.href) }.heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${i + 1}", Modifier.widthIn(min = 26.dp), style = T.small, color = pal.text2); Text(c.title, Modifier.weight(1f).padding(end = 10.dp), style = T.row.copy(fontSize = 16.sp)); Text(c.length, style = T.small, color = pal.text2)
        }
    }
}

@Composable
private fun About(text: String, d: J) {
    val nav = LocalNav.current
    var open by remember { mutableStateOf(false) }
    var long by remember { mutableStateOf(false) }
    var chips by remember { mutableStateOf(false) }
    if (text.isNotEmpty()) {
        SectionTitle("About")
        Text(text, style = T.body.copy(fontSize = 16.sp, lineHeight = 24.sp), maxLines = if (open) Int.MAX_VALUE else 4, overflow = TextOverflow.Ellipsis, onTextLayout = { if (it.hasVisualOverflow) long = true })
        if (long) TextBtn(if (open) "Show less" else "Show more") { open = !open }
    } else Gap(14.dp)
    val all = d.a("genreRefs").map { "genres" to it } + d.a("tagRefs").map { "tags" to it }
    if (all.isNotEmpty()) Chips(Modifier.padding(top = 8.dp)) {
        (if (chips) all else all.take(5)).forEach { (kind, g) -> Chip(g.str("name"), icon = if (kind == "tags") Lu.Tag else null) { nav.open(genreScreen(kind, g.int("id"), g.str("name"))) } }
        if (all.size > 5 && !chips) Chip("+${all.size - 5}") { chips = true }
    }
}

val PROVIDERS = mapOf(
    "google" to "Google Books", "goodreads" to "Goodreads", "amazon" to "Amazon", "hardcover" to "Hardcover", "openLibrary" to "Open Library", "itunes" to "Apple Books", "audible" to "Audible", "audnexus" to "AudNexus", "librofm" to "Libro.fm",
    "comicvine" to "ComicVine", "ranobedb" to "RanobeDB", "kobo" to "Kobo", "lubimyczytac" to "LubimyCzytac", "aladin" to "Aladin",
)
fun providerName(key: String) = PROVIDERS[key] ?: key.replaceFirstChar(Char::uppercase)
private val LOGOS = mapOf("itunes" to "apple-books", "openLibrary" to "openlibrary")
@Composable
fun ProviderLogo(key: String, size: Dp = 20.dp) {
    var ok by remember(key) { mutableStateOf(true) }
    if (ok) AsyncImage("file:///android_asset/provider-icons/${LOGOS[key] ?: key}.svg", null, Modifier.size(size).clip(RoundedCornerShape(4.dp)), onError = { ok = false }) else Ic(Lu.Globe, null, pal.text2, size)
}

/** The page of this book on a site: the server's link when it has one, or one made from the id. */
fun providerLink(key: String, d: J): String? = d.o("providerLinks")?.s(key) ?: d.o("providerIds")?.s(key)?.let { id ->
    when (key) {
        "goodreads" -> "https://www.goodreads.com/book/show/$id"; "google" -> "https://books.google.com/books?id=$id"; "amazon" -> "https://www.amazon.com/dp/$id"; "openLibrary" -> "https://openlibrary.org/${if (id.endsWith("W")) "works" else "books"}/$id"
        "hardcover" -> "https://hardcover.app/books/$id"; "itunes" -> "https://books.apple.com/book/id$id"; "audible" -> "https://www.audible.com/pd/$id"; "kobo" -> "https://www.kobo.com/ebook/$id"; "librofm" -> "https://libro.fm/audiobooks/$id"; "ranobedb" -> "https://ranobedb.org/book/$id"; else -> null
    }
}

fun browse(context: android.content.Context, url: String) { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { Toasts.show("No app can open this link") } }

@Composable
private fun CommunityCard(r: J, d: J) {
    val context = LocalContext.current
    val key = r.str("provider")
    val link = providerLink(key, d)
    Body {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(trim(r.dbl("rating"), 1), Modifier.widthIn(min = 40.dp), style = T.figure)
            Column(Modifier.weight(1f).padding(start = 16.dp), Arrangement.spacedBy(5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) { Stars(r.d("rating"), 14.dp); r.l("ratingCount")?.let { Text("  ${app.perigee.core.grouped(it)} ratings", style = T.small, color = pal.text2) } }
                Row(verticalAlignment = Alignment.CenterVertically) { ProviderLogo(key); Text(providerName(key), Modifier.padding(start = 7.dp), fontWeight = FontWeight.Medium) }
            }
            if (link != null) RoundBtn(Lu.ArrowUpRight, "Open on ${providerName(key)}", 36.dp, iconSize = 17.dp) { browse(context, link) }
        }
    }
}

@Composable
private fun Editions(list: List<J>, b: Book) {
    val nav = LocalNav.current
    SectionTitle("Editions") { CountText("${list.size}") }
    Rows { list.take(60).forEachIndexed { i, x -> if (i > 0) Line(); val id = x.int("id").takeIf { it > 0 } ?: x.int("bookId")
        CardRow(x.str("title", b.title), listOfNotNull(x.s("format")?.uppercase() ?: x.sl("formats").joinToString(", ").uppercase().ifEmpty { null }, x.i("publishedYear")?.toString(), x.sl("narrators").joinToString(", ").ifEmpty { null }, x.d("readingProgress")?.takeIf { it > 0 }?.let { "${percent(it)} read" }).joinToString(" · ").ifEmpty { null }, Lu.Layers2, onClick = { if (id != b.id) nav.open(bookScreen(id, null)) }) { if (id == b.id) Tag("This one") else Ic(Lu.ChevronRight, null, pal.text2, 18.dp) } } }
}

/** Books that look like this one in another format or edition. Grouped, they share one place in the library. */
@Composable
private fun EditionSuggestions(b: Book, have: Int) {
    val nav = LocalNav.current; val scope = rememberCoroutineScope()
    val found by androidx.compose.runtime.produceState(emptyList<J>(), b.id, have) { value = runCatching { Api.obj("/books/${b.id}/edition-suggestions").a("items") }.getOrDefault(emptyList()) }
    if (found.isEmpty() || have >= 10) return
    SectionTitle("Other editions")
    Rows { found.take(5).forEachIndexed { i, x -> if (i > 0) Line(); val o = Book.of(x.obj("book"))
        CardRow(o.title, listOfNotNull(o.author, o.format?.uppercase(), if (x.str("kind") == "other_format") "Another format" else "Another edition").joinToString(" · "), Lu.Layers2, onClick = { nav.open(bookScreen(o.id, o)) }) {
            TextBtn("Group") { scope.launch { try { Versions.join(b.id, o.id); Toasts.show("Grouped") } catch (e: Exception) { Toasts.show(e.say()) } } }
        }
    } }
}

@Composable
private fun FilesTitle(n: Int, writable: Boolean, onAdd: () -> Unit) {
    SectionTitle("Files") { if (Session.can("library_upload") && writable) TextBtn("Add file", icon = Lu.FilePlus, onClick = onAdd) }
    if (n == 0) Rows { Text("This book has no files.", Modifier.padding(16.dp), color = pal.text2) }
}

@Composable
private fun FileRow(i: Int, f: BookFile, b: Book) {
    val stored = Downloads.all.nowState()[b.id]
    Rows {
        if (i > 0) Line()
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 11.dp, bottom = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) { Tag(if (f.overlay) "READ-ALONG" else f.format.orEmpty().uppercase(), formatColour(if (f.overlay) "read-along" else f.format)); Text("  " + bytes(f.size) + (f.seconds?.let { " · " + span((it * 1000).toLong()) } ?: ""), style = T.small, color = pal.text2) }
                Text(middle(f.name.orEmpty()), style = T.small, maxLines = 1)
            }
            val here = stored?.files?.contains(f.id) == true
            if (Session.can("library_download")) if (here && stored?.stored == true) Box(Modifier.size(48.dp), Alignment.Center) { Ic(Lu.CircleCheck, "On this phone", pal.good, 21.dp) } else if (here) Box(Modifier.size(48.dp), Alignment.Center) { Ring(stored?.fraction ?: 0f, 22.dp) } else IconBtn(Lu.Download, "Download ${f.format}", size = 21.dp) { Downloads.add(listOf(b), (stored?.files.orEmpty() + f.id)) }
        }
    }
}

/** An ebook without its audiobook, or the other way round. */
@Composable
private fun Missing(b: Book) {
    val nav = LocalNav.current
    Rows {
        for ((missing, kind, icon) in listOf(Triple(b.readable == null, "ebook", Lu.Book), Triple(!b.hasAudio && b.primary?.kind != Kind.Comic, "audiobook", Lu.Headphones))) if (missing) {
            Line()
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), Arrangement.spacedBy(5.dp)) { Tag(kind.replaceFirstChar(Char::uppercase), pal.text2, icon, filled = false); Text("Not in this book yet", style = T.small, color = pal.text2) }
                QuietBtn("Request") { nav.open(requestsScreen(title = b.title, author = b.authors.firstOrNull(), kind = kind, forBook = b)) }
            }
        }
    }
}

@Composable
private fun Details(d: J, b: Book) {
    val audio = d.o("audioMetadata"); val comic = d.o("comicMetadata")
    val rows = listOf(
        "Publisher" to d.s("publisher"), "Edition" to d.s("editionName"), "Pages" to d.i("pageCount")?.toString(), "Language" to languageName(d.s("language")), "First published" to d.i("originalPublishedYear")?.toString(), "ISBN" to (d.s("isbn13") ?: d.s("isbn10")),
        "Narrators" to audio?.a("narrators")?.joinToString(", ") { it.str("name") }, "Abridged" to if (audio?.b("abridged") == true) "Yes" else null, "Issue" to comic?.s("issueNumber"), "Volume" to comic?.s("volumeName"), "Story arcs" to comic?.sl("storyArcs")?.joinToString(", "), "Pencils" to comic?.sl("pencillers")?.joinToString(", "), "Inks" to comic?.sl("inkers")?.joinToString(", "),
        "Colours" to comic?.sl("colorists")?.joinToString(", "), "Letters" to comic?.sl("letterers")?.joinToString(", "), "Cover art" to comic?.sl("coverArtists")?.joinToString(", "), "Characters" to comic?.sl("characters")?.joinToString(", "), "Teams" to comic?.sl("teams")?.joinToString(", "), "Locations" to comic?.sl("locations")?.joinToString(", "),
        "Library" to d.s("libraryName"), "Added" to localDay(d.s("addedAt"))?.monthDayYear(), "File" to b.primary?.name,
    ) + d.a("customMetadata").take(100).map { c -> (c.s("label") ?: c.s("name") ?: "Field") to c["value"]?.let { v -> (v as? kotlinx.serialization.json.JsonPrimitive)?.content?.takeIf { it != "null" } } }
    SectionTitle("Details")
    Rows { rows.filter { !it.second.isNullOrBlank() }.forEachIndexed { i, (k, v) -> if (i > 0) Line(); Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp)) { Text(k, Modifier.width(128.dp), style = T.small, color = pal.text2); Text(v!!, Modifier.weight(1f), style = T.body) } } }
}

@Composable
private fun Review(d: J, onEdit: () -> Unit) {
    SectionTitle("My review")
    Column(Modifier.bleed().fillMaxWidth().clickable(onClickLabel = "Edit", onClick = onEdit).padding(16.dp, 6.dp)) { Text(d.str("personalNote"), style = T.body.copy(fontSize = 16.sp, lineHeight = 24.sp)) }
}

@Composable
private fun ReviewSheet(note: String?, b: Book, onClose: () -> Unit) {
        var text by remember { mutableStateOf(note.orEmpty()) }
        Sheet(onClose, "My review", left = { c -> TextBtn("Cancel", onClick = c) }, right = { c -> SheetAction("Save", text.trim() != note.orEmpty() && text.length <= 10_000) { Books.note(b.id, text.trim().ifEmpty { null }); c() } }) {
            TextArea(text, { text = it }, "What did you think?", lines = 9, autoFocus = true)
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), Arrangement.SpaceBetween) { Text("Only you can see this.", style = T.small, color = pal.text2); Text("${text.length} / 10,000", style = T.small, color = if (text.length > 10_000) pal.warn else pal.text2) }
        }
}
