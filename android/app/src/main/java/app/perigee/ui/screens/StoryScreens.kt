package app.perigee.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import app.perigee.ui.kit.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.perigee.core.Prefs
import app.perigee.core.Toasts
import app.perigee.core.count
import app.perigee.core.jo
import app.perigee.core.say
import app.perigee.core.s
import app.perigee.core.str
import app.perigee.core.toggle
import app.perigee.net.Session
import app.perigee.reader.*
import app.perigee.ui.Lu
import app.perigee.ui.kit.*
import app.perigee.ui.theme.T
import app.perigee.ui.theme.pal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

fun helpOn(): Boolean = Help.on

// Reading help

/** Asks once before the first passage leaves the phone. */
@Composable
fun Consent(onCancel: () -> Unit, onYes: () -> Unit) = AppDialog(onCancel) {
    Text("Send book passages to your server?", style = T.rowBold)
    Text("Passages from the pages you've read go to your server's AI, which writes the answers. Pages you haven't read yet are never sent.", Modifier.padding(top = 10.dp, bottom = 16.dp), color = pal.text2)
    Row(Modifier.fillMaxWidth(), Arrangement.End) { TextBtn("Cancel", color = pal.text2, onClick = onCancel); TextBtn("Send passages") { app.perigee.core.AppScope.launch { withContext(Dispatchers.IO) { app.perigee.core.Db.put("helpConsent", "yes") } }; onYes() } }
}

/** An answer that appears as it is written. */
@Composable
fun Answer(key: Any, make: () -> Flow<String>) {
    var text by remember(key) { mutableStateOf("") }
    var busy by remember(key) { mutableStateOf(true) }
    var problem by remember(key) { mutableStateOf<String?>(null) }
    var turn by remember(key) { mutableIntStateOf(0) }
    LaunchedEffect(key, turn) { busy = true; problem = null; try { make().collect { text = it }; if (text.isBlank()) problem = "No answer came back." } catch (e: CancellationException) { throw e } catch (e: Exception) { problem = e.say() }; busy = false }
    Column(Modifier.fillMaxWidth()) {
        if (text.isNotBlank()) Text(text, style = T.body.copy(fontSize = 16.sp, lineHeight = 24.sp))
        if (busy && text.isBlank()) Loading("Reading what you've read")
        problem?.let { Notice(it, Lu.CircleAlert, action = "Try again", onAction = { turn++ }) }
    }
}

/** @param kind "term" for selected words, "recap", or "question:…" */
@Composable
fun ReadingHelpSheet(m: EbookModel, kind: String, s: Selected?, onClose: () -> Unit) {
    var ok by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(Unit) { ok = withContext(Dispatchers.IO) { app.perigee.core.Db.get("helpConsent") } != null }
    if (ok == false) return Consent(onClose) { ok = true }
    if (ok == null) return
    when {
        kind == "recap" -> Sheet(onClose, "Previously in ${m.book.title}", tall = true, footer = { Box(Modifier.padding(16.dp)) { PrimaryBtn("Continue reading", Modifier.fillMaxWidth(), Lu.BookOpen, onClick = onClose) } }) {
            SectionTitle("The story so far"); Answer("note") { Help.ask(m, "recap-note") }
            SectionTitle("Where you stopped"); Answer("stop") { Help.ask(m, "recap-stop") }
        }
        kind.startsWith("question:") -> { val q = kind.removePrefix("question:"); var careful by remember { mutableStateOf(false) }; Sheet(onClose, "Ask the Book", m.book.title, tall = true) { Text(q, style = T.section); Gap(); Answer(careful) { Help.ask(m, "question", question = q, careful = careful) }; if (Help.careful && !careful) TextBtn("Ask more carefully", icon = Lu.Sparkles) { careful = true }; Footnote("Only the pages you've read were used.") } }
        else -> {
            val term = s?.text.orEmpty()
            var scope by remember { mutableStateOf("book") }
            var careful by remember { mutableStateOf(false) }
            Sheet(onClose, if (term.length > 40) "Explain" else term, m.book.title, tall = true) {
                Segmented(listOf(Seg("book", "Book"), Seg("chapter", "This chapter")), scope) { scope = it }; Gap(16.dp)
                if (term.length > 40) { Card(pad = PaddingValues(14.dp)) { Text(term, style = T.body.copy(fontFamily = FontFamily.Serif), maxLines = 6) }; Gap() }
                val about = remember(term) { if (term.length <= 120) emptyList() else Names.find(listOf(term, term, term)).map { it.first } }
                Answer(scope to careful) { if (term.length <= 120) Help.ask(m, "term", term = term, scope = scope, careful = careful) else Help.ask(m, "question", question = "What does this passage mean: ${term.take(230)}", scope = scope, careful = careful, about = about) }
                Gap(); if (Help.careful && !careful) OutlineBtn("Ask more carefully", Modifier.fillMaxWidth(), Lu.Sparkles) { careful = true }
                Footnote("Written by your server's AI from the pages you've read.")
            }
        }
    }
}

