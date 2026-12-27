package app.perigee.ui.screens

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.perigee.core.*
import app.perigee.data.Book
import app.perigee.data.Covers
import app.perigee.data.formatColour
import app.perigee.net.Api
import app.perigee.ui.*
import app.perigee.ui.kit.*
import app.perigee.ui.theme.T
import app.perigee.ui.theme.fit
import app.perigee.ui.theme.pal
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate

private val OUTCOMES = listOf("completed" to "Finished", "skimmed" to "Skimmed", "abandoned" to "Abandoned")

private class HistoryModel(val e: Entry, first: Book?) {
    var book by mutableStateOf(first); var year by mutableStateOf(if (first == null) LocalDate.now().year else null); var quarter by mutableStateOf<Int?>(null); var outcomes by mutableStateOf(setOf("completed")); var newest by mutableStateOf(true); var q by mutableStateOf(""); var covers by mutableStateOf(false)
    val reads = mutableStateListOf<J>(); var total by mutableIntStateOf(-1); var error by mutableStateOf<String?>(null); var months by mutableStateOf<List<J>>(emptyList()); var summary by mutableStateOf<J?>(null); var busy by mutableStateOf(false)
    private var job: Job? = null
    fun query(offset: Int, limit: Int = 60) = arrayOf<Pair<String, Any?>>("year" to year, "quarter" to quarter.takeIf { year != null }, "outcomes" to outcomes.toList().ifEmpty { null }, "search" to q.trim().ifEmpty { null }, "bookId" to book?.id, "sort" to if (newest) "newest" else "oldest", "offset" to offset, "limit" to limit)
    init { reload(); e.scope.launch { Bus.events.collect { if (it is Event.Books || it is Event.Progress || it == Event.Resume) { delay(200); reload() } } } }
    fun reload(wait: Long = 0) { job?.cancel(); job = e.scope.launch { delay(wait); busy = true; try { val r = Api.obj("/reading-history", *query(0)); reads.clear(); reads += r.a("items"); total = r.int("total"); if (r.has("months")) months = r.a("months"); summary = Api.obj("/reading-history/summary", "year" to year, "quarter" to quarter.takeIf { year != null }); error = null } catch (x: CancellationException) { throw x } catch (x: Exception) { error = x.say() } finally { busy = false } } }
    fun more() { if (busy || reads.size >= total) return; job = e.scope.launch { busy = true; try { reads += Api.obj("/reading-history", *query(reads.size)).a("items") } catch (x: CancellationException) { throw x } catch (_: Exception) { } finally { busy = false } } }
    suspend fun all(): List<J> { val out = ArrayList<J>(); while (true) { val r = Api.obj("/reading-history", *query(out.size, 200)); out += r.a("items"); if (r.a("items").isEmpty() || out.size >= r.int("total") || out.size > 20_000) return out } }
}

fun historyScreen(book: Book? = null): Screen = Screen("history") { e -> HistoryPage(e.hold { HistoryModel(e, book) }) }
private fun J.light() = Book.light(int("bookId"), s("title"), sl("authors"), s("coverVersion"), s("coverVersion") != null, s("format"))

