package app.perigee.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import app.perigee.ui.kit.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.ui.draw.clip
import app.perigee.core.Prefs
import app.perigee.core.AppScope
import app.perigee.core.Toasts
import app.perigee.core.ago
import app.perigee.core.count
import app.perigee.core.grouped
import app.perigee.core.say
import app.perigee.data.Book
import app.perigee.data.Dict
import app.perigee.data.Dictionaries
import app.perigee.data.LookUp
import app.perigee.data.Looked
import app.perigee.data.Books
import app.perigee.data.Word
import app.perigee.data.WordWall
import app.perigee.ui.LocalNav
import app.perigee.ui.Lu
import app.perigee.ui.Screen
import app.perigee.ui.kit.*
import app.perigee.ui.read
import app.perigee.ui.theme.T
import app.perigee.ui.theme.pal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** What a word means: from free dictionaries through the server, or from the user's own on the phone. */
@Composable
fun LookUpSheet(word: String, lang: String, passage: String, book: Book?, cfi: String? = null, onClose: () -> Unit) {
    val w = remember(word) { word.trim().trim('.', ',', ';', ':', '!', '?', '"', '“', '”', '‘', '(', ')').ifEmpty { word } }
    val phone = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf("free-dictionary") }
    var kept by remember { mutableStateOf(false) }
    var manage by remember { mutableStateOf(false) }
    var turn by remember { mutableIntStateOf(0) }
    var apps by remember { mutableStateOf(false) }
    val answers = remember { mutableStateMapOf<String, Result<Looked?>>() }
    var mine by remember { mutableStateOf<Pair<Boolean, List<Pair<String, String>>>?>(null) }
    LaunchedEffect(w) { kept = WordWall.has(w) }
    LaunchedEffect(tab, turn, manage) {
        if (tab == "mine") mine = Dictionaries.all().isNotEmpty() to Dictionaries.find(w)
        else if (answers[tab]?.isSuccess != true) { answers.remove(tab); answers[tab] = try { Result.success(LookUp.ask(tab, w, lang)) } catch (e: CancellationException) { throw e } catch (e: Exception) { Result.failure(e) }; }
        meaning(answers, mine)?.let { WordWall.explain(w, it) }
    }
    Sheet(onClose, w, answers.values.firstNotNullOfOrNull { it.getOrNull()?.sound }, left = { IconBtn(Lu.Library, "Your dictionaries") { manage = true } }, tall = true, scroll = false, footer = {
        Row(Modifier.fillMaxWidth().background(pal.card).padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.End, Alignment.CenterVertically) {
            if (kept) QuietBtn("On your word wall", icon = Lu.Check) { kept = false; scope.launch { WordWall.remove(w) } }
            else PrimaryBtn("Word wall", icon = Lu.Plus, height = 48.dp) { kept = true; AppScope.launch { WordWall.add(Word(w, meaning(answers, mine), passage, book?.id, book?.title, cfi = cfi)) } }
        }
    }) {
        Segmented(listOf(Seg("free-dictionary", "Dictionary"), Seg("mine", "Mine"), Seg("wikipedia", "Wikipedia"), Seg("wiktionary", "Wiktionary")), tab) { tab = it }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 14.dp)) {
            if (tab == "mine") {
                val m = mine
                when {
                    m == null -> Loading()
                    !m.first -> Empty(Lu.Library, "No dictionaries yet", "StarDict files work without a connection.", action = "Add a dictionary", actionIcon = Lu.Plus) { manage = true }
                    m.second.isEmpty() -> Empty(Lu.Search, "Not in your dictionaries")
                    else -> m.second.groupBy({ it.first }, { it.second }).forEach { (name, texts) -> SectionTitle(name); texts.forEach { Text(it, Modifier.padding(4.dp, 6.dp)) } }
                }
            } else {
                val a = answers[tab]
                if (a == null) Loading("Looking up") else a.fold({ r ->
                    if (r == null) Empty(Lu.Search, "No entry for “$w”") else { r.summary?.let { SectionTitle(r.word) { Text("Wikipedia", style = T.small, color = pal.text2) }; Text(it, Modifier.padding(vertical = 10.dp)) }; Parts(r, tab == "wiktionary"); r.link?.let { l -> TextBtn(if (tab == "wikipedia") "Read on Wikipedia" else "Read on Wiktionary", icon = Lu.ExternalLink) { browse(phone, l) } }; if (r.parts.isNotEmpty()) Text("From ${r.from}", Modifier.padding(top = 12.dp), style = T.small, color = pal.text2) }
                }, { Failed(it.say()) { turn++ } })
            }
            Gap(16.dp)
            Box { OutlineBtn("Open in another app", Modifier.fillMaxWidth(), Lu.ExternalLink) { apps = true }; Menu(apps, listOf(Block(otherApps(phone).map { (n, i) -> Item(n, Lu.ExternalLink) { runCatching { phone.startActivity(i(w)) } } } + Item("Share", Lu.Share2) { phone.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, w), w)) })), 250) { apps = false } }
        }
    }
    if (manage) DictionariesSheet { manage = false }
}

