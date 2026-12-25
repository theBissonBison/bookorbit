package app.perigee.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.perigee.core.*
import app.perigee.net.Api
import app.perigee.net.Session
import app.perigee.ui.*
import app.perigee.ui.kit.*
import app.perigee.ui.theme.T
import app.perigee.ui.theme.fit
import app.perigee.ui.theme.pal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private fun rarity(r: String) = r.replaceFirstChar(Char::uppercase)
private fun rarityColour(r: String) = when (r) { "legendary" -> Color(0xFFF2B33D); "epic" -> Color(0xFFB48EDD); "rare" -> Color(0xFF5EA9E8); else -> Color(0xFF9DB08F) }
@Composable private fun metal(r: String) = pal.fit(rarityColour(r))
/** The same metal, dark enough to read on a light page. */
@Composable private fun metalInk(r: String) = metal(r).let { if (pal.dark) it else lerpColor(it, Color.Black, .5f) }
private fun J.secret() = b("hidden") && !b("earned")
private fun J.part(): Float = if (b("earned")) 1f else threshold()?.let { (int("currentProgress").toFloat() / it).coerceIn(0f, 1f) } ?: 0f
private fun J.threshold(): Int? = i("threshold")?.takeIf { it > 0 }
private fun J.how(): String = threshold()?.let { "${grouped(minOf(int("currentProgress"), it).toLong())} of ${grouped(it.toLong())}" } ?: "Not yet"

/** A medal: metal by rarity, a ring that fills with progress, and the drawing in the middle. */
@Composable
fun Medal(a: J, size: Dp) {
    val earned = a.b("earned"); val c = metal(a.str("rarity")); val dim = pal.quietOn; val part = a.part()
    Box(Modifier.size(size), Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) { val w = this.size.minDimension; drawCircle(dim.copy(alpha = .6f), w / 2 - 2, style = Stroke(w * .045f)); if (part > 0) drawArc(c, -90f, 360 * part, false, Offset(2f, 2f), androidx.compose.ui.geometry.Size(w - 4, w - 4), style = Stroke(w * .045f, cap = androidx.compose.ui.graphics.StrokeCap.Round)); drawCircle(if (earned) Brush.linearGradient(listOf(lerpColor(c, Color.White, .35f), c, lerpColor(c, Color.Black, .35f))) else Brush.linearGradient(listOf(dim.copy(alpha = .55f), dim.copy(alpha = .3f))), w * .4f); if (earned) drawCircle(Color.White.copy(alpha = .3f), w * .35f, style = Stroke(w * .012f)) }
        Ic(if (a.secret()) Lu.Lock else Lu.named(a.str("iconName")) ?: Lu.Award, null, if (earned) Color(0xFF241B08) else pal.text2, size * .4f)
    }
}

@Composable
fun Achievements(m: ActivityModel) {
    val nav = LocalNav.current; val d = m.awards.data; var open by remember { mutableStateOf<J?>(null) }
    if (d == null) { if (m.awards.error != null) Failed(m.awards.error!!.say()) { m.awards.refresh() } else Loading(); return }
    val groups = d.a("categories"); val all = groups.flatMap { it.a("achievements") }; val earned = all.filter { it.b("earned") }.sortedByDescending { it.str("awardedAt") }; val today = LocalDate.now()
    val coming = all.filter { !it.b("earned") && !it.b("hidden") && it.threshold() != null && it.part() > 0 }.sortedByDescending { it.part() }
    Column(Modifier.fillMaxWidth()) {
        Rings(groups, d.int("totalEarned"), d.int("totalAvailable")) { open = it }
        val week = earned.count { a -> localDay(a.s("awardedAt"))?.isAfter(today.minusDays(7)) == true }; val year = earned.count { localDay(it.s("awardedAt"))?.year == today.year }
        fun n(x: Int) = listOf("None", "One", "Two", "Three", "Four", "Five", "Six", "Seven", "Eight", "Nine", "Ten").getOrNull(x) ?: "$x"
        Text("${n(week)} this week, ${n(year).lowercase()} this year.", Modifier.fillMaxWidth().padding(14.dp), textAlign = TextAlign.Center, color = pal.text2)
        if (coming.isNotEmpty()) { SectionTitle("Coming up") { CountLink("${coming.size} counting") { nav.open(allAchievementsScreen()) } }; coming.take(4).forEach { a -> Rail(a, null, listOfNotNull(left(a), a.how()).joinToString(" · ")) { open = a } } }
        Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) { Text("NOW · ${today.weekday().uppercase()}, ${monthName(today.monthValue).uppercase()} ${today.dayOfMonth}", style = T.group, color = pal.accent); FadeLine() }
        if (earned.isEmpty()) Empty(Lu.Trophy, "Nothing earned yet", "Medals land here as you read, listen and look after your library.")
        earned.forEach { a -> Rail(a, localDay(a.s("awardedAt")), a.str("description")) { open = a } }
        OutlineBtn("All achievements", Modifier.fillMaxWidth().padding(top = 14.dp), Lu.LayoutGrid) { nav.open(allAchievementsScreen()) }
    }
    open?.let { AwardSheet(it, d.a("hints").firstOrNull { h -> h.str("key") == it.str("key") }, all) { open = null } }
}

