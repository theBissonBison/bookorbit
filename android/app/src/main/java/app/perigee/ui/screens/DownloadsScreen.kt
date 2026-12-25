package app.perigee.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import app.perigee.ui.kit.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.perigee.core.Event
import app.perigee.core.ago
import app.perigee.core.bytes
import app.perigee.core.count
import app.perigee.core.percent
import app.perigee.core.relative
import app.perigee.data.Book
import app.perigee.data.Books
import app.perigee.data.Kind
import app.perigee.data.Sort
import app.perigee.data.kindOf
import app.perigee.data.rule
import app.perigee.net.Session
import app.perigee.ui.*
import app.perigee.ui.kit.*
import app.perigee.ui.theme.T
import app.perigee.ui.theme.fit
import app.perigee.ui.theme.pal
import app.perigee.work.Dl
import app.perigee.work.Downloads
import app.perigee.work.Net
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId

private class DownloadsModel(e: Entry) {
    val reading = Loader(e.scope, { it is Event.Books || it is Event.Progress || it == Event.Resume }) { Books.page("/books/query", Books.body(0, Sort("lastReadAt", "desc"), listOf(rule("readStatus", "includesAny", listOf("reading", "rereading"))), size = 50)).items }
    var picked by mutableStateOf<Set<Int>?>(null); var sort by mutableStateOf("recent")
}
fun downloadsScreen(): Screen = Screen("downloads") { e -> DownloadsPage(e.hold { DownloadsModel(e) }) }

private val TYPES = listOf(Kind.Audio to "Audiobooks", Kind.Ebook to "Ebooks", Kind.Pdf to "PDFs", Kind.Comic to "Comics")
@Composable private fun typeColour(k: Kind): Color = when (k) { Kind.Audio -> pal.accent; Kind.Ebook -> pal.fit(Color(0xFF4ADE80)); Kind.Pdf -> pal.fit(Color(0xFFF87171)); else -> pal.fit(Color(0xFF60A5FA)) }
private fun kindOf(d: Dl): Kind = if (d.audio) Kind.Audio else kindOf(d.formats.firstOrNull())
private fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate().relative().lowercase()
/** What storing a book takes: everything that can be read or heard in it. */
private fun need(b: Book) = b.files.filter { it.content && it.kind != Kind.None }.sumOf { it.size }

@Composable
private fun DownloadsPage(m: DownloadsModel) {
    val nav = LocalNav.current; val list = rememberLazyListState()
    val all = Downloads.all.nowState().values
    val done = all.filter { it.stored }; val coming = all.filter { !it.stored }.sortedBy { it.added }
    val missing = m.reading.data.orEmpty().filter { b -> all.none { it.id == b.id } && b.primary != null }
    val may = Session.can("library_download")
    Net.metered.nowState()
    var clear by remember { mutableStateOf<List<Dl>?>(null) }; var storage by remember { mutableStateOf(false) }
    LaunchedEffect(nav.again[Tab.Downloads]) { if ((nav.again[Tab.Downloads] ?: 0) > 0) list.animateScrollToItem(0) }
    LaunchedEffect(Unit) { withContext(app.perigee.net.Quietly()) { Downloads.refreshCards() } }
    val finished = done.filter { it.book.status?.finished == true }
    val picked = m.picked
    Page(if (picked == null) "Downloads" else count(picked.size, "book") + " selected", if (picked == null) null else ({ m.picked = null }), close = true, state = list, onRefresh = { m.reading.refresh(pull = true) }, refreshing = m.reading.pulled, actions = {
        if (picked != null) { TextBtn("All") { m.picked = done.map { it.id }.toSet() }; IconBtn(Lu.Trash2, "Remove downloads", picked.isNotEmpty(), tint = pal.danger) { clear = done.filter { it.id in picked } } }
        else if (all.isNotEmpty()) MenuBtn(Lu.EllipsisVertical, "More", listOf(Block(listOf("recent" to "Recently opened", "title" to "Title", "size" to "Size", "added" to "Date downloaded").map { (id, n) -> Item(n, checked = m.sort == id) { m.sort = id } }, "Sort"), block(Item("Select", Lu.CircleCheck, enabled = done.isNotEmpty()) { m.picked = emptySet() }, Item("Storage", Lu.HardDrive) { storage = true }),
            block(if (coming.isNotEmpty()) Item("Cancel all downloads", Lu.X) { Downloads.cancelAll() } else null, Item("Remove finished books", Lu.CircleCheck, enabled = finished.isNotEmpty()) { clear = finished }, Item("Remove all", Lu.Trash2, enabled = done.isNotEmpty(), danger = true) { clear = done })), width = 240)
    }) {
        item { Head(done, coming, missing) { storage = true } }
        if (picked == null) {
            if (all.isEmpty()) {
                if (missing.isNotEmpty()) { item { SectionTitle("Your reading") { CountText("${missing.size}") } }; items(missing, { "m${it.id}" }) { Missing(it, may) }; if (may) item { Gap(); PrimaryBtn("Download all · ${bytes(missing.sumOf(::need))}", Modifier.fillMaxWidth(), Lu.Download) { Downloads.add(missing) } } }
                item { TextBtn("Browse library", Modifier.padding(top = 10.dp), trailing = Lu.ChevronRight) { nav.select(Tab.Library) } }
            }
            if (coming.isNotEmpty()) { item { SectionTitle("Arriving") { CountText("${coming.size}") }; if (Downloads.waitingForWifi) { Notice("Waiting for Wi-Fi", Lu.WifiOff, action = "Download now", onAction = { Downloads.anyNetwork = true; Downloads.schedule(true) }); Gap(10.dp) } }; items(coming, { "c${it.id}" }) { Arriving(it) } }
            if (all.isNotEmpty() && missing.isNotEmpty()) { item { SectionTitle("Not on this phone") { CountText(bytes(missing.sumOf(::need))); if (may) TextBtn("Download all") { Downloads.add(missing) } } }; items(missing, { "m${it.id}" }) { Missing(it, may) } }
        }
        val sorted = when (m.sort) { "title" -> done.sortedBy { it.book.title.lowercase() }; "size" -> done.sortedByDescending { it.size }; "added" -> done.sortedByDescending { it.done ?: it.added }; else -> done.sortedByDescending { it.opened ?: it.done ?: 0 } }
        stored("Not started", sorted.filter { it.book.status?.finished != true && (it.book.progress ?: 0.0) <= 0 }, m); stored("Reading", sorted.filter { it.book.status?.finished != true && (it.book.progress ?: 0.0) > 0 }, m); stored("Finished", sorted.filter { it.book.status?.finished == true }, m)
        if (all.isNotEmpty()) item { Footnote("Removing a download keeps your progress, notes and bookmarks.") }
    }
    clear?.let { l -> Confirm("Remove ${count(l.size, "download")}?", "This frees ${bytes(l.sumOf { it.size })}. Your progress, notes and bookmarks are kept.", "Remove", onClose = { clear = null }) { Downloads.remove(l.map { it.id }); m.picked = null } }
    if (storage) StorageSheet(done) { storage = false }
}

