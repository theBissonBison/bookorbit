package app.perigee.notify

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.app.PendingIntent
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.StyleSpan
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import app.perigee.App
import app.perigee.R
import app.perigee.core.AppScope
import app.perigee.core.Bus
import app.perigee.core.Db
import app.perigee.core.Event
import app.perigee.core.Prefs
import app.perigee.core.a
import app.perigee.core.objOrEmpty
import app.perigee.core.parseObj
import app.perigee.core.sl
import app.perigee.data.Order
import app.perigee.data.Orders
import app.perigee.net.Api
import app.perigee.net.ApiError
import app.perigee.net.Session
import app.perigee.work.Net
import app.perigee.work.Notes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Tells the user about books they ordered: asks whether a download is the right one, and says when a book is there or something went wrong.
 * It hears of that from a push service ([Push]), from the live connection while the app is open, and by looking from time to time ([Rounds]).
 */
object Notify {
    private const val QUESTION = "question"
    private const val ORDER = "order"
    /** Marks a notification with the offer it is about, and with whether that was answered. */
    private const val OFFER = "app.perigee.offer"
    private const val ANSWERED = "app.perigee.answered"

    private val app get() = App.it
    private val notes get() = NotificationManagerCompat.from(app)
    private val signedIn get() = Session.state.value != Session.State.Out
    private val orders get() = Session.state.value == Session.State.In && Session.has("edition-requests") && Session.can("book_request_access")

    /** True when it is time to ask for the permission to show notifications: something was ordered, and nobody asked before. */
    val askPermission = MutableStateFlow(false)

    /** At the start of the app. The live connection only says that something about an order changed, so the rest has to be asked for. */
    fun init() {
        AppScope.launch { Bus.events.filter { it == Event.Requests }.conflate().collect { delay(900); if (orders) attempt { look() } } }
        // A server that learned to send messages or to take orders gets to know this phone at once.
        AppScope.launch { Session.info.map { it.sl("features") }.distinctUntilChanged().drop(1).collect { if (Session.state.value == Session.State.In) arrived(first = true) } }
    }

    /** The app came to the front. Nothing waits for this. */
    fun arrived(first: Boolean) {
        AppScope.launch(Dispatchers.IO) {
            if (Db.get(SINCE) == null) Db.put(SINCE, "${System.currentTimeMillis()}")
            launch { attempt { if (first || !Push.works) Push.renew() } }
            attempt { look() }
            attempt { oldRequests() }
        }
    }

    /** Something was ordered on this phone. */
    fun ordered(order: Order) {
        if (order.id <= 0) return
        askPermission.value = Build.VERSION.SDK_INT >= 33 && !Prefs.notesAsked.value && !Notes.allowed(app)
        AppScope.launch(Dispatchers.IO) {
            Memory.change { Unit to it.with(order.id, order.state) }
            order.question()?.let { ask(it) }
            Rounds.soon()
            plan(listOf(order))
        }
    }

    /** The order was answered in the app, so its question goes away at once. Without this call it goes with the next look. */
    fun answered(request: Int) { held.remove(request); notes.cancel(QUESTION, request) }

    /** The user allowed notifications or switched them on or off, so whatever waited for that happens now. */
    fun changed() { AppScope.launch(Dispatchers.IO) { launch { attempt { Push.renew() } }; attempt { look() } } }

    /** Before signing out, while the key still works. */
    suspend fun leave() = withContext(Dispatchers.IO) { Rounds.stop(); Push.leave() }

    /** After signing out nothing of the account stays, not in memory either. */
    fun forget() {
        Memory.forget(); held.clear(); askPermission.value = false
        shown().forEach { (tag, id) -> notes.cancel(tag, id) }
    }

    private suspend fun attempt(what: suspend () -> Unit) { try { what() } catch (e: CancellationException) { throw e } catch (e: Exception) { android.util.Log.d("Perigee", "notify: $e") } }

    // What arrives

    /** A message from the push service. */
    fun received(m: Message) {
        if (!signedIn) return
        when (m.about) {
            About.Offer -> m.question()?.let { ask(it) }
            About.Test -> if (Notes.allowed(app)) post(ORDER, 0, plain(Notes.OFFERS, m.title.ifBlank { headline(About.Test, null) }, m.text.ifBlank { "This is how Perigee asks before it downloads something." }, "home"))
            else -> m.request?.let { id ->
                val fresh = Memory.change { t -> t.news(id, m.about.key, sent = true).let { it to if (it) t.with(id, m.about.key) else t } }
                // A message does not say which book it became. The app asks for that when somebody taps.
                if (fresh) tell(id, m.about, m.title.ifBlank { headline(m.about, m.audio) }, m.text, if (m.about == About.Available) "ordered:$id" else "order:$id")
            }
        }
    }

    private val lock = Mutex()

