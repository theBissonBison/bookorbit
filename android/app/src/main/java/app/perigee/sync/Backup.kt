package app.perigee.sync

import app.perigee.audio.Queue
import app.perigee.core.AppScope
import app.perigee.core.Db
import app.perigee.core.J
import app.perigee.core.Prefs
import app.perigee.core.a
import app.perigee.core.b
import app.perigee.core.int
import app.perigee.core.jo
import app.perigee.core.l
import app.perigee.core.lng
import app.perigee.core.num
import app.perigee.core.objOrEmpty
import app.perigee.core.parseJson
import app.perigee.core.rows
import app.perigee.core.s
import app.perigee.core.str
import app.perigee.core.toJson
import app.perigee.core.values
import app.perigee.data.WordWall
import app.perigee.net.Api
import app.perigee.net.ApiError
import app.perigee.net.Offline
import app.perigee.net.Server
import app.perigee.net.Session
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

/**
 * Keeps what the app remembers on the server too, for each user: every setting, the word wall, and what was chosen for single books.
 * A new phone gets it all back at sign-in, and phones of one user follow each other. Each thing has a name and the time of its last
 * change, and the newest change wins. What the server has a place of its own for, such as progress and highlights, goes there instead.
 */
object Backup {
    /** Things that wait to be sent. */
    val left = MutableStateFlow(0)
    /** When everything was last on the server, or 0. */
    val last = MutableStateFlow(0L)
    val able: Boolean get() = Session.has("app-data")

    private const val CURSOR = "backup:cursor"
    private const val LAST = "backup:last"
    /** Older than every change somebody made: what the phone had before the server knew any of it. */
    private const val BEFORE = 1L
    private const val MOST = 200_000
    private val one = Mutex()
    private var job: Job? = null
    @Volatile private var soon = Long.MAX_VALUE

    /** While signing out, when what is put back to its beginning is no change of the user's. */
    @Volatile private var resting = false
    fun rest() { resting = true; job?.cancel() }

    fun init() { resting = false; if (Session.state.value != Session.State.Out) Prefs.belongTo("${Server.instanceId}:${Session.userId}"); last.value = Db.get(LAST)?.toLongOrNull() ?: 0; count() }
    private fun count() { left.value = Db.it.readableDatabase.rows("SELECT count(*) AS n FROM backup WHERE dirty = 1") { num("n") }.first() }

    /** Small notes about a single book in the table of odds and ends, and Up Next where the server has no place of its own for it. The rest of that table is of use to this phone only. */
    fun keeps(key: String): Boolean = key == "helpConsent" || key == "queue" && !Session.has("audiobook-up-next") || listOf("voice:", "turned:", "own:", "reach:").any(key::startsWith)

    /** Something was changed by the user. [quietly] is for what changes all the time while a book is open: it goes along with the next change, or after a minute. */
    fun note(name: String, quietly: Boolean = false) {
        if (Session.state.value == Session.State.Out || resting) return
        AppScope.launch(Dispatchers.IO) { if (resting) return@launch; mark(name); count(); plan(if (quietly) 60_000 else 3000) }
    }
    @Synchronized private fun mark(name: String) {
        val was = known(name) ?: 0; val at = maxOf(System.currentTimeMillis(), was + 1)
        Db.it.writableDatabase.insertWithOnConflict("backup", null, values("name" to name, "at" to at, "dirty" to 1), android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE)
    }
    private fun known(name: String): Long? = Db.it.readableDatabase.rows("SELECT at FROM backup WHERE name = ?", name) { lng("at") }.firstOrNull()
    private fun waits(name: String): Boolean = Db.it.readableDatabase.rows("SELECT 1 AS n FROM backup WHERE name = ? AND dirty = 1", name) { 1 }.isNotEmpty()

    @Synchronized private fun plan(wait: Long) {
        if (!able) return
        val at = System.currentTimeMillis() + wait; if (job?.isActive == true && soon <= at && wait > 3000) return
        job?.cancel(); soon = at
        job = AppScope.launch { delay(wait); AppScope.launch { runCatching { sync() } } }
    }

    /** Fetches what other phones changed, then sends what changed here. */
    suspend fun sync(entering: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        if (Session.state.value != Session.State.In && !entering || !able) return@withContext false
        val user = Session.userId
        try {
            one.withLock {
                pull(user); push(user); if (Session.userId != user) return@withLock false
                val now = System.currentTimeMillis(); Db.put(LAST, "$now"); last.value = now; true
            }
        } catch (e: CancellationException) { throw e } catch (_: Offline) { false } catch (_: ApiError) { false } finally { count() }
    }

    private suspend fun pull(user: Int) {
        var cursor = Db.get(CURSOR); val first = cursor == null; var total: Int
        while (true) {
            val page = Api.live("/app-data", "since" to cursor).objOrEmpty(); if (Session.userId != user) return
            for (e in page.a("entries")) runCatching { take(e.str("key"), e["value"] ?: JsonNull, e.l("at") ?: 0) }
            cursor = page.s("cursor") ?: return; total = page.int("total")
            if (!page.b("hasMore")) break
        }
        if (first) everything().forEach { if (known(it) == null) keep(it, BEFORE, true) }
        // The server was put back to an older day, so it gets everything once more. It keeps whatever is newer there.
        else if (total < Db.it.readableDatabase.rows("SELECT count(*) AS n FROM backup WHERE dirty = 0") { num("n") }.first()) Db.it.writableDatabase.execSQL("UPDATE backup SET dirty = 1")
        Db.put(CURSOR, cursor)
    }
    private fun keep(name: String, at: Long, dirty: Boolean) { Db.it.writableDatabase.insertWithOnConflict("backup", null, values("name" to name, "at" to at, "dirty" to dirty), android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE) }

