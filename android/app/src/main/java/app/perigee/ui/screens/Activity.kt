package app.perigee.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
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
import app.perigee.ui.theme.pal
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

class ActivityModel(val e: Entry) {
    var part by mutableStateOf("insights"); var libraries by mutableStateOf<Set<Int>>(emptySet()); var year by mutableIntStateOf(LocalDate.now().year)
    fun filter() = "libraryIds" to libraries.toList().ifEmpty { null }
    val data = Loader(e.scope, { it is Event.Progress || it == Event.Resume }) { Api.obj("/user-statistics/activity-overview", filter()) }
    val calendar = Loader(e.scope, { it is Event.Progress }) { Api.obj("/user-statistics/activity-calendar/$year", filter()) }
    val finished = Loader(e.scope, { it is Event.Books || it is Event.Progress }) { Api.obj("/reading-history", "year" to year, "limit" to 200, "sort" to "oldest", "outcomes" to listOf("completed")).a("items") }
    val open = Loader(e.scope, { it is Event.Progress }) { Books.page("/books/query", Books.body(0, Sort("lastReadAt", "desc"), listOf(rule("readStatus", "includesAny", listOf("reading", "rereading"))), size = 12)).items }
    val libs = Loader(e.scope) { Books.libraries() }
    val awards = Loader(e.scope, { it is Event.Progress || it == Event.Resume }) { coroutineScope { val a = async { Api.obj("/achievements") }; val h = async { runCatching { Api.obj("/achievements/hints") }.getOrDefault(EMPTY) }; a.await().with("hints" to h.await().a("hints")) } }
    fun reload() { data.refresh(); calendar.refresh(); finished.refresh() }
}

fun activityScreen(): Screen = Screen("activity") { e -> ActivityPage(e.hold { ActivityModel(e) }) }

@Composable
private fun ActivityPage(m: ActivityModel) {
    val nav = LocalNav.current; var libs by remember { mutableStateOf(false) }; var goal by remember { mutableStateOf(false) }; var day by remember { mutableStateOf<String?>(null) }; Session.access.nowState()
    Page("Activity", { nav.back() }, onRefresh = { m.data.refresh(pull = true); m.calendar.refresh(); m.finished.refresh(); m.awards.refresh() }, refreshing = m.data.pulled, actions = { if (m.part == "insights") Box { IconBtn(Lu.ListFilter, "Libraries", tint = if (m.libraries.isNotEmpty()) pal.accent else pal.text) { libs = true }; if (m.libraries.isNotEmpty()) Badge(m.libraries.size) } else IconBtn(Lu.LayoutGrid, "All achievements") { nav.open(allAchievementsScreen()) } }) {
        item { Segmented(listOf(Seg("insights", "Insights"), Seg("achievements", "Achievements")), m.part) { m.part = it } }
        if (m.part == "achievements") item { Achievements(m) }
        else if (m.data.data == null) item { val x = m.data.error; if (x == null) Loading() else if (Session.access.value != Access.Full) Empty(Lu.KeyRound, "Activity needs a full access key", "This key or server does not hand out reading insights. See Account under More.") else Failed(x.say()) { m.data.refresh() } }
        else item { Insights(m, { goal = true }) { day = it } }
    }
    if (libs) Sheet({ libs = false }, "Libraries") { Card { CheckRow("All libraries", m.libraries.isEmpty()) { m.libraries = emptySet(); m.reload() }; m.libs.data.orEmpty().forEach { l -> Line(); val id = l.int("id"); CheckRow(l.str("name"), id in m.libraries) { m.libraries = m.libraries.let { if (id in it) it - id else it + id }; m.reload() } } } }
    if (goal) GoalSheet(m) { goal = false }
    day?.let { DaySheet(it, m) { day = null } }
}