/** What goes on the wall: the first meaning anybody gave, with the kind of word. */
private fun meaning(answers: Map<String, Result<Looked?>>, mine: Pair<Boolean, List<Pair<String, String>>>?): String? {
    for (from in listOf("free-dictionary", "wiktionary")) answers[from]?.getOrNull()?.parts?.firstOrNull { it.meanings.isNotEmpty() }?.let { p -> return p.name.ifBlank { null }?.let { "(${it.lowercase()}) " }.orEmpty() + p.meanings[0].text }
    return mine?.second?.firstOrNull()?.second?.lines()?.firstOrNull { it.isNotBlank() && !it.startsWith("/") } ?: answers["wikipedia"]?.getOrNull()?.summary
}

@Composable
private fun ColumnScope.Parts(r: Looked, languages: Boolean) = r.parts.forEach { p ->
    Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) { Text(p.name, style = T.section); if (languages && p.language != null) Text(p.language, style = T.small, color = pal.text2) }
    p.meanings.forEachIndexed { i, m -> Row(Modifier.padding(vertical = 5.dp)) { Text("${i + 1}.", Modifier.width(27.dp), color = pal.text2); Column { Text(m.text); m.example?.let { Text(it, Modifier.padding(top = 2.dp), color = pal.text2) } } } }
}

@Composable
fun DictionariesSheet(onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf<List<Dict>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var remove by remember { mutableStateOf<Dict?>(null) }
    LaunchedEffect(busy) { list = Dictionaries.all() }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { files -> if (files.isNotEmpty()) scope.launch { busy = true; problem = null; try { Toasts.show("Added ${Dictionaries.import(context, files)}") } catch (e: Exception) { problem = e.message ?: "This dictionary could not be read." }; busy = false } }
    Sheet(onClose, "Your dictionaries") {
        val l = list
        if (l != null && l.isNotEmpty()) Rows { l.forEachIndexed { i, d -> if (i > 0) Line(); CardRow(d.name, "${grouped(d.words.toLong())} words", onClick = { scope.launch { Dictionaries.enable(d.id, !d.on); list = Dictionaries.all() } }) { Switch(d.on); IconBtn(Lu.Trash2, "Remove ${d.name}", tint = pal.text2, size = 19.dp) { remove = d } } } }
        else if (l != null && !busy) Text("None yet", color = pal.text2)
        if (busy) Loading("Reading the dictionary")
        problem?.let { Gap(); Notice(it, Lu.CircleAlert) }
        Gap(16.dp); PrimaryBtn("Add a dictionary", Modifier.fillMaxWidth(), Lu.Plus, enabled = !busy) { pick.launch(arrayOf("*/*")) }
        Footnote("StarDict: a .zip or .tar.gz, or the .ifo, .idx and .dict files together")
    }
    remove?.let { d -> Confirm("Remove ${d.name}?", "Its words are deleted from this phone.", "Remove", onClose = { remove = null }) { scope.launch { Dictionaries.remove(d); list = Dictionaries.all() } } }
}

private val WORD_SORTS = listOf("new" to "Newest first", "old" to "Oldest first", "az" to "A to Z", "book" to "By book")

fun wordWallScreen(): Screen = Screen("word-wall") { _ -> Wall() }

/** How many words are on the wall, all of them or those of one year. */
@Composable
fun wallCount(year: Int? = null): Int {
    val turn = WordWall.changed.nowState()
    val n by androidx.compose.runtime.produceState(0, turn, year) { value = if (year == null) WordWall.count() else java.time.ZoneId.systemDefault().let { z -> val from = java.time.LocalDate.of(year, 1, 1).atStartOfDay(z).toInstant().toEpochMilli(); val to = java.time.LocalDate.of(year + 1, 1, 1).atStartOfDay(z).toInstant().toEpochMilli(); WordWall.count(from) - WordWall.count(to) } }
    return n
}

