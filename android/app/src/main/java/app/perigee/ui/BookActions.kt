package app.perigee.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import app.perigee.audio.Player
import app.perigee.audio.Queue
import app.perigee.core.AppScope
import app.perigee.core.Bus
import app.perigee.core.Event
import app.perigee.core.J
import app.perigee.core.Toasts
import app.perigee.core.a
import app.perigee.core.b
import app.perigee.core.bytes
import app.perigee.core.count
import app.perigee.core.int
import app.perigee.core.jo
import app.perigee.core.joSet
import app.perigee.core.objOrEmpty
import app.perigee.core.objects
import app.perigee.core.s
import app.perigee.core.say
import app.perigee.core.str
import app.perigee.data.used
import app.perigee.data.Book
import app.perigee.data.BookFile
import app.perigee.data.Books
import app.perigee.data.Kind
import app.perigee.data.Status
import app.perigee.data.Versions
import app.perigee.net.Api
import app.perigee.net.Session
import app.perigee.ui.kit.*
import app.perigee.ui.screens.*
import app.perigee.ui.theme.T
import app.perigee.ui.theme.pal
import app.perigee.work.Downloads
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Sheets and dialogs about a book that can open from anywhere. */
object Ask {
    var collections by mutableStateOf<List<Int>?>(null)
    var email by mutableStateOf<Book?>(null)
    var delete by mutableStateOf<Book?>(null)
    var rate by mutableStateOf<Book?>(null)
    var newCollection by mutableStateOf<List<Int>?>(null)
    /** Which of its recordings, and whether the chosen one plays at once. */
    var version by mutableStateOf<Pair<Book, Boolean>?>(null)
    /** Another recording for this book. */
    var join by mutableStateOf<Book?>(null)
}

/** Opens a book in the reader or player that fits it. */
fun Nav.read(book: Book, file: BookFile? = null, at: String? = null, sure: Boolean = false) {
    if (file == null && at == null && book.heard) return listen(book, sure = sure)
    val f = file ?: if (book.hasAudio) book.readable ?: book.primary else book.primary
    if (f != null && f.kind != Kind.Audio) used(book, false)
    when (f?.kind) {
        null, Kind.None -> open(bookScreen(book.id, book))
        Kind.Audio -> listen(book, sure = sure)
        Kind.Ebook -> open(ebookScreen(book, f, at))
        Kind.Pdf -> open(pdfScreen(book, f, at?.toIntOrNull()))
        Kind.Comic -> open(comicScreen(book, f, at?.toIntOrNull()))
    }
}

/** Plays an audiobook. One with several versions asks which, the first time. [sure] when this very one was pointed at. */
fun Nav.listen(book: Book, at: Long? = null, sure: Boolean = false) {
    fun play(id: Int) { used(book, true); Player.open(id, true, at); player = true }
    if (at != null || sure || Versions.of(book.id)?.let { Versions.chosen(it.ids) == null } != true) return play(book.id)
    AppScope.launch { val id = Versions.toPlay(book); if (id != null) play(id) else Ask.version = book to true }
}

fun readLabel(b: Book): String = when { b.heard -> if (b.started) "Continue listening" else "Listen"; b.started -> "Continue reading"; else -> "Read" }

val STATUS_ORDER = listOf(Status.Unread, Status.WantToRead, Status.Reading, Status.Rereading, Status.OnHold, Status.Read, Status.Skimmed, Status.Abandoned)

fun statusBlocks(current: Status?, pick: (Status) -> Unit): List<Block> = listOf(
    Block(listOf(Status.Unread, Status.WantToRead).map { s -> Item(s.label, statusIcon(s), checked = s == current) { pick(s) } }, "Not started"),
    Block(listOf(Status.Reading, Status.Rereading, Status.OnHold).map { s -> Item(s.label, statusIcon(s), checked = s == current) { pick(s) } }, "In progress"),
    Block(listOf(Status.Read, Status.Skimmed, Status.Abandoned).map { s -> Item(s.label, statusIcon(s), checked = s == current) { pick(s) } }, "Done"),
)

