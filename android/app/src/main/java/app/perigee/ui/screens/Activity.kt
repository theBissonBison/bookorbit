package app.perigee.ui.screens

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.drawText
import kotlin.math.PI
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.perigee.core.*
import app.perigee.data.Account
import app.perigee.data.Book
import app.perigee.data.Books
import app.perigee.data.Sort
import app.perigee.data.rule
import app.perigee.net.Access
import app.perigee.net.Api
import app.perigee.net.Session
import app.perigee.ui.*
import app.perigee.ui.kit.*
import app.perigee.ui.theme.T
import app.perigee.ui.theme.contrast
import app.perigee.ui.theme.pal
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

class ActivityModel(val e: Entry, first: String) {
    var part by mutableStateOf(first); var libraries by mutableStateOf<Set<Int>>(emptySet()); var year by mutableIntStateOf(LocalDate.now().year)
    fun filter() = "libraryIds" to libraries.toList().ifEmpty { null }
    val data = Loader(e.scope, { it is Event.Progress || it == Event.Resume }) { Api.obj("/user-statistics/activity-overview", filter()) }
    val calendar = Loader(e.scope, { it is Event.Progress }) { Api.obj("/user-statistics/activity-calendar/$year", filter()) }
    val finished = Loader(e.scope, { it is Event.Books || it is Event.Progress }) { Api.obj("/reading-history", "year" to year, "limit" to 200, "sort" to "oldest", "outcomes" to listOf("completed")).a("items") }
    val open = Loader(e.scope, { it is Event.Progress }) { Books.page("/books/query", Books.body(0, Sort("lastReadAt", "desc"), listOf(rule("readStatus", "includesAny", listOf("reading", "rereading"))), size = 12)).items }
    val libs = Loader(e.scope) { Books.libraries() }
    val awards = Loader(e.scope, { it is Event.Progress || it == Event.Resume }) { coroutineScope { val a = async { Api.obj("/achievements") }; val h = async { runCatching { Api.obj("/achievements/hints") }.getOrDefault(EMPTY) }; a.await().with("hints" to h.await().a("hints")) } }
    /** The seconds read on each day of the year that is shown. */
    fun days(d: J): Map<String, Long> = (calendar.data?.takeIf { it.int("year") == year }?.a("days") ?: if (year == LocalDate.now().year) d.obj("calendar").a("days") else emptyList()).associate { it.str("day") to it.long("totalSeconds") }.filterKeys { it.startsWith("$year") }
    fun reload() { data.refresh(); calendar.refresh(); finished.refresh() }
}

fun activityScreen(part: String = "insights"): Screen = Screen("activity") { e -> ActivityPage(e.hold { ActivityModel(e, part) }) }

@Composable
private fun ActivityPage(m: ActivityModel) {
    val nav = LocalNav.current; var libs by remember { mutableStateOf(false) }; var day by remember { mutableStateOf<String?>(null) }; var award by remember { mutableStateOf<J?>(null) }; Session.access.nowState()
    Page("Activity", { nav.back() }, onRefresh = { m.data.refresh(pull = true); m.calendar.refresh(); m.finished.refresh(); m.awards.refresh() }, refreshing = m.data.pulled, actions = { if (m.part == "insights") Box { IconBtn(Lu.ListFilter, "Libraries", tint = if (m.libraries.isNotEmpty()) pal.accent else pal.text) { libs = true }; if (m.libraries.isNotEmpty()) Badge(m.libraries.size) } else IconBtn(Lu.LayoutGrid, "All achievements") { nav.open(allAchievementsScreen()) } }) {
        item { Segmented(listOf(Seg("insights", "Reading"), Seg("achievements", "Achievements")), m.part) { m.part = it } }
        if (m.part == "achievements") achievements(m) { award = it }
        else if (m.data.data == null) item { val x = m.data.error; if (x == null) Loading() else if (Session.access.value != Access.Full) Empty(Lu.KeyRound, "Activity needs a full access key", "See Account under You.") else Failed(x.say()) { m.data.refresh() } }
        else item { Insights(m) { day = it } }
    }
    if (libs) Sheet({ libs = false }, "Libraries") { Rows { CheckRow("All libraries", m.libraries.isEmpty()) { m.libraries = emptySet(); m.reload() }; m.libs.data.orEmpty().forEach { l -> Line(); val id = l.int("id"); CheckRow(l.str("name"), id in m.libraries) { m.libraries = m.libraries.let { if (id in it) it - id else it + id }; m.reload() } } } }
    day?.let { DaySheet(it, m) { day = null } }
    award?.let { AwardSheet(m, it) { award = null } }
}