@Composable
private fun HistoryPage(m: HistoryModel) {
    val nav = LocalNav.current; val context = LocalContext.current; val scope = rememberCoroutineScope(); var open by remember { mutableStateOf<J?>(null) }; val s = m.summary; val now = LocalDate.now().year
    fun export(kind: String) = scope.launch { try { val l = m.all(); val f = File(File(context.cacheDir, "shared").apply { mkdirs() }, "reading-history.$kind"); withContext(Dispatchers.IO) { f.writeText(if (kind == "json") l.toJson().toString() else csv(l)) }; share(context, f, if (kind == "json") "application/json" else "text/csv", f.name) } catch (x: Exception) { Toasts.show(x.say()) } }
    val outs = s?.obj("outcomes") ?: EMPTY
    Page("History", { nav.back() }, if (m.total < 0) null else count(m.total, "read") + (m.year?.let { " in $it" } ?: ""), onRefresh = { m.reload() }, actions = {
        MenuBtn(Lu.ListFilter, "Filter", listOf(Block(OUTCOMES.map { (id, n) -> Item(n, desc = count(outs.int(id), "read"), checked = id in m.outcomes, stay = true) { m.outcomes = m.outcomes.let { if (id in it) (it - id).ifEmpty { it } else it + id }; m.reload() } }, "Outcome"), Block(listOf(true to "Newest first", false to "Oldest first").map { (v, n) -> Item(n, checked = m.newest == v) { m.newest = v; m.reload() } }, "Order")), tint = if (m.outcomes != setOf("completed")) pal.accent else pal.text)
        MenuBtn(Lu.EllipsisVertical, "More", listOf(block(Item("Share image", Lu.Image, enabled = m.total > 0) { scope.launch { try { Toasts.show("Making the picture"); savePicture(context, poster(context, m.all(), m.year?.let { "My $it in books" } ?: "My books"), "my-books${m.year?.let { "-$it" } ?: ""}") } catch (x: Exception) { Toasts.show(x.say()) } } }, Item("Export", Lu.FileDown, enabled = m.total > 0, sub = listOf(block(Item("CSV, for a spreadsheet", Lu.FileText) { export("csv") }, Item("JSON", Lu.FileText) { export("json") }))))))
    }) {
        item {
            SearchBox(m.q, { m.q = it; m.reload(300) }, "Search books"); Gap()
            m.book?.let { b -> Chip(b.title, true, trailing = Lu.CircleX, round = true) { m.book = null; m.year = now; m.reload() }; Gap() }
            val years = s?.a("years").orEmpty().map { it.int("year") to it.int("reads") }.let { l -> if (l.any { it.first == now }) l else listOf(now to 0) + l }.sortedByDescending { it.first }.distinctBy { it.first }.take(120)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) { years.forEach { (y, n) -> Chip("$y $n", m.year == y, round = true) { m.year = y; m.reload() } }; Chip("All time", m.year == null, round = true) { m.year = null; m.quarter = null; m.reload() } }; Gap()
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) { if (m.year != null) DropdownChip(m.quarter?.let { "Q$it" } ?: "Whole year", listOf<Pair<Int?, String>>(null to "Whole year", 1 to "Q1", 2 to "Q2", 3 to "Q3", 4 to "Q4"), m.quarter, m.quarter != null, round = true) { m.quarter = it; m.reload() } else Spacer(Modifier.width(1.dp)); Box(Modifier.width(190.dp)) { Segmented(listOf(Seg(false, "List"), Seg(true, "Covers")), m.covers) { m.covers = it } } }
            if (s != null && m.year != null && m.book == null && s.int("reads") > 0) { Gap(14.dp); Card(Modifier.clickable { nav.open(numbersScreen(m.year!!)) }, PaddingValues(16.dp)) { Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Text("${m.year} in numbers", style = T.rowBold); Ic(Lu.ChevronRight, null, pal.text2, 19.dp) }; Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.Bottom) { listOf(s.int("reads") to "reads", s.int("books") to "books", s.int("rereads") to "rereads").forEach { (n, t) -> Column(Modifier.weight(1f)) { Text("$n", style = T.figure); Text(t, style = T.small, color = pal.text2) } }; val max = s.a("months").maxOfOrNull { it.int("reads") }?.coerceAtLeast(1) ?: 1; Row(Modifier.weight(1.4f).height(44.dp), Arrangement.spacedBy(3.dp), Alignment.Bottom) { s.a("months").forEach { x -> Box(Modifier.weight(1f).height((42f * x.int("reads") / max).coerceAtLeast(3f).dp).background(if (x.int("reads") > 0) pal.accent else pal.quietOn, RoundedCornerShape(2.dp))) } } } } }
        }
        if (m.error != null && m.reads.isEmpty()) item { Failed(m.error!!) { m.reload() } } else if (m.total < 0) item { Loading() } else if (m.reads.isEmpty()) item { if (m.q.isNotBlank()) Empty(Lu.Search, "Nothing matches “${m.q}”") else Empty(Lu.History, "No finished books yet") }
        m.reads.groupBy { it.s("endedOn")?.take(7) ?: "undated" }.forEach { (mo, list) ->
            item("m$mo") { val n = m.months.firstOrNull { it.str("month") == mo }?.int("reads") ?: list.size; SectionTitle(if (mo == "undated") "No date" else (localDay("$mo-01")?.monthYear() ?: mo)) { CountText(count(n, "read")) } }
            // A month of a few dozen books is one piece. Reads without a date may be thousands.
            if (m.covers) list.chunked(if (list.size > 60) 48 else 60).forEachIndexed { part, list -> item("c$mo-$part") { val width = LocalPageWidth.current; val of = remember(list) { java.util.IdentityHashMap<Book, J>().also { x -> list.forEach { r -> x[r.light()] = r } } }; val rows = shelfRows(remember(of) { list.mapNotNull { r -> of.entries.firstOrNull { it.value === r }?.key } }, width - 32.dp, across(width, 3))
                Column { rows.rows.forEach { row -> rows.Row(row, Modifier.padding(bottom = 14.dp)) { b, tall -> val r = of.getValue(b); val look = coverShape(b); Column(Modifier.width(tall * look.onShelf(Prefs.coverStyle.now())).clickable { open = r }) { Cover(b, badges = false, tall = tall, look = look); Text(r.str("title", "Untitled"), Modifier.padding(top = 6.dp), style = T.small.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis); Text(localDay(r.s("endedOn"))?.monthDay().orEmpty(), style = T.tiny, color = pal.text2) } } } } } }
            else list.forEachIndexed { at, r -> item("r$mo-$at-${r.int("id")}") { LaunchedEffect(Unit) { if (r === m.reads.lastOrNull()) m.more() }; Row(Modifier.fillMaxWidth().clickable { open = r }.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) { Thumb(r.light(), 46.dp); Column(Modifier.weight(1f).padding(horizontal = 14.dp)) { Text(r.str("title", "Untitled"), style = T.rowBold, maxLines = 2, overflow = TextOverflow.Ellipsis); Text(r.sl("authors").joinToString(", "), style = T.small, color = pal.text2, maxLines = 1); r.s("format")?.takeIf { it != "epub" }?.let { Tag(it.uppercase(), formatColour(it), modifier = Modifier.padding(top = 4.dp)) } }; Column(horizontalAlignment = Alignment.End) { localDay(r.s("endedOn"))?.let { Text(it.monthDay(), style = T.button); Text(it.weekday(java.time.format.TextStyle.SHORT), style = T.small, color = pal.text2) }; if (r.str("outcome") != "completed") Text((OUTCOMES.firstOrNull { it.first == r.str("outcome") }?.second ?: "Ended"), style = T.tiny, color = pal.warn) } } } }
        }
        if (m.covers && m.reads.size < m.total) item { LaunchedEffect(m.reads.size) { m.more() }; Loading() }
    }
    open?.let { ReadSheet(it, { m.reload() }) { open = null } }
}

