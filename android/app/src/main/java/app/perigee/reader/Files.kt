package app.perigee.reader

import app.perigee.App
import app.perigee.core.J
import app.perigee.core.a
import app.perigee.core.b
import app.perigee.core.instant
import app.perigee.core.jo
import app.perigee.core.joSet
import app.perigee.core.l
import app.perigee.core.d
import app.perigee.core.dbl
import app.perigee.core.obj
import app.perigee.core.parseObj
import app.perigee.core.rows
import app.perigee.core.s
import app.perigee.core.str
import app.perigee.core.values
import app.perigee.core.Db
import app.perigee.core.Event
import app.perigee.data.Book
import app.perigee.data.BookFile
import app.perigee.net.Api
import app.perigee.sync.Outbox
import app.perigee.work.Downloads
import app.perigee.work.Room
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** The file a reader opens: the stored copy, or one fetched for now and kept for a while. */
object BookFiles {
    private val folder: File get() = File(App.it.cacheDir, "reading").apply { mkdirs() }

    /** The copy kept for now could not be read. The next try fetches a new one. */
    fun forget(file: BookFile) { folder.listFiles()?.filter { it.name.startsWith("${file.id}-") }?.forEach { it.delete() } }

    private val lines = ConcurrentHashMap<Int, Mutex>()
    private val arriving = ConcurrentHashMap<Int, Float>()
    private val waited = ConcurrentHashMap.newKeySet<Int>()

    private fun version(book: Book, file: BookFile) = book.raw.a("files").firstOrNull { it.l("id")?.toInt() == file.id }?.let { it.s("fileHash") ?: it.s("contentVersion") } ?: "${file.size}"
    private fun place(book: Book, file: BookFile) = File(folder, "${file.id}-${version(book, file).filter(Char::isLetterOrDigit)}.${file.format}")
    /** A kept copy counts only when it is what the server describes. Without a connection it is better than nothing. */
    private fun good(saved: File, file: BookFile) = saved.length() > 0 && (Api.offline.value || sound(saved, file.format) && (file.size <= 0 || saved.length() == file.size))

    /** Whether a reader waits for a book right now. */
    val wanted: Boolean get() = waited.isNotEmpty()
    /** The copy that was fetched for reading, when it is whole and the one the server describes. [patient] waits for one that is on its way. */
    suspend fun kept(book: Book, file: BookFile, patient: Boolean): File? = withContext(Dispatchers.IO) {
        fun whole() = place(book, file).takeIf { file.size > 0 && it.length() == file.size && sound(it, file.format) }
        if (patient) lines.getOrPut(file.id) { Mutex() }.withLock { whole() } else whole()
    }

    /** Fetches a book that is likely to be opened soon. */
    suspend fun ahead(book: Book, file: BookFile) = withContext(Dispatchers.IO) {
        val room = Room.forBooks(); if (file.size !in 1..room / 3) return@withContext
        val to = place(book, file); if (good(to, file)) return@withContext
        lines.getOrPut(file.id) { Mutex() }.withLock { if (!good(to, file)) fetch(file, to) { }; tidy(room, to) }
    }
    private suspend fun fetch(file: BookFile, to: File, progress: (Float) -> Unit) {
        try { Api.file("/books/files/${file.id}/serve", to, { file.id in waited }) { have, total -> val f = if (total > 0) have.toFloat() / total else if (file.size > 0) have.toFloat() / file.size else 0f; arriving[file.id] = f; progress(f) } } finally { arriving -= file.id }
    }
    /** What was opened last stays, twelve files at most, as long as there is room. */
    private fun tidy(room: Long, keep: File) {
        var sum = 0L
        folder.listFiles()?.filter { !it.name.endsWith(".part") || System.currentTimeMillis() - it.lastModified() > 3_600_000 }?.sortedByDescending { it.lastModified() }?.forEachIndexed { i, f -> sum += f.length(); if (f != keep && (i >= 12 || i > 0 && sum > room || f.name.endsWith(".part"))) f.delete() }
    }

    suspend fun open(book: Book, file: BookFile, progress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        val stored = Downloads.file(book.id, file.id)
        if (stored != null && (sound(stored, file.format) || Api.offline.value)) return@withContext stored
        // The stored copy was damaged or removed. It is fetched again, for now and for good.
        Downloads.spoiled(book.id, file.id)
        val saved = place(book, file)
        if (!good(saved, file)) {
            // It may be on its way already. Then there is no need to start again: it only stops standing back for others.
            waited += file.id
            try { coroutineScope { val watch = launch { while (true) { arriving[file.id]?.let(progress); delay(100) } }; lines.getOrPut(file.id) { Mutex() }.withLock { if (!good(saved, file)) fetch(file, saved, progress) }; watch.cancel() } } finally { waited -= file.id }
        }
        saved.setLastModified(System.currentTimeMillis()); tidy(Room.forBooks(), saved)
        saved
    }
}

/** Whether a file can be what it claims to be. Only for a first look: a reader may still find it broken. */
private fun sound(f: File, format: String?): Boolean = f.length() > 0 && when (format) {
    "epub", "kepub", "cbz", "fbz" -> runCatching { java.util.zip.ZipFile(f).use { it.size() > 0 } }.getOrDefault(false)
    "pdf" -> runCatching { f.inputStream().use { i -> ByteArray(1024).let { b -> val n = i.read(b); n > 0 && String(b, 0, n, Charsets.ISO_8859_1).contains("%PDF") } } }.getOrDefault(false)
    else -> true
}