/** The passage a word stood in, with the word itself marked. */
@Composable
private fun passage(w: Word): androidx.compose.ui.text.AnnotatedString { val c = pal.accent; val t = w.passage.orEmpty().trim(); return androidx.compose.ui.text.buildAnnotatedString {
    append(t); val i = Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(w.word) + "(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE).find(t)?.range?.first ?: t.indexOf(w.word, ignoreCase = true)
    if (i >= 0) addStyle(androidx.compose.ui.text.SpanStyle(color = c, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), i, i + w.word.length)
} }

/** One word for Home: another one every day, and one more with every tap on the button. Words that are known already come last. */
fun wordOfTheDay(all: List<Word>, day: Long, turn: Int): Word? {
    val learning = all.filter { !it.known }.ifEmpty { all }; if (learning.isEmpty()) return null
    // The same mix all day, however many words are added at the other end of the wall.
    val mixed = learning.sortedBy { java.util.Random(day * 31 + it.word.lowercase().hashCode()).nextInt() }
    return mixed[turn % mixed.size]
}

@Composable
fun WordCard() {
    val nav = LocalNav.current; val changed = WordWall.changed.nowState()
    val all by androidx.compose.runtime.produceState<List<Word>>(emptyList(), changed) { value = WordWall.all() }
    var turn by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) }
    val w = remember(all, turn) { wordOfTheDay(all, java.time.LocalDate.now().toEpochDay(), turn) } ?: return
    Column(Modifier.padding(horizontal = 16.dp)) {
        SectionTitle("Word wall", line = true) { if (all.size > 1) IconBtn(Lu.Shuffle, "Another word", size = 20.dp) { turn++ }; CountLink(count(all.size, "word")) { nav.open(wordWallScreen()) } }
        Card(Modifier.testTag("word-card").clickable(onClickLabel = "Open the word wall") { nav.open(wordWallScreen()) }, androidx.compose.foundation.layout.PaddingValues(16.dp)) {
            Text(w.word, style = T.bookTitle.copy(fontSize = androidx.compose.ui.unit.TextUnit(21f, androidx.compose.ui.unit.TextUnitType.Sp), lineHeight = androidx.compose.ui.unit.TextUnit(28f, androidx.compose.ui.unit.TextUnitType.Sp)))
            Text(w.meaning ?: "No meaning saved", Modifier.padding(top = 2.dp), color = if (w.meaning == null) pal.text2 else pal.text, maxLines = 4, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            if (!w.passage.isNullOrBlank()) Row(Modifier.padding(top = 11.dp).height(androidx.compose.foundation.layout.IntrinsicSize.Min)) { Box(Modifier.width(2.dp).fillMaxHeight().background(pal.accent.copy(alpha = .6f))); Text(passage(w), Modifier.padding(start = 12.dp), style = T.body.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Serif), color = pal.text2, maxLines = 4, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }
            w.bookTitle?.let { Text(it, Modifier.padding(top = 10.dp), style = T.small, color = pal.text2) }
        }
    }
}