@Composable
private fun Insights(m: ActivityModel, onDay: (String) -> Unit) {
    val nav = LocalNav.current; val d = m.data.data!!; val s = d.obj("snapshot"); val now = LocalDate.now(); val year = m.year
    val read = m.days(d); val words = wallCount(year); val finished = m.finished.data.orEmpty()
    Column(Modifier.fillMaxWidth()) {
        if (now.monthValue == 12 || now.monthValue == 1) { val y = if (now.monthValue == 1) now.year - 1 else now.year; Gap(14.dp); Card(Modifier.clickable { nav.open(yearReviewScreen(y)) }, PaddingValues(16.dp)) { Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text("$y in review", style = T.rowBold); Text("Your year as a set of pictures to share", style = T.small, color = pal.text2) }; Ic(Lu.Play, "Play", pal.accent) } } }
        Wheel(m, d, read, onDay)
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.spacedBy(12.dp)) {
            Figure("Time read", minutes(read.values.sum())) { nav.open(monthsScreen(m)) }
            Figure("Days read", "${read.values.count { it >= 60 }}") { nav.open(monthsScreen(m)) }
            Figure("Pages", finished.sumOf { it.int("pageCount") }.let { if (it == 0) "–" else grouped(it.toLong()) }) { nav.open(historyScreen()) }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.spacedBy(12.dp)) {
            Figure("Words added", "$words") { nav.open(wordWallScreen()) }
            Figure("In a row", count(s.int("currentStreak"), "day")) { nav.open(monthsScreen(m)) }
            Figure("Longest row", count(s.int("longestStreak"), "day")) { nav.open(monthsScreen(m)) }
        }
        ThisWeek(d, onDay); FinishedBooks(m)
        m.open.data?.takeIf { it.isNotEmpty() }?.let { l -> SectionTitle("In progress") { CountText("${l.size}") }; Rows { l.take(6).forEachIndexed { i, b -> if (i > 0) Line(); Row(Modifier.fillMaxWidth().clickable { nav.open(bookScreen(b.id, b)) }.padding(16.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) { Thumb(b, 40.dp); Column(Modifier.weight(1f).padding(horizontal = 13.dp)) { Text(b.title, style = T.rowBold, maxLines = 1, overflow = TextOverflow.Ellipsis); Bar(((b.progress ?: 0.0) / 100).toFloat(), Modifier.padding(vertical = 7.dp)); Text(pace(b), style = T.small, color = pal.text2) }; Text(percent(b.progress ?: 0.0), style = T.button) } } } }
        SectionTitle("More details"); Rows {
            LinkRow("Month by month", icon = Lu.CalendarDays) { nav.open(monthsScreen(m)) }; Line(); LinkRow("Time of day and devices", icon = Lu.Clock) { nav.open(whenScreen(d)) }; Line(); LinkRow("Session length", icon = Lu.Timer) { nav.open(patternsScreen(m.libraries)) }; Line()
            LinkRow("Days per book", icon = Lu.Gauge) { nav.open(speedScreen(m.libraries)) }; Line(); LinkRow("Time by genre", icon = Lu.Theater) { nav.open(genreTimeScreen(m.libraries)) }; Line(); LinkRow("Progress per session", icon = Lu.Footprints) { nav.open(paceScreen(m.libraries)) }
        }
    }
}

/** "On this pace, done in 6 days", from the day the book was started. */
private fun pace(b: Book): String { val p = b.progress ?: 0.0; val from = localDay(b.raw.o("readStatus")?.s("startedAt")) ?: return "In progress"; val days = ChronoUnit.DAYS.between(from, LocalDate.now()).coerceAtLeast(0) + 1; if (p < 1) return "Started ${from.relative().lowercase()}"; val left = ((100 - p) / (p / days)).roundToInt().coerceAtLeast(1); return if (left > 400) "Started ${from.monthDay()}" else "Started ${from.monthDay()} · about ${count(left, "day")} left at this pace" }

