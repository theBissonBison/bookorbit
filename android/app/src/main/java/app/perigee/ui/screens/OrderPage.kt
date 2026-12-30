package app.perigee.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.perigee.core.*
import app.perigee.data.Compared
import app.perigee.data.Edition
import app.perigee.data.Offer
import app.perigee.data.Order
import app.perigee.data.Orders
import app.perigee.data.lasts
import app.perigee.data.orderCode
import app.perigee.net.Api
import app.perigee.net.ApiError
import app.perigee.ui.*
import app.perigee.ui.kit.*
import app.perigee.ui.theme.T
import app.perigee.ui.theme.pal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Newest percentages of running downloads. They arrive many times a minute. */
class Moving(scope: CoroutineScope) {
    private val now = mutableStateMapOf<Int, Double>()
    init { scope.launch { Bus.events.collect { if (it is Event.RequestProgress) it.data.a("items").ifEmpty { listOf(it.data) }.forEach { x -> val id = x.i("requestId") ?: x.i("id"); val p = x.d("progressPercent"); if (id != null && p != null && p.isFinite()) now[id] = p.coerceIn(0.0, 100.0) } } } }
    fun of(o: Order): Double? = if (o.state != "downloading") null else now[o.id] ?: o.percent
}

/** Says yes or no to a download that was found. Null when it was answered before, on another phone perhaps, which is no mistake. */
suspend fun answer(o: Order, yes: Boolean): Order? {
    val offer = o.offer ?: return null
    return try { if (yes) Orders.accept(o.id, offer.id) else Orders.refuse(o.id, offer.id) } catch (x: ApiError) { if (x.orderCode() != "OFFER_GONE") throw x; Toasts.show("This was already answered."); null } finally { app.perigee.notify.Notify.answered(o.id); Bus.send(Event.Requests) }
}

/** What becomes of a version somebody asked for, from the search to the book in the library. */
fun orderScreen(requestId: Int): Screen = orderScreen(requestId, null)
fun orderScreen(requestId: Int, first: Order?): Screen = Screen("order:$requestId") { e -> OrderPage(e.hold { OrderModel(requestId, e, first) }) }

private class OrderModel(val id: Int, val e: Entry, first: Order?) {
    val order = Loader(e.scope, { it == Event.Requests || it == Event.Resume }) { Orders.get(id) }.also { if (it.data == null) it.data = first }
    val moving = Moving(e.scope); var busy by mutableStateOf<String?>(null)
    /** After a no, the same search has another meaning. */
    var further by mutableStateOf(false)

    /** Shows the answer at once. The refresh after it also ends one that began before and would bring the old state back. */
    fun act(name: String, what: suspend () -> Order?) { if (busy != null) return; busy = name; e.scope.launch { try { what()?.let { order.data = it }; order.refresh(); Bus.send(Event.Requests) } catch (x: CancellationException) { throw x } catch (x: Exception) { Toasts.show(x.say()) } finally { busy = null } } }
    fun reply(o: Order, yes: Boolean) { further = !yes; act(if (yes) "yes" else "no") { answer(o, yes) } }
}