// Constellations

private val TABS = listOf("person" to "People", "place" to "Places", "term" to "Terms")
private val SORTS_STORY = listOf("mentions" to "Most mentioned", "first" to "Order of appearance", "name" to "Name", "recent" to "Recently mentioned")
private val KINDS = listOf("character" to "Person", "place" to "Place", "group" to "Group", "event" to "Event", "object" to "Object", "idea" to "Idea")

@Composable
fun ConstellationsSheet(m: EbookModel, onClose: () -> Unit, onAsk: (String) -> Unit) {
    val st = m.story
    var q by remember { mutableStateOf("") }
    var ask by remember { mutableStateOf("") }
    var tab by remember { mutableStateOf("person") }
    var show by remember { mutableStateOf("all") }
    val sort = Prefs.storySort.now(); val marked = Prefs.storyMark.now()
    var open by remember { mutableStateOf<String?>(null) }
    var map by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf(false) }
    var add by remember { mutableStateOf(false) }
    var hidden by remember { mutableStateOf(false) }
    var spoil by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { m.sitting.touch(); st.open() }
    val shown = st.stars.filter { !it.hidden }
    val page = st.here
    fun onPage(s: Star) = page != null && s.mentions.any { it.at >= page.first && it.at < page.second }
    fun inChapter(s: Star) = page != null && s.mentions.any { it.at.section == page.first.section }
    Sheet(onClose, "Constellations", m.book.title, tall = true, scroll = false, left = { Row { IconBtn(Lu.Waypoints, "Star map", shown.size > 1) { map = true }; IconBtn(Lu.Info, "About these names") { info = true } } }) {
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            SearchBox(q, { q = it }, "Search names", Modifier.weight(1f), outlined = true)
            MenuBtn(Lu.Ellipsis, "More", listOf(
                Block(SORTS_STORY.map { (id, n) -> Item(n, checked = sort == id) { Prefs.storySort.value = id } }, "Sort"), Block(listOf("all" to "Everything so far", "chapter" to "This chapter", "page" to "This page").map { (id, n) -> Item(n, checked = show == id) { show = id } }, "Show"),
                block(Item("Mark names on the page", toggle = marked) { Prefs.storyMark.toggle(); st.mark(Prefs.storyMark.value) }, Item(if (st.whole) "Only pages read" else "Show the whole book", if (st.whole) Lu.EyeOff else Lu.Eye) { if (st.whole) { st.whole = false; st.rebuild() } else spoil = true }),
                block(Item("Add a missing name", Lu.Plus) { add = true }, Item("Hidden names", Lu.EyeOff, st.stars.count { it.hidden }.takeIf { it > 0 }?.toString()) { hidden = true }),
            ), width = 250)
        }
        if (st.busy && shown.isEmpty()) { Loading("Reading the pages you've read"); Bar(st.progress); return@Sheet }
        if (st.error != null && shown.isEmpty()) { Failed(st.error!!) { st.open() }; return@Sheet }
        if (shown.isEmpty()) { Empty(Lu.Star, "No story guide for this book yet", "Names show up here as you read. Someone who may build story guides can add one from the book's page."); return@Sheet }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 26.dp)) {
            item {
                if (Help.on) Row(Modifier.fillMaxWidth().padding(bottom = 8.dp).border(1.dp, pal.line, Pill).padding(start = 18.dp), verticalAlignment = Alignment.CenterVertically) { Input(ask, { ask = it }, "Ask about the story so far", Modifier.weight(1f).padding(vertical = 15.dp), onAction = { if (ask.isNotBlank()) onAsk(ask.trim()) }); IconBtn(Lu.ArrowUp, "Ask", ask.isNotBlank(), tint = pal.accent) { onAsk(ask.trim()) } }
                shown.filter(::onPage).takeIf { it.isNotEmpty() }?.let { on -> GroupLabel("On this page"); Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) { on.forEach { s -> Chip(s.name, icon = kindIcon(s.kind)) { open = s.key } } } }
                st.summary?.let { GroupLabel("The story so far"); Card(pad = PaddingValues(15.dp)) { Text(it) } }
                Gap(14.dp); Segmented(TABS.map { (id, n) -> Seg(id, n, count = shown.count { it.tab == id }) }, tab) { tab = it }; Gap(8.dp)
            }
            val list = shown.filter { it.tab == tab && (q.isBlank() || it.names.any { n -> n.contains(q, true) } || it.name.contains(q, true)) && (show == "all" || show == "chapter" && inChapter(it) || show == "page" && onPage(it)) }
                .let { l -> when (sort) { "first" -> l.sortedBy { it.first ?: Spot(Int.MAX_VALUE, 0) }; "name" -> l.sortedBy { it.name.lowercase() }; "recent" -> l.sortedByDescending { it.last ?: Spot(-1, 0) }; else -> l.sortedByDescending { it.mentions.size } } }.sortedByDescending { it.pinned }
            if (list.isEmpty()) item { Text("Nothing here yet.", Modifier.padding(20.dp), color = pal.text2) }
            items(list, { it.key }) { s -> CardRow(s.name, s.line, if (s.pinned) Lu.Pin else kindIcon(s.kind), if (s.mentions.isEmpty()) null else "${s.mentions.size}×", onClick = { open = s.key }) { Ic(Lu.ChevronRight, null, pal.text2, 18.dp, Modifier.padding(start = 6.dp).size(18.dp)) }; Line(50.dp) }
            item { Footnote(if (st.whole) "Shows the whole book, also what you haven't read." else "Only what has happened up to the furthest page you've read.") }
        }
    }
    open?.let { k -> st.stars.firstOrNull { it.key == k }?.let { StarSheet(m, it, { open = null }, { open = it }, onAsk) { onClose() } } }
    if (map) StarMap(m, { map = false }) { open = it }
    if (info) Sheet({ info = false }, "About these names") { Text(if (st.guided) "These names come from a story guide that your server's AI built for this book. Nothing is shown before the page where the book tells it." else "These names were found in the text on this phone. Nothing was sent anywhere. A story guide on the server adds descriptions and how people are tied to each other.", Modifier.padding(6.dp)); Gap(); if (Session.full) Footnote("Your own changes are kept with your account.") }
    if (add) AddName(st) { add = false }
    if (hidden) Sheet({ hidden = false }, "Hidden names") { val h = st.stars.filter { it.hidden }; if (h.isEmpty()) Text("No names are hidden.", Modifier.padding(12.dp), color = pal.text2) else Card { h.forEachIndexed { i, s -> if (i > 0) Line(); CardRow(s.name, null, kindIcon(s.kind)) { TextBtn("Show") { st.edits.filter { it.kind == "hide" && it.data.str("key") == s.key }.forEach { st.undo(it) } } } } } }
    if (spoil) Confirm("Show the whole book?", "This gives away names and events you haven't read yet.", "Show it", onClose = { spoil = false }) { st.whole = true; st.rebuild() }
}