private fun offlineItems(b: Book): List<Item> {
    val files = b.files.filter { it.content && it.kind != Kind.None }
    val stored = Downloads.of(b.id)
    if (stored != null) return listOf(Item(if (stored.stored) "Remove download" else "Cancel download", Lu.Trash2, danger = true) { Downloads.remove(listOf(b.id)) })
    val rows = files.filter { it.kind != Kind.Audio }.map { f -> Item("Download ${f.format?.uppercase()}", Lu.Download, bytes(f.size)) { Downloads.add(listOf(b), setOf(f.id)) } }
    val audio = files.filter { it.kind == Kind.Audio }
    return rows + if (audio.isEmpty()) emptyList() else listOf(Item("Download audiobook", Lu.Headphones, bytes(audio.sumOf { it.size })) { Downloads.add(listOf(b), audio.map { it.id }.toSet()) })
}

/** What pressing and holding a cover offers. */
fun bookMenu(nav: Nav, b: Book, onSelect: (() -> Unit)? = null): List<Block> = listOf(
    block(
        Item(readLabel(b), if (b.heard) Lu.Headphones else Lu.BookOpen, enabled = b.primary != null) { nav.read(b) },
        if (b.hasAudio) Item("Add to Up Next", Lu.ListPlus) { Queue.add(b) } else null,
        if (Versions.of(b.id) != null) Item("Change version", Lu.Layers2) { Ask.version = b to false } else null,
    ),
    block(if (Session.can("library_download") && b.files.any { it.content }) Item("Save offline", Lu.Download, sub = listOf(Block(offlineItems(b)))) else null),
    block(
        Item("Manage collections", Lu.FolderPlus) { Ask.collections = listOf(b.id) },
        Item("Set status", statusIcon(b.status), b.status?.label, sub = listOf(Block(STATUS_ORDER.map { s -> Item(s.label, statusIcon(s), checked = s == b.status) { Books.setStatus(b.id, s) } }))),
    ),
    block(onSelect?.let { Item("Select", Lu.CircleCheck, onClick = it) }),
).filter { it.items.isNotEmpty() }

/** A shelf cover with its menu. */
@Composable
fun ShelfBook(book: Book, modifier: Modifier = Modifier, tall: androidx.compose.ui.unit.Dp = TALL, titles: Boolean, authors: Boolean, picked: Boolean? = null, extra: String? = null, onSelect: (() -> Unit)? = null, onClick: (() -> Unit)? = null) {
    val nav = LocalNav.current
    var menu by remember { mutableStateOf(false) }
    Box(modifier) {
        GridCell(book, tall, titles, authors, picked, extra = extra, onLong = if (picked == null) ({ menu = true }) else null) { onClick?.invoke() ?: nav.open(if (book.stack > 1 && book.seriesId != null) seriesScreen(book.seriesId, book.series.orEmpty()) else bookScreen(book.id, book)) }
        if (menu) Menu(true, bookMenu(nav, book, onSelect)) { menu = false }
    }
}

/** Icons for shelves, by the names the web app stores. The first is the default. */
val SHELF_ICONS: List<Pair<String, ImageVector>> = listOf(
    "FolderOpen" to Lu.FolderOpen, "Star" to Lu.Star, "Heart" to Lu.Heart, "BookOpen" to Lu.BookOpen, "Bookmark" to Lu.Bookmark, "Library" to Lu.Library,
    "Sparkles" to Lu.Sparkles, "Tag" to Lu.Tag, "Gift" to Lu.Gift, "Flame" to Lu.Flame, "Crown" to Lu.Crown, "Coffee" to Lu.Coffee,
    "Moon" to Lu.Moon, "Sun" to Lu.Sun, "Headphones" to Lu.Headphones, "Glasses" to Lu.Glasses, "GraduationCap" to Lu.GraduationCap, "Briefcase" to Lu.Briefcase,
    "Globe" to Lu.Globe, "Zap" to Lu.Zap, "Compass" to Lu.Compass, "Map" to Lu.Map, "Ghost" to Lu.Ghost, "Rocket" to Lu.Rocket,
)
fun shelfIcon(name: String?): ImageVector = SHELF_ICONS.firstOrNull { it.first.equals(name?.replace("-", ""), true) }?.second ?: Lu.Folder

@Composable
fun IconGrid(value: String, onPick: (String) -> Unit) = Column(Modifier.padding(8.dp)) {
    SHELF_ICONS.chunked(6).forEach { row ->
        Row(Modifier.fillMaxWidth()) {
            row.forEach { (name, icon) ->
                val on = name == value
                Box(Modifier.weight(1f).height(50.dp).padding(3.dp).clip(RoundedCornerShape(12.dp)).background(if (on) pal.accent else androidx.compose.ui.graphics.Color.Transparent).pick(on, name) { onPick(name) }, Alignment.Center) { Ic(icon, name, if (on) pal.onAccent else pal.text, 21.dp) }
            }
        }
    }
}

