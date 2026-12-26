package app.perigee.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyListScope
import app.perigee.ui.kit.items
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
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

private fun rarity(r: String) = r.replaceFirstChar(Char::uppercase)
private fun rarityColour(r: String) = when (r) { "legendary" -> Color(0xFFF2B33D); "epic" -> Color(0xFFB48EDD); "rare" -> Color(0xFF5EA9E8); else -> Color(0xFF9DB08F) }
@Composable private fun metal(r: String) = pal.fit(rarityColour(r))
/** The same metal, dark enough to read on a light page. */
@Composable private fun metalInk(r: String) = metal(r).let { if (pal.dark) it else lerpColor(it, Color.Black, .5f) }
private fun J.secret() = b("hidden") && !b("earned")
private fun J.part(): Float = if (b("earned")) 1f else threshold()?.let { (int("currentProgress").toFloat() / it).coerceIn(0f, 1f) } ?: 0f
private fun J.threshold(): Int? = i("threshold")?.takeIf { it > 0 }
private fun J.how(): String = threshold()?.let { "${grouped(minOf(int("currentProgress"), it).toLong())} of ${grouped(it.toLong())}" } ?: "Not yet"

/** The achievement's drawing, on the accent once it is earned. */
@Composable
fun Medal(a: J, size: Dp) {
    val earned = a.b("earned")
    Box(Modifier.size(size).background(if (earned) pal.accent else pal.quiet, Pill), Alignment.Center) { Ic(if (a.secret()) Lu.Lock else Lu.named(a.str("iconName")) ?: Lu.Award, null, if (earned) pal.onAccent else pal.text2, size * .46f) }
}

/** What has been earned, and the three that are closest. Only the rows on the screen are drawn. */
fun LazyListScope.achievements(m: ActivityModel, onOpen: (J) -> Unit) {
    val d = m.awards.data ?: return item { if (m.awards.error != null) Failed(m.awards.error!!.say()) { m.awards.refresh() } else Loading() }
    val all = d.a("categories").flatMap { it.a("achievements") }; val earned = all.filter { it.b("earned") }.sortedByDescending { it.str("awardedAt") }
    val next = all.filter { !it.b("earned") && !it.b("hidden") && it.threshold() != null && it.part() > 0 }.sortedByDescending { it.part() }.take(3)
    val have = d.int("totalEarned"); val of = d.int("totalAvailable")
    item {
        Row(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 8.dp), verticalAlignment = Alignment.Bottom) { Text("$have", style = T.figure); Text(" of $of earned", Modifier.padding(bottom = 3.dp), color = pal.text2) }
        Bar(if (of > 0) have.toFloat() / of else 0f, height = 6.dp)
    }
    if (next.isNotEmpty()) { item { SectionTitle("Next") }; items(next) { AwardRow(it) { onOpen(it) } } }
    if (earned.isNotEmpty()) { item { SectionTitle("Earned") }; items(earned) { AwardRow(it) { onOpen(it) } } }
    item { val nav = LocalNav.current; OutlineBtn("All achievements", Modifier.fillMaxWidth().padding(top = 18.dp)) { nav.open(allAchievementsScreen()) } }
}

/** One of them, with what helps to earn it. */
@Composable
fun AwardSheet(m: ActivityModel, a: J, onClose: () -> Unit) { val d = m.awards.data ?: return; AwardSheet(a, d.a("hints").firstOrNull { it.str("key") == a.str("key") }, d.a("categories").flatMap { it.a("achievements") }, onClose) }

@Composable
private fun AwardRow(a: J, title: String = if (a.secret()) "Hidden achievement" else a.str("name"), onClick: () -> Unit) = Rows {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(16.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Medal(a, 42.dp)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(title, style = T.rowBold); Text(if (a.secret()) "Shown once you have it" else a.str("description"), style = T.small, color = pal.text2)
            if (!a.b("earned") && !a.secret() && a.threshold() != null) Bar(a.part(), Modifier.padding(top = 6.dp))
        }
        Text(if (a.b("earned")) localDay(a.s("awardedAt"))?.monthDay().orEmpty() else if (a.secret() || a.threshold() == null) "" else a.how(), style = T.small, color = pal.text2)
    }
    Line(70.dp)
}

