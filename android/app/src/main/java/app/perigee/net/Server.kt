package app.perigee.net

import app.perigee.core.Db
import app.perigee.core.J
import app.perigee.core.JSON
import app.perigee.core.a
import app.perigee.core.jo
import app.perigee.core.o
import app.perigee.core.parseObj
import app.perigee.core.s
import app.perigee.core.str
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

/** One way to reach the server, with extra headers for a login wall in front of it. */
data class Address(val url: String, val headers: Map<String, String> = emptyMap()) {
    val http: HttpUrl get() = url.toHttpUrlOrNull()!!
    val label: String get() = http.let { it.host + if (it.port == HttpUrl.defaultPort(it.scheme)) "" else ":${it.port}" }
}

/** No address answered. Screens then show the last saved copy. */
class Offline(cause: Throwable? = null) : IOException("Can't reach the server", cause)

class ApiError(val status: Int, val code: String?, message: String, val body: J) : IOException(message)

/**
 * The addresses of the one BookOrbit server this app talks to.
 *
 * Every request in the app is made to the made-up host [HOST]. [ServerInterceptor] turns it into a real address that has
 * proved, without seeing any credentials, to be the same server the user signed in to. A request to any other host is
 * refused, so nothing can leave the phone except to the server's own /api.
 */
object Server {
    const val HOST = "server.perigee"
    const val BASE = "https://$HOST/api/v1"

    val addresses = MutableStateFlow<List<Address>>(emptyList())
    val current = MutableStateFlow<Address?>(null)
    val answers = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    @Volatile var instanceId: String? = null
        private set

    /** Addresses that proved to be this server since the phone last changed network. */
    private val proven = ConcurrentHashMap.newKeySet<String>()

    fun load() {
        val saved = parseObj(Db.get("server"))
        instanceId = saved.s("instanceId")
        addresses.value = saved.a("addresses").map { a -> Address(a.str("url"), a.o("headers")?.mapValues { (it.value as? JsonPrimitive)?.content.orEmpty() }.orEmpty()) }
        current.value = addresses.value.firstOrNull()
    }

    fun set(id: String, list: List<Address>) {
        instanceId = id
        addresses.value = list
        if (current.value !in list) current.value = list.firstOrNull()
        Db.put("server", jo("instanceId" to id, "addresses" to JsonArray(list.map { jo("url" to it.url, "headers" to it.headers) })).toString())
    }

    fun clear() {
        instanceId = null
        addresses.value = emptyList()
        current.value = null
        proven.clear()
        Db.put("server", null)
    }

    /** A private address can be someone else's machine on another network, so every address must prove itself again. */
    fun networkChanged() {
        proven.clear()
        answers.value = emptyMap()
        current.value = addresses.value.firstOrNull()
    }

    internal fun order(): List<Address> = current.value?.let { c -> listOf(c) + addresses.value.filter { it != c } } ?: addresses.value

    private fun whoAreYou(address: Address): Request = Request.Builder().url(address.http.newBuilder().encodedPath(address.http.encodedPath.trimEnd('/') + "/api/v1/server-identity").build())
        .apply { address.headers.forEach { (k, v) -> header(k, v) } }.build()
    private fun isOurs(answer: Response): Boolean = answer.use { if (it.isSuccessful) parseObj(it.body.string()) else JsonObject(emptyMap()) }.let { it.s("product") == "bookorbit" && it.s("instanceId") == instanceId }

    private class Dropped : IOException("The one who asked went away")
    private val asking = ConcurrentHashMap<String, CompletableFuture<Boolean>>()
    /** Everything a screen asks for at once shares one answer to a question, instead of each asking for itself. */
    private fun once(question: String, chain: Interceptor.Chain, ask: () -> Boolean): Boolean {
        while (true) {
            val mine = CompletableFuture<Boolean>()
            val theirs = asking.putIfAbsent(question, mine)
            if (theirs != null) try { return theirs.get() } catch (e: ExecutionException) { if (e.cause is Dropped && !chain.call().isCanceled()) continue; throw e.cause as? IOException ?: IOException(e.cause) }
            try { return ask().also(mine::complete) } catch (e: IOException) { mine.completeExceptionally(if (chain.call().isCanceled()) Dropped() else e); throw e } finally { asking.remove(question, mine); mine.completeExceptionally(Dropped()) }
        }
    }

    internal fun prove(address: Address, chain: Interceptor.Chain): Boolean = address.url in proven || once(address.url, chain) {
        address.url in proven || isOurs(chain.proceed(whoAreYou(address))).also { if (it) proven += address.url }
    }

    private val scouts by lazy { OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(6, TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false).build() }