@Composable
private fun Insights(m: ActivityModel, onGoal: () -> Unit, onDay: (String) -> Unit) {
    val nav = LocalNav.current; val d = m.data.data!!; val s = d.obj("snapshot"); val now = LocalDate.now()
    Column(Modifier.fillMaxWidth()) {
        if (now.monthValue == 12 || now.monthValue == 1) { val y = if (now.monthValue == 1) now.year - 1 else now.year; Gap(16.dp); Card(Modifier.clickable { nav.open(yearReviewScreen(y)) }, PaddingValues(18.dp), lerpColor(pal.card, pal.accent, .15f)) { Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text("YEAR IN REVIEW $y", style = T.group, color = pal.accent); Text("Your year in books, told as a story you can share.", Modifier.padding(top = 6.dp), style = T.rowBold) }; Box(Modifier.size(50.dp).background(pal.accent, Pill), Alignment.Center) { Ic(Lu.Play, "Play", pal.onAccent) } } } }
        val today = s.obj("today").long("totalSeconds"); val week = s.obj("lastSevenDays").long("totalSeconds"); val before = s.obj("previousSevenDays").long("totalSeconds"); val streak = s.int("currentStreak"); val sessions = d.obj("dailyActivity").a("days").lastOrNull()?.takeIf { it.str("day") == "$now" }?.int("sessionsCount") ?: 0
        Row(Modifier.fillMaxWidth().padding(vertical = 18.dp)) {
            Figure("TODAY", minutes(today), if (today < 1) "Not yet today" else count(sessions.coerceAtLeast(1), "session")) { nav.open(patternsScreen(m.libraries)) }
            Figure("THIS WEEK", minutes(week), if (before == 0L) "A fresh start" else ((week - before) * 100.0 / before).roundToInt().let { (if (it >= 0) "+" else "−") + "${abs(it)}% on last" }) { nav.open(genreTimeScreen(m.libraries)) }
            Figure("STREAK", count(streak, "day"), "Longest ${s.int("longestStreak")}") { nav.open(paceScreen(m.libraries)) }
        }
        Dial(m, d, onGoal, onDay); ShelfOfYear(m, d, onGoal); ThisWeek(d, onDay); Tonight(d)
        m.open.data?.takeIf { it.isNotEmpty() }?.let { l -> SectionTitle("Books open now") { CountText("${l.size}") }; Card { l.take(6).forEachIndexed { i, b -> if (i > 0) Line(); Row(Modifier.fillMaxWidth().clickable { nav.open(bookScreen(b.id, b)) }.padding(13.dp), verticalAlignment = Alignment.CenterVertically) { Thumb(b, 40.dp); Column(Modifier.weight(1f).padding(horizontal = 13.dp)) { Text(b.title, style = T.rowBold, maxLines = 1, overflow = TextOverflow.Ellipsis); Bar(((b.progress ?: 0.0) / 100).toFloat(), Modifier.padding(vertical = 7.dp)); Text(pace(b), style = T.small, color = pal.text2) }; Text(percent(b.progress ?: 0.0), style = T.button) } } } }
        Hours(d); Devices(d)
        SectionTitle("More details"); Card { LinkRow("Session patterns", "How long and how often you read", Lu.Timer) { nav.open(patternsScreen(m.libraries)) }; Line(); LinkRow("Completion speed", "How many days a book takes you", Lu.Gauge) { nav.open(speedScreen(m.libraries)) }; Line(); LinkRow("Time by genre", "Where your hours go", Lu.Theater) { nav.open(genreTimeScreen(m.libraries)) }; Line(); LinkRow("Pace", "How far you get in a sitting", Lu.Footprints) { nav.open(paceScreen(m.libraries)) } }
    }
}

/** "On this pace, done in 6 days", from the day the book was started. */
private fun pace(b: Book): String { val p = b.progress ?: 0.0; val from = localDay(b.raw.o("readStatus")?.s("startedAt")) ?: return "In progress"; val days = ChronoUnit.DAYS.between(from, LocalDate.now()).coerceAtLeast(0) + 1; if (p < 1) return "Started ${from.relative().lowercase()}"; val left = ((100 - p) / (p / days)).roundToInt().coerceAtLeast(1); return if (left > 400) "Started ${from.monthDay()}" else "Started ${from.monthDay()} · about ${count(left, "day")} left at this pace" }

@Composable
private fun androidx.compose.foundation.layout.RowScope.Figure(title: String, value: String, sub: String, onClick: () -> Unit) = Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(6.dp)) { Text(title, style = T.group.copy(fontSize = 11.sp, letterSpacing = 1.1.sp), color = pal.text2, maxLines = 1); Text(value, Modifier.padding(top = 4.dp), style = T.figure, maxLines = 1); Text(sub, style = T.small, color = pal.text2) }

/** Made-up reading for the dial while there is too little of one's own. */
private fun sample(year: Int): List<Pair<LocalDate, Long>> { val r = java.util.Random(7); return (0 until LocalDate.of(year, 12, 31).dayOfYear).map { LocalDate.of(year, 1, 1).plusDays(it.toLong()) to if (r.nextInt(5) == 0) 0L else (600 + r.nextInt(5400)).toLong() } }

