package app.perigee.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import app.perigee.ui.kit.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.perigee.core.Bus
import app.perigee.core.Event
import app.perigee.core.J
import app.perigee.core.Prefs
import app.perigee.core.Toasts
import app.perigee.core.a
import app.perigee.core.count
import app.perigee.core.has
import app.perigee.core.i
import app.perigee.core.il
import app.perigee.core.int
import app.perigee.core.o
import app.perigee.core.s
import app.perigee.core.say
import app.perigee.core.sl
import app.perigee.core.str
import app.perigee.core.toggle
import app.perigee.data.Book
import app.perigee.data.Books
import app.perigee.data.Filters
import app.perigee.data.Sort
import app.perigee.net.Api
import app.perigee.net.FromCache
import app.perigee.net.Session
import app.perigee.ui.Ask
import app.perigee.ui.Entry
import app.perigee.ui.Loader
import app.perigee.ui.LocalNav
import app.perigee.ui.Lu
import app.perigee.ui.Screen
import app.perigee.ui.ShelfBook
import app.perigee.ui.Tab
import app.perigee.ui.kit.*
import app.perigee.ui.statusBlocks
import app.perigee.ui.theme.T
import app.perigee.ui.theme.pal
import app.perigee.work.Downloads
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

val SORTS = listOf("addedAt" to "Date added", "title" to "Title", "author" to "Author", "series" to "Series", "publishedYear" to "Year", "rating" to "Rating", "readProgress" to "Progress", "lastReadAt" to "Recently read")
fun sortName(field: String) = (SORTS + ("seriesIndex" to "Series number")).firstOrNull { it.first == field }?.second ?: "Default order"

/** Books that arrive a page at a time while the user scrolls. */
class Shelf(private val scope: CoroutineScope, private val path: () -> String, private val sort: () -> Sort?, private val collapse: () -> Boolean = { false }, private val base: List<J> = emptyList()) {
    val books = mutableStateListOf<Book>()
    var total by mutableIntStateOf(-1); private set
    var busy by mutableStateOf(false); private set
    var error by mutableStateOf<Throwable?>(null); private set
    var filters by mutableStateOf(Filters())
    var q by mutableStateOf("")
    private var job: Job? = null
    private var page = 0

    init {
        reload(first = true)
        scope.launch { Bus.events.collect { if (it is Event.Books || it is Event.Progress || it == Event.Resume) { delay(150); reload(keep = true) } } }
    }

    private fun body(p: Int, size: Int = Books.PAGE) = Books.body(p, sort(), base + filters.rules(), q, size, collapse())

    fun reload(first: Boolean = false, keep: Boolean = false) {
        job?.cancel()
        job = scope.launch {
            busy = true
            try {
                if (first || total < 0) runCatching { withContext(FromCache()) { Books.page(path(), body(0)) } }.onSuccess { if (books.isEmpty()) { books += it.items; total = it.total } }
                // Refreshing keeps as many books as were on screen, so the place in the list is not lost.
                val pages = if (keep) (books.size / Books.PAGE).coerceAtLeast(1) else 1
                val fresh = ArrayList<Book>()
                var t = 0
                for (p in 0 until pages) { val r = Books.page(path(), body(p)); fresh += r.items; t = r.total; if (r.items.size < Books.PAGE) break }
                page = (fresh.size - 1).coerceAtLeast(0) / Books.PAGE
                val shown = books.toList()
                if (withContext(kotlinx.coroutines.Dispatchers.Default) { fresh != shown }) { books.clear(); books += fresh.distinctBy { it.id } }
                total = t
                error = null
            } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e } finally { busy = false }
        }
    }

    fun more() {
        if (busy || books.size >= total || error != null) return
        job = scope.launch {
            busy = true
            try { val r = Books.page(path(), body(page + 1)); page++; val have = books.mapTo(HashSet()) { it.id }; books += r.items.filter { it.id !in have }; total = r.total } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e } finally { busy = false }
        }
    }

    /** Select mode: null when off. */
    var picked by mutableStateOf<Set<Int>?>(null)
    fun pick(id: Int) { val p = picked ?: return; picked = if (id in p) p - id else p + id }
}

/** A page of what the Library shows when it opens. */
suspend fun libraryFirst(page: Int = 0): List<Book> = Books.page(Prefs.libraryId.value.let { if (it > 0) "/libraries/$it/books" else "/books/query" }, Books.body(page, Sort(Prefs.libSort.value, Prefs.libDir.value), collapse = Prefs.libGroup.value)).items

class LibraryModel(val e: Entry) {
    var library by mutableIntStateOf(Prefs.libraryId.value)
    val shelf = Shelf(e.scope, { if (library > 0) "/libraries/$library/books" else "/books/query" }, { Sort(Prefs.libSort.value, Prefs.libDir.value) }, { Prefs.libGroup.value })
    val libraries = Loader(e.scope, { it is Event.Books || it == Event.Resume }) { Books.libraries() }
    var searching by mutableStateOf(false)
}