    /**
     * With several addresses, the one for home gives no answer away from home, and waiting for it would take many seconds.
     * So all are asked, each a moment after the one before it, and the first to prove itself is used. False when none did.
     */
    internal fun scout(chain: Interceptor.Chain): Boolean {
        val all = order()
        if (all.size < 2 || all.any { it.url in proven }) return true
        return once("which", chain) {
            if (all.any { it.url in proven }) return@once true
            val results = LinkedBlockingQueue<Pair<Address, Boolean>>()
            val stop = java.util.concurrent.atomic.AtomicBoolean()
            all.forEachIndexed { i, a ->
                kotlin.concurrent.thread(name = "scout $i", isDaemon = true) {
                    if (i > 0) Thread.sleep(300L * i)
                    results += a to (!stop.get() && runCatching { isOurs(scouts.newCall(whoAreYou(a)).execute()) }.getOrDefault(false))
                }
            }
            repeat(all.size) { val (a, ok) = results.poll(12, TimeUnit.SECONDS) ?: return@repeat; answered(a, ok); if (ok) { stop.set(true); proven += a.url; return@once true } }
            false
        }
    }

    internal fun answered(address: Address, ok: Boolean) {
        answers.value = answers.value + (address.url to ok)
        if (ok && current.value != address) current.value = address
    }

    /**
     * Turns what a person types into addresses to try, best first. Without a scheme https is tried first, and plain http
     * only for addresses inside a home network.
     */
    fun candidates(typed: String): List<String> {
        val text = typed.trim().trimEnd('/').removeSuffix("/api/v1").removeSuffix("/api")
        if (text.isEmpty() || text.endsWith(":")) return emptyList()
        if (text.contains("://")) return listOfNotNull(text.toHttpUrlOrNull()?.let { text })
        val https = "https://$text".toHttpUrlOrNull() ?: return emptyList()
        return if (isPrivate(https.host)) listOf("https://$text", "http://$text") else listOf("https://$text")
    }

    fun isPrivate(host: String): Boolean {
        val h = host.lowercase()
        if (h == "localhost" || h.endsWith(".local") || h.endsWith(".lan") || h.endsWith(".home") || h.endsWith(".internal") || h.endsWith(".home.arpa")) return true
        if (!h.contains('.') && !h.contains(':')) return true
        if (h == "::1" || h.startsWith("fd") && h.contains(':') || h.startsWith("fc") && h.contains(':') || h.startsWith("fe80:")) return true
        val p = h.split('.').map { it.toIntOrNull() ?: return false }
        return p.size == 4 && (p[0] == 10 || p[0] == 127 || p[0] == 192 && p[1] == 168 || p[0] == 172 && p[1] in 16..31 || p[0] == 169 && p[1] == 254 || p[0] == 100 && p[1] in 64..127)
    }
}

internal fun neverConnected(e: IOException): Boolean = when (e) {
    is ConnectException, is UnknownHostException, is NoRouteToHostException, is SSLException -> true
    is SocketTimeoutException -> e.message?.contains("connect", ignoreCase = true) == true
    else -> false
}

/** Sends a request for [Server.HOST] to the first address that answers, with the sign-in added. */
class ServerInterceptor(private val credentials: Credentials) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.url.host != Server.HOST || !request.url.encodedPath.startsWith("/api/")) throw IOException("Refused: only the BookOrbit server's /api is ever contacted")
        var last: IOException? = null
        if (!Server.scout(chain)) throw Offline(IOException("No address answered"))
        for (address in Server.order()) {
            try {
                if (!Server.prove(address, chain)) {
                    Server.answered(address, false)
                    last = IOException("${address.label} is a different server")
                    continue
                }
                val token = credentials.current { refresh -> chain.proceed(route(refresh, address, null)) }
                var response = chain.proceed(route(request, address, token))
                if (response.code == 401 && token != null) {
                    val renewed = credentials.renew(token) { refresh -> chain.proceed(route(refresh, address, null)) }
                    if (renewed != null) {
                        response.close()
                        response = chain.proceed(route(request, address, renewed))
                    }
                }
                Server.answered(address, true)
                return response
            } catch (e: IOException) {
                if (chain.call().isCanceled() || !neverConnected(e)) throw e
                Server.answered(address, false)
                last = e
            }
        }
        throw Offline(last)
    }

    private fun route(request: Request, address: Address, token: Pair<String, String>?): Request {
        val base = address.http
        val url = request.url.newBuilder().scheme(base.scheme).host(base.host).port(base.port).encodedPath(base.encodedPath.trimEnd('/') + request.url.encodedPath).build()
        return request.newBuilder().url(url).apply {
            address.headers.forEach { (k, v) -> header(k, v) }
            token?.let { header(it.first, it.second) }
        }.build()
    }
}

/** What proves who the user is. Kept apart from the network code so it can be tested. */
interface Credentials {
    /** The header to send, or null when signed out. May renew a session that is about to end. */
    fun current(send: (Request) -> Response): Pair<String, String>?
    /** Called after a 401. Returns a new header to try once more, or null when there is nothing left to try. */
    fun renew(refused: Pair<String, String>, send: (Request) -> Response): Pair<String, String>?
}

internal fun errorOf(status: Int, text: String): ApiError {
    val body = runCatching { JSON.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())
    val message = body.s("message") ?: (body["message"] as? JsonArray)?.joinToString(". ") { (it as? JsonPrimitive)?.content.orEmpty() }
    return ApiError(status, body.s("errorCode"), message ?: "The server answered $status", body)
}