@Composable
private fun OrderPage(m: OrderModel) {
    val nav = LocalNav.current; val o = m.order.data; val list = rememberLazyListState(); var cancel by remember { mutableStateOf(false) }
    val gone = o == null && (m.order.error as? ApiError)?.status == 404
    // A request from before there were versions has its own page.
    LaunchedEffect(gone) { if (gone) nav.replace(requestScreen(m.id, null)) }
    if (o == null) { Page("Request", { nav.back() }) { item { if (m.order.error != null && !gone) Failed(m.order.error!!.say()) { m.order.refresh() } else Loading() } }; return }
    Again(if (o.state in setOf("waiting", "pending", "needs_review")) 60_000 else 12_000, o.open) { if (m.busy == null) m.order.refresh() }
    val offer = o.offer?.takeIf { o.state == "offered" }; var shown by remember { mutableStateOf(offer?.id) }
    LaunchedEffect(offer?.id) { if (offer?.id != shown) { shown = offer?.id; list.animateScrollToItem(0) } }
    fun change() = nav.open(editionsScreen(o.edition.title, o.edition.authors.firstOrNull(), o.edition.audio, o))
    fun search() = m.act("search") { Orders.search(o.id) }
    Page("Request", { nav.back() }, state = list, onRefresh = { m.order.refresh(pull = true) }, refreshing = m.order.pulled, actions = { MenuBtn(Lu.EllipsisVertical, "Request actions", listOf(
        block(if (o.state in setOf("waiting", "failed", "searching") && !o.joined) Item("Look again now", Lu.Search) { search() } else null, if (o.changeable) Item("Choose another version", Lu.ArrowLeftRight) { change() } else null, if (!o.open) Item("Ask again", Lu.RotateCw) { nav.open(editionsScreen(o.edition.title, o.edition.authors.firstOrNull(), o.edition.audio)) } else null),
        block(if (manager || selfServer) Item("Releases and files", Lu.ListTree) { nav.open(requestScreen(o.id, null)) } else null), block(if (o.open) Item("Cancel request", Lu.CircleX, danger = true) { cancel = true } else null)).filter { it.items.isNotEmpty() }, width = 240) }) {
        item { Wanted(o.edition) }
        item { State(m, o, { change() }, { search() }) }
        if (offer != null) {
            item { CompareTable(offer) }
            if (o.asks) item { Gap(16.dp); Answers(m.busy) { m.reply(o, it) }; if (offer.others > 0) Text("${count(offer.others, "more download")} found besides this one.", Modifier.padding(top = 12.dp), style = T.small, color = pal.text2) }
            item { About(offer) }
        }
        item { SectionTitle("The version you want"); Facts(facts(o.edition) + listOf("Asked for" to localDay(o.created)?.relative(), "Last search" to instant(o.searchedAt)?.let { ago(it.toEpochMilli()) })) }
    }
    if (cancel) Confirm("Cancel this request?", "Nothing more is searched or downloaded for it.", "Cancel request", onClose = { cancel = false }) { m.act("cancel") { Orders.cancel(o.id) } }
}

@Composable
private fun Wanted(x: Edition) = Row(Modifier.fillMaxWidth()) {
    RemoteCover(x.cover, "", null, if (x.audio) Modifier.size(104.dp) else Modifier.size(84.dp, 126.dp))
    Column(Modifier.weight(1f).padding(start = 16.dp), Arrangement.spacedBy(5.dp)) {
        Text(x.title, style = T.bookTitle.copy(fontSize = 21.sp, lineHeight = 28.sp), maxLines = 5, overflow = TextOverflow.Ellipsis); Text(x.byAuthor, color = pal.text2)
        if (x.audio) Text(x.readBy, style = T.rowBold); Text(listOfNotNull(if (x.audio) "Audiobook" else "Ebook", x.year?.toString(), if (x.audio) lasts(x.seconds) else null).joinToString(" · "), style = T.body); EditionMarks(x)
    }
}

