package app.perigee.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import app.perigee.ui.kit.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.perigee.core.Bus
import app.perigee.core.Event
import app.perigee.core.J
import app.perigee.core.Toasts
import app.perigee.core.a
import app.perigee.core.b
import app.perigee.core.count
import app.perigee.core.d
import app.perigee.core.dbl
import app.perigee.core.i
import app.perigee.core.int
import app.perigee.core.jo
import app.perigee.core.joSet
import app.perigee.core.l
import app.perigee.core.languageName
import app.perigee.core.o
import app.perigee.core.obj
import app.perigee.core.objOrEmpty
import app.perigee.core.objects
import app.perigee.core.plain
import app.perigee.core.s
import app.perigee.core.say
import app.perigee.core.sl
import app.perigee.core.str
import app.perigee.core.toJson
import app.perigee.core.trim
import app.perigee.data.Book
import app.perigee.data.Books
import app.perigee.data.Kind
import app.perigee.net.Api
import app.perigee.ui.Loader
import app.perigee.ui.LocalNav
import app.perigee.ui.Lu
import app.perigee.ui.Screen
import app.perigee.ui.kit.*
import app.perigee.ui.theme.T
import app.perigee.ui.theme.pal
import coil3.compose.AsyncImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

/** The id fields the server keeps for each site, and the lock that belongs to each. */
val ID_FIELDS = linkedMapOf(
    "google" to "googleBooksId", "goodreads" to "goodreadsId", "amazon" to "amazonId", "hardcover" to "hardcoverId", "openLibrary" to "openLibraryId", "itunes" to "itunesId", "kobo" to "koboId", "audible" to "audibleId",
    "librofm" to "librofmId", "comicvine" to "comicvineId", "ranobedb" to "ranobedbId", "lubimyczytac" to "lubimyczytacId", "aladin" to "aladinId",
)
private val COMIC_LISTS = listOf(Triple("pencillers", "Pencils", "comicPencillers"), Triple("inkers", "Inks", "comicInkers"), Triple("colorists", "Colours", "comicColorists"), Triple("letterers", "Letters", "comicLetterers"), Triple("coverArtists", "Cover artists", "comicCoverArtists"), Triple("characters", "Characters", "comicCharacters"), Triple("teams", "Teams", "comicTeams"), Triple("locations", "Locations", "comicLocations"), Triple("storyArcs", "Story arcs", "comicStoryArcs"))

data class SeriesDraft(val name: String, val unit: String?, val number: String, val total: String)
/** A cover that is chosen but not saved yet. */
sealed interface NewCover { data class FromUrl(val url: String) : NewCover; data class FromPhone(val uri: Uri) : NewCover; data object FromFile : NewCover }

/** The edit form. Nothing reaches the server before Save. */
class EditModel(val id: Int, private val scope: CoroutineScope) {
    var detail by mutableStateOf<J?>(null)
    var error by mutableStateOf<Throwable?>(null)
    val text = mutableStateMapOf<String, String>()
    val lists = mutableStateMapOf<String, List<String>>()
    val ids = mutableStateMapOf<String, String>()
    val series = mutableStateListOf<SeriesDraft>()
    var dateMode by mutableStateOf("year")
    var abridged by mutableStateOf(false)
    var locks by mutableStateOf<Set<String>>(emptySet())
    var cover by mutableStateOf<NewCover?>(null)
    var rating by mutableStateOf<Double?>(null)
    var community by mutableStateOf<List<J>>(emptyList())
    var busy by mutableStateOf<String?>(null)
    var notice by mutableStateOf<String?>(null)
    var review by mutableStateOf<Proposal?>(null)
    private var first: List<Any?> = emptyList()

    init { load() }
    fun load() = scope.launch { try { detail = Books.detail(id).also(::fill); error = null } catch (e: Exception) { error = e } }

    fun fill(d: J) {
        for (k in listOf("title", "subtitle", "description", "publisher", "editionName", "publishedDate", "language", "isbn13", "isbn10")) text[k] = d.s(k).orEmpty()
        for (k in listOf("publishedYear", "originalPublishedYear", "pageCount")) text[k] = d.i(k)?.toString().orEmpty()
        dateMode = if (d.s("publishedDate").isNullOrEmpty()) "year" else "date"
        lists["authors"] = d.a("authors").mapNotNull { it.s("name") }; lists["genres"] = d.sl("genres"); lists["tags"] = d.sl("tags")
        val audio = d.o("audioMetadata")
        lists["narrators"] = audio?.a("narrators")?.mapNotNull { it.s("name") }.orEmpty()
        val secs = audio?.d("durationSeconds")?.toLong()
        text["hr"] = secs?.let { "${it / 3600}" }.orEmpty(); text["min"] = secs?.let { "${it % 3600 / 60}" }.orEmpty(); text["sec"] = secs?.let { "${it % 60}" }.orEmpty()
        abridged = audio?.b("abridged") == true
        ids.clear(); ID_FIELDS.keys.forEach { k -> ids[k] = d.obj("providerIds").s(k).orEmpty() }; ids["hardcoverEdition"] = d.s("hardcoverEditionId").orEmpty()
        series.clear(); series += d.a("seriesMemberships").map { SeriesDraft(it.str("seriesName"), it.s("unit"), it.s("seriesIndex").orEmpty(), it.i("expectedBookCount")?.toString().orEmpty()) }
        val comic = d.o("comicMetadata"); text["issueNumber"] = comic?.s("issueNumber").orEmpty(); text["volumeName"] = comic?.s("volumeName").orEmpty(); COMIC_LISTS.forEach { (k, _, _) -> lists[k] = comic?.sl(k).orEmpty() }
        locks = d.sl("lockedFields").toSet(); rating = d.d("ratingExact") ?: d.d("rating"); community = d.a("communityRatings"); cover = null
        first = snapshot()
    }
    private fun snapshot(): List<Any?> = listOf(text.toMap(), lists.toMap(), ids.toMap(), series.toList(), abridged, locks, cover, rating, community, dateMode)
    val changed: Boolean get() = detail != null && snapshot() != first
    fun revert() { detail?.let(::fill) }

    val hasAudio: Boolean get() = detail?.let { Book.of(it).hasAudio } == true
    val comic: Boolean get() = detail?.let { Book.of(it).primary?.kind == Kind.Comic || it.o("comicMetadata") != null } == true

    /** Fields that count for the score and are empty now. */
    val missing: List<Pair<String, String>> get() = listOf("title" to "Title", "authors" to "Authors", "description" to "Description", "genres" to "Genres", "isbn13" to "ISBN", "publisher" to "Publisher", "publishedYear" to "Published", "language" to "Language", "pageCount" to "Pages", "tags" to "Tags")
        .filter { (k, _) -> if (k in lists) lists[k].isNullOrEmpty() else if (k == "publishedYear") text[k].isNullOrBlank() && text["publishedDate"].isNullOrBlank() else text[k].isNullOrBlank() } + (if (rating == null) listOf("rating" to "Your rating") else emptyList()) + (if (detail?.s("coverSource") == null && cover == null) listOf("cover" to "Cover") else emptyList())

