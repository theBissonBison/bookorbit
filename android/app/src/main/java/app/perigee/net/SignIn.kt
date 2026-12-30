package app.perigee.net

import android.content.Context
import android.net.Uri
import android.util.Base64
import androidx.browser.customtabs.CustomTabsIntent
import app.perigee.App
import app.perigee.core.Db
import app.perigee.core.EMPTY
import app.perigee.core.J
import app.perigee.core.a
import app.perigee.core.b
import app.perigee.core.jo
import app.perigee.core.objOrEmpty
import app.perigee.core.objects
import app.perigee.core.parseObj
import app.perigee.core.s
import app.perigee.core.str
import app.perigee.core.with
import app.perigee.audio.Queue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom

data class Provider(val slug: String, val name: String, val clientId: String, val scopes: String)
/** A BookOrbit server that answered, before anyone signed in. */
data class Found(val address: Address, val instanceId: String, val password: Boolean, val needsSetup: Boolean, val providers: List<Provider>)

class SignInError(message: String, val offerAddress: Boolean = false) : IOException(message)

/** Everything between typing an address and seeing Home. No key or password is sent before the address proved to be a BookOrbit server. */
object SignIn {
    private suspend fun plain(address: Address, path: String): J? = withContext(Dispatchers.IO) {
        val request = Request.Builder().url("${address.url}/api/v1$path").apply { address.headers.forEach { (k, v) -> header(k, v) } }.build()
        Api.send(request, Api.bare).use { if (it.isSuccessful) parseObj(it.body.string()) else null }
    }

    suspend fun identity(address: Address): String? = plain(address, "/server-identity")?.takeIf { it.s("product") == "bookorbit" }?.s("instanceId")

    /** The addresses to try for what was typed. Plain http is only for a machine at home. */
    suspend fun addresses(typed: String): List<String> {
        var candidates = Server.candidates(typed)
        if (candidates.isEmpty()) throw SignInError("That is not a web address")
        // A name can lead to a machine at home without looking like it, so the phone looks up where it leads.
        val first = candidates.first().toHttpUrl()
        if (!Server.isPrivate(first.host) && atHome(first.host)) { if ("://" !in typed) candidates = candidates + candidates.first().replaceFirst("https:", "http:") }
        else if (candidates.any { it.startsWith("http:") && !Server.isPrivate(it.toHttpUrl().host) }) throw SignInError("Plain http is only allowed for an address inside your home. Use https.")
        return candidates
    }

    suspend fun find(typed: String, headers: Map<String, String> = emptyMap()): Found {
        val candidates = addresses(typed)
        var reached = false
        for (url in candidates) {
            val address = Address(url, headers)
            val id = try { identity(address).also { reached = true } } catch (e: CancellationException) { throw e } catch (e: Exception) { null } ?: continue
            val options = runCatching { plain(address, "/auth/login-options") }.getOrNull() ?: EMPTY
            val setup = runCatching { plain(address, "/auth/setup-status") }.getOrNull() ?: EMPTY
            return Found(address, id, options["passwordLoginEnabled"] == null || options.b("passwordLoginEnabled"), setup.b("needsSetup"), options.a("oidcProviders").filter { it["enabled"] == null || it.b("enabled") }.map { Provider(it.str("slug"), it.str("displayName", "single sign-on"), it.str("clientId"), it.str("scopes", "openid profile email")) })
        }
        throw SignInError(if (reached) "This address is not a BookOrbit server." else "Can't reach the server.", !reached)
    }

    private suspend fun atHome(host: String): Boolean = withContext(Dispatchers.IO) { runCatching { java.net.InetAddress.getAllByName(host).let { all -> all.isNotEmpty() && all.all { Server.isPrivate(it.hostAddress.orEmpty().substringBefore('%')) } } }.getOrDefault(false) }

    private suspend fun open(found: Found) { withContext(Dispatchers.IO) { Server.clear(); Server.set(found.instanceId, listOf(found.address)) } }

    suspend fun withKey(found: Found, typed: String) {
        val key = KeyShape.clean(typed)
        KeyShape.problem(key)?.let { throw SignInError(it) }
        open(found)
        Session.useKey(key)
        try { finish() } catch (e: CancellationException) { throw e } catch (e: Exception) { Session.forget(); throw keyProblem(e) }
    }

    fun keyProblem(e: Exception): Exception = when {
        e !is ApiError -> if (e is Offline) SignInError("Can't reach the server.", true) else e
        e.code == "API_KEYS_DISABLED" -> SignInError("API keys are turned off on this server.")
        e.code == "API_KEY_READ_ONLY" -> SignInError("This key can only read. Create one with read and write access.")
        e.code == "API_KEY_ROUTE_FORBIDDEN" -> SignInError("This server does not allow API keys here yet.")
        e.status == 401 -> SignInError("This key is not valid. It may have been revoked or have expired.")
        e.status == 429 -> SignInError("Too many attempts. Try again in a minute.")
        else -> e
    }