@Composable
private fun androidx.compose.foundation.layout.RowScope.Figure(title: String, value: String, onClick: () -> Unit) = Column(Modifier.weight(1f).clickable(onClick = onClick).padding(vertical = 6.dp)) { Text(title, style = T.label, color = pal.text2, maxLines = 1); Text(value, Modifier.padding(top = 2.dp), style = T.figure.copy(fontSize = 21.sp), maxLines = 1) }

/** Goes from year to year, for everything on the page. */
@Composable
private fun YearSteps(m: ActivityModel, d: J) {
    val years = (m.calendar.data ?: d.obj("calendar")).il("availableYears"); if (years.size < 2) return
    fun go(by: Int) { m.year += by; m.calendar.refresh(); m.finished.refresh() }
    IconBtn(Lu.ChevronLeft, "Year before", m.year > years.min()) { go(-1) }; Text("${m.year}", style = T.rowBold); IconBtn(Lu.ChevronRight, "Year after", m.year < years.max()) { go(1) }
}

/** The year as a wheel: a line for every day, longer the more was read, and a dot for every finished book. */
@Composable
private fun Wheel(m: ActivityModel, d: J, read: Map<String, Long>, onDay: (String) -> Unit) {
    val now = LocalDate.now(); val year = m.year; val books = m.finished.data.orEmpty().mapNotNull { localDay(it.s("endedOn")) }.filter { it.year == year }
    val done = if (year == now.year) maxOf(d.obj("goal").int("completedBooks"), books.size) else books.size; val length = LocalDate.of(year, 12, 31).dayOfYear
    val got = remember(read) { read.mapNotNull { (k, s) -> localDay(k)?.let { it.dayOfYear to s } }.toMap() }; val max = (got.values.maxOrNull() ?: 0L).coerceAtLeast(1800)
    val ink = pal.accent; val quiet = pal.quietOn; val dot = pal.star; val top = pal.text; val measure = androidx.compose.ui.text.rememberTextMeasurer(); val letters = T.tiny.copy(color = pal.text2, fontWeight = FontWeight.Medium)
    Row(Modifier.fillMaxWidth().heightIn(min = 14.dp), Arrangement.Center, Alignment.CenterVertically) { YearSteps(m, d) }
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth(), Alignment.Center) { Box(Modifier.size(minOf(maxWidth, 420.dp)), Alignment.Center) {
        Canvas(Modifier.fillMaxSize().semantics { contentDescription = "Reading in $year, day by day. ${count(done, "book")} finished" }.pointerInput(year) { detectTapGestures { p ->
            val x = p.x - size.width / 2f; val y = p.y - size.height / 2f
            if (kotlin.math.hypot(x, y) > size.width * .29f) { val a = (kotlin.math.atan2(x, -y) + 2 * PI) % (2 * PI); val on = LocalDate.of(year, 1, 1).plusDays((a / (2 * PI) * length).toLong().coerceAtMost(length - 1L)); if (!on.isAfter(now)) onDay("$on") }
        } }) {
            val c = center; val inner = size.width * .335f; val room = size.width * .105f
            fun at(day: Int, r: Float): Offset { val a = 2 * PI * (day - .5) / length; return Offset(c.x + (kotlin.math.sin(a) * r).toFloat(), c.y - (kotlin.math.cos(a) * r).toFloat()) }
            for (i in 1..length) { val s = got[i] ?: 0; val share = s.toFloat() / max; drawLine(if (s > 0) lerpColor(quiet, ink, .35f + .65f * share) else quiet, at(i, inner), at(i, inner + if (s > 0) (.12f + .88f * share) * room else 2.5f), 2.1.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round) }
            for (i in 1..12) { val t = measure.measure(monthName(i, java.time.format.TextStyle.NARROW_STANDALONE), letters); val p = at(LocalDate.of(year, i, 15).dayOfYear, size.width * .475f); drawText(t, topLeft = Offset(p.x - t.size.width / 2, p.y - t.size.height / 2)) }
            books.forEach { drawCircle(dot, 3.6.dp.toPx(), at(it.dayOfYear, inner - 9.dp.toPx())) }
            if (year == now.year) { val p = at(now.dayOfYear, inner - 9.dp.toPx()); drawCircle(ink.copy(alpha = .25f), 9.dp.toPx(), p); drawCircle(top, 4.dp.toPx(), p) }
        }
        Column(Modifier.clearAndSetSemantics { }, horizontalAlignment = Alignment.CenterHorizontally) { Text("$year", style = T.small, color = pal.text2); Text("$done", style = T.figure.copy(fontSize = 56.sp, lineHeight = 62.sp)); Text(if (done == 1) "book finished" else "books finished", style = T.button) }
    } }
}

