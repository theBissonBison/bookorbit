package app.perigee.ui.screens

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.perigee.core.Bus
import app.perigee.core.Event
import app.perigee.core.J
import app.perigee.core.Toasts
import app.perigee.core.a
import app.perigee.core.count
import app.perigee.core.d
import app.perigee.core.instant
import app.perigee.core.int
import app.perigee.core.joSet
import app.perigee.core.localDay
import app.perigee.core.long
import app.perigee.core.monthDay
import app.perigee.core.obj
import app.perigee.core.percent
import app.perigee.core.relative
import app.perigee.core.s
import app.perigee.core.say
import app.perigee.core.span
import app.perigee.core.spanSeconds
import app.perigee.core.str
import app.perigee.core.time
import app.perigee.core.weekdayShort
import app.perigee.data.Book
import app.perigee.data.Books
import app.perigee.net.Api
import app.perigee.ui.Loader
import app.perigee.ui.LocalNav
import app.perigee.ui.Lu
import app.perigee.ui.Screen
import app.perigee.ui.kit.*
import app.perigee.ui.listen
import app.perigee.ui.read
import app.perigee.ui.theme.T
import app.perigee.ui.theme.pal
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

fun deviceName(source: String?): String = when (source) { "android" -> "Android app"; "ios" -> "iPhone app"; "watchos" -> "Apple Watch"; "koreader" -> "KOReader"; "kobo" -> "Kobo"; "manual" -> "Added by hand"; else -> "Web" }

/** The sitting that is going on right now, which the server does not have yet. */
data class LiveSitting(val startedAt: Long, val seconds: Long, val from: Double, val to: Double, val place: String, val listening: Boolean)

/** All sittings of one book. */
suspend fun loadSessions(book: Int): List<J> {
    val all = ArrayList<J>()
    var page = 1
    while (true) { val r = Api.obj("/books/$book/sessions", "page" to page, "pageSize" to 100); all += r.a("items"); if (all.size >= r.int("total") || r.a("items").isEmpty() || page++ > 20) break }
    return all
}