fun kindIcon(k: String) = when (k) { "place" -> Lu.MapPin; "group" -> Lu.Users; "event" -> Lu.Calendar; "object" -> Lu.Gem; "idea" -> Lu.Lightbulb; else -> Lu.UserRound }

@Composable
private fun AddName(st: Story, onClose: () -> Unit) {
    var name by remember { mutableStateOf("") }; var kind by remember { mutableStateOf("character") }
    Sheet(onClose, "Add a missing name", left = { c -> TextBtn("Cancel", onClick = c) }, right = { c -> SheetAction("Add", name.isNotBlank()) { st.edit("add", jo("name" to name.trim(), "kind" to kind)); c() } }) { Card { LabeledInput("Name", name, { name = it }, "As the book writes it", single = true) }; GroupLabel("Kind"); Chips { KINDS.forEach { (id, n) -> Chip(n, kind == id, kindIcon(id)) { kind = id } } } }
}

@Composable
private fun StarSheet(m: EbookModel, s: Star, onClose: () -> Unit, onOpen: (String) -> Unit, onAsk: (String) -> Unit, onGo: () -> Unit) {
    val st = m.story; val scope = rememberCoroutineScope()
    var dialog by remember { mutableStateOf<String?>(null) }
    var describe by remember { mutableStateOf(Help.on && Prefs.autoDescribe.value) }
    var note by remember(s.key) { mutableStateOf(s.note.orEmpty()) }
    var consent by remember { mutableStateOf(false) }
    val all = Session.can("library_generate_story_guide") && st.guided
    fun mine(kind: String) = { e: Edit -> e.kind == kind && e.data.str("key") == s.key }
    fun go(n: Mention) { m.goText(n.at, n.length); m.controls = false; onClose(); onGo() }
    Sheet(onClose, s.name, KINDS.firstOrNull { it.first == s.kind }?.second, tall = true, left = {
        MenuBtn(Lu.Ellipsis, "Actions for ${s.name}", listOfNotNull(
            block(Item(if (s.pinned) "Unpin" else "Pin to top", Lu.Pin) { if (s.pinned) st.edits.filter(mine("pin")).forEach { st.undo(it) } else st.edit("pin", jo("key" to s.key), mine("pin")) }, Item("Rename", Lu.Pencil) { dialog = "rename" }, Item("Kind", kindIcon(s.kind)) { dialog = "kind" }),
            block(Item("Same as…", Lu.Merge) { dialog = "same" }, if (s.names.size > 1) Item("Not the same as…", Lu.Split) { dialog = "split" } else null), block(Item(if (s.line == null) "Write a description" else "Edit description", Lu.FilePen) { dialog = "line" }, if (s.line != null) Item("Hide description", Lu.EyeOff) { st.edit("line-hide", jo("key" to s.key), mine("line-hide")) } else null, Item("Add a tie", Lu.Link) { dialog = "tie" }),
            if (all) block(Item("For everyone…", Lu.Users) { dialog = "everyone" }) else null, block(Item("Hide", Lu.EyeOff, danger = true) { st.edit("hide", jo("key" to s.key), mine("hide")); onClose() }),
        ), width = 230)
    }) {
        if (s.names.size > 1) Text("Also: " + s.names.filter { it != s.name }.joinToString(", "), color = pal.text2)
        (s.profile ?: s.line)?.let { SectionTitle("So far"); Text(it, style = T.body.copy(fontSize = 16.sp, lineHeight = 24.sp)) }
        if (Help.on) { if (describe) { SectionTitle("Described by AI"); Answer(s.key) { Help.ask(m, "description", term = s.name, about = s.names) } } else Row { TextBtn("Describe", icon = Lu.Sparkles) { scope.launch { if (withContext(Dispatchers.IO) { app.perigee.core.Db.get("helpConsent") } == null) consent = true else describe = true } }; TextBtn("Ask about this chapter") { onAsk("What does ${s.name} do in this chapter?") } } }
        val ties = st.ties.filter { it.a == s.key || it.b == s.key }
        if (ties.isNotEmpty()) { SectionTitle("Ties"); Card { ties.forEachIndexed { i, t -> val other = st.stars.firstOrNull { it.key == if (t.a == s.key) t.b else t.a } ?: return@forEachIndexed; if (i > 0) Line(); CardRow(other.name, TIE_TYPES.firstOrNull { it.type == t.type }.let { if (t.a == s.key) it?.label ?: t.label else it?.back ?: t.label }.replaceFirstChar(Char::uppercase), kindIcon(other.kind), onClick = { onOpen(other.key) }) { IconBtn(Lu.X, "Remove this tie", tint = pal.text2, size = 17.dp) { if (t.mine != null) st.edits.firstOrNull { it.id == t.mine }?.let { st.undo(it) } else st.edit("tie-hide", jo("tie" to t.key)) } } } } }
        if (s.mentions.isNotEmpty()) {
            SectionTitle("Where it comes up") { CountText(count(s.mentions.size, "mention")) }
            val bars = remember(s) { IntArray(32).also { b -> s.mentions.forEach { b[(st.along(it.at) * 31.99f).toInt()]++ } } }; val c = pal.accent; val top = bars.max().coerceAtLeast(1)
            Canvas(Modifier.fillMaxWidth().height(58.dp)) { val w = size.width / 32; bars.forEachIndexed { i, n -> val h = size.height * n / top; drawRoundRect(c.copy(alpha = if (n == 0) .15f else .9f), Offset(i * w + 1, size.height - h.coerceAtLeast(2f)), Size(w - 2, h.coerceAtLeast(2f)), androidx.compose.ui.geometry.CornerRadius(4f)) } }
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Text("Start", style = T.tiny, color = pal.text2); Text(if (st.whole) "End" else "Where you are", style = T.tiny, color = pal.text2) }
            Gap(); Card {
                val busiest = s.mentions.groupBy { it.at.section }.maxBy { it.value.size }.value.first()
                listOf("First seen" to s.mentions.first(), "Busiest" to busiest, "Latest" to s.mentions.last()).forEachIndexed { i, (n, x) -> if (i > 0) Line(); CardRow(n, st.chapter(x.at), onClick = { go(x) }) { Ic(Lu.ChevronRight, null, pal.text2, 18.dp) } }
            }
            var more by remember { mutableIntStateOf(3) }
            GroupLabel("Passages"); s.mentions.take(more).forEach { x -> val (a, b, e) = st.around(x); Card(Modifier.padding(bottom = 8.dp).clickable { go(x) }, PaddingValues(13.dp)) { Text(buildAnnotatedString { append("…$a"); withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = pal.accent)) { append(b) }; append("$e…") }, style = T.small); Text(st.chapter(x.at), Modifier.padding(top = 5.dp), style = T.tiny, color = pal.text2) } }
            if (more < s.mentions.size) TextBtn("More passages") { more += 10 }
            val with = remember(st.stars, s.key) { st.company().filter { s.key in listOf(it.key.first, it.key.second) }.toList().sortedByDescending { it.second }.take(8).mapNotNull { (p, n) -> st.stars.firstOrNull { it.key == if (p.first == s.key) p.second else p.first }?.let { it to n } } }
            if (with.isNotEmpty()) { GroupLabel("Often with"); Chips { with.forEach { (o, n) -> Chip("${o.name} · $n", icon = kindIcon(o.kind)) { onOpen(o.key) } } } }
        }
        GroupLabel("Your note"); TextArea(note, { note = it }, "Only you see this", lines = 2)
        if (note.trim() != s.note.orEmpty()) Row(Modifier.fillMaxWidth(), Arrangement.End) { TextBtn("Save note") { if (note.isBlank()) st.edits.filter(mine("note")).forEach { st.undo(it) } else st.edit("note", jo("key" to s.key, "text" to note.trim().take(1500)), mine("note")) } }
    }
    when (dialog) {
        "rename" -> AskText("Rename", s.name, "Name", onClose = { dialog = null }) { st.edit("rename", jo("key" to s.key, "name" to it), mine("rename")) }
        "line" -> AskText("Description", s.line.orEmpty(), "Who or what is it?", onClose = { dialog = null }, long = true) { st.edits.filter(mine("line-hide")).forEach { e -> st.undo(e) }; st.edit("line", jo("key" to s.key, "text" to it.take(500)), mine("line")) }
        "kind" -> Sheet({ dialog = null }, "Kind") { c -> Card { KINDS.forEachIndexed { i, (id, n) -> if (i > 0) Line(); CheckRow(n, s.kind == id, icon = kindIcon(id)) { st.edit("kind", jo("key" to s.key, "kind" to id), mine("kind")); c() } } } }
        "split" -> Sheet({ dialog = null }, "Not the same as…") { c -> Text("Pick the name that belongs to somebody else.", Modifier.padding(6.dp), color = pal.text2); Card { s.names.filter { it != s.name }.forEachIndexed { i, n -> if (i > 0) Line(); CardRow(n, onClick = { st.edit("split", jo("key" to s.key, "name" to n)); c() }) } } }
        "same" -> PickStar(st, s, "Same as…", { dialog = null }) { o -> st.edit("merge", jo("key" to s.key, "into" to o.key)); dialog = null; onClose() }
        "tie" -> { var with by remember { mutableStateOf<Star?>(null) }; val o = with; if (o == null) PickStar(st, s, "Add a tie", { dialog = null }) { with = it } else Sheet({ dialog = null }, "${s.name} is…", tall = true) { c -> TIE_GROUPS.forEach { (g, n) -> GroupLabel(n); Card { TIE_TYPES.filter { it.group == g }.forEachIndexed { i, t -> if (i > 0) Line(); CardRow("${t.label} ${o.name}", onClick = { st.edit("tie", jo("a" to s.key, "b" to o.key, "type" to t.type)); c() }) } } } } }
        "everyone" -> Sheet({ dialog = null }, "For everyone") { c ->
            fun send(kind: String, data: app.perigee.core.J) { scope.launch { try { st.fix(kind, s, data) } catch (e: Exception) { Toasts.show(e.say()) } }; c() }
            var ask by remember { mutableStateOf<String?>(null) }
            Text("Changes the story guide for every reader on this server.", Modifier.padding(6.dp), color = pal.text2)
            Card { CardRow("Rename", s.name, Lu.Pencil, onClick = { ask = "rename" }); Line(); CardRow("Change the description", s.line, Lu.FilePen, onClick = { ask = "line" }); Line(); KINDS.filter { it.first != s.kind }.take(3).forEach { (id, n) -> CardRow("Make it a ${n.lowercase()}", icon = kindIcon(id), onClick = { send("guide-kind", jo("kind" to id)) }); Line() }; ActionRow("Hide for everyone", Lu.EyeOff, danger = true) { send("hide", app.perigee.core.EMPTY) } }
            ask?.let { k -> AskText(if (k == "rename") "Rename for everyone" else "Description for everyone", if (k == "rename") s.name else s.line.orEmpty(), "", onClose = { ask = null }, long = k == "line") { send(k, if (k == "rename") jo("name" to it.take(200)) else jo("text" to it.take(200))) } }
        }
    }
    if (consent) Consent({ consent = false }) { consent = false; describe = true }
}

