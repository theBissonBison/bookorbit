package app.perigee.work

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.content.Context
import android.os.StatFs
import android.os.SystemClock
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.perigee.audio.Player
import app.perigee.core.AppScope
import app.perigee.core.Bus
import app.perigee.core.Db
import app.perigee.core.Event
import app.perigee.core.J
import app.perigee.core.Prefs
import app.perigee.core.Toasts
import app.perigee.core.a
import app.perigee.core.bytes
import app.perigee.core.dblOrNull
import app.perigee.core.i
import app.perigee.core.int
import app.perigee.core.l
import app.perigee.core.lng
import app.perigee.core.lngOrNull
import app.perigee.core.num
import app.perigee.core.o
import app.perigee.core.objects
import app.perigee.core.parseObj
import app.perigee.core.rows
import app.perigee.core.with
import app.perigee.core.s
import app.perigee.core.say
import app.perigee.core.str
import app.perigee.core.values
import app.perigee.data.Book
import app.perigee.data.BookFile
import app.perigee.data.Books
import app.perigee.data.Kind
import app.perigee.data.Status
import app.perigee.net.Api
import app.perigee.net.ApiError
import app.perigee.net.Offline
import app.perigee.net.Session
import app.perigee.net.errorOf
import app.perigee.reader.BookFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** One stored or arriving book. */
data class Dl(
    val id: Int, val book: Book, val state: String, val auto: Boolean, val error: String?, val size: Long, val have: Long,
    val added: Long, val opened: Long?, val done: Long?, val files: Set<Int>, val formats: List<String>,
) {
    val stored: Boolean get() = state == "done"
    val fraction: Float get() = if (size > 0) (have.toFloat() / size).coerceIn(0f, 1f) else 0f
    val audio: Boolean get() = formats.any { it in app.perigee.data.AUDIO }
}

/**
 * Books stored on this phone. Files live in the app's private storage. An interrupted file continues where it stopped,
 * unless the server's copy changed. Removing a book here never touches progress, notes or bookmarks.
 */
object Downloads {
    val all = MutableStateFlow<Map<Int, Dl>>(emptyMap())
    private val live = ConcurrentHashMap<Int, Long>()
    private lateinit var context: Context
    private val root: File get() = File(context.filesDir, "books")
    /** The user tapped "Download now" while waiting for Wi-Fi. Counts until the queue is empty. */
    var anyNetwork by androidx.compose.runtime.mutableStateOf(false)

    fun init(c: Context) {
        context = c.applicationContext
        AppScope.launch { reload(); if (all.value.values.any { it.state in ACTIVE }) schedule(false) }
    }

    private val ACTIVE = setOf("queued", "running")

    private suspend fun reload() = withContext(Dispatchers.IO) {
        val files = Db.it.readableDatabase.rows("SELECT book, file, format, sum(size) s, sum(have) h FROM download_files GROUP BY book, file") { Triple(num("book"), num("file") to str("format"), lng("s") to lng("h")) }.groupBy { it.first }
        all.value = Db.it.readableDatabase.rows("SELECT * FROM downloads ORDER BY added") {
            val id = num("book")
            val mine = files[id].orEmpty()
            Dl(id, Book.of(parseObj(str("card"))), str("state")!!, num("auto") == 1, str("error"), mine.sumOf { it.third.first }.takeIf { it > 0 } ?: lng("size"), live[id] ?: mine.sumOf { it.third.second }, lng("added"), lngOrNull("opened"), lngOrNull("done"), mine.map { it.second.first }.toSet(), mine.mapNotNull { it.second.second }.distinct())
        }.associateBy { it.id }
    }

    fun of(book: Int): Dl? = all.value[book]
    val waitingForWifi: Boolean get() = Net.metered.value && !Prefs.downloadMobile.value && !anyNetwork

    fun folder(book: Int) = File(root, book.toString())

    /** The stored copy of a file, or null when it is not complete on this phone. */
    fun file(book: Int, file: Int): File? = parts(book, file)?.singleOrNull()

    private class Part(val file: File, val done: Boolean, val length: Long) { val whole: Boolean get() = done && file.length() == length && length > 0 }
    private fun noted(book: Int, file: Int) = Db.it.readableDatabase.rows("SELECT path, done, have FROM download_files WHERE book = $book AND file = $file ORDER BY part") { Part(File(str("path")!!), num("done") == 1, lng("have")) }

    /** The stored parts in order: one for a normal file, one per page for a comic the server takes apart. Null when one is not as long as it was. */
    fun parts(book: Int, file: Int): List<File>? = noted(book, file).takeIf { l -> l.isNotEmpty() && l.all { it.whole } }?.map { it.file }

