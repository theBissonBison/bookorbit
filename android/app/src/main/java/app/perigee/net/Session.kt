package app.perigee.net

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import app.perigee.core.Event
import app.perigee.core.Bus
import app.perigee.core.AppScope
import android.os.Build
import app.perigee.core.Db
import app.perigee.core.EMPTY
import app.perigee.core.J
import app.perigee.core.Secrets
import app.perigee.core.b
import app.perigee.core.jo
import app.perigee.core.o
import app.perigee.core.objOrEmpty
import app.perigee.core.parseObj
import app.perigee.core.s
import app.perigee.core.sl
import app.perigee.core.str
import app.perigee.core.with
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.time.Instant
import java.util.zip.CRC32

/** What the server and the key allow. */
enum class Access { Full, Limited, OldServer }

/** Who is signed in, and how each request proves it. */
object Session : Credentials {
    enum class State { Out, In, KeyRefused }

    val state = MutableStateFlow(State.Out)
    val user = MutableStateFlow(EMPTY)
    val info = MutableStateFlow(EMPTY)
    val access = MutableStateFlow(Access.Full)
    /** From GET /api-keys, for the Account page. */
    val keyInfo = MutableStateFlow(EMPTY)

    val withKey: Boolean get() = key != null
    val keyHint: String get() = key?.let { "bok_…${it.takeLast(4)}" }.orEmpty()

    // The phone's keystore may take a tenth of a second to decrypt them. So that is done beside the start of the app, and
    // only something that needs them waits.
    @Volatile private var opening: Thread? = null
    @Volatile private var openedKey: String? = null
    @Volatile private var openedTokens: J? = null
    private var key: String?
        get() { opening?.join(); return openedKey }
        set(v) { opening?.join(); openedKey = v }
    private var tokens: J?
        get() { opening?.join(); return openedTokens }
        set(v) { opening?.join(); openedTokens = v }

    fun load() {
        val stored = Secrets.has("key") || Secrets.has("tokens")
        opening = kotlin.concurrent.thread(name = "key") {
            openedKey = Secrets.get("key")
            openedTokens = Secrets.get("tokens")?.let(::parseObj)
            // The keystore was reset, so what is stored can't be read any more.
            if (stored && openedKey == null && openedTokens == null) AppScope.launch(kotlinx.coroutines.Dispatchers.Main) { state.value = State.Out }
        }
        user.value = parseObj(Db.get("user"))
        info.value = parseObj(Db.get("info"))
        keyInfo.value = parseObj(Db.get("keyInfo"))
        access.value = runCatching { Access.valueOf(Db.get("access") ?: "Full") }.getOrDefault(Access.Full)
        state.value = if (stored && Server.instanceId != null) State.In else State.Out
    }

    /** For putting the old key back when a new one turns out not to work. */
    internal fun keyForUndo(): String? = key

    fun useKey(value: String) {
        key = value
        tokens = null
        Secrets.put("key", value)
        Secrets.put("tokens", null)
    }

    fun useTokens(answer: J) {
        key = null
        tokens = answer
        Secrets.put("tokens", answer.toString())
        Secrets.put("key", null)
    }

    /** Who it is and what the server can do. Signed in is only who also called [enter]. */
    fun signedIn(me: J, appInfo: J, level: Access, keyDetails: J = EMPTY) {
        app.perigee.core.Prefs.belongTo("${Server.instanceId}:${me.s("id")?.toIntOrNull() ?: 0}")
        user.value = me
        info.value = appInfo
        access.value = level
        keyInfo.value = keyDetails
        Db.put("user", me.toString())
        Db.put("info", appInfo.toString())
        Db.put("access", level.name)
        Db.put("keyInfo", keyDetails.toString())
    }
    fun enter() { state.value = State.In }

    fun updateUser(me: J) {
        if (me == user.value) return
        user.value = me
        Db.put("user", me.toString())
    }

    /** Asks the server what it can do. One that was updated while the app is open can do more than it said before. */
    suspend fun look(unlessWithin: Long = 0) {
        if (state.value == State.In && System.currentTimeMillis() - lookedAt !in 0 until unlessWithin) runCatching { Api.live("/app-info").objOrEmpty() }.getOrNull()?.let(::updateInfo)
    }

    private var lookedAt = 0L

    fun updateInfo(appInfo: J) {
        if (appInfo.isNotEmpty()) lookedAt = System.currentTimeMillis()
        if (appInfo.isEmpty() || appInfo == info.value) return
        info.value = appInfo
        Db.put("info", appInfo.toString())
    }

