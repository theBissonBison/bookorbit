package app.perigee.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.wrapContentSize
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotateRad
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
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
import app.perigee.core.b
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
import app.perigee.data.Versions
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
import app.perigee.ui.theme.onSky
import app.perigee.ui.theme.pal
import app.perigee.ui.theme.sky
import app.perigee.work.Start
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonPrimitive
import java.time.LocalDate
import java.time.format.TextStyle
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

data class HomeSection(val id: String, val name: String, val text: String?, val icon: androidx.compose.ui.graphics.vector.ImageVector, val row: String? = null)

/** The section that shows a word from the wall. It is on this phone, so the server is not asked for it. */
const val WALL = "words"
val HOME_SECTIONS = listOf(
    HomeSection("upnext", "Current books", null, Lu.BookOpen), HomeSection("reading", "Your reading", null, Lu.Activity),
    HomeSection("continueReading", "Continue reading", null, Lu.Bookmark, "continue-reading"), HomeSection("continueListening", "Continue listening", null, Lu.Headphones, "continue-listening"),
    HomeSection("recent", "Recently added", null, Lu.Clock, "recently-added"), HomeSection("want", "Want to read", null, Lu.BookmarkPlus, "want-to-read"),
    HomeSection("series", "Up next in series", null, Lu.Layers, "up-next-in-series"), HomeSection("discover", "Not read yet", null, Lu.Shuffle, "random"),
    HomeSection("highlights", "From your highlights", null, Lu.Highlighter), HomeSection(WALL, "Word wall", null, Lu.BookA), HomeSection("pinned", "Pinned shelves", null, Lu.Pin),
)

/** The user's order. A section that is new in this version comes after the one it follows for everybody else. */
fun homeOrder(): List<HomeSection> = homeOrder(Prefs.homeOrder.value.mapNotNull { (it as? JsonPrimitive)?.content })
fun homeOrder(chosen: List<String>): List<HomeSection> {
    val out = chosen.distinct().mapNotNull { id -> HOME_SECTIONS.firstOrNull { it.id == id } }.toMutableList(); if (out.isEmpty()) return HOME_SECTIONS
    HOME_SECTIONS.forEachIndexed { i, s -> if (s !in out) out.add(HOME_SECTIONS.take(i).lastOrNull { it in out }?.let { out.indexOf(it) + 1 } ?: 0, s) }
    return out
}
fun homeOff(): Set<String> = Prefs.homeOff.value.mapNotNull { (it as? JsonPrimitive)?.content }.toSet()

data class Pinned(val pin: J, val books: List<Book>)
data class HomeData(val rows: Map<String, List<Book>>, val totals: Map<String, Int>, val month: Int, val widgets: Map<String, J>, val pinned: List<Pinned>, val picks: List<J>) {
    fun widget(name: String): J = widgets[name] ?: app.perigee.core.EMPTY
    val current: List<Book> get() = widget("currently-reading").a("books").map { it.int("bookId") }.let { ids -> val all = (rows["continue-reading"].orEmpty() + rows["continue-listening"].orEmpty()).distinctBy { it.id }; ids.mapNotNull { id -> all.firstOrNull { it.id == id } } + all.filter { it.id !in ids } }.take(8)
    fun empty(id: String): Boolean = when (id) { "upnext" -> current.isEmpty(); "reading" -> false; "highlights" -> widget("highlight-of-the-day").s("text") == null; "pinned" -> pinned.all { it.books.isEmpty() }; WALL -> false; else -> rows[HOME_SECTIONS.first { it.id == id }.row].isNullOrEmpty() }
}