@Composable
private fun Head(done: List<Dl>, coming: List<Dl>, missing: List<Book>, onStorage: () -> Unit) = Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
    val (free, total) = remember(done.size) { Downloads.freeSpace() }
    val big = T.bookTitle.copy(fontSize = 38.sp, lineHeight = 46.sp)
    Text("ON THIS PHONE", style = T.group, color = pal.text2)
    if (done.isEmpty() && coming.isEmpty()) { Text("Nothing yet.", style = big); Text(if (missing.isEmpty()) "Download a book from its page and it opens here with no connection." else "The ${if (missing.size == 1) "book" else "${missing.size} books"} you're reading take${if (missing.size == 1) "s" else ""} ${bytes(missing.sumOf(::need))}. Download them and they open here with no connection.", Modifier.padding(top = 6.dp), color = pal.text2); return@Column }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.Bottom) { Text(bytes(done.sumOf { it.size }), style = big); Column(horizontalAlignment = Alignment.End) { Text("${bytes(free)} free", style = T.button); Text("of ${bytes(total)}", style = T.small, color = pal.text2) } }
    Text(if (done.isEmpty()) "Nothing is ready without a connection yet." + (coming.firstOrNull()?.let { " ${it.book.title} is on its way." } ?: "") else "${count(done.size, "book")} ready without a connection.", Modifier.padding(top = 5.dp), color = pal.text2)
    if (done.isNotEmpty()) {
        val by = TYPES.map { (k, n) -> Triple(k, n, done.filter { kindOf(it) == k }.sumOf { it.size }) }.filter { it.third > 0 }; val sum = by.sumOf { it.third }.coerceAtLeast(1)
        Column(Modifier.fillMaxWidth().clickable(onClickLabel = "Storage", onClick = onStorage).padding(top = 14.dp, bottom = 6.dp)) {
            Row(Modifier.fillMaxWidth().height(11.dp).clip(Pill)) { by.forEach { (k, _, n) -> Box(Modifier.weight((n.toFloat() / sum).coerceAtLeast(.02f)).fillMaxHeight().background(typeColour(k))) } }
            Row(Modifier.fillMaxWidth().padding(top = 9.dp), verticalAlignment = Alignment.CenterVertically) { Chips(Modifier.weight(1f), 14.dp) { by.forEach { (k, n, s) -> Row(verticalAlignment = Alignment.CenterVertically) { Dot(typeColour(k), 9.dp); Text("  $n ${bytes(s)}", style = T.small, color = pal.text2) } } }; Ic(Lu.ChevronRight, null, pal.text2, 19.dp) }
        }
    }
}

@Composable
private fun Missing(b: Book, may: Boolean) { val nav = LocalNav.current; Row(Modifier.fillMaxWidth().clickable { nav.open(bookScreen(b.id, b)) }.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) { Thumb(b, 44.dp); Column(Modifier.weight(1f).padding(horizontal = 14.dp)) { Text(b.title, style = T.rowBold, maxLines = 2, overflow = TextOverflow.Ellipsis); Text(listOfNotNull(b.progress?.let { percent(it) }, b.format?.uppercase(), bytes(need(b))).joinToString(" · "), style = T.small, color = pal.text2) }; if (may) RoundBtn(Lu.ArrowDownToLine, "Download ${b.title}", 42.dp) { Downloads.add(listOf(b)) } } }