fun libraryScreen(): Screen = Screen("library") { e -> LibraryTab(e.hold { LibraryModel(e) }) }

val VIEWS = listOf(Triple("books", "Books", Lu.Library), Triple("series", "Series", Lu.Layers), Triple("authors", "Authors", Lu.UserRound), Triple("genres", "Genres", Lu.Theater), Triple("shelves", "Shelves", Lu.Archive))

@Composable
private fun LibraryTab(m: LibraryModel) {
    val view = Prefs.libraryView.now()
    val shelf = m.shelf
    val libs = m.libraries.data.orEmpty()
    if (shelf.picked != null && view == "books") return SelectPage(shelf)
    var menu by remember { mutableStateOf(false) }
    val name = if (m.library > 0) libs.firstOrNull { it.int("id") == m.library }?.str("name") ?: "Library" else if (libs.size == 1) libs[0].str("name") else "All books"
    val title: @Composable RowScope.() -> Unit = {
        val v = VIEWS.first { it.first == view }
        Box(Modifier.weight(1f)) {
            Row(Modifier.testTag("library-views").clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = "Change view") { menu = true }.padding(vertical = 8.dp, horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Ic(v.third, null, size = 21.dp); Text(if (view == "books" && libs.size > 1) name else v.second, Modifier.padding(horizontal = 9.dp).weight(1f, false), style = T.page, maxLines = 1, overflow = TextOverflow.Ellipsis); Ic(Lu.ChevronDown, null, pal.text2, 19.dp)
            }
            val pick = { id: Int -> m.library = id; Prefs.libraryId.value = id; Prefs.libraryView.value = "books"; shelf.filters = Filters(); shelf.reload() }
            Menu(menu, listOfNotNull(
                if (libs.size > 1) Block(listOf(Item("All books", Lu.Library, count(libs.sumOf { it.int("bookCount") }, "book"), checked = view == "books" && m.library == 0) { pick(0) }) + libs.map { l -> Item(l.str("name"), Lu.BookCopy, count(l.int("bookCount"), "book"), checked = view == "books" && m.library == l.int("id")) { pick(l.int("id")) } }) else null,
                Block(VIEWS.filter { it.first != "books" || libs.size <= 1 }.map { (id, n, icon) -> Item(n, icon, checked = id == view) { Prefs.libraryView.value = id } }),
            )) { menu = false }
        }
    }
    when (view) {
        "series" -> SeriesView(m.e, title)
        "authors" -> AuthorsView(m.e, title)
        "genres" -> GenresPage(m.e, title, null)
        "shelves" -> ShelvesView(m.e, title)
        else -> BooksPage(shelf, null, name, Tab.Library, m.searching, { m.searching = it; if (!it && shelf.q.isNotEmpty()) { shelf.q = ""; shelf.reload() } }, title, null, library = true)
    }
}