    /** A stored file turned out damaged, or was removed behind the app's back. It is fetched once more. */
    suspend fun spoiled(book: Int, file: Int) = withContext(Dispatchers.IO) {
        val parts = noted(book, file)
        if (parts.isEmpty() || parts.any { !it.done }) return@withContext
        // Of a comic in many parts, only those that are wrong.
        for (p in parts.filter { !it.whole }.ifEmpty { parts }) { p.file.delete(); Db.it.writableDatabase.update("download_files", values("have" to 0, "done" to 0, "etag" to null), "path = ?", arrayOf(p.file.path)) }
        set(book, "queued"); reload(); schedule(true)
    }

    /** @param only the files to store; without it everything that can be read or heard */
    fun add(books: Collection<Book>, only: Set<Int>? = null, auto: Boolean = false, quiet: Boolean = false) {
        if (!Session.can("library_download")) return Toasts.show("Your account may not download books")
        AppScope.launch {
            val fresh = books.filter { b -> of(b.id).let { it == null || it.state == "failed" || only != null && !it.files.containsAll(only) } }
            if (fresh.isEmpty()) return@launch
            withContext(Dispatchers.IO) {
                for (b in fresh) {
                    val old = of(b.id)
                    if (!auto) Db.put("streamed:${b.id}", null)
                    Db.it.writableDatabase.insertWithOnConflict(
                        "downloads", null,
                        values("book" to b.id, "title" to b.title, "author" to b.author, "kind" to b.primary?.kind?.name, "format" to b.format, "size" to b.size, "state" to "queued", "auto" to (auto && old?.auto != false), "card" to b.raw.toString(), "detail" to only?.joinToString(","), "added" to System.currentTimeMillis(), "opened" to if (quiet) System.currentTimeMillis() else old?.opened),
                        android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE,
                    )
                }
            }
            reload()
            schedule(true)
            if (quiet) return@launch
            if (waitingForWifi) Toasts.show("Waiting for Wi-Fi", "Download now") { anyNetwork = true; schedule(true) }
            else Toasts.show(if (fresh.size == 1) "Download started" else "${fresh.size} downloads started")
        }
    }

    fun retry(book: Int) { AppScope.launch { set(book, "queued"); reload(); schedule(true) } }

    /** @param byHand somebody does not want this book on the phone, so it does not come back by itself */
    fun remove(books: Collection<Int>, byHand: Boolean = true) {
        AppScope.launch {
            withContext(Dispatchers.IO) {
                for (b in books) {
                    if (byHand) Db.put("streamed:$b", "1")
                    Db.it.writableDatabase.delete("downloads", "book = $b", null)
                    Db.it.writableDatabase.delete("download_files", "book = $b", null)
                    live.remove(b)
                    folder(b).deleteRecursively()
                }
            }
            reload()
            Bus.send(Event.Transfers)
        }
    }

    fun cancelAll() = remove(all.value.values.filter { it.state in ACTIVE }.map { it.id })
    fun clear() { WorkManager.getInstance(context).cancelUniqueWork("downloads"); root.deleteRecursively(); live.clear(); all.value = emptyMap() }

    fun schedule(replace: Boolean) {
        val network = if (Prefs.downloadMobile.value || anyNetwork) NetworkType.CONNECTED else NetworkType.UNMETERED
        val request = OneTimeWorkRequestBuilder<DownloadWorker>().setConstraints(Constraints.Builder().setRequiredNetworkType(network).build()).build()
        // A running worker picks up new books by itself; one that waits must learn about the new network rule.
        val policy = if (replace && all.value.values.none { it.state == "running" }) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
        WorkManager.getInstance(context).enqueueUniqueWork("downloads", policy, request)
    }

    private suspend fun set(book: Int, state: String, error: String? = null) = withContext(Dispatchers.IO) {
        Db.it.writableDatabase.update("downloads", values("state" to state, "error" to error, *(if (state == "done") arrayOf("done" to System.currentTimeMillis()) else emptyArray())), "book = $book", null)
    }

    fun freeSpace(): Pair<Long, Long> = StatFs(context.filesDir.path).let { it.availableBytes to it.totalBytes }