    private fun body(): J {
        val d = detail!!
        val out = LinkedHashMap<String, Any?>()
        fun str(k: String) { val v = text[k].orEmpty().trim().ifEmpty { null }; if (v != d.s(k)?.ifEmpty { null }) out[k] = v }
        fun num(k: String) { val v = text[k].orEmpty().toIntOrNull(); if (v != d.i(k)) out[k] = v }
        listOf("title", "subtitle", "description", "publisher", "editionName", "language", "isbn13", "isbn10").forEach(::str)
        num("originalPublishedYear"); num("pageCount")
        if (dateMode == "year") { val y = text["publishedYear"]?.toIntOrNull(); if (y != d.i("publishedYear") || !d.s("publishedDate").isNullOrEmpty()) { out["publishedYear"] = y; out["publishedDate"] = null } } else { val v = text["publishedDate"]?.ifBlank { null }; if (v != d.s("publishedDate")) { out["publishedDate"] = v; out["publishedYear"] = v?.take(4)?.toIntOrNull() } }
        if (lists["authors"] != d.a("authors").mapNotNull { it.s("name") }) out["authors"] = lists["authors"]
        for (k in listOf("genres", "tags")) if (lists[k] != d.sl(k)) out[k] = lists[k]
        val was = d.a("seriesMemberships").map { SeriesDraft(it.str("seriesName"), it.s("unit"), it.s("seriesIndex").orEmpty(), it.i("expectedBookCount")?.toString().orEmpty()) }
        if (series.toList() != was) out["seriesMemberships"] = series.filter { it.name.isNotBlank() }.map { s -> jo("seriesName" to s.name.trim(), "seriesIndex" to s.number.trim().ifEmpty { null }, "unit" to s.unit, "expectedBookCount" to s.total.toIntOrNull()) }
        ID_FIELDS.forEach { (k, field) -> val v = ids[k].orEmpty().trim().ifEmpty { null }; if (v != d.obj("providerIds").s(k)) out[field] = v }
        ids["hardcoverEdition"].orEmpty().trim().ifEmpty { null }.let { if (it != d.s("hardcoverEditionId")) out["hardcoverEditionId"] = it }
        if (community != d.a("communityRatings")) out["communityRatings"] = community.map { joSet("provider" to it.str("provider"), "rating" to it.dbl("rating"), "ratingCount" to it.l("ratingCount")) }
        if (hasAudio) {
            val a = d.o("audioMetadata"); val audio = LinkedHashMap<String, Any?>()
            if (lists["narrators"] != a?.a("narrators")?.mapNotNull { it.s("name") }.orEmpty()) audio["narrators"] = lists["narrators"]
            val secs = listOf("hr" to 3600, "min" to 60, "sec" to 1).sumOf { (k, m) -> (text[k]?.toIntOrNull() ?: 0) * m }.takeIf { it > 0 }
            if (secs != a?.d("durationSeconds")?.toInt()) audio["durationSeconds"] = secs
            if (abridged != (a?.b("abridged") == true)) audio["abridged"] = abridged
            if (audio.isNotEmpty()) out["audioMetadata"] = audio
        }
        if (comic) {
            val c = d.o("comicMetadata"); val now = LinkedHashMap<String, Any?>()
            for (k in listOf("issueNumber", "volumeName")) { val v = text[k].orEmpty().trim().ifEmpty { null }; if (v != c?.s(k)) now[k] = v }
            COMIC_LISTS.forEach { (k, _, _) -> if (lists[k] != c?.sl(k).orEmpty()) now[k] = lists[k] }
            if (now.isNotEmpty()) out["comicMetadata"] = now
        }
        return out.toJson().objOrEmpty()
    }

    fun save(context: android.content.Context, done: () -> Unit) = scope.launch {
        busy = "save"
        try {
            val changes = body()
            Api.patch("/books/$id/metadata-and-locks", if (changes.isEmpty()) jo("lockedFields" to locks.toList()) else jo("metadata" to changes, "lockedFields" to locks.toList()))
            when (val c = cover) {
                is NewCover.FromUrl -> Api.post("/books/$id/cover/from-url", jo("url" to c.url))
                is NewCover.FromPhone -> withContext(Dispatchers.IO) { val r = context.contentResolver; val bytes = r.openInputStream(c.uri)!!.use { it.readBytes() }; Api.multipart("POST", "/books/$id/cover", "cover", r.getType(c.uri) ?: "image/jpeg", bytes.toRequestBody((r.getType(c.uri) ?: "image/jpeg").toMediaType())) }
                NewCover.FromFile -> Api.post("/books/$id/re-extract-cover", null, "replaceCustom" to true)
                null -> Unit
            }
            if (rating != (detail?.d("ratingExact") ?: detail?.d("rating"))) Books.rate(id, rating)
            Bus.send(Event.Books(setOf(id)))
            Toasts.show("Saved")
            done()
        } catch (e: Exception) { Toasts.show(e.say()) } finally { busy = null }
    }

    fun fromFile() = scope.launch {
        busy = "file"
        try {
            val p = proposalOf(Api.live("/books/$id/metadata-from-file").objOrEmpty(), null)
            val empty = p.filterKeys { isEmpty(it) && it != "cover" }
            if (empty.isEmpty()) notice = "The file has nothing this book is missing." else { empty.forEach { (k, v) -> take(k, v, "replace") }; notice = "Filled in from the file: ${empty.keys.joinToString(", ") { fieldLabel(it).lowercase() }}. Save to keep it." }
        } catch (e: Exception) { notice = e.say() } finally { busy = null }
    }

    fun autoFill() = scope.launch {
        busy = "auto"
        try { val r = Api.post("/books/$id/refresh-metadata", null, "preview" to true).objOrEmpty(); val m = proposalOf(r.obj("metadata"), null); if (m.isEmpty()) notice = "No provider had anything for this book." else review = Proposal("Review auto-fill", "Auto-fill", "What the library's field rules would set for this book, taken from each provider in its order. Use what's right.", "Auto-fill", m) } catch (e: Exception) { notice = e.say() } finally { busy = null }
    }

    // What the form holds now, for comparing with what a site says

    fun current(key: String): JsonElement? = when (key) {
        "authors", "narrators", "genres" -> lists[key]?.takeIf { it.isNotEmpty() }?.toJson()
        "published" -> (if (dateMode == "date") text["publishedDate"] else text["publishedYear"])?.ifBlank { null }?.let(::JsonPrimitive)
        "series" -> series.filter { it.name.isNotBlank() }.takeIf { it.isNotEmpty() }?.joinToString(", ") { it.name + if (it.number.isNotEmpty()) " #${it.number}" else "" }?.let(::JsonPrimitive)
        "duration" -> listOf("hr" to 3600, "min" to 60, "sec" to 1).sumOf { (k, m) -> (text[k]?.toIntOrNull() ?: 0) * m }.takeIf { it > 0 }?.let(::JsonPrimitive)
        "abridged" -> JsonPrimitive(abridged)
        "cover" -> detail?.s("coverSource")?.let(::JsonPrimitive)
        "community" -> null
        else -> text[key]?.ifBlank { null }?.let(::JsonPrimitive)
    }
    fun isEmpty(key: String) = current(key) == null
    fun same(key: String, v: JsonElement): Boolean = when (key) {
        "community" -> v.objOrEmpty().let { n -> community.any { it.s("provider") == n.s("provider") && kotlin.math.abs(it.dbl("rating") - n.dbl("rating")) < .05 } }
        "cover" -> false
        "authors", "narrators", "genres" -> show(key, current(key)).equals(show(key, v), true)
        "published" -> { val a = (current(key) as? JsonPrimitive)?.content; val b = (v as JsonPrimitive).content; a == b || a?.take(4) == b }
        "language" -> languageName((current(key) as? JsonPrimitive)?.content) == languageName((v as JsonPrimitive).content)
        "series" -> show(key, current(key)) == show(key, v)
        else -> plain((current(key) as? JsonPrimitive)?.content) == plain((v as? JsonPrimitive)?.content)
    }

