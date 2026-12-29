package app.perigee.data

import androidx.compose.runtime.Immutable
import app.perigee.core.Bus
import app.perigee.core.Db
import app.perigee.core.Event
import app.perigee.core.J
import app.perigee.core.Prefs
import app.perigee.core.Toasts
import app.perigee.core.a
import app.perigee.core.count
import app.perigee.core.d
import app.perigee.core.i
import app.perigee.core.instant
import app.perigee.core.int
import app.perigee.core.jo
import app.perigee.core.l
import app.perigee.core.o
import app.perigee.core.obj
import app.perigee.core.parseObj
import app.perigee.core.s
import app.perigee.core.sl
import app.perigee.net.Api
import app.perigee.net.Session
import java.text.Normalizer
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

/** One recording of an audiobook, as the list of versions shows it. */
@Immutable
data class Version(val id: Int, val book: Book, val label: String, val facts: String, val progress: Double?, val finished: Boolean, val heardAt: Instant?) { val started: Boolean get() = heardAt != null || finished || (progress ?: 0.0) > 0 }

/**
 * Several recordings of one audiobook. Each is a book of its own on the server, with its own files, chapters and place, and the server
 * links them. Everywhere in the app they are one book: the version that was chosen last stands for all of them, until another is chosen.
 */
object Versions {
    @Immutable
    class Group(val books: List<Book>) {
        val ids: Set<Int> = books.mapTo(LinkedHashSet()) { it.id }
        val title: String = books.map { workTitle(it.title) }.minBy { it.length }
        override fun equals(other: Any?) = other is Group && other.books == books
        override fun hashCode() = books.hashCode()
    }

    private const val KEY = "versions"
    /** Kept on the phone, so that a list is right before the server has answered. The first look reads it. */
    private val state by lazy { MutableStateFlow(runCatching { index(parseObj(Db.get(KEY)).a("groups").map { g -> Group(g.a("books").map(Book::of)) }) }.getOrDefault(emptyMap())) }
    val groups: StateFlow<Map<Int, Group>> get() = state
    fun of(id: Int): Group? = state.value[id]
    private fun index(l: List<Group>): Map<Int, Group> = l.filter { it.books.size > 1 }.flatMap { g -> g.ids.map { it to g } }.toMap()
    fun forget() { state.value = emptyMap(); known = emptySet() }

    /** Links are something the server must know. */
    val able: Boolean get() = Session.has("book-links") && Session.has("book-editions")
    val mayLink: Boolean get() = able && Session.can("library_edit_metadata")

    // The choice

    /** The version chosen last. Null while nobody has decided. */
    fun chosen(ids: Collection<Int>): Int? = Prefs.versions.value.filterKeys { it.toIntOrNull() in ids }.maxByOrNull { (_, at) -> (at as? JsonPrimitive)?.content?.toLongOrNull() ?: 0 }?.key?.toInt()
    /** This one stands for the book from now on. A version that is played is chosen by that. */
    fun choose(id: Int) {
        val g = of(id) ?: return; if (chosen(g.ids) == id) return
        Prefs.versions.value = J(Prefs.versions.value.filterKeys { it.toIntOrNull() !in g.ids }.entries.toList().takeLast(500).associate { it.key to it.value } + ("$id" to JsonPrimitive(System.currentTimeMillis())))
        Bus.send(Event.Books(g.ids))
    }

    /** A list as people should see it: each book once, as the version that was chosen. With [here] only a version of the list itself can stand for the book, such as one that is on the phone. */
    fun tidy(list: List<Book>, here: Boolean = false): List<Book> {
        val all = state.value; if (all.isEmpty() || list.none { it.id in all }) return list
        val done = HashSet<Int>()
        return list.mapNotNull { b ->
            val g = all[b.id] ?: return@mapNotNull b; if (!done.add(g.ids.first())) return@mapNotNull null
            val c = chosen(g.ids); named(if (c == null || c == b.id) b else list.firstOrNull { it.id == c } ?: if (here) b else g.books.first { it.id == c })
        }
    }
    /** All versions carry the name of the work. What sets them apart is said beside it. */
    fun named(b: Book): Book = of(b.id)?.let { b.copy(title = it.title, editions = it.ids.size) } ?: b
    /** The version of a book that is meant when only the book is. */
    fun current(id: Int): Int = of(id)?.let { chosen(it.ids) } ?: id

