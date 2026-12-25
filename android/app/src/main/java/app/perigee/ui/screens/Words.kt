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
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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
import app.perigee.data.Vocabulary
import app.perigee.data.Word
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
fun LookUpSheet(word: String, lang: String, context: String, book: Book?, onClose: () -> Unit) {
    val w = remember(word) { word.trim().trim('.', ',', ';', ':', '!', '?', '"', '“', '”', '‘', '(', ')').ifEmpty { word } }
    val phone = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf("free-dictionary") }
    var kept by remember { mutableStateOf(true) }
    var manage by remember { mutableStateOf(false) }
    var turn by remember { mutableIntStateOf(0) }
    var apps by remember { mutableStateOf(false) }
    val answers = remember { mutableStateMapOf<String, Result<Looked?>>() }
    var mine by remember { mutableStateOf<Pair<Boolean, List<Pair<String, String>>>?>(null) }
    LaunchedEffect(w) { Vocabulary.add(w, context, book) }
    LaunchedEffect(tab, turn, manage) {
        if (tab == "mine") mine = Dictionaries.all().isNotEmpty() to Dictionaries.find(w)
        else if (answers[tab]?.isSuccess != true) { answers.remove(tab); answers[tab] = try { Result.success(LookUp.ask(tab, w, lang)) } catch (e: CancellationException) { throw e } catch (e: Exception) { Result.failure(e) }; answers[tab]?.getOrNull()?.let { a -> (a.parts.firstOrNull()?.meanings?.firstOrNull()?.text ?: a.summary)?.let { Vocabulary.meaning(w, it) } } }
    }
    Sheet(onClose, w, answers.values.firstNotNullOfOrNull { it.getOrNull()?.sound }, left = { IconBtn(Lu.Library, "Your dictionaries") { manage = true } }, tall = true, scroll = false, footer = {
        Row(Modifier.fillMaxWidth().background(pal.card).padding(horizontal = 18.dp, vertical = 4.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text(if (kept) "Added to your vocabulary" else "Removed from your vocabulary", style = T.small, color = pal.text2)
            TextBtn(if (kept) "Remove" else "Add") { kept = !kept; scope.launch { if (kept) Vocabulary.add(w, context, book) else Vocabulary.remove(w) } }
        }
    }) {
        Segmented(listOf(Seg("free-dictionary", "Dictionary"), Seg("mine", "Mine"), Seg("wikipedia", "Wikipedia"), Seg("wiktionary", "Wiktionary")), tab) { tab = it }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 14.dp)) {
            if (tab == "mine") {
                val m = mine
                when {
                    m == null -> Loading()
                    !m.first -> Empty(Lu.Library, "No dictionaries yet", "Import StarDict dictionaries to look words up offline, in any language you read.", action = "Add a dictionary", actionIcon = Lu.Plus) { manage = true }
                    m.second.isEmpty() -> Empty(Lu.Search, "Not in your dictionaries", "None of them knows “$w”.")
                    else -> m.second.groupBy({ it.first }, { it.second }).forEach { (name, texts) -> GroupLabel(name); texts.forEach { Text(it, Modifier.padding(4.dp, 6.dp)) } }
                }
            } else {
                val a = answers[tab]
                if (a == null) Loading("Looking up") else a.fold({ r ->
                    if (r == null) Empty(Lu.Search, "Nothing found", "No entry for “$w”.") else { r.summary?.let { SectionTitle(r.word) { Text("Wikipedia", style = T.small, color = pal.text2) }; Text(it, Modifier.padding(vertical = 10.dp)) }; Parts(r, tab == "wiktionary"); r.link?.let { l -> TextBtn(if (tab == "wikipedia") "Read on Wikipedia" else "Read on Wiktionary", icon = Lu.ExternalLink) { browse(phone, l) } }; if (r.parts.isNotEmpty()) Text("From ${r.from}", Modifier.padding(top = 12.dp), style = T.small, color = pal.text2) }
                }, { Failed(it.say()) { turn++ } })
            }
            Gap(16.dp)
            Box { OutlineBtn("Open in another app", Modifier.fillMaxWidth(), Lu.ExternalLink) { apps = true }; Menu(apps, listOf(Block(otherApps(phone).map { (n, i) -> Item(n, Lu.ExternalLink) { runCatching { phone.startActivity(i(w)) } } } + Item("Share", Lu.Share2) { phone.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, w), w)) })), 250) { apps = false } }
        }
    }
    if (manage) DictionariesSheet { manage = false }
}