private fun left(a: J): String? = a.threshold()?.let { t -> val n = t - a.int("currentProgress"); if (n <= 0) null else when (a.s("groupKey")) { "books_finished" -> "${count(n, "book")} to go"; "pages_read" -> "${count(n, "page")} to go"; "hours_read", "hours_listened" -> "${count(n, "hour")} to go"; else -> "$n to go" } }

@Composable
private fun Rail(a: J, day: LocalDate?, text: String, onClick: () -> Unit) = Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
    if (day != null) Column(Modifier.width(46.dp), horizontalAlignment = Alignment.CenterHorizontally) { Text("${day.dayOfMonth}", style = T.rowBold); Text(if (day.year == LocalDate.now().year && day.isAfter(LocalDate.now().minusDays(7))) day.weekday(java.time.format.TextStyle.SHORT).uppercase() else monthName(day.monthValue, java.time.format.TextStyle.SHORT_STANDALONE).uppercase(), style = T.tiny, color = pal.text2) }
    Box(Modifier.padding(horizontal = 8.dp)) { Medal(a, 54.dp) }
    Column(Modifier.weight(1f).padding(start = 8.dp)) { Row(verticalAlignment = Alignment.CenterVertically) { Text(a.str("name"), style = T.rowBold); if (a.str("rarity") != "common") Text("  ${rarity(a.str("rarity"))}", style = T.small, color = metalInk(a.str("rarity"))) }; Text(text, style = T.small, color = pal.text2) }
}

/** Five rings, one for each kind. Every achievement is a small circle on its ring, and earned ones glow. */
@Composable
private fun Rings(groups: List<J>, have: Int, of: Int, onOpen: (J) -> Unit) = Box(Modifier.fillMaxWidth().aspectRatio(1f).padding(vertical = 12.dp), Alignment.Center) {
    val line = pal.line; val dim = pal.quietOn; val warm = pal.text2; val look = pal
    fun spots(w: Float) = groups.flatMapIndexed { g, c -> val r = w * (.49f - g * .068f); val l = c.a("achievements"); l.mapIndexed { i, a -> val t = -PI / 2 + .34 + (2 * PI - .68) * i / (l.size - 1).coerceAtLeast(1); Triple(a, Offset(w / 2 + (cos(t) * r).toFloat(), w / 2 + (sin(t) * r).toFloat()), when (a.str("rarity")) { "legendary" -> 1.5f; "epic" -> 1.28f; "rare" -> 1.1f; else -> .92f }) } }
    Canvas(Modifier.fillMaxSize().semantics { contentDescription = "$have of $of achievements" }.pointerInput(groups) { detectTapGestures { p -> spots(size.width.toFloat()).minByOrNull { hypot(it.second.x - p.x, it.second.y - p.y) }?.takeIf { hypot(it.second.x - p.x, it.second.y - p.y) < 26.dp.toPx() }?.let { onOpen(it.first) } } }) {
        groups.indices.forEach { g -> drawCircle(line, size.width * (.49f - g * .068f), style = Stroke(1.dp.toPx())) }
        spots(size.width).forEach { (a, o, s) -> val r = 4.6.dp.toPx() * s; val c = look.fit(rarityColour(a.str("rarity"))); if (a.b("earned")) { drawCircle(c.copy(alpha = .28f), r * 2.1f, o); drawCircle(c, r, o) } else { drawCircle(lerpColor(dim, warm, a.part() * .7f), r, o); if (a.part() > 0) drawArc(c, -90f, a.part() * 360, false, o - Offset(r, r), androidx.compose.ui.geometry.Size(r * 2, r * 2), style = Stroke(1.6.dp.toPx())) } }
    }
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) { groups.forEachIndexed { g, c -> Text("${c.str("label").uppercase()} ${c.int("earnedCount")}/${c.int("totalCount")}", Modifier.align(Alignment.TopCenter).offset(y = maxWidth * (.01f + g * .068f) - 7.dp).background(pal.middle, Pill).padding(horizontal = 6.dp), style = T.tiny.copy(fontSize = 9.sp, letterSpacing = 1.sp, lineHeight = 13.sp), color = pal.text2) } }
    Column(horizontalAlignment = Alignment.CenterHorizontally) { Text("$have", style = T.bookTitle.copy(fontSize = 42.sp, lineHeight = 46.sp)); Text("OF $of", style = T.group, color = pal.text2) }
}