@Composable
private fun Wall() {
    val nav = LocalNav.current; val scope = rememberCoroutineScope(); val phone = LocalContext.current
    var all by remember { mutableStateOf<List<Word>?>(null) }
    var q by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf("new") }
    var show by remember { mutableStateOf("all") }
    var look by remember { mutableStateOf<Word?>(null) }
    var dicts by remember { mutableStateOf(false) }
    val turn = WordWall.changed.nowState()
    LaunchedEffect(turn) { all = WordWall.all() }
    val list = all.orEmpty().filter { (q.isBlank() || it.word.contains(q, true) || it.meaning?.contains(q, true) == true || it.passage?.contains(q, true) == true || it.bookTitle?.contains(q, true) == true) && (show == "all" || it.known == (show == "known")) }
        .let { l -> when (sort) { "old" -> l.sortedBy { it.at }; "az" -> l.sortedBy { it.word.lowercase() }; "book" -> l.sortedBy { it.bookTitle ?: "~" }; else -> l } }
    val cards = Prefs.wallCards.now()
    fun share() { val text = list.joinToString("\n\n") { w -> listOfNotNull(w.word, w.meaning, w.passage?.let { "“${it.trim()}”" }, w.bookTitle).joinToString("\n") }; phone.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "Word wall").putExtra(Intent.EXTRA_TEXT, text), "Word wall")) }
    Page("Word wall", { nav.back() }, all?.let { count(it.size, "word") }, actions = {
        MenuBtn(Lu.ArrowUpDown, "Sort", listOf(Block(WORD_SORTS.map { (id, n) -> Item(n, checked = sort == id) { sort = id } })))
        MenuBtn(Lu.EllipsisVertical, "More", listOf(block(Item("Share these words", Lu.Share2, enabled = list.isNotEmpty()) { share() }, Item("Your dictionaries", Lu.Library) { dicts = true })))
    }) {
        if (all == null) { item { Loading() }; return@Page }
        if (all!!.isEmpty()) { item { Empty(Lu.BookA, "No words yet", "Select a word in a book, tap “Look up”, and then the button with the plus.") }; return@Page }
        item {
            SearchBox(q, { q = it }, "Search words"); Gap()
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                if (all!!.any { it.known }) listOf("all" to "All", "learning" to "Learning", "known" to "Known").forEach { (id, n) -> Chip(n, show == id, round = true) { show = id } }
                Spacer(Modifier.weight(1f)); Segmented(listOf(Seg(true, "Cards"), Seg(false, "Words")), cards, Modifier.width(170.dp), quiet = true) { Prefs.wallCards.value = it }
            }
            Gap()
            if (list.isEmpty()) Empty(Lu.Search, "No words match")
        }
        if (!cards) item { Chips(Modifier.fillMaxWidth(), 8.dp) { list.forEach { w -> Text(w.word, Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp)).background(if (w.known) pal.quiet.copy(alpha = .5f) else pal.quiet).clickable { look = w }.padding(horizontal = 13.dp, vertical = 9.dp), style = T.row.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Serif), color = if (w.known) pal.text2 else pal.text) } } }
        else items(list, { it.word }) { w ->
            Card(Modifier.padding(bottom = 10.dp).clickable(onClickLabel = "Look up") { look = w }, androidx.compose.foundation.layout.PaddingValues(start = 16.dp, top = 12.dp, bottom = 14.dp, end = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) { Text(w.word, Modifier.weight(1f, false), style = T.bookTitle.copy(fontSize = androidx.compose.ui.unit.TextUnit(21f, androidx.compose.ui.unit.TextUnitType.Sp), lineHeight = androidx.compose.ui.unit.TextUnit(28f, androidx.compose.ui.unit.TextUnitType.Sp))); if (w.known) { Spacer(Modifier.width(9.dp)); Tag("Known", pal.good, Lu.Check) } }
                    MenuBtn(Lu.EllipsisVertical, "Actions for ${w.word}", listOf(
                        block(Item(if (w.known) "Still learning" else "Mark as known", Lu.Check) { scope.launch { WordWall.known(w.word, !w.known) } }, if (w.book != null) Item(if (w.cfi != null) "Go to the passage" else "Open the book", Lu.BookOpen) { AppScope.launch { try { val b = Book.of(Books.detail(w.book)); if (w.cfi != null) nav.read(b, null, w.cfi) else nav.open(bookScreen(b.id, b)) } catch (e: Exception) { Toasts.show(e.say()) } } } else null),
                        block(Item("Remove", Lu.Trash2, danger = true) { AppScope.launch { WordWall.remove(w.word); Toasts.show("Removed ${w.word}", "Undo") { AppScope.launch { WordWall.add(w) } } } })))
                }
                Column(Modifier.padding(end = 12.dp)) {
                    Text(w.meaning ?: "No meaning saved", Modifier.padding(top = 2.dp), color = if (w.meaning == null) pal.text2 else pal.text)
                    if (!w.passage.isNullOrBlank()) Row(Modifier.padding(top = 11.dp).height(androidx.compose.foundation.layout.IntrinsicSize.Min)) { Box(Modifier.width(2.dp).fillMaxHeight().background(pal.accent.copy(alpha = .6f))); Text(passage(w), Modifier.padding(start = 12.dp), style = T.body.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Serif), color = pal.text2) }
                    Text(listOfNotNull(w.bookTitle, ago(w.at)).joinToString(" · "), Modifier.padding(top = 10.dp), style = T.small, color = pal.text2)
                }
            }
        }
    }
    look?.let { LookUpSheet(it.word, "en", it.passage.orEmpty(), it.book?.let { b -> Book.light(b, it.bookTitle) }, it.cfi) { look = null } }
    if (dicts) DictionariesSheet { dicts = false }
}