@Composable
private fun Dial(m: ActivityModel, d: J, onGoal: () -> Unit, onDay: (String) -> Unit) {
    val now = LocalDate.now(); val year = m.year; val days = m.calendar.data?.takeIf { it.int("year") == year }?.a("days") ?: d.obj("calendar").a("days"); val years = (m.calendar.data ?: d.obj("calendar")).il("availableYears")
    val mine = days.associate { it.str("day") to it.long("totalSeconds") }; val few = mine.values.count { it > 0 } < 3 && year == now.year
    val read = if (few) sample(year).filter { !it.first.isAfter(now) } else mine.mapNotNull { x -> localDay(x.key)?.let { it to x.value } }
    val goal = d.obj("goal"); val target = goal.i("goalBooks"); val books = if (few) listOf(2, 5, 7, 9, 11).map { LocalDate.of(year, it, 14) }.filter { !it.isAfter(now) } else m.finished.data.orEmpty().mapNotNull { localDay(it.s("endedOn")) }.filter { it.year == year }
    val done = if (few) books.size else if (year == now.year) goal.int("completedBooks") else books.size
    val max = read.maxOfOrNull { it.second }?.coerceAtLeast(1800) ?: 1800; val ink = pal.accent; val quiet = pal.quietOn; val text = pal.text2; val good = pal.good; val top = pal.text; val measure = rememberTextMeasurer(); val month = T.tiny.copy(color = text, fontWeight = FontWeight.Medium); val length = LocalDate.of(year, 12, 31).dayOfYear
    if (years.size > 1) Row(Modifier.fillMaxWidth(), Arrangement.Center, Alignment.CenterVertically) { IconBtn(Lu.ChevronLeft, "Year before", year > years.min()) { m.year--; m.calendar.refresh(); m.finished.refresh() }; Text("$year", style = T.rowBold); IconBtn(Lu.ChevronRight, "Year after", year < years.max()) { m.year++; m.calendar.refresh(); m.finished.refresh() } }
    Box(Modifier.fillMaxWidth(), Alignment.TopCenter) {
        BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(1f).padding(4.dp), Alignment.Center) {
            Canvas(Modifier.fillMaxSize().semantics { contentDescription = "Reading in $year, day by day. $done books finished" }.pointerInput(year, few) { detectTapGestures { p -> val c = Offset(size.width / 2f, size.height / 2f); val r = hypot(p.x - c.x, p.y - c.y); if (r > size.width * .29f && !few) { val a = (atan2(p.x - c.x, c.y - p.y) + 2 * PI) % (2 * PI); val on = LocalDate.of(year, 1, 1).plusDays((a / (2 * PI) * length).toLong()); if (!on.isAfter(now)) onDay("$on") } } }) {
                val c = center; val inner = size.width * .335f; val room = size.width * .105f
                fun at(day: Int, r: Float): Offset { val a = 2 * PI * (day - .5) / length; return Offset(c.x + (sin(a) * r).toFloat(), c.y - (cos(a) * r).toFloat()) }
                val got = read.associate { it.first.dayOfYear to it.second }
                for (i in 1..length) { val s = got[i] ?: 0; val h = if (s > 0) (.12f + .88f * (s.toFloat() / max)) * room else 2.5f; drawLine(if (s > 0) lerpColor(quiet, ink, .35f + .65f * (s.toFloat() / max)) else quiet, at(i, inner), at(i, inner + h), 2.1.dp.toPx(), StrokeCap.Round) }
                for (i in 1..12) { val t = measure.measure("JFMAMJJASOND"[i - 1].toString(), month); val p = at(LocalDate.of(year, i, 15).dayOfYear, size.width * .475f); drawText(t, topLeft = Offset(p.x - t.size.width / 2, p.y - t.size.height / 2)) }
                books.forEach { drawCircle(good, 3.6.dp.toPx(), at(it.dayOfYear, inner - 9.dp.toPx())) }
                if (year == now.year) { val p = at(now.dayOfYear, inner - 9.dp.toPx()); drawCircle(ink.copy(alpha = .25f), 10.dp.toPx(), p); drawCircle(top, 4.5.dp.toPx(), p) }
            }
            Column(Modifier.clip(RoundedCornerShape(28.dp)).clickable(onClickLabel = "Change the yearly goal", onClick = onGoal).padding(horizontal = 10.dp, vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(if (year == now.year) "$year · DAY ${now.dayOfYear}" else "$year", style = T.group.copy(fontSize = 11.sp), color = pal.text2); Text("$done", style = T.bookTitle.copy(fontSize = 58.sp, lineHeight = 64.sp)); Text(if (target != null) "of $target books" else if (done == 1) "book finished" else "books finished", style = T.button)
                Text(if (target == null) "Set a goal" else if (done >= target) "Goal reached" else if (year == now.year) "${target - done} to go by December 31" else "", Modifier.padding(top = 4.dp), style = T.small, color = if (target != null && done >= target) pal.good else pal.accent)
            }
        }
        if (few) Tag("Sample data", modifier = Modifier.background(pal.card, Pill))
    }
}