/** A page of covers or cards with search, filters, sorting and select mode. Every shelf in the app uses it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BooksPage(
    shelf: Shelf, onBack: (() -> Unit)?, name: String, tab: Tab? = null, searching: Boolean, onSearching: (Boolean) -> Unit, titleContent: (@Composable RowScope.() -> Unit)? = null, title: String? = null, library: Boolean = false,
    sortPref: Pair<app.perigee.core.Pref<String>, app.perigee.core.Pref<String>>? = Prefs.libSort to Prefs.libDir, sortOptions: List<Pair<String, String>> = SORTS, extraMenu: List<Block> = emptyList(), head: @Composable (() -> Unit)? = null, emptyText: String? = null,
) {
    val nav = LocalNav.current
    val grid = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    if (tab != null) LaunchedEffect(nav.again[tab]) { if ((nav.again[tab] ?: 0) > 0) grid.animateScrollToItem(0) }
    var filter by remember { mutableStateOf(false) }
    var sorting by remember { mutableStateOf(false) }
    val asList = Prefs.libLayout.now() == "list"
    val columns = Prefs.libColumns.now()
    val scrolled by remember { derivedStateOf { grid.firstVisibleItemIndex > 0 || grid.firstVisibleItemScrollOffset > 8 } }
    val field = sortPref?.first?.now(); sortPref?.second?.now()
    LaunchedEffect(grid) { snapshotFlow { (grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) to shelf.books.size }.collect { (last, have) -> if (last >= have - 18) shelf.more() } }
    Box(Modifier.fillMaxSize()) {
        Backdrop()
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.background(if (scrolled) pal.card else androidx.compose.ui.graphics.Color.Transparent)) {
                TopBar(title, onBack, titleContent = titleContent) {
                    IconBtn(Lu.Search, "Search here") { onSearching(!searching) }
                    Box { IconBtn(Lu.ListFilter, "Filter", tint = if (shelf.filters.count > 0) pal.accent else pal.text) { filter = true }; if (shelf.filters.count > 0) Badge(shelf.filters.count) }
                    MenuBtn(Lu.EllipsisVertical, "More", extraMenu + listOf(
                        block(Item("Select books", Lu.CircleCheck, enabled = shelf.books.isNotEmpty()) { shelf.picked = emptySet() }, if (library && Session.can("library_upload")) Item("Upload books", Lu.FileUp) { nav.open(uploadsScreen(emptyList())) } else null),
                        block(Item("Grid", Lu.LayoutGrid, checked = !asList, stay = true) { Prefs.libLayout.value = "grid" }, Item("List", Lu.List, checked = asList, stay = true) { Prefs.libLayout.value = "list" }),
                    ) + (if (asList) emptyList() else listOf(
                        block(Item("2 columns", Lu.Columns2, checked = columns == 2, stay = true) { Prefs.libColumns.value = 2 }, Item("3 columns", Lu.Columns3, checked = columns == 3, stay = true) { Prefs.libColumns.value = 3 }),
                    )) + listOf(
                        block(Item("Show titles", Lu.Type, toggle = Prefs.libTitles.now()) { Prefs.libTitles.toggle() }, Item("Show authors", Lu.UserRound, toggle = Prefs.libAuthors.now()) { Prefs.libAuthors.toggle() }, if (library) Item("Group series", Lu.Layers, toggle = Prefs.libGroup.now()) { Prefs.libGroup.toggle(); shelf.reload() } else null),
                    ) + (if (sortPref != null) listOf(block(Item("Sort: ${sortName(field.orEmpty())}", Lu.ArrowUpDown) { sorting = true })) else emptyList()))
                }
                if (searching) {
                    LaunchedEffect(shelf.q) { delay(280); shelf.reload() }
                    SearchBox(shelf.q, { shelf.q = it }, "Search in $name", Modifier.padding(horizontal = 16.dp, vertical = 4.dp), autoFocus = true)
                    Back { onSearching(false) }
                }
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 10.dp).heightIn(min = 46.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(name, Modifier.weight(1f, false), style = T.body.copy(fontWeight = FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis); Spacer(Modifier.width(9.dp)); Text(if (shelf.total >= 0) count(shelf.total, "book") else "", style = T.small, color = pal.text2, maxLines = 1)
                    Spacer(Modifier.weight(1f)); if (sortPref != null) TextBtn(sortName(field.orEmpty()), icon = Lu.ArrowUpDown) { sorting = true }
                }
            }
            OfflineNote()
            PullToRefreshBox(false, { shelf.reload() }, Modifier.weight(1f)) {
                LazyVerticalGrid(GridCells.Fixed(if (asList) 1 else columns.let { c -> val wide = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp; if (wide > 600) (wide / if (c == 2) 210 else 150).coerceAtLeast(c) else c }), Modifier.fillMaxSize(), grid, PaddingValues(16.dp, 6.dp, 16.dp, LocalBottomRoom.current + 28.dp), verticalArrangement = Arrangement.spacedBy(if (asList) 10.dp else 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (head != null) item(span = { GridItemSpan(maxLineSpan) }) { head() }
                    if (shelf.books.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                        when {
                            shelf.error != null -> Failed(shelf.error!!.say()) { shelf.reload() }
                            shelf.total < 0 -> Loading()
                            shelf.filters.count > 0 || shelf.q.isNotBlank() -> Empty(Lu.Search, "No books match", "Try fewer filters or other words.", action = if (shelf.filters.count > 0) "Clear filters" else null) { shelf.filters = Filters(); shelf.reload() }
                            else -> Empty(Lu.BookOpen, "No books here yet", emptyText ?: "Books you add on the web or in Uploads show up here.")
                        }
                    }
                    items(shelf.books, { it.id }) { b -> if (asList) ListBook(b, null) { shelf.picked = setOf(b.id) } else ShelfBook(b, Modifier.animateItem(), Prefs.libTitles.now(), Prefs.libAuthors.now(), onSelect = { shelf.picked = setOf(b.id) }) }
                    if (shelf.busy && shelf.books.isNotEmpty() && shelf.books.size < shelf.total) item(span = { GridItemSpan(maxLineSpan) }) { Box(Modifier.fillMaxWidth().padding(16.dp), Alignment.Center) { Blob(28.dp) } }
                }
            }
        }
    }
    if (filter) FilterSheet(shelf.filters, { filter = false }) { shelf.filters = it; shelf.reload(); scope.launch { grid.scrollToItem(0) } }
    if (sorting && sortPref != null) SortSheet(sortOptions, sortPref.first.now(), sortPref.second.now(), { sorting = false }) { f, d -> sortPref.first.value = f; sortPref.second.value = d; shelf.reload(); scope.launch { grid.scrollToItem(0) } }
}

@Composable
fun BoxScope.Badge(n: Int) = Box(Modifier.align(Alignment.TopEnd).offset((-4).dp, 5.dp).size(17.dp).background(pal.accent, Pill), Alignment.Center) { Text("$n", style = T.tiny.copy(fontWeight = FontWeight.Bold, fontSize = 10.sp), color = pal.onAccent) }

@Composable
private fun ListBook(b: Book, picked: Boolean?, onPick: () -> Unit) {
    val nav = LocalNav.current
    var menu by remember { mutableStateOf(false) }
    Box {
        BookRowCard(b, line = null, series = true, picked = picked, onLong = if (picked == null) ({ menu = true }) else null) { if (picked != null) onPick() else nav.open(if (b.stack > 1 && b.seriesId != null) seriesScreen(b.seriesId, b.series.orEmpty()) else bookScreen(b.id, b)) }
        if (menu) Menu(true, app.perigee.ui.bookMenu(nav, b, onPick)) { menu = false }
    }
}

@Composable
fun SortSheet(options: List<Pair<String, String>>, field: String, dir: String, onClose: () -> Unit, onChange: (String, String) -> Unit) = Sheet(onClose, "Sort") {
    GroupLabel("Sort by"); Card { options.forEachIndexed { i, (id, n) -> if (i > 0) Line(); CheckRow(n, id == field) { onChange(id, dir) } } }
    GroupLabel("Direction"); Segmented(listOf(Seg("asc", "Ascending"), Seg("desc", "Descending")), dir) { onChange(field, it) }
}

/** Choosing several books at once. */
@Composable
fun SelectFor(shelf: Shelf) = SelectPage(shelf)