@Composable
private fun PickStar(st: Story, not: Star, title: String, onClose: () -> Unit, onPick: (Star) -> Unit) = Sheet(onClose, title, tall = true, scroll = false) {
    var q by remember { mutableStateOf("") }
    SearchBox(q, { q = it }, "Search names", outlined = true)
    LazyColumn(Modifier.weight(1f)) { items(st.stars.filter { it.key != not.key && !it.hidden && it.name.contains(q, true) }.sortedByDescending { it.mentions.size }, { it.key }) { CardRow(it.name, it.line, kindIcon(it.kind), onClick = { onPick(it) }); Line(50.dp) } }
}

private val GROUP_COLOURS = mapOf("family" to 0xFFE6C275, "love" to 0xFFF472B6, "bonds" to 0xFFC084FC, "friends-and-enemies" to 0xFFFB923C, "work-and-study" to 0xFF38BDF8, "belongs-to" to 0xFF4ADE80, "owns" to 0xFF9CA3AF, "lives-at" to 0xFF22D3EE)

/** Names as stars. Lines join those who are seen together, or show how they are tied to each other. */
@Composable
private fun StarMap(m: EbookModel, onClose: () -> Unit, onOpen: (String) -> Unit) {
    val st = m.story
    var view by remember { mutableStateOf("together") }
    val till = remember { Animatable(1f) }
    var group by remember { mutableStateOf<String?>(null) }
    var legend by remember { mutableStateOf(false) }
    var zoom by remember { mutableFloatStateOf(1f) }; var pan by remember { mutableStateOf(Offset.Zero) }
    val scope = rememberCoroutineScope()
    val stars = remember(st.stars) { st.stars.filter { !it.hidden && it.mentions.isNotEmpty() }.sortedByDescending { it.mentions.size }.take(60) }
    val company = remember(stars) { st.company(60, stars).filter { it.value >= 2 } }
    val along = remember(stars) { stars.associate { s -> s.key to s.mentions.map { st.along(it.at) } } }
    val tieAt = remember(st.ties) { st.ties.associate { it.key to (it.at?.let { a -> st.along(a) } ?: 0f) } }
    val places = remember(stars, company, st.ties) { layout(stars.map { it.key }, company.map { (p, n) -> Triple(p.first, p.second, n.toFloat()) } + st.ties.map { Triple(it.a, it.b, 4f) }) }
    val measure = rememberTextMeasurer(); val ink = pal.text; val dim = pal.text2; val gold = pal.accent; val blue = if (pal.pure) app.perigee.ui.theme.Nord.n13 else Color(0xFF22D3EE); val line = pal.line
    val style = T.tiny.copy(color = ink)
    Sheet(onClose, "Star map", m.book.title, tall = true, scroll = false, left = { IconBtn(Lu.Palette, "Legend") { legend = !legend } }) {
        Segmented(listOf(Seg("together", "Seen together"), Seg("ties", "Ties")), view) { view = it }
        if (view == "ties") Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 9.dp), Arrangement.spacedBy(7.dp)) { Chip("All", group == null) { group = null }; TIE_GROUPS.filter { (g, _) -> st.ties.any { it.group == g } }.forEach { (g, n) -> Chip(n, group == g) { group = if (group == g) null else g } } }
        val t = till.value
        Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 10.dp).clip(CardShape).background(pal.card)) {
            Canvas(Modifier.fillMaxSize().pointerInput(Unit) { detectTransformGestures { _, p, z, _ -> zoom = (zoom * z).coerceIn(.6f, 5f); pan += p } }.pointerInput(stars, t) { detectTapGestures(onDoubleTap = { zoom = 1f; pan = Offset.Zero }) { tap -> val c = Offset(size.width / 2f, size.height / 2f); stars.minByOrNull { s -> places[s.key]?.let { p -> hypot(c.x + p.x * size.width * .43f * zoom + pan.x - tap.x, c.y + p.y * size.height * .43f * zoom + pan.y - tap.y) } ?: 1e9f }?.let { s -> val p = places.getValue(s.key); if (hypot(c.x + p.x * size.width * .43f * zoom + pan.x - tap.x, c.y + p.y * size.height * .43f * zoom + pan.y - tap.y) < 60 * density) onOpen(s.key) } } }) {
                fun at(k: String) = places.getValue(k).let { Offset(size.width / 2 + it.x * size.width * .43f * zoom + pan.x, size.height / 2 + it.y * size.height * .43f * zoom + pan.y) }
                val out = stars.filter { s -> (along[s.key]?.firstOrNull() ?: 1f) <= t }.map { it.key }.toSet()
                if (view == "together") company.forEach { (p, n) -> if (p.first in out && p.second in out) drawLine(gold.copy(alpha = (.12f + n / 40f).coerceAtMost(.6f)), at(p.first), at(p.second), (1 + n / 12f).coerceAtMost(4f).dp.toPx()) }
                else st.ties.forEach { b -> if (b.a in out && b.b in out && (tieAt[b.key] ?: 0f) <= t && (group == null || group == b.group)) drawLine(Color(GROUP_COLOURS[b.group] ?: 0xFFFFFFFF), at(b.a), at(b.b), 1.8.dp.toPx()) }
                stars.forEach { s -> if (s.key in out) {
                    val n = along.getValue(s.key).count { it <= t }; val r = (3 + sqrt(n.toFloat()) * 1.1f).coerceAtMost(15f).dp.toPx(); val c = when (s.tab) { "person" -> gold; "place" -> blue; else -> dim }
                    drawCircle(c.copy(alpha = .18f), r * 2f, at(s.key)); drawCircle(c, r, at(s.key))
                    val text = measure.measure(s.name, style); val o = at(s.key) + Offset(-text.size.width / 2f, r + 3); if (o.x > -text.size.width && o.x < size.width && o.y < size.height && o.y > -40) drawText(text, topLeft = Offset(o.x.coerceIn(4f, (size.width - text.size.width - 4).coerceAtLeast(4f)), o.y))
                } }
            }
            if (legend) Card(Modifier.align(Alignment.TopStart).padding(10.dp).width(230.dp), PaddingValues(13.dp), pal.sheet) {
                listOf(gold to "People and groups", blue to "Places", dim to "Things and ideas").forEach { (c, n) -> Row(Modifier.padding(3.dp), verticalAlignment = Alignment.CenterVertically) { Dot(c, 11.dp); Text(n, Modifier.padding(start = 9.dp), style = T.small) } }
                if (view == "ties") TIE_GROUPS.forEach { (g, n) -> Row(Modifier.padding(3.dp), verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(15.dp, 3.dp).background(Color(GROUP_COLOURS.getValue(g)))); Text(n, Modifier.padding(start = 9.dp), style = T.small) } } else Text("A thicker line: more often on the same page.", Modifier.padding(top = 6.dp), style = T.tiny, color = pal.text2)
            }
            if (view == "ties" && st.ties.isEmpty()) Text(if (st.guided) "No ties are known yet." else "Ties come from a story guide on the server, or from ones you add to a name.", Modifier.align(Alignment.BottomCenter).padding(18.dp), style = T.small, color = pal.text2, textAlign = TextAlign.Center)
        }
        Row(Modifier.fillMaxWidth().padding(bottom = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBtn(if (till.isRunning) Lu.Pause else Lu.Play, "Replay the story", tint = pal.accent) { scope.launch { if (till.isRunning) till.stop() else { if (till.value >= .99f) till.snapTo(0f); till.animateTo(1f, tween(((1 - till.value) * 9000).toInt(), easing = LinearEasing)) } } }
            Column(Modifier.weight(1f)) { Text(if (t >= .995f) "Up to this page" else "Up to ${(t * 100).toInt()}% of what you've read", style = T.small, color = pal.text2); Track(t, { v -> scope.launch { till.snapTo(v) } }, label = "Up to this page") }
        }
    }
}