suspend fun loadHome(): HomeData = coroutineScope {
    // A row or widget the server could not gather this time is not empty. It stays as it was.
    val before = Start.last
    val types = HOME_SECTIONS.mapNotNull { it.row }; val fewer = java.util.concurrent.ConcurrentHashMap<String, Int>()
    val rows = async { Api.query("/dashboard/scrollers/batch", jo("items" to types.map { jo("id" to it, "type" to it, "limit" to 20) })).also { if ("items" !in it) throw Api.unreadable() }.let { d -> withContext(Dispatchers.Default) { d.a("items").associate { it.str("id") to if (it.b("failed")) before?.rows?.get(it.str("id")).orEmpty() else it.a("books").take(40).map(Book::of).let { l -> val t = Versions.tidy(l); fewer[it.str("id")] = l.size - t.size; t } } } } }
    val widgets = async { Api.query("/dashboard/widgets/batch", jo("widgets" to listOf("reading-goal", "reading-streak", "currently-reading", "your-week", "highlight-of-the-day"))).a("items").mapNotNull { w -> (w.o("data") ?: if (w.b("failed")) before?.widgets?.get(w.str("type")) else null)?.let { w.str("type") to it } }.toMap() }
    val totals = listOf("continue-reading", "continue-listening").map { t -> async { runCatching { t to (Api.obj("/dashboard/scrollers/$t", "limit" to 1).i("total") ?: 0) }.getOrDefault(t to 0) } }
    val month = async { runCatching { Books.total(listOf(rule("addedAt", "after", LocalDate.now().withDayOfMonth(1).minusDays(1).toString()))) }.getOrDefault(0) }
    val pins = Prefs.homePinned.value.filterIsInstance<J>()
    val pinned = async {
        pins.map { p -> async { Pinned(p, runCatching { Books.page(if (p.str("type") == "collection") "/collections/${p.int("id")}/books/query" else "/smart-scopes/${p.int("id")}/books/query", Books.body(0, null, size = 20)).items }.getOrDefault(emptyList())) } }.map { it.await() }
    }
    rows.await().let { r -> if (!Api.offline.value) app.perigee.data.learnWays(r["continue-reading"].orEmpty(), r["continue-listening"].orEmpty()) }
    HomeData(rows.await(), totals.associate { t -> t.await().let { (id, n) -> id to n - (fewer[id] ?: 0) } }, month.await(), widgets.await(), pinned.await(), widgets.await()["highlight-of-the-day"]?.a("others").orEmpty()).also { Start.last = it }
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
    val data = m.loader.data; val words = wallCount()
    androidx.compose.runtime.SideEffect { if (data != null || m.loader.error != null) Start.shown.complete(Unit) }
    androidx.activity.compose.ReportDrawnWhen { data != null }
    val off = homeOff().let { Prefs.homeOff.now(); it }
    val order = homeOrder().let { Prefs.homeOrder.now(); it }.filter { it.id !in off }
    val style = Prefs.upNextStyle.now()
    val books = data?.current.orEmpty().filter { it.id != 0 }
    val pager = rememberPagerState { books.size.coerceAtLeast(1) }
    val shows = "upnext" !in off && books.isNotEmpty()
    val plain = pal.accent
    // Each book's colour comes in softly once its cover is known. Between two books it follows the finger.
    val colours = if (shows) books.map { b -> androidx.compose.runtime.key(b.id) { animateColorAsState(coverColour(b, always = true) ?: plain, tween(500), label = "cover").value } } else emptyList()
    fun colour(): Color { val at = pager.currentPage; val f = pager.currentPageOffsetFraction; val a = colours.getOrNull(at) ?: plain; val b = colours.getOrNull(at + if (f > 0) 1 else -1) ?: a; return lerp(a, b, abs(f).coerceIn(0f, 1f)) }
    Page("Home", state = list, pad = 0.dp, ground = if (shows) ({ Backdrop(); Sky(::colour, { pager.currentPage + pager.currentPageOffsetFraction }, list) }) else null, onRefresh = { m.loader.refresh(pull = true) }, refreshing = m.loader.pulled, actions = { IconBtn(Lu.SlidersHorizontal, "Home screen settings") { nav.open(homeSettingsScreen()) } }) {
        if (data == null) { item { if (m.loader.error != null) Failed(m.loader.error!!.say()) { m.loader.refresh() } else Loading() }; return@Page }
        val shown = order.filter { !data.empty(it.id) && (it.id != "upnext" || books.isNotEmpty()) && (it.id != WALL || words > 0) }
        if (shown.none { it.id != "reading" && it.id != WALL }) item { Empty(Lu.Library, "No books yet", "Add books in Uploads, or start one from the library.", action = "Open the library", onAction = { nav.select(Tab.Library) }) }
        items(shown, { it.id }) { s ->
            Box(Modifier.widthIn(max = if (s.id == "upnext") 640.dp else 1100.dp).fillMaxWidth()) {
                when (s.id) {
                    "upnext" -> UpNext(books, ::colour, pager, style)
                    "reading" -> Column(Modifier.padding(top = if (shows) 20.dp else 0.dp, bottom = 6.dp).clickable(onClickLabel = "Open Activity") { nav.open(activityScreen()) }.padding(horizontal = 16.dp, vertical = 10.dp)) { YourReading(data) }
                    "highlights" -> HighlightCard(data)
                    WALL -> WordCard()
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

private class Star(val x: Float, val y: Float, val look: Float)
/** Stars all over, and a denser stripe of small ones straight through the middle. Their places are measured from the middle of the sky. */
private val STARS: List<Star> = java.util.Random(42).let { r -> List(110) { val a = r.nextFloat() * 6.283f; val d = .1f + r.nextFloat() * 1.2f; Star(cos(a) * d, sin(a) * d, r.nextFloat()) } }
private val STRIPE: List<Star> = java.util.Random(7).let { r -> List(260) { val x = r.nextFloat() * 2.6f - 1.3f; Star(x, r.nextGaussian().toFloat() * .062f + sin(x * 3.1f) * .02f, r.nextFloat()) } }

/** The night sky behind the book in front, in the colour of its cover. It turns as the books are swiped, and scrolls away with them. */
@Composable
private fun Sky(colour: () -> Color, turn: () -> Float, list: androidx.compose.foundation.lazy.LazyListState) {
    val p = pal
    Canvas(Modifier.fillMaxSize().graphicsLayer { translationY = if (list.firstVisibleItemIndex > 0) -size.height else -list.firstVisibleItemScrollOffset.toFloat() }) {
        val tint = colour().sky(p.dark); val h = 660.dp.toPx(); val w = size.width
        drawRect(Brush.verticalGradient(0f to tint, .62f to tint.copy(alpha = .93f), 1f to tint.copy(alpha = 0f), endY = h), size = Size(w, h))
        val c = Offset(w * .5f, 236.dp.toPx()); val span = 230.dp.toPx() * (w / 411.dp.toPx()).coerceAtLeast(1f); val now = turn()
        fun fade(y: Float) = (1f - (y - h * .34f) / (h * .42f)).coerceIn(0f, 1f)
        val white = if (p.dark) 1f else .9f
        // The stripe climbs from the left to the right, as the Milky Way does.
        val lean = -.42f + now * .32f
        rotateRad(lean, c) { for (i in -4..4) { val far = 1f - abs(i) / 5.5f; val r = span * .5f; val at = Offset(c.x + i * span * .3f, c.y + sin(i * 1.7f) * span * .035f); scale(1f, .34f, at) { drawCircle(Brush.radialGradient(0f to Color.White.copy(alpha = .1f * far * white), .5f to Color.White.copy(alpha = .042f * far * white), 1f to Color.Transparent, center = at, radius = r), r, at) } } }
        fun dot(x: Float, y: Float, size: Float, alpha: Float) { val f = fade(y); if (f > 0 && y > -4) drawCircle(Color.White.copy(alpha = (alpha * f * white).coerceIn(0f, 1f)), size, Offset(x, y)) }
        val cs = cos(lean); val sn = sin(lean)
        for (s in STRIPE) { val x = s.x * span; val y = s.y * span; dot(c.x + x * cs - y * sn, c.y + x * sn + y * cs, (.35f + s.look * .5f).dp.toPx(), .16f + s.look * .5f) }
        val a = now * .42f; val ca = cos(a); val sa = sin(a)
        for (s in STARS) { val x = s.x * span; val y = s.y * span; dot(c.x + x * ca - y * sa, c.y + x * sa + y * ca, (.5f + s.look * s.look * 1.1f).dp.toPx(), .3f + s.look * .65f) }
    }
}

/** The books being read or heard, one at a time, and the button that goes on with the one in front. */
@Composable
private fun UpNext(books: List<Book>, colour: () -> Color, pager: PagerState, style: String) {
    val nav = LocalNav.current
    val b = books[pager.currentPage.coerceIn(0, books.lastIndex)]
    var menu by remember { mutableStateOf<Int?>(null) }
    Prefs.ways.now()
    @Composable fun Button() { val dark = pal.dark; PrimaryBtn(readLabel(b), Modifier.fillMaxWidth(), if (b.heard) Lu.Headphones else Lu.BookOpen, fill = colour().onSky(dark), on = if (dark) Color.White else Color(0xFF14110D)) { nav.read(b) } }
    @Composable fun Words() = Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(b.title, style = T.rowBold.copy(fontSize = 17.sp), textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(Modifier.padding(top = 4.dp)) { Text(b.author, Modifier.weight(1f, false), color = pal.text2, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(" · ${percent(b.progress ?: 0.0)} complete", color = pal.text2, maxLines = 1) }
    }
    @Composable fun Dots() = if (books.size < 2) Gap(14.dp) else Row(Modifier.fillMaxWidth().padding(vertical = 12.dp).semantics { contentDescription = "Book ${pager.currentPage + 1} of ${books.size}" }, Arrangement.Center) { repeat(books.size) { i -> Box(Modifier.padding(horizontal = 3.dp).size(6.dp).background(if (i == pager.currentPage) pal.text else pal.text2.copy(alpha = .4f), Pill)) } }
    /** A cover that opens the book's page, and its menu when it is held. */
    @Composable fun Held(x: Book, tall: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier, corner: androidx.compose.ui.unit.Dp = 10.dp) = Box(modifier.semantics { contentDescription = x.title }.press(x.title, { menu = x.id }) { nav.open(bookScreen(x.id, x)) }) { Cover(x, badges = false, style = "natural", corner = corner, tall = tall); if (menu == x.id) Menu(true, bookMenu(nav, x)) { menu = null } }
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 8.dp)) {
        when (style) {
            "glass" -> {
                HorizontalPager(pager, pageSpacing = 12.dp) { i ->
                    val x = books[i]
                    Row(Modifier.fillMaxWidth().height(200.dp).press(x.title, { menu = x.id }) { nav.open(bookScreen(x.id, x)) }, verticalAlignment = Alignment.CenterVertically) {
                        Held(x, 170.dp)
                        Column(Modifier.weight(1f).padding(start = 18.dp)) {
                            Text(x.title, style = T.rowBold.copy(fontSize = 19.sp, lineHeight = 25.sp), maxLines = 4, overflow = TextOverflow.Ellipsis); Text(x.author, Modifier.padding(top = 5.dp), color = pal.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Bar(((x.progress ?: 0.0) / 100).toFloat(), Modifier.padding(top = 14.dp)); Text("${percent(x.progress ?: 0.0)} complete", Modifier.padding(top = 6.dp), style = T.small, color = pal.text2)
                        }
                    }
                }
                Dots(); Button()
            }
            "bookshelf" -> {
                Row(Modifier.fillMaxWidth().height(208.dp), verticalAlignment = Alignment.Bottom) {
                    Held(b, 204.dp)
                    Spacer(Modifier.width(12.dp))
                    LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) { items(books.filter { it.id != b.id }, { it.id }) { x -> Held(x, 104.dp, corner = 6.dp) } }
                }
                Gap(14.dp); Words(); Gap(14.dp); Button()
            }
            else -> {
                val fan = style == "fan"
                Box(Modifier.bleed().fillMaxWidth().height(230.dp)) {
                    HorizontalPager(pager, Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 100.dp), beyondViewportPageCount = 2) { i ->
                        val x = books[i]
                        val o = (i - pager.currentPage) - pager.currentPageOffsetFraction
                        Box(Modifier.fillMaxSize().zIndex(-abs(o)), Alignment.Center) {
                            Held(
                                x, 212.dp,
                                Modifier.wrapContentSize(unbounded = true).graphicsLayer {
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
        SectionTitle(title, Modifier.padding(horizontal = 16.dp), line = trailing != null || link != null) { if (trailing != null) trailing() else if (link != null) CountLink(link, onLink) }
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.Top) {
            items(books, { it.id }) { b -> ShelfBook(b, titles = under != "none", authors = under == "author", extra = if (progress && under == "none") "${percent(b.progress ?: 0.0)} complete" else null) }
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

@Composable
private fun YourReading(d: HomeData) {
    val streak = d.widget("reading-streak"); val week = d.widget("your-week"); val read = d.widget("reading-goal").int("completedBooks")
    val days = week.a("days").map { it.str("date") to it.long("seconds") }
    val total = week.long("totalSeconds"); val row = streak.int("currentStreak")
    @Composable fun Figures() = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
        @Composable fun Figure(figure: String, label: String) = Column(Modifier.weight(1f)) { Text(figure, style = T.figure); Text(label, style = T.small, color = pal.text2, maxLines = 2) }
        Figure("$row", if (row == 1) "day in a row" else "days in a row"); Figure(minutes(total), "this week"); Figure("$read", if (read == 1) "book this year" else "books this year")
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