private val SPINES = listOf(0xFFBF616A, 0xFF5E81AC, 0xFFD08770, 0xFF8FBCBB, 0xFFEBCB8B, 0xFFB48EAD, 0xFFA3BE8C, 0xFF4C566A, 0xFF81A1C1, 0xFF88C0D0)

@Composable
private fun ShelfOfYear(m: ActivityModel, d: J, onGoal: () -> Unit) {
    val nav = LocalNav.current; val l = m.finished.data.orEmpty(); val year = m.year; val goal = d.obj("goal").i("goalBooks")?.takeIf { year == LocalDate.now().year }; if (l.isEmpty() && goal == null) return
    val pages = l.sumOf { it.int("pageCount") }; val left = ((goal ?: 0) - l.size).coerceAtLeast(0)
    SectionTitle("Your $year shelf") { if (pages > 0) CountText("${grouped(pages.toLong())} pages") }
    Card(pad = PaddingValues(horizontal = 14.dp)) { androidx.compose.foundation.lazy.LazyRow(Modifier.fillMaxWidth().height(174.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom) {
        items(l.size) { i -> val b = l[i]; val seed = b.str("title").hashCode() and Int.MAX_VALUE; val w = (22 + (b.int("pageCount", 250) / 28)).coerceIn(24, 58); val c = Color(SPINES[seed % SPINES.size]); val ink = if (app.perigee.ui.theme.contrast(c, Color.White) > 3) Color.White else Color(0xFF1B1B1B)
            Box(Modifier.width(w.dp).height((118 + seed % 42).dp).background(c, RoundedCornerShape(3.dp, 3.dp, 0.dp, 0.dp)).clickable(onClickLabel = b.str("title")) { b.i("bookId")?.let { nav.open(bookScreen(it, null)) } }, Alignment.Center) { Text(b.str("title"), Modifier.rotated(), style = T.tiny.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold, fontSize = 12.sp), color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis); Box(Modifier.align(Alignment.TopCenter).padding(top = 9.dp).fillMaxWidth().height(2.dp).background(ink.copy(alpha = .35f))) } }
        items(left.coerceAtMost(60)) { val c = pal.text2; Canvas(Modifier.width(26.dp).height(128.dp).clickable(onClickLabel = "Change the yearly goal", onClick = onGoal)) { drawRoundRect(c.copy(alpha = .5f), cornerRadius = CornerRadius(6f), style = Stroke(1.4.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(9f, 8f)))) } }
    }; Box(Modifier.fillMaxWidth().height(7.dp).background(lerpColor(pal.quietOn, pal.accent, .25f))) ; Gap(8.dp) }
    val lines = ArrayList<String>(); if (l.isNotEmpty()) { val a = l.first(); val z = l.last(); val mon = { x: J -> localDay(x.s("endedOn"))?.let { monthName(it.monthValue) } ?: "some day" }; lines += if (l.size == 1) "${a.str("title")} in ${mon(a)}" else "${a.str("title")} in ${mon(a)} to ${z.str("title")} in ${mon(z)}" }
    if (goal != null) { lines += if (left > 0) "${count(left, "space")} left." else "The shelf is full."; val more = (d.obj("goal").dbl("projectedBooks").roundToInt() - l.size).coerceAtLeast(0); if (left > 0) lines += if (more == 0) "On this pace, no more will be finished by December 31." else "On this pace, $more more follow${if (more == 1) "s" else ""} by December 31." }
    Text(lines.joinToString("\n"), Modifier.padding(4.dp, 10.dp), style = T.small, color = pal.text2)
}

