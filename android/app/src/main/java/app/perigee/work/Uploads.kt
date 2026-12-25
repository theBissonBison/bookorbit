package app.perigee.work

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.content.Context
import android.net.Uri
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
import app.perigee.core.bytes
import app.perigee.core.i
import app.perigee.core.jo
import app.perigee.core.l
import app.perigee.core.lng
import app.perigee.core.long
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID

data class Up(
    val id: Long, val name: String, val title: String?, val author: String?, val cover: String?, val format: String?, val size: Long, val sent: Long,
    val state: String, val error: String?, val target: J, val targetName: String?, val session: String?, val uri: String, val idem: String, val book: Int?,
) {
    val fraction: Float get() = if (size > 0) (sent.toFloat() / size).coerceIn(0f, 1f) else 0f
    val open: Boolean get() = state in setOf("queued", "sending", "processing", "paused")
}

/** Books on their way to the server, sent in pieces. After a break the server says how much it has, and sending goes on from there. */
object Uploads {
    val all = MutableStateFlow<List<Up>>(emptyList())
    private lateinit var context: Context

    fun init(c: Context) {
        context = c.applicationContext
        AppScope.launch { reload(); if (all.value.any { it.state in ACTIVE }) schedule(false) }
    }

    private val ACTIVE = setOf("queued", "sending", "processing")
    /** Set when the user says to send over mobile data this once. */
    var anyNetwork by androidx.compose.runtime.mutableStateOf(false)
    val waitingForWifi: Boolean get() = Net.metered.value && !Prefs.uploadMobile.value && !anyNetwork
    fun sendNow() { anyNetwork = true; schedule(true) }

    internal suspend fun reload() = withContext(Dispatchers.IO) {
        all.value = Db.it.readableDatabase.rows("SELECT * FROM uploads ORDER BY id") {
            Up(lng("id"), str("name")!!, str("title"), str("author"), str("cover"), str("format"), lng("size"), lng("sent"), str("state")!!, str("error"), parseObj(str("target")), str("targetName"), str("session"), str("uri")!!, str("idem")!!, num("book").takeIf { it > 0 })
        }
    }

    fun add(files: List<Triple<FileInfo, J, String>>) {
        AppScope.launch {
            withContext(Dispatchers.IO) {
                for ((f, target, targetName) in files) {
                    // A file shared from another app can only be read now, so keep a copy until it is sent.
                    val keep = runCatching { context.contentResolver.takePersistableUriPermission(f.uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION); true }.getOrDefault(f.uri.scheme == "file")
                    val uri = if (keep) f.uri else {
                        val copy = File(File(context.filesDir, "outgoing").apply { mkdirs() }, "${UUID.randomUUID()}")
                        context.contentResolver.openInputStream(f.uri)?.use { i -> copy.outputStream().use { i.copyTo(it) } }
                        Uri.fromFile(copy)
                    }
                    val size = if (f.size > 0) f.size else context.contentResolver.openInputStream(uri)?.use { s -> var n = 0L; val b = ByteArray(65536); while (true) { val r = s.read(b); if (r < 0) break; n += r }; n } ?: 0
                    Db.it.writableDatabase.insert("uploads", null, values("name" to f.name, "title" to f.title, "author" to f.author, "cover" to f.cover?.path, "format" to f.format, "size" to size, "uri" to uri.toString(), "target" to target.toString(), "targetName" to targetName, "idem" to UUID.randomUUID().toString(), "state" to "queued", "at" to System.currentTimeMillis()))
                }
            }
            reload()
            schedule(true)
        }
    }

    fun schedule(replace: Boolean) {
        val network = if (Prefs.uploadMobile.value || anyNetwork) NetworkType.CONNECTED else NetworkType.UNMETERED
        val request = OneTimeWorkRequestBuilder<UploadWorker>().setConstraints(Constraints.Builder().setRequiredNetworkType(network).build()).build()
        val policy = if (replace && all.value.none { it.state == "sending" }) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
        WorkManager.getInstance(context).enqueueUniqueWork("uploads", policy, request)
    }

    internal suspend fun set(id: Long, vararg v: Pair<String, Any?>) { withContext(Dispatchers.IO) { Db.it.writableDatabase.update("uploads", values(*v), "id = $id", null) }; reload() }

    fun pause(id: Long) = AppScope.launch { set(id, "state" to "paused") }
    fun resume(id: Long) = AppScope.launch { set(id, "state" to "queued", "error" to null); schedule(true) }
    fun retry(id: Long) = AppScope.launch { set(id, "state" to "queued", "error" to null, "session" to null, "sent" to 0, "idem" to UUID.randomUUID().toString()); schedule(true) }