@Composable
private fun ColumnScope.Parts(r: Looked, languages: Boolean) = r.parts.forEach { p ->
    Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) { Text(p.name, style = T.section, color = pal.accent); if (languages && p.language != null) Text(p.language, style = T.small, color = pal.text2) }
    p.meanings.forEachIndexed { i, m -> Row(Modifier.padding(vertical = 5.dp)) { Text("${i + 1}.", Modifier.width(27.dp), color = pal.text2); Column { Text(m.text); m.example?.let { Text(it, Modifier.padding(top = 2.dp), color = pal.text2, fontStyle = FontStyle.Italic) } } } }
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
        if (l != null && l.isNotEmpty()) Card { l.forEachIndexed { i, d -> if (i > 0) Line(); CardRow(d.name, "${grouped(d.words.toLong())} words", onClick = { scope.launch { Dictionaries.enable(d.id, !d.on); list = Dictionaries.all() } }) { Switch(d.on); IconBtn(Lu.Trash2, "Remove ${d.name}", tint = pal.text2, size = 19.dp) { remove = d } } } }
        else if (l != null && !busy) Text("Import StarDict dictionaries to look words up offline, in any language you read.", Modifier.padding(8.dp), color = pal.text2)
        if (busy) Loading("Reading the dictionary")
        problem?.let { Gap(); Notice(it, Lu.CircleAlert) }
        Gap(16.dp); PrimaryBtn("Add a dictionary", Modifier.fillMaxWidth(), Lu.Plus, enabled = !busy) { pick.launch(arrayOf("*/*")) }
        Footnote("Choose a .zip or .tar.gz, or the .ifo, .idx and .dict files together.")
    }
    remove?.let { d -> Confirm("Remove ${d.name}?", "Its words are deleted from this phone.", "Remove", onClose = { remove = null }) { scope.launch { Dictionaries.remove(d); list = Dictionaries.all() } } }
}

private val WORD_SORTS = listOf("new" to "Newest first", "old" to "Oldest first", "az" to "A to Z", "book" to "By book")

fun vocabularyScreen(): Screen = Screen("vocabulary") { _ -> Words() }

@Composable
private fun Words() {
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    var all by remember { mutableStateOf<List<Word>?>(null) }
    var q by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf("new") }
    var show by remember { mutableStateOf("all") }
    var look by remember { mutableStateOf<Word?>(null) }
    var dicts by remember { mutableStateOf(false) }
    val turn = Vocabulary.changed.nowState()
    LaunchedEffect(turn) { all = Vocabulary.all() }
    val list = all.orEmpty().filter { (q.isBlank() || it.word.contains(q, true) || it.meaning?.contains(q, true) == true) && (show == "all" || it.known == (show == "known")) }
        .let { l -> when (sort) { "old" -> l.sortedBy { it.at }; "az" -> l.sortedBy { it.word.lowercase() }; "book" -> l.sortedBy { it.bookTitle ?: "~" }; else -> l } }
    Page("Vocabulary", { nav.back() }, all?.let { count(it.size, "word") }, actions = { IconBtn(Lu.Library, "Your dictionaries") { dicts = true }; MenuBtn(Lu.ArrowUpDown, "Sort", listOf(Block(WORD_SORTS.map { (id, n) -> Item(n, checked = sort == id) { sort = id } }))) }) {
        item {
            SearchBox(q, { q = it }, "Search words"); Gap()
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) { listOf("all" to "All ${all.orEmpty().size}", "learning" to "Learning ${all.orEmpty().count { !it.known }}", "known" to "Known ${all.orEmpty().count { it.known }}").forEach { (id, n) -> Chip(n, show == id) { show = id } } }
            Gap()
            if (all == null) Loading() else if (all!!.isEmpty()) Empty(Lu.BookA, "No words yet", "Look up a word while reading and it is kept here, with its meaning and the sentence.") else if (list.isEmpty()) Empty(Lu.Search, "No words here", "Nothing matches.")
        }
        items(list, { it.word }) { w ->
            Card(Modifier.padding(bottom = 10.dp).clickable { look = w }) { Row(Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp)) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) { Text(w.word, style = T.rowBold); if (w.known) { Spacer(Modifier.width(8.dp)); Tag("Known", pal.good, Lu.Check) } }
                    w.meaning?.let { Text(it, Modifier.padding(top = 3.dp), maxLines = 3) }
                    w.sentence?.let { Text("“${it.trim()}”", Modifier.padding(top = 5.dp), style = T.small, color = pal.text2, fontStyle = FontStyle.Italic, maxLines = 3) }
                    Text(listOfNotNull(w.bookTitle, ago(w.at)).joinToString(" · "), Modifier.padding(top = 5.dp), style = T.tiny, color = pal.text2, fontWeight = FontWeight.Medium)
                }
                RoundMenuBtn("Actions for ${w.word}", listOf(block(Item(if (w.known) "Still learning" else "Mark as known", Lu.Check) { scope.launch { Vocabulary.known(w.word, !w.known) } }, if (w.book != null) Item("Open the book", Lu.BookOpen) { nav.open(bookScreen(w.book, null)) } else null), block(Item("Remove", Lu.Trash2, danger = true) { AppScope.launch { Vocabulary.remove(w.word); Toasts.show("Removed ${w.word}", "Undo") { AppScope.launch { Vocabulary.add(w.word, w.sentence, w.book?.let { Book.light(it, w.bookTitle) }); w.meaning?.let { Vocabulary.meaning(w.word, it) } } } } })))
            } }
        }
    }
    look?.let { LookUpSheet(it.word, "en", it.sentence.orEmpty(), it.book?.let { b -> Book.light(b, it.bookTitle) }) { look = null } }
    if (dicts) DictionariesSheet { dicts = false }
}
