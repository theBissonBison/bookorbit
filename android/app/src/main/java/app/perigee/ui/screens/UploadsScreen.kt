package app.perigee.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import app.perigee.ui.kit.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.perigee.core.*
import app.perigee.data.AUDIO
import app.perigee.data.Book
import app.perigee.data.Books
import app.perigee.data.COMICS
import app.perigee.data.formatColour
import app.perigee.net.Api
import app.perigee.ui.*
import app.perigee.ui.kit.*
import app.perigee.ui.theme.T
import app.perigee.ui.theme.pal
import app.perigee.work.FileInfo
import app.perigee.work.FileReader
import app.perigee.work.Net
import app.perigee.work.Up
import app.perigee.work.Uploads
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class UploadsModel(val e: Entry, val book: Book?) {
    var files by mutableStateOf<List<FileInfo>>(emptyList()); var reading by mutableStateOf(0); val to = mutableStateMapOf<Uri, J>(); var all by mutableStateOf<J?>(null); var review by mutableStateOf(false)
    val caps = Loader(e.scope) { Api.obj("/uploads/capabilities") }; val docks = Loader(e.scope) { runCatching { Api.obj("/book-dock/docks").a("docks") }.getOrDefault(emptyList()) }; val libs = Loader(e.scope) { Books.libraries() }
    val counts = Loader(e.scope) { Books.libraries().associate { l -> l.int("id") to runCatching { Books.page("/libraries/${l.int("id")}/books", Books.body(0, null, size = 1)).total }.getOrDefault(0) } }
    fun read(c: android.content.Context, uris: List<Uri>): Job = e.scope.launch { reading = uris.size; val known = caps.data?.sl("supportedFormats").orEmpty(); for (u in uris) { runCatching { c.contentResolver.takePersistableUriPermission(u, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }; val f = withContext(Dispatchers.IO) { runCatching { FileReader.read(c, u) }.getOrNull() }; reading--; if (f == null) { Toasts.show("A file could not be read"); continue }; if (known.isNotEmpty() && f.format !in known) { Toasts.show("${f.name} is not a kind of book your server takes"); continue }; if ((caps.data?.long("maxFileSizeBytes") ?: Long.MAX_VALUE) < f.size) { Toasts.show("${f.name} is larger than your server takes"); continue }; if (files.none { it.uri == u }) files = files + f }; reading = 0; if (files.isNotEmpty()) review = true }
    private fun group(f: FileInfo) = when (f.format) { in AUDIO -> "audio"; in COMICS -> "comic"; "pdf", "djvu" -> "pdf"; else -> "ebook" }
    /** Where a file goes unless the user says otherwise: the same place its kind went last time. */
    fun suggest(f: FileInfo): J? { val l = caps.data?.a("libraries").orEmpty().filter { x -> x.sl("allowedFormats").let { it.isEmpty() || f.format in it } }; if (book != null) return jo("kind" to "existing_book", "bookId" to book.id); val last = Prefs.uploadTargets.value.o(group(f)); return last?.takeIf { t -> t.str("kind") == "book_dock" && caps.data?.b("canUseBookDock") == true || l.any { it.int("id") == t.int("libraryId") } } ?: l.firstOrNull()?.let { jo("kind" to "library", "libraryId" to it.int("id")) } ?: if (caps.data?.b("canUseBookDock") == true) jo("kind" to "book_dock") else null }
    fun target(f: FileInfo): J? = to[f.uri] ?: all ?: suggest(f)
    fun name(t: J?): String = when (t?.str("kind")) { "library" -> caps.data?.a("libraries").orEmpty().firstOrNull { it.int("id") == t.int("libraryId") }?.s("name") ?: "Library"; "book_dock" -> t.i("libraryId")?.let { id -> "${libs.data.orEmpty().firstOrNull { it.int("id") == id }?.s("name") ?: "Library"} dock" } ?: "Library Dock"; "existing_book" -> book?.title ?: "This book"; else -> "Choose" }
    fun choices(): List<Triple<String, String?, J>> = caps.data?.let { c -> (if (c.b("canUploadToLibrary")) c.a("libraries").map { l -> Triple(l.str("name"), counts.data?.get(l.int("id"))?.let { count(it, "book") }, jo("kind" to "library", "libraryId" to l.int("id"))) } else emptyList()) + (if (c.b("canUseBookDock")) listOf(Triple("Library Dock", "Hold for review on the web", jo("kind" to "book_dock"))) + docks.data.orEmpty().filter { it.has("libraryId") }.map { d -> Triple("${d.s("name") ?: d.s("libraryName") ?: "Library"} dock", "Checked, then filed into ${d.s("libraryName") ?: d.s("name") ?: "its library"}", jo("kind" to "book_dock", "libraryId" to d.int("libraryId"))) } else emptyList()) }.orEmpty()
    fun send() { val l = files.mapNotNull { f -> target(f)?.let { Triple(f, it, name(it)) } }; if (book == null) { var keep = Prefs.uploadTargets.value; l.forEach { (f, t, _) -> keep = keep.with(group(f) to t) }; Prefs.uploadTargets.value = keep }; Uploads.add(l); files = emptyList(); to.clear(); all = null; review = false }
}

/** @param files opened or shared from another app; @param forBook adds them to this book instead of making new ones */
fun uploadsScreen(files: List<Uri> = emptyList(), forBook: Book? = null): Screen = Screen("uploads") { e -> val c = LocalContext.current; val m = e.hold { UploadsModel(e, forBook).also { if (files.isNotEmpty()) it.read(c, files) } }; UploadsPage(m) }

@Composable
private fun UploadsPage(m: UploadsModel) {
    val nav = LocalNav.current; val context = LocalContext.current; val all = Uploads.all.nowState(); val open = all.filter { it.open }; var kinds by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { l -> if (l.isNotEmpty()) m.read(context, l) }; val choose = { pick.launch(arrayOf("*/*")) }
    Page("Uploads", { nav.back() }, m.book?.let { "To ${it.title}" }, actions = { if (all.isNotEmpty() || m.files.isNotEmpty()) IconBtn(Lu.Plus, "Choose files", onClick = choose); if (all.any { !it.open }) MenuBtn(Lu.EllipsisVertical, "More", listOf(block(Item("Clear finished", Lu.Check) { Uploads.cancel(all.filter { !it.open }.map { it.id }) }))) }) {
        if (m.reading > 0) item { Loading("Reading ${count(m.reading, "file")}") }
        if (m.caps.data == null && m.caps.error != null) item { Failed(m.caps.error!!.say()) { m.caps.refresh() } }
        else if (all.isEmpty() && m.files.isEmpty() && m.reading == 0) item { Column(Modifier.fillMaxWidth().padding(top = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Drawing(); Text("Add books from your files", Modifier.padding(top = 26.dp), style = T.page); Text("Pick EPUB, PDF, comic or audiobook files. You'll see each book before anything is sent.", Modifier.padding(horizontal = 16.dp, vertical = 10.dp), color = pal.text2, textAlign = TextAlign.Center); PrimaryBtn("Choose files", Modifier.fillMaxWidth().padding(top = 14.dp), Lu.FolderOpen, enabled = m.caps.data != null, onClick = choose)
            Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) { m.caps.data?.let { Text("Up to ${bytes(it.long("maxFileSizeBytes"))} each  •", color = pal.text2, style = T.small) }; Box { TextBtn("Formats", icon = Lu.Info) { kinds = true }; Formats(m, kinds) { kinds = false } } }
        } }
        if (m.files.isNotEmpty() && !m.review) item { Card(Modifier.clickable { m.review = true }, PaddingValues(16.dp)) { Row(verticalAlignment = Alignment.CenterVertically) { Text("${count(m.files.size, "book")} ready to send", Modifier.weight(1f), style = T.rowBold); Text("Review", color = pal.accent, style = T.button) } }; Gap() }
        if (open.isNotEmpty()) item { val size = open.sumOf { it.size }; val sent = open.sumOf { it.sent }; val f = if (size > 0) sent.toFloat() / size else 0f; Net.metered.nowState()
            Card(pad = PaddingValues(16.dp)) { Row(verticalAlignment = Alignment.CenterVertically) { Ring(f, 56.dp, width = 5.dp) { Text("${(f * 100).toInt()}%", style = T.tiny) }; Column(Modifier.weight(1f).padding(horizontal = 16.dp)) { Text(if (Uploads.waitingForWifi) "Waiting for Wi-Fi" else "Sending ${count(open.size, "book")}", style = T.rowBold); Text("${bytes(sent)} of ${bytes(size)}", color = pal.text2); Row(verticalAlignment = Alignment.CenterVertically) { Ic(Lu.Check, null, pal.good, 14.dp); Text("  Keeps going if you leave the app", style = T.small, color = pal.text2) } }; RoundMenuBtn("Upload actions", listOf(block(if (Uploads.waitingForWifi) Item("Send now", Lu.ArrowUp, desc = "Uses mobile data") { Uploads.sendNow() } else null, Item("Cancel all", Lu.X, danger = true) { Uploads.cancelAll() }))) } }; Gap(14.dp) }
        items(all.sortedByDescending { it.id }, { it.id }) { UploadRow(it) { b -> nav.open(bookScreen(b, null)) } }
    }
    if (m.review && m.files.isNotEmpty()) Review(m)
}

@Composable
private fun Drawing() { val a = pal.accent; val b = pal.quietOn; val c = pal.text2; Canvas(Modifier.size(168.dp, 120.dp)) { val w = size.width; val h = size.height; listOf(Triple(.08f, .34f, b), Triple(.64f, .28f, b), Triple(.34f, .1f, a)).forEach { (x, y, k) -> drawRoundRect(k, Offset(w * x, h * y), Size(w * .3f, h * .86f - h * y), CornerRadius(14f)); drawRect(c.copy(alpha = .4f), Offset(w * (x + .05f), h * y), Size(5f, h * .86f - h * y)) }; val up = androidx.compose.ui.graphics.Color.Black.copy(alpha = .7f); drawLine(up, Offset(w * .505f, h * .66f), Offset(w * .505f, h * .3f), 9f, StrokeCap.Round); drawLine(up, Offset(w * .505f, h * .3f), Offset(w * .45f, h * .4f), 9f, StrokeCap.Round); drawLine(up, Offset(w * .505f, h * .3f), Offset(w * .56f, h * .4f), 9f, StrokeCap.Round); drawLine(c, Offset(0f, h * .9f), Offset(w, h * .9f), 5f, StrokeCap.Round) } }

@Composable
private fun Formats(m: UploadsModel, open: Boolean, onClose: () -> Unit) { val f = m.caps.data?.sl("supportedFormats").orEmpty(); val rows = listOf("Ebooks" to f.filter { it !in AUDIO && it !in COMICS && it != "pdf" && it != "djvu" }, "Documents" to f.filter { it == "pdf" || it == "djvu" }, "Comics" to f.filter { it in COMICS }, "Audiobooks" to f.filter { it in AUDIO }).filter { it.second.isNotEmpty() }; Menu(open, listOf(Block(rows.map { (n, l) -> Item(n, desc = l.joinToString(", ") { it.uppercase() }) }, "Your server takes")), 270, onClose) }

@Composable
private fun UploadRow(u: Up, onOpen: (Int) -> Unit) = Row(Modifier.fillMaxWidth().testTag("upload").then(if (u.book != null && u.state == "done") Modifier.clickable { onOpen(u.book) } else Modifier).padding(vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
    FileCover(u.cover, u.title ?: u.name, u.author)
    Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
        Text(u.title ?: u.name.substringBeforeLast('.'), style = T.rowBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Row(Modifier.padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically) { u.format?.let { Tag(it.uppercase(), formatColour(it)); Text("  ", style = T.small) }; Text(bytes(u.size), style = T.small, color = pal.text2) }
        if (u.state == "sending") Bar(u.fraction, Modifier.padding(top = 7.dp))
        Text(when (u.state) { "queued" -> if (Uploads.waitingForWifi) "Waiting for Wi-Fi" else "Waiting"; "sending" -> "${(u.fraction * 100).toInt()}%"; "processing" -> "Adding to your library"; "paused" -> "Paused at ${(u.fraction * 100).toInt()}%"; "done" -> if (u.target.str("kind") == "book_dock") "Held for review on the web" else "Added to ${u.targetName ?: "your library"}"; else -> u.error ?: "The upload failed" }, Modifier.padding(top = 4.dp), style = T.small, color = when (u.state) { "queued" -> if (Uploads.waitingForWifi) pal.warn else pal.text2; "failed" -> pal.danger; "done" -> pal.good; else -> pal.text2 })
    }
    when (u.state) { "done" -> if (u.book != null) TextBtn("Open book") { onOpen(u.book) } else Ic(Lu.CircleCheck, "Done", pal.good); "failed" -> TextBtn("Try again") { Uploads.retry(u.id) }; "paused" -> IconBtn(Lu.Play, "Continue", size = 20.dp) { Uploads.resume(u.id) }; "sending", "queued" -> IconBtn(Lu.Pause, "Pause", size = 20.dp) { Uploads.pause(u.id) }; else -> Blob(20.dp) }
    if (u.state != "processing") RoundBtn(Lu.X, if (u.open) "Cancel ${u.name}" else "Clear ${u.name}", 36.dp, iconSize = 16.dp) { Uploads.cancel(listOf(u.id)) }
}

@Composable
private fun FileCover(path: String?, title: String, author: String?) = Box(Modifier.size(48.dp, 71.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(5.dp))) { if (path != null) coil3.compose.AsyncImage(java.io.File(path), null, Modifier.fillMaxWidth(), contentScale = androidx.compose.ui.layout.ContentScale.Crop) else Placeholder(if (Prefs.matchWeb.now()) Prefs.webPlaceholder.now() else Prefs.placeholder.now(), title.substringBeforeLast('.'), author, null) }

@Composable
private fun Review(m: UploadsModel) {
    val l = m.files; val size = l.sumOf { it.size }; var ask by remember { mutableStateOf(false) }; var main by remember { mutableStateOf(false) }
    fun targets(now: J?, set: (J) -> Unit): List<Item> = m.choices().map { (n, d, t) -> Item(n, desc = d, checked = now == t) { set(t) } }
    Sheet({ m.review = false }, m.book?.let { "Add to ${it.title}" } ?: "Add ${count(l.size, "book")}", "From your files", left = { c -> IconBtn(Lu.X, "Close", onClick = c) }, right = { TextBtn("Clear", color = pal.danger) { ask = true } }, tall = true, footer = { Column(Modifier.background(pal.card).padding(16.dp)) { Text("${bytes(size)} · keeps going if you leave the app", Modifier.padding(bottom = 10.dp), style = T.small, color = pal.text2); PrimaryBtn("Upload ${count(l.size, if (m.book != null) "file" else "book")}", Modifier.fillMaxWidth(), Lu.ArrowUp, enabled = l.all { m.target(it) != null }) { m.send() } } }) {
        if (m.book == null) Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text("To", style = T.section); Text("${count(l.size, "book")} · ${bytes(size)}", style = T.small, color = pal.text2) }; val names = l.map { m.name(m.target(it)) }.distinct(); Box { TextBtn(if (names.size == 1) names[0] else "Several places", trailing = Lu.ChevronDown) { main = true }; Menu(main, listOf(Block(targets(m.all ?: l.map { m.target(it) }.distinct().singleOrNull()) { m.all = it; m.to.clear() }, "Send ${count(l.size, "book")} to")), 270) { main = false } } }
        l.forEach { f -> Card(Modifier.padding(bottom = 10.dp)) { Row(Modifier.padding(start = 13.dp, top = 12.dp, bottom = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) { FileCover(f.cover?.path, f.title ?: f.name, f.author); Column(Modifier.weight(1f).padding(horizontal = 14.dp)) { Text(f.title ?: f.name.substringBeforeLast('.'), style = T.rowBold, maxLines = 2, overflow = TextOverflow.Ellipsis); Text(f.author ?: "From the file name", style = T.small.copy(fontStyle = if (f.author == null) FontStyle.Italic else FontStyle.Normal), color = pal.text2, maxLines = 1); Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) { Tag(f.format.uppercase(), formatColour(f.format)); Text("  ${bytes(f.size)}" + if (m.to[f.uri] != null) " · to ${m.name(m.to[f.uri])}" else "", style = T.small, color = pal.text2) } }
            RoundMenuBtn("Actions for ${f.name}", listOfNotNull(if (m.book == null) Block(targets(m.target(f)) { m.to[f.uri] = it }, "Send to") else null, block(Item("Don't upload", Lu.X, danger = true) { m.files = m.files - f }))) } } }
        if (m.book == null) Footnote("Suggested from each file's format and where that kind went last time. Titles and covers come from the files; the server fills in the rest.")
    }
    if (ask) Confirm("Leave these out?", "Nothing has been sent yet.", "Clear", onClose = { ask = false }) { m.files = emptyList(); m.review = false }
}