    fun cancel(ids: Collection<Long>) = AppScope.launch {
        val gone = all.value.filter { it.id in ids }
        withContext(Dispatchers.IO) {
            for (u in gone) {
                Db.it.writableDatabase.delete("uploads", "id = ${u.id}", null)
                Uri.parse(u.uri).takeIf { it.scheme == "file" }?.path?.let { File(it).delete() } ?: runCatching { context.contentResolver.releasePersistableUriPermission(Uri.parse(u.uri), android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            }
        }
        reload()
        for (u in gone) if (u.open && u.session != null) runCatching { Api.delete("/uploads/${u.session}") }
    }
    fun cancelAll() { cancel(all.value.filter { it.open }.map { it.id }) }
    fun clear() { WorkManager.getInstance(context).cancelUniqueWork("uploads"); File(context.filesDir, "outgoing").deleteRecursively(); all.value = emptyList() }

    internal suspend fun work(worker: UploadWorker) {
        while (true) {
            reload()
            val u = all.value.firstOrNull { it.state in ACTIVE } ?: break
            try {
                send(u, worker)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Offline) {
                set(u.id, "state" to "queued")
                throw e
            } catch (e: Exception) {
                set(u.id, "state" to "failed", "error" to e.say())
            }
        }
        anyNetwork = false
    }

    private suspend fun gone(id: Long): Boolean = all.value.firstOrNull { it.id == id }.let { it == null || it.state == "paused" }

    private suspend fun send(u: Up, worker: UploadWorker) {
        set(u.id, "state" to "sending")
        val session = u.session?.let { s -> try { Api.live("/uploads/$s").objOrEmpty() } catch (e: ApiError) { null } }
            ?: Api.post("/uploads", jo("filename" to u.name, "sizeBytes" to u.size, "idempotencyKey" to u.idem, "target" to u.target)).objOrEmpty().also { set(u.id, "session" to it.str("id")) }
        val id = session.str("id")
        var status = session
        if (session.str("status") == "receiving") {
            val chunk = (session.l("chunkSizeBytes") ?: (16L shl 20)).toInt()
            var at = session.long("receivedBytes")
            set(u.id, "sent" to at)
            withContext(Dispatchers.IO) {
                val input = context.contentResolver.openInputStream(Uri.parse(u.uri)) ?: throw IOException("The file is no longer on this phone")
                input.use {
                    var skipped = 0L
                    while (skipped < at) { val n = it.skip(at - skipped); if (n <= 0) { if (it.read() < 0) break; skipped++ } else skipped += n }
                    val buffer = ByteArray(chunk)
                    while (at < u.size) {
                        if (gone(u.id)) return@withContext
                        var n = 0
                        while (n < chunk) { val r = it.read(buffer, n, chunk - n); if (r < 0) break; n += r }
                        if (n == 0) throw IOException("The file ended sooner than expected")
                        val sum = MessageDigest.getInstance("SHA-256").apply { update(buffer, 0, n) }.digest().joinToString("") { b -> "%02x".format(b) }
                        val answer = Api.multipart("POST", "/uploads/$id/chunks", u.name, "file", buffer.toRequestBody("application/octet-stream".toMediaType(), 0, n), headers = mapOf("Upload-Offset" to "$at", "Upload-Checksum" to sum), field = "chunk").objOrEmpty()
                        at = answer.l("receivedBytes") ?: (at + n)
                        set(u.id, "sent" to at)
                        worker.note(all.value.filter { x -> x.open })
                    }
                }
            }
            if (gone(u.id)) return
            status = Api.post("/uploads/$id/complete").objOrEmpty()
        }
        set(u.id, "state" to "processing", "sent" to u.size)
        var tries = 0
        while (status.str("status") in setOf("processing", "receiving") && tries++ < 600) { delay(if (tries < 10) 700 else 2500); if (gone(u.id)) return; status = Api.live("/uploads/$id").objOrEmpty() }
        if (status.str("status") != "completed") throw IOException(status.s("errorMessage") ?: "The server could not add this file")
        set(u.id, "state" to "done", "book" to status.i("bookId"))
        Uri.parse(u.uri).takeIf { it.scheme == "file" }?.path?.let { File(it).delete() }
        Bus.send(Event.Books(null))
        Bus.send(Event.Transfers)
        Notes.show(context, 4200 + u.id.toInt(), Notes.DONE, u.title ?: u.name, "Added to ${u.targetName ?: "your library"}", status.i("bookId")?.let { "book:$it" } ?: "uploads")
    }
}

class UploadWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        note(Uploads.all.value.filter { it.open })
        return try { Uploads.work(this); Result.success() } catch (e: CancellationException) { throw e } catch (e: Exception) { if (runAttemptCount < 12) Result.retry() else Result.failure() }
    }
    suspend fun note(open: List<Up>) {
        val size = open.sumOf { it.size }; val sent = open.sumOf { it.sent }
        tryForeground(42, Notes.progress(applicationContext, if (open.size == 1) "Sending ${open[0].title ?: open[0].name}" else "Sending ${open.size} books", "${bytes(sent)} of ${bytes(size)}", if (size > 0) (sent * 100 / size).toInt() else -1, "uploads", "uploads"))
    }
}
