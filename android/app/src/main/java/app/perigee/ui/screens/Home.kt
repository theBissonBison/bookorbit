package app.perigee.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import app.perigee.ui.kit.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import app.perigee.audio.Player
import app.perigee.core.Event
import app.perigee.core.J
import app.perigee.core.Prefs
import app.perigee.core.a
import app.perigee.core.i
import app.perigee.core.int
import app.perigee.core.jo
import app.perigee.core.long
import app.perigee.core.o
import app.perigee.core.percent
import app.perigee.core.s
import app.perigee.core.say
import app.perigee.core.str
import app.perigee.core.weekday
import app.perigee.data.Book
import app.perigee.data.Books
import app.perigee.data.rule
import app.perigee.net.Api
import app.perigee.ui.Entry
import app.perigee.ui.Loader
import app.perigee.ui.LocalNav
import app.perigee.ui.Lu
import app.perigee.ui.Screen
import app.perigee.ui.ShelfBook
import app.perigee.ui.bookMenu
import app.perigee.ui.Tab
import app.perigee.ui.kit.*
import app.perigee.ui.read
import app.perigee.ui.readLabel
import app.perigee.ui.theme.T
import app.perigee.ui.theme.pal
import app.perigee.work.Start
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonPrimitive
import java.time.LocalDate
import java.time.format.TextStyle
import kotlin.math.abs

data class HomeSection(val id: String, val name: String, val text: String?, val icon: androidx.compose.ui.graphics.vector.ImageVector, val row: String? = null)

val HOME_SECTIONS = listOf(
    HomeSection("upnext", "Current books", null, Lu.BookOpen), HomeSection("reading", "Your reading", "Days in a row, this week and this year", Lu.Activity),
    HomeSection("continueReading", "Continue reading", null, Lu.Bookmark, "continue-reading"), HomeSection("continueListening", "Continue listening", null, Lu.Headphones, "continue-listening"),
    HomeSection("recent", "Recently added", null, Lu.Clock, "recently-added"), HomeSection("want", "Want to read", null, Lu.BookmarkPlus, "want-to-read"),
    HomeSection("series", "Up next in series", null, Lu.Layers, "up-next-in-series"), HomeSection("discover", "Not read yet", "A few at random", Lu.Shuffle, "random"),
    HomeSection("highlights", "From your highlights", null, Lu.Highlighter), HomeSection("pinned", "Pinned shelves", null, Lu.Pin),
)

/** The user's order, with sections this version added at the end. */
fun homeOrder(): List<HomeSection> = Prefs.homeOrder.value.mapNotNull { id -> HOME_SECTIONS.firstOrNull { it.id == (id as? JsonPrimitive)?.content } }.let { o -> o + HOME_SECTIONS.filter { it !in o } }
fun homeOff(): Set<String> = Prefs.homeOff.value.mapNotNull { (it as? JsonPrimitive)?.content }.toSet()

data class Pinned(val pin: J, val books: List<Book>)
data class HomeData(val rows: Map<String, List<Book>>, val totals: Map<String, Int>, val month: Int, val widgets: Map<String, J>, val pinned: List<Pinned>, val picks: List<J>) {
    fun widget(name: String): J = widgets[name] ?: app.perigee.core.EMPTY
    val current: List<Book> get() = widget("currently-reading").a("books").map { it.int("bookId") }.let { ids -> val all = (rows["continue-reading"].orEmpty() + rows["continue-listening"].orEmpty()).distinctBy { it.id }; ids.mapNotNull { id -> all.firstOrNull { it.id == id } } + all.filter { it.id !in ids } }.take(8)
    fun empty(id: String): Boolean = when (id) { "upnext" -> current.isEmpty(); "reading" -> false; "highlights" -> widget("highlight-of-the-day").s("text") == null; "pinned" -> pinned.all { it.books.isEmpty() }; else -> rows[HOME_SECTIONS.first { it.id == id }.row].isNullOrEmpty() }
}

