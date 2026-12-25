package app.perigee.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import app.perigee.ui.kit.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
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
import app.perigee.core.dl
import app.perigee.core.greeting
import app.perigee.core.i
import app.perigee.core.il
import app.perigee.core.int
import app.perigee.core.jo
import app.perigee.core.l
import app.perigee.core.long
import app.perigee.core.o
import app.perigee.core.percent
import app.perigee.core.s
import app.perigee.core.say
import app.perigee.core.str
import app.perigee.core.weekday
import app.perigee.data.Book
import app.perigee.data.Books
import app.perigee.data.Kind
import app.perigee.data.rule
import app.perigee.net.Api
import app.perigee.net.Session
import app.perigee.ui.Entry
import app.perigee.ui.Loader
import app.perigee.ui.LocalNav
import app.perigee.ui.Lu
import app.perigee.ui.Screen
import app.perigee.ui.ShelfBook
import app.perigee.ui.Tab
import app.perigee.ui.kit.*
import app.perigee.ui.read
import app.perigee.ui.readLabel
import app.perigee.ui.shelfIcon
import app.perigee.ui.theme.T
import app.perigee.ui.theme.deep
import app.perigee.ui.theme.pal
import app.perigee.work.Start
import app.perigee.ui.theme.wash
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonPrimitive
import java.time.LocalDate
import java.time.format.TextStyle
import kotlin.math.abs
import kotlin.math.absoluteValue
import kotlin.math.cos
import kotlin.math.sin

data class HomeSection(val id: String, val name: String, val text: String?, val icon: androidx.compose.ui.graphics.vector.ImageVector, val row: String? = null)