/** The history of reading and listening to one book. Shown on its own page and inside the reader and the player. */
@Composable
fun TimelineContent(sessions: List<J>, live: LiveSitting?, progress: Double?, onGo: (Double) -> Unit, onDelete: ((J) -> Unit)? = null, moments: @Composable (() -> Unit)? = null) {
    if (sessions.isEmpty() && live == null) { Empty(Lu.Route, "No reading yet", "Every time you read or listen, on any device, shows up here. That includes Kobo and KOReader."); return }
    val sorted = remember(sessions) { sessions.sortedByDescending { it.str("startedAt") } }
    val first = sorted.lastOrNull()?.let { localDay(it.s("startedAt")) } ?: LocalDate.now()
    val total = sorted.sumOf { it.long("durationSeconds") } + (live?.seconds ?: 0)
    val now = live?.to ?: progress ?: sorted.firstOrNull()?.d("endProgress") ?: 0.0
    Column(Modifier.fillMaxWidth()) {
        Card(pad = PaddingValues(16.dp)) {
            Row { Text("THIS READ · SINCE ${first.monthDay().uppercase()}", Modifier.weight(1f), style = T.group, color = pal.text2); Text(count(sorted.size + if (live != null) 1 else 0, "session"), style = T.small, color = pal.text2) }
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp)) { for ((f, l) in listOf(spanSeconds(total) to "this read", percent(now) to "through the book", "${sorted.size + if (live != null) 1 else 0}" to "sessions")) Column(Modifier.weight(1f)) { Text(f, style = T.figure.copy(fontSize = 22.sp)); Text(l, style = T.small, color = pal.text2) } }
            DayChart(sorted, live, first)
            val by = sorted.groupBy { it.s("source") }.mapValues { e -> e.value.sumOf { it.long("durationSeconds") } }.toMutableMap().also { m -> if (live != null) m["android"] = (m["android"] ?: 0) + live.seconds }
            Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(9.dp).background(pal.text2, RoundedCornerShape(2.dp))); Text("  Read ${spanSeconds(total)}", style = T.small); Spacer(Modifier.width(16.dp)); Box(Modifier.size(14.dp, 3.dp).background(pal.accent, Pill)); Text("  Progress", style = T.small) }
            Box(Modifier.padding(vertical = 10.dp)) { Line(0.dp) }
            Chips(gap = 14.dp) { by.entries.sortedByDescending { it.value }.forEach { (s, n) -> Row(verticalAlignment = Alignment.CenterVertically) { Ic(if (s == "android" || s == "ios") Lu.Smartphone else if (s == "web" || s == null) Lu.Monitor else Lu.BookText, null, pal.text2, 15.dp); Text("  ${deviceName(s)} ", style = T.small, color = pal.text2); Text(spanSeconds(n), style = T.small.copy(fontWeight = FontWeight.SemiBold)) } } }
        }
        moments?.invoke()
        val milestones = remember(sorted) { milestones(sorted) }
        val days = (if (live != null) listOf(LocalDate.now()) else emptyList<LocalDate>()).plus(sorted.mapNotNull { localDay(it.s("startedAt")) }).distinct()
        days.forEach { day ->
            val rows = sorted.filter { localDay(it.s("startedAt")) == day }
            val here = if (day == LocalDate.now()) live else null
            SectionTitle(day.relative()) { CountText(listOf(if (day.relative() == day.monthDay()) "" else day.weekdayShort(), spanSeconds(rows.sumOf { it.long("durationSeconds") } + (here?.seconds ?: 0)), count(rows.size + if (here != null) 1 else 0, "session")).filter { it.isNotEmpty() }.joinToString(" · ")) }
            if (here != null) Step("Now", { Pulse() }, if (here.listening) "Listening now" else "Reading now", percent(here.to), here.place, "Android app • ${spanSeconds(here.seconds)} • ${percent(here.from)} → ${percent(here.to)}", here.from, here.to, rows.isNotEmpty()) { }
            rows.forEachIndexed { i, s ->
                val from = (s.d("endProgress") ?: 0.0) - (s.d("progressDelta") ?: 0.0)
                val to = s.d("endProgress") ?: from
                val listening = s.str("sessionType") == "listen"
                val verb = when (s.str("sessionType")) { "listen" -> "Listened"; "tts" -> "Read aloud"; else -> "Read" }
                milestones[s.int("id")]?.forEach { (icon, text) -> Row(Modifier.padding(start = 84.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) { Ic(icon, null, pal.accent, 17.dp); Text(text, Modifier.padding(start = 9.dp), color = pal.accent, fontWeight = FontWeight.Medium); Text("  ${deviceName(s.s("source"))}", style = T.small, color = pal.text2) } }
                Step(instant(s.s("startedAt"))?.time().orEmpty(), { Box(Modifier.size(28.dp).background(pal.quiet, Pill).border(1.dp, pal.line, Pill), Alignment.Center) { Ic(if (listening) Lu.Headphones else Lu.BookOpen, null, pal.text2, 14.dp) } }, "$verb ${spanSeconds(s.long("durationSeconds"))}", if (s.d("endProgress") == null) "" else if (kotlin.math.abs(to - from) < .05) "at ${percent(to)}" else percent(to), null,
                    listOfNotNull(deviceName(s.s("source")), if (s.d("endProgress") == null) null else "${percent(from.coerceAtLeast(0.0))} → ${percent(to)}").joinToString(" • "), from, to, i < rows.lastIndex, known = s.d("endProgress") != null, onDelete = onDelete?.let { { it(s) } }) { if (s.d("endProgress") != null) onGo(to) }
                rows.getOrNull(i + 1)?.let { next -> val gap = (instant(s.s("startedAt"))?.epochSecond ?: 0) - (instant(next.s("endedAt"))?.epochSecond ?: 0); if (gap > 600) Row(Modifier.padding(start = 98.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) { Ic(Lu.Hourglass, null, pal.text2, 13.dp); Text("  " + span(gap * 1000), style = T.small, color = pal.text2) } }
            }
        }
        Text("Sessions are recorded on every device you read or listen on, including Kobo and KOReader. Tap one to go back to it.", Modifier.padding(vertical = 14.dp), style = T.small, color = pal.text2)
    }
}