/** The year month by month, and the days of the month that is picked. */
private fun monthsScreen(m: ActivityModel): Screen = Screen("months") { _ ->
    val nav = LocalNav.current; val d = m.data.data; var day by remember { mutableStateOf<String?>(null) }
    Page("Month by month", { nav.back() }) { item { if (d == null) Loading() else Months(m, d) { day = it } } }
    day?.let { DaySheet(it, m) { day = null } }
}

/** When and on what one reads. */
private fun whenScreen(d: J): Screen = Screen("when") { _ -> val nav = LocalNav.current; Page("Time of day and devices", { nav.back() }) { item { Column { if (d.obj("rhythm").a("hours").none { it.long("totalSeconds") > 0 }) Empty(Lu.Clock, "No reading time yet"); Hours(d); Devices(d) } } } }

@Composable
private fun Months(m: ActivityModel, d: J, onDay: (String) -> Unit) = Column(Modifier.fillMaxWidth()) {
    val now = LocalDate.now(); val year = m.year; val read = m.days(d)
    var month by remember(year) { mutableIntStateOf(if (year == now.year) now.monthValue else 12) }
    Row(Modifier.fillMaxWidth(), Arrangement.Center, Alignment.CenterVertically) { YearSteps(m, d) }
    val by = LongArray(12).also { l -> read.forEach { (day, s) -> localDay(day)?.takeIf { it.year == year }?.let { l[it.monthValue - 1] += s } } }; val max = by.max().coerceAtLeast(3600)
    Row(Modifier.fillMaxWidth().padding(top = 10.dp).height(124.dp), Arrangement.spacedBy(4.dp), Alignment.Bottom) {
        by.forEachIndexed { i, s ->
            val on = i + 1 == month
            Column(Modifier.weight(1f).clickable(onClickLabel = "Days of this month") { month = i + 1 }.semantics(true) { contentDescription = "${monthName(i + 1)}, ${minutes(s)}"; selected = on }, horizontalAlignment = Alignment.CenterHorizontally) {
                Text(if (s >= 1800) "${(s + 1800) / 3600}h" else "", style = T.tiny, color = pal.text2, maxLines = 1, softWrap = false)
                Box(Modifier.padding(top = 3.dp, bottom = 5.dp).fillMaxWidth().height((80f * s / max).coerceAtLeast(2f).dp).background(if (s == 0L) pal.quietOn else if (on) pal.accent else pal.accent.copy(alpha = .5f), RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)))
                Text(monthName(i + 1, java.time.format.TextStyle.NARROW_STANDALONE), style = T.tiny.copy(fontWeight = if (on) FontWeight.Bold else FontWeight.Normal), color = if (on) pal.text else pal.text2)
            }
        }
    }
    Month(year, month, read, onDay)
}

