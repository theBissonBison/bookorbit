package app.perigee.data

import app.perigee.core.Bus
import app.perigee.core.Db
import app.perigee.core.instant
import app.perigee.core.int
import app.perigee.core.num
import app.perigee.core.parseObj
import app.perigee.core.rows
import app.perigee.core.s
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import app.perigee.core.Event
import app.perigee.core.J
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import app.perigee.core.with
import app.perigee.core.str
import app.perigee.core.d
import app.perigee.core.dbl
import app.perigee.core.Toasts
import app.perigee.core.a
import app.perigee.core.b
import app.perigee.core.jo
import app.perigee.core.joSet
import app.perigee.core.o
import app.perigee.core.objects
import app.perigee.net.Api
import app.perigee.net.Server
import app.perigee.net.Session
import app.perigee.sync.Outbox
import app.perigee.sync.PlaybackSync

/** Where covers come from. The version in the address makes a changed cover load again. */
object Covers {
    fun thumb(book: Book): String = "${Server.BASE}/books/${book.id}/thumbnail?t=${book.coverVersion.orEmpty()}"
    fun large(book: Book): String = "${Server.BASE}/books/${book.id}/cover?t=${book.coverVersion.orEmpty()}"
    fun large(id: Int, version: String?): String = "${Server.BASE}/books/$id/cover?t=${version.orEmpty()}"
    fun thumb(id: Int, version: String?): String = "${Server.BASE}/books/$id/thumbnail?t=${version.orEmpty()}"
    fun author(id: Int): String = "${Server.BASE}/authors/$id/thumbnail"
    /** Pictures from book sites are fetched by the server, so the phone contacts nobody else. */
    fun remote(url: String?): String? = when {
        url.isNullOrBlank() -> null
        url.startsWith("/api/") -> "https://${Server.HOST}$url"
        // The older way is only open to people who may edit books.
        else -> Api.url(if (Session.has("edition-requests") && Session.can("book_request_access")) "/edition-requests/cover" else "/books/cover/proxy", "url" to url)
    }
}

fun rule(field: String, operator: String, value: Any? = null, to: Any? = null): J = joSet("type" to "rule", "field" to field, "operator" to operator, "value" to value, "valueTo" to to)
fun group(rules: List<J>, any: Boolean = false): J = jo("type" to "group", "join" to if (any) "OR" else "AND", "rules" to rules)

/** What the filter sheet can set. */
data class Filters(
    val statuses: Set<String> = emptySet(),
    val formats: Set<String> = emptySet(),
    val audio: Boolean = false,
    val languages: Set<String> = emptySet(),
    val rating: Int = 0,
    val authors: Set<String> = emptySet(),
    val genres: Set<String> = emptySet(),
    val tags: Set<String> = emptySet(),
    val series: Set<String> = emptySet(),
) {
    val count: Int get() = listOf(statuses.isNotEmpty(), formats.isNotEmpty(), audio, languages.isNotEmpty(), rating > 0, authors.isNotEmpty(), genres.isNotEmpty(), tags.isNotEmpty(), series.isNotEmpty()).count { it }

    fun rules(): List<J> = buildList {
        if (statuses.isNotEmpty()) add(rule("readStatus", "includesAny", statuses.toList()))
        if (formats.isNotEmpty()) add(rule("format", "includesAny", formats.toList()))
        if (audio) add(rule("format", "includesAny", AUDIO.toList()))
        if (languages.isNotEmpty()) add(rule("language", "includesAny", languages.toList()))
        if (rating > 0) add(rule("rating", "gte", rating))
        if (authors.isNotEmpty()) add(rule("author", "includesAny", authors.toList()))
        if (genres.isNotEmpty()) add(rule("genre", "includesAny", genres.toList()))
        if (tags.isNotEmpty()) add(rule("tag", "includesAny", tags.toList()))
        if (series.isNotEmpty()) add(rule("series", "includesAny", series.toList()))
    }
}