@Composable
fun BookSheets() {
    Ask.collections?.let { ManageCollections(it) { Ask.collections = null } }
    Ask.newCollection?.let { ids -> EditCollection(null, ids) { Ask.newCollection = null } }
    Ask.email?.let { SendByEmail(it) { Ask.email = null } }
    Ask.rate?.let { b -> RatingDialog(b.rating, { Ask.rate = null }) { Books.rate(b.id, it) } }
    Ask.delete?.let { DeleteBook(it) { Ask.delete = null } }
    Ask.version?.let { (b, play) -> app.perigee.ui.screens.VersionSheet(b, play) { Ask.version = null } }
    Ask.join?.let { app.perigee.ui.screens.JoinSheet(it) { Ask.join = null } }
}

@Composable
fun RatingDialog(value: Double?, onClose: () -> Unit, onRate: (Double?) -> Unit) = AppDialog(onClose) {
    var now by remember { mutableStateOf(value) }
    Text("Rating", Modifier.fillMaxWidth(), style = T.rowBold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    Box(Modifier.fillMaxWidth().padding(vertical = 20.dp), Alignment.Center) { Stars(now, 40.dp, gap = 6.dp) { v -> now = if (v == now) null else v; onRate(now) } }
    Text(now?.let { "${app.perigee.core.trim(it)} of 5" } ?: "Tap or slide. Tap the same rating again to clear it.", Modifier.fillMaxWidth(), style = T.small, color = pal.text2, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    TextBtn("Done", Modifier.fillMaxWidth(), onClick = onClose)
}

@Composable
private fun ManageCollections(books: List<Int>, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf<List<J>?>(null) }
    var inside by remember { mutableStateOf<Map<Int, Int>>(emptyMap()) }
    var problem by remember { mutableStateOf<String?>(null) }
    var turn by remember { mutableStateOf(0) }
    LaunchedEffect(turn, Ask.newCollection == null) {
        try {
            val all = Api.queryAny("/collections/membership", jo("bookIds" to books)).objects()
            list = all
            inside = all.associate { it.int("id") to it.int("memberCount") }
        } catch (e: Exception) { problem = e.say() }
    }
    Sheet(onClose, "Manage collections", if (books.size > 1) count(books.size, "book") else null, left = { TextBtn("New", icon = Lu.Plus) { Ask.newCollection = books } }) {
        val l = list
        when {
            problem != null -> Failed(problem!!) { problem = null; turn++ }
            l == null -> Loading()
            l.isEmpty() -> Empty(Lu.FolderPlus, "No collections", if (books.size == 1) "Create one to organize this book." else "Create one to organize these books.", action = "New", actionIcon = Lu.Plus) { Ask.newCollection = books }
            else -> Rows {
                l.forEachIndexed { i, c ->
                    val id = c.int("id")
                    val on = (inside[id] ?: 0) >= books.size
                    if (i > 0) Line()
                    CheckRow(c.str("name"), on, count(c.int("bookCount"), "book"), shelfIcon(c.s("icon"))) {
                        inside = if (on) inside - id else inside + (id to books.size)
                        scope.launch { try { if (on) Books.removeFrom(id, books) else Books.addTo(id, books); turn++; Bus.send(Event.Books(books.toSet())) } catch (e: Exception) { inside = if (on) inside + (id to books.size) else inside - id; Toasts.show(e.say()) } }
                    }
                }
            }
        }
    }
}

/** Makes a collection, or changes one. */
@Composable
fun EditCollection(old: J?, addBooks: List<Int> = emptyList(), onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(old?.str("name").orEmpty()) }
    var icon by remember { mutableStateOf(old?.s("icon")?.let { i -> SHELF_ICONS.firstOrNull { it.first.equals(i.replace("-", ""), true) }?.first ?: i } ?: "FolderOpen") }
    var text by remember { mutableStateOf(old?.s("description").orEmpty()) }
    var visible by remember { mutableStateOf(old?.b("isPublic") == true) }
    var kobo by remember { mutableStateOf(old?.b("syncToKobo") == true) }
    var busy by remember { mutableStateOf(false) }
    Sheet(onClose, if (old == null) "New collection" else "Edit collection", left = { c -> TextBtn("Cancel", onClick = c) }, right = { close ->
        SheetAction("Save", name.isNotBlank(), busy) {
            busy = true
            scope.launch {
                try {
                    val body = joSet("name" to name.trim(), "icon" to icon, "description" to text.trim(), "isPublic" to visible, "syncToKobo" to kobo)
                    val id = if (old == null) Api.post("/collections", body).objOrEmpty().int("id") else { Api.patch("/collections/${old.int("id")}", body); old.int("id") }
                    if (addBooks.isNotEmpty() && old == null) { Books.addTo(id, addBooks); Bus.send(Event.Books(addBooks.toSet())) }
                    Bus.send(Event.Shelves)
                    close()
                } catch (e: Exception) { Toasts.show(e.say()) } finally { busy = false }
            }
        }
    }) {
        SectionTitle("Name"); Card(pad = PaddingValues(14.dp), fill = pal.field) { Input(name, { name = it }, "Collection name", Modifier.fillMaxWidth()) }
        SectionTitle("Icon"); Rows { IconGrid(icon) { icon = it } }
        SectionTitle("Description"); Card(pad = PaddingValues(14.dp), fill = pal.field) { Input(text, { text = it }, "Optional", Modifier.fillMaxWidth(), single = false) }
        Gap(18.dp)
        Rows { ToggleRow("Visible to all users", visible, icon = Lu.Users) { visible = it }; Line(); ToggleRow("Sync to Kobo", kobo, icon = Lu.RefreshCw) { kobo = it } }
    }
}