    /**
     * Called when a book opens. It is read or heard from the server at once, and comes to the phone behind that, unless its download was
     * removed by hand.
     *
     * @param file what is read, or null when the book is heard
     */
    fun opened(book: Book, file: BookFile? = null) {
        AppScope.launch {
            // The reader goes first. What it fetches is what the download needs.
            if (file != null) delay(1500)
            val wanted = file?.let { setOf(it.id) } ?: book.files.filter { it.kind == Kind.Audio && it.content }.map { it.id }.toSet()
            val old = of(book.id); val have = old?.files.orEmpty()
            val wish = (if (file == null) Prefs.keepHeard else Prefs.autoDownload).value && book.id > 0 && wanted.isNotEmpty() && Session.can("library_download")
            if (wish && (!have.containsAll(wanted) || old?.state == "failed") && old?.state !in ACTIVE && withContext(Dispatchers.IO) { Db.get("streamed:${book.id}") } == null) return@launch add(listOf(book), have + wanted, auto = true, quiet = true)
            if (old != null) { withContext(Dispatchers.IO) { Db.it.writableDatabase.update("downloads", values("opened" to System.currentTimeMillis()), "book = ${book.id}", null) }; reload() }
        }
    }

    /** Only books that were stored by themselves are removed when finished, never ones the user chose. */
    fun finished(book: Int) { if (Prefs.autoRemove.value && of(book)?.auto == true) remove(listOf(book), byHand = false) }

    /** Keeps the stored card's progress and status current, so Downloads can sort by them without a connection. */
    fun note(book: Book) {
        if (of(book.id) == null || book.raw.isEmpty()) return
        AppScope.launch { withContext(Dispatchers.IO) { Db.it.writableDatabase.update("downloads", values("card" to book.raw.toString()), "book = ${book.id}", null) }; reload() }
    }

    suspend fun refreshCards() {
        val ids = all.value.keys.toList().ifEmpty { return }
        // Asked one by one, because the server has no filter for a list of ids.
        for (id in ids.take(40)) runCatching { note(Book.of(Books.detail(id))) }
    }

    /** Reading on this phone moves the stored card along too, also without a connection. */
    fun reached(book: Int, percent: Double) { of(book)?.let { if (it.book.raw.isNotEmpty()) note(Book.of(it.book.raw.with("readingProgress" to percent))) } }

    // The work itself

    internal suspend fun work(worker: DownloadWorker) = coroutineScope {
        while (true) {
            reload()
            val next = all.value.values.filter { it.state in ACTIVE }.take(2)
            if (next.isEmpty()) break
            next.map { dl -> async { one(dl, worker) } }.awaitAll()
        }
        anyNetwork = false
    }

    private suspend fun one(dl: Dl, worker: DownloadWorker) {
        try {
            set(dl.id, "running")
            plan(dl)
            reload()
            val need = all.value[dl.id]?.let { it.size - it.have } ?: 0
            // What nobody asked for must not fill the phone.
            if (dl.auto && need + 2_000_000_000 > freeSpace().first) return remove(listOf(dl.id), byHand = false)
            if (need + 50_000_000 > freeSpace().first) throw IOException("Not enough free space: ${bytes(need)} needed, ${bytes(freeSpace().first)} free")
            val rows = withContext(Dispatchers.IO) { Db.it.readableDatabase.rows("SELECT rowid r, * FROM download_files WHERE book = ${dl.id} AND done = 0 ORDER BY file, part") { arrayOf<Any?>(lng("r"), str("url"), str("path"), lng("have"), str("etag"), lng("size"), num("file")) } }
            for (r in rows) fetch(dl, r[0] as Long, r[1] as String, File(r[2] as String), r[3] as Long, r[4] as String?, worker, (r[5] as? Long) ?: 0, r[6] as Int)
            extras(dl.id)
            set(dl.id, "done")
            live.remove(dl.id)
            reload()
            Bus.send(Event.Transfers)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (of(dl.id) == null) return
            // Without a connection the work waits and starts again by itself.
            if (e is Offline) { set(dl.id, "queued"); throw e }
            set(dl.id, "failed", e.say())
            reload()
        }
    }

