package app.perigee.data

import androidx.compose.runtime.Immutable
import app.perigee.core.Bus
import app.perigee.core.Db
import app.perigee.core.Event
import app.perigee.core.J
import app.perigee.core.a
import app.perigee.core.b
import app.perigee.core.d
import app.perigee.core.has
import app.perigee.core.i
import app.perigee.core.int
import app.perigee.core.jo
import app.perigee.core.joSet
import app.perigee.core.objOrEmpty
import app.perigee.core.objects
import app.perigee.core.s
import app.perigee.core.str
import app.perigee.net.Api
import app.perigee.sync.Outbox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.util.UUID

@Immutable
data class Highlight(val id: Int, val cfi: String?, val text: String, val color: String, val style: String, val note: String?, val chapter: String?, val at: String?, val starred: Boolean)
@Immutable
data class Bookmark(val id: String, val cfi: String?, val title: String, val note: String?, val at: String?, val page: Int?, val seconds: Double?)

/** Highlights and bookmarks of a book. What was made offline is already in the lists, and is sent when it can be. */
object Marks {
    private fun temp(): Int = -(System.nanoTime() / 1000 % 2_000_000_000).toInt() - 1

    suspend fun highlights(book: Int): List<Highlight> {
        val all = ArrayList<J>()
        var page = 1
        while (true) {
            val j = Api.obj("/books/$book/annotations", "page" to page, "pageSize" to 100)
            all += j.a("items")
            if (all.size >= j.int("total") || j.a("items").isEmpty() || page++ > 40) break
        }
        return overlay(book, withContext(Dispatchers.Default) { all.map(::highlight) })
    }
    private fun highlight(j: J) = Highlight(j.int("id"), j.s("cfi"), j.str("text"), j.str("color", "#FACC15"), j.str("style", "highlight"), j.s("note")?.ifBlank { null }, j.s("chapterTitle"), j.s("createdAt"), j.has("starredAt"))

    /** Puts changes that were not sent yet on top of what the server knows. */
    private suspend fun overlay(book: Int, server: List<Highlight>): List<Highlight> = withContext(Dispatchers.IO) {
        var list = server
        val base = "/books/$book/annotations"
        for (op in Outbox.waiting("mark")) {
            if (op.path == base) { val b = op.json; if (list.none { it.cfi == b.s("cfi") && it.text == b.str("text") }) list = list + Highlight(op.ref!!.toInt(), b.s("cfi"), b.str("text"), b.str("color"), b.str("style"), b.s("note"), b.s("chapterTitle"), Instant.ofEpochMilli(op.at).toString(), false) }
            else if (op.path.startsWith("$base/")) { val id = op.path.substringAfterLast('/').toIntOrNull(); list = if (op.method == "DELETE") list.filter { it.id != id } else list.map { if (it.id == id) edited(it, op.json) else it } }
        }
        list
    }
    private fun edited(h: Highlight, b: J) = h.copy(note = if ("note" in b) b.s("note") else h.note, color = b.s("color") ?: h.color, style = b.s("style") ?: h.style, starred = if ("starred" in b) b.b("starred") else h.starred)

    fun add(book: Int, file: Int, cfi: String, text: String, color: String, style: String, note: String?, chapter: String?): Highlight {
        val id = temp()
        Outbox.add("mark-add", "POST", "/books/$book/annotations", joSet("bookFileId" to file.takeIf { it > 0 }, "cfi" to cfi, "text" to text.take(20_000), "color" to color, "style" to style, "note" to note?.ifBlank { null }, "chapterTitle" to chapter?.take(500)), ref = "$id")
        return Highlight(id, cfi, text, color, style, note, chapter, Instant.now().toString(), false)
    }
    fun edit(book: Int, id: Int, change: J) = Outbox.add("mark-edit", "PATCH", "/books/$book/annotations/$id", change, then = Event.Marks)
    fun delete(book: Int, id: Int) = Outbox.add("mark-delete", "DELETE", "/books/$book/annotations/$id", null, then = Event.Marks)

    suspend fun bookmarks(book: Int, audio: Boolean = false): List<Bookmark> {
        val path = if (audio) "/audiobooks/$book/bookmarks" else "/books/$book/bookmarks"
        val server = Api.get(path).let { e -> e.objects().ifEmpty { e.objOrEmpty().a("items") } }.map { Bookmark(it.str("id"), it.s("cfi"), it.str("title"), it.s("note"), it.s("createdAt"), it.i("pageIndex"), it.d("positionMs")?.div(1000) ?: it.d("positionSeconds")) }
        return withContext(Dispatchers.IO) {
            var list = server
            for (op in Outbox.waiting("mark")) {
                if (op.path == path) { val b = op.json; if (list.none { it.title == b.str("title") && it.cfi == b.s("cfi") }) list = list + Bookmark(op.ref!!, b.s("cfi"), b.str("title"), b.s("note"), Instant.ofEpochMilli(op.at).toString(), b.i("page"), b.d("positionMs")?.div(1000)) }
                else if (op.path.startsWith("$path/")) { val id = op.path.substringAfterLast('/'); list = if (op.method == "DELETE") list.filter { it.id != id } else list.map { if (it.id == id) it.copy(title = op.json.s("title") ?: it.title, note = if ("note" in op.json) op.json.s("note") else it.note) else it } }
            }
            list
        }
    }

    fun bookmark(book: Int, file: Int, title: String, cfi: String? = null, page: Int? = null): Bookmark {
        val id = temp()
        Outbox.add("mark-add", "POST", "/books/$book/bookmarks", joSet("bookFileId" to file.takeIf { it > 0 }, "cfi" to cfi, "page" to page, "title" to title.take(500)), ref = "$id")
        return Bookmark("$id", cfi, title, null, Instant.now().toString(), page, null)
    }
    fun bookmarkAudio(book: Int, positionMs: Long, title: String, chapter: String?): Bookmark {
        val id = temp()
        Outbox.add("mark-add", "POST", "/audiobooks/$book/bookmarks", joSet("clientId" to UUID.randomUUID().toString(), "positionMs" to positionMs, "title" to title.take(500), "chapterId" to chapter), ref = "$id")
        return Bookmark("$id", null, title, null, Instant.now().toString(), null, positionMs / 1000.0)
    }
    fun editBookmark(book: Int, id: String, title: String?, note: String?, audio: Boolean = false) = Outbox.add("mark-edit", "PATCH", "/${if (audio) "audiobooks" else "books"}/$book/bookmarks/$id", if (note != null) joSet("title" to title, "note" to note) else joSet("title" to title), then = Event.Marks)
    fun deleteBookmark(book: Int, id: String, audio: Boolean = false) = Outbox.add("mark-delete", "DELETE", "/${if (audio) "audiobooks" else "books"}/$book/bookmarks/$id", null, then = Event.Marks)

    /** A note about the book, not tied to a highlight. */
    fun journal(book: Int, body: String, quote: String?, chapter: String?, percent: Double?, cfi: String?) =
        Outbox.add("journal", "POST", "/books/$book/journal", joSet("clientId" to UUID.randomUUID().toString(), "body" to body, "quote" to quote?.ifBlank { null }, "chapterTitle" to chapter, "positionPercent" to percent, "cfi" to cfi, "createdAt" to Instant.now().toString()), then = Event.Marks)
}
