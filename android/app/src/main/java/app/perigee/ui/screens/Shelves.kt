package app.perigee.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import app.perigee.ui.kit.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.perigee.core.Bus
import app.perigee.core.Event
import app.perigee.core.J
import app.perigee.core.Pref
import app.perigee.core.Prefs
import app.perigee.core.Toasts
import app.perigee.core.a
import app.perigee.core.b
import app.perigee.core.count
import app.perigee.core.i
import app.perigee.core.int
import app.perigee.core.jo
import app.perigee.core.joSet
import app.perigee.core.monthDayYear
import app.perigee.core.o
import app.perigee.core.objOrEmpty
import app.perigee.core.objects
import app.perigee.core.s
import app.perigee.core.say
import app.perigee.core.sl
import app.perigee.core.str
import app.perigee.core.with
import app.perigee.data.Books
import app.perigee.data.Sort
import app.perigee.data.rule
import app.perigee.net.Api
import app.perigee.ui.Ask
import app.perigee.ui.EditCollection
import app.perigee.ui.Entry
import app.perigee.ui.IconGrid
import app.perigee.ui.Loader
import app.perigee.ui.LocalNav
import app.perigee.ui.Lu
import app.perigee.ui.Screen
import app.perigee.ui.kit.*
import app.perigee.ui.shelfIcon
import app.perigee.ui.theme.T
import app.perigee.ui.theme.pal
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@Composable
fun ShelvesView(e: Entry, title: @Composable RowScope.() -> Unit) {
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    var kind by e.hold("shelfKind") { mutableStateOf("scope") }
    val scopes = e.hold("scopes") { Loader(e.scope, { it is Event.Shelves || it is Event.Books || it == Event.Resume }) { Api.get("/smart-scopes").objects() } }
    val lists = e.hold("lists") { Loader(e.scope, { it is Event.Shelves || it is Event.Books || it == Event.Resume }) { Books.collections() } }
    var edit by remember { mutableStateOf<J?>(null) }
    var making by remember { mutableStateOf(false) }
    var drop by remember { mutableStateOf<J?>(null) }
    var ordering by remember { mutableStateOf(false) }
    val loader = if (kind == "scope") scopes else lists
    val items = loader.data.orEmpty()
    fun create() { if (kind == "scope") nav.open(scopeEditor(null)) else making = true }
    Page(null, titleContent = title, actions = { if (ordering) TextBtn("Done") { ordering = false } else IconBtn(Lu.Plus, "New shelf") { create() } }) {
        item { Text(if (loader.data == null) "" else count(items.size, if (kind == "scope") "scope" else "collection"), Modifier.fillMaxWidth().padding(bottom = 8.dp), style = T.small, color = pal.text2) }
        item { Segmented(listOf(Seg("scope", "Scopes", Lu.Sparkles), Seg("collection", "Collections", Lu.FolderOpen)), kind, Modifier.padding(bottom = 14.dp)) { kind = it; ordering = false } }
        when {
            loader.data == null -> item { if (loader.error != null) Failed(loader.error!!.say()) { loader.refresh() } else Loading() }
            items.isEmpty() -> item { Card { if (kind == "scope") Empty(Lu.Sparkles, "Build a smart scope", "Create a live view that updates as books match its rules.", action = "Create") { create() } else Empty(Lu.FolderPlus, "Create a collection", "Keep books you choose together in a manual collection.", action = "Create") { create() } } }
            ordering -> item {
                Card { Reorder(items, { it.int("id") }, { l -> loader.data = l; scope.launch { runCatching { Api.post(if (kind == "scope") "/smart-scopes/reorder" else "/collections/reorder", jo("order" to l.mapIndexed { i, s -> jo("id" to s.int("id"), "displayOrder" to i) })) }.onFailure { Toasts.show(it.say()); loader.refresh() } } }) { s, handle ->
                    Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f)) { CardRow(s.str("name"), icon = shelfIcon(s.s("icon"))) }; handle() }
                } }
            }
            else -> items(items, { "$kind${it.int("id")}" }) { s ->
                val mine = s["isOwner"] == null || s.b("isOwner")
                val id = s.int("id")
                Card(Modifier.padding(bottom = 10.dp)) {
                    Row(Modifier.fillMaxWidth().clickable { nav.open(shelfScreen(kind, id, s.str("name"))) }.padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(44.dp).background(pal.quietOn, RoundedCornerShape(12.dp)), Alignment.Center) { Ic(shelfIcon(s.s("icon")), null, pal.onQuiet, 22.dp) }
                        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) { Text(s.str("name"), style = T.rowBold, maxLines = 2, overflow = TextOverflow.Ellipsis); Text(listOfNotNull(s.i("bookCount")?.let { count(it, "book") }, if (s.b("isPublic")) "Shared" else null, s.s("description")?.ifBlank { null }).joinToString(" · "), style = T.small, color = pal.text2, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                        MenuBtn(Lu.EllipsisVertical, "Shelf actions", listOf(
                            block(if (mine) Item("Edit", Lu.Pencil) { if (kind == "scope") nav.open(scopeEditor(s)) else edit = s } else null, Item(if (isPinned(kind, id)) "Unpin from Home" else "Pin to Home", Lu.Pin) { pinShelf(s.with("type" to kind), !isPinned(kind, id)); Toasts.show(if (isPinned(kind, id)) "Pinned to Home" else "Unpinned") }, if (items.size > 1) Item("Reorder", Lu.ArrowUpDown) { ordering = true } else null),
                            block(if (mine) Item("Delete", Lu.Trash2, danger = true) { drop = s } else null),
                        ).filter { it.items.isNotEmpty() })
                    }
                }
            }
        }
    }
    if (making) EditCollection(null) { making = false }
    edit?.let { EditCollection(it) { edit = null } }
    drop?.let { s -> Confirm("Delete ${s.str("name")}?", "The books in it stay in your library.", "Delete", onClose = { drop = null }) { scope.launch { try { Api.delete((if (kind == "scope") "/smart-scopes/" else "/collections/") + s.int("id")); pinShelf(s.with("type" to kind), false); Bus.send(Event.Shelves) } catch (x: Exception) { Toasts.show(x.say()) } } } }
}