    /** Puts one value in the form. */
    fun take(key: String, v: JsonElement, genres: String) {
        fun words() = (v as? JsonArray)?.map { (it as JsonPrimitive).content }.orEmpty()
        val one = (v as? JsonPrimitive)?.content.orEmpty()
        when (key) {
            "authors", "narrators" -> lists[key] = words()
            "genres" -> lists[key] = if (genres == "merge") (lists[key].orEmpty() + words()).distinctBy { it.lowercase() } else words()
            "published" -> if (one.length == 10) { dateMode = "date"; text["publishedDate"] = one } else { dateMode = "year"; text["publishedYear"] = one }
            "series" -> { val list = v.objects(); series.clear(); series += list.map { SeriesDraft(it.str("seriesName"), it.s("unit"), it.s("seriesIndex").orEmpty(), "") } }
            "duration" -> one.toDoubleOrNull()?.toInt()?.let { text["hr"] = "${it / 3600}"; text["min"] = "${it % 3600 / 60}"; text["sec"] = "${it % 60}" }
            "abridged" -> abridged = one == "true"
            "cover" -> cover = NewCover.FromUrl(one)
            "community" -> v.objOrEmpty().let { n -> community = community.filter { it.s("provider") != n.s("provider") } + n }
            "description" -> text[key] = plain(one)
            else -> text[key] = one
        }
    }
}

fun fieldLabel(key: String) = when (key) { "title" -> "Title"; "subtitle" -> "Subtitle"; "authors" -> "Authors"; "narrators" -> "Narrators"; "description" -> "Description"; "publisher" -> "Publisher"; "published" -> "Published"; "originalPublishedYear" -> "First published"; "language" -> "Language"; "pageCount" -> "Pages"; "isbn13" -> "ISBN-13"; "isbn10" -> "ISBN-10"; "genres" -> "Genres"; "series" -> "Series"; "duration" -> "Duration"; "abridged" -> "Abridged"; "cover" -> "Cover"; "community" -> "Community rating"; else -> key }

fun show(key: String, v: JsonElement?): String = when {
    v == null || v is JsonNull -> "Not set"
    v is JsonArray && key == "series" -> v.objects().joinToString(", ") { it.str("seriesName") + (it.s("seriesIndex")?.let { n -> " #$n" } ?: "") }
    v is JsonArray -> v.joinToString(", ") { (it as? JsonPrimitive)?.content.orEmpty() }
    key == "community" -> v.objOrEmpty().let { r -> "${trim(r.dbl("rating"), 1)} / 5" + (r.l("ratingCount")?.let { " (${app.perigee.core.grouped(it)} ratings)" } ?: "") }
    key == "duration" -> (v as JsonPrimitive).content.toDoubleOrNull()?.let { app.perigee.core.spanSeconds(it.toLong()) }.orEmpty()
    key == "abridged" -> if ((v as JsonPrimitive).content == "true") "Yes" else "No"
    key == "language" -> (v as JsonPrimitive).content.let { languageName(it) ?: it }
    key == "description" -> plain((v as JsonPrimitive).content)
    else -> (v as? JsonPrimitive)?.content.orEmpty()
}

/** What a site or a file says, by the names the form uses. */
fun proposalOf(m: J, provider: String?): Map<String, JsonElement> = buildMap {
    fun put(key: String, v: JsonElement?) { if (v != null && v !is JsonNull && !(v is JsonArray && v.isEmpty()) && !(v is JsonPrimitive && v.content.isBlank())) this.put(key, v) }
    put("cover", m["coverUrl"])
    for (k in listOf("title", "subtitle", "authors", "description", "publisher")) put(k, m[k])
    put("published", m.s("publishedDate")?.takeIf { it.length == 10 }?.let(::JsonPrimitive) ?: m["publishedYear"])
    for (k in listOf("originalPublishedYear", "language", "pageCount", "isbn13", "isbn10", "genres")) put(k, m[k])
    put("series", (m["seriesMemberships"] as? JsonArray)?.takeIf { it.isNotEmpty() } ?: m.s("seriesName")?.let { JsonArray(listOf(joSet("seriesName" to it, "seriesIndex" to m.s("seriesIndex")))) })
    val audio = m.o("audioMetadata")
    put("narrators", audio?.get("narrators") ?: m["narrators"]); put("duration", audio?.get("durationSeconds") ?: m["durationSeconds"]); put("abridged", audio?.get("abridged") ?: m["abridged"])
    if (m.d("communityRating") != null && provider != null) put("community", joSet("provider" to provider, "rating" to m.dbl("communityRating"), "ratingCount" to m.l("communityRatingCount")))
    else m.a("communityRatings").firstOrNull()?.let { put("community", it) }
}

class Proposal(val title: String, val head: String, val intro: String?, val source: String, val values: Map<String, JsonElement>, val others: List<Pair<String, Map<String, JsonElement>>> = emptyList(), val provider: Pair<String, String>? = null, val tags: List<String> = emptyList(), val coverSize: Pair<Int, Int>? = null)

fun editScreen(id: Int): Screen = Screen("edit:$id", full = true) { e -> EditPage(e.hold { EditModel(id, e.scope) }) }