data class Sort(val field: String, val dir: String)

object Books {
    const val PAGE = 60

    fun body(page: Int, sort: Sort?, rules: List<J> = emptyList(), q: String? = null, size: Int = PAGE, collapse: Boolean = false, each: Boolean = false): J = joSet(
        "filter" to if (rules.isEmpty()) null else group(rules),
        "sort" to listOfNotNull(sort?.let { jo("field" to it.field, "dir" to it.dir) }),
        "pagination" to jo("page" to page, "size" to size),
        "collapseSeries" to if (collapse) true else null,
        // Versions of one book are one row, unless [each] is asked for.
        "collapseLinked" to if (!each && Versions.able) true else null,
        "q" to q?.trim()?.ifEmpty { null },
    )

    suspend fun page(path: String, body: J): Page {
        val page = Api.query(path, body).also { if ("items" !in it) throw Api.unreadable() }.let { withContext(Dispatchers.Default) { Page.of(it).let { p -> if (body.b("collapseLinked")) p.copy(items = Versions.tidy(p.items)) else p } } }
        val changed = withContext(Dispatchers.IO) { Outbox.waiting("status") }.associate { it.dedupe.orEmpty().substringAfter(':').toIntOrNull() to Status.of(it.json.s("status")) }
        return if (changed.isEmpty()) page else page.copy(items = page.items.map { b -> changed[b.id]?.let { b.copy(status = it) } ?: b })
    }
    suspend fun total(rules: List<J>): Int = page("/books/query", body(0, null, rules, size = 1)).total
    /** A book with everything on its page. The saved place comes from a route of its own. */
    suspend fun detail(id: Int): J = coroutineScope {
        val book = async { Api.obj("/books/$id") }
        // Null when the server gave no clear answer. Only a clear answer may lead to a place being forgotten.
        val places = async { try { Api.obj("/reading-progress", "bookId" to id).a("items") } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: java.io.IOException) { null } }
        val found = book.await()
        // The place in an audiobook is kept on a route of its own, and the one above says nothing about it.
        val sound = found.a("files").firstOrNull { kindOf(it.s("format")) == Kind.Audio }?.str("id")
        var listened: J? = null
        val asked = sound != null && try { listened = PlaybackSync.load(id); !Api.offline.value } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: java.io.IOException) { false }
        val answer = places.await(); val heard = answer != null && !Api.offline.value
        val read = answer.orEmpty().filter { it.dbl("percentage") > 0 }.map { Reach(it.str("fileId"), it.dbl("percentage"), instant(it.s("updatedAt")) ?: Instant.EPOCH) } +
            listOfNotNull(listened?.takeIf { it.dbl("percentage") > 0 }?.let { Reach(sound!!, it.dbl("percentage"), instant(it.s("capturedAt")) ?: Instant.EPOCH) })
        // Reading on this phone may be ahead of what the server has heard, and is all there is without a connection.
        // One that was sent and is gone from the server was reset on another device, so the phone forgets it too.
        val (gone, kept) = here(found).partition { h -> h.sent && if (h.sound) asked && listened == null else heard && read.none { it.file == h.file } }
        if (gone.isNotEmpty()) { app.perigee.reader.Places.forget(gone.mapNotNull { it.file.toIntOrNull() }); if (gone.any { it.sound }) withContext(Dispatchers.IO) { Db.put("audio:$id", "{}") } }
        val all = read + kept.filter { h -> read.none { it.file == h.file && it.at >= h.at } }
        mine(found, id).with("readingProgress" to all.maxByOrNull { it.at }?.percent, "fileProgress" to all.sortedBy { it.at }.associate { it.file to it.percent })
    }

    /** Changes that still wait for the server are shown as if they were made, because they will be. */
    private suspend fun mine(book: J, id: Int): J {
        var b = book
        Outbox.unsent("status:$id")?.s("status")?.let { b = b.with("readStatus" to (b.o("readStatus") ?: jo()).with("status" to it)) }
        Outbox.unsent("rating:$id")?.let { b = b.with("rating" to it.d("rating"), "ratingExact" to it.d("rating")) }
        Outbox.unsent("note:$id")?.let { b = b.with("personalNote" to it.s("note")) }
        return b
    }

    private class Reach(val file: String, val percent: Double, val at: Instant, val sent: Boolean = false, val sound: Boolean = false)

    private suspend fun here(book: J): List<Reach> = withContext(Dispatchers.IO) {
        val files = book.a("files").map { it.int("id") }.filter { it > 0 }
        val pages = if (files.isEmpty()) emptyList() else Db.it.readableDatabase.rows("SELECT file, body FROM places WHERE file IN (${files.joinToString()})") { num("file") to parseObj(str("body")) }
            .mapNotNull { (f, p) -> Reach("$f", p.dbl("percent"), instant(p.s("at")) ?: return@mapNotNull null, p.b("sent") && Outbox.unsent("progress:$f") == null) }
        val sound = Db.get("audio:${book.int("id")}")?.let(::parseObj)?.let { p -> val f = p.s("file") ?: return@let null; val at = instant(p.s("capturedAt")) ?: return@let null; Reach(f, p.dbl("percent"), at, p.b("sent") && Outbox.unsent("playback:${book.int("id")}") == null, sound = true) }
        (pages + listOfNotNull(sound)).filter { it.percent > 0 }
    }

    /** Which books, for calls that change several at once. */
    private fun ids(books: Collection<Int>) = "bookIds" to books.toList()

    fun setStatus(book: Int, status: Status) = Outbox.add("status", "PATCH", "/books/$book/status", jo("status" to status.key), dedupe = "status:$book", then = Event.Books(setOf(book)))

    suspend fun setStatuses(books: Collection<Int>, status: Status) {
        if (books.size == 1) return setStatus(books.first(), status)
        Api.post("/books/bulk-set-status", jo(ids(books), "status" to status.key))
        Bus.send(Event.Books(books.toSet()))
        Toasts.show("${books.size} books set to ${status.label}")
    }

    fun rate(book: Int, stars: Double?) = Outbox.add("rating", "PATCH", "/books/$book/personal-rating", jo("rating" to stars), dedupe = "rating:$book", then = Event.Books(setOf(book)))
    fun note(book: Int, text: String?) = Outbox.add("note", "PATCH", "/books/$book/personal-note", jo("note" to text), dedupe = "note:$book", then = Event.Books(setOf(book)))

    suspend fun delete(books: Collection<Int>) {
        Api.delete("/books", jo(ids(books)))
        Bus.send(Event.Books(books.toSet()))
    }

    suspend fun collections(): List<J> = Api.get("/collections").objects()
    suspend fun addTo(collection: Int, books: Collection<Int>) { Api.post("/collections/$collection/books", jo(ids(books))); Bus.send(Event.Shelves) }
    suspend fun removeFrom(collection: Int, books: Collection<Int>) { Api.delete("/collections/$collection/books", jo(ids(books))); Bus.send(Event.Shelves) }
    suspend fun libraries(): List<J> = Api.get("/libraries").let { e -> e.objects().ifEmpty { (e as? J)?.a("items").orEmpty() } }
    suspend fun names(kind: String, q: String): List<String> = Api.get("/metadata/$kind", "q" to q.trim().ifEmpty { null }).let { e ->
        (e as? kotlinx.serialization.json.JsonArray)?.mapNotNull {
            when (it) {
                is kotlinx.serialization.json.JsonPrimitive -> it.content
                is J -> (it["name"] ?: it["value"] ?: it["label"])?.let { v -> (v as? kotlinx.serialization.json.JsonPrimitive)?.content }
                else -> null
            }
        }.orEmpty()
    }
}