@Composable
private fun AwardSheet(a: J, hint: J?, all: List<J>, onClose: () -> Unit) {
    val nav = LocalNav.current
    Sheet(onClose, null, right = null) { close ->
        Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Medal(a, 96.dp); Text(if (a.secret()) "Hidden achievement" else a.str("name"), Modifier.padding(top = 16.dp), style = T.page, textAlign = TextAlign.Center); Text("${rarity(a.str("rarity"))} · ${a.str("category").replaceFirstChar(Char::uppercase)}", style = T.small, color = metalInk(a.str("rarity")))
            Text(if (a.secret()) "Shown once you have it." else a.str("description"), Modifier.padding(vertical = 12.dp), textAlign = TextAlign.Center)
            if (a.b("earned")) Text("Earned ${localDay(a.s("awardedAt"))?.weekdayFull().orEmpty()}", color = pal.good) else if (!a.secret()) { a.threshold()?.let { Bar(a.part(), Modifier.padding(horizontal = 40.dp), height = 7.dp) }; Text(a.how(), Modifier.padding(top = 8.dp), color = pal.text2) }
            if (hint != null && !a.b("earned")) Card(Modifier.padding(top = 14.dp), PaddingValues(14.dp)) { Text(say(hint), color = pal.text2); hint.sl("bookTitles").zip(hint.il("bookIds")).take(3).forEach { (t, id) -> TextBtn(t, trailing = Lu.ChevronRight) { close(); nav.open(bookScreen(id, null)) } } }
            a.i("contextBookId")?.let { id -> TextBtn(a.s("contextBookTitle") ?: "The book", trailing = Lu.ChevronRight) { close(); nav.open(bookScreen(id, null)) } }
        }
        val ladder = a.s("groupKey")?.let { g -> all.filter { it.s("groupKey") == g }.sortedBy { it.int("tier") } }.orEmpty(); if (ladder.size > 1) { SectionTitle("Levels"); Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { ladder.forEach { x -> Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) { Medal(x, 54.dp); Text(x.threshold()?.let { short(it.toLong()) }.orEmpty(), Modifier.padding(top = 5.dp), style = T.tiny, color = pal.text2) } } } }
    }
}

/** What helps with one that is not earned yet. */
private fun say(h: J): String { val v = h.obj("values"); val n = h.int("count"); return when (h.str("kind")) {
    "reading_pace" -> "You read ${count(v.int("hours"), "hour")} in the last ${v.int("days")} days. ${count(v.int("remaining"), "hour")} more, about ${count(v.int("etaDays"), "day")} at this pace."; "period_unread" -> "Books from the ${if (v.int("years") == 100) "${v.int("period")}s, the whole century," else "${v.int("period")}s"} would count. ${count(n, "book")} in your library fit."
    "stalled_book" -> "${v.s("title") ?: "A book"} is ${v.d("percent")?.let { percent(it) } ?: "partly"} read and not finished."; "nearly_finished" -> "${count(n, "book")} ${if (n == 1) "is" else "are"} past ${v.int("minPercent")}% already."; "unrated_finished" -> "${count(n, "finished book")} ${if (n == 1) "has" else "have"} no rating yet."
    "short_books" -> "${count(n, "book")} in your library ${if (n == 1) "has" else "have"} at most ${v.int("maxPages")} pages."; "long_books" -> "${count(n, "book")} in your library ${if (n == 1) "has" else "have"} ${v.int("minPages")} pages or more."; "old_books" -> "${count(n, "book")} in your library ${if (n == 1) "is" else "are"} from before ${v.int("year")}."
    "author_unread" -> "${count(n, "more book")} by ${v.str("author")} ${if (n == 1) "is" else "are"} unread. You've finished ${v.int("finished")}."; "language_unread" -> "${count(n, "book")} in ${languageName(v.s("language")) ?: "another language"} would count."; "months_left" -> "You've read in ${count(v.int("monthsRead"), "month")} of ${v.int("year")}."
    else -> when (v.str("reason")) { "no_long_book" -> "No book in your library has ${v.int("pages")} pages."; "nothing_before_year" -> "No book in your library is from before ${v.int("year")}."; "too_few_periods" -> "Your library doesn't span enough years for this one yet."; "missed_month" -> "A month was missed this year. It starts over in January."; else -> "Your library has nothing for this one yet." }
} }