    /** One thing as the server has it. */
    @Synchronized private fun take(name: String, value: JsonElement, at: Long) {
        val mine = known(name); val grows = name.startsWith(MOMENTS) || name.removePrefix("pref:") in Prefs.grows && waits(name)
        if (mine != null && mine >= at && !grows) return
        val (kind, id) = name.split(':', limit = 2).takeIf { it.size == 2 } ?: return
        var more = false
        when (kind) {
            "pref" -> {
                if (!Prefs.travels(id)) return
                // The first phone keeps these for itself, and only a phone that has none of its own yet starts with them.
                if (id in Prefs.ownHere && Prefs.export(id) != null) return keep(name, at, false)
                val both = if (grows) merged(value, Prefs.export(id)) else null
                if (both != null && both != value) more = true
                Prefs.import(id, both ?: value)
            }
            "kv" -> { if (!keeps(id)) return; Db.store(id, (value as? JsonPrimitive)?.takeIf { it.isString }?.content); if (id == "queue") Queue.again() }
            "word" -> WordWall.restore(id, value as? J)
            "moments" -> { val book = id.toIntOrNull() ?: return; (value as? JsonArray)?.let { restore(book, it) }; if (mine != null && mine >= at) return; more = waits(name) }
            else -> return
        }
        keep(name, if (more) maxOf(System.currentTimeMillis(), at + 1) else at, more)
    }

    private suspend fun push(user: Int) {
        while (true) {
            val rows = Db.it.readableDatabase.rows("SELECT name, at FROM backup WHERE dirty = 1 ORDER BY at LIMIT 200") { str("name")!! to lng("at") }; if (rows.isEmpty()) return
            var size = 0; val batch = ArrayList<Triple<String, Long, JsonElement>>()
            for ((name, at) in rows) {
                val v = read(name); val n = v.toString().toByteArray().size
                if (n > MOST) { Db.it.writableDatabase.delete("backup", "name = ?", arrayOf(name)); continue }
                if (size + n > MOST && batch.isNotEmpty()) break
                size += n; batch += Triple(name, at, v)
            }
            if (Session.userId != user) return
            if (batch.isNotEmpty()) send(batch)
            // Something that changed again in the meantime has another time by now, and stays on the list.
            for ((name, at, _) in batch) Db.it.writableDatabase.execSQL("UPDATE backup SET dirty = 0 WHERE name = ? AND at = ?", arrayOf<Any>(name, at))
        }
    }
    /** One thing the server will not take must not hold up the others. */
    private suspend fun send(batch: List<Triple<String, Long, JsonElement>>) {
        try { Api.patch("/app-data", jo("entries" to batch.map { (name, at, v) -> jo("key" to name, "value" to v, "at" to at) })) } catch (e: ApiError) {
            if (e.status != 400) throw e
            if (batch.size > 1) { send(batch.take(batch.size / 2)); send(batch.drop(batch.size / 2)) } else Db.it.writableDatabase.delete("backup", "name = ?", arrayOf(batch[0].first))
        }
    }

    // What there is to keep

    private const val MOMENTS = "moments:"

    private fun everything(): List<String> = Prefs.names().map { "pref:$it" } +
        Db.it.readableDatabase.rows("SELECT key FROM kv") { str("key")!! }.filter(::keeps).map { "kv:$it" } +
        Db.it.readableDatabase.rows("SELECT word FROM words") { "word:" + str("word") } +
        Db.it.readableDatabase.rows("SELECT DISTINCT book FROM moments") { MOMENTS + num("book") }

    private fun read(name: String): JsonElement {
        val id = name.substringAfter(':')
        return when (name.substringBefore(':')) {
            "pref" -> Prefs.export(id) ?: JsonNull
            "kv" -> Db.get(id).toJson()
            "word" -> WordWall.saved(id) ?: JsonNull
            "moments" -> Db.it.readableDatabase.rows("SELECT * FROM moments WHERE book = ? ORDER BY at DESC LIMIT 60", id) { jo("kind" to str("kind"), "position" to lng("position"), "chapter" to str("chapter"), "at" to lng("at"), "session" to str("session")) }.toJson()
            else -> JsonNull
        }
    }
    private fun restore(book: Int, list: JsonArray) {
        val have = Db.it.readableDatabase.rows("SELECT at, kind FROM moments WHERE book = $book") { lng("at") to str("kind") }.toSet()
        for (m in list.filterIsInstance<J>().sortedBy { it.l("at") ?: 0 }) if ((m.l("at") ?: 0) to m.s("kind") !in have)
            Db.it.writableDatabase.insert("moments", null, values("book" to book, "session" to m.str("session"), "kind" to m.str("kind"), "position" to (m.l("position") ?: 0), "chapter" to m.s("chapter"), "at" to (m.l("at") ?: 0)))
    }

    /** Two phones each added to a collection. Both additions stay, and where they disagree this phone's is newer. */
    fun merged(theirs: JsonElement, mine: JsonElement?): JsonElement {
        fun inside(e: JsonElement?) = (e as? J)?.s("s")?.let { parseJson(it) }
        val a = inside(theirs); val b = inside(mine)
        val both: JsonElement = when { a is J && b is J -> J(a + b); a is JsonArray && b is JsonArray -> JsonArray((a + b).distinct()); else -> return mine ?: theirs }
        return jo("s" to both.toString())
    }
}