/** The books of one smart scope or collection. */
fun shelfScreen(type: String, id: Int, name: String): Screen = Screen("shelf:$type:$id") { e ->
    val nav = LocalNav.current
    val path = if (type == "collection") "/collections/$id/books/query" else "/smart-scopes/$id/books/query"
    val sorts = e.hold("sorts") { Pref(Prefs.raw(), "shelfSort:$type:$id", "", { getString("shelfSort:$type:$id", "")!! }, { putString("shelfSort:$type:$id", it) }) to Pref(Prefs.raw(), "shelfDir:$type:$id", "desc", { getString("shelfDir:$type:$id", "desc")!! }, { putString("shelfDir:$type:$id", it) }) }
    val shelf = e.hold { Shelf(e.scope, { path }, { sorts.first.value.ifEmpty { null }?.let { Sort(it, sorts.second.value) } }) }
    var searching by e.hold("searching") { mutableStateOf(false) }
    val info = e.hold("info") { Loader(e.scope, { it is Event.Shelves }) { Api.obj(if (type == "collection") "/collections/$id" else "/smart-scopes/$id") } }
    var edit by remember { mutableStateOf(false) }
    val s = info.data
    if (shelf.picked != null) SelectFor(shelf) else BooksPage(
        shelf, { nav.back() }, s?.str("name") ?: name, null, searching, { searching = it; if (!it && shelf.q.isNotEmpty()) { shelf.q = ""; shelf.reload() } }, title = s?.str("name") ?: name, sortPref = sorts,
        extraMenu = listOf(block(if (s != null && (s["isOwner"] == null || s.b("isOwner"))) Item("Edit", Lu.Pencil) { if (type == "collection") edit = true else nav.open(scopeEditor(s)) } else null, Item(if (isPinned(type, id)) "Unpin from Home" else "Pin to Home", Lu.Pin) { s?.let { pinShelf(it.with("type" to type), !isPinned(type, id)) } })),
        emptyText = if (type == "collection") "Add books from their page, or by pressing and holding a cover." else "No book matches its rules right now.",
    )
    if (edit && s != null) EditCollection(s) { edit = false }
}

