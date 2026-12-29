package app.perigee.net

import android.util.LruCache
import app.perigee.BuildConfig
import app.perigee.core.AppScope
import app.perigee.core.Db
import app.perigee.core.EMPTY
import app.perigee.core.J
import app.perigee.core.JSON
import app.perigee.core.a
import app.perigee.core.b
import app.perigee.core.objOrEmpty
import app.perigee.core.parseJson
import app.perigee.core.toJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dispatcher
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Inside this context reads are answered from the last saved copy only, so a screen can draw before the server answers. */
class FromCache : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<FromCache>
}
/** For getting something ready that nobody waits for yet. It has a queue of its own and never holds up a screen. */
class Quietly : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<Quietly>
}
class NotCached : IOException("Nothing saved for this yet")

data class ServerEvent(val name: String, val data: String)

/** All calls to the BookOrbit API. Paths leave out /api/v1. */
object Api {
    val offline = MutableStateFlow(false)
    val JSON_TYPE = "application/json; charset=utf-8".toMediaType()

    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).writeTimeout(120, TimeUnit.SECONDS)
            // Never follow a redirect with credentials attached.
            .followRedirects(false).followSslRedirects(false)
            .addInterceptor { it.proceed(it.request().newBuilder().header("User-Agent", "Perigee/${BuildConfig.VERSION_NAME} (Android)").build()) }
            .addInterceptor(ServerInterceptor(Session))
            .dispatcher(line(10)).build()
    }
    private fun line(atOnce: Int) = Dispatcher().apply { maxRequestsPerHost = atOnce }
    /** Pictures, sound and things to have ready each have a line of their own, over the same connections. Otherwise sixty covers stand before the answer a screen waits for. */
    val pictures: OkHttpClient by lazy { http.newBuilder().dispatcher(line(8)).build() }
    val sound: OkHttpClient by lazy { http.newBuilder().dispatcher(line(4)).build() }
    val quiet: OkHttpClient by lazy { http.newBuilder().dispatcher(line(2)).build() }
    /** Whether somebody is waiting for the server right now. */
    val busy: Boolean get() = http.dispatcher.let { it.runningCallsCount() + it.queuedCallsCount() } + pictures.dispatcher.let { it.runningCallsCount() + it.queuedCallsCount() } > 0

    /** For checking an address before signing in. Never carries credentials. */
    val bare: OkHttpClient by lazy {
        OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false).build()
    }

    fun url(path: String, vararg query: Pair<String, Any?>): String = Server.BASE.toHttpUrl().newBuilder().apply {
        val (p, q) = path.split('?', limit = 2).let { it[0] to it.getOrNull(1) }
        encodedPath("/api/v1$p")
        if (q != null) encodedQuery(q)
        for ((k, v) in query) when (v) {
            null -> Unit
            is Iterable<*> -> v.forEach { addQueryParameter(k, it.toString()) }
            else -> addQueryParameter(k, v.toString())
        }
    }.build().toString()

    fun request(method: String, path: String, body: RequestBody? = null, vararg query: Pair<String, Any?>): Request.Builder =
        Request.Builder().url(url(path, *query)).method(method, body ?: if (method in setOf("POST", "PUT", "PATCH")) ByteArray(0).toRequestBody() else null)

    @Volatile private var network = true
    private val running = java.util.concurrent.ConcurrentHashMap.newKeySet<Call>()
    private val cut = java.util.concurrent.ConcurrentHashMap.newKeySet<Call>()

    /** The phone gained or lost its network. Without one, nothing waits for an answer that can't come. */
    fun networkIs(there: Boolean) {
        network = there
        if (there) return
        offline.value = true
        for (call in running) { cut += call; call.cancel() }
        pictures.dispatcher.cancelAll()
        AppScope.launch(Dispatchers.IO) { http.connectionPool.evictAll() }
    }

    /** From one network to another. Connections over the old one lead nowhere, and an answer over them would only be waited for. */
    suspend fun networkChanged() = withContext(Dispatchers.IO) { http.connectionPool.evictAll() }

    suspend fun send(request: Request, via: OkHttpClient? = null): Response { val quietly = currentCoroutineContext()[Quietly] != null; return sent(request, via ?: if (quietly) quiet else http) }
    private suspend fun sent(request: Request, client: OkHttpClient): Response = suspendCancellableCoroutine { next ->
        if (!network) return@suspendCancellableCoroutine next.resumeWithException(Offline(IOException("No network")))
        val call = client.newCall(request)
        running += call
        next.invokeOnCancellation { running -= call; call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                running -= call
                if (cut.remove(call)) { if (next.isActive) next.resumeWithException(Offline(e)); return }
                if (next.isActive) next.resumeWithException(if (e is ApiError || e is Offline) e else if (call.isCanceled()) CancellationException("Cancelled") else asOffline(e))
            }
            override fun onResponse(call: Call, response: Response) {
                running -= call
                if (next.isActive) next.resume(response) else response.close()
            }
        })
    }

    private fun asOffline(e: IOException): IOException = Offline(e)

    /** A larger answer than this is refused: taken apart it would need more memory than a phone has to give. */
    private val most = (Runtime.getRuntime().maxMemory() / 24).coerceIn(6L shl 20, 32L shl 20)
    private val large = Mutex()

    /** Large answers are taken apart one at a time. */
    private suspend fun parsed(text: String): JsonElement = (if (text.length < 400_000) parseJson(text) else large.withLock { parseJson(text) }) ?: JsonNull

    private suspend fun text(request: Request): String = withContext(Dispatchers.IO) {
        val response = try {
            send(request)
        } catch (e: Offline) {
            offline.value = true
            throw e
        }
        // What nobody has asked for yet is not worth much memory.
        val most = if (currentCoroutineContext()[Quietly] != null) minOf(most, 3L shl 20) else most
        response.use {
            val text = try { if (it.body.source().request(most + 1)) throw ApiError(it.code, null, "The server sent more at once than this phone can hold.", EMPTY); it.body.string() } catch (e: ApiError) { throw e } catch (e: IOException) { throw Offline(e) }
            offline.value = false
            if (!it.isSuccessful) throw errorOf(it.code, text)
            text
        }
    }

    private suspend fun fetch(method: String, path: String, body: Any?, query: Array<out Pair<String, Any?>>): String =
        text(request(method, path, if (body == null) null else body.toJson().toString().toRequestBody(JSON_TYPE), *query).build())
    private suspend fun call(method: String, path: String, body: Any?, query: Array<out Pair<String, Any?>>): JsonElement = withContext(Dispatchers.IO) { parsed(fetch(method, path, body, query)) }

    /** Reads are saved, so the same screen opens without a connection. Android can't read back a row of more than two megabytes. */
    private suspend fun cached(key: String, load: suspend () -> String): JsonElement {
        val saved = currentCoroutineContext()[FromCache] != null
        if (saved) memory[key]?.let { return it.json }
        return withContext(Dispatchers.IO) {
            fun kept() = (memory[key] ?: runCatching { Db.getCache(key)?.let { (text, at) -> parseJson(text)?.let { Kept(text, it, at) } } }.getOrNull()?.also { remember(key, it) })?.json
            if (saved) return@withContext kept() ?: throw NotCached()
            val text = try { load() } catch (e: Offline) { return@withContext kept() ?: throw e }
            val now = System.currentTimeMillis()
            // Mostly nothing has changed. Then there is nothing to take apart, to save, or to draw again.
            memory[key]?.takeIf { it.text == text }?.let { k -> if (now - k.at > DAY) { runCatching { Db.putCache(key, text) }; remember(key, Kept(text, k.json, now)) }; return@withContext k.json }
            val json = parsed(text)
            // A page that asks to sign in, or noise. That is no answer, and it must not look as if there were no books.
            if (json == JsonNull && text.isNotBlank() && text.trim() != "null") return@withContext kept() ?: throw unreadable()
            if (nothingGathered(json)) return@withContext kept() ?: throw ApiError(503, null, "The server could not gather this.", EMPTY)
            json.also { if (it != JsonNull && text.length < 900_000) { runCatching { Db.putCache(key, text) }; remember(key, Kept(text, it, now)) } }
        }
    }
    /** The server says of every row of Home whether it could gather it. When it could gather none, that is trouble and not a library without books. */
    fun nothingGathered(answer: JsonElement): Boolean = answer.objOrEmpty().a("items").let { l -> l.isNotEmpty() && l.all { it.b("failed") && "books" in it } }
    fun unreadable() = ApiError(200, null, "The server sent something this app can’t read.", EMPTY)
    private const val DAY = 86_400_000L
    private class Kept(val text: String, val json: JsonElement, val at: Long)
    /** The last answers as they are, counted by the length of their text. */
    private val memory = object : LruCache<String, Kept>(1_000_000) { override fun sizeOf(key: String, value: Kept) = value.text.length + 200 }
    private fun remember(key: String, k: Kept) { if (k.text.length < 250_000) memory.put(key, k) else memory.remove(key) }
    fun forget() = memory.evictAll()
    /** How old the saved answer is, or null when there is none. */
    suspend fun age(path: String, vararg query: Pair<String, Any?>): Long? = withContext(Dispatchers.IO) { runCatching { Db.cachedAt("GET " + url(path, *query)) }.getOrNull()?.let { System.currentTimeMillis() - it } }

    suspend fun get(path: String, vararg query: Pair<String, Any?>): JsonElement = cached("GET " + url(path, *query)) { fetch("GET", path, null, query) }
    suspend fun obj(path: String, vararg query: Pair<String, Any?>): J = get(path, *query).objOrEmpty()

    /** A read that must be fresh, such as the state of a running job. */
    suspend fun live(path: String, vararg query: Pair<String, Any?>): JsonElement = call("GET", path, null, query)

    /** A POST that only reads, such as a book query. */
    suspend fun query(path: String, body: Any, vararg query: Pair<String, Any?>): J = queryAny(path, body, *query).objOrEmpty()
    suspend fun queryAny(path: String, body: Any, vararg query: Pair<String, Any?>): JsonElement = cached("POST " + url(path, *query) + " " + body.toJson()) { fetch("POST", path, body, query) }

    suspend fun post(path: String, body: Any? = null, vararg query: Pair<String, Any?>): JsonElement = call("POST", path, body, query)
    suspend fun put(path: String, body: Any? = null, vararg query: Pair<String, Any?>): JsonElement = call("PUT", path, body, query)
    suspend fun patch(path: String, body: Any? = null, vararg query: Pair<String, Any?>): JsonElement = call("PATCH", path, body, query)
    suspend fun delete(path: String, body: Any? = null, vararg query: Pair<String, Any?>): JsonElement = call("DELETE", path, body, query)
    suspend fun any(method: String, path: String, body: String?): JsonElement = parseJson(text(request(method, path, body?.toRequestBody(JSON_TYPE)).build())) ?: JsonNull

    suspend fun multipart(method: String, path: String, name: String, type: String, body: RequestBody, vararg query: Pair<String, Any?>, headers: Map<String, String> = emptyMap(), field: String = "file"): JsonElement {
        val form = MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart(field, name, body).build()
        val request = request(method, path, form, *query).apply { headers.forEach { (k, v) -> header(k, v) } }.build()
        return parseJson(text(request)) ?: JsonNull
    }

    suspend fun bytes(path: String, vararg query: Pair<String, Any?>): ByteArray = withContext(Dispatchers.IO) {
        send(request("GET", path, null, *query).build()).use { if (it.isSuccessful) it.body.bytes() else throw errorOf(it.code, it.body.string()) }
    }

    /**
     * Saves a file, reporting how much has arrived. An interrupted file is thrown away.
     *
     * @param urgent a file fetched ahead stands back for whatever a screen asks for, until somebody waits for the file itself
     */
    suspend fun file(path: String, to: File, urgent: () -> Boolean = { false }, progress: (Long, Long) -> Unit = { _, _ -> }) = withContext(Dispatchers.IO) {
        val quietly = currentCoroutineContext()[Quietly] != null
        send(request("GET", path).build()).use { r ->
            if (!r.isSuccessful) throw errorOf(r.code, r.body.string())
            // The same file may be on its way twice, for the reader and to have it ready. The name keeps the two apart.
            val part = File("${to.path}.${System.nanoTime()}.part")
            val total = r.body.contentLength()
            try {
                part.outputStream().use { out ->
                    val source = r.body.byteStream()
                    val buffer = ByteArray(1 shl 16)
                    var done = 0L
                    while (true) {
                        currentCoroutineContext().let { if (it[kotlinx.coroutines.Job]?.isActive == false) throw CancellationException() }
                        if (quietly) while (busy && !urgent()) kotlinx.coroutines.delay(50)
                        val n = source.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        done += n
                        progress(done, total)
                    }
                }
                part.renameTo(to)
            } finally {
                part.delete()
            }
        }
    }

    /** Server-sent events: metadata searches and reading help answer piece by piece. */
    fun events(method: String, path: String, body: Any? = null, vararg query: Pair<String, Any?>): Flow<ServerEvent> = callbackFlow {
        val client = http.newBuilder().readTimeout(3, TimeUnit.MINUTES).build()
        val request = request(method, path, body?.toJson()?.toString()?.toRequestBody(JSON_TYPE), *query).header("Accept", "text/event-stream").build()
        val call = client.newCall(request)
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { close(if (e is Offline) e else Offline(e)) }
            override fun onResponse(call: Call, response: Response) {
                response.use { r ->
                    if (!r.isSuccessful) { close(errorOf(r.code, r.body.string())); return }
                    try {
                        var name = "message"
                        val data = StringBuilder()
                        while (true) {
                            val line = r.body.source().readUtf8Line() ?: break
                            when {
                                line.isEmpty() -> {
                                    if (data.isNotEmpty()) trySend(ServerEvent(name, data.toString()))
                                    name = "message"
                                    data.clear()
                                }
                                line.startsWith("event:") -> name = line.substring(6).trim()
                                line.startsWith("data:") -> data.append(if (data.isEmpty()) "" else "\n").append(line.substring(5).trimStart())
                            }
                        }
                        close()
                    } catch (e: IOException) {
                        close(if (call.isCanceled()) null else Offline(e))
                    }
                }
            }
        })
        awaitClose { call.cancel() }
    }.flowOn(Dispatchers.IO)

    fun parse(text: String): J = JSON.parseToJsonElement(text).objOrEmpty()
}
