package app.perigee.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.perigee.core.*
import app.perigee.data.Books
import app.perigee.data.Edition
import app.perigee.data.EditionFilter
import app.perigee.data.EditionSort
import app.perigee.data.Editions
import app.perigee.data.Order
import app.perigee.data.Orders
import app.perigee.data.apart
import app.perigee.data.lasts
import app.perigee.data.needsLibrary
import app.perigee.data.orderCode
import app.perigee.data.orderId
import app.perigee.data.people
import app.perigee.data.recordingName
import app.perigee.data.sameLanguage
import app.perigee.net.Api
import app.perigee.net.ApiError
import app.perigee.net.Session
import app.perigee.ui.*
import app.perigee.ui.kit.*
import app.perigee.ui.theme.T
import app.perigee.ui.theme.fit
import app.perigee.ui.theme.pal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import java.util.Locale

/** Whether this server looks versions up in catalogues and fetches the one that was chosen. */
fun canOrder(): Boolean = canRequest() && Session.has("edition-requests")

/** Finds the versions of a book. Nothing is asked before the format is known. [change] is an order that gets another version. */
fun editionsScreen(text: String, author: String? = null, audio: Boolean? = null, change: Order? = null): Screen = Screen("editions") { e -> EditionsPage(e.hold { EditionsModel(e, text, author, audio, change) }) }

/** Shows a page in the Downloads tab, with nothing from earlier left between. */
fun Nav.inDownloads(screen: Screen) { show(Tab.Downloads); while (back()) Unit; show(Tab.Downloads, screen) }

class EditionsModel(val e: Entry, text: String, author: String?, audio: Boolean?, val change: Order?) {
    var text by mutableStateOf(text); var author by mutableStateOf(author?.ifBlank { null }); var audio by mutableStateOf(audio); val blank = text.isBlank()
    /** The words the list was made for, which may no longer be those in the field. */
    var asked by mutableStateOf(""); var busy by mutableStateOf(false); var found by mutableStateOf<Editions?>(null); var error by mutableStateOf<Throwable?>(null)
    var filter by mutableStateOf(EditionFilter()); private var job: Job? = null; private val seen = HashMap<String, Editions>()
    /** What this person asked for so far. Only that says which of the versions it was. */
    var mine by mutableStateOf<List<Order>>(emptyList())
    init { if (audio != null) search(); e.scope.launch { runCatching { mine = Orders.mine(open = true) } } }
    fun asked(x: Edition): Boolean = x.ordered != null && (change?.edition?.key == x.key || mine.any { it.id == x.ordered && it.edition.key == x.key })

    fun choose(sound: Boolean) { audio = sound; Prefs.requestKind.value = if (sound) "audiobook" else "ebook"; filter = filter.copy(language = null); search() }

    fun search(fresh: Boolean = false) {
        val sound = audio ?: return; val t = text.trim().take(200); job?.cancel(); busy = false; error = null; found = null; asked = t; if (t.isEmpty()) return
        val by = author; val key = "$sound|$t|$by"; if (!fresh) seen[key]?.let { found = it; return }
        busy = true
        job = e.scope.launch {
            try { found = look(t, sound, by).also { if (it.silent.isEmpty()) seen[key] = it }; keep(sound) } catch (x: CancellationException) { throw x } catch (x: Exception) { error = x }
            busy = false
        }
    }
    private suspend fun look(t: String, sound: Boolean, by: String?): Editions {
        val first = Orders.editions(t, sound, by); val digits = t.uppercase().filter { it.isDigit() || it == 'X' }
        if (first.list.isNotEmpty() || t.any { it.isLetter() && it !in "xX" } || !(isbn13(digits) || isbn10(digits))) return first
        // A catalogue of audiobooks doesn't know the number of a printed book. A book site tells its name.
        val hit = withTimeoutOrNull(15_000) { runCatching { Api.events("GET", "/metadata-fetch/stream", null, "isbn" to digits).mapNotNull { ev -> parseObj(ev.data).takeIf { ev.name != "provider-status" && !it.s("title").isNullOrBlank() } }.firstOrNull() }.getOrNull() } ?: return first
        text = hit.str("title"); author = hit.sl("authors").firstOrNull(); asked = text.trim(); return Orders.editions(asked, sound, author)
    }
    private fun keep(sound: Boolean) { Prefs.recentRequests.value = JsonArray((listOf(jo("title" to asked, "author" to author.orEmpty(), "kind" to if (sound) "audiobook" else "ebook")) + Prefs.recentRequests.value.filterIsInstance<J>().filter { !it.str("title").equals(asked, true) }).take(10)) }
}