private val NTH = listOf("First", "Second", "Third", "Fourth", "Fifth", "Sixth", "Seventh", "Eighth", "Ninth", "Tenth")

@Composable
private fun ReadSheet(r: J, onChanged: () -> Unit, onClose: () -> Unit) {
    val nav = LocalNav.current; val scope = rememberCoroutineScope(); var stars by remember { mutableStateOf(r.d("ratingExact") ?: r.d("rating")) }; var gone by remember { mutableStateOf(false) }; var dates by remember { mutableStateOf(false) }; var marks by remember { mutableStateOf<J?>(null) }; val id = r.int("id"); val book = r.i("bookId")
    LaunchedEffect(Unit) { if (r.int("highlightCount") + r.int("journalCount") > 0) marks = runCatching { Api.obj("/reading-history/$id/marks") }.getOrNull() }
    val nth = r.i("readNumber")?.let { NTH.getOrNull(it - 1) ?: "${it}th" }
    Sheet(onClose, nth?.let { "$it read" } ?: "This read", left = if (book != null) ({ RoundMenuBtn("Actions", listOf(block(Item("Change the dates", Lu.Calendar) { dates = true }), block(Item("Delete this read", Lu.Trash2, danger = true) { gone = true }))) }) else null) { close ->
        Row(verticalAlignment = Alignment.CenterVertically) { Thumb(r.light(), 74.dp); Column(Modifier.padding(start = 16.dp)) { Text(r.str("title", "Untitled"), style = T.page); Text(r.sl("authors").joinToString(", "), Modifier.padding(vertical = 4.dp), color = pal.text2); r.s("format")?.let { Tag(it.uppercase(), formatColour(it)) } } }; Gap(16.dp)
        Rows { val rows = listOfNotNull((if (r.str("outcome") == "completed") "Finished" else (OUTCOMES.firstOrNull { it.first == r.str("outcome") }?.second ?: "Ended")) to (localDay(r.s("endedOn"))?.weekdayFull() ?: "Not recorded"), "Started" to (localDay(r.s("startedOn"))?.weekdayFull() ?: "Not recorded"), if (r.has("pageCount")) "Pages" to grouped(r.long("pageCount")) else null, if (r.long("seconds") > 0) "Time" to "${spanSeconds(r.long("seconds"))}, ${count(r.int("sessions"), "session")}" else null, "Where" to r.sl("sources").joinToString(", ") { deviceName(it) }.ifEmpty { "Not recorded" }); rows.forEachIndexed { i, (n, v) -> if (i > 0) Line(); CardRow(n, value = v) } }
        SectionTitle("Rating"); Body { Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) { Stars(stars, 36.dp, gap = 7.dp) { v -> val old = stars; stars = v; scope.launch { try { Api.patch("/reading-history/$id/rating", jo("rating" to v)); onChanged() } catch (x: Exception) { stars = old; Toasts.show(x.say()) } } } } }
        marks?.let { k -> k.a("highlights").takeIf { it.isNotEmpty() }?.let { l -> SectionTitle("Highlights from this read") { CountText("${k.int("highlightCount")}") }; l.take(10).forEach { h -> Text("“${h.str("text")}”", Modifier.padding(6.dp), style = T.small) } }; k.a("journal").takeIf { it.isNotEmpty() }?.let { l -> SectionTitle("Journal"); l.take(10).forEach { h -> Text(h.str("body"), Modifier.padding(6.dp), style = T.small) } } }
        if (book != null) { Gap(); Rows { LinkRow("Book details") { close(); nav.open(bookScreen(book, null)) } } }
    }
    if (gone) Confirm("Delete this read?", "The book stays in your library. Only this entry in your history goes.", "Delete", onClose = { gone = false }) { scope.launch { try { Api.delete("/reading-history/$id"); Bus.send(Event.Progress(book)); onChanged(); onClose() } catch (x: Exception) { Toasts.show(x.say()) } } }
    if (dates) { var a by remember { mutableStateOf(r.s("startedOn").orEmpty().take(10)) }; var b by remember { mutableStateOf(r.s("endedOn").orEmpty().take(10)) }; Sheet({ dates = false }, "Dates of this read", left = { c -> TextBtn("Cancel", onClick = c) }, right = { c -> SheetAction("Save", b.isNotEmpty() && (a.isEmpty() || a <= b)) { scope.launch { try { Api.patch("/books/$book/reading-attempts/$id", jo("startedOn" to a.ifEmpty { null }, "endedOn" to b)); onChanged(); c(); onClose() } catch (x: Exception) { Toasts.show(x.say()) } } } }) { Rows { DateRow("Started", a, clear = true) { a = it }; Line(); DateRow("Finished", b) { b = it } } } }
}