    fun forget() {
        key = null
        tokens = null
        Secrets.clear()
        user.value = EMPTY
        info.value = EMPTY
        keyInfo.value = EMPTY
        state.value = State.Out
    }

    /** Hide what the user may not do, instead of letting it fail. */
    fun can(permission: String): Boolean = user.value.b("isSuperuser") || user.value.sl("permissions").let { permission in it || "*" in it }
    fun has(feature: String): Boolean = feature in info.value.sl("features")
    /** Pages built on routes that an unchanged server keeps for its own apps. */
    val full: Boolean get() = access.value == Access.Full
    val name: String get() = user.value.s("name")?.ifBlank { null } ?: user.value.str("username")
    val settings: J get() = user.value.o("settings") ?: EMPTY
    val userId: Int get() = user.value.s("id")?.toIntOrNull() ?: 0

    fun socketToken(): String? = key ?: tokens?.s("accessToken")

    // Requests

    override fun current(send: (Request) -> Response): Pair<String, String>? {
        key?.let { return "X-Api-Key" to it }
        val t = tokens ?: return null
        val ends = runCatching { Instant.parse(t.str("accessTokenExpiresAt")) }.getOrNull()
        if (ends != null && ends.isBefore(Instant.now().plusSeconds(60))) refresh(t.str("accessToken"), send)
        return tokens?.s("accessToken")?.let { "Authorization" to "Bearer $it" }
    }

    override fun renew(refused: Pair<String, String>, send: (Request) -> Response): Pair<String, String>? {
        if (key != null) {
            // A server that restarts, or something in front of it, may refuse a good key for a moment. So the key is asked about once more.
            if (state.value == State.In && confirming.compareAndSet(false, true)) AppScope.launch {
                delay(1200); val good = probe(); confirming.set(false)
                if (good == false && state.value == State.In) state.value = State.KeyRefused
            }
            return null
        }
        return if (refresh(refused.second.removePrefix("Bearer "), send)) "Authorization" to "Bearer ${tokens?.s("accessToken")}" else null
    }

    private val confirming = java.util.concurrent.atomic.AtomicBoolean()

    /** Whether the server takes the key: null when it gave no clear answer. */
    suspend fun probe(): Boolean? = try { Api.live("/auth/me"); true } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: ApiError) { if (e.status == 401) false else null } catch (_: java.io.IOException) { null }

    /** The key was refused, but may be fine after all. Then everything goes on without typing it again. */
    suspend fun reconsider() { if (state.value == State.KeyRefused && probe() == true) { state.value = State.In; Bus.send(Event.Resume) } }

    /** One renewal at a time: the server accepts each refresh token once. */
    @Synchronized private fun refresh(stale: String, send: (Request) -> Response): Boolean {
        val now = tokens ?: return false
        if (now.s("accessToken") != stale) return true
        val request = Request.Builder().url("${Server.BASE}/auth/refresh")
            .post(jo("refreshToken" to now.str("refreshToken")).toString().toRequestBody(Api.JSON_TYPE)).build()
        return send(request).use { r ->
            when {
                r.isSuccessful -> {
                    val renewed = now.with(*parseObj(r.body.string()).map { it.key to it.value }.toTypedArray())
                    tokens = renewed
                    Secrets.put("tokens", renewed.toString())
                    true
                }
                r.code == 401 || r.code == 403 -> { state.value = State.KeyRefused; false }
                else -> false
            }
        }
    }

    val deviceLabel: String get() = "${Build.MANUFACTURER.replaceFirstChar(Char::uppercase)} ${Build.MODEL}".take(100)
}

/** `bok_`, 43 characters of secret and a checksum of six, so a mistyped key is caught before anything is sent. */
object KeyShape {
    private val SHAPE = Regex("^bok_[0-9A-Za-z]{49}$")
    private const val DIGITS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"

    fun clean(typed: String): String = typed.filterNot(Char::isWhitespace)

    fun checksum(body: String): String {
        var n = CRC32().apply { update(body.toByteArray()) }.value
        val out = StringBuilder()
        repeat(6) { out.append(DIGITS[(n % 62).toInt()]); n /= 62 }
        return out.reverse().toString()
    }

    fun looksRight(key: String): Boolean = SHAPE.matches(key) && checksum(key.dropLast(6)) == key.takeLast(6)

    /** What is wrong with a key as typed, so a slip is noticed before the server is asked. */
    fun problem(key: String): String? = when { looksRight(key) -> null; SHAPE.matches(key) -> "One of the characters in this key is wrong. Copy it again."; else -> "This does not look like a key. It starts with bok_ and has 53 characters." }
}