@Composable
private fun AwardSheet(a: J, hint: J?, all: List<J>, onClose: () -> Unit) {
    val nav = LocalNav.current
    Sheet(onClose, null, right = null) { close ->
        Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Medal(a, 132.dp); Text(if (a.secret()) "Secret" else a.str("name"), Modifier.padding(top = 16.dp), style = T.bookTitle, textAlign = TextAlign.Center); Text("${rarity(a.str("rarity"))} · ${a.str("category").replaceFirstChar(Char::uppercase)}", style = T.small, color = metalInk(a.str("rarity")))
            Text(if (a.secret()) "Keep reading." else a.str("description"), Modifier.padding(vertical = 12.dp), textAlign = TextAlign.Center)
            if (a.b("earned")) Text("Earned ${localDay(a.s("awardedAt"))?.weekdayFull().orEmpty()}", color = pal.good) else if (!a.secret()) { a.threshold()?.let { Bar(a.part(), Modifier.padding(horizontal = 40.dp), height = 7.dp) }; Text(a.how(), Modifier.padding(top = 8.dp), color = pal.text2) }
            if (hint != null && !a.b("earned")) Card(Modifier.padding(top = 14.dp), PaddingValues(14.dp)) { Text(say(hint), color = pal.text2); hint.sl("bookTitles").zip(hint.il("bookIds")).take(3).forEach { (t, id) -> TextBtn(t, trailing = Lu.ChevronRight) { close(); nav.open(bookScreen(id, null)) } } }
            a.i("contextBookId")?.let { id -> TextBtn(a.s("contextBookTitle") ?: "The book", trailing = Lu.ChevronRight) { close(); nav.open(bookScreen(id, null)) } }
        }
        val ladder = a.s("groupKey")?.let { g -> all.filter { it.s("groupKey") == g }.sortedBy { it.int("tier") } }.orEmpty(); if (ladder.size > 1) { GroupLabel("The ladder"); Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { ladder.forEach { x -> Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) { Medal(x, 54.dp); Text(x.threshold()?.let { short(it.toLong()) }.orEmpty(), Modifier.padding(top = 5.dp), style = T.tiny, color = pal.text2) } } } }
    }
}

