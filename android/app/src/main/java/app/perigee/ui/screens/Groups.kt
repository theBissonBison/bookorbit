package app.perigee.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.perigee.core.Bus
import app.perigee.core.Event
import app.perigee.core.J
import app.perigee.core.Pref
import app.perigee.core.Prefs
import app.perigee.core.Toasts
import app.perigee.core.a
import app.perigee.core.count
import app.perigee.core.has
import app.perigee.core.i
import app.perigee.core.int
import app.perigee.core.jo
import app.perigee.core.localDay
import app.perigee.core.monthDayYear
import app.perigee.core.obj
import app.perigee.core.plain
import app.perigee.core.s
import app.perigee.core.say
import app.perigee.core.sl
import app.perigee.core.str
import app.perigee.core.toggle
import app.perigee.data.Book
import app.perigee.data.Sort
import app.perigee.net.Api
import app.perigee.net.Session
import app.perigee.ui.Loader
import app.perigee.ui.LocalNav
import app.perigee.ui.Lu
import app.perigee.ui.Screen
import app.perigee.ui.ShelfBook
import app.perigee.ui.kit.*
import app.perigee.ui.theme.T
import app.perigee.ui.theme.pal
import app.perigee.work.Downloads
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

private suspend fun allBooks(path: String, vararg query: Pair<String, Any?>): Pair<List<Book>, J> {
    val out = ArrayList<Book>(); var page = 0; var last: J
    while (true) { last = Api.obj(path, "page" to page, "size" to 100, *query); out += kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { last.a("items").map(Book::of) }; if (out.size >= last.int("total") || last.a("items").isEmpty() || ++page > 20) break }
    return out.distinctBy { it.id } to last
}

fun authorScreen(id: Int, name: String): Screen = Screen("author:$id") { e ->
    val nav = LocalNav.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val info = e.hold { Loader(e.scope, { it is Event.Books || it == Event.Resume }) { Api.obj("/authors/$id") } }
    val sort = e.hold("sort") { Pref(Prefs.raw(), "authorBooks", "publishedYear:desc", { getString("authorBooks", "publishedYear:desc")!! }, { putString("authorBooks", it) }) }
    val books = e.hold("books") { Loader(e.scope, { it is Event.Books || it is Event.Progress || it == Event.Resume }) { val (s, d) = sort.value.split(':'); allBooks("/authors/$id/books", "sort" to s, "order" to d).first } }
    var sorting by remember { mutableStateOf(false) }
    var picture by remember { mutableStateOf(0) }
    val a = info.data
    val edit = Session.can("library_edit_metadata")
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) scope.launch { try { val bytes = context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }; Api.multipart("POST", "/authors/$id/image", "picture.jpg", "image/jpeg", bytes.toRequestBody((context.contentResolver.getType(uri) ?: "image/jpeg").toMediaType())); picture++; info.refresh() } catch (x: Exception) { Toasts.show(x.say()) } } }
    Page(a?.str("name") ?: name, { nav.back() }) {
        item {
            Card(pad = PaddingValues(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.runtime.key(picture) { AuthorPicture(id, a?.str("name") ?: name, a?.has("imageUrl") == true, Modifier.size(96.dp, 116.dp)) }
                    Column(Modifier.weight(1f).padding(start = 18.dp)) {
                        Text(a?.str("name") ?: name, style = T.bookTitle.copy(fontSize = androidx.compose.ui.unit.TextUnit(21f, androidx.compose.ui.unit.TextUnitType.Sp)))
                        val life = listOf(a?.i("birthYear"), a?.i("deathYear")).let { (b, d) -> if (b == null && d == null) null else "${b ?: "?"} – ${d ?: ""}".trim() }
                        if (life != null) Text(life, Modifier.padding(top = 4.dp), color = pal.text2)
                        Row(Modifier.padding(top = 12.dp), Arrangement.spacedBy(22.dp)) { Column { Text("${a?.int("bookCount") ?: "–"}", style = T.rowBold); Text("Books", style = T.small, color = pal.text2) }; localDay(a?.s("lastAddedAt"))?.let { Column { Text(it.monthDayYear(), style = T.rowBold); Text("Last added", style = T.small, color = pal.text2) } } }
                    }
                }
                val bio = plain(a?.s("description"))
                var open by remember { mutableStateOf(false) }
                Text(bio.ifEmpty { "No biography available." }, Modifier.padding(top = 16.dp).clickable(enabled = bio.length > 260) { open = !open }, color = if (bio.isEmpty()) pal.text2 else pal.text, maxLines = if (open) 200 else 6, overflow = TextOverflow.Ellipsis)
                if (bio.length > 260) TextBtn(if (open) "Show less" else "Show more") { open = !open }
                a?.s("website")?.let { w -> TextBtn("Website", icon = Lu.ExternalLink) { browse(context, w) } }
            }
        }
        item {
            SectionTitle("Books") {
                CountText(books.data?.let { count(it.size, "book") }.orEmpty())
                MenuBtn(Lu.EllipsisVertical, "Author menu", listOf(
                    block(Item("Sort", Lu.ArrowUpDown) { sorting = true }, books.data?.takeIf { it.isNotEmpty() }?.let { l -> Item("Save all offline", Lu.Download) { Downloads.add(l) } }),
                    block(if (edit) Item("Change picture", Lu.Image) { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) } else null, if (edit && a?.has("imageUrl") == true) Item("Remove picture", Lu.ImagePlus) { scope.launch { try { Api.delete("/authors/$id/image"); picture++; info.refresh() } catch (x: Exception) { Toasts.show(x.say()) } } } else null,
                        if (edit) Item("Look the author up again", Lu.RefreshCw) { scope.launch { try { Api.post("/authors/$id/enrichment/refresh"); Toasts.show("Looking the author up"); kotlinx.coroutines.delay(4000); picture++; info.refresh() } catch (x: Exception) { Toasts.show(x.say()) } } } else null),
                ).filter { it.items.isNotEmpty() })
            }
        }
        bookGrid(books.data, books.error, false) { books.refresh() }
    }
    if (sorting) { val (s, d) = sort.now().split(':'); SortSheet(listOf("title" to "Title", "publishedYear" to "Year", "addedAt" to "Date added"), s, d, { sorting = false }) { f, x -> sort.value = "$f:$x"; books.refresh() } }
}