    /** Which one to play when somebody opens the book. Null when only they can say: nothing was chosen or started, here or elsewhere. */
    suspend fun toPlay(b: Book): Int? {
        val g = of(b.id) ?: return b.id
        if (chosen(g.ids) != null || b.started) return b.id
        val l = try { list(b.id) } catch (e: CancellationException) { throw e } catch (_: Exception) { return b.id }
        return if (l.size < 2) b.id else l.filter { it.started }.maxByOrNull { it.heardAt ?: Instant.EPOCH }?.id
    }

    // What the server says

    /** Everything needed to choose between the versions of [id]. The one heard last comes first. */
    suspend fun list(id: Int): List<Version> = coroutineScope {
        val d = Api.obj("/books/$id")
        val rows = (listOfNotNull(d.o("linkSelf")) + d.a("linkedBooks")).filter { r -> r.sl("formats").any { it in AUDIO } }.distinctBy { it.int("bookId") }
        rows.map { r -> async { val i = r.int("bookId"); version(r, if (i == id) d else try { Api.obj("/books/$i") } catch (e: CancellationException) { throw e } catch (_: Exception) { null }) } }.awaitAll()
            .sortedWith(compareByDescending<Version> { it.heardAt ?: Instant.EPOCH }.thenBy { it.id })
    }
    private fun version(r: J, d: J?): Version {
        val b = (d?.let(Book::of) ?: Book.light(r.int("bookId"), r.s("title"), version = r.s("coverUpdatedAt"), format = r.sl("formats").firstOrNull { it in AUDIO })).let { b -> if (b.narrators.isEmpty()) b.copy(narrators = r.sl("narrators")) else b }
        val seconds = b.files.filter { it.kind == Kind.Audio }.sumOf { it.seconds ?: 0.0 }; val label = versionLabel(r.s("editionName"), b.narrators, r.s("title") ?: b.title, r.s("publisher"), r.i("publishedYear"))
        val facts = listOfNotNull(if (seconds > 0) app.perigee.core.span((seconds * 1000).toLong()) else null, r.s("publisher")?.takeIf { it !in label }, r.i("publishedYear")?.toString()?.takeIf { it !in label }, if (d?.o("audioMetadata")?.s("abridged") == "true") "Abridged" else null, readers(b.narrators)?.takeIf { it != label })
        val p = r.o("progress")
        return Version(b.id, named(b), label, facts.joinToString(" · "), p?.d("percentage"), p?.s("finished") == "true", instant(r.s("lastReadAt")))
    }

    /** Every audiobook, each version on its own. The car's list is made of the same answer. */
    suspend fun audiobooks(): List<Book> = buildList {
        for (p in 0..9) {
            val page = try { Books.page("/books/query", Books.body(p, Sort("title", "asc"), listOf(rule("format", "includesAny", AUDIO.toList())), size = 100, each = true)) } catch (e: app.perigee.net.NotCached) { if (p == 0) throw e; break }
            addAll(page.items); if (size >= page.total || page.items.isEmpty()) break
        }
    }

    private val one = Mutex()
    private var known: Set<Int> = emptySet()
    /** Those the server would not link. It is not asked again before the app starts anew. */
    private val refused = HashSet<Set<Int>>()

    /** Learns which versions there are, and puts those together that nobody linked yet. */
    suspend fun sync() {
        val all = one.withLock { audiobooks().also { learn(it) } }; known = all.mapTo(HashSet()) { it.id }
        if (!Prefs.groupVersions.value || !mayLink || Api.offline.value) return
        val apart = Prefs.versionsApart.value.mapNotNull { (it as? JsonPrimitive)?.content }.toSet()
        val loose = together(all) { a, b -> pair(a, b) in apart }.filter { l -> val ids = l.map { it.id }.toSet(); ids !in refused && !(of(l[0].id)?.ids ?: emptySet()).containsAll(ids) }
        val done = loose.filter { l -> try { link(l.map { it.id }); true } catch (e: CancellationException) { throw e } catch (e: Exception) { if (e is app.perigee.net.ApiError) refused += l.map { it.id }.toSet(); false } }
        if (done.isEmpty()) return
        one.withLock { learn(audiobooks()) }; Bus.send(Event.Books(done.flatten().mapTo(HashSet()) { it.id }))
        Toasts.show(done.singleOrNull()?.let { "${it.size} versions of ${workTitle(it[0].title)} are one book now" } ?: "${count(done.size, "audiobook")} with several versions are one book each now")
    }
    private suspend fun link(ids: List<Int>) = Api.post("/books/links", jo("bookIds" to ids))
    private fun pair(a: Int, b: Int) = "${minOf(a, b)}-${maxOf(a, b)}"