fun allAchievementsScreen(): Screen = Screen("all-achievements") { e ->
    val nav = LocalNav.current; val data = e.hold { Loader(e.scope) { Api.obj("/achievements") } }; var tab by e.hold("tab") { mutableStateOf("reading") }; var show by e.hold("show") { mutableStateOf("all") }; var rare by e.hold("rare") { mutableStateOf<String?>(null) }; var open by remember { mutableStateOf<J?>(null) }
    Page("All achievements", { nav.back() }, actions = { MenuBtn(Lu.ListFilter, "Filter", listOf(Block(listOf("all" to "Everything", "earned" to "Earned", "open" to "Not yet earned").map { (id, n) -> Item(n, checked = show == id) { show = id } }), Block((listOf(null to "Any rarity") + listOf("common", "rare", "epic", "legendary").map { it to rarity(it) }).map { (id, n) -> Item(n, checked = rare == id, color = id?.let(::rarityColour)) { rare = id } }, "Rarity")), tint = if (show != "all" || rare != null) pal.accent else pal.text) }) {
        val groups = data.data?.a("categories").orEmpty()
        val group = groups.firstOrNull { it.str("key") == tab } ?: groups.firstOrNull()
        if (group == null) { item { if (data.error != null) Failed(data.error!!.say()) { data.refresh() } else Loading() }; return@Page }
        val l = group.a("achievements").filter { (show == "all" || it.b("earned") == (show == "earned")) && (rare == null || it.str("rarity") == rare) }.sortedBy { it.int("sortOrder") }
        // Those with levels take one row, for the level that comes next.
        val rows = l.filter { it.s("groupKey") != null }.groupBy { it.s("groupKey") }.values.map { g -> val s = g.sortedBy { it.int("tier") }; (s.firstOrNull { !it.b("earned") } ?: s.last()) to ladderName(s.first()) } + l.filter { it.s("groupKey") == null }.map { it to null }
        item { app.perigee.reader.TextTabs(groups.map { Triple(it.str("key"), "${it.str("label")} ${it.int("earnedCount")}/${it.int("totalCount")}", null) }, group.str("key")) { tab = it }; if (rows.isEmpty()) Empty(Lu.Trophy, "No achievements here") else Gap(8.dp) }
        items(rows) { (a, name) -> if (name != null && !a.secret()) AwardRow(a, "$name: ${a.str("name")}") { open = a } else AwardRow(a) { open = a } }
    }
    open?.let { a -> AwardSheet(a, null, data.data?.a("categories").orEmpty().flatMap { it.a("achievements") }) { open = null } }
}
private fun ladderName(a: J) = when (a.s("groupKey")) { "books_finished" -> "Books finished"; "pages_read" -> "Pages read"; "hours_read" -> "Hours read"; "long_book" -> "Longest book"; else -> a.str("groupKey").replace('_', ' ').replaceFirstChar(Char::uppercase) }

/**
 * Tells about new achievements in one line at the bottom, however many there are. The server hands each one to a single device.
 * @param wait true while a book is open or somebody is typing, so that nobody is interrupted in the middle of a page or a word
 */
@Composable
fun NewAchievements(wait: Boolean) {
    val nav = LocalNav.current; val waiting by androidx.compose.runtime.rememberUpdatedState(wait); val one = remember { kotlinx.coroutines.sync.Mutex() }; Session.access.nowState()
    suspend fun collect() {
        if (waiting || !Session.full || Api.offline.value || !one.tryLock()) return
        val names = ArrayList<String>()
        try {
            while (names.size < 200) {
                val c = (Api.post("/achievements/celebrations/claim") as? J)?.takeIf { it.has("achievement") } ?: break
                Api.post("/achievements/celebrations/${c.str("claimId")}/acknowledge"); names += c.obj("achievement").str("name")
            }
            if (names.size > 3) quiet()
        } catch (e: CancellationException) { throw e } catch (_: Exception) { } finally { one.unlock() }
        if (names.isNotEmpty()) Toasts.show(names.singleOrNull()?.let { "New achievement: $it" } ?: "${names.size} new achievements", "View") { nav.open(activityScreen("achievements")) }
    }
    LaunchedEffect(Unit) { delay(2500); collect(); Bus.events.collect { if (it is Event.Progress || it == Event.Resume) { delay(3000); collect() } } }
    LaunchedEffect(wait) { if (!wait) { delay(1200); collect() } }
}

/** Many at once are a history that was there before, not news. The bell does not have to count them again. */
private suspend fun quiet() {
    val new = Api.obj("/notifications", "limit" to 100).a("items").filter { !it.b("read") }; val old = new.filter { it.str("type").startsWith("achievement") }
    if (old.isEmpty()) return
    if (old.size == new.size) Api.patch("/notifications/read-all") else old.forEach { Api.patch("/notifications/${it.str("id")}/read") }
    Bus.send(Event.Notifications)
}
