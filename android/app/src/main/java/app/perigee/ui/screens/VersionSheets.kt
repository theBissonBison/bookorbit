package app.perigee.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.perigee.audio.Player
import app.perigee.core.AppScope
import app.perigee.core.Toasts
import app.perigee.core.ago
import app.perigee.core.count
import app.perigee.core.percent
import app.perigee.core.say
import app.perigee.data.Book
import app.perigee.data.Version
import app.perigee.data.Versions
import app.perigee.ui.*
import app.perigee.ui.kit.*
import app.perigee.ui.theme.T
import app.perigee.ui.theme.pal
import app.perigee.work.Downloads
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Under the title of a book with several recordings: which one this is, and the way to the others. */
@Composable
fun VersionRow(b: Book, onOpen: () -> Unit) {
    val g = Versions.groups.nowState()[b.id] ?: return; app.perigee.core.Prefs.versions.now()
    val label by androidx.compose.runtime.produceState(remember(b) { short(b) }, g) { runCatching { Versions.list(b.id) }.getOrNull()?.firstOrNull { it.id == b.id }?.let { value = it.label } }
    Row(
        Modifier.testTag("version").padding(top = 8.dp).widthIn(max = 420.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(pal.quiet.copy(alpha = .7f)).clickable(role = Role.Button, onClickLabel = "Choose another version", onClick = onOpen).heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 9.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Ic(Lu.Layers2, null, pal.text2, 20.dp)
        Column(Modifier.weight(1f)) { Text(label, style = T.rowBold, maxLines = 2, overflow = TextOverflow.Ellipsis); Text("${g.ids.size} versions", style = T.small, color = pal.text2) }
        Ic(Lu.ChevronsUpDown, null, pal.accent, 19.dp)
    }
}
private fun short(b: Book) = app.perigee.data.versionLabel(null, b.narrators, b.raw.let { r -> (r["title"] as? kotlinx.serialization.json.JsonPrimitive)?.content } ?: b.title, null, null)

/** Asks which recording is meant. With [play] the one that is chosen starts at once. */
@Composable
fun VersionSheet(book: Book, play: Boolean, onClose: () -> Unit) {
    val nav = LocalNav.current; val scope = rememberCoroutineScope(); val g = Versions.groups.nowState()[book.id]; app.perigee.core.Prefs.versions.now()
    var list by remember { mutableStateOf<List<Version>?>(null) }; var problem by remember { mutableStateOf<String?>(null) }; var turn by remember { mutableIntStateOf(0) }; var add by remember { mutableStateOf(false) }; var part by remember { mutableStateOf<Version?>(null) }
    LaunchedEffect(g, turn) { problem = null; try { list = Versions.list(book.id) } catch (x: CancellationException) { throw x } catch (x: Exception) { problem = x.say() } }
    Sheet(onClose, if (play) "Which version?" else "Versions", book.title, tall = (list?.size ?: 0) > 5) { close ->
        val l = list
        when {
            l == null && problem != null -> Failed(problem!!) { turn++ }
            l == null -> Loading()
            else -> {
                val on = g?.let { Versions.chosen(it.ids) } ?: if (play) null else l.filter { it.started }.maxByOrNull { it.heardAt ?: java.time.Instant.EPOCH }?.id ?: book.id
                Rows { l.forEachIndexed { i, v -> if (i > 0) Line(); VersionLine(v, v.id == on, if (Versions.mayLink && l.size > 1) ({ part = v }) else null) { use(nav, v, l.map { it.id }, play); close() } } }
                Footnote("Each version keeps its own place, bookmarks and download.")
            }
        }
        if (Versions.mayLink && !play && (g?.ids?.size ?: 1) < 10) { Gap(10.dp); Rows { ActionRow("Add a version", Lu.Plus, accent = true) { add = true } } }
    }
    if (add) JoinSheet(book) { add = false }
    part?.let { v -> Confirm("Another book?", "“${v.label}” gets its own place in your library again. Nothing is deleted.", "Take it out", danger = false, onClose = { part = null }) { AppScope.launch { try { Versions.separate(v.id); Toasts.show("Taken out") } catch (x: CancellationException) { throw x } catch (x: Exception) { Toasts.show(x.say()) } }; scope.launch { if (l(list) <= 2) onClose() } } }
}
private fun l(list: List<Version>?) = list?.size ?: 0

/** From now on this version is the book: in the player at once, and on its page and in the lists as soon as they hear of it. */
private fun use(nav: Nav, v: Version, all: List<Int>, play: Boolean) {
    Versions.choose(v.id)
    val loaded = Player.book?.id
    if (loaded != null && loaded != v.id && loaded in all && !play) { if (Player.playing || nav.player) Player.open(v.id, play = Player.playing) else Player.close() }
    if (play) { app.perigee.data.used(v.book, true); Player.open(v.id); nav.player = true }
}

@Composable
private fun VersionLine(v: Version, on: Boolean, onPart: (() -> Unit)?, onClick: () -> Unit) = Row(
    Modifier.testTag("version-${v.id}").fillMaxWidth().clickable(role = Role.RadioButton, onClick = onClick).semantics(true) { stateDescription = if (on) "Selected" else "" }.padding(start = 16.dp, top = 11.dp, bottom = 11.dp, end = if (onPart != null) 4.dp else 16.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Thumb(v.book, 48.dp)
    Column(Modifier.weight(1f).padding(horizontal = 14.dp), Arrangement.spacedBy(2.dp)) {
        Text(v.label, style = T.rowBold, maxLines = 3, overflow = TextOverflow.Ellipsis)
        if (v.facts.isNotEmpty()) Text(v.facts, style = T.small, color = pal.text2)
        val said = listOfNotNull(if (v.finished) "Finished" else v.progress?.takeIf { it > 0 }?.let { "${percent(it)} heard" }, v.heardAt?.let { ago(it.toEpochMilli()) }, if (Downloads.all.nowState()[v.id]?.stored == true) "On this phone" else null)
        if (said.isNotEmpty()) Text(said.joinToString(" · "), style = T.small, color = pal.accent)
    }
    if (on) Ic(Lu.Check, null, pal.accent, 22.dp)
    if (onPart != null) MenuBtn(Lu.EllipsisVertical, "Actions for ${v.label}", listOf(block(Item("Not the same book", Lu.Split) { onPart() })))
}

/** For recordings whose titles are too different for the app to see that they are one book. */
@Composable
fun JoinSheet(book: Book, onClose: () -> Unit) {
    var q by remember { mutableStateOf("") }; var all by remember { mutableStateOf<List<Book>?>(null) }; var problem by remember { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf<Int?>(null) }; var turn by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope(); val mine = Versions.of(book.id)?.ids ?: setOf(book.id)
    LaunchedEffect(turn) { problem = null; try { all = Versions.audiobooks().filter { it.id !in mine } } catch (x: CancellationException) { throw x } catch (x: Exception) { problem = x.say() } }
    Sheet(onClose, "Add a version", "The same book as ${book.title}", tall = true) { close ->
        SearchBox(q, { q = it }, "Search your audiobooks"); Gap()
        val l = all?.filter { b -> q.isBlank() || q.trim().split(' ').all { w -> "${b.title} ${b.author} ${b.narrators.joinToString(" ")}".contains(w, true) } }?.sortedByDescending { b -> b.authors.any { it in book.authors } }
        when {
            problem != null -> Failed(problem!!) { turn++ }
            l == null -> Loading()
            l.isEmpty() -> Empty(Lu.Search, "No audiobook matches")
            else -> Rows { l.take(60).forEachIndexed { i, b -> if (i > 0) Line(); Row(
                Modifier.fillMaxWidth().clickable(busy == null, role = Role.Button) { busy = b.id; scope.launch { try { Versions.join(book.id, b.id); Toasts.show("Added as a version"); close() } catch (x: CancellationException) { throw x } catch (x: Exception) { Toasts.show(x.say()) } finally { busy = null } } }.padding(16.dp, 10.dp), verticalAlignment = Alignment.CenterVertically,
            ) { Thumb(b, 44.dp); Column(Modifier.weight(1f).padding(start = 14.dp)) { Text(b.title, style = T.rowBold, maxLines = 2, overflow = TextOverflow.Ellipsis); Text(listOfNotNull(b.author, b.narrators.firstOrNull()?.let { "Read by $it" }).joinToString(" · "), style = T.small, color = pal.text2, maxLines = 2, overflow = TextOverflow.Ellipsis) }; if (busy == b.id) Ic(Lu.Hourglass, "Adding", pal.accent, 19.dp) } } }
        }
        if (l != null && l.size > 60) Footnote("${count(l.size - 60, "more")} below. Search to find them.")
    }
}