/** A full list behind a Home row. */
fun rowScreen(s: HomeSection): Screen = Screen("row:${s.id}") { e ->
    val nav = LocalNav.current
    val rules = when (s.id) {
        "continueReading" -> listOf(rule("readProgress", "isInProgress"), rule("format", "excludesAll", app.perigee.data.AUDIO.toList()))
        "continueListening" -> listOf(rule("readProgress", "isInProgress"), rule("format", "includesAny", app.perigee.data.AUDIO.toList()))
        "recent" -> listOf(rule("addedAt", "after", LocalDate.now().withDayOfMonth(1).minusDays(1).toString()))
        "want" -> listOf(rule("readStatus", "includesAny", listOf("want_to_read"))); "series" -> listOf(rule("seriesStatus", "isUpNext")); else -> listOf(rule("readProgress", "isUnread"))
    }
    val pref = e.hold("pref") { Pref(Prefs.raw(), "rowSort", if (s.id == "recent") "addedAt" else if (s.id.startsWith("continue")) "lastReadAt" else "title", { getString("x", null)!! }, { }) to Pref(Prefs.raw(), "rowDir", if (s.id == "want" || s.id == "series") "asc" else "desc", { getString("x", null)!! }, { }) }
    val shelf = e.hold { Shelf(e.scope, { "/books/query" }, { Sort(pref.first.value, pref.second.value) }, base = rules) }
    var searching by e.hold("searching") { mutableStateOf(false) }
    if (shelf.picked != null) SelectFor(shelf) else BooksPage(shelf, { nav.back() }, s.name, null, searching, { searching = it; if (!it && shelf.q.isNotEmpty()) { shelf.q = ""; shelf.reload() } }, title = s.name, sortPref = pref)
}

// Smart scopes

private class Draft(old: J?) {
    val id = old?.int("id")
    var name by mutableStateOf(old?.str("name").orEmpty())
    var icon by mutableStateOf(old?.s("icon") ?: "Sparkles")
    var root by mutableStateOf(old?.o("filter") ?: jo("type" to "group", "join" to "AND", "rules" to emptyList<J>()))
    var sort by mutableStateOf(old?.a("defaultSort")?.firstOrNull()?.let { Sort(it.str("field"), it.str("dir")) })
    var share by mutableStateOf(old?.b("isPublic") == true)
    var kobo by mutableStateOf(old?.b("syncToKobo") == true)
    val first = snapshot()
    fun snapshot() = listOf(name, icon, root, sort, share, kobo)
    val ready: Boolean get() = name.isNotBlank() && countRules(root) > 0
}

private fun countRules(g: J): Int = g.a("rules").sumOf { if (it.str("type") == "group") countRules(it) else 1 }
/** The server refuses groups without a rule. */
private fun prune(g: J): J = g.with("rules" to g.a("rules").mapNotNull { r -> if (r.str("type") == "group") prune(r).takeIf { it.a("rules").isNotEmpty() } else r })

private data class Template(val name: String, val icon: String, val art: ImageVector, val rules: List<J>, val sort: Sort)
private val TEMPLATES = listOf(
    Template("Continue reading", "BookOpen", Lu.BookOpen, listOf(rule("readProgress", "isInProgress")), Sort("lastReadAt", "desc")), Template("Up next in series", "Sparkles", Lu.Sparkles, listOf(rule("seriesStatus", "isUpNext")), Sort("series", "asc")),
    Template("Recently added", "Zap", Lu.Zap, listOf(rule("addedAt", "withinLast", 30)), Sort("addedAt", "desc")), Template("Unread", "Bookmark", Lu.Bookmark, listOf(rule("readProgress", "isUnread")), Sort("addedAt", "desc")),
    Template("Missing metadata", "Tag", Lu.Tag, listOf(rule("metadataScore", "lt", 50)), Sort("metadataScore", "asc")), Template("EPUB only", "BookOpen", Lu.BookText, listOf(rule("format", "includesAny", listOf("epub"))), Sort("title", "asc")), Template("Has a series", "Library", Lu.Layers, listOf(rule("series", "isNotEmpty")), Sort("series", "asc")),
)