/** Text that runs from the bottom to the top. */
private fun Modifier.rotated() = rotate(-90f).layout { m, c -> val p = m.measure(androidx.compose.ui.unit.Constraints(maxWidth = 100.dp.roundToPx())); val w = minOf(p.width, c.maxWidth); layout(w, minOf(p.height, c.maxHeight)) { p.place((w - p.width) / 2, 0) } }

@Composable
private fun ThisWeek(d: J, onDay: (String) -> Unit) {
    val all = d.obj("dailyActivity").a("days"); val days = all.takeLast(7); if (days.isEmpty()) return; val s = d.obj("snapshot"); val week = days.sumOf { it.long("totalSeconds") }; val before = s.obj("previousSevenDays").long("totalSeconds"); val max = days.maxOf { it.long("totalSeconds") }.coerceAtLeast(600)
    SectionTitle("This week") { CountText(minutes(week)) }
    Card(pad = PaddingValues(16.dp)) {
        Row(Modifier.fillMaxWidth().height(150.dp), Arrangement.spacedBy(9.dp), Alignment.Bottom) { days.forEach { x -> val n = x.long("totalSeconds"); val on = x == days.last(); Column(Modifier.weight(1f).clickable(onClickLabel = "Sessions of this day") { onDay(x.str("day")) }, horizontalAlignment = Alignment.CenterHorizontally) { Text(if (n < 60) "" else "${n / 60}", style = T.tiny, color = pal.text2); Box(Modifier.padding(vertical = 4.dp).fillMaxWidth().height((104f * n / max).coerceAtLeast(3f).dp).background(if (n == 0L) pal.quietOn else if (on) pal.accent else pal.accent.copy(alpha = .55f), RoundedCornerShape(6.dp))); Text(localDay(x.str("day"))?.weekday(java.time.format.TextStyle.SHORT).orEmpty(), style = T.tiny, color = if (on) pal.text else pal.text2, maxLines = 1, softWrap = false) } } }
        val best = days.maxBy { it.long("totalSeconds") }; val old = all.dropLast(7).takeLast(7); val beat = days.indices.count { i -> old.getOrNull(i)?.let { days[i].long("totalSeconds") > it.long("totalSeconds") } ?: false }
        if (week > 0) Text(listOfNotNull(if (before > 0) ((week - before) * 100.0 / before).roundToInt().let { if (it >= 0) "Up $it% on last week." else "Down ${-it}% on last week." } else null, "${localDay(best.str("day"))?.weekday() ?: "One day"} did the most" + if (before > 0) ", and ${count(beat, "day")} beat last week." else ".").joinToString(" "), Modifier.padding(top = 12.dp), style = T.small, color = pal.text2)
    }
}

@Composable
private fun Tonight(d: J) {
    val today = d.obj("snapshot").obj("today").long("totalSeconds"); val dow = LocalDate.now().dayOfWeek.value % 7; val usual = d.obj("rhythm").a("weekdays").firstOrNull { it.int("dayOfWeek") == dow }?.long("averageSeconds") ?: 0; if (today < 60) return
    SectionTitle("Reading now · ${LocalDate.now().weekday()}"); Card(pad = PaddingValues(16.dp)) { val over = (today - usual) / 60; Text(if (usual < 60) "A new day for reading: ${minutes(today)} so far" else if (over >= 0) "${count(over.toInt(), "minute")} past a usual ${LocalDate.now().weekday()} already" else "${count((-over).toInt(), "minute")} short of a usual ${LocalDate.now().weekday()}", style = T.rowBold); Bar((today.toFloat() / maxOf(usual, today, 1)), Modifier.padding(top = 12.dp), height = 7.dp); Row(Modifier.fillMaxWidth().padding(top = 7.dp), Arrangement.SpaceBetween) { Text("${minutes(today)} today", style = T.small, color = pal.text2); if (usual >= 60) Text("${minutes(usual)} as a rule", style = T.small, color = pal.text2) } }
}