/** A place in a book: how far, and exactly where. */
data class Place(val percent: Double, val cfi: String? = null, val page: Int? = null, val at: Instant? = null, val sent: Boolean = false)

/** The place on this phone and the one on the server. */
class Places(private val book: Int, private val file: Int) {
    suspend fun mine(): Place? = withContext(Dispatchers.IO) { Db.it.readableDatabase.rows("SELECT body FROM places WHERE file = $file") { parseObj(getString(0)) }.firstOrNull()?.let { Place(it.dbl("percent"), it.s("cfi"), it.l("page")?.toInt(), instant(it.s("at")), it.b("sent")) } }
    private suspend fun ask(): Place? = Api.obj("/reading-progress", "bookId" to book).a("items").firstOrNull { it.l("fileId")?.toInt() == file }?.let { Place(it.dbl("percentage"), it.obj("text").s("cfi"), it.obj("text").l("page")?.toInt(), instant(it.obj("text").s("updatedAt") ?: it.s("updatedAt"))) }?.takeIf { it.percent > 0 || it.at != null }

    /**
     * Both places as far as they can be known at once. The server gets a moment to answer. If it needs longer, the book opens where this phone or
     * the server's last answer says, and [late] hears the rest. A book nobody has a place for waits longer, because a wrong guess would be seen.
     */
    suspend fun soon(scope: kotlinx.coroutines.CoroutineScope, late: (Place?, Place?) -> Unit): Pair<Place?, Place?> {
        val mine = mine()
        val before = try { Result.success(kotlinx.coroutines.withContext(app.perigee.net.FromCache()) { ask() }) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { Result.failure(e) }
        val answer = scope.async { both() }
        kotlinx.coroutines.withTimeoutOrNull(if (mine == null && before.isFailure) 5000 else 350) { answer.await() }?.let { return it }
        scope.launch { val (m, t) = answer.await(); if (t != before.getOrNull() || m != mine) late(m, t) }
        return mine to before.getOrNull()
    }

    /** Both places. One that the server once had and no longer knows was reset, here or on another device, so it is forgotten. */
    suspend fun both(): Pair<Place?, Place?> {
        // Only a clear answer counts. An error or a lost connection says nothing about the place.
        val answer = try { Result.success(ask()) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { Result.failure(e) }
        val theirs = answer.getOrNull(); val mine = mine()
        if (mine != null && mine.sent && theirs == null && answer.isSuccess && !Api.offline.value && Outbox.unsent("progress:$file") == null) { forget(listOf(file)); return null to null }
        return mine to theirs
    }

    companion object { suspend fun forget(files: Collection<Int>) = withContext(Dispatchers.IO) { if (files.isNotEmpty()) Db.it.writableDatabase.delete("places", "file IN (${files.joinToString()})", null) } }

    /** On this phone at every turn, on the server when [send] is set. */
    suspend fun save(p: Place, send: Boolean) {
        // Opening a book is not reading it: the same place keeps its time, and whether the server has it.
        val was = mine()?.takeIf { it.cfi == p.cfi && it.page == p.page && kotlin.math.abs(it.percent - p.percent) < .01 && it.at != null }
        if (was != null && was.sent) return
        val at = (was?.at ?: Instant.now()).toString()
        withContext(Dispatchers.IO) { Db.it.writableDatabase.insertWithOnConflict("places", null, values("file" to file, "body" to joSet("percent" to p.percent, "cfi" to p.cfi, "page" to p.page, "at" to at, "sent" to send).toString(), "at" to System.currentTimeMillis()), android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE) }
        if (send) Downloads.reached(book, p.percent)
        if (send) Outbox.add("progress", "PUT", "/reading-progress", jo("writes" to listOf(joSet("fileId" to file, "percentage" to p.percent.coerceIn(0.0, 100.0), "editedAt" to at, "text" to if (p.cfi != null || p.page != null) joSet("cfi" to p.cfi?.take(2000), "page" to p.page) else null))), dedupe = "progress:$file", then = Event.Progress(book))
    }
}

/** Counts reading time while a book is open. It stops when nobody touches the screen for a while. */
class Sitting(private val book: Int, private val file: Int) {
    private val id = UUID.randomUUID().toString()
    val startedAt = System.currentTimeMillis()
    private var touched = startedAt
    private var counted = startedAt
    var seconds = 0L; private set
    var from = -1.0; private set
    var to = 0.0; private set
    private var paused = false

    private fun count() { val now = System.currentTimeMillis(); if (!paused) seconds += ((minOf(now, touched + IDLE) - counted) / 1000).coerceAtLeast(0); counted = now }
    fun touch(percent: Double? = null) { count(); touched = System.currentTimeMillis(); if (percent != null) { if (from < 0) from = percent; to = percent } }
    fun pause() { count(); paused = true; send() }
    fun resume() { counted = System.currentTimeMillis(); touched = counted; paused = false }
    fun send() {
        count()
        if (seconds < 10 || file <= 0) return
        Outbox.add("session", "POST", "/books/files/$file/sessions", joSet("sessionId" to id, "startedAt" to Instant.ofEpochMilli(startedAt).toString(), "endedAt" to Instant.now().toString(), "durationSeconds" to seconds, "progressDelta" to if (from >= 0) to - from else null, "endProgress" to to.coerceIn(0.0, 100.0), "sessionType" to "read", "source" to "android"), dedupe = "session:$id", then = Event.Progress(book))
    }
    private companion object { const val IDLE = 3 * 60_000L }
}
