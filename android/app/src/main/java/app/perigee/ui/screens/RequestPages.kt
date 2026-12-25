package app.perigee.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import app.perigee.ui.kit.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.perigee.core.*
import app.perigee.data.Book
import app.perigee.net.Api
import app.perigee.net.Session
import app.perigee.ui.*
import app.perigee.ui.kit.*
import app.perigee.ui.theme.T
import app.perigee.ui.theme.fit
import app.perigee.ui.theme.pal
import app.perigee.work.FileReader
import app.perigee.work.Uploads
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val SOURCE_COLOURS = mapOf("blue" to 0xFF60A5FA, "indigo" to 0xFF818CF8, "purple" to 0xFFC084FC, "pink" to 0xFFF472B6, "red" to 0xFFF87171, "orange" to 0xFFFB923C, "yellow" to 0xFFFACC15, "lime" to 0xFFA3E635, "green" to 0xFF4ADE80, "teal" to 0xFF2DD4BF)
@Composable private fun colourOf(name: String?) = pal.fit(Color(SOURCE_COLOURS[name] ?: 0xFF9CA3AF))

// One request

fun requestScreen(id: Int, first: J?): Screen = Screen("request:$id") { e -> RequestPage(id, e, first) }

@Composable
private fun RequestPage(id: Int, e: Entry, first: J?) {
    val nav = LocalNav.current; val scope = rememberCoroutineScope()
    val l = e.hold { Loader(e.scope, { it == Event.Requests || it == Event.Resume }) { Api.obj("/book-requests/$id") }.also { if (it.data == null) it.data = first } }
    var live by remember { mutableStateOf<J?>(null) }; var cancel by remember { mutableStateOf(false) }; var stop by remember { mutableStateOf(false) }; var decide by remember { mutableStateOf<Boolean?>(null) }; var gone by remember { mutableStateOf(false) }; var filled by remember { mutableStateOf(false) }; var upload by remember { mutableStateOf(false) }; var language by remember { mutableStateOf(false) }
    LaunchedEffect(id) { Bus.events.collect { if (it is Event.RequestProgress) (it.data.a("items").ifEmpty { listOf(it.data) }).firstOrNull { x -> (x.i("requestId") ?: x.i("id")) == id }?.let { x -> live = x } } }
    fun act(done: String?, what: suspend () -> Unit) { scope.launch { try { what(); Bus.send(Event.Requests); l.refresh(); done?.let { Toasts.show(it) } } catch (x: Exception) { Toasts.show(x.say()) } } }
    val r = l.data; if (r == null) { Page("Request", { nav.back() }) { item { if (l.error != null) Failed(l.error!!.say()) { l.refresh() } else Loading() } }; return }
    val s = r.str("status"); val mine = r.int("userId") == Session.userId; val open = s !in setOf("available", "rejected", "cancelled"); val d = r.o("download"); val ids = jo("ids" to listOf(id)); val others = r.a("subscribers").any { it.int("userId") != Session.userId }
    Page("Request", { nav.back() }, onRefresh = { l.refresh(pull = true) }, refreshing = l.pulled, actions = { MenuBtn(Lu.EllipsisVertical, "Request actions", listOf(
        block(if (!open || s == "failed") Item("Request again", Lu.RotateCw) { nav.replace(requestsScreen(r.str("title"), r.sl("authors").firstOrNull(), r.str("mediaKind"))) } else null, if (open && s != "needs_review") Item("Language", Lu.Languages, languageName(r.s("language")) ?: "Any language") { language = true } else null, if (r.b("dismissed")) Item("Unhide", Lu.Eye) { act("Shown again") { Api.post("/book-requests/restore", ids) } } else Item("Hide", Lu.EyeOff) { act("Hidden") { Api.post("/book-requests/dismiss", ids) }; nav.back() }),
        if (manager || mayFetch(r)) block(if (s in setOf("approved", "searching", "failed")) Item("Find a release", Lu.Search) { nav.open(releasesScreen(r)) } else null, if (open) Item("Upload files", Lu.Upload) { upload = true } else null, if (manager && open) Item("Mark fulfilled", Lu.CircleCheck) { filled = true } else null) else block(),
        block(if (!mine) Item("Leave", Lu.LogOut) { act("You left the request") { Api.post("/book-requests/leave", ids) }; nav.back() } else if (others && open) Item("Leave it to the others", Lu.LogOut) { act("You left the request") { Api.post("/book-requests/leave", ids) }; nav.back() } else null, if (open && (mine || manager)) Item("Cancel request", Lu.CircleX, danger = true) { cancel = true } else null, if (manager) Item("Delete request", Lu.Trash2, danger = true) { gone = true } else null)).filter { it.items.isNotEmpty() }, width = 240) }) { item {
        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp)) { RemoteCover(r.s("coverUrl"), r.str("title"), r.sl("authors").firstOrNull(), Modifier.size(94.dp, 140.dp)); Column(Modifier.padding(start = 18.dp), Arrangement.spacedBy(7.dp)) { Text(r.str("title"), style = T.bookTitle.copy(fontSize = T.page.fontSize)); Text(r.sl("authors").joinToString(", "), color = pal.text2); StatusPill(s); Text(if (r.str("mediaKind") == "audiobook") "Audiobook" else "Ebook", style = T.small, color = pal.text2) } }
        r.i("matchedBookId")?.takeIf { s == "available" }?.let { b -> Gap(); PrimaryBtn("Open the book", Modifier.fillMaxWidth(), Lu.BookOpen) { nav.open(bookScreen(b, null)) } }
        r.s("statusReason")?.takeIf { s in setOf("failed", "needs_review", "approved", "searching") }?.let { Gap(); Notice(it, if (s == "failed") Lu.TriangleAlert else Lu.Info) }; r.s("decisionNote")?.let { Gap(); Notice("${r.s("decidedByName") ?: "The approver"}: $it", Lu.MessageCircle) }
        if (s == "pending" && manager) { Gap(); Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { QuietBtn("Reject", Modifier.weight(1f), Lu.X, on = pal.danger) { decide = false }; PrimaryBtn("Approve", Modifier.weight(1f), Lu.Check, height = 48.dp) { decide = true } } }
        if (s in setOf("approved", "failed", "searching") && mayFetch(r)) { Gap(); PrimaryBtn(if (s == "failed") "Try another release" else "Find a release", Modifier.fillMaxWidth(), Lu.Search) { nav.open(releasesScreen(r)) } }; if (s == "needs_review" && mayFetch(r)) { Gap(); PrimaryBtn("Review the import", Modifier.fillMaxWidth(), Lu.ShieldCheck) { nav.open(importScreen(r)) } }
        d?.a("releaseUnits")?.takeIf { it.isNotEmpty() && s == "needs_review" }?.let { u -> SectionTitle("Which book is it?"); Card { u.forEachIndexed { i, x -> if (i > 0) Line(); CardRow(x.s("title") ?: x.str("primaryPath"), "${count(x.int("contentFileCount"), "file")} · ${bytes(x.long("sizeBytes"))}", onClick = { act("Filing this one") { Api.post("${fulfilment(r)}/downloads/${d.int("id")}/select-unit", jo("unitIndex" to x.int("index"))) } }) } } }
        if (s !in setOf("rejected", "cancelled")) { val at = if (s == "failed") (if (d != null) 3 else 2) else stepOf(s); SectionTitle("Progress") { CountText("Step ${at + 1} of 6") }; Card(pad = PaddingValues(16.dp)) { STEPS.forEachIndexed { i, n -> Row(Modifier.height(IntrinsicSize.Min)) { Column(Modifier.width(30.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) { Box(Modifier.size(24.dp), Alignment.Center) { if (i < at || s == "available") Ic(Lu.CircleCheck, "Done", pal.accent, 22.dp) else if (i == at) Ring(1f, 21.dp, if (s == "failed") pal.danger else pal.accent, width = 4.dp) else Ring(0f, 17.dp, width = 2.dp) }; if (i < 5) Box(Modifier.width(2.dp).weight(1f).background(if (i < at) pal.accent else pal.quietOn)) }
            Column(Modifier.padding(start = 12.dp, bottom = 17.dp)) { Text(if (i == at && s == "failed") "$n failed" else n, style = if (i == at) T.rowBold else T.body, color = if (i > at) pal.text2.copy(alpha = .6f) else pal.text); val t = when (i) { 0 -> r.s("createdAt"); 1 -> r.s("decidedAt"); 2 -> d?.s("grabbedAt"); 3 -> d?.s("completedAt"); 4 -> d?.s("importedAt"); else -> if (s == "available") r.s("updatedAt") else null }; if (i <= at) instant(t)?.let { Text((localDay(t)?.relative().orEmpty()) + ", " + it.time() + if (i == 1) (r.s("decidedByName")?.let { x -> " by $x" } ?: "") else "", style = T.small, color = pal.text2) } } } } } }
        d?.let { x -> val p = live?.d("progressPercent") ?: x.dbl("progressPercent"); val running = x.str("status") in setOf("queued", "downloading"); SectionTitle("Download") { CountText(percent(p)) }; Card(pad = PaddingValues(16.dp)) { Text(x.str("releaseTitle"), style = T.button); Bar((p / 100).toFloat(), Modifier.padding(vertical = 11.dp), height = 6.dp); Text("${bytes(live?.l("downloadedBytes") ?: x.long("downloadedBytes"))} of ${(x.l("totalBytes") ?: x.l("releaseSizeBytes"))?.let { bytes(it) } ?: "an unknown size"}", style = T.small, color = pal.text2)
            Text(listOfNotNull(instant(x.s("grabbedAt"))?.let { (if (x.b("automated")) "Picked by itself at " else "Picked by hand at ") + it.time() }, x.s("indexerName"), x.s("source")?.replace('_', ' ')?.replaceFirstChar(Char::uppercase), x.s("downloadClientName")?.let { "→ $it" }).joinToString(" · "), Modifier.padding(top = 5.dp), style = T.small, color = pal.text2); x.s("errorMessage")?.let { Text(it, Modifier.padding(top = 6.dp), style = T.small, color = pal.warn) }; if (running && (mine || manager)) { Gap(); OutlineBtn("Cancel download", Modifier.fillMaxWidth(), Lu.X) { stop = true } } } }
        SectionTitle("Details"); Card { val rows = listOfNotNull("Requested by" to (if (mine) "You" else r.s("requesterName") ?: r.str("requesterUsername")), "Asked" to (instant(r.s("createdAt"))?.let { "${localDay(r.s("createdAt"))?.monthDayYear()}, ${it.time()}" } ?: ""), r.s("decidedByName")?.let { (if (s == "rejected") "Rejected by" else "Approved by") to it }, "Files into" to (r.s("targetLibraryName") ?: "The default library"), "Fulfilment" to (if (r.b("selfServe")) "Self-served" else "By the people who look after requests"), r.sl("preferredFormats").takeIf { it.isNotEmpty() }?.let { "Formats" to it.joinToString(", ") { f -> f.uppercase() } }, r.s("language")?.let { "Language" to (languageName(it) ?: it) }, (r.s("isbn13") ?: r.s("isbn10"))?.let { "ISBN" to it }, r.i("publishedYear")?.let { "Published" to "$it" }, r.s("note")?.let { "Note" to it }, r.a("subscribers").size.takeIf { it > 1 }?.let { "Following" to count(it, "person", "people") }); rows.forEachIndexed { i, (n, v) -> if (i > 0) Line(); CardRow(n, value = v) } }
        r.o("companion")?.let { c -> SectionTitle("The other half"); RequestCard(c, null) { nav.open(requestScreen(c.int("id"), c)) } }
    } }
    if (cancel) RemoveFiles("Cancel this request?", if (others) "Others want this book too. They lose it as well." else "Nothing more is fetched for it.", "Cancel request", d != null, { cancel = false }) { f -> act("Request cancelled") { Api.post("/book-requests/$id/cancel", jo("deleteFiles" to f)) } }
    if (stop) RemoveFiles("Cancel the download?", "The request stays open, so another release can be picked.", "Cancel download", true, { stop = false }) { f -> act("Download cancelled") { Api.post("/book-requests/$id/downloads/${d!!.int("id")}/cancel", jo("deleteFiles" to f)) } }
    if (gone) RemoveFiles("Delete this request?", "It disappears for everyone, with its history. A book that is already filed stays.", "Delete", d != null, { gone = false }) { f -> act("Request deleted") { Api.delete("/admin/book-requests/$id", null, "deleteFiles" to f); nav.back() } }
    decide?.let { DecideSheet(r, it) { decide = null } }; if (filled) PickBook({ filled = false }) { b -> filled = false; act("Marked as fulfilled") { Api.post("/admin/book-requests/$id/fulfill", jo("matchedBookId" to b.id)) } }
    if (upload) RequestUpload(r) { upload = false }
    if (language) Sheet({ language = false }, "Language", tall = true) { c -> Card { (listOf<String?>(null) + listOf("en", "de", "fr", "es", "it", "nl", "pt", "pl", "sv", "da", "fi", "cs", "ru", "ja", "zh")).forEachIndexed { i, x -> if (i > 0) Line(); CheckRow(x?.let { languageName(it) } ?: "Any language", r.s("language") == x) { act(null) { Api.post("/book-requests/$id/language", jo("language" to x)) }; c() } } } }
}