    private suspend fun learn(all: List<Book>) = withContext(Dispatchers.Default) {
        val by = all.associateBy { it.id }; val seen = HashSet<Int>()
        val new = all.mapNotNull { b -> if (b.id in seen) null else (listOf(b.id) + b.raw.o("linked")?.a("books").orEmpty().map { it.int("bookId") }).distinct().mapNotNull { by[it] }.sortedBy { it.id }.also { l -> l.forEach { seen += it.id } }.takeIf { it.size > 1 }?.let(::Group) }
        val next = index(new); if (next == state.value) return@withContext
        state.value = next; withContext(Dispatchers.IO) { Db.put(KEY, jo("groups" to new.map { g -> jo("books" to g.books.map { it.raw }) }).toString()) }
    }

    /** Somebody says that these are the same book. */
    suspend fun join(a: Int, b: Int) {
        link(listOf(a, b)); val ids = (of(a)?.ids ?: setOf(a)) + (of(b)?.ids ?: setOf(b))
        Prefs.versionsApart.value = JsonArray(Prefs.versionsApart.value.filter { p -> (p as? JsonPrimitive)?.content.orEmpty().split('-').let { it.getOrNull(0)?.toIntOrNull() !in ids || it.getOrNull(1)?.toIntOrNull() !in ids } })
        one.withLock { learn(audiobooks()) }; Bus.send(Event.Books(ids))
    }
    /** Somebody says that this one is another book. The app does not put it back by itself. */
    suspend fun separate(id: Int) {
        val others = (of(id)?.ids ?: emptySet()) - id; Api.delete("/books/$id/link")
        Prefs.versionsApart.value = JsonArray((Prefs.versionsApart.value + others.map { JsonPrimitive(pair(it, id)) }).distinct().takeLast(1000))
        one.withLock { learn(audiobooks()) }; Bus.send(Event.Books(others + id))
    }

    /** A new book may be another version of an old one. Many can arrive at once, so this waits until it is quiet for a moment. */
    suspend fun watch() = Bus.events.filter { e -> e is Event.Books && (e.ids == null || known.isNotEmpty() && !known.containsAll(e.ids)) }.conflate().collect { e ->
        if (Session.state.value != Session.State.In || !able) return@collect
        delay(4000); try { sync() } catch (x: CancellationException) { throw x } catch (_: Exception) { }
        // Most of them are ebooks, which need no second look.
        known = known + (e as Event.Books).ids.orEmpty()
    }
}

// Which books are one

private val PIECE = Regex("(?i)(?:\\b(?:parts?|volumes?|vols?|books?|discs?|disks?|cd|episodes?|seasons?|issues?|chapters?|acts?|no)\\b\\.?\\s*(?:\\d+|[ivxl]+\\b|one|two|three|four|five|six|seven|eight|nine|ten)|#\\s*\\d+|\\b(?:collection|collected|trilogy|omnibus|anthology|box\\s?set|saga|cycle|companion|sequel|excerpts?|samples?)\\b|^[\\s(\\[{]*\\d{1,3}(?:\\s*[-–]\\s*\\d{1,3})?[\\s)\\]}]*$)")
private val RECORDING = Regex("(?i)\\b(?:un)?abridged\\b|\\baudio\\s?(?:book|drama|play|theat(?:re|er)|edition|version)?\\b|\\bfull[\\s-]cast\\b|\\bdramati[sz]\\w*|\\bbbc\\b|\\bradio\\b|\\bnarrat\\w+|\\bread by\\b|\\bperform\\w*|\\bedition\\b|\\bversion\\b|\\brecording\\b|\\badaptation\\b|\\bproduction\\b|\\bheadphones?\\b|^a (?:novel|memoir|thriller|romance|story)$")
private val BRACKETS = Regex("\\s*[(\\[{][^()\\[\\]{}]*[)\\]}]")
private val TAIL = Regex("^(.+?)(?:\\s*:|\\s+[-–—])\\s+([^:]+)$")
private val EDGES = charArrayOf(' ', '-', '–', '—', ':', ',', ';', '.', '/')