/** Covers in three columns inside a normal page. */
fun androidx.compose.foundation.lazy.LazyListScope.bookGrid(books: List<Book>?, error: Throwable?, authors: Boolean, onRetry: () -> Unit) {
    if (books == null) { item { if (error != null) Failed(error.say(), onRetry = onRetry) else Loading() }; return }
    if (books.isEmpty()) { item { Empty(Lu.BookOpen, "No books") }; return }
    items(books.chunked(3).size) { i -> Row(Modifier.fillMaxWidth().padding(bottom = 18.dp), Arrangement.spacedBy(14.dp)) { val row = books.chunked(3)[i]; row.forEach { ShelfBook(it, Modifier.weight(1f), true, authors) }; repeat(3 - row.size) { Box(Modifier.weight(1f)) } } }
}

fun seriesScreen(id: Int, name: String): Screen = Screen("series:$id") { e ->
    val nav = LocalNav.current
    var sorting by remember { mutableStateOf(false) }
    val data = e.hold { Loader(e.scope, { it is Event.Books || it is Event.Progress || it == Event.Resume }) { val (s, d) = Prefs.seriesBookSort.value.split(':'); allBooks("/series/$id/books", "sort" to s, "order" to d) } }
    val books = data.data?.first; val info = data.data?.second?.obj("seriesInfo")
    val gaps = Prefs.seriesGaps.now()
    Page(info?.str("name") ?: name, { nav.back() }, actions = { if (Session.can("library_download")) IconBtn(Lu.Download, "Save the whole series offline", enabled = !books.isNullOrEmpty()) { books?.let { Downloads.add(it) } } }) {
        item {
            Card(pad = PaddingValues(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    books?.firstOrNull()?.let { Cover(it, Modifier.width(92.dp), badges = false) }
                    Column(Modifier.weight(1f).padding(start = 16.dp)) {
                        Text(info?.str("name") ?: name, style = T.bookTitle.copy(fontSize = androidx.compose.ui.unit.TextUnit(20f, androidx.compose.ui.unit.TextUnitType.Sp), lineHeight = androidx.compose.ui.unit.TextUnit(27f, androidx.compose.ui.unit.TextUnitType.Sp)))
                        Text(info?.sl("authors")?.joinToString(", ").orEmpty(), Modifier.padding(top = 4.dp), color = pal.text2)
                        val n = info?.int("bookCount") ?: 0; val r = info?.int("readCount") ?: 0
                        Text("$r of $n read", Modifier.padding(top = 10.dp, bottom = 7.dp), style = T.small, color = pal.text2); Bar(if (n > 0) r.toFloat() / n else 0f)
                    }
                }
                books?.sortedBy { it.seriesNo?.toDoubleOrNull() ?: 9999.0 }?.firstOrNull { it.status?.finished != true }?.let { next ->
                    Box(Modifier.padding(top = 14.dp)) { Line(0.dp) }
                    Row(Modifier.fillMaxWidth().clickable { nav.open(bookScreen(next.id, next)) }.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text("NEXT UP", style = T.group, color = pal.accent); Text(next.title, style = T.rowBold) }; Ic(Lu.ChevronRight, null, pal.text2, 19.dp) }
                }
            }
        }
        item { SectionTitle("Books") { CountText(books?.let { count(it.size, "book") }.orEmpty()); IconBtn(Lu.ArrowUpDown, "Sort", size = 20.dp) { sorting = true } } }
        if (books == null) item { if (data.error != null) Failed(data.error!!.say()) { data.refresh() } else Loading() } else {
            val missing = if (gaps && Prefs.seriesBookSort.value == "seriesIndex:asc") info?.let { (it["possibleGaps"] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { g -> g.toString().toDoubleOrNull() } }.orEmpty() else emptyList()
            val rows: List<Any> = if (missing.isEmpty()) books else (books + missing).sortedBy { if (it is Book) it.seriesNo?.toDoubleOrNull() ?: 99999.0 else it as Double }
            item {
                Card { rows.forEachIndexed { i, r ->
                    if (i > 0) Line()
                    if (r is Book) Row(Modifier.fillMaxWidth().press(r.title) { nav.open(bookScreen(r.id, r)) }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Thumb(r, 44.dp)
                        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) { Text(r.seriesNo?.let { "Book $it" } ?: "Not numbered", style = T.small, color = pal.accent); Text(r.title, style = T.rowBold, maxLines = 2, overflow = TextOverflow.Ellipsis); Text(listOfNotNull(r.status?.label, r.format?.uppercase()).joinToString(" · "), style = T.small, color = pal.text2) }
                        Ic(Lu.ChevronRight, null, pal.text2, 19.dp)
                    } else Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) { Box(Modifier.width(44.dp), Alignment.Center) { Ic(Lu.SquareDashed, null, pal.text2, 24.dp) }; Text("Book ${app.perigee.core.trim(r as Double)} is not in your library", Modifier.padding(start = 14.dp), style = T.small, color = pal.text2) }
                } }
            }
        }
    }
    if (sorting) { val (s, d) = Prefs.seriesBookSort.now().split(':'); Sheet({ sorting = false }, "Sort") {
        GroupLabel("Sort by"); Card { listOf("seriesIndex" to "Number", "publishedDate" to "Publication date", "title" to "Title", "addedAt" to "Date added").forEachIndexed { i, (x, n) -> if (i > 0) Line(); CheckRow(n, x == s) { Prefs.seriesBookSort.value = "$x:$d"; data.refresh() } } }
        GroupLabel("Direction"); Segmented(listOf(Seg("asc", "Ascending"), Seg("desc", "Descending")), d) { Prefs.seriesBookSort.value = "$s:$it"; data.refresh() }
        Gap(18.dp); Card { ToggleRow("Show missing numbers", gaps, "Gaps show when sorted by number") { Prefs.seriesGaps.toggle() } }
    } }
}