@Composable
private fun State(m: OrderModel, o: Order, onChange: () -> Unit, onSearch: () -> Unit) {
    val nav = LocalNav.current; val now = m.moving.of(o)
    // A new state is read out by itself, but not every percent of a download.
    Column(Modifier.semantics { if (o.state != "downloading") liveRegion = LiveRegionMode.Polite }) {
        SectionTitle(if (m.further && o.state in setOf("searching", "waiting")) "Looking further" else o.headline) { if (o.state == "downloading" && now != null) CountText(percent(now)) else if (o.state in setOf("searching", "fetching", "importing")) Busy(20.dp) }
        o.explain()?.let { Text(it, color = pal.text2) }
    }
    if (o.state == "downloading") Bar(((now ?: 0.0) / 100).toFloat(), Modifier.padding(vertical = 10.dp), if (o.stalled) pal.warn else pal.accent, 6.dp)
    if (o.joined && o.open && o.state != "offered") Text("Somebody else asked for this book first. It comes to your library as well.", Modifier.padding(top = 6.dp), color = pal.text2)
    when (o.state) {
        "waiting" -> if (!o.joined) { Gap(); TwoAnswers({ PrimaryBtn("Look again now", it, height = 48.dp, busy = m.busy == "search", onClick = onSearch) }, { QuietBtn("Other version", it, onClick = onChange) }) }
        "failed" -> { Gap(); TwoAnswers({ PrimaryBtn("Look again", it, height = 48.dp, busy = m.busy == "search", onClick = onSearch) }, { QuietBtn("Other version", it) { nav.open(editionsScreen(o.edition.title, o.edition.authors.firstOrNull(), o.edition.audio)) } }) }
        "available" -> o.book?.let { b -> Gap(); PrimaryBtn("Open the book", Modifier.fillMaxWidth(), if (o.edition.audio) Lu.Headphones else Lu.BookOpen) { nav.open(bookScreen(b, null)) } }
        "needs_review" -> if (manager || selfServer) { Gap(); PrimaryBtn("Review the import", Modifier.fillMaxWidth(), Lu.ShieldCheck, busy = m.busy == "review") { m.act("review") { nav.open(importScreen(Api.obj("/book-requests/${o.id}"))); null } } }
        "pending" -> if (manager) { Gap(); QuietBtn("Decide about it", Modifier.fillMaxWidth()) { nav.open(requestScreen(o.id, null)) } }
    }
}

@Composable
private fun Answers(busy: String?, onAnswer: (Boolean) -> Unit) = TwoAnswers({ PrimaryBtn("Download it", it, Lu.Download, enabled = busy == null || busy == "yes", busy = busy == "yes", height = 48.dp) { onAnswer(true) } }, { QuietBtn(if (busy == "no") "One moment" else "Not this one", it, Lu.X, enabled = busy == null) { onAnswer(false) } })

// What was found

private fun sign(verdict: String): ImageVector = when (verdict) { "same" -> Lu.CircleCheck; "close" -> Lu.CircleAlert; "different" -> Lu.CircleX; else -> Lu.CircleHelp }
@Composable private fun tone(verdict: String): Color = when (verdict) { "same" -> pal.good; "close" -> pal.warn; "different" -> pal.danger; else -> pal.text2 }

/** You want this, and that was found. The sign says how the two compare, in shape, colour and for the ear. */
@Composable
private fun CompareTable(f: Offer) = Rows(Modifier.testTag("compare")) {
    val large = largeText()
    Text("${f.match}% match", Modifier.padding(16.dp, 8.dp), style = T.rowBold)
    if (!large) Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp)) { Text("You want", Modifier.weight(1f), style = T.label, color = pal.text2); Text("Found", Modifier.weight(1f).padding(start = 12.dp), style = T.label, color = pal.text2); Spacer(Modifier.width(34.dp)) }
    f.compare.forEach { c ->
        Line()
        Row(Modifier.fillMaxWidth().semantics(true) { contentDescription = "${c.name}: ${c.word}. You want ${c.wanted ?: if (c.field == "format") "any" else "something that was not given"}. Found ${c.found ?: "not given"}." }.padding(16.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(c.name, style = T.small, color = pal.text2); val want = c.wanted ?: if (c.field == "format") "Any" else "Not given"; val found = c.found ?: "Not given"; val strong = T.body.copy(fontWeight = if (c.verdict == "different") FontWeight.SemiBold else FontWeight.Normal)
                if (large) { Text("You want: $want", style = T.body); Text("Found: $found", style = strong) } else Row { Text(want, Modifier.weight(1f), style = T.body); Text(found, Modifier.weight(1f).padding(start = 12.dp), style = strong) }
            }
            Ic(sign(c.verdict), c.word, tone(c.verdict), 22.dp, Modifier.padding(start = 12.dp).size(22.dp))
        }
    }
    Line()
}