fun scopeEditor(old: J?) = Screen("scope-editor") { e ->
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val d = e.hold { Draft(old) }
    var matches by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<String?>(null) }
    var leave by remember { mutableStateOf(false) }
    val close: () -> Unit = { if (d.snapshot() != d.first) leave = true else nav.back() }
    Back { close() }
    LaunchedEffect(d.root) { matches = null; if (countRules(d.root) > 0) { delay(250); matches = runCatching { Books.page("/books/query", jo("filter" to prune(d.root), "sort" to emptyList<J>(), "pagination" to jo("page" to 0, "size" to 1))).total }.getOrNull() } }
    Page(if (old == null) "New smart scope" else "Edit smart scope", close, close = true, actions = {
        SheetAction("Save", d.ready, busy) {
            busy = true
            scope.launch {
                try {
                    val body = joSet("name" to d.name.trim(), "icon" to d.icon, "filter" to prune(d.root), "defaultSort" to listOfNotNull(d.sort?.let { jo("field" to it.field, "dir" to it.dir) }), "isPublic" to d.share, "syncToKobo" to d.kobo)
                    if (d.id == null) Api.post("/smart-scopes", body) else Api.patch("/smart-scopes/${d.id}", body)
                    Bus.send(Event.Shelves); nav.back()
                } catch (x: Exception) { Toasts.show(x.say()) } finally { busy = false }
            }
        }
        Spacer(Modifier.width(6.dp))
    }) {
        item {
            Column {
                Card(pad = PaddingValues(14.dp)) { Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(46.dp).background(pal.quietOn, RoundedCornerShape(12.dp)), Alignment.Center) { Ic(shelfIcon(d.icon).takeIf { it != Lu.Folder } ?: Lu.Sparkles, null, pal.onQuiet, 22.dp) }
                    Column(Modifier.padding(start = 14.dp)) { Text(d.name.ifBlank { "Untitled smart scope" }, style = T.rowBold); Text(if (countRules(d.root) == 0) "Add at least one complete condition" else matches?.let { count(it, "book") + " match now" } ?: "Counting…", style = T.small, color = pal.text2) }
                } }
                if (old == null) {
                    GroupLabel("Start with a template")
                    Card { LazyRow(contentPadding = PaddingValues(10.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) { items(TEMPLATES) { t -> Column(Modifier.width(124.dp).outlined(d.name == t.name).clickable { d.name = t.name; d.icon = t.icon; d.root = jo("type" to "group", "join" to "AND", "rules" to t.rules); d.sort = t.sort }.padding(12.dp)) { Ic(t.art, null, pal.text2, 20.dp); Text(t.name, Modifier.padding(top = 8.dp), style = T.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), minLines = 2) } } } }
                }
                GroupLabel("Identity")
                Card { Box(Modifier.padding(16.dp)) { Input(d.name, { d.name = it }, "Name", Modifier.fillMaxWidth()) }; Line(); LinkRow("Icon", icon = shelfIcon(d.icon)) { sheet = "icon" } }
                GroupLabel("Rules")
                Card { LinkRow("Conditions", icon = Lu.ListFilter, value = "${countRules(d.root)}") { nav.open(conditionsScreen("Conditions", 1, { d.root }) { d.root = it }) } }
                Footnote("Smart scopes update automatically as books begin or stop matching these conditions.")
                GroupLabel("Default sort")
                Card { LinkRow("Sort order", d.sort?.let { "${sortName(it.field)}, ${if (it.dir == "asc") "ascending" else "descending"}" } ?: "No default sort", Lu.ArrowUpDown) { sheet = "sort" } }
                GroupLabel("Options")
                Card { ToggleRow("Share with everyone", d.share, icon = Lu.Users) { d.share = it }; Line(); ToggleRow("Sync to Kobo", d.kobo, icon = Lu.RefreshCw) { d.kobo = it } }
                Footnote("Shared smart scopes can be opened by every BookOrbit user. Only you can reorder them in your account.")
            }
        }
    }
    if (sheet == "icon") Sheet({ sheet = null }, "Icon") { Card { IconGrid(d.icon) { d.icon = it } } }
    if (sheet == "sort") Sheet({ sheet = null }, "Sort order") {
        Card { CheckRow("No default sort", d.sort == null) { d.sort = null }; SORTS.forEach { (id, n) -> Line(); CheckRow(n, d.sort?.field == id) { d.sort = Sort(id, d.sort?.dir ?: "asc") } } }
        d.sort?.let { s -> Gap(16.dp); Segmented(listOf(Seg("asc", "Ascending"), Seg("desc", "Descending")), s.dir) { d.sort = s.copy(dir = it) } }
    }
    if (leave) Confirm("Discard changes?", null, "Discard", onClose = { leave = false }) { nav.back() }
}