/** A month as in any calendar. The stronger a day's colour, the longer it was read on. */
@Composable
private fun Month(year: Int, month: Int, read: Map<String, Long>, onDay: (String) -> Unit) {
    val now = LocalDate.now(); val first = LocalDate.of(year, month, 1); val start = java.time.temporal.WeekFields.of(java.util.Locale.getDefault()).firstDayOfWeek; val skip = (first.dayOfWeek.value - start.value + 7) % 7
    Column(Modifier.fillMaxWidth().padding(top = 14.dp), Arrangement.spacedBy(3.dp)) {
        Text(monthName(month), Modifier.padding(bottom = 4.dp), style = T.rowBold)
        Row(Modifier.fillMaxWidth()) { repeat(7) { i -> Text(start.plus(i.toLong()).getDisplayName(java.time.format.TextStyle.NARROW_STANDALONE, java.util.Locale.getDefault()), Modifier.weight(1f), style = T.tiny, color = pal.text2, textAlign = TextAlign.Center) } }
        (0 until skip + first.lengthOfMonth()).chunked(7).forEach { week ->
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(3.dp)) {
                repeat(7) { i ->
                    val n = (week.getOrNull(i) ?: -1) - skip + 1; val day = if (n in 1..first.lengthOfMonth()) first.withDayOfMonth(n) else null; val s = day?.let { read["$it"] } ?: 0
                    val fill = if (s >= 60) pal.accent.copy(alpha = (.25f + s / 5400f).coerceAtMost(1f)).compositeOver(pal.middle) else null
                    val ink = when { day?.isAfter(now) == true -> pal.text2.copy(alpha = .5f); fill == null -> pal.text; else -> maxOf(pal.text, pal.onAccent, compareBy { contrast(it, fill) }) }
                    if (day == null) Spacer(Modifier.weight(1f)) else Box(
                        Modifier.weight(1f).heightIn(min = 38.dp).clip(RoundedCornerShape(6.dp)).then(if (fill != null) Modifier.background(fill) else Modifier).then(if (day == now) Modifier.border(1.5.dp, pal.accent, RoundedCornerShape(6.dp)) else Modifier)
                            .clickable(!day.isAfter(now)) { onDay("$day") }.semantics(true) { contentDescription = "${day.monthDay()}, ${minutes(s)}" }, Alignment.Center,
                    ) { Text("$n", style = T.small, color = ink) }
                }
            }
        }
    }
}

@Composable
private fun FinishedBooks(m: ActivityModel) {
    val nav = LocalNav.current; val l = m.finished.data.orEmpty().asReversed(); if (l.isEmpty()) return
    SectionTitle("Finished in ${m.year}", line = true) { CountLink("History") { nav.open(historyScreen()) } }
    androidx.compose.foundation.lazy.LazyRow(Modifier.bleed(), contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(l.size) { i -> val b = l[i]; Column(Modifier.clickable(onClickLabel = b.str("title")) { b.i("bookId")?.let { nav.open(bookScreen(it, null)) } }) { Cover(Book.light(b.int("bookId"), b.s("title"), b.sl("authors"), b.s("coverVersion"), b.s("coverVersion") != null, b.s("format")), badges = false, tall = 128.dp); Text(localDay(b.s("endedOn"))?.monthDay().orEmpty(), Modifier.padding(top = 5.dp), style = T.tiny, color = pal.text2) } }
    }
}

@Composable
private fun ThisWeek(d: J, onDay: (String) -> Unit) {
    val all = d.obj("dailyActivity").a("days"); val days = all.takeLast(7); if (days.isEmpty()) return; val s = d.obj("snapshot"); val week = days.sumOf { it.long("totalSeconds") }; val before = s.obj("previousSevenDays").long("totalSeconds"); val max = days.maxOf { it.long("totalSeconds") }.coerceAtLeast(600)
    SectionTitle("This week") { CountText("${minutes(week)} in all") }
    Body {
        Row(Modifier.fillMaxWidth().height(150.dp), Arrangement.spacedBy(9.dp), Alignment.Bottom) { days.forEach { x -> val n = x.long("totalSeconds"); val on = x == days.last(); Column(Modifier.weight(1f).clickable(onClickLabel = "Sessions of this day") { onDay(x.str("day")) }, horizontalAlignment = Alignment.CenterHorizontally) { Text(if (n < 60) "" else "${n / 60}", style = T.tiny, color = pal.text2); Box(Modifier.padding(vertical = 4.dp).fillMaxWidth().height((104f * n / max).coerceAtLeast(3f).dp).background(if (n == 0L) pal.quietOn else if (on) pal.accent else pal.accent.copy(alpha = .55f), RoundedCornerShape(6.dp))); Text(localDay(x.str("day"))?.weekday(java.time.format.TextStyle.SHORT).orEmpty(), style = T.tiny, color = if (on) pal.text else pal.text2, maxLines = 1, softWrap = false) } } }
    }
}