suspend fun loadHome(): HomeData = coroutineScope {
    val types = HOME_SECTIONS.mapNotNull { it.row }
    val rows = async { Api.query("/dashboard/scrollers/batch", jo("items" to types.map { jo("id" to it, "type" to it, "limit" to 20) })).let { d -> withContext(Dispatchers.Default) { d.a("items").associate { it.str("id") to it.a("books").take(40).map(Book::of) } } } }
    val widgets = async { Api.query("/dashboard/widgets/batch", jo("widgets" to listOf("reading-goal", "reading-streak", "currently-reading", "your-week", "highlight-of-the-day"))).a("items").mapNotNull { w -> w.o("data")?.let { w.str("type") to it } }.toMap() }
    val totals = listOf("continue-reading", "continue-listening").map { t -> async { runCatching { t to (Api.obj("/dashboard/scrollers/$t", "limit" to 1).i("total") ?: 0) }.getOrDefault(t to 0) } }
    val month = async { runCatching { Books.total(listOf(rule("addedAt", "after", LocalDate.now().withDayOfMonth(1).minusDays(1).toString()))) }.getOrDefault(0) }
    val pins = Prefs.homePinned.value.filterIsInstance<J>()
    val pinned = async {
        pins.map { p -> async { Pinned(p, runCatching { Books.page(if (p.str("type") == "collection") "/collections/${p.int("id")}/books/query" else "/smart-scopes/${p.int("id")}/books/query", Books.body(0, null, size = 20)).items }.getOrDefault(emptyList())) } }.map { it.await() }
    }
    rows.await().let { r -> if (!Api.offline.value) app.perigee.data.learnWays(r["continue-reading"].orEmpty(), r["continue-listening"].orEmpty()) }
    HomeData(rows.await(), totals.associate { it.await() }, month.await(), widgets.await(), pinned.await(), widgets.await()["highlight-of-the-day"]?.a("others").orEmpty()).also { Start.last = it }
}

class HomeModel(e: Entry) {
    val loader = Loader(e.scope, { it is Event.Books || it is Event.Progress || it is Event.Shelves || it is Event.Marks || it == Event.Resume }, Start::saved, ::loadHome)
    /** A new pick of unread books, asked for with the shuffle button. */
    var shuffled by mutableStateOf<List<Book>?>(null)
    /** The pinned shelves that were asked for. */
    var pins = Prefs.homePinned.value
}

fun homeScreen(): Screen = Screen("home") { e -> Home(e.hold { HomeModel(e) }) }