@Composable
private fun EditionsPage(m: EditionsModel) {
    val nav = LocalNav.current; var open by remember { mutableStateOf<Edition?>(null) }; val audio = m.audio
    Page(if (m.change == null) "Choose a version" else "Another version", { nav.back() }) {
        item {
            SearchBox(m.text, { m.text = it; if (it.isEmpty()) m.author = null }, FIND, autoFocus = m.blank && audio == null, onSearch = { m.search() }, trailing = if (audio != null && m.text.isNotBlank() && m.text.trim() != m.asked) ({ IconBtn(Lu.ArrowRight, "Look for “${m.text.trim().take(60)}”", tint = pal.accent) { m.search() } }) else null)
            m.author?.let { a -> Gap(10.dp); Row(Modifier.fillMaxWidth()) { Chip("By $a", trailing = Lu.X, round = true, modifier = Modifier.semantics { contentDescription = "By $a. Tap to look for every author" }) { m.author = null; m.search() } } }
        }
        if (audio == null) item {
            SectionTitle("Which format?")
            // The one chosen last stands first. Neither is chosen by itself.
            val both = listOf(true, false).let { if (Prefs.raw().contains("requestKind") && Prefs.requestKind.value == "ebook") it.reversed() else it }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { both.forEach { sound -> Card { Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { m.choose(sound) }.heightIn(min = 76.dp).padding(18.dp, 14.dp), verticalAlignment = Alignment.CenterVertically) { Ic(if (sound) Lu.Headphones else Lu.BookOpen, null, pal.accent, 28.dp); Text(if (sound) "Audiobook" else "Ebook", Modifier.weight(1f).padding(start = 18.dp), style = T.section); Ic(Lu.ChevronRight, null, pal.text2, 20.dp) } } } }
        } else {
            item { Gap(); Segmented(listOf(Seg(true, "Audiobook", Lu.Headphones), Seg(false, "Ebook", Lu.BookOpen)), audio, quiet = true) { if (it != audio) m.choose(it) } }
            results(m, audio, nav) { open = it }
        }
    }
    open?.let { x -> EditionSheet(m, x) { open = null } }
}
const val FIND = "Find a book or audiobook"

private fun LazyListScope.results(m: EditionsModel, audio: Boolean, nav: Nav, onOpen: (Edition) -> Unit) {
    val f = m.found; val x = m.error
    when {
        m.asked.isEmpty() -> { item { Empty(Lu.Search, "Type a title or an author") }; return }
        m.busy -> { item { Loading("Asking the catalogues") }; return }
        x is ApiError && x.status == 404 -> { item { Empty(Lu.Search, "This server can't look up versions", "It needs an update for that. You can still ask for the book by name.", action = "Ask by name") { nav.replace(requestsScreen(m.asked, m.author, if (audio) "audiobook" else "ebook", old = true)) } }; return }
        x != null -> { item { Failed(x.say()) { m.search() } }; return }
        f == null -> return
        f.list.isEmpty() && f.asked > 0 && f.silent.size >= f.asked -> { item { Failed("The catalogues did not answer") { m.search(true) } }; return }
    }
    if (f!!.silent.isNotEmpty()) item { Gap(); Notice("No answer from ${people(f.silent)}. Some versions may be missing.", Lu.CloudOff, action = "Ask again") { m.search(true) } }
    if (f.list.isEmpty()) { item { val other = if (audio) "ebooks" else "audiobooks"; Empty(Lu.Search, "Nothing found for “${m.asked.take(80)}”", "Try only the title, or only the author. A typing error is enough to miss it.", action = "Look for $other") { m.choose(!audio) } }; return }
    item { Filters(m, f, audio) }
    val best = f.list.first(); val (own, rest) = apart(m.filter.of(f.list), best.work)
    if (own.isEmpty() && rest.isEmpty()) { item { Empty(Lu.ListFilter, "No version fits these filters", "${count(f.list.size, "version")} without them.", action = "Clear filters") { m.filter = m.filter.cleared() } }; return }
    if (own.isNotEmpty()) { item { SectionTitle(best.title.take(120)) { CountText(count(own.size, "version")) } }; own.firstNotNullOfOrNull { it.inLibrary }?.let { b -> item { Notice(if (audio) "You have this audiobook in your library." else "You have this ebook in your library.", Lu.Library, action = "Open") { nav.open(bookScreen(b, null)) } } }
        if (m.change == null) own.firstNotNullOfOrNull { it.ordered }?.let { id -> item { val by = m.mine.firstOrNull { it.id == id }?.edition; Notice("You already asked for this book" + (by?.takeIf { audio && it.narrators.isNotEmpty() }?.let { ", read by ${people(it.narrators, 1)}." } ?: "."), Lu.Inbox, action = "Show") { nav.open(orderScreen(id)) } } }
        items(own, { "v${it.key}" }) { EditionRow(it, m.asked(it), false) { onOpen(it) } } }
    if (rest.isNotEmpty()) { item { SectionTitle("Other titles") { CountText("${rest.size}") } }; items(rest, { "o${it.key}" }) { EditionRow(it, m.asked(it), true) { onOpen(it) } } }
}

