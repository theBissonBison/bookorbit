package app.perigee.audio

import app.perigee.core.AppScope
import app.perigee.core.Db
import app.perigee.core.J
import app.perigee.core.Toasts
import app.perigee.core.a
import app.perigee.core.int
import app.perigee.core.jo
import app.perigee.core.objOrEmpty
import app.perigee.core.parseObj
import app.perigee.core.s
import app.perigee.core.str
import app.perigee.core.l
import app.perigee.data.Book
import app.perigee.net.Api
import app.perigee.net.Session
import app.perigee.sync.Outbox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

data class Queued(val id: Int, val title: String, val author: String, val version: String?, val length: Long?)

/** Up Next. Kept on the server when it can, so every device shares it, and on this phone in any case. */
object Queue {
    val items = MutableStateFlow<List<Queued>>(emptyList())
    private val shared: Boolean get() = Session.has("audiobook-up-next")

    private fun read(j: J) = j.a("items").map { Queued(it.int("bookId"), it.str("title"), it.str("author"), it.s("coverVersion"), it.l("durationMs")) }

    fun load() = AppScope.launch {
        items.value = read(parseObj(Db.get("queue")))
        if (shared && Outbox.waiting("queue").isEmpty()) runCatching { items.value = read(Api.live("/audiobooks/up-next").objOrEmpty()); keep() }
    }

    /** Another phone changed it. */
    fun again() { items.value = read(parseObj(Db.get("queue"))) }

    private fun keep() { val v = items.value; AppScope.launch(Dispatchers.IO) { Db.put("queue", jo("items" to v.map { jo("bookId" to it.id, "title" to it.title, "author" to it.author, "coverVersion" to it.version, "durationMs" to it.length) }).toString()) } }

    fun set(list: List<Queued>) {
        items.value = list
        keep()
        if (shared) Outbox.add("queue", "PUT", "/audiobooks/up-next", jo("bookIds" to list.map { it.id }), dedupe = "queue")
    }
    fun add(b: Book) {
        if (items.value.any { it.id == b.id }) return Toasts.show("Already in Up Next")
        set(items.value + Queued(b.id, b.title, b.author, b.coverVersion, null))
        Toasts.show("Added to Up Next", "Undo") { remove(b.id) }
    }
    fun remove(id: Int) = set(items.value.filter { it.id != id })
}