@Composable
private fun EditPage(m: EditModel) {
    val nav = LocalNav.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    var leave by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf(false) }
    var covers by remember { mutableStateOf(false) }
    var longText by remember { mutableStateOf(false) }
    val close: () -> Unit = { if (m.changed) leave = true else nav.back() }
    Back { close() }
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let { u -> m.cover = NewCover.FromPhone(u) } }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { u -> m.cover = NewCover.FromPhone(u) } }
    val d = m.detail
    val running = m.busy != null
    Page("Edit book", close, d?.s("title"), list, close = true, actions = {
        val write = d?.o("fileWriteStatus")
        MenuBtn(Lu.EllipsisVertical, "Edit menu", listOf(
            block(Item("Load from file", Lu.FileDown, enabled = !running) { m.fromFile() },
                Item("Write to file and rename", Lu.FilePen, if (write?.b("enabled") != true) "Writing to files is turned off for this library." else null, enabled = !running && write?.b("enabled") == true && !m.changed) { scope.launch { m.busy = "write"; try { Api.post("/books/${m.id}/write-and-rename"); m.notice = "The details are now in the file." ; Bus.send(Event.Books(setOf(m.id))); m.load() } catch (x: Exception) { m.notice = x.say() } finally { m.busy = null } } }),
            block(Item("Lock all fields", Lu.Lock) { m.locks = ALL_LOCKS(m).toSet() }, Item("Unlock all fields", Lu.LockOpen, enabled = m.locks.isNotEmpty()) { m.locks = emptySet() }),
            block(if (m.changed) Item("Revert changes", Lu.Undo2, danger = true) { m.revert() } else null),
        ).filter { it.items.isNotEmpty() })
        SheetAction("Save", m.changed && !running, m.busy == "save") { m.save(context) { nav.back() } }
        Spacer(Modifier.width(6.dp))
    }) {
        if (d == null) { item { if (m.error != null) Failed(m.error!!.say()) { m.load() } else Loading() }; return@Page }
        item("top") {
            Column {
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.spacedBy(10.dp)) {
                    PrimaryBtn("Search providers", Modifier.weight(1.5f), Lu.Search, enabled = !running) { search = true }
                    if (m.busy == "auto") Box(Modifier.weight(1f).heightIn(min = 52.dp), Alignment.Center) { Blob(30.dp) } else QuietBtn("Auto-fill", Modifier.weight(1f), Lu.WandSparkles, enabled = !running) { m.autoFill() }
                }
                m.notice?.let { Gap(10.dp); Notice(it, onClose = { m.notice = null }) }
                Row(Modifier.fillMaxWidth().padding(top = 14.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    val score = d.i("metadataScore") ?: 0
                    Row(verticalAlignment = Alignment.CenterVertically) { Ring(score / 100f, 20.dp, if (score >= 80) pal.good else if (score >= 55) pal.warn else pal.danger); Text("  Score $score", style = T.body) }
                    val missing = m.missing
                    if (missing.isNotEmpty()) { var open by remember { mutableStateOf(false) }; Box { Chip("${missing.size} missing", icon = Lu.CircleAlert, trailing = Lu.ChevronDown, round = true) { open = true }; Menu(open, listOf(Block(missing.map { (k, n) -> Item(n) { scope.launch { list.animateScrollToItem(PLACE[k] ?: 1) } } }, "Missing"))) { open = false } } }
                }
            }
        }
        item("cover") {
            val locked = "cover" in m.locks
            Column {
                GroupLabel("Cover") { LockBtn(m, "cover", "Cover") }
                Card(pad = PaddingValues(14.dp)) {
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp)) {
                        Box(Modifier.weight(1f).aspectRatio(if (d.s("coverAspectRatio") == "1/1" || Book.of(d).primary?.kind == Kind.Audio) 1f else .72f).clip(RoundedCornerShape(10.dp)).background(pal.quiet), Alignment.Center) {
                            when (val c = m.cover) { is NewCover.FromUrl -> RemoteCover(c.url, "New cover", null, Modifier.fillMaxSize(), ContentScale.Fit); is NewCover.FromPhone -> AsyncImage(c.uri, "New cover", Modifier.fillMaxSize(), contentScale = ContentScale.Fit); NewCover.FromFile -> Column(horizontalAlignment = Alignment.CenterHorizontally) { Ic(Lu.FileImage, null, pal.text2, 30.dp); Text("From the file", style = T.small, color = pal.text2) }; null -> CoverArt(Book.of(d), Modifier.fillMaxSize(), true, ContentScale.Fit) }
                        }
                        Column(Modifier.weight(1f), Arrangement.spacedBy(9.dp)) {
                            QuietBtn("Search", Modifier.fillMaxWidth(), Lu.Search, enabled = !locked) { covers = true }
                            QuietBtn("Photos", Modifier.fillMaxWidth(), Lu.Image, enabled = !locked) { photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                            QuietBtn("Files", Modifier.fillMaxWidth(), Lu.Folder, enabled = !locked) { files.launch(arrayOf("image/*")) }
                        }
                    }
                    Gap(6.dp)
                    if (locked) Text("This cover is locked.", Modifier.padding(8.dp), color = pal.text2) else Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { m.cover = NewCover.FromFile }.padding(vertical = 13.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) { Ic(Lu.FileImage, null, pal.text2, 20.dp); Text("Use art inside this book", Modifier.padding(start = 12.dp), style = T.row) }
                }
            }
        }
        item("book") { Column { GroupLabel("Book"); Card { TextField(m, "title", "Title", "Add a title"); Line(); TextField(m, "subtitle", "Subtitle", "Add a subtitle"); Line(); Tokens(m, "authors", "Authors", "Add an author", "authors"); if (m.hasAudio) { Line(); Tokens(m, "narrators", "Narrators", "Add a narrator", "narrators") } } } }
        item("series") { SeriesCards(m) }
        item("publication") {
            Column {
                GroupLabel("Publication")
                Card {
                    TextField(m, "publisher", "Publisher", "Add a publisher", suggest = "publishers"); Line(); TextField(m, "editionName", "Edition name", "Add what sets this edition apart, such as Full Cast"); Line()
                    Column(Modifier.padding(start = 16.dp, end = 4.dp, bottom = 12.dp, top = 4.dp)) {
                        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) { Text("Published", style = T.small, color = pal.text2); LockBtn(m, "publishedYear", "Published") }
                        Segmented(listOf(Seg("year", "Year"), Seg("date", "Full date")), m.dateMode, Modifier.padding(end = 12.dp, bottom = 10.dp)) { m.dateMode = it; if (it == "year" && m.text["publishedYear"].isNullOrBlank()) m.text["publishedYear"] = m.text["publishedDate"].orEmpty().take(4) }
                        if (m.dateMode == "year") Input(m.text["publishedYear"].orEmpty(), { v -> m.text["publishedYear"] = v.filter(Char::isDigit).take(4) }, "Add a year", Modifier.fillMaxWidth(), keyboard = KeyboardType.Number) else DateRow("Date", m.text["publishedDate"].orEmpty(), true) { m.text["publishedDate"] = it }
                    }
                    Line(); TextField(m, "originalPublishedYear", "First published", "Add the year the work first came out", number = true); Line(); TextField(m, "language", "Language", "Add a language, such as English or en", suggest = "languages"); Line(); TextField(m, "pageCount", "Pages", "Add a page count", number = true)
                }
            }
        }
        item("ids") { var page by remember { mutableStateOf(false) }; Column {
            GroupLabel("Identifiers")
            Card { TextField(m, "isbn13", "ISBN-13", "13 digits", valid = ::isbn13); Line(); TextField(m, "isbn10", "ISBN-10", "10 digits, or 9 and an X", valid = ::isbn10); Line(); LinkRow("Provider IDs", value = "${m.ids.count { it.value.isNotBlank() }} of ${m.ids.size}") { page = true } }
            if (page) Sheet({ page = false }, "Provider IDs", tall = true) { Card { (ID_FIELDS.keys + "hardcoverEdition").forEachIndexed { i, k -> if (i > 0) Line(); LabeledInput(if (k == "hardcoverEdition") "Hardcover edition" else providerName(k), m.ids[k].orEmpty(), { v -> m.ids[k] = v.trim() }, "Not linked", single = true, trailing = { LockBtn(m, ID_FIELDS[k] ?: "hardcoverEditionId", providerName(k)) }) } } }
        } }
        if (m.hasAudio) item("audio") { Column {
            GroupLabel("Audiobook")
            Card {
                Column(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 12.dp)) { Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) { Text("Duration", style = T.small, color = pal.text2); LockBtn(m, "durationSeconds", "Duration") }; Row(verticalAlignment = Alignment.CenterVertically) { for ((k, u) in listOf("hr" to "hr", "min" to "min", "sec" to "sec")) { NumberBox(m.text[k].orEmpty(), { m.text[k] = it }, 4); Text(u, Modifier.padding(start = 7.dp, end = 14.dp), color = pal.text2) } } }
                Line(); Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f)) { ToggleRow("Abridged", m.abridged, "Edition") { m.abridged = it } }; LockBtn(m, "abridged", "Abridged") }
            }
        } }
        if (m.comic) item("comic") { Column { GroupLabel("Comic"); Card { TextField(m, "issueNumber", "Issue", "Add an issue number", lock = "comicIssueNumber"); Line(); TextField(m, "volumeName", "Volume", "Add a volume", lock = "comicVolumeName"); COMIC_LISTS.forEach { (k, n, lock) -> Line(); Tokens(m, k, n, "Add a name", null, lock) } } } }
        item("description") { Column { GroupLabel("Description") { LockBtn(m, "description", "Description") }; Card(pad = PaddingValues(16.dp)) { val t = plain(m.text["description"]); Text(t.ifEmpty { "Add a description" }, color = if (t.isEmpty()) pal.text2 else pal.text, maxLines = 7, overflow = TextOverflow.Ellipsis); TextBtn(if (t.isEmpty()) "Write description" else "Edit description") { longText = true } } } }
        item("genres") { Column { GroupLabel("Genres and tags"); Card { Tokens(m, "genres", "Genres", "Add a genre", "genres"); Line(); Tokens(m, "tags", "Tags", "Add a tag", "tags") } } }
        item("ratings") { Column {
            GroupLabel("Ratings")
            Card { Row(Modifier.fillMaxWidth().padding(16.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) { Text("Your rating", style = T.row); Stars(m.rating, 26.dp, gap = 5.dp) { v -> m.rating = if (v == m.rating) null else v } }; Line(); Column(Modifier.padding(16.dp)) { Text("Community", Modifier.padding(bottom = 9.dp), style = T.small, color = pal.text2); if (m.community.isEmpty()) Text("None yet") else Chips { m.community.forEach { Tag("${providerName(it.str("provider"))} ${show("community", it)}", pal.accent) } } } }
            Footnote("Set by provider matches.")
        } }
    }
    if (leave) Confirm("Discard changes?", "What you changed on this page is not saved yet.", "Discard", onClose = { leave = false }) { nav.back() }
    if (longText) { var t by remember { mutableStateOf(plain(m.text["description"])) }; Sheet({ longText = false }, "Description", left = { c -> TextBtn("Cancel", onClick = c) }, right = { c -> SheetAction("Done", true) { m.text["description"] = t; c() } }, tall = true) { TextArea(t, { t = it }, "Add a description", lines = 16, autoFocus = true) } }
    if (covers && d != null) CoverSearch(m) { covers = false }
    if (search && d != null) ProviderSearch(m) { search = false }
    m.review?.let { p -> ReviewSheet(m, p, { m.review = null }) }
}