fun numbersScreen(year: Int): Screen = Screen("numbers:$year") { e ->
    val nav = LocalNav.current; val l = e.hold { Loader(e.scope) { Api.obj("/reading-history/summary", "year" to year) } }
    Page("$year in numbers", { nav.back() }) { item { val s = l.data; if (s == null) { if (l.error != null) Failed(l.error!!.say()) { l.refresh() } else Loading(); return@item }
        SectionTitle("Totals"); listOf(listOf("${s.int("reads")}" to "reads", "${s.int("books")}" to "books", "${s.int("rereads")}" to "rereads"), listOf(minutes(s.long("seconds")).let { if (it == "0m") "0h" else it } to "read", grouped(s.long("pages")) to "pages", "${s.int("daysRead")}" to "days read")).forEach { row -> Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), Arrangement.spacedBy(10.dp)) { row.forEach { (v, n) -> Column(Modifier.weight(1f)) { Text(v, style = T.figure, maxLines = 1); Text(n, style = T.small, color = pal.text2) } } } }
        val mo = s.a("months"); val best = mo.maxByOrNull { it.int("reads") }?.takeIf { it.int("reads") > 0 }; val max = best?.int("reads") ?: 1
        SectionTitle("By month") { best?.let { CountText("Best: ${monthName(it.int("month"), java.time.format.TextStyle.SHORT_STANDALONE)} · ${it.int("reads")}") } }; Body { Row(Modifier.fillMaxWidth().height(150.dp), Arrangement.spacedBy(6.dp), Alignment.Bottom) { mo.forEach { x -> val n = x.int("reads"); Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) { Text(if (n > 0) "$n" else "", style = T.tiny); Box(Modifier.padding(vertical = 4.dp).fillMaxWidth().height((104f * n / max).coerceAtLeast(3f).dp).background(if (n > 0) pal.accent else pal.quietOn, RoundedCornerShape(4.dp))); Text(monthName(x.int("month"), java.time.format.TextStyle.NARROW_STANDALONE), style = T.tiny, color = pal.text2) } } } }
        val rec = s.obj("records"); val records = listOfNotNull(rec.o("longestBook")?.let { Triple("Longest book", it, "${grouped(it.long("value"))} pages") }, rec.o("mostReread")?.let { Triple("Most reread", it, count(it.int("value"), "time")) }, rec.o("longestRead")?.let { Triple("Took longest", it, count(it.int("value"), "day")) }, rec.o("fastest")?.let { Triple("Fastest", it, count(it.int("value").coerceAtLeast(1), "day")) })
        if (records.isNotEmpty() || s.has("averageRating")) { SectionTitle("Records"); Rows { records.forEachIndexed { i, (t, x, v) -> if (i > 0) Line(); val b = x.obj("item"); Row(Modifier.fillMaxWidth().clickable { b.i("bookId")?.let { nav.open(bookScreen(it, null)) } }.padding(16.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) { Thumb(Book.light(b.int("bookId"), b.s("title"), version = b.s("coverVersion"), hasCover = b.has("coverVersion")), 42.dp); Column(Modifier.weight(1f).padding(horizontal = 14.dp)) { Text(t, style = T.small, color = pal.text2); Text(b.str("title"), style = T.rowBold, maxLines = 2) }; Text(v, color = pal.text2) } }; s.d("averageRating")?.let { if (records.isNotEmpty()) Line(); CardRow("Average rating", "From ${count(s.int("ratedReads"), "read")}") { Stars(it, 17.dp); Text(" ${trim(it, 1)}", style = T.button) } } } }
        val f = s.a("formats").sortedByDescending { it.int("reads") }; if (f.isNotEmpty()) { SectionTitle("Formats"); Body { f.forEachIndexed { i, x -> if (i > 0) Gap(); Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Text(x.str("format").uppercase(), style = T.button); Text(count(x.int("reads"), "read"), style = T.small, color = pal.text2) }; Bar(x.int("reads").toFloat() / f[0].int("reads"), Modifier.padding(top = 5.dp), pal.fit(formatColour(x.str("format"))), 9.dp) } } }
        val w = s.a("sources").filter { it.int("reads") > 0 }; if (w.isNotEmpty()) { SectionTitle("Devices"); Rows { w.forEachIndexed { i, x -> if (i > 0) Line(); CardRow(deviceName(x.str("source")), value = count(x.int("reads"), "read")) } } }
    } }
}