@Composable
private fun Arriving(d: Dl) {
    val nav = LocalNav.current; val bad = d.state == "failed"
    Card(Modifier.padding(bottom = 10.dp)) { Row(Modifier.clickable { nav.open(bookScreen(d.id, d.book)) }.padding(start = 13.dp, top = 12.dp, bottom = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Thumb(d.book, 44.dp)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) { Text(d.book.title, style = T.rowBold, maxLines = 1, overflow = TextOverflow.Ellipsis); Gap(6.dp); if (!bad) Bar(d.fraction); Text(if (bad) d.error ?: "The download failed." else listOf(if (d.audio) "AUDIO" else d.formats.firstOrNull()?.uppercase().orEmpty(), if (d.state == "queued") (if (Downloads.waitingForWifi) "Waiting for Wi-Fi" else "Waiting") else "${(d.fraction * 100).toInt()}%").filter { it.isNotEmpty() }.joinToString(" · "), Modifier.padding(top = 6.dp), style = T.small, color = if (bad) pal.danger else pal.text2) }
        if (bad) TextBtn("Try again") { Downloads.retry(d.id) }
        IconBtn(Lu.X, "Cancel download of ${d.book.title}", size = 20.dp) { Downloads.remove(listOf(d.id)) }
    } }
}

private fun LazyListScope.stored(title: String, list: List<Dl>, m: DownloadsModel) {
    if (list.isEmpty()) return
    item { SectionTitle(title) { CountText("${list.size}") } }
    items(list, { "d${it.id}" }) { d -> Stored(d, m) }
}

@Composable
private fun Stored(d: Dl, m: DownloadsModel) {
    val nav = LocalNav.current; val b = d.book; var menu by remember { mutableStateOf(false) }; val picked = m.picked
    Box { Row(Modifier.fillMaxWidth().press(b.title, { menu = true }) { if (picked != null) m.picked = picked.let { if (d.id in it) it - d.id else it + d.id } else nav.read(b) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (picked != null) Box(Modifier.padding(end = 12.dp)) { Ic(if (d.id in picked) Lu.CircleCheck else Lu.Circle, if (d.id in picked) "Selected" else "Not selected", if (d.id in picked) pal.accent else pal.text2) }
        Thumb(b, 52.dp)
        Column(Modifier.weight(1f).padding(start = 15.dp)) {
            Row { Text(b.title, Modifier.weight(1f).clickable(picked == null, onClickLabel = "Book page") { nav.open(bookScreen(b.id, b)) }, style = T.rowBold.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold), maxLines = 2, overflow = TextOverflow.Ellipsis); Text(bytes(d.size), Modifier.padding(start = 10.dp), style = T.small, color = pal.text2) }
            Text(b.author, style = T.small, color = pal.text2, maxLines = 1); val p = b.progress ?: 0.0
            Text(listOfNotNull(d.formats.firstOrNull()?.uppercase(), if (p > 0) percent(p) else null, d.opened?.let { "Opened ${day(it)}" } ?: d.done?.let { "Downloaded ${day(it)}" }).joinToString(" · "), style = T.small, color = pal.text2); if (p > 0 && b.status?.finished != true) Bar((p / 100).toFloat(), Modifier.padding(top = 6.dp), height = 3.dp)
        }
    }; Menu(menu, listOf(block(Item(readLabel(b), Lu.BookOpen) { nav.read(b) }, Item("Book page", Lu.Info) { nav.open(bookScreen(b.id, b)) }, Item("Select", Lu.CircleCheck) { m.picked = setOf(d.id) }), block(Item("Remove download", Lu.Trash2, bytes(d.size), danger = true) { Downloads.remove(listOf(d.id)) }))) { menu = false } }
}

@Composable
private fun StorageSheet(done: List<Dl>, onClose: () -> Unit) = Sheet(onClose, "Storage", bytes(done.sumOf { it.size }), tall = true) {
    if (done.isEmpty()) Text("Nothing is stored on this phone.", Modifier.padding(12.dp), color = pal.text2)
    TYPES.forEach { (k, n) -> done.filter { kindOf(it) == k }.sortedByDescending { it.size }.takeIf { it.isNotEmpty() }?.let { l -> GroupLabel("$n · ${bytes(l.sumOf { it.size })}") { TextBtn("Remove all", color = pal.danger) { Downloads.remove(l.map { it.id }) } }; Card { l.forEachIndexed { i, d -> if (i > 0) Line(); CardRow(d.book.title, if (d.auto) "Stored when opened" else "Stored by you", value = bytes(d.size)) { IconBtn(Lu.Trash2, "Remove ${d.book.title}", tint = pal.text2, size = 19.dp) { Downloads.remove(listOf(d.id)) } } } } } }
    val (free, total) = Downloads.freeSpace(); Footnote("${bytes(free)} of ${bytes(total)} is free on this phone.")
}