@Composable
private fun Home(m: HomeModel) {
    val nav = LocalNav.current
    val list = rememberLazyListState()
    LaunchedEffect(nav.again[Tab.Home]) { if ((nav.again[Tab.Home] ?: 0) > 0) list.animateScrollToItem(0) }
    val pins = Prefs.homePinned.now()
    LaunchedEffect(pins) { if (m.pins != pins) { m.pins = pins; m.loader.refresh() } }
    val data = m.loader.data
    androidx.compose.runtime.SideEffect { if (data != null || m.loader.error != null) Start.shown.complete(Unit) }
    androidx.activity.compose.ReportDrawnWhen { data != null }
    val off = homeOff().let { Prefs.homeOff.now(); it }
    val order = homeOrder().let { Prefs.homeOrder.now(); it }.filter { it.id !in off }
    val style = Prefs.upNextStyle.now()
    val books = data?.current.orEmpty().filter { it.id != 0 }
    val pager = rememberPagerState { books.size.coerceAtLeast(1) }
    Page("Home", state = list, pad = 0.dp, onRefresh = { m.loader.refresh(pull = true) }, refreshing = m.loader.pulled, actions = { IconBtn(Lu.SlidersHorizontal, "Home screen settings") { nav.open(homeSettingsScreen()) } }) {
        if (data == null) { item { if (m.loader.error != null) Failed(m.loader.error!!.say()) { m.loader.refresh() } else Loading() }; return@Page }
        val shown = order.filter { !data.empty(it.id) && (it.id != "upnext" || books.isNotEmpty()) }
        if (shown.none { it.id != "reading" }) item { Empty(Lu.Library, "No books yet", "Add books in Uploads, or start one from the library.", action = "Open the library", onAction = { nav.select(Tab.Library) }) }
        items(shown, { it.id }) { s ->
            Box(Modifier.widthIn(max = if (s.id == "upnext") 640.dp else 1100.dp).fillMaxWidth()) {
                when (s.id) {
                    "upnext" -> UpNext(books, pager, style)
                    "reading" -> Column(Modifier.padding(top = 10.dp).clickable(onClickLabel = "Open Activity") { nav.open(activityScreen()) }.padding(horizontal = 16.dp, vertical = 8.dp)) { YourReading(data) }
                    "highlights" -> HighlightCard(data)
                    "pinned" -> Column { data.pinned.filter { it.books.isNotEmpty() }.forEach { p -> CoverRow(p.pin.str("name"), p.books, link = "Open") { nav.open(shelfScreen(p.pin.str("type"), p.pin.int("id"), p.pin.str("name"))) } } }
                    "discover" -> CoverRow(s.name, m.shuffled ?: data.rows[s.row].orEmpty(), trailing = { Shuffle(m) })
                    else -> {
                        val row = data.rows[s.row].orEmpty().let { r -> if (s.id == "continueListening") r.filter { it.id != Player.book?.id }.ifEmpty { r } else r }
                        val link = when (s.id) { "continueReading", "continueListening" -> app.perigee.core.count(maxOf(data.totals[s.row] ?: 0, row.size), "book"); "recent" -> if (data.month > 0) "${data.month} this month" else "See all"; else -> "See all" }
                        CoverRow(s.name, row, link = link, progress = s.id == "continueListening" || s.id == "continueReading") { nav.open(rowScreen(s)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Shuffle(m: HomeModel) {
    var turn by remember { mutableStateOf(0) }
    LaunchedEffect(turn) {
        if (turn > 0) runCatching { Books.page("/books/query", app.perigee.core.joSet("filter" to app.perigee.data.group(listOf(rule("readProgress", "isUnread"))), "sort" to listOf(jo("field" to "random", "dir" to "asc")), "pagination" to jo("page" to 0, "size" to 20), "randomSeed" to (1..2_000_000_000).random())).items }.onSuccess { if (it.isNotEmpty()) m.shuffled = it }
    }
    IconBtn(Lu.Shuffle, "Pick other books", size = 20.dp) { turn++ }
}

/** The books being read or heard, one at a time, and the button that goes on with the one in front. */
@Composable
private fun UpNext(books: List<Book>, pager: PagerState, style: String) {
    val nav = LocalNav.current
    val b = books[pager.currentPage.coerceIn(0, books.lastIndex)]
    var menu by remember { mutableStateOf<Int?>(null) }
    Prefs.ways.now()
    @Composable fun Button() = PrimaryBtn(readLabel(b), Modifier.fillMaxWidth(), if (b.heard) Lu.Headphones else Lu.BookOpen) { nav.read(b) }
    @Composable fun Words() = Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(b.title, style = T.rowBold.copy(fontSize = 17.sp), textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(Modifier.padding(top = 4.dp)) { Text(b.author, Modifier.weight(1f, false), color = pal.text2, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(" · ${percent(b.progress ?: 0.0)} complete", color = pal.text2, maxLines = 1) }
    }
    @Composable fun Dots() = if (books.size < 2) Gap(14.dp) else Row(Modifier.fillMaxWidth().padding(vertical = 12.dp).semantics { contentDescription = "Book ${pager.currentPage + 1} of ${books.size}" }, Arrangement.Center) { repeat(books.size) { i -> Box(Modifier.padding(horizontal = 3.dp).size(6.dp).background(if (i == pager.currentPage) pal.text else pal.text2.copy(alpha = .4f), Pill)) } }
    /** A cover that opens the book's page, and its menu when it is held. */
    @Composable fun Held(x: Book, modifier: Modifier, corner: androidx.compose.ui.unit.Dp = 10.dp) = Box(modifier.semantics { contentDescription = x.title }.press(x.title, { menu = x.id }) { nav.open(bookScreen(x.id, x)) }) { Cover(x, Modifier.fillMaxWidth(), badges = false, style = "natural", corner = corner); if (menu == x.id) Menu(true, bookMenu(nav, x)) { menu = null } }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        when (style) {
            "glass" -> {
                HorizontalPager(pager, pageSpacing = 12.dp) { i ->
                    val x = books[i]
                    Row(Modifier.fillMaxWidth().height(200.dp).press(x.title, { menu = x.id }) { nav.open(bookScreen(x.id, x)) }, verticalAlignment = Alignment.CenterVertically) {
                        Held(x, Modifier.width(118.dp))
                        Column(Modifier.weight(1f).padding(start = 18.dp)) {
                            Text(x.title, style = T.rowBold.copy(fontSize = 19.sp, lineHeight = 25.sp), maxLines = 4, overflow = TextOverflow.Ellipsis); Text(x.author, Modifier.padding(top = 5.dp), color = pal.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Bar(((x.progress ?: 0.0) / 100).toFloat(), Modifier.padding(top = 14.dp)); Text("${percent(x.progress ?: 0.0)} complete", Modifier.padding(top = 6.dp), style = T.small, color = pal.text2)
                        }
                    }
                }
                Dots(); Button()
            }
            "bookshelf" -> {
                Row(Modifier.fillMaxWidth().height(236.dp), verticalAlignment = Alignment.Bottom) {
                    Held(b, Modifier.width(150.dp))
                    Spacer(Modifier.width(12.dp))
                    LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) { items(books.filter { it.id != b.id }, { it.id }) { x -> Held(x, Modifier.width(76.dp), 6.dp) } }
                }
                Gap(14.dp); Words(); Gap(14.dp); Button()
            }
            else -> {
                val fan = style == "fan"
                Box(Modifier.bleed().fillMaxWidth().height(250.dp)) {
                    HorizontalPager(pager, Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 106.dp), beyondViewportPageCount = 2) { i ->
                        val x = books[i]
                        val o = (i - pager.currentPage) - pager.currentPageOffsetFraction
                        Box(Modifier.fillMaxSize().zIndex(-abs(o)), Alignment.Center) {
                            Held(
                                x,
                                Modifier.width(158.dp).graphicsLayer {
                                    if (fan) { rotationZ = o * 13f; translationX = -o * size.width * .72f; translationY = abs(o) * 26f; val k = 1f - abs(o).coerceAtMost(3f) * .07f; scaleX = k; scaleY = k; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(.5f, 1.2f) }
                                    else { val k = 1f - abs(o).coerceAtMost(2f) * .24f; scaleX = k; scaleY = k; translationX = -o * size.width * .1f; alpha = 1f - abs(o).coerceAtMost(1.5f) * .4f }
                                },
                                8.dp,
                            )
                        }
                    }
                }
                Dots(); Words(); Gap(14.dp); Button()
            }
        }
    }
}

@Composable
fun CoverRow(title: String, books: List<Book>, link: String? = null, progress: Boolean = false, trailing: @Composable (() -> Unit)? = null, onLink: () -> Unit = {}) {
    val under = Prefs.underCovers.now()
    Column {
        SectionTitle(title, Modifier.padding(horizontal = 16.dp)) { if (trailing != null) trailing() else if (link != null) CountLink(link, onLink) }
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.Top) {
            items(books, { it.id }) { b -> ShelfBook(b, Modifier.width(124.dp), under != "none", under == "author", extra = if (progress && under == "none") "${percent(b.progress ?: 0.0)} complete" else null) }
        }
    }
}

@Composable
private fun HighlightCard(d: HomeData) {
    val nav = LocalNav.current
    val all = listOf(d.widget("highlight-of-the-day")) + d.picks
    var i by remember { mutableStateOf(0) }
    val h = all[i.coerceIn(0, all.lastIndex)]
    Column(Modifier.padding(horizontal = 16.dp)) {
        SectionTitle("From your highlights") { if (all.size > 1) IconBtn(Lu.Shuffle, "Another highlight", size = 20.dp) { i = (i + 1) % all.size } }
        Card(Modifier.clickable { h.i("bookId")?.let { nav.open(notebookScreen(it, h.s("bookTitle"))) } }, PaddingValues(16.dp)) {
            Text(h.str("text"), Modifier.padding(bottom = 10.dp), style = T.row.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Serif, lineHeight = 26.sp), maxLines = 8, overflow = TextOverflow.Ellipsis)
            h.s("note")?.let { Text(it, Modifier.padding(bottom = 8.dp), color = pal.text2) }
            Text(listOfNotNull(h.s("bookTitle"), h.s("chapterTitle")).joinToString(" · "), style = T.small, color = pal.text2)
        }
    }
}

// Your reading

/** What a page says about the year's goal: how many, and what that means. */
fun goalWords(g: J): Pair<String, String> { val done = g.int("completedBooks"); val target = g.i("goalBooks") ?: return "$done" to if (done == 1) "book this year" else "books this year"; return "$done" to if (done >= target) (if (done == 1) "book, goal reached" else "books, goal reached") else "of $target books" }

@Composable
private fun YourReading(d: HomeData) {
    val streak = d.widget("reading-streak"); val week = d.widget("your-week"); val goal = d.widget("reading-goal")
    val days = week.a("days").map { it.str("date") to it.long("seconds") }
    val total = week.long("totalSeconds"); val row = streak.int("currentStreak")
    @Composable fun Figures() = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
        @Composable fun Figure(figure: String, label: String) = Column(Modifier.weight(1f)) { Text(figure, style = T.figure); Text(label, style = T.small, color = pal.text2, maxLines = 2) }
        Figure("$row", if (row == 1) "day in a row" else "days in a row"); Figure(minutes(total), "this week"); goalWords(goal).let { (n, t) -> Figure(n, t) }
    }
    when (Prefs.readingStyle.now()) {
        "week" -> { Figures(); Gap(14.dp); WeekBars(days, 84, true) }
        "pages" -> {
            Row(Modifier.fillMaxWidth().height(92.dp), Arrangement.SpaceBetween, Alignment.Bottom) {
                days.forEachIndexed { i, (day, s) ->
                    val sheets = (s / 300).toInt().coerceIn(if (s > 0) 1 else 0, 12)
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        repeat(sheets) { Box(Modifier.padding(vertical = 1.5.dp).size(28.dp, 4.dp).background(if (i == days.lastIndex) pal.accent else pal.text2.copy(alpha = .55f), RoundedCornerShape(1.dp))) }
                        if (sheets == 0) Box(Modifier.size(28.dp, 1.dp).background(pal.text2.copy(alpha = .4f)))
                        Text(runCatching { LocalDate.parse(day).weekday(TextStyle.NARROW) }.getOrDefault(""), Modifier.padding(top = 6.dp), style = T.tiny, color = pal.text2)
                    }
                }
            }
            Gap(12.dp); Figures()
        }
        else -> Figures()
    }
}

fun minutes(seconds: Long): String = if (seconds < 60) "0m" else app.perigee.core.spanSeconds(seconds)

@Composable
fun WeekBars(days: List<Pair<String, Long>>, height: Int, labels: Boolean) {
    val max = days.maxOfOrNull { it.second }?.coerceAtLeast(60) ?: 60
    Row(if (labels) Modifier.fillMaxWidth() else Modifier, if (labels) Arrangement.SpaceBetween else Arrangement.spacedBy(4.dp), Alignment.Bottom) {
        days.forEachIndexed { i, (day, s) ->
            val today = i == days.lastIndex
            Column(if (labels) Modifier.weight(1f) else Modifier, horizontalAlignment = Alignment.CenterHorizontally) {
                if (labels) Text(if (s >= 60) "${s / 60}" else "", style = T.tiny, color = if (today) pal.accent else pal.text2)
                Box(Modifier.size(if (labels) 26.dp else 7.dp, (height * (s.toFloat() / max)).coerceAtLeast(2f).dp).background(if (today) pal.accent else pal.text2.copy(alpha = if (s > 0) .55f else .3f), RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)))
                if (labels) Text(runCatching { LocalDate.parse(day).weekday(TextStyle.SHORT) }.getOrDefault(""), Modifier.padding(top = 5.dp), style = T.tiny, color = if (today) pal.accent else pal.text2)
            }
        }
    }
}