/** The page of one genre or tag. */
fun genreScreen(kind: String, id: Int, name: String): Screen = Screen("$kind:$id") { e ->
    val nav = LocalNav.current
    val info = e.hold("info") { Loader(e.scope) { Api.obj("/$kind/$id") } }
    val similar = e.hold("similar") { Loader(e.scope) { Api.obj("/$kind/$id/similar").a("items") } }
    val shelf = e.hold { Shelf(e.scope, { "/$kind/$id/books/query" }, { Sort(Prefs.libSort.value, Prefs.libDir.value) }) }
    var searching by e.hold("searching") { mutableStateOf(false) }
    if (shelf.picked != null) SelectFor(shelf) else BooksPage(
        shelf, { nav.back() }, "Books", null, searching, { searching = it; if (!it && shelf.q.isNotEmpty()) { shelf.q = ""; shelf.reload() } }, title = null,
        head = {
            Column {
                TextBtn(if (kind == "tags") "TAGS" else "GENRES", trailing = Lu.ChevronRight, style = T.group) { nav.open(genresScreen()) }
                Text(name, style = T.bookTitle)
                Text(listOfNotNull(if (shelf.total >= 0) count(shelf.total, "book") else null, info.data?.a("libraries")?.size?.let { count(it, "library", "libraries") }).joinToString(" · "), Modifier.padding(top = 4.dp), color = pal.text2)
                similar.data?.takeIf { it.isNotEmpty() }?.let { s -> SectionTitle("Similar"); Chips { s.take(12).forEach { g -> Chip("${g.str("name")} ${g.int("bookCount")}") { nav.open(genreScreen(kind, g.int("id"), g.str("name"))) } } } }
                SectionTitle("Books")
            }
        },
    )
}