@Composable
private fun SendByEmail(book: Book, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var people by remember { mutableStateOf<List<J>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var to by remember { mutableStateOf(setOf<Int>()) }
    val files = book.files.filter { it.content && it.kind != Kind.None }
    var file by remember { mutableStateOf((files.firstOrNull { it.kind != Kind.Audio } ?: files.firstOrNull())?.id) }
    var busy by remember { mutableStateOf(false) }
    var add by remember { mutableStateOf(false) }
    var turn by remember { mutableStateOf(0) }
    LaunchedEffect(turn) { try { people = Api.get("/email/recipients").let { e -> e.objects().ifEmpty { e.objOrEmpty().a("items") } }.also { p -> if (to.isEmpty()) to = p.filter { it.b("isDefault") }.map { it.int("id") }.toSet() } } catch (e: Exception) { problem = e.say() } }
    Sheet(onClose, "Send by email", book.title, left = { c -> TextBtn("Cancel", onClick = c) }, right = { close ->
        SheetAction("Send", to.isNotEmpty() && file != null, busy) {
            busy = true
            scope.launch { try { Api.post("/email/send", jo("bookIds" to listOf(book.id), "recipientIds" to to.toList(), "fileId" to file)); Toasts.show("Sent"); close() } catch (e: Exception) { Toasts.show(e.say()) } finally { busy = false } }
        }
    }) {
        if (problem != null) Failed(problem!!) { problem = null; turn++ } else {
            SectionTitle("To")
            Rows {
                people?.forEachIndexed { i, p -> if (i > 0) Line(); val id = p.int("id"); CheckRow(p.str("name"), id in to, p.str("email"), Lu.Mail) { to = if (id in to) to - id else to + id } } ?: Loading()
                if (people?.isNotEmpty() == true) Line()
                ActionRow("Add an address", Lu.Plus, accent = true) { add = true }
            }
            SectionTitle("File")
            Rows { files.forEachIndexed { i, f -> if (i > 0) Line(); CheckRow(f.format?.uppercase().orEmpty(), f.id == file, bytes(f.size), Lu.File) { file = f.id } } }
            files.firstOrNull { it.id == file }?.takeIf { it.size > 25_000_000 }?.let { Footnote("${bytes(it.size)} is more than most mail services accept, often 25 MB.") }
        }
    }
    if (add) AskText("New address", "", "name@example.com", "Add", { add = false }) { mail ->
        scope.launch { try { Api.post("/email/recipients", jo("name" to mail.substringBefore('@'), "email" to mail)); turn++ } catch (e: Exception) { Toasts.show(e.say()) } }
    }
}

@Composable
private fun DeleteBook(book: Book, onClose: () -> Unit) {
    val nav = LocalNav.current
    var all by remember { mutableStateOf(false) }
    val linked = book.raw.a("linkedBooks").map { it.int("bookId") }.filter { it > 0 && it != book.id }
    Confirm("Delete ${book.title}?", "This removes the book and its files from the server for everyone.", "Delete", onClose = onClose, extra = {
        if (linked.isNotEmpty()) { Gap(); Rows { ToggleRow("Delete its other versions too", all, count(linked.size, "version")) { all = it } } }
    }) {
        AppScope.launch {
            try { Books.delete(listOf(book.id) + if (all) linked else emptyList()); Downloads.remove(listOf(book.id)); Toasts.show("Deleted"); if (nav.top.screen.name == "book:${book.id}") nav.back() } catch (e: Exception) { Toasts.show(e.say()) }
        }
    }
}

/** Hands a file to another app. A book that is not on the phone is fetched first. */
fun shareFile(context: Context, book: Book, file: BookFile) = AppScope.launch {
    try {
        val name = file.name ?: "${book.title}.${file.format}"
        val copy = withContext(Dispatchers.IO) { File(context.cacheDir, "shared").apply { mkdirs(); listFiles()?.forEach { it.delete() } }.resolve(name.replace('/', '-')) }
        val stored = withContext(Dispatchers.IO) { Downloads.file(book.id, file.id) }
        if (stored != null) withContext(Dispatchers.IO) { stored.copyTo(copy, true) } else { Toasts.show("Getting the file, ${bytes(file.size)}"); Api.file("/books/files/${file.id}/download", copy) }
        share(context, copy, mimeOf(file.format), book.title)
    } catch (e: Exception) { Toasts.show(e.say()) }
}

fun share(context: Context, file: File, type: String, title: String) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val send = Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_TITLE, title).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = ClipData.newRawUri(title, uri)
    context.startActivity(Intent.createChooser(send, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

fun mimeOf(format: String?): String = when (format) {
    "epub", "kepub" -> "application/epub+zip"; "pdf" -> "application/pdf"; "mobi", "azw", "azw3" -> "application/x-mobipocket-ebook"; "cbz" -> "application/vnd.comicbook+zip"; "m4b", "m4a" -> "audio/mp4"; "mp3" -> "audio/mpeg"; "flac" -> "audio/flac"; "ogg", "opus" -> "audio/ogg"; else -> "application/octet-stream"
}

/** The three dots on a book's page. */
@Composable
fun bookPageMenu(book: Book, onEdit: () -> Unit, onBuild: () -> Unit = {}, onReview: () -> Unit, onRefresh: () -> Unit): List<Block> {
    val context = LocalContext.current
    val files = book.files.filter { it.content && it.kind != Kind.None }
    val writable = !book.raw.b("libraryReadOnly")
    val edit = Session.can("library_edit_metadata") && writable
    fun fileItem(f: BookFile) = Item("${f.format?.uppercase()} · ${bytes(f.size)}", Lu.File, f.name) { shareFile(context, book, f) }
    return listOf(
        block(Item("My review", Lu.PenLine, onClick = onReview), if (book.hasAudio) Item("Add to Up Next", Lu.ListPlus) { Queue.add(book) } else null),
        block(
            if (Session.can("library_download")) when { files.isEmpty() -> Item("Share file", Lu.Share2, "This book has no files", enabled = false); files.size == 1 -> Item("Share file", Lu.Share2) { shareFile(context, book, files[0]) }; else -> Item("Share file", Lu.Share2, sub = listOf(Block(files.map(::fileItem)))) } else null,
            if (Session.can("email_send")) Item("Send by email", Lu.Mail, if (files.isEmpty()) "This book has no files to send" else null, enabled = files.isNotEmpty()) { Ask.email = book } else null,
        ),
        block(if (edit) Item("Edit book", Lu.SquarePen, onClick = onEdit) else null, if (edit) Item("Refresh from providers", Lu.RefreshCw, onClick = onRefresh) else null, if (book.hasAudio && Versions.mayLink && writable) (if (Versions.of(book.id) != null) Item("Versions", Lu.Layers2) { Ask.version = book to false } else Item("Add another version", Lu.Layers2, "A second recording of this book") { Ask.join = book }) else null, if (app.perigee.ui.screens.mayBuild && writable && files.any { it.kind == Kind.Ebook }) Item("Guide and narration", Lu.AudioLines, "Story guide, Read Along", onClick = onBuild) else null),
        block(if (Session.can("library_delete_books") && writable) Item("Delete book", Lu.Trash2, danger = true) { Ask.delete = book } else null),
    ).filter { it.items.isNotEmpty() }
}