@Composable
private fun Hours(d: J) {
    val r = d.obj("rhythm"); val hours = r.a("hours"); if (hours.none { it.long("totalSeconds") > 0 }) return; val max = (hours.maxOfOrNull { it.long("totalSeconds") } ?: 0L).coerceAtLeast(1); val ink = pal.accent; val dim = pal.quietOn
    SectionTitle("Hours") { r.i("peakHour")?.let { CountText("Most at ${hour(it)}") } }
    Card(pad = PaddingValues(16.dp)) { Canvas(Modifier.fillMaxWidth().height(96.dp)) { val w = size.width / 24; hours.forEach { h -> val n = h.long("totalSeconds").toFloat() / max; drawRoundRect(if (n == 0f) dim else ink.copy(alpha = .4f + .6f * n), Offset(h.int("hour") * w + 2, size.height - (n * size.height).coerceAtLeast(5f)), Size(w - 4, (n * size.height).coerceAtLeast(5f)), CornerRadius(7f)) } }; Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.SpaceBetween) { listOf(0, 6, 12, 18).forEach { Text(hour(it), Modifier.weight(1f), style = T.tiny, color = pal.text2) } } }
}
private fun hour(h: Int) = LocalTime.of(h.coerceIn(0, 23), 0).atDate(LocalDate.now()).atZone(java.time.ZoneId.systemDefault()).toInstant().time()

@Composable
private fun Devices(d: J) {
    val list = d.obj("sources").a("slices").filter { it.long("totalSeconds") > 0 }.sortedByDescending { it.long("totalSeconds") }; if (list.isEmpty()) return; val sum = list.sumOf { it.long("totalSeconds") }
    SectionTitle("Where you read"); Card(pad = PaddingValues(16.dp)) { Row(Modifier.fillMaxWidth().height(12.dp).clip(Pill)) { list.forEachIndexed { i, x -> Box(Modifier.weight(x.long("totalSeconds").toFloat() / sum).fillMaxHeight().background(lerpColor(pal.accent, pal.quietOn, (i * .3f).coerceAtMost(.8f)))) } }; list.forEachIndexed { i, x -> Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) { Dot(lerpColor(pal.accent, pal.quietOn, (i * .3f).coerceAtMost(.8f)), 10.dp); Text(deviceName(x.str("bucket")), Modifier.weight(1f).padding(start = 10.dp)); Text("${minutes(x.long("totalSeconds"))} · ${x.long("totalSeconds") * 100 / sum}%", style = T.small, color = pal.text2) } } }
}

@Composable
private fun GoalSheet(m: ActivityModel, onClose: () -> Unit) {
    val scope = rememberCoroutineScope(); val config = Session.settings.obj("dashboardConfig"); var n by remember { mutableIntStateOf(m.data.data?.obj("goal")?.i("goalBooks") ?: 12) }; var busy by remember { mutableStateOf(false) }
    fun save(v: Int?, c: () -> Unit) { busy = true; scope.launch { try { Account.save(jo("dashboardConfig" to config.with("readingGoal" to v))); m.data.refresh(); Bus.send(Event.Progress(null)); c() } catch (e: Exception) { Toasts.show(e.say()) } finally { busy = false } } }
    Sheet(onClose, "Yearly goal", left = { c -> TextBtn("Cancel", onClick = c) }, right = { c -> SheetAction("Save", true, busy) { save(n, c) } }) { c -> Stepper("$n", if (n == 1) "book a year" else "books a year", big = true, canDown = n > 1, canUp = n < 999, onDown = { n-- }, onUp = { n++ }); Gap(); Presets(listOf(6, 12, 24, 36, 52, 100).map { it to "$it" }, n, 6) { n = it }; Footnote("Kept with your account, so the web and your other devices show it too."); if (m.data.data?.obj("goal")?.i("goalBooks") != null) TextBtn("Remove the goal", color = pal.danger) { save(null, c) } }
}