/** A place stays a milestone when the reader goes back in the book. */
private fun milestones(sorted: List<J>): Map<Int, List<Pair<androidx.compose.ui.graphics.vector.ImageVector, String>>> {
    val out = HashMap<Int, MutableList<Pair<androidx.compose.ui.graphics.vector.ImageVector, String>>>()
    var best = 0.0
    sorted.reversed().forEachIndexed { i, s ->
        val to = s.d("endProgress") ?: return@forEachIndexed
        val l = out.getOrPut(s.int("id")) { ArrayList() }
        if (i == 0) l += Lu.Flag to "Started reading"
        for ((at, mark) in listOf(25.0 to (Lu.CircleDashed to "A quarter through"), 50.0 to (Lu.Circle to "Passed halfway"), 75.0 to (Lu.CircleDot to "Three quarters through"), 99.0 to (Lu.CircleCheck to "Finished"))) if (best < at && to >= at) l += mark
        best = maxOf(best, to)
    }
    return out
}

@Composable
private fun Pulse() {
    val t by rememberInfiniteTransition(label = "pulse").animateFloat(0f, 1f, infiniteRepeatable(tween(1500), RepeatMode.Restart), label = "p")
    val c = pal.accent
    Canvas(Modifier.size(28.dp)) { drawCircle(c, size.width * .2f); drawCircle(c.copy(alpha = 1f - t), size.width * (.22f + t * .28f), style = Stroke(2.dp.toPx())) }
}

@Composable
private fun Step(time: String, dot: @Composable () -> Unit, title: String, right: String, place: String?, line: String, from: Double, to: Double, more: Boolean, known: Boolean = true, onDelete: (() -> Unit)? = null, onClick: () -> Unit) {
    var ask by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).clip(RoundedCornerShape(12.dp)).press("Go there", onDelete?.let { { ask = true } }, onClick)) {
        Box(Modifier.width(64.dp).padding(top = 5.dp)) { if (time == "Now") Tag(time, pal.accent) else Text(time.ifEmpty { "–" }, style = T.small, color = pal.text2, maxLines = 1, softWrap = false) }
        Column(Modifier.fillMaxHeight().width(30.dp), horizontalAlignment = Alignment.CenterHorizontally) { dot(); if (more) Box(Modifier.width(1.dp).weight(1f).background(pal.line)) }
        Column(Modifier.weight(1f).padding(start = 12.dp, bottom = 16.dp)) {
            Row { Text(title, Modifier.weight(1f), style = T.rowBold); Text(right, style = T.rowBold) }
            if (place != null) Text(place, color = pal.text2)
            Text(line, Modifier.padding(vertical = 4.dp), style = T.small, color = pal.text2)
            val a = (from / 100).toFloat().coerceIn(0f, 1f); val b = (to / 100).toFloat().coerceIn(0f, 1f); val c = pal
            if (known) Canvas(Modifier.fillMaxWidth().height(8.dp)) { val y = size.height / 2; drawLine(c.quietOn, Offset(0f, y), Offset(size.width, y), 3.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round); drawLine(c.text, Offset(minOf(a, b) * size.width, y), Offset(maxOf(a, b) * size.width, y), 3.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round); drawCircle(c.text, 3.6.dp.toPx(), Offset((b * size.width).coerceIn(4.dp.toPx(), size.width - 4.dp.toPx()), y)) }
        }
    }
    if (ask) Confirm("Remove this session?", "Its time no longer counts in your statistics.", "Remove", onClose = { ask = false }) { onDelete?.invoke() }
}