val HOME_SECTIONS = listOf(
    HomeSection("upnext", "Up next", "The large card for whatever you're in the middle of.", Lu.BookOpen), HomeSection("reading", "Your reading", "Streak, time this week, and the year's goal. Opens Activity.", Lu.Activity),
    HomeSection("continueReading", "Continue reading", "Books you've started and not finished.", Lu.Bookmark, "continue-reading"), HomeSection("continueListening", "Continue listening", "Audiobooks you've started and not finished.", Lu.Headphones, "continue-listening"),
    HomeSection("recent", "Recently added", "The newest arrivals in your library.", Lu.Clock, "recently-added"), HomeSection("want", "Want to read", "Books you've marked to read later.", Lu.BookmarkPlus, "want-to-read"),
    HomeSection("series", "Up next in series", "The next book of each series you're reading.", Lu.Layers, "up-next-in-series"), HomeSection("discover", "Discover unread", "A daily pick of books you've never opened.", Lu.Sparkles, "random"),
    HomeSection("highlights", "From your highlights", "A passage you marked.", Lu.Highlighter), HomeSection("pinned", "Pinned shelves", "Smart scopes and collections you pin to Home.", Lu.Pin),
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Home(m: HomeModel) {
    val nav = LocalNav.current
    val list = rememberLazyListState()
    LaunchedEffect(nav.again[Tab.Home]) { if ((nav.again[Tab.Home] ?: 0) > 0) list.animateScrollToItem(0) }
    val pins = Prefs.homePinned.now()
    LaunchedEffect(pins) { if (m.pins != pins) { m.pins = pins; m.loader.refresh() } }
    val scrolled by remember { derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 130 } }
    val data = m.loader.data
    androidx.compose.runtime.SideEffect { if (data != null || m.loader.error != null) Start.shown.complete(Unit) }
    androidx.activity.compose.ReportDrawnWhen { data != null }
    val off = homeOff().let { Prefs.homeOff.now(); it }
    val order = homeOrder().let { Prefs.homeOrder.now(); it }.filter { it.id !in off }
    val style = Prefs.upNextStyle.now()
    val books = data?.current.orEmpty().filter { it.id != 0 }
    val pager = rememberPagerState { books.size.coerceAtLeast(1) }
    val showNext = "upnext" !in off && books.isNotEmpty()
    val colours = books.map { coverColour(it) }
    val tint = if (showNext && !pal.pure) blend(colours, pager) else null
    val name = Session.user.nowState().let { Session.name.substringBefore(' ') }

    Box(Modifier.fillMaxSize()) {
        Backdrop(tint?.wash(pal.dark))
        if (showNext && style == "orbit") Sky(pager)
        PullToRefreshBox(m.loader.pulled, { m.loader.refresh(pull = true) }) {
            LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(bottom = LocalBottomRoom.current + 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                item("hello") { Column(Modifier.widthIn(max = WIDE).fillMaxWidth().statusBarsPadding().padding(start = 16.dp, end = 70.dp, top = if (showNext) 54.dp else 14.dp, bottom = 14.dp)) { Text("${greeting()}, $name", style = T.page, maxLines = 2) }; OfflineNote() }
                if (data == null) item { if (m.loader.error != null) Failed(m.loader.error!!.say()) { m.loader.refresh() } else Loading("Getting your books") }
                else {
                    val shown = order.filter { !data.empty(it.id) }
                    if (shown.none { it.id != "reading" }) item { Empty(Lu.Library, "Nothing here yet", "Add books in Uploads, or start one from the Library. It will show up here.", action = "Open the Library", onAction = { nav.select(Tab.Library) }) }
                    items(shown, { it.id }) { s ->
                        Box(Modifier.widthIn(max = if (s.id == "upnext") 640.dp else 1100.dp).fillMaxWidth()) {
                            when (s.id) {
                                "upnext" -> UpNext(books, colours, pager, style)
                                "reading" -> Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).clip(CardShape).clickable(onClickLabel = "Open Activity") { nav.open(activityScreen()) }) { YourReading(data, tint) }
                                "highlights" -> HighlightCard(data)
                                "pinned" -> Column { data.pinned.filter { it.books.isNotEmpty() }.forEach { p -> CoverRow(p.pin.str("name"), p.books, icon = shelfIcon(p.pin.s("icon")), link = "Open") { nav.open(shelfScreen(p.pin.str("type"), p.pin.int("id"), p.pin.str("name"))) } } }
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
        }
        Box(Modifier.fillMaxWidth().background(if (scrolled) pal.card else Color.Transparent)) {
            Row(Modifier.fillMaxWidth().statusBarsPadding().heightIn(min = 60.dp).padding(start = 16.dp, end = 6.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                if (scrolled) Text("${greeting()}, $name", Modifier.weight(1f), style = T.page, maxLines = 1, overflow = TextOverflow.Ellipsis) else Spacer(Modifier.weight(1f))
                IconBtn(Lu.SlidersHorizontal, "Home screen settings") { nav.open(homeSettingsScreen()) }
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

@Composable
private fun blend(colours: List<Color?>, pager: PagerState): Color? {
    if (colours.isEmpty()) return null
    val grey = Color(0xFF6B6250)
    val a = colours.getOrNull(pager.currentPage) ?: grey
    val f = pager.currentPageOffsetFraction
    val b = colours.getOrNull(pager.currentPage + if (f > 0) 1 else -1) ?: a
    return lerp(a, b, f.absoluteValue.coerceIn(0f, 1f))
}

/** Stars that turn as the user swipes between books. */
@Composable
private fun Sky(pager: PagerState) {
    val stars = remember { val r = java.util.Random(42); List(150) { Triple(r.nextFloat() * 6.283f, .12f + r.nextFloat() * 1.25f, r.nextFloat()) } }
    val dark = pal.dark
    Canvas(Modifier.fillMaxSize()) {
        val turn = (pager.currentPage + pager.currentPageOffsetFraction) * .5f
        val c = Offset(size.width * .5f, size.height * .34f)
        for ((angle, far, look) in stars) {
            val d = far * size.width * .8f
            val p = Offset(c.x + cos(angle + turn * (1.1f - far * .4f)) * d, c.y + sin(angle + turn * (1.1f - far * .4f)) * d)
            val fade = (1f - p.y / (size.height * .52f)).coerceIn(0f, 1f)
            if (fade > 0) drawCircle(Color.White.copy(alpha = (.25f + look * .7f) * fade * if (dark) 1f else .8f), (.7f + look * 1.5f).dp.toPx() * .75f, p)
        }
        // A band of light, like a distant galaxy
        if (dark) drawLine(Brush.linearGradient(listOf(Color.Transparent, Color.White.copy(alpha = .05f), Color.Transparent), Offset(0f, size.height * .4f), Offset(size.width, size.height * .12f)), Offset(-50f, size.height * .4f), Offset(size.width + 50f, size.height * .12f), size.width * .16f)
    }
}

@Composable
private fun UpNext(books: List<Book>, colours: List<Color?>, pager: PagerState, style: String) {
    val nav = LocalNav.current
    val b = books[pager.currentPage.coerceIn(0, books.lastIndex)]
    val colour = blend(colours, pager) ?: Color(0xFF6B6250)
    @Composable fun Button() = PrimaryBtn(readLabel(b), Modifier.fillMaxWidth(), if (b.primary?.kind == Kind.Audio) Lu.Headphones else Lu.BookOpen, fill = if (pal.pure) pal.accent else colour.deep(pal.dark), on = if (pal.pure) pal.onAccent else if (pal.dark) Color.White else Color(0xFF1A1512)) { nav.read(b) }
    @Composable fun Words(align: TextAlign = TextAlign.Center) = Column(Modifier.fillMaxWidth(), horizontalAlignment = if (align == TextAlign.Center) Alignment.CenterHorizontally else Alignment.Start) {
        Text(b.title, style = T.rowBold.copy(fontSize = 17.sp), textAlign = align, maxLines = if (align == TextAlign.Center) 1 else 3, overflow = TextOverflow.Ellipsis)
        Row(Modifier.padding(top = 4.dp)) { Text(b.author, Modifier.weight(1f, false), color = pal.text2, maxLines = 1, overflow = TextOverflow.Ellipsis); Text("  •  ", color = pal.text2); Text("${percent(b.progress ?: 0.0)} complete", fontWeight = FontWeight.SemiBold, maxLines = 1) }
    }
    @Composable fun Dots() = Row(Modifier.fillMaxWidth().padding(vertical = 12.dp).semantics { contentDescription = "Book ${pager.currentPage + 1} of ${books.size}" }, Arrangement.Center) { repeat(books.size) { i -> val on = i == pager.currentPage; Box(Modifier.padding(horizontal = 3.dp).size(if (on) 16.dp else 6.dp, 6.dp).background(if (on) pal.text else pal.text2.copy(alpha = .5f), Pill)) } }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        when (style) {
            "glass" -> {
                HorizontalPager(pager, pageSpacing = 12.dp) { i ->
                    val x = books[i]
                    Box(Modifier.fillMaxWidth().height(230.dp).clip(RoundedCornerShape(26.dp)).border(1.dp, Color.White.copy(alpha = .16f), RoundedCornerShape(26.dp)).clickable { nav.open(bookScreen(x.id, x)) }) {
                        CoverArt(x, Modifier.fillMaxSize().blur(30.dp).graphicsLayer { scaleX = 1.3f; scaleY = 1.3f })
                        Box(Modifier.fillMaxSize().background(if (pal.dark) Color.Black.copy(alpha = .48f) else Color.White.copy(alpha = .58f)))
                        Row(Modifier.fillMaxSize().padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                            Cover(x, Modifier.width(118.dp), badges = false, style = "natural")
                            Column(Modifier.weight(1f).padding(start = 18.dp)) {
                                Text(x.title, style = T.rowBold.copy(fontSize = 19.sp, lineHeight = 25.sp), maxLines = 4, overflow = TextOverflow.Ellipsis); Text(x.author, Modifier.padding(top = 5.dp), color = pal.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Bar(((x.progress ?: 0.0) / 100).toFloat(), Modifier.padding(top = 14.dp)); Text("${percent(x.progress ?: 0.0)} complete", Modifier.padding(top = 6.dp), style = T.small)
                            }
                        }
                    }
                }
                Dots(); Button()
            }
            "bookshelf" -> {
                Row(Modifier.fillMaxWidth().height(236.dp), verticalAlignment = Alignment.Bottom) {
                    Box(Modifier.width(150.dp).press(b.title) { nav.open(bookScreen(b.id, b)) }) { Cover(b, Modifier.fillMaxWidth(), badges = false, style = "natural") }
                    Spacer(Modifier.width(12.dp))
                    LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.Bottom) {
                        items(books.indices.filter { it != pager.currentPage }.toList()) { i ->
                            val x = books[i]; val c = (colours.getOrNull(i) ?: Color.Gray).deep(true).let { lerpColor(it, Color.White, .1f) }
                            val tall = 150 + (x.id * 37) % 56
                            Box(Modifier.size(38.dp, tall.dp).clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)).background(Brush.horizontalGradient(listOf(lerpColor(c, Color.Black, .25f), c, lerpColor(c, Color.Black, .18f)))).clickable(onClickLabel = x.title) { nav.open(bookScreen(x.id, x)) }, Alignment.Center) {
                                Text(x.title, Modifier.graphicsLayer { rotationZ = 90f }.requiredWidth((tall - 18).dp), style = T.small.copy(fontWeight = FontWeight.SemiBold), color = Color.White, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                            }
                        }
                    }
                }
                Box(Modifier.fillMaxWidth().height(9.dp).background(Brush.verticalGradient(listOf(lerpColor(pal.accent, Color.Black, .45f), lerpColor(pal.accent, Color.Black, .72f))), RoundedCornerShape(2.dp)))
                Gap(14.dp); Words(); Gap(14.dp); Button()
            }
            else -> {
                val fan = style == "fan"
                Box(Modifier.fillMaxWidth().height(262.dp)) {
                    HorizontalPager(pager, Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 90.dp), beyondViewportPageCount = 2) { i ->
                        val x = books[i]
                        val o = (i - pager.currentPage) - pager.currentPageOffsetFraction
                        Box(Modifier.fillMaxSize().zIndex(-abs(o)), Alignment.Center) {
                            Box(
                                Modifier.width(158.dp).graphicsLayer {
                                    if (fan) { rotationZ = o * 13f; translationX = -o * size.width * .72f; translationY = abs(o) * 26f; val k = 1f - abs(o).coerceAtMost(3f) * .07f; scaleX = k; scaleY = k; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(.5f, 1.2f) }
                                    else { val k = 1f - abs(o).coerceAtMost(1.6f) * .32f; scaleX = k; scaleY = k; rotationZ = o * 9f; translationX = -o * size.width * .5f; translationY = abs(o) * size.height * .12f; alpha = if (o < -.6f) (1.6f + o).coerceIn(0f, 1f) else (2.2f - o).coerceIn(0f, 1f) }
                                }.press(x.title) { nav.open(bookScreen(x.id, x)) },
                            ) { Cover(x, Modifier.fillMaxWidth(), badges = false, style = "natural", corner = 8.dp) }
                        }
                    }
                }
                Dots(); Words(); Gap(14.dp); Button()
            }
        }
    }
}

@Composable
fun CoverRow(title: String, books: List<Book>, icon: androidx.compose.ui.graphics.vector.ImageVector? = null, link: String? = null, progress: Boolean = false, trailing: @Composable (() -> Unit)? = null, onLink: () -> Unit = {}) {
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
        Card(Modifier.clickable { h.i("bookId")?.let { nav.open(notebookScreen(it, h.s("bookTitle"))) } }, PaddingValues(18.dp)) {
            Ic(Lu.Quote, null, pal.accent, 22.dp)
            Text(h.str("text"), Modifier.padding(vertical = 10.dp), style = T.row.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Serif, fontStyle = FontStyle.Italic, lineHeight = 26.sp), maxLines = 8, overflow = TextOverflow.Ellipsis)
            h.s("note")?.let { Text(it, Modifier.padding(bottom = 8.dp), color = pal.text2) }
            Text(listOfNotNull(h.s("bookTitle"), h.s("chapterTitle")).joinToString(" · "), style = T.small, color = pal.text2)
        }
    }
}

// Your reading

@Composable
private fun YourReading(d: HomeData, tint: Color?) {
    val streak = d.widget("reading-streak"); val week = d.widget("your-week"); val goal = d.widget("reading-goal")
    val days = week.a("days").map { it.str("date") to it.long("seconds") }
    val total = week.long("totalSeconds")
    val fill = if (tint != null) lerpColor(pal.card, tint, .12f) else pal.card
    when (Prefs.readingStyle.now()) {
        "week" -> Card(fill = fill, pad = PaddingValues(18.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.Bottom) { Column { Text(minutes(total), style = T.figure.copy(fontSize = 30.sp)); Text("this week", color = pal.text2) }; Column(horizontalAlignment = Alignment.End) { Text("${streak.int("currentStreak")} day streak", fontWeight = FontWeight.Medium); Text(goalText(goal), style = T.small, color = pal.text2) } }
            Gap(16.dp); WeekBars(days, 84, true)
        }
        "pages" -> Card(fill = fill, pad = PaddingValues(18.dp)) {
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
            Gap(10.dp); Text("${minutes(total)} this week · ${streak.int("currentStreak")} day streak · ${goalText(goal)}", style = T.small, color = pal.text2)
        }
        else -> Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min), Arrangement.spacedBy(10.dp)) {
            @Composable fun Tile(figure: String, unit: String, label: String, drawing: @Composable () -> Unit) = Card(Modifier.weight(1f).fillMaxHeight(), PaddingValues(13.dp), fill) {
                Box(Modifier.height(28.dp), Alignment.CenterStart) { drawing() }
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.Bottom) { Text(figure, style = T.figure); Text(unit, Modifier.padding(bottom = 3.dp, start = 1.dp), style = T.small) }
                Text(label, style = T.small.copy(fontSize = 13.sp), color = pal.text2, maxLines = 2)
            }
            val last = (streak["lastSevenDays"] as? kotlinx.serialization.json.JsonArray)?.map { it.toString() == "true" }.orEmpty()
            Tile("${streak.int("currentStreak")}", "", "day streak") { Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { last.forEachIndexed { i, on -> val today = i == last.lastIndex; Box(Modifier.size(8.dp).then(if (on) Modifier.background(if (today) pal.accent else pal.text2, Pill) else Modifier.border(1.dp, if (today) pal.accent else pal.text2.copy(alpha = .6f), Pill))) } } }
            Tile(if (total >= 3600) app.perigee.core.trim(total / 3600.0, 1) else "${total / 60}", if (total >= 3600) "h" else "m", "this week") { WeekBars(days, 26, false) }
            val target = goal.i("goalBooks"); val done = goal.int("completedBooks")
            Tile("$done", "", if (target != null) "of $target, ${goal.int("projectedBooks", done)} projected" else "books this year") { Ring(if (target != null && target > 0) done.toFloat() / target else 0f, 24.dp, width = 4.dp) }
        }
    }
}

private fun goalText(g: J) = g.i("goalBooks")?.let { "${g.int("completedBooks")} of $it books" } ?: app.perigee.core.count(g.int("completedBooks"), "book") + " this year"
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