    /** Decides which files to fetch. Comics in formats the phone cannot open are stored page by page. */
    private suspend fun plan(dl: Dl) = withContext(Dispatchers.IO) {
        val only = Db.it.readableDatabase.rows("SELECT detail FROM downloads WHERE book = ${dl.id}") { str("detail") }.firstOrNull()?.split(',')?.mapNotNull { it.toIntOrNull() }?.toSet()
        val detail = Books.detail(dl.id)
        val files = detail.a("files").map(BookFile::of).filter { it.content && it.kind != Kind.None }
        val chosen = files.filter { only == null || it.id in only || it.kind == Kind.Audio && files.any { f -> f.id in only && f.kind == Kind.Audio } }
        if (chosen.isEmpty()) throw IOException("This book has no files")
        val dir = folder(dl.id).apply { mkdirs() }
        for (f in chosen) {
            if (Db.it.readableDatabase.rows("SELECT 1 FROM download_files WHERE book = ${dl.id} AND file = ${f.id}") { 1 }.isNotEmpty()) continue
            if (f.format in setOf("cbr", "cb7", "cbx", "djvu")) {
                val base = if (f.format == "djvu") "/djvu/files/${f.id}/pages" else "/cbz/files/${f.id}/pages"
                val pages = Api.obj(base).let { it.i("pageCount") ?: it.i("count") ?: it.i("total") ?: 0 }
                val each = (f.size / pages.coerceAtLeast(1)).coerceAtLeast(1)
                for (p in 0 until pages) row(dl.id, f, p, "$base/$p" + if (f.format == "djvu") "?size=1920" else "", File(dir, "${f.id}-%04d".format(p)), each)
            } else row(dl.id, f, 0, "/books/files/${f.id}/download", File(dir, "${f.id}.${f.format}"), f.size)
        }
        Db.it.writableDatabase.update("downloads", values("card" to detail.toString()), "book = ${dl.id}", null)
    }

    private fun row(book: Int, f: BookFile, part: Int, url: String, path: File, size: Long) {
        Db.it.writableDatabase.insertWithOnConflict("download_files", null, values("book" to book, "file" to f.id, "part" to part, "name" to (f.name ?: "${f.id}.${f.format}"), "format" to f.format, "url" to url, "path" to path.path, "size" to size), android.database.sqlite.SQLiteDatabase.CONFLICT_IGNORE)
    }

    private suspend fun fetch(dl: Dl, row: Long, url: String, to: File, saved: Long, etag: String?, worker: DownloadWorker, size: Long, file: Int) {
        // Everything had arrived when the app was stopped, and only the note of it is missing.
        if (saved > 0 && etag != null && size > 0 && withContext(Dispatchers.IO) { to.length() } == size) return withContext(Dispatchers.IO) { Db.it.writableDatabase.update("download_files", values("have" to size, "done" to 1), "rowid = $row", null) }
        // What was fetched for reading is the same file, so it does not come twice.
        if (saved == 0L) of(dl.id)?.book?.let { b -> b.files.find { it.id == file }?.let { BookFiles.kept(b, it, dl.auto) } }?.let { kept ->
            val n = withContext(Dispatchers.IO) { FileOutputStream(to).use { out -> kept.inputStream().use { it.copyTo(out, 1 shl 17) }; out.fd.sync() }; to.length() }
            if (n == kept.length()) return withContext(Dispatchers.IO) { Db.it.writableDatabase.update("download_files", values("have" to n, "size" to n, "done" to 1), "rowid = $row", null) }
        }
        // The server has another file now than the one that was begun.
        if (!receive(dl, row, url, to, saved, etag, worker)) { withContext(Dispatchers.IO) { to.delete() }; if (!receive(dl, row, url, to, 0, null, worker)) throw IOException("The file changed on the server. Try again.") }
    }