@Suppress("FunctionName")
private fun ALL_LOCKS(m: EditModel): List<String> = listOf("title", "subtitle", "authors", "description", "publisher", "publishedYear", "editionName", "originalPublishedYear", "language", "pageCount", "seriesName", "seriesIndex", "isbn13", "isbn10", "genres", "tags", "rating", "communityRating", "cover") + ID_FIELDS.values + "hardcoverEditionId" + (if (m.hasAudio) listOf("narrators", "durationSeconds", "abridged", "chapters", "audioCover") else emptyList()) + if (m.comic) listOf("comicIssueNumber", "comicVolumeName") + COMIC_LISTS.map { it.third } else emptyList()
private val PLACE = mapOf("cover" to 1, "title" to 2, "authors" to 2, "publisher" to 4, "publishedYear" to 4, "language" to 4, "pageCount" to 4, "isbn13" to 5, "description" to 6, "genres" to 7, "tags" to 7, "rating" to 8)

fun isbn13(v: String): Boolean { val n = v.filter(Char::isDigit); return n.length == 13 && n.mapIndexed { i, c -> (c - '0') * if (i % 2 == 0) 1 else 3 }.sum() % 10 == 0 }
fun isbn10(v: String): Boolean { val n = v.uppercase().filter { it.isDigit() || it == 'X' }; return n.length == 10 && n.mapIndexed { i, c -> (if (c == 'X') 10 else c - '0') * (10 - i) }.sum() % 11 == 0 }

@Composable
private fun LockBtn(m: EditModel, field: String, name: String) { val on = field in m.locks; IconBtn(if (on) Lu.Lock else Lu.LockOpen, if (on) "Unlock $name" else "Lock $name", tint = if (on) pal.warn else pal.text2, size = 19.dp) { m.locks = if (on) m.locks - field else m.locks + field } }

@Composable
private fun TextField(m: EditModel, key: String, label: String, hint: String, number: Boolean = false, suggest: String? = null, lock: String = key, valid: ((String) -> Boolean)? = null) {
    val v = m.text[key].orEmpty()
    LabeledInput(label, v, { x -> m.text[key] = if (number) x.filter(Char::isDigit).take(6) else x }, hint, single = number || valid != null, keyboard = if (number) KeyboardType.Number else KeyboardType.Text, trailing = { LockBtn(m, lock, label) },
        badge = { if (valid != null && v.isNotBlank()) Box(Modifier.padding(end = 14.dp)) { if (valid(v)) Ic(Lu.BadgeCheck, "Valid", pal.good, 20.dp) else Ic(Lu.CircleAlert, "Not a valid number", pal.warn, 20.dp) } })
    if (suggest != null) Suggestions(suggest, v, emptyList()) { m.text[key] = it }
}

/** Names the server already knows, while something is typed that is not one of them. */
@Composable
private fun Suggestions(kind: String, typed: String, have: List<String>, onPick: (String) -> Unit) {
    var names by remember { mutableStateOf<List<String>>(emptyList()) }
    var first by remember { mutableStateOf(typed) }
    LaunchedEffect(typed) { if (typed.isBlank() || typed == first) { names = emptyList(); return@LaunchedEffect }; delay(220); names = runCatching { Books.names(kind, typed) }.getOrDefault(emptyList()).filter { it !in have && !it.equals(typed, true) }.take(6) }
    if (names.isNotEmpty()) Chips(Modifier.padding(start = 16.dp, end = 12.dp, bottom = 12.dp)) { names.forEach { n -> Chip(n) { onPick(n); first = n; names = emptyList() } } }
}