    /** Asks the server what waits and what changed. Fails when there is no answer. */
    suspend fun look() = withContext(Dispatchers.IO) {
        if (!orders) return@withContext Rounds.every(null)
        lock.withLock {
            // Something may arrive while the server answers. What is newer than the question to the server is left alone.
            val before = Memory.told.states; val old = questions()
            val offered = Orders.offers()
            offered.forEach { o -> o.question()?.let { ask(it) } }
            val now = offered.mapNotNull { it.offer?.id }.toSet()
            for ((request, offer) in old) if (offer !in now && questions()[request] == offer) notes.cancel(QUESTION, request)
            held.values.filter { it.offer !in now }.forEach { held.remove(it.request, it) }

            val open = Orders.mine(open = true)
            open.forEach { settled(it, before) }
            for (id in before.filter { (id, state) -> state !in OVER && open.none { it.id == id } }.keys.take(10))
                try { settled(Orders.get(id), before) } catch (e: ApiError) { if (e.status == 404 || e.status == 403) Memory.change { Unit to it.without(id) } else throw e }
            plan(open)
        }
    }
    private fun plan(open: List<Order>) = Rounds.every(if (Prefs.noteOffers.value || Prefs.noteOrders.value) minutesUntilNextLook(open.map { it.state }, Push.works) else null)

    private fun settled(o: Order, before: Map<Int, String>) {
        val about = About.of(o.state)
        val fresh = Memory.change { t -> if (t.states[o.id] != before[o.id]) false to t else t.news(o.id, o.state) to t.with(o.id, o.state) }
        if (fresh && about != null) tell(o.id, about, headline(about, o.edition.audio), listOfNotNull(o.edition.title, o.note).joinToString(". "), if (o.book != null) "book:${o.book}" else "order:${o.id}")
    }

    /** Requests made without choosing an edition are only announced in the server's own list. */
    private suspend fun oldRequests() {
        if (!Session.can("notification_access")) return
        val items = Api.live("/notifications", "limit" to 20).objOrEmpty().let { it.a("items").ifEmpty { it.a("notifications") } }
        val (found, newest) = arrivals(items, Db.get(SEEN)?.toLongOrNull(), Db.get(SINCE)?.toLongOrNull() ?: 0)
        for (n in found) {
            val fresh = n.request == null || Memory.change { t -> t.news(n.request, About.Available.key, sent = true).let { it to if (it) t.with(n.request, About.Available.key) else t } }
            if (fresh) tell(n.request ?: -(n.title.hashCode() and 0xFFFFFF), About.Available, "A book you asked for is here", n.title, n.book?.let { "book:$it" } ?: "requests")
        }
        Db.put(SEEN, "$newest")
    }
    private const val SEEN = "noticeSeen"
    private const val SINCE = "noticeSince"

    // What is shown

    /** Once for each offer, whichever way it came. It takes the place of an older question about the same order. */
    private fun ask(q: Question): Boolean {
        if (!Prefs.noteOffers.value || !Notes.allowed(app)) return false
        if (!Memory.change { t -> t.offer(q.offer)?.let { true to it.with(q.request, "offered") } ?: (false to t) }) return false
        // Somebody who has the same question before them on the page needs no second one over it. It follows when they leave without an answer.
        if (onPage?.invoke(q.request) == true) held[q.request] = q else show(q)
        return true
    }
    /** Whether the page that asks about this order is on the screen. Set while the app is in front. */
    @Volatile var onPage: ((Int) -> Boolean)? = null
    private val held = ConcurrentHashMap<Int, Question>()
    /** The app went to the background. */
    fun left() { held.keys.toList().mapNotNull(held::remove).forEach { if (Memory.told.states[it.request] == "offered") show(it) } }