fun conditionsScreen(title: String, depth: Int, get: () -> J, set: (J) -> Unit): Screen = Screen("conditions:$depth") { _ ->
    val nav = LocalNav.current
    val g = get()
    val rules = g.a("rules")
    var editing by remember { mutableStateOf<Int?>(null) }
    fun put(list: List<J>) = set(g.with("rules" to list))
    Page(title, { nav.back() }) {
        item {
            Column {
                Segmented(listOf(Seg("AND", "All conditions"), Seg("OR", "Any condition")), g.str("join", "AND")) { set(g.with("join" to it)) }
                Text(if (g.str("join", "AND") == "AND") "Every condition must match." else "A book can match any condition.", Modifier.padding(horizontal = 4.dp, vertical = 10.dp), style = T.small, color = pal.text2)
                if (rules.isEmpty()) Card { Empty(Lu.ListFilter, "No conditions", "Add a condition or a nested rule group.") } else Card {
                    rules.forEachIndexed { i, r ->
                        if (i > 0) Line()
                        val nested = r.str("type") == "group"
                        val open = { if (nested) nav.open(conditionsScreen("Rule group", depth + 1, { get().a("rules").getOrElse(i) { r } }) { n -> val now = get(); set(now.with("rules" to now.a("rules").mapIndexed { k, x -> if (k == i) n else x })) }) else editing = i }
                        CardRow(if (nested) (if (r.str("join") == "OR") "Match any" else "Match all") else fieldName(r.str("field")), if (nested) count(countRules(r), "nested condition") else ruleText(r), if (nested) Lu.Layers else null, onClick = open) {
                            MenuBtn(Lu.EllipsisVertical, "Condition actions", listOf(block(Item("Edit", Lu.Pencil, onClick = open)), block(Item("Remove", Lu.Trash2, danger = true) { put(rules.filterIndexed { k, _ -> k != i }) })))
                        }
                    }
                }
                Gap(16.dp)
                Card { ActionRow("Add condition", Lu.Plus, accent = true) { editing = -1 }; if (depth < 5) { Line(); ActionRow("Add rule group", Lu.Layers, accent = true) { put(rules + jo("type" to "group", "join" to "AND", "rules" to emptyList<J>())) } } }
            }
        }
    }
    editing?.let { i -> ConditionSheet(rules.getOrNull(i), { editing = null }) { r -> put(if (i < 0) rules + r else rules.mapIndexed { k, x -> if (k == i) r else x }) } }
}

// Fields a condition can use, with what each accepts

private enum class V { Text, Number, Date, Names, None, Fixed, Stars }
private data class F(val id: String, val name: String, val ops: List<String>, val kind: V, val names: String? = null, val fixed: List<Pair<String, String>> = emptyList())

private val TEXT = listOf("contains", "notContains", "startsWith", "endsWith", "eq", "notEq", "isEmpty", "isNotEmpty")
private val NUMBER = listOf("eq", "notEq", "gt", "gte", "lt", "lte", "between", "isEmpty", "isNotEmpty")
private val DATE = listOf("before", "after", "between", "withinLast", "moreThanAgo", "isEmpty", "isNotEmpty")
private val MANY = listOf("includesAny", "includesAll", "excludesAll", "isEmpty", "isNotEmpty")
private val SOME = listOf("includesAny", "excludesAll", "isEmpty", "isNotEmpty")
private val WORDS = listOf("contains", "notContains", "eq", "notEq", "includesAny", "excludesAll", "isEmpty", "isNotEmpty")
private val PRESENT = listOf("isMissing", "isPresent")