@Composable
private fun Hours(d: J) {
    val r = d.obj("rhythm"); val hours = r.a("hours"); if (hours.none { it.long("totalSeconds") > 0 }) return; val max = (hours.maxOfOrNull { it.long("totalSeconds") } ?: 0L).coerceAtLeast(1); val ink = pal.accent; val dim = pal.quietOn
    SectionTitle("Time of day") { r.i("peakHour")?.let { CountText("Most at ${hour(it)}") } }
    Body { Canvas(Modifier.fillMaxWidth().height(96.dp)) { val w = size.width / 24; hours.forEach { h -> val n = h.long("totalSeconds").toFloat() / max; drawRoundRect(if (n == 0f) dim else ink.copy(alpha = .4f + .6f * n), Offset(h.int("hour") * w + 2, size.height - (n * size.height).coerceAtLeast(5f)), Size(w - 4, (n * size.height).coerceAtLeast(5f)), CornerRadius(7f)) } }; Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.SpaceBetween) { listOf(0, 6, 12, 18).forEach { Text(hour(it), Modifier.weight(1f), style = T.tiny, color = pal.text2) } } }
}
private fun hour(h: Int) = LocalTime.of(h.coerceIn(0, 23), 0).atDate(LocalDate.now()).atZone(java.time.ZoneId.systemDefault()).toInstant().time()

@Composable
private fun Devices(d: J) {
    val list = d.obj("sources").a("slices").filter { it.long("totalSeconds") > 0 }.sortedByDescending { it.long("totalSeconds") }; if (list.isEmpty()) return; val sum = list.sumOf { it.long("totalSeconds") }
    SectionTitle("Devices"); Body { Row(Modifier.fillMaxWidth().height(12.dp).clip(Pill)) { list.forEachIndexed { i, x -> Box(Modifier.weight(x.long("totalSeconds").toFloat() / sum).fillMaxHeight().background(lerpColor(pal.accent, pal.quietOn, (i * .3f).coerceAtMost(.8f)))) } }; list.forEachIndexed { i, x -> Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) { Dot(lerpColor(pal.accent, pal.quietOn, (i * .3f).coerceAtMost(.8f)), 10.dp); Text(deviceName(x.str("bucket")), Modifier.weight(1f).padding(start = 10.dp)); Text("${minutes(x.long("totalSeconds"))} · ${x.long("totalSeconds") * 100 / sum}%", style = T.small, color = pal.text2) } } }
}