    private fun show(q: Question) {
        val more = SpannableStringBuilder().bold(q.book)
        for (f in q.lines()) { more.append("\n"); if (f.differs || f.unclear) more.bold("${f.label}: ") else more.append("${f.label}: "); more.append(f.text) }
        post(QUESTION, q.request, about(q.request, q.offer, headline(About.Offer, null), q.short()).setStyle(NotificationCompat.BigTextStyle().bigText(more))
            .addAction(button("Download it", q, Answer.ACCEPT)).addAction(button("Not this one", q, Answer.REFUSE)))
    }
    private fun SpannableStringBuilder.bold(text: String) = append(text, StyleSpan(Typeface.BOLD), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

    /**
     * "Download it" asks for an unlocked phone: it makes the server fetch something, which can't be taken back from the lock screen. "Not this one"
     * does not. It starts nothing, and all that follows is the next question.
     */
    private fun button(text: String, q: Question, what: String) = NotificationCompat.Action.Builder(0, text, PendingIntent.getBroadcast(app, "$what:${q.request}:${q.offer}".hashCode(), Answer.intent(app, what, q), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        .setAuthenticationRequired(what == Answer.ACCEPT).setSemanticAction(if (what == Answer.ACCEPT) NotificationCompat.Action.SEMANTIC_ACTION_THUMBS_UP else NotificationCompat.Action.SEMANTIC_ACTION_THUMBS_DOWN).build()

    /** A button was pressed. The buttons go away at once, so nobody presses twice. */
    fun sending(q: Question, accept: Boolean) = post(QUESTION, q.request, about(q.request, q.offer, if (accept) "Starting the download" else "Looking for another one", if (Net.connected.value) q.book else "${q.book}. Your answer is sent when there is a connection.", answered = true)
        .setProgress(0, 0, true))

    /** The server took the answer. */
    fun taken(q: Question, accept: Boolean, order: Order) {
        val told = Memory.told.states[q.request] == order.state
        val next = order.question()
        Memory.change { Unit to if (next == null) it.with(q.request, order.state) else it }
        when {
            // The next best one is often known already.
            next != null -> if (!ask(next)) replace(q, null)
            order.state in setOf("waiting", "failed", "needs_review") -> if (told) replace(q, null) else replace(q, about(q.request, null, if (accept) "The download did not start" else "Nothing else found yet", listOfNotNull(q.book, order.note).joinToString(". ")))
            accept -> replace(q, about(q.request, null, "The download has started", "${q.book}. You hear from Perigee when it is ready.").setTimeoutAfter(MOMENT))
            else -> replace(q, about(q.request, null, "Looking for another one", "${q.book}. You hear from Perigee when there is one.").setTimeoutAfter(MOMENT))
        }
    }
    private const val MOMENT = 5 * 60_000L

    /** Answered before, on another phone or in the app, or the server found a better one meanwhile. */
    fun tooLate(q: Question) = replace(q, about(q.request, null, "Already answered", q.book).setTimeoutAfter(MOMENT))
    fun notSent(q: Question, why: String) = replace(q, about(q.request, null, "Your answer did not arrive", "$why. Tap to answer in the app.").setOnlyAlertOnce(false), always = true)

    /** Quietly, and only where the answered question still stands. A newer one may have taken its place, or somebody swiped it away and has seen enough. */
    private fun replace(q: Question, with: NotificationCompat.Builder?, always: Boolean = false) {
        val here = questions(answered = true)[q.request] == q.offer
        if (here && with == null) notes.cancel(QUESTION, q.request) else if (with != null && (here || always && q.request !in questions())) post(QUESTION, q.request, with)
    }

    private fun tell(request: Int, about: About, title: String, text: String, target: String) {
        // Whatever was said about the question is history now, also "The download has started".
        if (about != About.Waiting) notes.cancel(QUESTION, request)
        if (Prefs.noteOrders.value && Notes.allowed(app)) post(ORDER, request, plain(Notes.REQUESTS, title, text, target))
    }

    private fun plain(channel: String, title: String, text: String, target: String) = NotificationCompat.Builder(app, channel).setSmallIcon(R.drawable.ic_note).setContentTitle(title).setContentText(text)
        .setStyle(NotificationCompat.BigTextStyle().bigText(text)).setAutoCancel(true).setContentIntent(Notes.open(app, target))

    /** Everything about one offer. A phone set to hide private content while it is locked only shows that something waits, not which book. */
    private fun about(request: Int, offer: String?, title: String, text: String, answered: Boolean = false) = plain(Notes.OFFERS, title, text, "order:$request").setAutoCancel(offer == null).setOnlyAlertOnce(answered || offer == null)
        .addExtras(Bundle().apply { putString(OFFER, offer); putBoolean(ANSWERED, answered) }).setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        .setPublicVersion(NotificationCompat.Builder(app, Notes.OFFERS).setSmallIcon(R.drawable.ic_note).setContentTitle(if (offer != null && !answered) "A download waits for your answer" else "Your download").build())

    @SuppressLint("MissingPermission")
    private fun post(tag: String, id: Int, note: NotificationCompat.Builder) {
        if (!Notes.allowed(app)) return
        // A message may be what starts the app for the first time after an update that brought a new channel.
        Notes.channels(app)
        val n = note.build()
        if (tag == QUESTION) latest[id] = n.extras
        notes.notify(tag, id, n)
    }
    /** What was posted last for each order. Android may still list the notification before it for a moment. */
    private val latest = ConcurrentHashMap<Int, Bundle>()

    private fun shown(): List<Pair<String, Int>> = active().filter { it.tag == QUESTION || it.tag == ORDER }.map { it.tag to it.id }
    private fun active() = runCatching { app.getSystemService(NotificationManager::class.java).activeNotifications.toList() }.getOrDefault(emptyList())
    /** The questions on the screen by order, with the offer each is about. [answered]: only those still open, only those answered, or both. */
    private fun questions(answered: Boolean? = false): Map<Int, String> = active().filter { it.tag == QUESTION }.mapNotNull { n -> (latest[n.id] ?: n.notification.extras).let { x -> x.getString(OFFER)?.takeIf { answered == null || x.getBoolean(ANSWERED) == answered }?.let { n.id to it } } }.toMap()
}

/** [Told], kept through the end of the app. */
internal object Memory {
    private const val KEY = "told"
    private var now: Told? = null
    val told: Told @Synchronized get() = now ?: Told.of(parseObj(Db.get(KEY))).also { now = it }
    /** One change at a time, so that of two messages about the same thing only one is the first. */
    @Synchronized fun <T> change(how: (Told) -> Pair<T, Told>): T {
        val old = told; val (answer, new) = how(old)
        if (new !== old) { now = new; Db.put(KEY, new.json().toString()) }
        return answer
    }
    @Synchronized fun forget() { now = null }
}