    /** @param keep make a key for this phone right away, so there is no session to renew */
    suspend fun withPassword(found: Found, name: String, password: String, keep: Boolean) {
        open(found)
        val body = jo("username" to name.trim(), "password" to password, "clientKind" to "native", "deviceLabel" to Session.deviceLabel)
        val answer = try { post(found, "/auth/login", body) } catch (e: ApiError) {
            Session.forget()
            throw SignInError(when { e.status == 429 -> "Too many attempts. Try again in a minute."; e.message?.contains("account_locked") == true || e.code == "account_locked" -> "This account is locked for a while after too many attempts."; e.status == 401 -> "The username or password is wrong."; else -> e.message.orEmpty() })
        }
        accept(answer, keep)
    }

    private suspend fun accept(answer: J, keep: Boolean) {
        Session.useTokens(answer.with("user" to null))
        if (keep) trade(answer)
        try { finish() } catch (e: Exception) { if (Session.state.value != Session.State.In) Session.forget(); throw e }
    }

    private suspend fun trade(answer: J) {
        try {
            val key = Api.post("/api-keys", jo("name" to Session.deviceLabel)).objOrEmpty().s("token")?.takeIf(KeyShape::looksRight) ?: return
            runCatching { Api.post("/auth/logout", jo("refreshToken" to answer.str("refreshToken"))) }
            Session.useKey(key)
        } catch (e: CancellationException) { throw e } catch (_: Exception) {
            // Not allowed to make keys, or a lifetime limit: the session is used instead.
        }
    }

    private suspend fun post(found: Found, path: String, body: J): J = withContext(Dispatchers.IO) {
        val request = Request.Builder().url("${found.address.url}/api/v1$path").post(body.toString().toRequestBody(Api.JSON_TYPE)).apply { found.address.headers.forEach { (k, v) -> header(k, v) } }.build()
        Api.send(request, Api.bare).use { r -> val t = r.body.string(); if (r.isSuccessful) parseObj(t) else throw errorOf(r.code, t) }
    }

    suspend fun forgot(found: Found, email: String) { post(found, "/auth/forgot-password", jo("email" to email.trim())) }

    /** Loads the user and finds out what the key can do. */
    suspend fun finish() {
        val me = Api.live("/auth/me").objOrEmpty()
        val info = Api.live("/app-info").objOrEmpty()
        val (level, details) = capability(info)
        Session.signedIn(me, info, level, details)
        // A new phone looks right from the first moment. A slow server is not waited for. The sign-in page goes as soon as somebody is signed in,
        // and must not take the rest of this with it.
        withContext(NonCancellable) {
            withTimeoutOrNull(6000) { app.perigee.sync.Backup.sync(entering = true) }
            Session.enter()
            Queue.load()
            App.arrived()
        }
    }

    suspend fun capability(info: J): Pair<Access, J> {
        val fork = info["features"].let { f -> (f as? kotlinx.serialization.json.JsonArray)?.any { it.toString() == "\"dictionary\"" } == true }
        if (!Session.withKey) return (if (fork) Access.Full else Access.OldServer) to EMPTY
        return try {
            val keys = Api.live("/api-keys").let { e -> e.objects().ifEmpty { e.objOrEmpty().a("items") } }
            val mine = keys.firstOrNull { it.s("hint") == Session.keyHint.takeLast(4) } ?: EMPTY
            (if (fork) Access.Full else Access.OldServer) to mine
        } catch (e: ApiError) {
            (if (fork) Access.Limited else Access.OldServer) to EMPTY
        }
    }

    // Single sign-on, with a proof key so that a stolen answer is useless

    private const val RETURN = "bookorbit://oauth2-callback"
    private fun random(): String = Base64.encodeToString(ByteArray(48).also { SecureRandom().nextBytes(it) }, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    suspend fun startProvider(context: Context, found: Found, provider: Provider) {
        val answer = post(found, "/auth/oidc/${provider.slug}/state", EMPTY)
        val verifier = random(); val nonce = random()
        val challenge = Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        withContext(Dispatchers.IO) { Db.put("oidc", jo("verifier" to verifier, "nonce" to nonce, "state" to answer.str("state"), "url" to found.address.url, "headers" to found.address.headers, "id" to found.instanceId).toString()) }
        val url = answer.str("authorizationEndpoint").toHttpUrl().newBuilder().addQueryParameter("response_type", "code").addQueryParameter("client_id", provider.clientId).addQueryParameter("redirect_uri", RETURN).addQueryParameter("scope", provider.scopes)
            .addQueryParameter("state", answer.str("state")).addQueryParameter("nonce", nonce).addQueryParameter("code_challenge", challenge).addQueryParameter("code_challenge_method", "S256").build().toString()
        CustomTabsIntent.Builder().build().launchUrl(context, Uri.parse(url))
    }

    suspend fun finishProvider(link: Uri) {
        val saved = parseObj(Db.get("oidc"))
        Db.put("oidc", null)
        link.getQueryParameter("error")?.let { throw SignInError("The sign-in was not completed: ${link.getQueryParameter("error_description") ?: it}") }
        if (saved.isEmpty() || link.getQueryParameter("state") != saved.str("state")) throw SignInError("This sign-in has expired. Start again.")
        val found = Found(Address(saved.str("url")), saved.str("id"), true, false, emptyList())
        open(found)
        accept(post(found, "/auth/oidc/callback", jo("code" to link.getQueryParameter("code"), "codeVerifier" to saved.str("verifier"), "redirectUri" to RETURN, "nonce" to saved.str("nonce"), "state" to saved.str("state"), "clientKind" to "native", "deviceLabel" to Session.deviceLabel)), true)
    }
}