@Composable
private fun RemoveFiles(title: String, text: String, action: String, ask: Boolean, onClose: () -> Unit, onYes: (Boolean) -> Unit) { var f by remember { mutableStateOf(false) }; Confirm(title, text, action, onClose = onClose, extra = if (ask) ({ ToggleRow("Delete the downloaded files too", f) { f = it } }) else null) { onYes(f) } }

/** Sends files from the phone for a request. The server says first what it makes of them. */
@Composable
private fun RequestUpload(r: J, onClose: () -> Unit) {
    val context = LocalContext.current; val scope = rememberCoroutineScope(); var files by remember { mutableStateOf<List<app.perigee.work.FileInfo>>(emptyList()) }; var plan by remember { mutableStateOf<J?>(null) }; var problem by remember { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }; var hold by remember { mutableStateOf(false) }; var unit by remember { mutableStateOf<Int?>(null) }; val base = fulfilment(r)
    fun body(l: List<app.perigee.work.FileInfo>) = l.map { jo("path" to it.name, "sizeBytes" to it.size) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { l -> if (l.isNotEmpty()) scope.launch { busy = true; problem = null; try { l.forEach { runCatching { context.contentResolver.takePersistableUriPermission(it, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } }; files = withContext(Dispatchers.IO) { l.map { FileReader.read(context, it) } }; plan = Api.post("$base/upload/plan", jo("files" to body(files))) as J; unit = plan!!.i("selectedUnitIndex") } catch (e: Exception) { problem = e.say() } finally { busy = false } } }
    val p = plan; val ok = p != null && p.str("status") in setOf("ready", "archive", "choose") && (p.str("status") != "choose" || unit != null)
    Sheet(onClose, "Upload files", r.str("title"), left = { c -> TextBtn("Cancel", onClick = c) }, right = { c -> SheetAction("Upload", ok, busy) { busy = true; scope.launch { try {
        val roles = p!!.a("files"); val send = files.filter { f -> roles.firstOrNull { it.str("path").endsWith(f.name) }?.let { x -> if (p.str("status") == "archive") x.str("role") == "archive" else x.str("role") != "skipped" && (unit == null || x.i("unitIndex") == unit) } ?: true }
        val up = (Api.post("$base/upload", jo("files" to body(send), "holdForReview" to hold)) as J).obj("upload").a("files"); Uploads.add(send.mapNotNull { f -> up.firstOrNull { it.str("path").endsWith(f.name) }?.let { Triple(f, jo("kind" to "book_request", "requestFileId" to it.int("id")), "For ${r.str("title")}") } }); Bus.send(Event.Requests); c()
    } catch (e: Exception) { problem = e.say() } finally { busy = false } } } }) {
        OutlineBtn(if (files.isEmpty()) "Choose files" else "Choose other files", Modifier.fillMaxWidth(), Lu.FolderOpen) { pick.launch(arrayOf("*/*")) }; if (busy) Loading()
        if (p != null) { Gap(); when (p.str("status")) { "wrong_medium" -> "These files are not the kind that was asked for."; "no_book" -> "No book was found in these files."; "several_archives" -> "Choose one archive at a time."; "file_too_large" -> "A file is larger than the server takes, which is ${bytes(p.long("maxFileSizeBytes"))}."; else -> null }?.let { Notice(it, Lu.TriangleAlert) }
            if (p.a("units").size > 1) { GroupLabel("Which book is it?"); Card { p.a("units").forEachIndexed { i, u -> if (i > 0) Line(); CheckRow(u.s("title") ?: "Book ${i + 1}", unit == u.int("index"), "${count(u.int("contentFileCount"), "file")} · ${bytes(u.long("sizeBytes"))}") { unit = u.int("index") } } } }
            GroupLabel("Files"); Card { p.a("files").forEachIndexed { i, f -> if (i > 0) Line(); CardRow(f.str("path").substringAfterLast('/'), listOfNotNull(bytes(f.long("sizeBytes")), if (f.str("role") == "skipped") "Left out" else null).joinToString(" · "), if (f.str("role") == "content") Lu.BookOpen else Lu.File) } }; Gap(); Card { ToggleRow("Review before filing", hold) { hold = it } } }
        problem?.let { Gap(); Notice(it, Lu.CircleAlert) }
    }
}

// Releases

private class ReleasesModel(val r: J, val e: Entry) {
    var data by mutableStateOf<J?>(null); var busy by mutableStateOf(false); var error by mutableStateOf<String?>(null); var sort by mutableStateOf("best"); var source by mutableStateOf<Int?>(null); val base = fulfilment(r); var change by mutableStateOf<J?>(null)
    init { load(false) }
    fun load(fresh: Boolean) { e.scope.launch { busy = true; error = null; try { data = if (change != null) Api.post("$base/releases/search", change!!) as J else Api.live("$base/releases", "refresh" to fresh) as J } catch (x: kotlinx.coroutines.CancellationException) { throw x } catch (x: Exception) { error = x.say() } finally { busy = false } } }
}
/** A release is on its way: show the request it belongs to, where the download can be followed. */
private fun Nav.fetched(r: J) { back(); if (top.screen.name != "request:${r.int("id")}") open(requestScreen(r.int("id"), r)) }

fun releasesScreen(r: J): Screen = Screen("releases:${r.int("id")}") { e -> Releases(e.hold { ReleasesModel(r, e) }) }

private fun list(fmt: J) = fmt.s("format")?.uppercase() ?: fmt.sl("formats").joinToString("/") { it.uppercase() }.ifEmpty { "Unknown format" }

@Composable
private fun Releases(m: ReleasesModel) {
    val nav = LocalNav.current; var change by remember { mutableStateOf(false) }; var magnet by remember { mutableStateOf(false) }; var open by remember { mutableStateOf<J?>(null) }; var sources by remember { mutableStateOf(false) }; val d = m.data
    Page("Releases", { nav.back() }, m.r.str("title"), actions = { IconBtn(Lu.RefreshCw, "Search again", !m.busy) { m.load(true) }; MenuBtn(Lu.EllipsisVertical, "More", listOf(block(Item("Change search", Lu.Pencil, enabled = !m.busy) { change = true }, Item("Use a magnet or .torrent", Lu.Magnet) { magnet = true })), width = 240) }) {
        if (d == null || m.busy) item { if (m.error != null) Failed(m.error!!) { m.load(true) } else Loading("Searching sources") }
        else {
            val c = d.obj("criteria"); val ix = d.a("indexers"); val all = d.a("releases"); val best = all.maxByOrNull { it.dbl("score") }
            item { Card { Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) { Text(c.s("activeIsbn")?.let { "ISBN $it" } ?: listOf(c.str("title"), c.sl("authors").joinToString(", ")).filter { it.isNotBlank() }.joinToString(" · "), Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis); TextBtn("Change") { change = true } }; Line(); Row(Modifier.fillMaxWidth().clickable { sources = !sources }.padding(16.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) { Text("${count(ix.size, "source")} · ${count(all.size, "release")}", color = pal.text2); Ic(if (sources) Lu.ChevronUp else Lu.ChevronDown, null, pal.text2, 18.dp) }
                if (sources) ix.forEach { x -> Line(); Row(Modifier.fillMaxWidth().padding(16.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) { Dot(colourOf(x.s("color")), 9.dp); Text(x.str("indexerName"), Modifier.weight(1f).padding(start = 10.dp)); Text(if (x.b("ok")) "${x.int("count")}" + if (x.int("filtered") > 0) ", ${x.int("filtered")} left out" else "" else when (x.s("failure")) { "unauthorized" -> "Refused the key"; "throttled" -> "Asks to wait"; "timeout" -> "Took too long"; "unreachable" -> "Can't be reached"; "unsupportedMedium" -> "Doesn't have this kind"; else -> x.s("error") ?: "Did not answer" }, style = T.small, color = if (x.b("ok")) pal.text2 else pal.warn) } } }
                Row(Modifier.padding(vertical = 12.dp), Arrangement.spacedBy(9.dp)) { val so = listOf("best" to "Best match", "seeders" to "Seeders", "size" to "Size", "new" to "Newest"); DropdownChip(so.first { it.first == m.sort }.second, so, m.sort, icon = Lu.ArrowUpDown, round = true) { m.sort = it }; DropdownChip(ix.firstOrNull { it.int("indexerId") == m.source }?.s("indexerName") ?: "Source", listOf<Pair<Int?, String>>(null to "Every source") + ix.map { it.int("indexerId") to it.str("indexerName") }, m.source, m.source != null, round = true) { m.source = it } }
                if (all.isEmpty()) { val none = d.int("configuredIndexerCount") == 0; Empty(Lu.Search, if (none) "No sources yet" else "No releases found", if (none) "An admin can add sources in the web app, under Requests. You can also use a magnet link or a .torrent file." else "Try other words, or a magnet link.", action = if (none) "Use a magnet" else "Change search") { if (none) magnet = true else change = true } } }
            val shown = all.filter { m.source == null || it.int("indexerId") == m.source }.let { l -> when (m.sort) { "seeders" -> l.sortedByDescending { it.int("seeders", -1) }; "size" -> l.sortedByDescending { it.long("sizeBytes") }; "new" -> l.sortedByDescending { it.str("publishedAt") }; else -> l.sortedByDescending { it.dbl("score") } } }
            fun row(x: J): @Composable () -> Unit = { ReleaseRow(x, ix.firstOrNull { it.int("indexerId") == x.int("indexerId") }, x === best) { open = x } }
            if (m.sort != "best") items(shown, { "${it.int("indexerId")}${it.str("guid")}" }) { row(it)() } else shown.groupBy { it.i("tier") ?: 99 }.toSortedMap().forEach { (t, l) -> item("t$t") { SectionTitle(l.first().s("tierName") ?: if (t == 99) (if (l.size == shown.size) "Releases" else "Anything else") else list(l.first())) { CountText((if (t != 99) "Tier $t · " else "") + "${l.size}") } }; items(l, { "$t-${it.int("indexerId")}${it.str("guid")}" }) { row(it)() } }
        }
    }
    if (change) ChangeSearch(m) { change = false }; if (magnet) MagnetSheet(m) { magnet = false }
    open?.let { x -> ReleaseSheet(m, x, d!!.a("indexers").firstOrNull { it.int("indexerId") == x.int("indexerId") }, d.a("releases").maxByOrNull { it.dbl("score") } === x) { open = null } }
}

@Composable private fun scoreColour(s: Double) = when { s >= 60 -> pal.good; s >= 30 -> pal.warn; else -> pal.text2 }

@Composable
private fun ReleaseRow(x: J, ix: J?, best: Boolean, onClick: () -> Unit) = Row(Modifier.fillMaxWidth().testTag("release").clickable(onClick = onClick).padding(vertical = 10.dp)) {
    val s = x.dbl("score"); val c = scoreColour(s); Box(Modifier.size(44.dp).background(c.copy(alpha = .18f), RoundedCornerShape(12.dp)), Alignment.Center) { Text("${s.toInt()}", style = T.rowBold, color = c) }
    Column(Modifier.weight(1f).padding(start = 13.dp)) { if (best) Row(verticalAlignment = Alignment.CenterVertically) { Ic(Lu.Zap, null, pal.accent, 12.dp); Text(" BEST MATCH", style = T.group.copy(fontSize = T.tiny.fontSize), color = pal.accent) }; Text(x.str("title"), style = T.body.copy(fontWeight = FontWeight.Medium), maxLines = 2, overflow = TextOverflow.Ellipsis)
        Row(Modifier.padding(top = 4.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(9.dp), Alignment.CenterVertically) { Ic(if (ix?.str("delivery") == "usenet") Lu.Globe else Lu.Magnet, ix?.str("delivery"), pal.text2, 13.dp); Text(x.str("indexerName"), style = T.small, color = colourOf(ix?.s("color"))); Text(list(x), style = T.small, color = pal.text2); x.l("sizeBytes")?.let { Text(bytes(it), style = T.small, color = pal.text2) }; if (x.has("seeders")) Text("↑${x.int("seeders")} ↓${x.int("leechers")}", style = T.small, color = if (x.int("seeders") == 0) pal.warn else pal.text2); if (x.b("freeleech")) Text("Free", style = T.small, color = pal.good); if (x.b("alreadyGrabbed")) Text("Tried before", style = T.small, color = pal.warn); Text(x.i("fileCount")?.let { count(it, "file") } ?: localDay(x.s("publishedAt"))?.monthDayYear().orEmpty(), style = T.small, color = pal.text2) } }
}

private fun reason(x: J): String = when (x.str("code")) { "isbnMatch" -> "ISBN matches"; "titleMatch" -> "Title matches"; "authorMatch" -> "Author matches"; "preferredFormat" -> "Format ${x.s("detail")?.uppercase() ?: "you prefer"}"; "knownFormat" -> "Known format"; "unknownFormat" -> "Unknown format"; "expectedSize" -> "Plausible size"; "suspiciousSize" -> "Odd size"; "seeders" -> "${x.s("detail") ?: "Some"} seeders"; "freeleech" -> "Free download"; "likelySeveralBooks" -> "Likely several books"; "abridged" -> "Abridged"; else -> x.str("code") }

@Composable
private fun ReleaseSheet(m: ReleasesModel, x: J, ix: J?, best: Boolean, onClose: () -> Unit) {
    val nav = LocalNav.current; val context = LocalContext.current; val scope = rememberCoroutineScope(); var inside by remember { mutableStateOf<J?>(null) }; var look by remember { mutableStateOf<String?>(null) }; var hold by remember { mutableStateOf(false) }; var busy by remember { mutableStateOf(false) }; var problem by remember { mutableStateOf<String?>(null) }; var clients by remember { mutableStateOf<List<J>>(emptyList()) }; var client by remember { mutableStateOf<Int?>(null) }; val usenet = ix?.str("delivery") == "usenet"; val key = arrayOf<Pair<String, Any?>>("indexerId" to x.int("indexerId"), "releaseGuid" to x.str("guid"))
    LaunchedEffect(Unit) { try { inside = Api.post("${m.base}/releases/inspect", jo(*key)) as J } catch (e: Exception) { look = e.say() } }
    LaunchedEffect(Unit) { clients = runCatching { Api.get((if (manager) "/admin/book-requests" else "/book-request-fulfilment") + "/download-clients").objects().filter { it.str("delivery") == (ix?.s("delivery") ?: "torrent") } }.getOrDefault(emptyList()) }
    val blocked = inside?.str("status") == "no_supported_file"
    Sheet(onClose, null, left = null, right = null, tall = true, footer = { Column(Modifier.background(pal.card).padding(horizontal = 16.dp, vertical = 10.dp)) { if (Session.has("book-request-review-hold")) Row(Modifier.fillMaxWidth().clickable { hold = !hold }.padding(vertical = 6.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) { Text("Review before filing"); Switch(hold) }; val to = clients.firstOrNull { it.int("id") == client } ?: clients.firstOrNull(); Text("Sends it to ${to?.s("name") ?: "the download program"}, then files it in ${m.r.s("targetLibraryName") ?: "the default library"}.", style = T.small, color = pal.text2); if (clients.size > 1) DropdownChip(to!!.str("name"), clients.map { it.int("id") to it.str("name") }, client) { client = it }; problem?.let { Text(it, Modifier.padding(vertical = 6.dp), style = T.small, color = pal.warn) }; Gap(8.dp)
        PrimaryBtn("Download", Modifier.fillMaxWidth(), Lu.ArrowDownToLine, enabled = !blocked, busy = busy) { busy = true; problem = null; scope.launch { try { Api.post("${m.base}/grab", joSet(*key, "downloadClientId" to client, "holdForReview" to if (hold) true else null)); Toasts.show("Download started"); Bus.send(Event.Requests); onClose(); nav.fetched(m.r) } catch (e: Exception) { problem = e.say() } finally { busy = false } } } } }) { close ->
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { val s = x.dbl("score"); Ring((s / 100).toFloat().coerceIn(0f, 1f), 66.dp, scoreColour(s), width = 6.dp) { Text("${s.toInt()}", style = T.figure) }; IconBtn(Lu.X, "Close", onClick = close) }
        if (best) Text("BEST MATCH", Modifier.padding(top = 10.dp), style = T.group, color = pal.accent); Text(list(x) + (x.i("tier")?.let { if (it == 1) ", your first tier" else ", tier $it" } ?: ""), Modifier.padding(top = 6.dp), color = pal.text2); Text(x.str("title"), Modifier.padding(vertical = 6.dp), style = T.section)
        Row(verticalAlignment = Alignment.CenterVertically) { Dot(colourOf(ix?.s("color")), 9.dp); Text("  ${x.str("indexerName")} · ${if (usenet) "Usenet" else "Torrent"}", color = pal.text2) }; x.s("infoUrl")?.let { u -> TextBtn("View on ${x.str("indexerName")}", trailing = Lu.ExternalLink) { browse(context, u) } }
        inside?.let { i -> if (i.str("status") == "multiple_supported_files") Notice("Several books are inside. You can choose one after the download.", Lu.Info); if (blocked) Notice("There is no book in it that this server can use.", Lu.TriangleAlert) }
        Gap(); Card(pad = PaddingValues(15.dp)) { listOfNotNull("SIZE" to (x.l("sizeBytes")?.let(::bytes) ?: "Unknown"), if (!usenet) "SEEDERS" to "${x.i("seeders") ?: "?"}" else "GRABS" to "${x.i("grabs") ?: "?"}", if (!usenet) "LEECHERS" to "${x.i("leechers") ?: "?"}" else null, "FILES" to "${inside?.i("totalFiles") ?: x.i("fileCount") ?: "?"}", "ADDED" to (localDay(x.s("publishedAt"))?.monthDayYear() ?: "Unknown")).chunked(3).forEach { row -> Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) { row.forEach { (n, v) -> Column(Modifier.weight(1f)) { Text(n, style = T.group.copy(fontSize = T.tiny.fontSize), color = pal.text2); Text(v, style = T.rowBold) } }; repeat(3 - row.size) { Spacer(Modifier.weight(1f)) } } }; val more = listOfNotNull(x.s("language")?.let { languageName(it) }, x.sl("narrators").takeIf { it.isNotEmpty() }?.let { "Read by ${it.joinToString(", ")}" }, if (x.b("abridged")) "Abridged" else null); if (more.isNotEmpty()) Text(more.joinToString(" · "), style = T.small, color = pal.text2) }
        SectionTitle("Why it scored ${x.dbl("score").toInt()}") { CountText("out of 100") }; Card(pad = PaddingValues(15.dp)) { x.a("reasons").forEachIndexed { i, y -> if (i > 0) Gap(10.dp); val p = y.int("points"); Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Text(reason(y)); Text(if (p >= 0) "+$p" else "−${-p}", style = T.button, color = if (p >= 0) pal.good else pal.warn) }; Bar((kotlin.math.abs(p) / 60f).coerceAtMost(1f), Modifier.padding(top = 5.dp), if (p >= 0) pal.good else pal.warn, 5.dp) } }
        SectionTitle("What's inside"); val i = inside; Card(pad = PaddingValues(15.dp)) { if (i == null) { if (look != null) Text(look!!, color = pal.text2) else Row { Blob(20.dp); Text("  Looking inside", color = pal.text2) } } else { val u = i.a("units"); Text(if (blocked) "Nothing usable" else if (u.isEmpty()) "The list of files is not known before the download." else "✓ ${if (u.size == 1) "One ${u[0].str("mediaKind")}" else "${u.size} books"}, ${count(i.i("totalFiles") ?: i.a("files").size, "file")}", color = if (blocked) pal.warn else pal.good); i.a("files").take(40).forEach { f -> Row(Modifier.fillMaxWidth().padding(top = 9.dp)) { Text(f.str("path").substringAfterLast('/'), Modifier.weight(1f), style = T.small, color = if (f.b("bookFile")) pal.text else pal.text2); Text(f.l("sizeBytes")?.let(::bytes).orEmpty(), Modifier.padding(start = 10.dp), style = T.small, color = pal.text2) } } } }
    }
}

@Composable
private fun ChangeSearch(m: ReleasesModel, onClose: () -> Unit) { val c = m.data?.obj("criteria") ?: m.r; var t by remember { mutableStateOf(c.str("title")) }; var a by remember { mutableStateOf(c.sl("authors").joinToString(", ")) }; var n by remember { mutableStateOf(c.s("activeIsbn").orEmpty()) }; Sheet(onClose, "Change search", left = { x -> TextBtn("Cancel", onClick = x) }, right = { x -> SheetAction("Search", t.isNotBlank()) { m.change = joSet("title" to t.trim(), "authors" to a.split(',').map { it.trim() }.filter { it.isNotEmpty() }, "isbn" to n.trim().ifEmpty { null }); m.load(true); x() } }) { Card { LabeledInput("Title", t, { t = it }, "Title", single = true); Line(); LabeledInput("Author", a, { a = it }, "Author", single = true); Line(); LabeledInput("ISBN", n, { n = it }, "None", single = true) }; val all = c.sl("isbns"); if (all.size > 1) { GroupLabel("Other editions"); Chips { all.forEach { Chip(it, n == it, round = true) { n = it } } } }; if (m.change != null) TextBtn("Back to the request's own words") { m.change = null; m.load(true); onClose() } } }

@Composable
private fun MagnetSheet(m: ReleasesModel, onClose: () -> Unit) {
    val nav = LocalNav.current; val context = LocalContext.current; val scope = rememberCoroutineScope(); var link by remember { mutableStateOf("") }; var file by remember { mutableStateOf<Pair<String, String>?>(null) }; var busy by remember { mutableStateOf(false) }; var problem by remember { mutableStateOf<String?>(null) }; var hold by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u: Uri? -> if (u != null) scope.launch { runCatching { withContext(Dispatchers.IO) { val b = context.contentResolver.openInputStream(u)!!.use { it.readBytes() }; if (b.size > 2 * 1024 * 1024) throw java.io.IOException("This file is too large for a .torrent."); (FileReader.name(context, u)) to android.util.Base64.encodeToString(b, android.util.Base64.NO_WRAP) } }.onSuccess { file = it; link = "" }.onFailure { problem = it.say() } } }
    Sheet(onClose, "Magnet or .torrent", left = { c -> TextBtn("Cancel", onClick = c) }, right = { c -> SheetAction("Download", link.trim().startsWith("magnet:") || file != null, busy) { busy = true; scope.launch { try { Api.post("${m.base}/grab", joSet("magnet" to link.trim().ifEmpty { null }, "torrentFileBase64" to file?.second, "torrentFileName" to file?.first, "holdForReview" to if (hold) true else null)); Toasts.show("Download started"); Bus.send(Event.Requests); c(); nav.fetched(m.r) } catch (e: Exception) { problem = e.say() } finally { busy = false } } } }) {
        TextArea(link, { link = it; file = null }, "magnet:?xt=…", lines = 4); Gap(); OutlineBtn(file?.first ?: "Choose a .torrent file", Modifier.fillMaxWidth(), Lu.File) { pick.launch(arrayOf("application/x-bittorrent", "application/octet-stream", "*/*")) }; Gap(); Card { ToggleRow("Review before filing", hold) { hold = it } }; problem?.let { Gap(); Notice(it, Lu.CircleAlert) }
    }
}

// Checking an import

fun importScreen(r: J): Screen = Screen("import:${r.int("id")}") { e ->
    val nav = LocalNav.current; val scope = rememberCoroutineScope(); val base = fulfilment(r); val l = e.hold { Loader(e.scope, { it == Event.Requests }) { Api.obj("$base/review") } }; var busy by remember { mutableStateOf(false) }; var drop by remember { mutableStateOf<Boolean?>(null) }
    fun act(done: String, what: suspend () -> Unit) { busy = true; scope.launch { try { what(); Toasts.show(done); Bus.send(Event.Requests); nav.back() } catch (x: Exception) { Toasts.show(x.say()) } finally { busy = false } } }
    Page("Needs review", { nav.back() }, r.str("title")) { item { val d = l.data; if (d == null) { if (l.error != null) Failed(l.error!!.say()) { l.refresh() } else Loading(); return@item }
        r.s("statusReason")?.let { Notice(it, Lu.TriangleAlert); Gap() }; val v = d.o("verification")
        if (d.b("hasCover")) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) { Column(Modifier.weight(1f)) { GroupLabel("Asked for"); RemoteCover(r.s("coverUrl"), r.str("title"), null, Modifier.size(110.dp, 162.dp)) }; Column(Modifier.weight(1f)) { GroupLabel("Arrived"); RemoteCover(Api.url("$base/review/cover").removePrefix("https://${app.perigee.net.Server.HOST}"), r.str("title"), null, Modifier.size(110.dp, 162.dp)) } }
        if (v != null) { SectionTitle("Asked for and arrived") { CountText("Score ${v.dbl("score").toInt()}, needs ${v.dbl("threshold").toInt()}") }; Card { v.a("rows").forEachIndexed { i, x -> if (i > 0) Line(); Row(Modifier.fillMaxWidth().padding(15.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(when (x.str("field")) { "authors" -> "Author"; "isbn13" -> "ISBN"; else -> x.str("field").replaceFirstChar(Char::uppercase) }.uppercase(), style = T.group, color = pal.text2); Text(x.s("requested") ?: "Not given", Modifier.padding(top = 3.dp)); Text(x.s("imported") ?: "Not in the file", color = when (x.str("verdict")) { "match" -> pal.good; "mismatch" -> pal.warn; else -> pal.text2 }) }; Ic(when (x.str("verdict")) { "match" -> Lu.CircleCheck; "mismatch" -> Lu.CircleX; else -> Lu.CircleHelp }, x.str("verdict"), when (x.str("verdict")) { "match" -> pal.good; "mismatch" -> pal.warn; else -> pal.text2 }) } } } }
        d.o("edition")?.let { x -> val rows = listOfNotNull(x.s("publisher")?.let { "Publisher" to it }, x.s("publishedDate")?.let { "Published" to it }, x.s("language")?.let { "Language" to (languageName(it) ?: it) }, x.i("pageCount")?.let { "Pages" to "$it" }, x.sl("narrators").takeIf { it.isNotEmpty() }?.let { "Narrator" to it.joinToString(", ") }, x.l("durationSeconds")?.let { "Length" to spanSeconds(it) }); if (rows.isNotEmpty()) { SectionTitle("This edition"); Card { rows.forEachIndexed { i, (n, t) -> if (i > 0) Line(); CardRow(n, value = t) } } } }
        SectionTitle("Files") { d.l("totalSizeBytes")?.let { CountText(bytes(it)) } }; Card { d.a("files").forEachIndexed { i, f -> if (i > 0) Line(); CardRow(f.str("fileName"), listOfNotNull(f.s("format")?.uppercase(), f.l("fileSize")?.let(::bytes)).joinToString(" · ")) } }
        Gap(20.dp); PrimaryBtn("File it anyway", Modifier.fillMaxWidth(), Lu.Check, enabled = d.b("canFile"), busy = busy) { act("Filed") { Api.post("$base/force-file") } }; Gap(10.dp); OutlineBtn("Discard and pick another", Modifier.fillMaxWidth(), Lu.RotateCw) { drop = true }; TextBtn("Discard this import", Modifier.fillMaxWidth(), color = pal.danger) { drop = false }
    } }
    drop?.let { again -> Confirm("Discard this import?", "The files that arrived are deleted. The request goes back to looking for a release.", "Discard", onClose = { drop = null }) { busy = true; scope.launch { try { Api.post("$base/discard-import"); Bus.send(Event.Requests); nav.back(); if (again) nav.open(releasesScreen(r)) } catch (x: Exception) { Toasts.show(x.say()) } finally { busy = false } } } }
}