@Composable
private fun DaySheet(day: String, m: ActivityModel, onClose: () -> Unit) {
    var d by remember { mutableStateOf<J?>(null) }; var problem by remember { mutableStateOf<String?>(null) }; val nav = LocalNav.current; LaunchedEffect(day) { try { d = Api.obj("/user-statistics/activity-days/$day", m.filter()) } catch (e: Exception) { problem = e.say() } }
    Sheet(onClose, localDay(day)?.weekdayFull() ?: day, d?.obj("totals")?.let { "${minutes(it.long("totalSeconds"))} · ${count(it.int("sessionsCount"), "session")}" }) { close ->
        val x = d; if (problem != null) Failed(problem!!) { close() } else if (x == null) Loading() else if (x.a("sessions").isEmpty()) Empty(Lu.Moon, "No reading", "Nothing was read on this day.") else Card { x.a("sessions").forEachIndexed { i, s -> if (i > 0) Line(); val b = Book.light(s.int("bookId"), s.s("bookTitle"), version = s.s("coverVersion"), hasCover = s.b("hasCover"), format = s.s("format")); Row(Modifier.fillMaxWidth().clickable { close(); nav.open(bookScreen(b.id, null)) }.padding(13.dp), verticalAlignment = Alignment.CenterVertically) { Thumb(b, 40.dp); Column(Modifier.weight(1f).padding(horizontal = 13.dp)) { Text(b.title, style = T.rowBold, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(listOfNotNull(instant(s.s("startedAt"))?.time(), if (s.str("mediaBucket") == "listening") "Listened" else "Read", deviceName(s.s("sourceBucket"))).joinToString(" · "), style = T.small, color = pal.text2) }; Column(horizontalAlignment = Alignment.End) { Text(spanSeconds(s.long("durationOnDaySeconds")), style = T.button); s.d("progressDelta")?.takeIf { it > 0 }?.let { Text("+${percent(it)}", style = T.small, color = pal.good) } } } } }
    }
}

// The four detail pages

@Composable
private fun DetailPage(title: String, intro: String, path: String, libs: Set<Int>, e: Entry, extra: Pair<String, Any?>? = null, content: @Composable (J) -> Unit) {
    val nav = LocalNav.current; val l = e.hold("d:${extra?.second}") { Loader(e.scope) { Api.obj("/user-statistics/activity-details/$path", "libraryIds" to libs.toList().ifEmpty { null }, *(listOfNotNull(extra).toTypedArray())) } }
    Page(title, { nav.back() }) { item { val d = l.data; Text(intro, Modifier.padding(4.dp, 0.dp, 4.dp, 12.dp), color = pal.text2); if (d == null) { if (l.error != null) Failed(l.error!!.say()) { l.refresh() } else Loading() } else content(d) } }
}
@Composable
private fun Bars(rows: List<Triple<String, Float, String>>) = Card(pad = PaddingValues(16.dp)) { rows.forEachIndexed { i, (n, v, t) -> if (i > 0) Gap(12.dp); Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Text(n); Text(t, style = T.small, color = pal.text2) }; Bar(v, Modifier.padding(top = 5.dp), height = 8.dp) } }
@Composable
private fun Three(vararg f: Pair<String, String>) = Row(Modifier.fillMaxWidth().padding(bottom = 14.dp), Arrangement.spacedBy(9.dp)) { f.forEach { (v, n) -> Card(Modifier.weight(1f), PaddingValues(13.dp)) { Text(v, style = T.figure.copy(fontSize = 20.sp), maxLines = 1); Text(n, style = T.tiny, color = pal.text2) } } }

fun patternsScreen(libs: Set<Int>): Screen = Screen("patterns") { e -> DetailPage("Session patterns", "How long you read in one sitting, and how often.", "session-patterns", libs, e) { d ->
    if (d.int("sampleCount") == 0) Empty(Lu.Timer, "Not enough yet", "Read a few times and this fills in.") else Column {
        Three(spanSeconds(d.long("medianDurationSeconds")) to "a usual sitting", trim(d.dbl("sessionsPerActiveWeek"), 1) to "sittings a week", "${d.int("sampleCount")}" to "sittings counted")
        val all = d.a("durationBuckets"); val max = (all.maxOfOrNull { it.int("sessionsCount") } ?: 0).coerceAtLeast(1); SectionTitle("By length"); Bars(all.map { b -> Triple(when (b.str("bucket")) { "short" -> "Short, under 15 minutes"; "medium" -> "15 to 45 minutes"; "long" -> "45 to 90 minutes"; else -> "Longer than that" }, b.int("sessionsCount").toFloat() / max, count(b.int("sessionsCount"), "sitting")) })
        val weeks = d.a("weeks").takeLast(16); val top = weeks.maxOfOrNull { it.long("totalSeconds") }?.coerceAtLeast(1) ?: 1; SectionTitle("Week by week"); Card(pad = PaddingValues(16.dp)) { Row(Modifier.fillMaxWidth().height(110.dp), Arrangement.spacedBy(4.dp), Alignment.Bottom) { weeks.forEach { w -> Box(Modifier.weight(1f).height((106f * w.long("totalSeconds") / top).coerceAtLeast(3f).dp).background(pal.accent.copy(alpha = .8f), RoundedCornerShape(4.dp))) } }; if (weeks.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(top = 7.dp), Arrangement.SpaceBetween) { Text(localDay(weeks.first().s("weekStart"))?.monthDay().orEmpty(), style = T.tiny, color = pal.text2); Text(localDay(weeks.last().s("weekStart"))?.monthDay().orEmpty(), style = T.tiny, color = pal.text2) } }
    } } }