@Composable
private fun DaySheet(day: String, m: ActivityModel, onClose: () -> Unit) {
    var d by remember { mutableStateOf<J?>(null) }; var problem by remember { mutableStateOf<String?>(null) }; val nav = LocalNav.current; LaunchedEffect(day) { try { d = Api.obj("/user-statistics/activity-days/$day", m.filter()) } catch (e: Exception) { problem = e.say() } }
    Sheet(onClose, localDay(day)?.weekdayFull() ?: day, d?.obj("totals")?.let { "${minutes(it.long("totalSeconds"))} · ${count(it.int("sessionsCount"), "session")}" }) { close ->
        val x = d; if (problem != null) Failed(problem!!) { close() } else if (x == null) Loading() else if (x.a("sessions").isEmpty()) Empty(Lu.BookOpen, "Nothing read on this day") else Rows { x.a("sessions").forEachIndexed { i, s -> if (i > 0) Line(); val b = Book.light(s.int("bookId"), s.s("bookTitle"), version = s.s("coverVersion"), hasCover = s.b("hasCover"), format = s.s("format")); Row(Modifier.fillMaxWidth().clickable { close(); nav.open(bookScreen(b.id, null)) }.padding(16.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) { Thumb(b, 40.dp); Column(Modifier.weight(1f).padding(horizontal = 13.dp)) { Text(b.title, style = T.rowBold, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(listOfNotNull(instant(s.s("startedAt"))?.time(), if (s.str("mediaBucket") == "listening") "Listened" else "Read", deviceName(s.s("sourceBucket"))).joinToString(" · "), style = T.small, color = pal.text2) }; Column(horizontalAlignment = Alignment.End) { Text(spanSeconds(s.long("durationOnDaySeconds")), style = T.button); s.d("progressDelta")?.takeIf { it > 0 }?.let { Text("+${percent(it)}", style = T.small, color = pal.good) } } } } }
    }
}

// The four detail pages

@Composable
private fun DetailPage(title: String, intro: String, path: String, libs: Set<Int>, e: Entry, extra: Pair<String, Any?>? = null, content: @Composable (J) -> Unit) {
    val nav = LocalNav.current; val l = e.hold("d:${extra?.second}") { Loader(e.scope) { Api.obj("/user-statistics/activity-details/$path", "libraryIds" to libs.toList().ifEmpty { null }, *(listOfNotNull(extra).toTypedArray())) } }
    Page(title, { nav.back() }) { item { val d = l.data; Text(intro, Modifier.padding(bottom = 14.dp), color = pal.text2); if (d == null) { if (l.error != null) Failed(l.error!!.say()) { l.refresh() } else Loading() } else content(d) } }
}
@Composable
private fun Bars(rows: List<Triple<String, Float, String>>) = Body { rows.forEachIndexed { i, (n, v, t) -> if (i > 0) Gap(12.dp); Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Text(n); Text(t, style = T.small, color = pal.text2) }; Bar(v, Modifier.padding(top = 5.dp), height = 8.dp) } }
@Composable
private fun Three(vararg f: Pair<String, String>) = Row(Modifier.fillMaxWidth().padding(bottom = 14.dp), Arrangement.spacedBy(9.dp)) { f.forEach { (v, n) -> Column(Modifier.weight(1f)) { Text(v, style = T.figure.copy(fontSize = 20.sp), maxLines = 1); Text(n, style = T.small, color = pal.text2) } } }

fun patternsScreen(libs: Set<Int>): Screen = Screen("patterns") { e -> DetailPage("Session length", "How long you read at a time, in the past year.", "session-patterns", libs, e) { d ->
    if (d.int("sampleCount") == 0) Empty(Lu.Timer, "No sessions yet") else Column {
        Three(spanSeconds(d.long("medianDurationSeconds")) to "usual length", trim(d.dbl("sessionsPerActiveWeek"), 1) to "sessions a week", "${d.int("sampleCount")}" to "sessions")
        val all = d.a("durationBuckets"); val max = (all.maxOfOrNull { it.int("sessionsCount") } ?: 0).coerceAtLeast(1); SectionTitle("By length"); Bars(all.map { b -> Triple(when (b.str("bucket")) { "short" -> "Under 15 minutes"; "medium" -> "15 to 45 minutes"; "long" -> "45 to 90 minutes"; else -> "Over 90 minutes" }, b.int("sessionsCount").toFloat() / max, count(b.int("sessionsCount"), "session")) })
        val weeks = d.a("weeks").takeLast(16); val top = weeks.maxOfOrNull { it.long("totalSeconds") }?.coerceAtLeast(1) ?: 1; SectionTitle("Week by week"); Body { Row(Modifier.fillMaxWidth().height(110.dp), Arrangement.spacedBy(4.dp), Alignment.Bottom) { weeks.forEach { w -> Box(Modifier.weight(1f).height((106f * w.long("totalSeconds") / top).coerceAtLeast(3f).dp).background(pal.accent.copy(alpha = .8f), RoundedCornerShape(4.dp))) } }; if (weeks.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(top = 7.dp), Arrangement.SpaceBetween) { Text(localDay(weeks.first().s("weekStart"))?.monthDay().orEmpty(), style = T.tiny, color = pal.text2); Text(localDay(weeks.last().s("weekStart"))?.monthDay().orEmpty(), style = T.tiny, color = pal.text2) } }
    } } }

fun speedScreen(libs: Set<Int>): Screen = Screen("speed") { e -> var format by e.hold("f") { mutableStateOf<String?>(null) }; DetailPage("Days per book", "Days from starting a book to finishing it.", "completion-speed", libs, e, "format" to format) { d -> Column {
    val f = d.sl("availableFormats"); if (f.size > 1) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 12.dp), Arrangement.spacedBy(8.dp)) { Chip("All", format == null) { format = null }; f.forEach { x -> Chip(x.uppercase(), format == x) { format = x } } }
    if (d.int("sampleCount") == 0) Empty(Lu.Gauge, "No finished books yet") else { Three(count(d.dbl("medianDays").roundToInt(), "day") to "half take at most", count(d.dbl("percentile75Days").roundToInt(), "day") to "three in four take at most", "${d.int("sampleCount")}" to "books"); val all = d.a("buckets"); val max = (all.maxOfOrNull { it.int("completionsCount") } ?: 0).coerceAtLeast(1); Bars(all.map { b -> Triple(when (b.str("bucket")) { "up_to_7" -> "Up to a week"; "8_to_30" -> "8 to 30 days"; "31_to_90" -> "1 to 3 months"; "91_to_180" -> "3 to 6 months"; "181_to_365" -> "6 to 12 months"; else -> "Over a year" }, b.int("completionsCount").toFloat() / max, count(b.int("completionsCount"), "book")) }) }
} } }