/** What helps with one that is not earned yet. */
private fun say(h: J): String { val v = h.obj("values"); val n = h.int("count"); return when (h.str("kind")) {
    "reading_pace" -> "You read ${count(v.int("hours"), "hour")} in the last ${v.int("days")} days. ${count(v.int("remaining"), "hour")} more, about ${count(v.int("etaDays"), "day")} at this pace."; "period_unread" -> "Books from the ${if (v.int("years") == 100) "${v.int("period")}s, the whole century," else "${v.int("period")}s"} would count. ${count(n, "book")} in your library fit."
    "stalled_book" -> "${v.s("title") ?: "A book"} is ${v.d("percent")?.let { percent(it) } ?: "partly"} read and waits for you."; "nearly_finished" -> "${count(n, "book")} ${if (n == 1) "is" else "are"} past ${v.int("minPercent")}% already."; "unrated_finished" -> "${count(n, "finished book")} ${if (n == 1) "has" else "have"} no rating yet."
    "short_books" -> "${count(n, "book")} in your library ${if (n == 1) "has" else "have"} at most ${v.int("maxPages")} pages."; "long_books" -> "${count(n, "book")} in your library ${if (n == 1) "has" else "have"} ${v.int("minPages")} pages or more."; "old_books" -> "${count(n, "book")} in your library ${if (n == 1) "is" else "are"} from before ${v.int("year")}."
    "author_unread" -> "${count(n, "more book")} by ${v.str("author")} ${if (n == 1) "is" else "are"} unread. You've finished ${v.int("finished")}."; "language_unread" -> "${count(n, "book")} in ${languageName(v.s("language")) ?: "another language"} would count."; "months_left" -> "You've read in ${count(v.int("monthsRead"), "month")} of ${v.int("year")}."
    else -> when (v.str("reason")) { "no_long_book" -> "No book in your library has ${v.int("pages")} pages."; "nothing_before_year" -> "No book in your library is from before ${v.int("year")}."; "too_few_periods" -> "Your library doesn't span enough years for this one yet."; "missed_month" -> "A month was missed this year. It starts over in January."; else -> "Your library has nothing for this one yet." }
} }

fun allAchievementsScreen(): Screen = Screen("all-achievements") { e ->
    val nav = LocalNav.current; val data = e.hold { Loader(e.scope) { Api.obj("/achievements") } }; var tab by e.hold("tab") { mutableStateOf("reading") }; var show by e.hold("show") { mutableStateOf("all") }; var rare by e.hold("rare") { mutableStateOf<String?>(null) }; var open by remember { mutableStateOf<J?>(null) }
    Page("All achievements", { nav.back() }, actions = { MenuBtn(Lu.ListFilter, "Filter", listOf(Block(listOf("all" to "Everything", "earned" to "Earned", "open" to "Not yet earned").map { (id, n) -> Item(n, checked = show == id) { show = id } }), Block((listOf(null to "Any rarity") + listOf("common", "rare", "epic", "legendary").map { it to rarity(it) }).map { (id, n) -> Item(n, checked = rare == id, color = id?.let(::rarityColour)) { rare = id } }, "Rarity")), tint = if (show != "all" || rare != null) pal.accent else pal.text) }) {
        val groups = data.data?.a("categories").orEmpty()
        item { if (groups.isEmpty()) { if (data.error != null) Failed(data.error!!.say()) { data.refresh() } else Loading(); return@item }
            app.perigee.reader.TextTabs(groups.map { Triple(it.str("key"), "${it.str("label")} ${it.int("earnedCount")}/${it.int("totalCount")}", null) }, tab) { tab = it }
            val l = groups.first { it.str("key") == tab }.a("achievements").filter { (show == "all" || it.b("earned") == (show == "earned")) && (rare == null || it.str("rarity") == rare) }.sortedBy { it.int("sortOrder") }
            if (l.isEmpty()) Empty(Lu.Trophy, "None here", "Nothing fits this filter.")
            l.filter { it.s("groupKey") != null }.groupBy { it.s("groupKey") }.forEach { (_, g) -> val s = g.sortedBy { it.int("tier") }; val next = s.firstOrNull { !it.b("earned") } ?: s.last(); Card(Modifier.padding(top = 12.dp), PaddingValues(15.dp)) { Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Text(ladderName(s.first()), style = T.rowBold); Text(next.how(), style = T.small, color = pal.text2) }; Row(Modifier.fillMaxWidth().padding(vertical = 12.dp)) { s.forEach { a -> Column(Modifier.weight(1f).clickable { open = a }, horizontalAlignment = Alignment.CenterHorizontally) { Medal(a, 58.dp); Text(if (a.secret()) "Secret" else a.str("name"), Modifier.padding(top = 5.dp), style = T.tiny, color = if (a.b("earned")) pal.text else pal.text2, textAlign = TextAlign.Center, maxLines = 2) } } }; Bar(next.part(), height = 5.dp) } }
            val one = l.filter { it.s("groupKey") == null }; if (one.isNotEmpty()) { SectionTitle("One of a kind") { CountText("${one.count { it.b("earned") }} of ${one.size}") }; one.chunked(4).forEach { row -> Row(Modifier.fillMaxWidth().padding(bottom = 14.dp)) { row.forEach { a -> Column(Modifier.weight(1f).clickable { open = a }.padding(horizontal = 3.dp), horizontalAlignment = Alignment.CenterHorizontally) { Medal(a, 62.dp); Text(if (a.secret()) "Secret" else a.str("name"), Modifier.padding(top = 5.dp), style = T.tiny.copy(fontWeight = FontWeight.SemiBold), textAlign = TextAlign.Center, maxLines = 2); Text(if (a.secret()) "Keep reading" else if (a.b("earned")) localDay(a.s("awardedAt"))?.monthDay().orEmpty() else a.how(), style = T.tiny, color = pal.text2, textAlign = TextAlign.Center) } }; repeat(4 - row.size) { Spacer(Modifier.weight(1f)) } } } }
        }
    }
    open?.let { a -> AwardSheet(a, null, data.data?.a("categories").orEmpty().flatMap { it.a("achievements") }) { open = null } }
}
private fun ladderName(a: J) = when (a.s("groupKey")) { "books_finished" -> "Books finished"; "pages_read" -> "Pages read"; "hours_read" -> "Hours read"; "long_book" -> "Longest book"; else -> a.str("groupKey").replace('_', ' ').replaceFirstChar(Char::uppercase) }