private fun csv(l: List<J>): String { val q = { s: String? -> "\"" + s.orEmpty().replace("\"", "\"\"") + "\"" }; return "Title,Authors,Series,Number,Format,Pages,Started,Ended,Outcome,Rating,Minutes\n" + l.joinToString("\n") { r -> listOf(q(r.s("title")), q(r.sl("authors").joinToString("; ")), q(r.s("seriesName")), q(r.s("seriesIndex")), q(r.s("format")), r.s("pageCount").orEmpty(), r.s("startedOn").orEmpty(), r.s("endedOn").orEmpty(), r.str("outcome"), r.s("ratingExact") ?: r.s("rating").orEmpty(), "${r.long("seconds") / 60}").joinToString(",") } }

/** A picture of the covers, ready to share. */
private suspend fun poster(context: android.content.Context, l: List<J>, title: String): Bitmap = withContext(Dispatchers.Default) {
    val list = l.take(48); val cols = when { list.size <= 4 -> 2; list.size <= 12 -> 3; list.size <= 24 -> 4; else -> 6 }; val w = 1080; val pad = 60; val gap = 22; val cw = (w - pad * 2 - gap * (cols - 1)) / cols; val ch = cw * 3 / 2; val rows = (list.size + cols - 1) / cols; val h = 250 + rows * (ch + gap) + 110
    val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val c = Canvas(b); c.drawColor(0xFF1A150D.toInt()); val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    p.color = 0xFFE6C275.toInt(); p.textSize = 68f; p.typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD); c.drawText(title, pad.toFloat(), 130f, p); p.color = 0xFFB8B0A2.toInt(); p.textSize = 34f; p.typeface = Typeface.DEFAULT; c.drawText(count(l.size, "book"), pad.toFloat(), 190f, p)
    list.forEachIndexed { i, r -> val x = pad + i % cols * (cw + gap); val y = 250 + i / cols * (ch + gap); val to = RectF(x.toFloat(), y.toFloat(), (x + cw).toFloat(), (y + ch).toFloat())
        val pic = if (r.s("coverVersion") == null) null else runCatching { SingletonImageLoader.get(context).execute(ImageRequest.Builder(context).data(Covers.thumb(r.light())).allowHardware(false).build()).image?.toBitmap() }.getOrNull()
        c.save(); c.clipPath(android.graphics.Path().apply { addRoundRect(to, 12f, 12f, android.graphics.Path.Direction.CW) })
        if (pic != null) { val s = maxOf(cw / pic.width.toFloat(), ch / pic.height.toFloat()); val sw = (cw / s).toInt(); val sh = (ch / s).toInt(); c.drawBitmap(pic, Rect((pic.width - sw) / 2, (pic.height - sh) / 2, (pic.width + sw) / 2, (pic.height + sh) / 2), to, p) }
        else { p.color = 0xFF4D412A.toInt(); c.drawRect(to, p); p.color = 0xFFF6E7C6.toInt(); p.textSize = cw / 9f; var ty = y + cw / 5f; r.str("title").split(' ').chunked(2).take(5).forEach { t -> c.drawText(t.joinToString(" ").take(17), x + cw / 14f, ty, p); ty += cw / 7f } }; c.restore() }
    p.color = 0xFF8A8172.toInt(); p.textSize = 28f; c.drawText("Perigee", pad.toFloat(), h - 46f, p); b
}