/** Chips with a cross, then a place to type another. */
@Composable
private fun Tokens(m: EditModel, key: String, label: String, hint: String, suggest: String?, lock: String = key) {
    var typed by remember { mutableStateOf("") }
    val list = m.lists[key].orEmpty()
    fun add(v: String) { val n = v.trim(); if (n.isNotEmpty() && list.none { it.equals(n, true) }) m.lists[key] = list + n; typed = "" }
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 6.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) { Text(label, style = T.small, color = pal.text2); LockBtn(m, lock, label) }
        if (list.isNotEmpty()) Chips(Modifier.padding(bottom = 4.dp)) { list.forEach { n -> Chip(n, trailing = Lu.X) { m.lists[key] = list - n } } }
        Row(verticalAlignment = Alignment.CenterVertically) { Input(typed, { if (it.endsWith(",")) add(it.dropLast(1)) else typed = it }, hint, Modifier.weight(1f).padding(vertical = 10.dp), action = ImeAction.Done, onAction = { add(typed) }); if (typed.isNotBlank()) IconBtn(Lu.Plus, "Add", tint = pal.accent, size = 20.dp) { add(typed) } }
    }
    if (suggest != null) Suggestions(suggest, typed, list) { add(it) }
}

@Composable
private fun SeriesCards(m: EditModel) = Column {
    GroupLabel("Series") { LockBtn(m, "seriesName", "Series") }
    if (m.series.isEmpty()) Card(pad = PaddingValues(16.dp)) { Text("Not part of a series", color = pal.text2); TextBtn("Add to a series", icon = Lu.Plus) { m.series += SeriesDraft("", null, "", "") } }
    m.series.forEachIndexed { i, s ->
        if (i > 0) Gap(10.dp)
        Card {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 4.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text(if (i == 0) "Main series" else "Also in", style = T.small, color = pal.text2)
                MenuBtn(Lu.Ellipsis, "Series actions", listOf(block(if (i > 0) Item("Make main series", Lu.ArrowUp) { m.series.removeAt(i); m.series.add(0, s) } else null, if (i < m.series.lastIndex) Item("Move down", Lu.ArrowDown) { m.series.removeAt(i); m.series.add(i + 1, s) } else null), block(Item("Remove", Lu.Trash2, danger = true) { m.series.removeAt(i) })).filter { it.items.isNotEmpty() })
            }
            Box(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) { Input(s.name, { m.series[i] = s.copy(name = it) }, "Series name", Modifier.fillMaxWidth()) }
            Suggestions("series", s.name, emptyList()) { m.series[i] = m.series[i].copy(name = it) }
            Line(); DropdownRow("Kind", listOf(null to "None", "volume" to "Volume", "chapter" to "Chapter", "issue" to "Issue"), s.unit) { m.series[i] = s.copy(unit = it) }
            Line(); CardRow("Number") { NumberBox(s.number, { m.series[i] = s.copy(number = it) }, 8, Modifier.width(84.dp)) }
            Line(); CardRow("Total") { NumberBox(s.total, { m.series[i] = s.copy(total = it.filter(Char::isDigit)) }, 5, Modifier.width(84.dp)) }
        }
    }
    if (m.series.isNotEmpty()) { Footnote("Total is how many books the whole series has. Changing it changes it for every book in that series, for everyone."); TextBtn("Add another series", icon = Lu.Plus) { m.series += SeriesDraft("", null, "", "") } }
}

