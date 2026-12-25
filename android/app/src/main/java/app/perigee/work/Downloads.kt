package app.perigee.work

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.content.Context
import android.os.StatFs
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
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

    /** The stored parts in order: one for a normal file, one per page for a comic the server takes apart. */
    fun parts(book: Int, file: Int): List<File>? {
        val rows = Db.it.readableDatabase.rows("SELECT path, done FROM download_files WHERE book = $book AND file = $file ORDER BY part") { File(str("path")!!) to (num("done") == 1) }
        return if (rows.isEmpty() || rows.any { !it.second || !it.first.exists() }) null else rows.map { it.first }
    }

    /** A stored file turned out damaged, or was removed behind the app's back. It is fetched once more. */
    suspend fun spoiled(book: Int, file: Int) = withContext(Dispatchers.IO) {
        val rows = Db.it.readableDatabase.rows("SELECT path, done FROM download_files WHERE book = $book AND file = $file") { File(str("path")!!) to (num("done") == 1) }
        if (rows.isEmpty() || rows.any { !it.second }) return@withContext
        rows.forEach { it.first.delete() }
        Db.it.writableDatabase.update("download_files", values("have" to 0, "done" to 0, "etag" to null), "book = $book AND file = $file", null)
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
                    Db.it.writableDatabase.insertWithOnConflict(
                        "downloads", null,
                        values("book" to b.id, "title" to b.title, "author" to b.author, "kind" to b.primary?.kind?.name, "format" to b.format, "size" to b.size, "state" to "queued", "auto" to (auto && old?.auto != false), "card" to b.raw.toString(), "detail" to only?.joinToString(","), "added" to System.currentTimeMillis()),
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

    fun remove(books: Collection<Int>) {
        AppScope.launch {
            withContext(Dispatchers.IO) {
                for (b in books) {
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

    /** Called when a book opens. Stores it by itself when the user asked for that. */
    fun opened(book: Book) {
        AppScope.launch {
            if (of(book.id) != null) { withContext(Dispatchers.IO) { Db.it.writableDatabase.update("downloads", values("opened" to System.currentTimeMillis()), "book = ${book.id}", null) }; reload() }
            else if (Prefs.autoDownload.value && Session.can("library_download") && book.id > 0) {
                val audio = book.primary?.kind == Kind.Audio
                if (!audio || Prefs.autoAudio.value) add(listOf(book), setOfNotNull(if (audio) null else book.readable?.id).ifEmpty { null }, auto = true, quiet = true)
            }
        }
    }

    /** Only books that were stored by themselves are removed when finished, never ones the user chose. */
    fun finished(book: Int) { if (Prefs.autoRemove.value && of(book)?.auto == true) remove(listOf(book)) }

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
            if (need + 50_000_000 > freeSpace().first) throw IOException("Not enough free space: ${bytes(need)} needed, ${bytes(freeSpace().first)} free")
            val rows = withContext(Dispatchers.IO) { Db.it.readableDatabase.rows("SELECT rowid r, * FROM download_files WHERE book = ${dl.id} AND done = 0 ORDER BY file, part") { arrayOf<Any?>(lng("r"), str("url"), str("path"), lng("have"), str("etag"), lng("size")) } }
            for (r in rows) fetch(dl, r[0] as Long, r[1] as String, File(r[2] as String), r[3] as Long, r[4] as String?, worker)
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

    private suspend fun fetch(dl: Dl, row: Long, url: String, to: File, saved: Long, etag: String?, worker: DownloadWorker) = withContext(Dispatchers.IO) {
        var have = if (to.exists() && saved > 0) to.length() else 0L
        val request = Api.request("GET", url).apply { if (have > 0 && etag != null) { header("Range", "bytes=$have-"); header("If-Range", etag) } else have = 0 }.build()
        Api.send(request).use { r ->
            if (r.code == 416) { to.delete(); throw IOException("The file changed on the server. Try again.") }
            if (!r.isSuccessful) throw errorOf(r.code, r.body.string())
            // 200 instead of 206 means the server's copy changed, so start again.
            if (r.code != 206) have = 0
            val total = have + r.body.contentLength().coerceAtLeast(0)
            val tag = r.header("ETag")
            Db.it.writableDatabase.update("download_files", values("etag" to tag, "have" to have, *(if (total > have) arrayOf("size" to total) else emptyArray())), "rowid = $row", null)
            var written = 0L
            try {
                FileOutputStream(to, have > 0).use { out ->
                    val source = r.body.byteStream()
                    val buffer = ByteArray(1 shl 17)
                    var tick = 0L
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
                }
            } finally {
                Db.it.writableDatabase.update("download_files", values("have" to to.length()), "rowid = $row", null)
            }
            if (of(dl.id) == null) { to.delete(); throw CancellationException("removed") }
            Db.it.writableDatabase.update("download_files", values("have" to to.length(), "size" to to.length(), "done" to 1), "rowid = $row", null)
            live.remove(dl.id)
        }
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