private val FIELDS: List<Pair<String, List<F>>> = listOf(
    "Reading" to listOf(
        F("startedAt", "Date started", DATE, V.Date), F("finishedAt", "Date finished", DATE, V.Date), F("rating", "Rating", listOf("eq", "gt", "gte", "lt", "lte", "isEmpty", "isNotEmpty"), V.Stars), F("communityRating", "Community rating", NUMBER, V.Number), F("communityRatingCount", "Community review count", NUMBER, V.Number),
        F("readProgress", "Reading progress", listOf("isUnread", "isInProgress", "isFinished"), V.None), F("readStatus", "Read status", SOME, V.Fixed, fixed = app.perigee.data.Status.entries.map { it.key to it.label }), F("seriesStatus", "Series status", listOf("isUpNext", "hasGaps"), V.None),
    ),
    "Book details" to listOf(
        F("title", "Title", TEXT, V.Text), F("publisher", "Publisher", WORDS, V.Text, "publishers"), F("language", "Language", listOf("eq", "notEq", "includesAny", "excludesAll", "isEmpty", "isNotEmpty"), V.Text, "languages"), F("series", "Series", WORDS, V.Text, "series"), F("seriesIndex", "Series index", NUMBER, V.Number),
        F("publishedDate", "Published date", DATE, V.Date), F("publishedYear", "Published year", NUMBER, V.Number), F("originalPublishedYear", "First published", NUMBER, V.Number), F("pageCount", "Page count", NUMBER - listOf("eq", "notEq"), V.Number), F("author", "Author", MANY, V.Names, "authors"),
        F("authorGender", "Author gender", SOME, V.Fixed, fixed = listOf("female" to "Female", "male" to "Male", "non_binary" to "Non-binary")), F("narrator", "Narrator", MANY, V.Names, "narrators"), F("storyArc", "Story arc", MANY, V.Names, "story-arcs"), F("genre", "Genre", MANY, V.Names, "genres"), F("tag", "Tag", MANY, V.Names, "tags"),
        F("description", "Description", listOf("isEmpty", "isNotEmpty"), V.None), F("isbn", "ISBN", listOf("isEmpty", "isNotEmpty", "eq"), V.Text),
    ),
    "Library and files" to listOf(
        F("library", "Library", listOf("includesAny", "excludesAll"), V.Fixed, "libraries"), F("collection", "Collection", SOME, V.Fixed, "collections"),
        F("format", "Format", listOf("includesAny", "excludesAll"), V.Fixed, fixed = (listOf("read-along" to "Read-along") + (app.perigee.data.EBOOKS - setOf("fbz", "txt") + app.perigee.data.DOCUMENTS + app.perigee.data.COMICS - "cbx" + app.perigee.data.AUDIO).map { it to it.uppercase() })),
        F("storyGuide", "Story guide", PRESENT, V.None), F("fileSize", "Primary file size", NUMBER, V.Number), F("addedAt", "Added date", DATE - listOf("isEmpty", "isNotEmpty"), V.Date), F("fileAvailability", "File availability", PRESENT, V.None), F("cover", "Cover", PRESENT, V.None), F("audioCover", "Audiobook cover", PRESENT, V.None),
    ),
    "Metadata" to listOf(F("metadataScore", "Metadata score", NUMBER - listOf("eq", "notEq"), V.Number), F("lockStatus", "Lock status", listOf("isLocked", "isUnlocked"), V.None)),
    "CAWPILE rating" to listOf(
        F("cawpileScore", "CAWPILE score", NUMBER, V.Number), F("cawpileKind", "CAWPILE kind", listOf("eq", "notEq"), V.Fixed, fixed = listOf("fiction" to "Fiction", "nonfiction" to "Non-fiction")), F("cawpileC", "CAWPILE C, characters / credibility", NUMBER, V.Number), F("cawpileA", "CAWPILE A, atmosphere / authenticity", NUMBER, V.Number),
        F("cawpileW", "CAWPILE W, writing", NUMBER, V.Number), F("cawpileP", "CAWPILE P, plot / personal impact", NUMBER, V.Number), F("cawpileI", "CAWPILE I, intrigue", NUMBER, V.Number), F("cawpileL", "CAWPILE L, logic", NUMBER, V.Number), F("cawpileE", "CAWPILE E, enjoyment", NUMBER, V.Number),
    ),
)
private val OPS = mapOf(
    "contains" to "Contains", "notContains" to "Does not contain", "startsWith" to "Starts with", "endsWith" to "Ends with", "eq" to "Is", "notEq" to "Is not", "isEmpty" to "Is empty", "isNotEmpty" to "Is not empty", "gt" to "Greater than", "gte" to "At least", "lt" to "Less than", "lte" to "At most", "between" to "Between",
    "includesAny" to "Includes any of", "includesAll" to "Includes all of", "excludesAll" to "Excludes all of", "before" to "Before", "after" to "After", "withinLast" to "Within last", "moreThanAgo" to "More than … ago", "isMissing" to "Is missing", "isPresent" to "Is present", "isUnread" to "Is unread", "isInProgress" to "Is in progress", "isFinished" to "Is finished",
    "isLocked" to "Is locked", "isUnlocked" to "Is unlocked", "isUpNext" to "Is up next", "hasGaps" to "Has gaps", "isTrue" to "Is yes", "isFalse" to "Is no",
)
private val NO_VALUE = setOf("isEmpty", "isNotEmpty", "isMissing", "isPresent", "isUnread", "isInProgress", "isFinished", "isLocked", "isUnlocked", "isUpNext", "hasGaps", "isTrue", "isFalse")
private val LISTS = setOf("includesAny", "includesAll", "excludesAll")