@Composable
private fun SelectPage(shelf: Shelf) {
    val picked = shelf.picked.orEmpty()
    val asList = Prefs.libLayout.now() == "list"
    val scope = rememberCoroutineScope()
    val grid = rememberLazyGridState()
    var more by remember { mutableStateOf<String?>(null) }
    Back { shelf.picked = null }
    LaunchedEffect(grid) { snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.collect { if (it >= shelf.books.size - 12) shelf.more() } }
    val chosen = shelf.books.filter { it.id in picked }
    fun bulk(done: String, work: suspend () -> Unit) = scope.launch { try { work(); Toasts.show(done); Bus.send(Event.Books(picked)); shelf.picked = null } catch (e: Exception) { Toasts.show(e.say()) } }
    Box(Modifier.fillMaxSize()) {
        Backdrop()
        Column(Modifier.fillMaxSize()) {
            TopBar("${picked.size} selected", { shelf.picked = null }, close = true) {
                val edit = Session.can("library_edit_metadata")
                MenuBtn(Lu.EllipsisVertical, "More", listOf(
                    block(Item("Select loaded", Lu.ListTree) { shelf.picked = shelf.books.map { it.id }.toSet() }),
                    block(Item("Set rating", Lu.Star, enabled = picked.isNotEmpty()) { more = "rate" }, if (edit) Item("Add tags", Lu.Tag, enabled = picked.isNotEmpty()) { more = "tags" } else null, if (edit) Item("Refresh from providers", Lu.RefreshCw, enabled = picked.isNotEmpty()) { bulk("Refreshing ${count(picked.size, "book")}") { Api.post("/books/bulk-refresh-metadata", app.perigee.core.jo("bookIds" to picked.toList())) } } else null,
                        if (edit) Item("Group as editions", Lu.Layers2, enabled = picked.size in 2..10) { bulk("Grouped") { Api.post("/books/links", app.perigee.core.jo("bookIds" to picked.toList())) } } else null),
                    block(if (Session.can("library_delete_books")) Item("Delete", Lu.Trash2, danger = true, enabled = picked.isNotEmpty()) { more = "delete" } else null),
                ).filter { it.items.isNotEmpty() })
            }
            LazyVerticalGrid(GridCells.Fixed(if (asList) 1 else Prefs.libColumns.now()), Modifier.fillMaxSize(), grid, PaddingValues(16.dp, 6.dp, 16.dp, LocalBottomRoom.current + 90.dp), verticalArrangement = Arrangement.spacedBy(if (asList) 10.dp else 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                items(shelf.books, { it.id }) { b -> if (asList) ListBook(b, b.id in picked) { shelf.pick(b.id) } else ShelfBook(b, titles = Prefs.libTitles.now(), authors = Prefs.libAuthors.now(), picked = b.id in picked) { shelf.pick(b.id) } }
            }
        }
        var status by remember { mutableStateOf(false) }
        Row(Modifier.align(Alignment.BottomCenter).padding(bottom = LocalBottomRoom.current + 12.dp, start = 16.dp, end = 16.dp).clip(Pill).background(pal.quiet).border(1.dp, pal.line, Pill).padding(horizontal = 8.dp, vertical = 4.dp)) {
            val on = picked.isNotEmpty()
            TextBtn("Offline", icon = Lu.Download, enabled = on, color = pal.text) { Downloads.add(chosen); shelf.picked = null }
            TextBtn("Collection", icon = Lu.FolderPlus, enabled = on, color = pal.text) { Ask.collections = picked.toList() }
            Box { TextBtn("Status", icon = Lu.Bookmark, enabled = on, color = pal.text) { status = true }; Menu(status, statusBlocks(null) { s -> bulk(count(picked.size, "book") + " set to ${s.label}") { Books.setStatuses(picked, s) } }) { status = false } }
        }
    }
    when (more) {
        "rate" -> app.perigee.ui.RatingDialog(null, { more = null }) { v -> more = null; bulk("Rated ${count(picked.size, "book")}") { Api.post("/books/bulk-set-rating", app.perigee.core.jo("bookIds" to picked.toList(), "rating" to v)) } }
        "tags" -> AskText("Add tags", "", "Tags, separated by commas", "Add", { more = null }) { t -> bulk("Tags added") { Api.post("/books/bulk-update-tags", app.perigee.core.jo("bookIds" to picked.toList(), "mode" to "add", "tags" to t.split(',').map { it.trim() }.filter { it.isNotEmpty() })) } }
        "delete" -> Confirm("Delete ${count(picked.size, "book")}?", "This removes the books and their files from the server for everyone.", "Delete", onClose = { more = null }) { bulk("Deleted") { Books.delete(picked); Downloads.remove(picked) } }
    }
}

// Filters

private val FORMATS = listOf("read-along" to "Read-along", "epub" to "EPUB", "pdf" to "PDF", "mobi" to "MOBI", "azw3" to "AZW3", "cbz" to "CBZ")

@Composable
fun FilterSheet(value: Filters, onClose: () -> Unit, onApply: (Filters) -> Unit) {
    var f by remember { mutableStateOf(value) }
    var refine by remember { mutableStateOf<String?>(null) }
    var languages by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(Unit) { runCatching { languages = Books.names("languages", "") } }
    Sheet(onClose, "Filter", tall = true, right = null, footer = {
        Row(Modifier.fillMaxWidth().background(pal.card).padding(horizontal = 14.dp, vertical = 10.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            TextBtn("Clear all", enabled = f.count > 0) { f = Filters() }
            PrimaryBtn("Show results") { onApply(f); onClose() }
        }
    }) {
        GroupLabel("Status"); Chips { app.perigee.ui.STATUS_ORDER.forEach { s -> Chip(s.label, s.key in f.statuses, statusIcon(s)) { f = f.copy(statuses = f.statuses.flip(s.key)) } } }
        GroupLabel("Format"); Chips { FORMATS.forEach { (id, n) -> Chip(n, id in f.formats) { f = f.copy(formats = f.formats.flip(id)) } } }
        Gap(14.dp); Card { ToggleRow("Has audio", f.audio, icon = Lu.Headphones) { f = f.copy(audio = it) } }
        if (languages.isNotEmpty()) { GroupLabel("Language"); Chips { languages.forEach { l -> Chip(app.perigee.core.languageName(l) ?: l, l in f.languages) { f = f.copy(languages = f.languages.flip(l)) } } } }
        GroupLabel("Minimum rating"); Segmented((0..5).map { Seg(it, if (it == 0) "Any" else "$it+") }, f.rating) { f = f.copy(rating = it) }
        GroupLabel("Refine")
        Card {
            listOf("authors" to f.authors, "genres" to f.genres, "tags" to f.tags, "series" to f.series).forEachIndexed { i, (kind, set) -> if (i > 0) Line(); LinkRow(kind.replaceFirstChar(Char::uppercase), value = set.joinToString(", ").ifEmpty { "Any" }) { refine = kind } }
        }
    }
    refine?.let { kind ->
        val now = when (kind) { "authors" -> f.authors; "genres" -> f.genres; "tags" -> f.tags; else -> f.series }
        PickNames(kind, now, { refine = null }) { set -> f = when (kind) { "authors" -> f.copy(authors = set); "genres" -> f.copy(genres = set); "tags" -> f.copy(tags = set); else -> f.copy(series = set) } }
    }
}

fun Set<String>.flip(x: String) = if (x in this) this - x else this + x

/** A searchable list of names the server knows, several choices. */
@Composable
fun PickNames(kind: String, value: Set<String>, onClose: () -> Unit, onChange: (Set<String>) -> Unit) {
    var q by remember { mutableStateOf("") }
    var names by remember { mutableStateOf<List<String>?>(null) }
    var now by remember { mutableStateOf(value) }
    LaunchedEffect(q) { delay(if (q.isEmpty()) 0 else 220); names = runCatching { Books.names(kind, q) }.getOrDefault(emptyList()) }
    Sheet(onClose, kind.replaceFirstChar(Char::uppercase), if (now.isEmpty()) "Any" else "${now.size} chosen", tall = true, scroll = false, left = { TextBtn("Clear", enabled = now.isNotEmpty()) { now = emptySet(); onChange(now) } }) {
        SearchBox(q, { q = it }, "Search ${kind}", Modifier.padding(bottom = 10.dp))
        val list = (if (q.isEmpty()) now.toList() else emptyList()) + names.orEmpty().filter { q.isNotEmpty() || it !in now }
        androidx.compose.foundation.lazy.LazyColumn(Modifier.weight(1f)) {
            if (names != null && list.isEmpty()) item { Empty(Lu.Search, "Nothing found") }
            items(list.size) { i -> val n = list[i]; CheckRow(n, n in now) { now = now.flip(n); onChange(now) } }
        }
    }
}

// Series

private fun parts(v: String) = v.split(':').let { it[0] to it.getOrElse(1) { "asc" } }

@Composable
private fun SeriesView(e: Entry, title: @Composable RowScope.() -> Unit) {
    val nav = LocalNav.current
    val m = e.hold("series") { Paged(e.scope) { p, q -> val (s, d) = parts(Prefs.seriesSort.value); Api.obj("/series", "page" to p, "size" to 60, "sort" to s, "order" to d, "q" to q.ifBlank { null }) } }
    PagedGrid(m, title, "series", "series", 2, listOf("name" to "Name", "bookCount" to "Number of books", "lastAddedAt" to "Date added", "readProgress" to "Progress"), Prefs.seriesSort) { s ->
        Card(Modifier.clickable { nav.open(seriesScreen(s.int("id"), s.str("name"))) }, PaddingValues(11.dp)) {
            CoverStack(s, Modifier.fillMaxWidth())
            Text(s.str("name"), Modifier.padding(top = 10.dp), style = T.rowBold.copy(fontSize = 15.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(s.sl("authors").joinToString(", ").ifEmpty { "Unknown author" }, style = T.small, color = pal.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${s.int("readCount")} of ${s.int("bookCount")} read", Modifier.padding(top = 6.dp, bottom = 6.dp), style = T.small, color = pal.text2)
            Bar(if (s.int("bookCount") > 0) s.int("readCount").toFloat() / s.int("bookCount") else 0f)
        }
    }
}

@Composable
fun CoverStack(s: J, modifier: Modifier = Modifier) {
    val ids = s.il("coverBookIds").take(3)
    val versions = s.o("coverVersionByBookId")
    Box(modifier.aspectRatio(1.05f), Alignment.Center) {
        ids.indices.reversed().forEach { i ->
            val n = i - (ids.size - 1) / 2f
            Box(Modifier.fillMaxHeight(if (i == 0) .96f else .84f).aspectRatio(2f / 3f).offset(x = if (ids.size == 1) 0.dp else (n * 34).dp)) { Cover(Book.light(ids[i], s.str("name"), s.sl("authors"), versions?.s("${ids[i]}"), true), Modifier.fillMaxSize(), badges = false, corner = 7.dp) }
        }
        if (ids.isEmpty()) Ic(Lu.Layers, null, pal.text2, 40.dp)
    }
}

/** Series, authors and other things the server lists in pages. */
class Paged(private val scope: CoroutineScope, private val load: suspend (page: Int, q: String) -> J) {
    val items = mutableStateListOf<J>()
    var total by mutableIntStateOf(-1); private set
    var info by mutableStateOf<J?>(null); private set
    var error by mutableStateOf<Throwable?>(null); private set
    var busy by mutableStateOf(false); private set
    var q by mutableStateOf("")
    var searching by mutableStateOf(false)
    private var page = 0
    private var job: Job? = null
    init { reload(true); scope.launch { Bus.events.collect { if (it is Event.Books || it == Event.Resume) reload() } } }
    fun reload(first: Boolean = false) {
        job?.cancel()
        job = scope.launch {
            busy = true
            try {
                if (first || total < 0) runCatching { withContext(FromCache()) { load(0, q) } }.onSuccess { if (items.isEmpty()) { items += it.a("items"); total = it.int("total") } }
                val r = load(0, q); page = 0; items.clear(); items += r.a("items"); total = r.int("total"); info = r; error = null
            } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e } finally { busy = false }
        }
    }
    fun more() { if (busy || items.size >= total || error != null) return; job = scope.launch { busy = true; try { val r = load(page + 1, q); page++; items += r.a("items") } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e } finally { busy = false } } }
}

@Composable
private fun PagedGrid(m: Paged, title: @Composable RowScope.() -> Unit, one: String, many: String, columns: Int, sorts: List<Pair<String, String>>, pref: app.perigee.core.Pref<String>, cell: @Composable (J) -> Unit) {
    val grid = rememberLazyGridState()
    var sorting by remember { mutableStateOf(false) }
    LaunchedEffect(grid) { snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.collect { if (it >= m.items.size - 12) m.more() } }
    val scrolled by remember { derivedStateOf { grid.firstVisibleItemIndex > 0 || grid.firstVisibleItemScrollOffset > 8 } }
    Box(Modifier.fillMaxSize()) {
        Backdrop()
        Column(Modifier.fillMaxSize()) {
            TopBar(null, titleContent = title, solid = scrolled) {
                IconBtn(Lu.Search, "Search here") { m.searching = !m.searching; if (!m.searching && m.q.isNotEmpty()) { m.q = ""; m.reload() } }
                MenuBtn(Lu.EllipsisVertical, "More", listOf(block(Item("Sort: ${sorts.firstOrNull { it.first == parts(pref.now()).first }?.second}", Lu.ArrowUpDown) { sorting = true })))
            }
            if (m.searching) { LaunchedEffect(m.q) { delay(260); m.reload() }; SearchBox(m.q, { m.q = it }, "Search $many", Modifier.padding(horizontal = 16.dp, vertical = 4.dp), autoFocus = true); Back { m.searching = false; if (m.q.isNotEmpty()) { m.q = ""; m.reload() } } }
            Text(if (m.total >= 0) count(m.total, one, many) else "", Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = T.small, color = pal.text2)
            LazyVerticalGrid(GridCells.Fixed(androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.let { if (it > 600) (it / 200).coerceAtLeast(columns) else columns }), Modifier.fillMaxSize(), grid, PaddingValues(16.dp, 4.dp, 16.dp, LocalBottomRoom.current + 28.dp), verticalArrangement = Arrangement.spacedBy(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (m.items.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { when { m.error != null -> Failed(m.error!!.say()) { m.reload() }; m.total < 0 -> Loading(); else -> Empty(Lu.Layers, "No $many", if (m.q.isBlank()) "They show up here once your books carry them." else "Nothing matched \"${m.q}\".") } }
                items(m.items) { cell(it) }
            }
        }
    }
    if (sorting) { val (f, d) = parts(pref.now()); SortSheet(sorts, f, d, { sorting = false }) { a, b -> pref.value = "$a:$b"; m.reload() } }
}

@Composable
private fun AuthorsView(e: Entry, title: @Composable RowScope.() -> Unit) {
    val nav = LocalNav.current
    val m = e.hold("authors") { Paged(e.scope) { p, q -> val (s, d) = parts(Prefs.authorSort.value); Api.obj("/authors", "page" to p, "size" to 60, "sort" to s, "order" to d, "q" to q.ifBlank { null }) } }
    PagedGrid(m, title, "author", "authors", 3, listOf("name" to "Name", "sortName" to "Last name", "bookCount" to "Number of books", "lastAddedAt" to "Date added"), Prefs.authorSort) { a ->
        Column(Modifier.clip(RoundedCornerShape(14.dp)).clickable { nav.open(authorScreen(a.int("id"), a.str("name"))) }) {
            AuthorPicture(a.int("id"), a.str("name"), a.has("imageUrl"), Modifier.fillMaxWidth().aspectRatio(.86f))
            Text(a.str("name"), Modifier.padding(top = 7.dp), style = T.small.copy(fontWeight = FontWeight.SemiBold, fontSize = 14.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(count(a.int("bookCount"), "book"), style = T.small, color = pal.text2)
        }
    }
}

// Genres and tags

class GenreModel(e: Entry) {
    var kind by mutableStateOf("genres")
    val items = mutableStateListOf<J>()
    var totals by mutableStateOf<Pair<Int, Int>?>(null)
    var error by mutableStateOf<Throwable?>(null)
    var q by mutableStateOf("")
    var searching by mutableStateOf(false)
    var loaded by mutableStateOf(false)
    private val scope = e.scope
    private var job: Job? = null
    init { reload() }
    fun reload() {
        job?.cancel()
        job = scope.launch {
            val (s, d) = parts(Prefs.genreSort.value)
            try {
                val all = ArrayList<J>()
                var p = 0
                while (true) {
                    val r = Api.obj("/$kind", "page" to p, "size" to 200, "sort" to s, "order" to d, "q" to q.ifBlank { null })
                    all += r.a("items"); r.o("totals")?.let { totals = it.int("genre") to it.int("tag") }
                    if (all.size >= r.int("total") || r.a("items").isEmpty() || ++p > 25) break
                }
                items.clear(); items += all; loaded = true; error = null
            } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e }
        }
    }
}

fun genresScreen(): Screen = Screen("genres") { e -> val nav = LocalNav.current; GenresPage(e, null) { nav.back() } }

private fun letter(name: String) = name.firstOrNull()?.uppercaseChar()?.let { java.text.Normalizer.normalize("$it", java.text.Normalizer.Form.NFD).first() }?.takeIf { it in 'A'..'Z' }?.toString() ?: "#"

@Composable
fun GenresPage(e: Entry, title: (@Composable RowScope.() -> Unit)?, onBack: (() -> Unit)?) {
    val nav = LocalNav.current
    val m = e.hold("genres") { GenreModel(e) }
    var sorting by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val byName = parts(Prefs.genreSort.now()).first == "name"
    val sections: List<Pair<String?, List<J>>> = remember(m.items.toList(), byName) { if (byName) m.items.groupBy { letter(it.str("name")) }.toList() else listOf(null to m.items.toList()) }
    Box {
        Page(
            if (title == null) "Genres and tags" else null, onBack, state = list, titleContent = title, pad = 16.dp,
            actions = { IconBtn(Lu.Search, "Search here") { m.searching = !m.searching; if (!m.searching) { m.q = ""; m.reload() } }; IconBtn(Lu.ArrowUpDown, "Sort") { sorting = true } },
            header = {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    if (m.searching) { LaunchedEffect(m.q) { delay(260); m.reload() }; SearchBox(m.q, { m.q = it }, "Search ${m.kind}", Modifier.padding(bottom = 8.dp), autoFocus = true) }
                    Segmented(listOf(Seg("genres", "Genres", Lu.Theater, m.totals?.first), Seg("tags", "Tags", Lu.Tag, m.totals?.second)), m.kind, quiet = true) { m.kind = it; m.loaded = false; m.items.clear(); m.reload() }
                }
            },
        ) {
            if (m.items.isEmpty()) item { when { m.error != null -> Failed(m.error!!.say()) { m.reload() }; !m.loaded -> Loading(); m.kind == "tags" -> Empty(Lu.Tag, "No tags yet", "Tags come from book metadata. They appear here once your books carry some."); else -> Empty(Lu.Theater, "No genres yet", "Genres come from book metadata. They appear here once your books carry some.") } }
            sections.forEach { (l, rows) ->
                if (l != null) item("h$l") { GroupLabel(l) }
                items(rows.size, { "${m.kind}$l-$it-${rows[it].int("id")}" }) { i ->
                    val g = rows[i]
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { nav.open(genreScreen(m.kind, g.int("id"), g.str("name"))) }.padding(start = 4.dp, end = 26.dp, top = 9.dp, bottom = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(62.dp)) { g.il("coverBookIds").take(3).let { ids -> ids.indices.reversed().forEach { k -> Box(Modifier.offset(x = (k * 14).dp).width(30.dp)) { Cover(Book.light(ids[k], g.str("name"), version = g.o("coverVersionByBookId")?.s("${ids[k]}")), Modifier.fillMaxWidth(), badges = false, corner = 4.dp, style = "fill") } } } }
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) { Text(g.str("name"), style = T.row, maxLines = 2, overflow = TextOverflow.Ellipsis); Text(count(g.int("libraryCount"), "library", "libraries"), style = T.small, color = pal.text2) }
                        Text("${g.int("bookCount")}", color = pal.text2); Ic(Lu.ChevronRight, null, pal.text2, 18.dp)
                    }
                }
            }
        }
        if (byName && m.items.size > 12) LetterIndex(sections.mapNotNull { it.first }.toSet(), Modifier.align(Alignment.CenterEnd)) { l -> var at = 0; for ((k, rows) in sections) { if (k == l) break; at += rows.size + 1 }; scope.launch { list.scrollToItem(at) } }
    }
    if (sorting) { val (f, d) = parts(Prefs.genreSort.value); SortSheet(listOf("name" to "Name", "bookCount" to "Number of books", "lastAddedAt" to "Date added"), f, d, { sorting = false }) { a, b -> Prefs.genreSort.value = "$a:$b"; m.reload() } }
}

/** # and A to Z down the right edge. Tap or drag to jump. */
@Composable
fun LetterIndex(have: Set<String>, modifier: Modifier = Modifier, onJump: (String) -> Unit) {
    val all = remember { listOf("#") + ('A'..'Z').map { "$it" } }
    fun at(y: Float, h: Int): String? = all.getOrNull((y / h * all.size).toInt().coerceIn(0, all.lastIndex))
    Column(
        modifier.padding(end = 2.dp).semantics { contentDescription = "Letter index" }
            .pointerInput(have) { detectTapGestures { at(it.y, size.height)?.let { l -> if (l in have) onJump(l) } } }
            .pointerInput(have) { var last = ""; detectVerticalDragGestures { c, _ -> at(c.position.y, size.height)?.let { l -> if (l != last && l in have) { last = l; onJump(l) } } } }.padding(horizontal = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) { all.forEach { l -> Text(l, style = T.tiny.copy(fontSize = 10.5.sp, lineHeight = 15.sp, fontWeight = FontWeight.SemiBold), color = if (l in have) pal.accent else pal.text2.copy(alpha = .35f)) } }
}
