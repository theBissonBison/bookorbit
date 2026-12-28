package app.perigee.notify

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.perigee.App
import app.perigee.core.AppScope
import app.perigee.core.Db
import app.perigee.core.EMPTY
import app.perigee.core.J
import app.perigee.core.Prefs
import app.perigee.core.b
import app.perigee.core.int
import app.perigee.core.jo
import app.perigee.core.long
import app.perigee.core.objOrEmpty
import app.perigee.core.parseObj
import app.perigee.core.s
import app.perigee.core.sl
import app.perigee.core.str
import app.perigee.core.with
import app.perigee.core.without
import app.perigee.net.Api
import app.perigee.net.ApiError
import app.perigee.net.Session
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.unifiedpush.android.connector.FailedReason
import org.unifiedpush.android.connector.INSTANCE_DEFAULT
import org.unifiedpush.android.connector.PushService
import org.unifiedpush.android.connector.UnifiedPush
import org.unifiedpush.android.connector.data.PushEndpoint
import org.unifiedpush.android.connector.data.PushMessage
import org.unifiedpush.android.connector.data.ResolvedDistributor
import java.util.concurrent.TimeUnit

/**
 * The arrangement by which the server can reach this phone: a push service on the phone hands out an address, and the server is told that address
 * and a key to encrypt for. The push service is Google's, spoken to without any of Google's code, or an app such as ntfy that somebody installed for it.
 *
 * Only the server that somebody signed in to learns the address, and only while they are signed in.
 */
object Push {
    /** Chosen in the settings: no push service, the phone looks by itself. */
    const val NONE = "none"
    private const val KEY = "push"
    private const val JOB = "push"
    private const val DAY = 86_400_000L
    private val SHAPE = Regex("^[A-Za-z0-9_-]{87}$")

    /**
     * What was arranged, as JSON: "by" the push service, "key" the server's, "url", "p256dh" and "auth" from the push service, "old" an address that was
     * replaced, "at" when the server was told, "down" while the push service has trouble, "tries" and "refused" push services that did not work.
     */
    private var saved: J
        get() = parseObj(Db.get(KEY))
        set(v) { Db.put(KEY, if (v.isEmpty()) null else v.toString()); state.value = v }
    private val state = MutableStateFlow(EMPTY)
    /** For the settings. Empty when nothing is arranged. */
    val now: MutableStateFlow<J> get() = state.also { if (it.value.isEmpty()) it.value = saved }

    /** Whether the server can reach this phone. */
    val works: Boolean get() = works(saved)
    fun works(j: J): Boolean = j.s("url") != null && j.long("at") > 0 && !j.b("down")
    private val wanted get() = Prefs.pushBy.value != NONE && (Prefs.noteOffers.value || Prefs.noteOrders.value)

    private val lock = Mutex()

    /** Brings everything in order: asks the server for its key, chooses a push service, registers there. The address arrives in [address]. */
    suspend fun renew() = withContext(Dispatchers.IO) {
        lock.withLock {
            if (Session.state.value != Session.State.In) return@withLock
            val old = saved
            if (!wanted || !Session.has("push")) { if (old.isNotEmpty()) end(); return@withLock }
            val by = pickService(services(), App.it.packageName, Prefs.pushBy.value, (UnifiedPush.resolveDefaultDistributor(App.it) as? ResolvedDistributor.Found)?.packageName, old.sl("refused").toSet())
            if (by == null) { if (old.isNotEmpty()) end(); return@withLock }
            val key = Api.live("/push/key").objOrEmpty().str("publicKey").trimEnd('=')
            if (!SHAPE.matches(key)) return@withLock
            if (old.s("by") != by || old.s("key") != key) {
                // Another push service, or a server that got new keys: what was arranged before is worth nothing any more.
                UnifiedPush.unregister(App.it)
                saved = jo("by" to by, "key" to key, "old" to (old.s("url") ?: old.s("old")), "refused" to old.sl("refused"), "tries" to old.int("tries"))
            }
            UnifiedPush.saveDistributor(App.it, by)
            UnifiedPush.register(App.it, messageForDistributor = "Perigee", vapid = key)
            send()
        }
    }

    /** Tells the server the address when it is new, and once a day in case the server lost it. */
    private suspend fun send(again: Boolean = false) {
        val p = saved; val url = p.s("url") ?: return
        if (!again && p.long("at").let { it > 0 && System.currentTimeMillis() - it in 0..DAY }) return
        try {
            Api.put("/push/devices", jo("endpoint" to url, "p256dh" to p.str("p256dh"), "auth" to p.str("auth"), "label" to Session.deviceLabel))
        } catch (e: ApiError) {
            // The server only sends to public addresses. A push service at home may have another kind.
            if (e.status in setOf(400, 422)) refuse(p.str("by")) else throw e
            return
        }
        saved = saved.without("old", "tries", "down").with("at" to System.currentTimeMillis())
        p.s("old")?.takeIf { it != url }?.let { forget(it) }
    }
    private suspend fun forget(url: String) { try { Api.delete("/push/devices", jo("endpoint" to url)) } catch (e: CancellationException) { throw e } catch (_: Exception) { } }