/** Fields an administrator added to the server. */
private var custom: List<F> = emptyList()
private suspend fun loadCustom() {
    runCatching {
        custom = Api.get("/custom-metadata/fields/active").let { e -> e.objects().ifEmpty { e.objOrEmpty().a("items") } }.map { f ->
            val (ops, kind) = when (f.str("type")) { "number" -> NUMBER to V.Number; "date" -> DATE to V.Date; "boolean" -> listOf("isTrue", "isFalse", "isEmpty", "isNotEmpty") to V.None; else -> TEXT to V.Text }
            F("custom:${f.int("id")}", f.s("label") ?: f.str("name"), ops, kind)
        }
    }
}
private fun all() = FIELDS.flatMap { it.second } + custom
private fun fieldName(id: String) = all().firstOrNull { it.id == id }?.name ?: id

private fun ruleText(r: J): String {
    val op = OPS[r.str("operator")] ?: r.str("operator")
    val f = all().firstOrNull { it.id == r.str("field") }
    fun one(v: JsonElement?): String = (v as? JsonPrimitive)?.content.orEmpty().let { c -> f?.fixed?.firstOrNull { it.first == c }?.second ?: c }
    val v = r["value"]
    val value = when (v) { null -> ""; is JsonArray -> v.joinToString(", ") { one(it) }; else -> one(v) }
    return when (r.str("operator")) { "withinLast" -> "Within the last $value days"; "moreThanAgo" -> "More than $value days ago"; "between" -> "Between $value and ${one(r["valueTo"])}"; else -> "$op $value".trim() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConditionSheet(old: J?, onClose: () -> Unit, onApply: (J) -> Unit) {
    var turn by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { loadCustom(); turn++ }
    var field by remember { mutableStateOf(old?.str("field") ?: "title") }
    val f = remember(field, turn) { all().firstOrNull { it.id == field } ?: all().first() }
    var op by remember { mutableStateOf(old?.str("operator") ?: "contains") }
    var one by remember { mutableStateOf((old?.get("value") as? JsonPrimitive)?.content.orEmpty()) }
    var two by remember { mutableStateOf((old?.get("valueTo") as? JsonPrimitive)?.content.orEmpty()) }
    var many by remember { mutableStateOf(old?.sl("value").orEmpty().toSet()) }
    var names by remember { mutableStateOf(false) }
    var fixed by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    LaunchedEffect(f) { fixed = when (f.names) { "libraries" -> runCatching { Books.libraries().map { it.str("name") to it.str("name") } }.getOrDefault(emptyList()); "collections" -> runCatching { Books.collections().map { it.str("name") to it.str("name") } }.getOrDefault(emptyList()); else -> f.fixed } }
    val days = op == "withinLast" || op == "moreThanAgo"
    val list = op in LISTS
    val none = f.kind == V.None || op in NO_VALUE
    val number = f.kind == V.Number || f.kind == V.Stars || days
    fun ok(v: String) = if (number) v.toDoubleOrNull() != null else v.isNotBlank()
    val ready = none || (if (list) many.isNotEmpty() else ok(one) && (op != "between" || ok(two)))
    fun value(v: String): Any = if (number) v.toDouble().let { if (it % 1 == 0.0) it.toLong() else it } else v
    Sheet(onClose, "Condition", left = { c -> TextBtn("Cancel", onClick = c) }, right = { c ->
        SheetAction("Apply", ready) {
            val v: Any? = when { none -> null; list -> many.toList(); else -> value(one.trim()) }
            onApply(rule(f.id, op, v, if (op == "between" && !none) value(two.trim()) else null)); c()
        }
    }) {
        GroupLabel("Condition")
        Card {
            var open by remember { mutableStateOf(false) }
            Box { CardRow("Field", onClick = { open = true }) { Text(f.name, Modifier.weight(1.4f), color = pal.accent, textAlign = androidx.compose.ui.text.style.TextAlign.End); Ic(Lu.ChevronsUpDown, null, pal.accent, 16.dp) }
                Menu(open, (FIELDS + if (custom.isNotEmpty()) listOf("Custom fields" to custom) else emptyList()).map { (n, fs) -> Block(fs.map { x -> Item(x.name, checked = x.id == field) { field = x.id; if (op !in x.ops) op = x.ops.first(); one = ""; two = ""; many = emptySet() } }, n) }, 240) { open = false } }
            Line()
            DropdownRow("Operator", f.ops.map { it to (OPS[it] ?: it) }, op) { op = it }
        }
        if (!none) {
            GroupLabel("Value")
            when {
                list && (f.kind == V.Fixed) -> Chips { fixed.forEach { (id, n) -> Chip(n, id in many) { many = many.flip(id) } } }
                list -> Card { LinkRow(many.joinToString(", ").ifEmpty { "Choose ${f.names ?: "values"}" }) { names = true } }
                f.kind == V.Fixed -> Chips { fixed.forEach { (id, n) -> Chip(n, id == one) { one = id } } }
                f.kind == V.Stars && op != "between" -> Card(pad = PaddingValues(18.dp)) { Stars(one.toDoubleOrNull(), 34.dp, gap = 6.dp) { one = app.perigee.core.trim(it) } }
                f.kind == V.Date && !days -> Card { DateRow(if (op == "between") "From" else "Date", one) { one = it }; if (op == "between") { Line(); DateRow("To", two) { two = it } } }
                else -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    TextArea(one, { one = it }, if (days) "Number of days" else f.name, lines = 1)
                    if (op == "between") TextArea(two, { two = it }, "And", lines = 1)
                    if (number && one.isNotEmpty() && one.toDoubleOrNull() == null) Text("Type a number", style = T.small, color = pal.warn)
                }
            }
        }
    }
    if (names) PickNames(f.names ?: "tags", many, { names = false }) { many = it }
}

/** A row that opens the phone's date picker. Dates are kept as 2026-12-24. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateRow(label: String, value: String, clear: Boolean = false, onChange: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    CardRow(label, icon = Lu.Calendar, value = runCatching { LocalDate.parse(value).monthDayYear() }.getOrDefault("Choose"), onClick = { open = true }) { if (clear && value.isNotEmpty()) IconBtn(Lu.X, "Clear date", size = 18.dp) { onChange("") } }
    if (open) {
        val state = rememberDatePickerState(runCatching { LocalDate.parse(value).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() }.getOrNull(), yearRange = 1000..2100)
        DatePickerDialog({ open = false }, { TextBtn("OK") { state.selectedDateMillis?.let { onChange(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toString()) }; open = false } }, dismissButton = { TextBtn("Cancel") { open = false } }) { DatePicker(state) }
    }
}