@Composable
private fun CoverSearch(m: EditModel, onClose: () -> Unit) {
    var words by remember { mutableStateOf(m.text["title"].orEmpty()) }
    var author by remember { mutableStateOf(m.lists["authors"]?.firstOrNull().orEmpty()) }
    var found by remember { mutableStateOf<List<J>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var turn by remember { mutableStateOf(1) }
    var look by remember { mutableStateOf<J?>(null) }
    val audio = m.detail?.let { Book.of(it).primary?.kind == Kind.Audio } == true
    LaunchedEffect(turn) { found = null; problem = null; try { found = Api.live("/books/cover/search", "title" to words, "author" to author.ifBlank { null }, "isAudiobook" to audio, "provider" to "all").objects() } catch (e: Exception) { problem = e.say() } }
    Sheet(onClose, "Find a cover", tall = true, scroll = false) {
        Card { LabeledInput("Title", words, { words = it }, "Title", single = true, action = ImeAction.Search, onAction = { turn++ }); Line(); LabeledInput("Author", author, { author = it }, "Author", single = true, action = ImeAction.Search, onAction = { turn++ }) }
        PrimaryBtn("Search", Modifier.fillMaxWidth().padding(vertical = 12.dp), Lu.Search, busy = found == null && problem == null, enabled = words.isNotBlank()) { turn++ }
        when { problem != null -> Failed(problem!!) { turn++ }; found == null -> Loading("Looking for covers"); found!!.isEmpty() -> Empty(Lu.Image, "No covers found", "Try fewer words.")
            else -> LazyVerticalGrid(GridCells.Fixed(3), Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { items(found!!) { c -> Column(Modifier.clickable { look = c }) { RemoteCover(c.str("previewUrl"), "Cover", null, Modifier.fillMaxWidth().aspectRatio(if (audio) 1f else .67f), ContentScale.Fit); Text("${c.int("width")} × ${c.int("height")}", Modifier.padding(top = 4.dp), style = T.tiny, color = pal.text2) } } } }
    }
    look?.let { c -> AppDialog({ look = null }) { RemoteCover(c.str("previewUrl"), "Cover", null, Modifier.fillMaxWidth().aspectRatio(if (audio) 1f else .67f), ContentScale.Fit); Text("${c.int("width")} × ${c.int("height")} · ${c.str("source")}", Modifier.padding(vertical = 10.dp), color = pal.text2); PrimaryBtn("Use this cover", Modifier.fillMaxWidth()) { m.cover = NewCover.FromUrl(c.str("sourceUrl").ifEmpty { c.str("url") }); look = null; onClose() } } }
}

/** Compares what the form holds with what was found, one card per field. Nothing changes before Apply. */
@Composable
fun ReviewSheet(m: EditModel, p: Proposal, onClose: () -> Unit, onApplied: () -> Unit = {}, back: Boolean = false) {
    val taken = remember { mutableStateMapOf<String, Pair<JsonElement, String>>() }
    var genres by remember { mutableStateOf("keep") }
    var all by remember { mutableStateOf(false) }
    var tray by remember { mutableStateOf(false) }
    val same = p.values.filter { (k, v) -> m.same(k, v) }.keys
    val different = p.values.keys - same
    val empty = different.filter { m.isEmpty(it) && it != "community" }
    fun flip(k: String, v: JsonElement, from: String) { if (taken[k]?.first == v) taken.remove(k) else { taken[k] = v to from; if (k == "genres" && genres == "keep") genres = "replace" } }
    fun takeAll(keys: Collection<String>) = keys.forEach { k -> taken[k] = p.values.getValue(k) to p.source; if (k == "genres" && genres == "keep") genres = "merge" }
    Sheet(onClose, p.title, tall = true, left = { c -> IconBtn(if (back) Lu.ArrowLeft else Lu.X, if (back) "Back" else "Close", onClick = c) }, right = { c ->
        SheetAction("Apply", taken.isNotEmpty()) { taken.forEach { (k, v) -> m.take(k, v.first, genres) }; p.provider?.let { (key, id) -> if (key in ID_FIELDS && id.isNotEmpty()) m.ids[key] = id }; c(); onApplied() }
    }, footer = {
        Row(Modifier.fillMaxWidth().background(pal.card).padding(horizontal = 14.dp, vertical = 10.dp), Arrangement.spacedBy(9.dp), Alignment.CenterVertically) {
            QuietBtn("Fill empty ${empty.size}", enabled = empty.isNotEmpty()) { takeAll(empty) }; QuietBtn("Take all ${different.size}", enabled = different.isNotEmpty()) { takeAll(different) }; Spacer(Modifier.weight(1f))
            Row(Modifier.clip(Pill).background(if (taken.isEmpty()) pal.quiet.copy(alpha = .4f) else pal.accent).clickable(taken.isNotEmpty(), onClickLabel = "Show what was taken") { tray = true }.padding(horizontal = 15.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) { val c = if (taken.isEmpty()) pal.text2 else pal.onAccent; Ic(Lu.Inbox, null, c, 17.dp); Text("  ${taken.size}", color = c) }
        }
    }) {
        SectionTitle(p.head)
        if (p.tags.isNotEmpty()) Chips(Modifier.padding(bottom = 8.dp)) { p.tags.forEach { Tag(it, if (it.startsWith("Linked")) pal.good else pal.text2) } }
        p.intro?.let { Text(it, Modifier.padding(bottom = 12.dp), color = pal.text2) }
        Segmented(listOf(Seg(false, "Differences (${different.size})"), Seg(true, "All fields (${p.values.size})")), all) { all = it }
        (if (all) p.values.keys else different).forEach { k ->
            val v = p.values.getValue(k)
            val on = taken[k]?.first == v
            if (k == "cover") { GroupLabel("Cover"); CoverCompare(m, (v as JsonPrimitive).content, p.source, on) { flip(k, v, p.source) } }
            else { Gap(12.dp); FieldCard(m, k, v, p.source, on, k in same, genres, { genres = it; if (it == "keep") taken.remove(k) else taken[k] = v to p.source }) { flip(k, v, p.source) } }
            val others = p.others.mapNotNull { (n, map) -> map[k]?.let { n to it } }.filter { it.second != v }
            if (others.isNotEmpty()) {
                var open by remember(k) { mutableStateOf(false) }
                TextBtn(if (k == "cover") count(others.size, "other cover") else count(others.size, "other value"), trailing = if (open) Lu.ChevronUp else Lu.ChevronDown) { open = !open }
                if (open) others.forEach { (n, x) -> if (k == "cover") CoverCompare(m, (x as JsonPrimitive).content, n, taken[k]?.first == x) { flip(k, x, n) } else Card(Modifier.padding(bottom = 8.dp), PaddingValues(12.dp)) { Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(n, style = T.small, color = pal.text2); Text(show(k, x), maxLines = 4, overflow = TextOverflow.Ellipsis) }; UseBtn(taken[k]?.first == x) { flip(k, x, n) } } } }
            }
        }
        if (different.isEmpty() && !all) Empty(Lu.CircleCheck, "Nothing differs", "This book already has everything found here.")
    }
    if (tray) Sheet({ tray = false }, "Taken", count(taken.size, "value")) { Card { taken.entries.toList().forEachIndexed { i, (k, v) -> if (i > 0) Line(); CardRow(fieldLabel(k), "${v.second}: " + if (k == "cover") "new cover" else show(k, v.first).take(120)) { IconBtn(Lu.X, "Do not use", size = 18.dp) { taken.remove(k) } } } } }
}

@Composable
private fun UseBtn(on: Boolean, onClick: () -> Unit) = Chip(if (on) "Used" else "Use", on, if (on) Lu.Check else null, round = true, onClick = onClick)

@Composable
private fun CoverCompare(m: EditModel, url: String, source: String, on: Boolean, onUse: () -> Unit) {
    var size by remember(url) { mutableStateOf<Pair<Int, Int>?>(null) }
    val audio = m.detail?.let { Book.of(it).primary?.kind == Kind.Audio } == true
    Card(Modifier.padding(bottom = 8.dp), PaddingValues(13.dp)) { Row(verticalAlignment = Alignment.CenterVertically) {
        val shape = if (audio) 1f else .67f
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) { Box(Modifier.fillMaxWidth().aspectRatio(shape).clip(RoundedCornerShape(8.dp))) { m.detail?.let { CoverArt(Book.of(it), Modifier.fillMaxSize(), scale = ContentScale.Fit) } }; Text("This book", Modifier.padding(top = 6.dp), style = T.small, color = pal.text2) }
        Ic(Lu.ArrowRight, null, pal.text2, 17.dp, Modifier.padding(8.dp))
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) { RemoteCover(url, "New cover", null, Modifier.fillMaxWidth().aspectRatio(shape), ContentScale.Fit) { w, h -> size = w to h }; Text(source, Modifier.padding(top = 6.dp), style = T.small, color = pal.text2, maxLines = 1) }
        Column(Modifier.padding(start = 12.dp).width(84.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            UseBtn(on, onUse); size?.let { (w, h) -> Text("$w × $h", Modifier.padding(top = 7.dp), style = T.tiny, color = pal.text2); val r = w.toFloat() / h; if (audio && r < .9f || !audio && r > .9f) Text("Wrong shape", Modifier.padding(top = 5.dp), style = T.tiny, color = pal.warn) }
        }
    } }
}

@Composable
private fun FieldCard(m: EditModel, k: String, v: JsonElement, source: String, on: Boolean, same: Boolean, genres: String, onGenres: (String) -> Unit, onUse: () -> Unit) = Card(pad = PaddingValues(14.dp)) {
    val long = k == "description"
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(fieldLabel(k), Modifier.weight(1f), style = T.rowBold)
        if (same) { Tag("Same"); Spacer(Modifier.width(8.dp)) } else if (m.isEmpty(k) && k != "community") { Tag("Fills empty", pal.good); Spacer(Modifier.width(8.dp)) }
        if (k == "genres") DropdownChip(genres.replaceFirstChar(Char::uppercase), listOf("keep" to "Keep", "merge" to "Merge", "replace" to "Replace"), genres, genres != "keep", round = true, onChange = onGenres) else UseBtn(on, onUse)
    }
    @Composable fun Value(label: String, text: String) { var open by remember { mutableStateOf(false) }; Text(label, Modifier.padding(top = 9.dp), style = T.small, color = pal.text2); Text(text, maxLines = if (open) 200 else 4, overflow = TextOverflow.Ellipsis, color = if (text == "Not set") pal.text2 else pal.text); if (text.length > 190) TextBtn(if (open) "Show less" else "Show more") { open = !open } }
    if (k == "community") Value("Now", m.community.firstOrNull { it.s("provider") == (v as? J)?.s("provider") }?.let { show(k, it) } ?: "Not set") else Value("This book", show(k, m.current(k)))
    Value(source, show(k, v))
    if (long) Gap(2.dp)
}