/** The title of the work, without what only describes a recording: "Jane Eyre (Thandie Newton)" and "Jane Eyre: Unabridged" are Jane Eyre. Numbers of parts stay. */
fun workTitle(title: String): String {
    var t = BRACKETS.replace(title) { m -> if (PIECE.containsMatchIn(m.value)) m.value else " " }.replace(Regex("\\s+"), " ").trim().trimEnd(*EDGES)
    while (true) { val (head, tail) = TAIL.find(t)?.destructured ?: break; if (PIECE.containsMatchIn(tail) || !RECORDING.containsMatchIn(tail)) break; t = head.trimEnd(*EDGES) }
    return t.replace(Regex("(?i)[\\s,]+(?:unabridged|abridged|audiobook)$"), "").trimEnd(*EDGES).ifEmpty { title.trim() }
}

private fun plain(s: String): String = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFKD).replace(Regex("\\p{M}+"), "").replace("&", " and ").replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
/** Two titles with the same key name the same work. */
fun workKey(title: String): String = plain(workTitle(title)).replace(Regex("^(?:the|an?) (?=.)"), "").replace(" ", "")

private val NOBODY = setOf("unknown", "unknown author", "")
/** The books that are recordings of one work: the same title and an author in common. [apart] knows those somebody took out of a group. */
fun together(all: List<Book>, apart: (Int, Int) -> Boolean = { _, _ -> false }): List<List<Book>> = all.filter { it.stack < 2 && it.hasAudio && it.authors.any { a -> plain(a) !in NOBODY } }.groupBy { workKey(it.title) }.filterKeys { it.length > 1 && it != "untitled" }.values.flatMap { same ->
    val out = ArrayList<MutableList<Book>>()
    for (b in same.sortedWith(compareByDescending<Book> { it.progress ?: 0.0 }.thenBy { it.id })) {
        val people = b.authors.map { plain(it) }.filter { it !in NOBODY }.map { it.replace(" ", "") }.toSet()
        val place = out.firstOrNull { l -> l.size < 10 && l.any { o -> o.authors.any { plain(it).replace(" ", "") in people } } && l.none { o -> apart(o.id, b.id) || o.seriesId != null && o.seriesId == b.seriesId && o.seriesNo != null && b.seriesNo != null && o.seriesNo != b.seriesNo } }
        if (place != null) place += b else out += mutableListOf(b)
    }
    out.filter { it.size > 1 }
}

private fun readers(names: List<String>): String? = when { names.isEmpty() -> null; names.size > 3 -> "Read by ${names[0]}, ${names[1]} and ${names.size - 2} more"; else -> "Read by ${names.joinToString(", ")}" }

/** What a title says beyond the name of the work: "A Full-Cast Dramatisation". */
private fun remark(title: String): String? {
    val inside = BRACKETS.findAll(title).map { it.value }; val after = title.trim().removePrefix(workTitle(title)).takeIf { it != title.trim() }
    return (inside + listOfNotNull(after)).map { it.trim { c -> c in "()[]{}" || c in EDGES } }.firstOrNull { it.length > 2 && !PIECE.containsMatchIn(it) && !PLAIN.matches(it) }
}
private val PLAIN = Regex("(?i)unabridged|audio\\s?book|a (?:novel|memoir|thriller|romance|story)")

/** What sets a version apart, in a few words: the name somebody gave it, who reads it, what its title adds, or who brought it out. */
fun versionLabel(name: String?, narrators: List<String>, title: String, publisher: String?, year: Int?): String =
    name?.trim()?.ifEmpty { null } ?: readers(narrators) ?: remark(title) ?: listOfNotNull(publisher?.trim()?.ifEmpty { null }, year?.toString()).joinToString(" · ").ifEmpty { "Reader not known" }