/**
 * A full-screen moment for something newly earned. The server hands each one to a single device.
 * @param wait true while a book is open or somebody is typing, so that nobody is interrupted in the middle of a page or a word
 */
@Composable
fun Celebration(wait: Boolean) {
    val waiting by androidx.compose.runtime.rememberUpdatedState(wait)
    var claim by remember { mutableStateOf<J?>(null) }; Session.access.nowState()
    suspend fun next() { if (claim != null || waiting || !Session.full || Api.offline.value) return; claim = try { (Api.post("/achievements/celebrations/claim") as? J)?.takeIf { it.has("achievement") } } catch (e: CancellationException) { throw e } catch (_: Exception) { null } }
    LaunchedEffect(Unit) { delay(2500); next(); Bus.events.collect { if (it is Event.Progress || it == Event.Resume) { delay(3000); next() } } }
    LaunchedEffect(wait) { if (!wait) { delay(1200); next() } }
    val c = claim?.takeIf { !wait } ?: return; val a = c.obj("achievement"); val size = remember(c) { Animatable(.2f) }; LaunchedEffect(c) { size.animateTo(1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessLow)) }
    fun done() { claim = null; AppScope.launch { runCatching { Api.post("/achievements/celebrations/${c.str("claimId")}/acknowledge") }; next() } }
    Back { done() }; val glow = metal(a.str("rarity"))
    Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(lerpColor(pal.middle, glow, .35f), pal.middle))).clickable(enabled = false) { }, Alignment.Center) { Column(Modifier.padding(34.dp), horizontalAlignment = Alignment.CenterHorizontally) { Text("NEW ACHIEVEMENT", style = T.group, color = pal.accent); Box(Modifier.padding(vertical = 34.dp).scale(size.value)) { Medal(a.with("earned" to true), 190.dp) }; Text(a.str("name"), style = T.bookTitle.copy(fontSize = 32.sp, lineHeight = 40.sp), textAlign = TextAlign.Center); Text(rarity(a.str("rarity")), Modifier.padding(6.dp), color = metalInk(a.str("rarity"))); Text(a.str("description"), textAlign = TextAlign.Center, color = pal.text2); Gap(34.dp); PrimaryBtn("Wonderful", Modifier.fillMaxWidth()) { done() } } }
}
