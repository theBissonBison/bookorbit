package app.perigee.sync

import app.perigee.core.AppScope
import app.perigee.core.Bus
import app.perigee.core.Db
import app.perigee.core.Event
import app.perigee.core.J
import app.perigee.core.Toasts
import app.perigee.core.a
import app.perigee.core.i
import app.perigee.core.lng
import app.perigee.core.num
import app.perigee.core.objOrEmpty
import app.perigee.core.parseObj
import app.perigee.core.rows
import app.perigee.core.s
import app.perigee.core.say
import app.perigee.core.str
import app.perigee.core.values
import app.perigee.net.Api
import app.perigee.net.ApiError
import app.perigee.net.Offline
import app.perigee.net.Session
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

data class Waiting(val id: Long, val kind: String, val method: String, val path: String, val body: String?, val ref: String?, val tries: Int, val dedupe: String?, val at: Long) {
    val json: J get() = parseObj(body)
}

/**
 * Changes on their way to the server, oldest first. A change shows on screen at once; if there is no connection it waits
 * here and is sent when the connection is back.
 */
object Outbox {
    /** How many changes the server has not seen yet. Signing out asks first while this is not zero. */
    val pending = MutableStateFlow(0)
    private val lock = Mutex()
    /** Marks made offline have a negative id until the server gives them a real one. */
    private val realIds = ConcurrentHashMap<String, String>()
    private val after = ConcurrentHashMap<Long, Event>()

    fun init() { AppScope.launch(Dispatchers.IO) { count() } }

    private fun count() { pending.value = Db.it.readableDatabase.rows("SELECT count(*) FROM outbox") { getInt(0) }.first() }

    /**
     * @param dedupe a later change with the same name replaces an earlier one that has not been sent
     * @param ref for a new mark, the temporary id it has on this phone
     */
    fun add(kind: String, method: String, path: String, body: J?, dedupe: String? = null, ref: String? = null, then: Event? = null) {
        AppScope.launch(Dispatchers.IO) {
            val db = Db.it.writableDatabase
            if (dedupe != null) db.delete("outbox", "dedupe = ?", arrayOf(dedupe))
            val id = db.insert("outbox", null, values("kind" to kind, "dedupe" to dedupe, "method" to method, "path" to path, "body" to body?.toString(), "ref" to ref, "at" to System.currentTimeMillis()))
            if (then != null) after[id] = then
            count()
            flush()
            // Still here means there is no connection. The screens show the change all the same.
            if (then != null && waiting().any { it.id == id }) Bus.send(then)
        }
    }

    fun waiting(kindPrefix: String? = null): List<Waiting> = Db.it.readableDatabase.rows("SELECT * FROM outbox ORDER BY id") {
        Waiting(lng("id"), str("kind")!!, str("method")!!, str("path")!!, str("body"), str("ref"), num("tries"), str("dedupe"), lng("at"))
    }.filter { kindPrefix == null || it.kind.startsWith(kindPrefix) }

    /** The newest value that was set here and not sent yet, so an offline screen shows what the user chose. */
    suspend fun unsent(dedupe: String): J? = withContext(Dispatchers.IO) { waiting().lastOrNull { it.dedupe == dedupe }?.json }

    suspend fun flush(): Unit = withContext(Dispatchers.IO) {
        if (Session.state.value != Session.State.In || !lock.tryLock()) return@withContext
        var again = false
        // A change the server chokes on must not hold up the ones behind it. It is tried again the next time.
        val later = HashSet<Long>()
        try {
            while (true) {
                val next = waiting().firstOrNull { it.id !in later } ?: break
                val keep = try {
                    sendOne(next)
                    false
                } catch (e: Offline) {
                    break
                } catch (e: ApiError) {
                    when {
                        e.status == 401 -> break
                        e.status == 429 || e.status >= 500 -> (next.tries < 30).also { if (!it) report(next, e) }
                        else -> { report(next, e); false }
                    }
                }
                if (keep) {
                    Db.it.writableDatabase.execSQL("UPDATE outbox SET tries = tries + 1 WHERE id = ${next.id}")
                    if (next.tries % 3 == 2) later += next.id else delay(1500L * (next.tries % 3 + 1))
                } else {
                    Db.it.writableDatabase.delete("outbox", "id = ?", arrayOf(next.id.toString()))
                    after.remove(next.id)?.let(Bus::send)
                }
                count()
            }
            again = waiting().any { it.id !in later } && !Api.offline.value
        } finally {
            lock.unlock()
            count()
        }
        // Something was added while the last answer was on its way.
        if (again && waiting().firstOrNull()?.tries == 0 && Session.state.value == Session.State.In) flush()
    }

    private fun report(op: Waiting, e: ApiError) {
        // A mark deleted on another device needs no message.
        if (e.status == 404 && op.kind.startsWith("mark")) return
        if (op.kind in setOf("progress", "session")) return
        Toasts.show("Not saved: ${e.say()}")
        Bus.send(Event.Marks)
        Bus.send(Event.Books(null))
    }

    private suspend fun sendOne(op: Waiting) {
        var path = op.path
        Regex("/(-\\d+)$").find(path)?.let { m -> path = path.replace(m.groupValues[1], realId(m.groupValues[1]) ?: return) }
        when (op.kind) {
            "playback" -> PlaybackSync.send(op)
            "mark-add" -> {
                // The server cannot tell a repeated highlight from a new one, so after an unclear failure look first.
                val body = op.json
                val same = if (op.tries > 0 || System.currentTimeMillis() - op.at > 60_000) existing(path, body) else null
                val id = same ?: Api.post(path, body).objOrEmpty().s("id")
                if (op.ref != null && id != null) {
                    realIds[op.ref] = id
                    Db.put("mark:${op.ref}", id)
                }
                Bus.send(Event.Marks)
            }
            "progress" -> {
                val answer = Api.put(path, op.json).objOrEmpty()
                if (answer.a("results").any { it.s("status") == "superseded" }) Bus.send(Event.Progress(null))
            }
            else -> Api.any(op.method, path, op.body)
        }
    }

    private fun realId(temp: String): String? = realIds[temp] ?: Db.get("mark:$temp")

    private suspend fun existing(path: String, body: J): String? {
        val list = Api.live(path).let { e -> (e as? kotlinx.serialization.json.JsonArray)?.filterIsInstance<J>() ?: e.objOrEmpty().a("items") }
        return list.firstOrNull { it.s("cfi") == body.s("cfi") && body.s("cfi") != null && (it.s("text") ?: it.s("title")) == (body.s("text") ?: body.str("title")) }?.s("id")
    }
}