    /**
     * In pieces, so that the line is free again soon when something more urgent comes up. A piece is as large as a few seconds allow.
     *
     * @return false when the server can't go on from where the file was left
     */
    private suspend fun receive(dl: Dl, row: Long, url: String, to: File, saved: Long, etag: String?, worker: DownloadWorker): Boolean = withContext(Dispatchers.IO) {
        var have = if (to.exists() && saved > 0 && etag != null) to.length() else 0L
        var tag = if (have > 0) etag else null; var piece = 512L shl 10; var whole = false; var tick = 0L
        while (true) {
            // The book that plays comes first. What nobody asked for also waits for every page and picture, though not for ever.
            var stood = 0
            while (Player.hungry || dl.auto && stood < 150 && (Api.busy || BookFiles.wanted)) { currentCoroutineContext().ensureActive(); delay(200); stood++ }
            val begun = SystemClock.elapsedRealtime()
            val request = Api.request("GET", url).apply { if (!whole) header("Range", "bytes=$have-${have + piece - 1}") }.build()
            val done = Api.send(request, if (dl.auto) Api.quiet else null).use { r ->
                // An empty file has no first piece.
                if (r.code == 416) { if (have > 0) return@withContext false; whole = true; return@use false }
                if (!r.isSuccessful) throw errorOf(r.code, r.body.string())
                val part = r.code == 206; val now = r.header("ETag")
                if (part && have > 0 && now != tag) return@withContext false
                if (!part) have = 0
                tag = now
                val total = if (part) r.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull() ?: 0 else r.body.contentLength().coerceAtLeast(0)
                Db.it.writableDatabase.update("download_files", values("etag" to tag, "have" to have, *(if (total > have) arrayOf("size" to total) else emptyArray())), "rowid = $row", null)
                var written = 0L
                try {
                    FileOutputStream(to, have > 0).use { out ->
                        val source = r.body.byteStream()
                        val buffer = ByteArray(1 shl 17)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = try { source.read(buffer) } catch (e: IOException) { throw Offline(e) }
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            written += n
                            live.merge(dl.id, n.toLong(), Long::plus) ?: Unit
                            if (System.currentTimeMillis() - tick > 400) {
                                tick = System.currentTimeMillis()
                                if (of(dl.id) == null) throw CancellationException("removed")
                                live[dl.id] = Db.it.readableDatabase.rows("SELECT sum(have) FROM download_files WHERE book = ${dl.id}") { getLong(0) }.first() + written
                                show(worker)
                            }
                        }
                        // What is noted as here must be here, also when the battery dies in the next second.
                        out.fd.sync()
                    }
                } finally {
                    have = to.length(); Db.it.writableDatabase.update("download_files", values("have" to have), "rowid = $row", null)
                }
                if (part && total <= 0) throw IOException("The server does not say how long the file is")
                !part || have >= total || written == 0L && throw Offline(IOException("An empty piece"))
            }
            if (of(dl.id) == null) { to.delete(); throw CancellationException("removed") }
            if (done) break
            val took = SystemClock.elapsedRealtime() - begun; val long = if (dl.auto) 700 else 1500; piece = (if (took < long) piece * 2 else if (took > long * 3) piece / 2 else piece).coerceIn(128L shl 10, 8L shl 20)
        }
        Db.it.writableDatabase.update("download_files", values("have" to to.length(), "size" to to.length(), "done" to 1), "rowid = $row", null)
        live.remove(dl.id)
        true
    }

    private suspend fun show(worker: DownloadWorker) {
        all.value = all.value.mapValues { (id, d) -> live[id]?.let { d.copy(have = it) } ?: d }
        val active = all.value.values.filter { it.state in ACTIVE }
        val size = active.sumOf { it.size }; val have = active.sumOf { it.have }
        worker.note(if (active.size == 1) active[0].book.title else "${active.size} books", "${bytes(have)} of ${bytes(size)}", if (size > 0) (have * 100 / size).toInt() else -1)
    }

    /** What the reader and the player need besides the files, saved so the book opens with no connection. */
    private suspend fun extras(book: Int) {
        val detail = Api.obj("/books/$book")
        val quiet: suspend (suspend () -> Unit) -> Unit = { try { it() } catch (e: CancellationException) { throw e } catch (e: Offline) { throw e } catch (_: Exception) { } }
        val files = detail.a("files").map(BookFile::of)
        if (files.any { it.kind == Kind.Audio }) { quiet { Api.obj("/audiobooks/$book/manifest") }; quiet { Api.obj("/audiobooks/$book/playback-state") }; quiet { Api.get("/audiobooks/$book/bookmarks") } }
        quiet { app.perigee.data.Marks.highlights(book) }
        quiet { Api.get("/books/$book/bookmarks") }
        quiet { Api.get("/reading-progress", "bookId" to book) }
        quiet { Api.get("/reader/defaults") }
        for (f in files.filter { it.kind != Kind.Audio && it.content }) quiet { Api.get("/reader/preferences/${f.id}") }
        if (files.any { it.overlay }) quiet { Api.obj("/epub/$book/media-overlay") }
        // Covers are in the picture cache, which may be emptied, so one is kept with the book.
        quiet { File(folder(book), "cover").let { if (!it.exists()) Api.file("/books/$book/cover", it) } }
    }

    fun cover(book: Int): File? = File(folder(book), "cover").takeIf { it.exists() && it.length() > 0 }
}

class DownloadWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    private var last = 0L
    override suspend fun doWork(): Result {
        note("Downloads", "Starting", -1)
        return try {
            Downloads.work(this)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (runAttemptCount < 8) Result.retry() else Result.failure()
        }
    }
    suspend fun note(title: String, text: String, percent: Int) {
        if (System.currentTimeMillis() - last < 700) return
        last = System.currentTimeMillis()
        tryForeground(41, Notes.progress(applicationContext, title, text, percent, "downloads", "downloads"))
    }
}