/** Pulls joined stars together and pushes the others apart. The same book always gives the same map. */
private fun layout(keys: List<String>, links: List<Triple<String, String, Float>>): Map<String, Offset> {
    if (keys.isEmpty()) return emptyMap()
    val x = FloatArray(keys.size) { i -> cos(i * 2.399963f) * sqrt((i + .5f) / keys.size) }; val y = FloatArray(keys.size) { i -> sin(i * 2.399963f) * sqrt((i + .5f) / keys.size) }
    val index = keys.withIndex().associate { it.value to it.index }
    val pull = links.mapNotNull { (a, b, w) -> val i = index[a]; val j = index[b]; if (i != null && j != null) Triple(i, j, w.coerceAtMost(12f)) else null }
    val gap = .75f / sqrt(keys.size.toFloat())
    repeat(140) { round ->
        val step = .09f * (1 - round / 140f); val dx = FloatArray(keys.size); val dy = FloatArray(keys.size)
        for (i in keys.indices) for (j in 0 until i) { val a = x[i] - x[j]; val b = y[i] - y[j]; val d = hypot(a, b).coerceAtLeast(.01f); val f = gap * gap / d; dx[i] += a / d * f; dy[i] += b / d * f; dx[j] -= a / d * f; dy[j] -= b / d * f }
        for ((i, j, w) in pull) { val a = x[i] - x[j]; val b = y[i] - y[j]; val d = hypot(a, b).coerceAtLeast(.01f); val f = d * d / gap * w / 14; dx[i] -= a / d * f; dy[i] -= b / d * f; dx[j] += a / d * f; dy[j] += b / d * f }
        for (i in keys.indices) { val d = hypot(dx[i], dy[i]).coerceAtLeast(.0001f); x[i] += dx[i] / d * minOf(d, step) - x[i] * .012f; y[i] += dy[i] / d * minOf(d, step) - y[i] * .012f }
    }
    val far = keys.indices.maxOf { maxOf(kotlin.math.abs(x[it]), kotlin.math.abs(y[it])) }.coerceAtLeast(.01f)
    return keys.withIndex().associate { (i, k) -> k to Offset(x[i] / far, y[i] / far) }
}