@Composable
private fun About(f: Offer) {
    val context = LocalContext.current; SectionTitle("The download")
    Facts(listOf("Size" to (f.bytes?.takeIf { it > 0 }?.let { bytes(it) } ?: "Not given"), "Format" to listOfNotNull(f.format?.uppercase(), f.kbps?.takeIf { it > 0 }?.let { "$it kbps" }).joinToString(", "), "Length" to lasts(f.seconds)?.let { if (f.estimated) "About $it, worked out from the size" else it },
        "Files" to f.files?.takeIf { it > 0 }?.toString(), "Seeders" to f.seeders?.takeIf { it >= 0 }?.let { if (it == 0) "None now, it may never arrive" else "$it" }, "Added" to localDay(f.posted)?.monthDayYear(), "Found at" to f.source))
    if (f.release.isNotBlank()) Text(f.release, Modifier.padding(top = 10.dp), style = T.small, color = pal.text2)
    f.page?.takeIf { it.startsWith("http") }?.let { u -> TextBtn("Look at its page", trailing = Lu.ExternalLink) { browse(context, u) } }
}

/** What waits for a yes, in short: what is the same in one line, and each doubt in one of its own. */
@Composable
fun AskCard(o: Order, busy: String?, onOpen: () -> Unit, onAnswer: (Boolean) -> Unit) = Card(Modifier.testTag("ask")) {
    val f = o.offer ?: return@Card
    Column(Modifier.fillMaxWidth().clickable(onClickLabel = "See the comparison", role = Role.Button, onClick = onOpen).padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RemoteCover(o.edition.cover, "", null, if (o.edition.audio) Modifier.size(56.dp) else Modifier.size(48.dp, 72.dp))
            Column(Modifier.weight(1f).padding(horizontal = 14.dp), Arrangement.spacedBy(2.dp)) { Text(o.edition.title, style = T.bookTitle.copy(fontSize = 18.sp, lineHeight = 24.sp), maxLines = 2, overflow = TextOverflow.Ellipsis); Text(f.brief, style = T.body, color = pal.text2) }
            Ic(Lu.ChevronRight, null, pal.text2, 19.dp)
        }
        Gap(10.dp); f.same?.let { Doubt("same", it) }; f.doubts.take(3).forEach { Doubt(it.verdict, it.line) }; if (f.doubts.size > 3) Text("${count(f.doubts.size - 3, "more difference")} on its page", Modifier.padding(start = 28.dp), style = T.small, color = pal.text2)
    }
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 16.dp)) { Answers(busy, onAnswer) }
}
@Composable private fun Doubt(verdict: String, text: String) = Row(Modifier.fillMaxWidth().semantics(true) {}.padding(vertical = 3.dp)) { Ic(sign(verdict), Compared("", verdict, null, null).word, tone(verdict), 18.dp, Modifier.padding(top = 2.dp).size(18.dp)); Text(text, Modifier.padding(start = 10.dp), style = T.body) }

/** An order in a list: the book, and how far it has come. */
@Composable
fun OrderRow(o: Order, moving: Moving?, onClick: () -> Unit) = Column(Modifier.testTag("order").bleed().fillMaxWidth().clickable(role = Role.Button, onClick = onClick)) {
    val now = moving?.of(o) ?: o.percent
    Row(Modifier.fillMaxWidth().padding(16.dp, 11.dp), verticalAlignment = Alignment.CenterVertically) {
        RemoteCover(o.edition.cover, "", null, if (o.edition.audio) Modifier.size(52.dp) else Modifier.size(44.dp, 66.dp))
        Column(Modifier.weight(1f).padding(horizontal = 14.dp), Arrangement.spacedBy(3.dp)) {
            Text(o.edition.title, style = T.rowBold, maxLines = 2, overflow = TextOverflow.Ellipsis); Text(if (o.edition.audio) o.edition.readBy else "Ebook · ${o.edition.byAuthor}", style = T.small, color = pal.text2, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(o.line(now), style = T.small, color = when (o.state) { "failed" -> pal.danger; "waiting", "needs_review" -> pal.warn; "available" -> pal.good; else -> if (o.stalled) pal.warn else pal.accent }); if (o.state == "downloading") Bar(((now ?: 0.0) / 100).toFloat(), Modifier.padding(top = 4.dp), if (o.stalled) pal.warn else pal.accent)
        }
        Ic(Lu.ChevronRight, null, pal.text2, 19.dp)
    }
    Line()
}