    /** Ends the arrangement. When the server can't be told, the address is dead all the same, and the server drops it with the next message. */
    private suspend fun end() {
        val url = saved.let { it.s("url") ?: it.s("old") }
        saved = EMPTY
        runCatching { UnifiedPush.unregister(App.it) }
        if (url != null) withTimeoutOrNull(4000) { forget(url) }
    }
    /** Signing out waits for nothing longer than a moment. */
    suspend fun leave() = withContext(Dispatchers.IO) {
        val mine = withTimeoutOrNull(2000) { lock.lock(); true } == true
        try { if (saved.isNotEmpty()) end() } finally { if (mine) lock.unlock() }
    }

    /** A push service that can't be used. Somebody who chose it keeps it. Otherwise the next one gets its turn. */
    private fun refuse(by: String) {
        val p = saved
        saved = jo("by" to by, "key" to p.s("key"), "old" to p.s("old"), "refused" to (p.sl("refused") + by).distinct(), "tries" to p.int("tries"))
        if (Prefs.pushBy.value.isEmpty()) later()
    }

    /** Tries again in a minute, then in ten, then in an hour. After that the next start of the app does. */
    private fun later() {
        val tries = saved.int("tries"); val minutes = listOf(1L, 10L, 60L).getOrNull(tries) ?: return
        saved = saved.with("tries" to tries + 1)
        job(minutes)
    }
    private fun job(minutes: Long) = WorkManager.getInstance(App.it).enqueueUniqueWork(JOB, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<PushWorker>().setInitialDelay(minutes, TimeUnit.MINUTES).setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED)).build())
    internal fun stopTrying(manager: WorkManager) { manager.cancelUniqueWork(JOB) }

    // From the push service

    private fun act(what: suspend () -> Unit) { AppScope.launch(Dispatchers.IO) { if (Session.state.value != Session.State.Out && saved.s("by") != null) lock.withLock { what() } } }

    internal fun address(e: PushEndpoint) = act {
        val keys = e.pubKeySet ?: return@act; val p = saved
        val same = p.s("url") == e.url && p.s("p256dh") == keys.pubKey && p.s("auth") == keys.auth
        if (!same) saved = p.without("at").with("url" to e.url, "p256dh" to keys.pubKey, "auth" to keys.auth, "old" to (p.s("url")?.takeIf { it != e.url } ?: p.s("old")))
        else if (p.b("down")) saved = p.without("down", "at")
        try { send() } catch (x: CancellationException) { throw x } catch (_: Exception) { job(1) }
    }
    internal fun failed(why: FailedReason) = act {
        android.util.Log.i("Perigee", "push: $why from ${saved.s("by")}")
        if (why == FailedReason.ACTION_REQUIRED || why == FailedReason.VAPID_REQUIRED) refuse(saved.str("by")) else later()
    }
    /** The push service ended it, or was uninstalled. */
    internal fun ended() = act { val p = saved; saved = p.without("url", "at").with("old" to (p.s("url") ?: p.s("old"))); refuse(p.str("by")) }
    /** It has no connection of its own right now. Until it is back the phone looks by itself. */
    internal fun down() = act { saved = saved.with("down" to true); AppScope.launch { runCatching { Notify.look() } } }

    // For the settings

    fun services(): List<String> = UnifiedPush.getDistributors(App.it)
    fun name(service: String?): String = when (service) {
        null, NONE -> "Checked every 15 minutes"
        App.it.packageName -> "Google's push service"
        else -> App.it.packageManager.let { m -> runCatching { m.getApplicationLabel(m.getApplicationInfo(service, 0)).toString() }.getOrDefault(service) }
    }

    fun choose(service: String) {
        Prefs.pushBy.value = service
        AppScope.launch(Dispatchers.IO) { saved = saved.without("refused", "tries"); runCatching { renew() }.onFailure { later() }; runCatching { Notify.look() } }
    }

    /** What came of a test message, in words. */
    suspend fun test(): String = withContext(Dispatchers.IO) {
        var r = Api.post("/push/test").objOrEmpty()
        // The server knows no phone of this user. It may have been set up anew.
        if (r.int("sent") + r.int("failed") == 0 && saved.s("url") != null) { lock.withLock { send(again = true) }; r = Api.post("/push/test").objOrEmpty() }
        when { r.int("sent") > 0 -> "Sent. It should be here in a moment."; r.int("failed") > 0 -> "The push service did not take the message."; else -> "The server can't reach this phone yet. Try again in a minute." }
    }
}

/** Where the push service delivers. The library has decrypted a message before it gets here. */
class PushEvents : PushService() {
    override fun onNewEndpoint(endpoint: PushEndpoint, instance: String) { if (instance == INSTANCE_DEFAULT) Push.address(endpoint) }
    override fun onMessage(message: PushMessage, instance: String) {
        // Whatever was not encrypted for this phone does not come from the server.
        if (instance != INSTANCE_DEFAULT || !message.decrypted) return
        val m = Message.of(message.content.decodeToString())
        // A newer server may say something this version has no words for. Then it asks what happened.
        if (m != null) Notify.received(m) else AppScope.launch { runCatching { Notify.look() } }
    }
    override fun onRegistrationFailed(reason: FailedReason, instance: String) { if (instance == INSTANCE_DEFAULT) Push.failed(reason) }
    override fun onUnregistered(instance: String) { if (instance == INSTANCE_DEFAULT) Push.ended() }
    override fun onTempUnavailable(instance: String) { if (instance == INSTANCE_DEFAULT) Push.down() }
}

/** Another try at what did not work, also when the app is closed by then. */
class PushWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = try { Push.renew(); Result.success() } catch (e: CancellationException) { throw e } catch (_: Exception) { if (runAttemptCount < 5) Result.retry() else Result.failure() }
}
