package app.perigee

import app.perigee.net.Address
import app.perigee.net.Credentials
import app.perigee.net.KeyShape
import app.perigee.net.Offline
import app.perigee.net.Server
import app.perigee.net.ServerInterceptor
import java.io.IOException
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** The rules that keep the key safe: one server, its /api, and nothing else. */
class ServerTest {
    private val home = MockWebServer(); private val away = MockWebServer()
    private val key = object : Credentials {
        override fun current(send: (Request) -> Response) = "X-Api-Key" to "bok_secret"
        override fun renew(refused: Pair<String, String>, send: (Request) -> Response): Pair<String, String>? = null
    }
    private val http = OkHttpClient.Builder().followRedirects(false).addInterceptor(ServerInterceptor(key)).build()

    private fun answers(id: String, code: Int = 200) = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest) = if (request.path!!.endsWith("/server-identity")) MockResponse().setBody("""{"product":"bookorbit","protocolVersion":1,"instanceId":"$id"}""") else MockResponse().setResponseCode(code).setBody("""{"from":"$id"}""").apply { if (code in 300..399) setHeader("Location", "https://evil.example/steal") }
    }
    private fun use(id: String, vararg urls: String) {
        Server::class.java.getDeclaredField("instanceId").apply { isAccessible = true }.set(Server, id)
        Server.addresses.value = urls.map { Address(it.trimEnd('/')) }; Server.networkChanged()
    }
    private fun get(url: String) = http.newCall(Request.Builder().url(url).build()).execute()

    @Before fun start() { home.start(); away.start() }
    @After fun stop() { runCatching { home.shutdown() }; runCatching { away.shutdown() } }

    @Test fun everythingGoesUnderApi() {
        home.dispatcher = answers("one"); use("one", home.url("/").toString())
        get("${Server.BASE}/books/1").use { assertEquals(200, it.code) }
        assertEquals("/api/v1/server-identity", home.takeRequest().path); val r = home.takeRequest(); assertEquals("/api/v1/books/1", r.path); assertEquals("bok_secret", r.getHeader("X-Api-Key"))
    }
    @Test fun theIdentityIsAskedWithoutTheKey() { home.dispatcher = answers("one"); use("one", home.url("/").toString()); get("${Server.BASE}/x").close(); assertNull(home.takeRequest().getHeader("X-Api-Key")) }
    @Test fun aServerInASubfolderWorks() { home.dispatcher = answers("one"); use("one", home.url("/books/").toString()); get("${Server.BASE}/x").close(); home.takeRequest(); assertEquals("/books/api/v1/x", home.takeRequest().path) }

    @Test fun anotherServerNeverSeesTheKey() {
        home.dispatcher = answers("someone-else"); use("one", home.url("/").toString())
        assertThrows(Offline::class.java) { get("${Server.BASE}/books") }
        assertEquals(1, home.requestCount); assertNull(home.takeRequest().getHeader("X-Api-Key"))
    }
    @Test fun otherHostsAndOtherPathsAreRefused() {
        home.dispatcher = answers("one"); use("one", home.url("/").toString())
        for (u in listOf("https://example.com/api/v1/books", home.url("/api/v1/books").toString(), "https://${Server.HOST}/admin", "https://${Server.HOST}/apix/books")) assertThrows(IOException::class.java) { get(u) }
        assertEquals(0, home.requestCount)
    }
    @Test fun aRedirectIsNotFollowed() { home.dispatcher = answers("one", 302); use("one", home.url("/").toString()); get("${Server.BASE}/x").use { assertEquals(302, it.code) }; assertEquals(2, home.requestCount) }

    @Test fun theNextAddressIsTriedWhenOneIsAway() {
        away.dispatcher = answers("one"); val gone = home.url("/").toString(); home.shutdown(); use("one", gone, away.url("/").toString())
        get("${Server.BASE}/x").use { assertEquals("""{"from":"one"}""", it.body.string()) }
        assertEquals(away.url("/").toString().trimEnd('/'), Server.current.value?.url)
    }
    @Test fun manyAtOnceShareOneProof() {
        val asked = java.util.concurrent.atomic.AtomicInteger(); val plain = answers("one")
        home.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest): MockResponse { if (request.path!!.endsWith("/server-identity")) { asked.incrementAndGet(); Thread.sleep(250) }; return plain.dispatch(request) } }
        use("one", home.url("/").toString()); val codes = java.util.concurrent.ConcurrentLinkedQueue<Int>()
        List(16) { i -> kotlin.concurrent.thread { get("${Server.BASE}/books/$i").use { codes += it.code } } }.forEach { it.join() }
        assertEquals(List(16) { 200 }, codes.toList()); assertEquals(1, asked.get())
    }
    @Test fun theOneWhoAsksMayLeave() {
        val asked = java.util.concurrent.atomic.AtomicInteger(); val plain = answers("one")
        home.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest): MockResponse { if (request.path!!.endsWith("/server-identity") && asked.incrementAndGet() == 1) Thread.sleep(700); return plain.dispatch(request) } }
        use("one", home.url("/").toString()); val first = http.newCall(Request.Builder().url("${Server.BASE}/a").build()); val gone = kotlin.concurrent.thread { runCatching { first.execute() } }; Thread.sleep(200)
        var code = 0; val second = kotlin.concurrent.thread { get("${Server.BASE}/b").use { code = it.code } }; Thread.sleep(150); first.cancel(); gone.join(); second.join(5000); assertEquals(200, code)
    }
    @Test fun aSilentAddressDoesNotHoldUpTheOther() {
        home.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.NO_RESPONSE) }
        away.dispatcher = answers("one"); use("one", home.url("/").toString(), away.url("/").toString()); val from = System.nanoTime()
        get("${Server.BASE}/x").use { assertEquals(200, it.code) }; val ms = (System.nanoTime() - from) / 1_000_000
        assertTrue("$ms ms", ms < 2500); assertEquals(away.url("/").toString().trimEnd('/'), Server.current.value?.url)
    }
    @Test fun theFirstAddressIsUsedWhenBothAnswer() { home.dispatcher = answers("one"); away.dispatcher = answers("one"); use("one", home.url("/").toString(), away.url("/").toString()); get("${Server.BASE}/x").close(); assertEquals(home.url("/").toString().trimEnd('/'), Server.current.value?.url) }
    @Test fun noneOfTheAddressesAnswers() { val a = home.url("/").toString(); val b = away.url("/").toString(); home.shutdown(); away.shutdown(); use("one", a, b); assertThrows(Offline::class.java) { get("${Server.BASE}/x") } }
    @Test fun anErrorAnswerIsNotSentTwice() { home.dispatcher = answers("one", 500); away.dispatcher = answers("one"); use("one", home.url("/").toString(), away.url("/").toString()); get("${Server.BASE}/x").use { assertEquals(500, it.code) }; assertEquals(0, away.requestCount) }

    @Test fun typedAddresses() {
        assertEquals(listOf("https://books.example.com"), Server.candidates(" books.example.com/ "))
        assertEquals(listOf("https://192.168.1.20:8772", "http://192.168.1.20:8772"), Server.candidates("192.168.1.20:8772"))
        assertEquals(listOf("http://nas.local:3000"), Server.candidates("http://nas.local:3000/api/v1"))
        assertEquals(listOf("https://example.com/books"), Server.candidates("example.com/books/api"))
        assertEquals(emptyList<String>(), Server.candidates("  ")); assertEquals(emptyList<String>(), Server.candidates("https://"))
    }
    @Test fun homeAddresses() {
        for (h in listOf("localhost", "nas", "nas.local", "10.0.0.4", "172.16.0.1", "192.168.0.9", "100.100.1.1", "fd00::1", "books.home.arpa")) assertTrue(h, Server.isPrivate(h))
        for (h in listOf("example.com", "8.8.8.8", "172.32.0.1", "100.128.0.1", "2001:db8::1", "fda.gov")) assertFalse(h, Server.isPrivate(h))
    }
    @Test fun keys() {
        val body = "A".repeat(43); val good = "bok_$body" + KeyShape.checksum("bok_$body")
        assertTrue(KeyShape.looksRight(good)); assertNull(KeyShape.problem(good)); assertEquals(good, KeyShape.clean(" ${good.take(10)}\n${good.drop(10)} "))
        assertTrue(KeyShape.problem(good.replaceFirst('A', 'B'))!!.contains("Copy it again")); assertTrue(KeyShape.problem("bok_short")!!.contains("does not look like a key"))
    }
}
