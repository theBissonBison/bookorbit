package app.perigee.sync

import app.perigee.core.Db
import app.perigee.core.J
import app.perigee.core.parseObj
import app.perigee.core.int
import app.perigee.core.jo
import app.perigee.core.objOrEmpty
import app.perigee.core.instant
import app.perigee.core.s
import app.perigee.core.str
import app.perigee.core.with
import app.perigee.net.Api
import app.perigee.net.ApiError
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

/** Saves the place in an audiobook. Another device may have saved since, so each save says which version it follows. */
object PlaybackSync {
    /** Another device is somewhere else in this book, by more than a minute. */
    data class Conflict(val book: Int, val theirs: J)
    val conflicts = MutableSharedFlow<Conflict>(extraBufferCapacity = 2)
    private val revisions = HashMap<Int, Int>()

    fun save(book: Int, asset: String, positionMs: Long, manifest: String, at: java.time.Instant = java.time.Instant.now()) {
        val body = jo("assetId" to asset, "positionMs" to positionMs.coerceAtLeast(0), "capturedAt" to at.toString(), "operationId" to UUID.randomUUID().toString(), "manifestRevision" to manifest)
        Outbox.add("playback", "PUT", "/audiobooks/$book/playback-state", body, dedupe = "playback:$book", ref = book.toString())
    }

    fun known(book: Int, revision: Int) { synchronized(revisions) { revisions[book] = revision } }

    suspend fun load(book: Int): J? = try {
        Api.obj("/audiobooks/$book/playback-state").takeIf { it.isNotEmpty() }?.also { known(book, it.int("revision")) }
    } catch (e: ApiError) {
        if (e.status == 404) null else throw e
    }

    internal suspend fun send(op: Waiting) {
        val book = op.ref!!.toInt()
        val base = synchronized(revisions) { revisions[book] } ?: current(book)?.int("revision") ?: 0
        try {
            known(book, Api.put(op.path, op.json.with("baseRevision" to base)).objOrEmpty().int("revision"))
            sent(book, op.json.s("capturedAt"))
        } catch (e: ApiError) {
            if (e.status != 409) throw if (e.status == 412) return else e
            val theirs = current(book)
            known(book, theirs?.int("revision") ?: 0)
            val mine = instant(op.json.s("capturedAt"))
            val other = instant(theirs?.s("capturedAt"))
            // The newest listener wins. When the other one is newer and somewhere else, the player asks.
            if (theirs != null && mine != null && other != null && other.isAfter(mine)) {
                conflicts.tryEmit(Conflict(book, theirs))
                return
            }
            known(book, Api.put(op.path, op.json.with("baseRevision" to (theirs?.int("revision") ?: 0), "operationId" to UUID.randomUUID().toString())).objOrEmpty().int("revision"))
        }
    }

    /** Remembers that the server has this place. Should it be gone there later, the book was reset. */
    private suspend fun sent(book: Int, at: String?) = withContext(Dispatchers.IO) { Db.get("audio:$book")?.let(::parseObj)?.takeIf { it.s("capturedAt") == at }?.let { Db.put("audio:$book", it.with("sent" to true).toString()) } }

    private suspend fun current(book: Int): J? = try {
        Api.live("/audiobooks/$book/playback-state").objOrEmpty().takeIf { it.isNotEmpty() && it.str("assetId").isNotEmpty() }
    } catch (e: ApiError) {
        if (e.status == 404) null else throw e
    }
}