fun speedScreen(libs: Set<Int>): Screen = Screen("speed") { e -> var format by e.hold("f") { mutableStateOf<String?>(null) }; DetailPage("Completion speed", "Days from starting a book to finishing it.", "completion-speed", libs, e, "format" to format) { d -> Column {
    val f = d.sl("availableFormats"); if (f.size > 1) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 12.dp), Arrangement.spacedBy(8.dp)) { Chip("All", format == null) { format = null }; f.forEach { x -> Chip(x.uppercase(), format == x) { format = x } } }
    if (d.int("sampleCount") == 0) Empty(Lu.Gauge, "Not enough yet", "Finish a book and it shows here.") else { Three(count(d.dbl("medianDays").roundToInt(), "day") to "half are done in", count(d.dbl("percentile75Days").roundToInt(), "day") to "three in four", "${d.int("sampleCount")}" to "books counted"); val all = d.a("buckets"); val max = (all.maxOfOrNull { it.int("completionsCount") } ?: 0).coerceAtLeast(1); Bars(all.map { b -> Triple(when (b.str("bucket")) { "up_to_7" -> "Up to a week"; "8_to_30" -> "8 to 30 days"; "31_to_90" -> "1 to 3 months"; "91_to_180" -> "3 to 6 months"; "181_to_365" -> "6 to 12 months"; else -> "Over a year" }, b.int("completionsCount").toFloat() / max, count(b.int("completionsCount"), "book")) }) }
} } }

fun genreTimeScreen(libs: Set<Int>): Screen = Screen("genre-time") { e -> val nav = LocalNav.current; DetailPage("Time by genre", "Where your reading time went this past year.", "genre-time", libs, e) { d -> var open by remember { mutableStateOf<String?>(null) }; val g = d.a("genres"); if (g.isEmpty()) Empty(Lu.Theater, "Not enough yet", "Read a book with a genre and it shows here.") else Column { Three(minutes(d.long("totalSeconds")) to "read in all", "${g.size}" to "genres"); val max = (g.maxOfOrNull { it.long("totalSeconds") } ?: 0L).coerceAtLeast(1)
    Card { g.forEachIndexed { i, x -> if (i > 0) Line(); val n = x.str("genre"); Column(Modifier.fillMaxWidth().clickable { open = if (open == n) null else n }.padding(16.dp, 12.dp)) { Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Text(n, style = T.rowBold); Text(minutes(x.long("totalSeconds")), style = T.small, color = pal.text2) }; Bar(x.long("totalSeconds").toFloat() / max, Modifier.padding(top = 6.dp), height = 7.dp); if (open == n) x.a("authors").forEach { a -> Text(a.s("author") ?: "Unknown author", Modifier.padding(top = 12.dp), style = T.button); a.a("books").forEach { b -> Row(Modifier.fillMaxWidth().clickable { nav.open(bookScreen(b.int("bookId"), null)) }.padding(vertical = 7.dp), Arrangement.SpaceBetween) { Text(b.str("title"), Modifier.weight(1f), color = pal.text2, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(minutes(b.long("totalSeconds")), style = T.small, color = pal.text2) } } } } } } } } }

fun paceScreen(libs: Set<Int>): Screen = Screen("pace") { e -> var media by e.hold("m") { mutableStateOf<String?>(null) }; DetailPage("Pace", "How much of a book you get through, by how long you sit with it.", "pace", libs, e, "media" to media) { d -> Column { Segmented(listOf(Seg(null, "All"), Seg("reading", "Reading"), Seg("listening", "Listening")), media) { media = it }; Gap(14.dp); val b = d.a("bands"); if (d.int("sampleCount") == 0) Empty(Lu.Footprints, "Not enough yet", "Longer sittings with progress are counted.") else { val max = (b.maxOfOrNull { it.dbl("medianProgressDelta") } ?: 0.0).coerceAtLeast(.1); Bars(b.map { x -> Triple(when (x.str("band")) { "under_15" -> "Under 15 minutes"; "15_to_30" -> "15 to 30 minutes"; "30_to_60" -> "30 minutes to an hour"; "60_to_120" -> "1 to 2 hours"; else -> "2 to 4 hours" }, (x.dbl("medianProgressDelta") / max).toFloat(), x.d("medianProgressDelta")?.let { "${percent(it)} of a book" } ?: "None yet") }); Footnote("From ${count(d.int("sampleCount"), "sitting")} in the past year.") } } } }