@Composable
private fun DayChart(sorted: List<J>, live: LiveSitting?, first: LocalDate) {
    val today = LocalDate.now()
    val days = remember(sorted, live) {
        val by = sorted.groupBy { localDay(it.s("startedAt")) }
        val span = (today.toEpochDay() - first.toEpochDay()).toInt().coerceIn(1, 45)
        var at = 0.0
        val before = sorted.filter { (localDay(it.s("startedAt")) ?: today) < today.minusDays(span.toLong()) }.minByOrNull { it.str("startedAt") }
        if (before != null) at = before.d("endProgress") ?: 0.0
        (span downTo 0).map { n -> val d = today.minusDays(n.toLong()); val rows = by[d].orEmpty(); rows.maxByOrNull { it.str("endedAt") }?.d("endProgress")?.let { at = it }; if (n == 0 && live != null) at = live.to; Triple(d, rows.sumOf { it.long("durationSeconds") } + if (n == 0) live?.seconds ?: 0 else 0, at) }
    }
    val max = days.maxOf { it.second }.coerceAtLeast(60)
    // A session added by hand may not say how far it got.
    val known = live != null || sorted.any { it.d("endProgress") != null }
    val c = pal
    Canvas(Modifier.fillMaxWidth().height(104.dp)) {
        val step = size.width / days.size; val h = size.height - 6.dp.toPx()
        for (k in 1..3) drawLine(c.line, Offset(0f, h * k / 4), Offset(size.width, h * k / 4), 1f, pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(5f, 7f)))
        days.forEachIndexed { i, (_, s, _) -> val bh = h * .85f * s / max; drawRect(c.text2.copy(alpha = .5f), Offset(i * step + step * .2f, h - bh), Size(step * .6f, bh)) }
        val path = Path(); days.forEachIndexed { i, (_, _, p) -> val o = Offset(i * step + step / 2, h - (h * .92f * p / 100).toFloat()); if (i == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y) }
        if (known) drawPath(path, c.accent, style = Stroke(2.4.dp.toPx(), join = androidx.compose.ui.graphics.StrokeJoin.Round))
        if (known) drawCircle(c.accent, 4.dp.toPx(), Offset((days.size - .5f) * step, h - (h * .92f * days.last().third / 100).toFloat()))
        drawLine(c.line, Offset(0f, h), Offset(size.width, h), 2f)
    }
    Row(Modifier.fillMaxWidth()) { Text(days.first().first.monthDay(), Modifier.weight(1f), style = T.tiny, color = pal.text2); Text(if (known) "Today · ${percent(days.last().third)}" else "Today", style = T.tiny.copy(fontWeight = FontWeight.SemiBold)) }
}

fun timelineScreen(id: Int, book: Book?): Screen = Screen("timeline:$id") { e ->
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val data = e.hold { Loader(e.scope, { it is Event.Progress || it is Event.Books || it == Event.Resume }) { Book.of(Books.detail(id)) to loadSessions(id) } }
    var add by remember { mutableStateOf(false) }
    var reset by remember { mutableStateOf(false) }
    val b = data.data?.first ?: book
    Page("Timeline", { nav.back() }, actions = { MenuBtn(Lu.EllipsisVertical, "More", listOf(block(Item("Add a session", Lu.Plus) { add = true }, Item("Book details", Lu.BookOpen) { nav.open(bookScreen(id, b)) }), block(Item("Reset reading of this book", Lu.RotateCcw, "Clears its progress and status", danger = true) { reset = true }))) }) {
        if (b != null) item { Row(Modifier.fillMaxWidth().padding(vertical = 8.dp).clip(RoundedCornerShape(12.dp)).clickable { nav.open(bookScreen(id, b)) }, verticalAlignment = Alignment.CenterVertically) { Thumb(b, 40.dp); Column(Modifier.padding(start = 14.dp)) { Text(b.title, style = T.rowBold); Text(b.author, style = T.small, color = pal.text2) } } }
        item {
            val s = data.data?.second
            if (s == null) { if (data.error != null) Failed(data.error!!.say()) { data.refresh() } else Loading() }
            else TimelineContent(s, null, b?.progress, { p -> b?.let { if (it.primary?.kind == app.perigee.data.Kind.Audio) nav.listen(it) else nav.read(it, it.readable, "%$p") } }, { x -> scope.launch { try { Api.delete("/books/$id/sessions/${x.int("id")}"); Bus.send(Event.Progress(id)) } catch (t: Exception) { Toasts.show(t.say()) } } })
        }
        item { Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) { OutlineBtn("Add a session", Modifier.fillMaxWidth(), Lu.Plus) { add = true }; TextBtn("See every read in History") { nav.open(historyScreen(b)) } } }
    }
    if (add) AddSession(id) { add = false }
    if (reset) Confirm("Reset reading of this book?", "Its progress and status go back to unread. Highlights and notes stay.", "Reset", onClose = { reset = false }) { scope.launch { try { Api.post("/books/$id/reset-reading-state"); app.perigee.reader.Places.forget(b?.raw?.a("files").orEmpty().map { it.int("id") }); app.perigee.core.Db.put("audio:$id", "{}"); Bus.send(Event.Books(setOf(id))); Bus.send(Event.Progress(id)) } catch (t: Exception) { Toasts.show(t.say()) } } }
}