@Composable
private fun Filters(m: EditionsModel, f: Editions, audio: Boolean) = Row(Modifier.fillMaxWidth().padding(top = 12.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(9.dp)) {
    val x = m.filter
    DropdownChip(x.sort.label, EditionSort.entries.map { it to it.label }, x.sort, x.sort != EditionSort.Best, Lu.ArrowUpDown, round = true) { m.filter = x.copy(sort = it) }
    if (audio) { Chip("Unabridged", x.whole, if (x.whole) Lu.Check else null, round = true) { m.filter = x.copy(whole = !x.whole) }; Chip("Read by a person", x.person, if (x.person) Lu.Check else null, round = true) { m.filter = x.copy(person = !x.person) } }
    val l = f.languages; if (l.size > 1 || x.language != null) DropdownChip(x.language?.let { languageName(it) } ?: "Language", listOf<Pair<String?, String>>(null to "Any language") + l.map { it to (languageName(it) ?: it) }, x.language, x.language != null, round = true) { m.filter = x.copy(language = it) }
}

// What a version is

/** A word that decides which version it is: larger than a label on a cover, with a sign beside the colour. */
@Composable
fun Mark(text: String, color: Color, icon: ImageVector) {
    val tone = pal.fit(color); val ink = if (pal.dark) lerpColor(tone, Color.White, .22f) else lerpColor(tone, Color.Black, .3f)
    Row(Modifier.clip(RoundedCornerShape(6.dp)).background(tone.copy(alpha = .16f)).padding(horizontal = 8.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) { Ic(icon, null, ink, 14.dp); Spacer(Modifier.width(5.dp)); Text(text, style = T.small.copy(fontWeight = FontWeight.SemiBold), color = ink) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditionMarks(x: Edition, modifier: Modifier = Modifier) {
    val foreign = x.language?.takeIf { !sameLanguage(it, Locale.getDefault().language) }?.let { languageName(it) }
    if (x.audio || foreign != null) FlowRow(modifier, Arrangement.spacedBy(6.dp), Arrangement.spacedBy(6.dp)) {
        if (x.audio) when (x.recording) { "unabridged" -> Mark("Unabridged", pal.good, Lu.Check); "abridged" -> Mark("Abridged", pal.warn, Lu.Scissors); "dramatized" -> Mark("Dramatized", pal.accent, Lu.Theater); else -> Mark("Not said if unabridged", pal.text2, Lu.CircleHelp) }
        if (x.computerVoice) Mark("Computer voice", pal.warn, Lu.Bot)
        if (foreign != null) Mark(foreign, pal.accent, Lu.Languages)
    }
}

/** How long it is, and what people think of it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LengthAndRating(x: Edition) = FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
    val length = if (x.audio) lasts(x.seconds) else x.pages?.takeIf { it > 0 }?.let { count(it, "page") }
    if (length != null || x.audio) Row(verticalAlignment = Alignment.CenterVertically) { Ic(if (x.audio) Lu.Clock else Lu.BookOpen, null, pal.text2, 14.dp); Text(length ?: "Length not given", Modifier.padding(start = 5.dp), style = T.body) }
    x.rated?.let { r -> Row(verticalAlignment = Alignment.CenterVertically) { Ic(Lu.Star, null, pal.star, 14.dp); Text(r, Modifier.padding(start = 5.dp).semantics { contentDescription = "Rated $r, out of 5" }, style = T.body) } }
}

/** [alone]: a title of its own among others. For the versions of one book a line above them says what is there already. */
@Composable
private fun EditionRow(x: Edition, asked: Boolean, alone: Boolean, onClick: () -> Unit) = Column(Modifier.bleed().fillMaxWidth()) {
    Row(Modifier.testTag("edition").fillMaxWidth().clickable(onClickLabel = "See details", role = Role.Button, onClick = onClick).padding(16.dp, 14.dp)) {
        RemoteCover(x.cover, "", null, if (x.audio) Modifier.size(80.dp) else Modifier.size(72.dp, 108.dp))
        Column(Modifier.weight(1f).padding(start = 14.dp), Arrangement.spacedBy(4.dp)) {
            Text(x.title, style = T.bookTitle.copy(fontSize = 18.sp, lineHeight = 24.sp), maxLines = 3, overflow = TextOverflow.Ellipsis)
            x.subtitle?.let { Text(it, style = T.small, color = pal.text2, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            Text(x.byAuthor, style = T.body, color = pal.text2, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (x.audio) Text(x.readBy, style = if (x.narrators.isEmpty()) T.body else T.rowBold, maxLines = 3, overflow = TextOverflow.Ellipsis)
            // Right after the reader, so that it is in sight as soon as the reader is.
            LengthAndRating(x)
            Text(x.made, style = T.body, maxLines = 2, overflow = TextOverflow.Ellipsis)
            EditionMarks(x)
            when { asked -> Known(Lu.Check, "The version you asked for", pal.accent); !alone -> {}; x.inLibrary != null -> Known(Lu.Library, "In your library", pal.good); x.ordered != null -> Known(Lu.Inbox, "Already asked for", pal.accent) }
        }
    }
    Line()
}
@Composable private fun Known(icon: ImageVector, text: String, color: Color) = Row(verticalAlignment = Alignment.CenterVertically) { Ic(icon, null, color, 14.dp); Text(text, Modifier.padding(start = 6.dp), style = T.body.copy(fontWeight = FontWeight.Medium), color = color) }

/** With large letters two things side by side break in the middle of words. */
@Composable fun largeText(): Boolean = LocalDensity.current.fontScale > 1.3f

/** Name at the left, value at the right, as long as it needs to be. */
@Composable
fun Facts(rows: List<Pair<String, String?>>) = Rows { val large = largeText()
    rows.filter { !it.second.isNullOrBlank() }.forEachIndexed { i, (k, v) -> if (i > 0) Line()
        if (large) Column(Modifier.fillMaxWidth().semantics(true) {}.padding(16.dp, 11.dp)) { Text(k, style = T.small, color = pal.text2); Text(v!!, style = T.body) }
        else Row(Modifier.fillMaxWidth().semantics(true) {}.padding(16.dp, 11.dp)) { Text(k, Modifier.width(128.dp), style = T.small, color = pal.text2); Text(v!!, Modifier.weight(1f), style = T.body) } } }

/** Two answers to one question: beside each other, or one above the other when letters are large. */
@Composable
fun TwoAnswers(yes: @Composable (Modifier) -> Unit, no: @Composable (Modifier) -> Unit) = if (largeText()) Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) { yes(Modifier.fillMaxWidth()); no(Modifier.fillMaxWidth()) } else Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { no(Modifier.weight(1f)); yes(Modifier.weight(1f)) }

/** Looks again now and then, but only while somebody looks at the page. It makes up for a live update that did not arrive. */
@Composable
fun Again(every: Long, on: Boolean = true, what: () -> Unit) { val life = LocalLifecycleOwner.current; val run by rememberUpdatedState(what); LaunchedEffect(every, on, life) { if (on) life.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { while (true) { delay(every); run() } } } }

@Composable
private fun EditionSheet(m: EditionsModel, x: Edition, onClose: () -> Unit) {
    val nav = LocalNav.current; var busy by remember { mutableStateOf(false) }; var problem by remember { mutableStateOf<String?>(null) }; var other by remember { mutableStateOf<Int?>(null) }; var libraries by remember { mutableStateOf<List<J>?>(null) }
    fun show(id: Int) { onClose(); if (m.change?.id == id) nav.back() else nav.replace(orderScreen(id)) }
    fun send(replace: Boolean, library: Int? = null) { busy = true; problem = null; libraries = null; m.e.scope.launch {
        try { val o = Orders.order(x, replace || m.change != null, library); Bus.send(Event.Requests); onClose(); if (m.change?.id == o.id) nav.back() else nav.replace(orderScreen(o.id, o)) }
        catch (e: CancellationException) { throw e } catch (e: Exception) { if (e.orderCode() == "ALREADY_ORDERED") other = e.orderId() ?: x.ordered ?: 0 else { if (e.needsLibrary() && library == null) libraries = runCatching { Books.libraries() }.getOrNull()?.takeIf { it.isNotEmpty() }; if (libraries == null) problem = e.say() } }
        busy = false
    } }
    Sheet(onClose, if (x.audio) "Audiobook" else "Ebook", right = { c -> TextBtn("Close", onClick = c) }, tall = true, footer = { Column(Modifier.fillMaxWidth().background(pal.sheet).padding(16.dp, 10.dp)) {
        problem?.let { Text(it, Modifier.padding(bottom = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = pal.warn) }
        val id = other
        if (id == null) PrimaryBtn("Get this version", Modifier.fillMaxWidth(), Lu.Download, busy = busy) { send(false) }
        else { Text("You already asked for another version of this book.", Modifier.padding(bottom = 10.dp).semantics { liveRegion = LiveRegionMode.Polite }); TwoAnswers({ PrimaryBtn("Change to this version", it, height = 48.dp, busy = busy) { send(true) } }, { QuietBtn("Keep the other", it, enabled = !busy) { if (id > 0) show(id) else onClose() } }) }
    } }) { _ ->
        Row { RemoteCover(x.cover, "", null, if (x.audio) Modifier.size(104.dp) else Modifier.size(92.dp, 138.dp)); Column(Modifier.weight(1f).padding(start = 16.dp), Arrangement.spacedBy(5.dp)) { Text(x.title, style = T.bookTitle.copy(fontSize = 21.sp, lineHeight = 28.sp)); x.subtitle?.let { Text(it, style = T.small, color = pal.text2) }; Text(people(x.authors, 8) ?: "Unknown author", color = pal.text2) } }
        if (x.audio || x.language != null) { Gap(); EditionMarks(x) }
        x.inLibrary?.let { b -> Gap(); Notice(if (x.audio) "This audiobook is in your library." else "This ebook is in your library.", Lu.Library, action = "Open") { onClose(); nav.open(bookScreen(b, null)) } } ?: x.ordered?.takeIf { it != m.change?.id }?.let { o -> Gap(); Notice("You already asked for this book.", Lu.Inbox, action = "Show") { show(o) } }
        Gap(); Facts(facts(x))
        Text("The server looks for a download that fits and asks you before it gets it.", Modifier.padding(top = 14.dp), style = T.small, color = pal.text2)
        x.description?.let { d -> SectionTitle("Description"); Text(plain(d), color = pal.text2) }
    }
    libraries?.let { l -> Sheet({ libraries = null }, "Which library is it for?", right = { c -> TextBtn("Cancel", onClick = c) }) { Rows { l.forEachIndexed { i, b -> if (i > 0) Line(); LinkRow(b.str("name")) { send(other != null, b.int("id")) } } } } }
}

/** Everything a catalogue says about a version, in the order in which people choose. */
fun facts(x: Edition): List<Pair<String, String?>> = listOfNotNull(
    if (x.audio) "Read by" to (people(x.narrators, 12) ?: "Not given") else null, if (x.audio) "Recording" to (recordingName(x.recording) ?: "Not said if unabridged") else null, if (x.audio) "Length" to (lasts(x.seconds) ?: "Not given") else null,
    "Publisher" to (x.publisher ?: "Not given"), "Published" to (localDay(x.date)?.takeIf { it.dayOfYear > 1 }?.monthDayYear() ?: x.year?.toString() ?: "Not given"), "Language" to (languageName(x.language) ?: "Not given"), "Rating" to (x.rated ?: "None yet"),
    "Series" to x.series?.let { it + (x.seriesIndex?.let { n -> ", $n" } ?: "") }, "Pages" to x.pages?.takeIf { it > 0 }?.toString(), "ISBN" to x.isbn, "Listed by" to x.providerLabel.ifBlank { null })

/** The way out of a search that found nothing, or not the right thing. */
@Composable
fun FindToDownload(q: String, strong: Boolean, onGo: () -> Unit = {}) {
    val nav = LocalNav.current; val t = q.trim(); if (t.isEmpty() || !canOrder()) return
    val name = "Find “${if (t.length > 40) t.take(38) + "…" else t}” to download"; val go = { onGo(); nav.inDownloads(editionsScreen(t)) }
    if (strong) PrimaryBtn(name, Modifier.fillMaxWidth(), Lu.Download, onClick = go) else QuietBtn(name, Modifier.padding(top = 18.dp).fillMaxWidth(), Lu.Download, onClick = go)
}