fun genreTimeScreen(libs: Set<Int>): Screen = Screen("genre-time") { e -> val nav = LocalNav.current; DetailPage("Time by genre", "The past year.", "genre-time", libs, e) { d -> var open by remember { mutableStateOf<String?>(null) }; val g = d.a("genres"); if (g.isEmpty()) Empty(Lu.Theater, "No reading time yet") else Column { Three(minutes(d.long("totalSeconds")) to "in all", "${g.size}" to "genres"); val max = (g.maxOfOrNull { it.long("totalSeconds") } ?: 0L).coerceAtLeast(1)
    Rows { g.forEachIndexed { i, x -> if (i > 0) Line(); val n = x.str("genre"); Column(Modifier.fillMaxWidth().clickable { open = if (open == n) null else n }.padding(16.dp, 12.dp)) { Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Text(n, style = T.rowBold); Text(minutes(x.long("totalSeconds")), style = T.small, color = pal.text2) }; Bar(x.long("totalSeconds").toFloat() / max, Modifier.padding(top = 6.dp), height = 7.dp); if (open == n) x.a("authors").forEach { a -> Text(a.s("author") ?: "Unknown author", Modifier.padding(top = 12.dp), style = T.button); a.a("books").forEach { b -> Row(Modifier.fillMaxWidth().clickable { nav.open(bookScreen(b.int("bookId"), null)) }.padding(vertical = 7.dp), Arrangement.SpaceBetween) { Text(b.str("title"), Modifier.weight(1f), color = pal.text2, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(minutes(b.long("totalSeconds")), style = T.small, color = pal.text2) } } } } } } } } }

fun paceScreen(libs: Set<Int>): Screen = Screen("pace") { e -> var media by e.hold("m") { mutableStateOf<String?>(null) }; DetailPage("Progress per session", "How much of a book you get through, by length of session.", "pace", libs, e, "media" to media) { d -> Column { Segmented(listOf(Seg(null, "All"), Seg("reading", "Reading"), Seg("listening", "Listening")), media) { media = it }; Gap(14.dp); val b = d.a("bands"); if (d.int("sampleCount") == 0) Empty(Lu.Footprints, "No sessions yet") else { val max = (b.maxOfOrNull { it.dbl("medianProgressDelta") } ?: 0.0).coerceAtLeast(.1); Bars(b.map { x -> Triple(when (x.str("band")) { "under_15" -> "Under 15 minutes"; "15_to_30" -> "15 to 30 minutes"; "30_to_60" -> "30 minutes to an hour"; "60_to_120" -> "1 to 2 hours"; else -> "2 to 4 hours" }, (x.dbl("medianProgressDelta") / max).toFloat(), x.d("medianProgressDelta")?.let { "${percent(it)} of a book" } ?: "No sessions") }); Footnote("From ${count(d.int("sampleCount"), "session")} in the past year.") } } } }