/** Records reading done elsewhere. */
@Composable
private fun AddSession(book: Int, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var day by remember { mutableStateOf(LocalDate.now().toString()) }
    // Eight in the evening, or half an hour ago while that is still to come.
    val usual = remember { LocalTime.now().let { n -> if (n.isAfter(LocalTime.of(20, 30))) LocalTime.of(20, 0) else if (n.isBefore(LocalTime.of(0, 31))) LocalTime.MIDNIGHT else n.minusMinutes(30) } }
    var hour by remember { mutableStateOf("%02d".format(java.util.Locale.ROOT, usual.hour)) }
    var minute by remember { mutableStateOf("%02d".format(java.util.Locale.ROOT, usual.minute)) }
    var length by remember { mutableFloatStateOf(30f) }
    var reached by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val at = runCatching { LocalDateTime.of(LocalDate.parse(day), LocalTime.of(hour.toInt(), minute.toInt())).atZone(ZoneId.systemDefault()).toInstant() }.getOrNull()
    val pct = reached.toDoubleOrNull()
    Sheet(onClose, "Add a session", left = { c -> TextBtn("Cancel", onClick = c) }, right = { c ->
        SheetAction("Save", at != null && !at.isAfter(java.time.Instant.now()) && (reached.isEmpty() || pct != null && pct in 0.0..100.0), busy) {
            busy = true
            scope.launch { try { Api.post("/books/$book/sessions", joSet("startedAt" to at.toString(), "durationMinutes" to length.toInt(), "endProgress" to pct)); Bus.send(Event.Progress(book)); c() } catch (t: Exception) { Toasts.show(t.say()) } finally { busy = false } }
        }
    }) {
        GroupLabel("When")
        Card { DateRow("Day", day) { day = it }; Line(); CardRow("Started at", icon = Lu.Clock) { NumberBox(hour, { hour = it }, 2); Text(" : ", style = T.rowBold); NumberBox(minute, { minute = it }, 2) } }
        GroupLabel("How long")
        Card(pad = PaddingValues(vertical = 8.dp)) { SliderRow("Length", length, 1f..240f, span((length * 60_000).toLong()), 1f) { length = it } }
        GroupLabel("How far, if you know")
        Card { CardRow("Per cent reached") { NumberBox(reached, { reached = it }, 5); Text(" %") } }
        if (at != null && at.isAfter(java.time.Instant.now())) Footnote("That moment is still to come.")
    }
}

@Composable
fun NumberBox(value: String, onChange: (String) -> Unit, max: Int, modifier: Modifier = Modifier) = Box(modifier.width(58.dp).background(pal.quietOn.copy(alpha = .6f), RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 10.dp)) { Input(value, { v -> onChange(v.filter { it.isDigit() || it == '.' }.take(max)) }, "0", Modifier.fillMaxWidth(), keyboard = androidx.compose.ui.text.input.KeyboardType.Decimal) }