/** Looks for the book on the metadata sites. Answers appear one by one. */
@Composable
private fun ProviderSearch(m: EditModel, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val d = m.detail!!
    fun own() = Triple(d.s("title").orEmpty(), d.a("authors").firstOrNull()?.s("name").orEmpty(), d.s("isbn13") ?: d.s("isbn10").orEmpty())
    var title by remember { mutableStateOf(own().first) }
    var author by remember { mutableStateOf(own().second) }
    var isbn by remember { mutableStateOf(own().third) }
    var sites by remember { mutableStateOf<List<J>>(emptyList()) }
    var chosen by remember { mutableStateOf<Set<String>?>(null) }
    var rules by remember { mutableStateOf(false) }
    val found = remember { mutableStateListOf<J>() }
    var state by remember { mutableStateOf("idle") }
    var failed by remember { mutableStateOf<List<String>>(emptyList()) }
    var job by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var look by remember { mutableStateOf<J?>(null) }
    val auto = app.perigee.core.Prefs.providerSearchOnOpen.now()
    fun go(fresh: Boolean = false) {
        job?.cancel(); found.clear(); failed = emptyList(); state = "busy"
        val which = if (rules) sites.filter { it.b("selectedByFieldRules") }.map { it.str("key") } else chosen?.toList()
        job = scope.launch {
            try {
                Api.events("GET", "/metadata-fetch/stream", null, "bookId" to m.id, "title" to title.ifBlank { null }, "author" to author.ifBlank { null }, "isbn" to isbn.ifBlank { null }, "providers" to which, "cache" to if (fresh) "refresh" else null).collect { ev ->
                    val j = Api.parse(ev.data)
                    if (ev.name == "provider-status") failed = failed + "${providerName(j.str("provider"))} ${when (j.str("outcome")) { "timeout" -> "took too long"; "throttled" -> "asks to wait"; else -> "did not answer" }}" else if (j.s("provider") != null) found += j
                }
                state = "done"
            } catch (x: kotlinx.coroutines.CancellationException) { throw x } catch (x: Exception) { state = x.say() }
        }
    }
    LaunchedEffect(Unit) { sites = runCatching { Api.get("/metadata-fetch/providers", "bookId" to m.id).objects() }.getOrDefault(emptyList()); if (auto) go() }
    Sheet(onClose, "Search providers", tall = true, left = { c -> IconBtn(Lu.X, "Close", onClick = c) }, right = null) {
        Card {
            LabeledInput("Title", title, { title = it }, "Title", single = true); Line(); LabeledInput("Author", author, { author = it }, "Author", single = true); Line(); LabeledInput("ISBN", isbn, { isbn = it }, "ISBN", single = true); Line()
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                var open by remember { mutableStateOf(false) }
                Box { Chip(if (rules) "Field rule providers" else if (chosen == null) "All providers" else count(chosen!!.size, "provider"), icon = Lu.ListFilter, trailing = Lu.ChevronDown, round = true) { open = true }
                    Menu(open, listOf(block(Item("All providers", checked = !rules && chosen == null) { rules = false; chosen = null }, Item("Field rule providers", checked = rules) { rules = true; chosen = null }), Block(sites.map { s -> val k = s.str("key"); val on = chosen?.contains(k) == true; Item(s.str("label"), checked = on, stay = true) { rules = false; chosen = ((chosen ?: emptySet()).flip(k)).ifEmpty { null } } }, "Choose providers"))) { open = false } }
                TextBtn("Use book details") { own().let { title = it.first; author = it.second; isbn = it.third } }
            }
            Line()
            PrimaryBtn(if (state == "idle") "Search" else "Search again", Modifier.fillMaxWidth().padding(12.dp), Lu.Search, enabled = title.isNotBlank() || isbn.isNotBlank(), busy = state == "busy" && found.isEmpty()) { go() }
            ToggleRow("Search as soon as this opens", auto) { app.perigee.core.Prefs.providerSearchOnOpen.value = it }
        }
        if (state == "idle") Empty(Lu.Search, "Find this book's details", "Results appear as each provider answers. Pick values from any of them.")
        found.mapNotNull { it.o("cache")?.s("fetchedAt") }.minOrNull()?.let { oldest -> Gap(); Notice("Some results came from saved searches (oldest: ${app.perigee.core.ago(app.perigee.core.instant(oldest)?.toEpochMilli() ?: 0)}).", Lu.History, action = "Search fresh", actionIcon = Lu.RefreshCw, onAction = { go(true) }) }
        failed.forEach { Gap(8.dp); Notice(it, Lu.TriangleAlert) }
        if (state !in setOf("idle", "busy", "done")) Failed(state) { go() }
        if (state == "done" && found.isEmpty()) Empty(Lu.Search, "No matches", "Try fewer words, or only the ISBN.")
        if (found.isNotEmpty()) {
            SectionTitle("Best matches") { if (state == "busy") Blob(18.dp) else CountText("${found.size}") }
            Card { found.forEachIndexed { i, r -> if (i > 0) Line(); val key = r.str("provider"); val p = proposalOf(r, key); val diff = p.filter { (k, v) -> !m.same(k, v) }.keys; val fills = diff.count { m.isEmpty(it) && it != "community" }
                Row(Modifier.fillMaxWidth().clickable { look = r }.padding(13.dp)) { RemoteCover(r.s("coverUrl"), r.str("title"), null, Modifier.size(52.dp, 76.dp), ContentScale.Fit); Column(Modifier.weight(1f).padding(start = 13.dp), Arrangement.spacedBy(5.dp)) { Text(r.str("title"), style = T.rowBold, maxLines = 2, overflow = TextOverflow.Ellipsis); Text(listOfNotNull(r.sl("authors").joinToString(", ").ifEmpty { null }, r.i("publishedYear")?.toString(), r.s("publisher")).joinToString(" · "), style = T.small, color = pal.text2, maxLines = 2)
                    Chips(gap = 6.dp) { Tag(providerName(key), pal.accent); if (m.ids[key] == r.s("providerId")) Tag("Linked to this book", pal.good); Tag(listOfNotNull(if (fills > 0) "Fills $fills" else null, if (diff.size > fills) "Changes ${diff.size - fills}" else null).joinToString(" · ").ifEmpty { "Nothing new" }); if (r.o("cache") != null) Tag("Cached", icon = Lu.History) } }; Ic(Lu.ChevronRight, null, pal.text2, 18.dp) } } }
        }
    }
    look?.let { r ->
        val key = r.str("provider")
        ReviewSheet(m, Proposal(providerName(key), r.str("title"), r.o("cache")?.s("fetchedAt")?.let { "Saved result from ${app.perigee.core.ago(app.perigee.core.instant(it)?.toEpochMilli() ?: 0)}." }, providerName(key), proposalOf(r, key), found.filter { it !== r }.map { providerName(it.str("provider")) to proposalOf(it, it.str("provider")) }, key to r.str("providerId"), listOfNotNull(if (m.ids[key] == r.s("providerId")) "Linked to this book" else null)), { look = null }, { onClose() }, back = true)
    }
}
