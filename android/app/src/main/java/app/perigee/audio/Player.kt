package app.perigee.audio

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.LoudnessEnhancer
import android.os.Build
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.perigee.core.AppScope
import app.perigee.core.Bus
import app.perigee.core.Db
import app.perigee.core.Event
import app.perigee.core.J
import app.perigee.core.Prefs
import app.perigee.core.Toasts
import app.perigee.core.a
import app.perigee.core.b
import app.perigee.core.clock
import app.perigee.core.d
import app.perigee.core.i
import app.perigee.core.instant
import app.perigee.core.int
import app.perigee.core.jo
import app.perigee.core.joSet
import app.perigee.core.l
import app.perigee.core.long
import app.perigee.core.obj
import app.perigee.core.parseObj
import app.perigee.core.s
import app.perigee.core.say
import app.perigee.core.sl
import app.perigee.core.str
import app.perigee.core.values
import app.perigee.core.with
import app.perigee.data.Book
import app.perigee.data.Books
import app.perigee.data.Marks
import app.perigee.data.Versions
import app.perigee.net.Api
import app.perigee.net.FromCache
import app.perigee.sync.Outbox
import app.perigee.sync.PlaybackSync
import app.perigee.system.Widget
import app.perigee.work.Downloads
import app.perigee.work.Ahead
import app.perigee.work.Start
import java.io.IOException
import java.time.Instant
import java.util.UUID
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

@Immutable data class Chapter(val id: String, val title: String, val start: Long, val end: Long) { val length: Long get() = end - start }
@Immutable data class Asset(val id: String, val file: Int, val start: Long, val length: Long, val format: String)

/** The end of a sleep timer: a moment in time, or a place in the book. */
sealed interface Sleep {
    data class At(val time: Long) : Sleep
    data class Place(val position: Long, val chapters: Int) : Sleep
}

/**
 * The audiobook that is loaded. The screens, the notification, the headphones and the car all steer this one object.
 * Positions are milliseconds from the start of the book, whatever number of files it has.
 */
@OptIn(UnstableApi::class)
object Player {
    private lateinit var context: Context

    var book by mutableStateOf<Book?>(null); private set
    var chapters by mutableStateOf<List<Chapter>>(emptyList()); private set
    var assets by mutableStateOf<List<Asset>>(emptyList()); private set
    var total by mutableLongStateOf(0); private set
    var position by mutableLongStateOf(0); private set
    var playing by mutableStateOf(false); private set
    var loading by mutableStateOf(false); private set
    var speed by mutableFloatStateOf(1f); private set
    var error by mutableStateOf<String?>(null); private set
    var sleep by mutableStateOf<Sleep?>(null); private set
    var sleepLeft by mutableLongStateOf(0); private set
    /** The book that starts by itself in a few seconds unless cancelled. */
    var upcoming by mutableStateOf<Book?>(null); private set
    var upcomingIn by mutableIntStateOf(0); private set
    /** Another device saved a newer place in this book. */
    var elsewhere by mutableStateOf<Long?>(null)
    val chapter: Int get() = chapters.indexOfLast { position >= it.start }.coerceAtLeast(0)
    val current: Chapter? get() = chapters.getOrNull(chapter)

    private var manifest = ""
    private var ticker: Job? = null
    private var coming: Job? = null
    private var pausedAt = 0L
    private var controller: MediaController? = null
    private var boost: Any? = null
    private var stoppedBySleep = 0L
    private var lastSleep: Sleep? = null

    // The listening session, as the server keeps it
    private var session: String? = null
    private var sessionStart = 0L
    private var sessionSeconds = 0L
    private var lastPlayTick = 0L

    val exo: ExoPlayer by lazy {
        ExoPlayer.Builder(context).setMediaSourceFactory(DefaultMediaSourceFactory(Sound.source(), LongM4b.factory))
            // A voice needs little: three quarters of a second is enough to begin with.
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(50_000, 90_000, 750, 2_000).build())
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(), true)
            .setHandleAudioBecomingNoisy(true).setWakeMode(C.WAKE_MODE_NETWORK).build().apply { addListener(Listener) }
    }
    /** What the notification and the car see: one chapter, or the whole book. */
    val face by lazy { BookFace(exo) }

    fun init(c: Context) {
        context = c.applicationContext
        AppScope.launch { Downloads.all.collect { if (!playing && !loading) toLocal() } }
        AppScope.launch { PlaybackSync.conflicts.collect { if (it.book == book?.id) toBook(it.theirs)?.let { p -> if (abs(p - position) > 60_000) elsewhere = p } } }
        val last = Prefs.lastPlayed.value
        // The mini player comes back after a restart, paused where it was. What it shows is known at once. The player behind it wakes up
        // when Home is there, or when somebody touches it.
        val id = last.int("id"); if (id <= 0) return
        opening = AppScope.launch {
            runCatching { val k = withContext(FromCache()) { look(id) }; if (book == null) { asleep = true; show(k); position = placeIn(parseObj(withContext(Dispatchers.IO) { Db.get("audio:$id") })) ?: 0; speed = speedOf(id); face.changed() } }
            withTimeoutOrNull(6000) { Start.shown.await() }; delay(1500); withTimeoutOrNull(8000) { Ahead.calm() }
            if (book == null || asleep && book?.id == id) runCatching { load(id, play = false, quiet = true) }
        }
    }
    private var opening: Job? = null
    /** Shown, but not loaded yet. */
    private var asleep = false

    private var mended: String? = null
    /** Downloaded files that could not be played, and the one of them that is being compared with the server's. */
    private val doubted = mutableSetOf<String>()
    private var doubt: String? = null
    /** The downloaded copy of a file. One that has changed or gone since is fetched again meanwhile. */
    private suspend fun stored(book: Int, a: Asset): java.io.File? = if (a.id == doubt) null else withContext(Dispatchers.IO) { Downloads.file(book, a.file) } ?: run { Downloads.spoiled(book, a.file); null }

    private object Listener : androidx.media3.common.Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            // Between the stream and the file on the phone nothing is paused.
            if (changing && !isPlaying) return
            changing = false; playing = isPlaying
            if (isPlaying) { started(); tick() } else { paused(); ticker?.cancel(); toLocal() }
            face.changed()
            Widget.update(context)
        }
        override fun onPlaybackStateChanged(state: Int) {
            feel()
            if (changing) {
                if (state != androidx.media3.common.Player.STATE_READY) return
                // Somebody pressed pause in that very moment.
                if (!exo.playWhenReady) { changing = false; playing = false; ticker?.cancel(); paused() }
            }
            loading = state == androidx.media3.common.Player.STATE_BUFFERING
            if (state == androidx.media3.common.Player.STATE_READY && streams()) doubt?.let { d -> val b = book; val a = assets.find { it.id == d }; if (b != null && a != null) AppScope.launch { Downloads.spoiled(b.id, a.file); doubt = null } }
            if (state == androidx.media3.common.Player.STATE_ENDED) ended()
            face.changed()
        }
        override fun onIsLoadingChanged(isLoading: Boolean) = feel()
        override fun onPlayerError(e: PlaybackException) {
            if (changing) { changing = false; playing = false; ticker?.cancel() }
            feel()
            // The downloaded copy was removed while it was in use. The server still has the book.
            val stored = exo.currentMediaItem?.localConfiguration?.uri?.takeIf { it.scheme == "file" }?.path
            if (stored != null && !java.io.File(stored).exists()) return reload()
            // The downloaded copy can't be played. If the server's can, the copy is damaged.
            if (stored != null && e.errorCode < 5000 && !Api.offline.value && doubted.add(exo.currentMediaItem!!.mediaId)) { doubt = exo.currentMediaItem!!.mediaId; return reload() }
            // What was kept may have gone bad. It is thrown away once, and fetched again.
            val item = exo.currentMediaItem
            if (e.errorCode in 3000..4999 && item != null && item.mediaId != mended && Sound.forget(item)) { mended = item.mediaId; val on = exo.playWhenReady; exo.prepare(); exo.playWhenReady = on; return }
            error = if (stored != null && Api.offline.value) "The download of this book is damaged. It is fetched again once there is a connection." else if (stored == null && (Api.offline.value || e.errorCode in 2000..2999)) "Can't reach the server. Download the book to listen without a connection." else "This file can't be played"
            Toasts.show(error!!)
            PlaybackService.tell(error!!)
            face.changed()
        }
        override fun onPositionDiscontinuity(a: androidx.media3.common.Player.PositionInfo, b: androidx.media3.common.Player.PositionInfo, reason: Int) { read(); face.changed() }
        override fun onAudioSessionIdChanged(id: Int) = applyBoost()
    }

    /** Whether the player itself wants more from the server right now. Everything that can wait stands back until it has enough. */
    @Volatile var hungry = false; private set
    private fun feel() { hungry = streams() && (exo.isLoading || exo.playbackState == androidx.media3.common.Player.STATE_BUFFERING) }
    private fun streams() = exo.currentMediaItem?.localConfiguration?.uri?.scheme.let { it != null && it != "file" }

    /** True while one source of the same sound is exchanged for another. */
    private var changing = false
    private var change: Job? = null
    /** From the stream to the downloaded copy, once it is whole. Done where nobody hears it: at a pause, or when a chapter begins. */
    private fun toLocal() { val b = book ?: return; if (!asleep && !choosing && streams() && Downloads.of(b.id)?.stored == true) reload() }
    private fun reload() {
        val b = book ?: return; val list = assets; if (change?.isActive == true) return
        change = AppScope.launch {
            val files = withContext(Dispatchers.IO) { list.map { stored(b.id, it) } }
            if (book?.id != b.id || assets !== list || exo.mediaItemCount != list.size) return@launch
            val items = list.mapIndexed { i, a -> Sound.item(b.id, a, manifest, files[i]) }
            if (items.map { it.localConfiguration?.uri } == List(exo.mediaItemCount) { exo.getMediaItemAt(it).localConfiguration?.uri }) return@launch
            val index = exo.currentMediaItemIndex; val at = exo.currentPosition; val on = exo.playWhenReady
            changing = exo.isPlaying
            exo.setMediaItems(items, index, at); exo.prepare(); exo.playWhenReady = on
        }
    }

    private fun read() {
        val i = exo.currentMediaItemIndex
        position = ((assets.getOrNull(i)?.start ?: 0) + exo.currentPosition).coerceIn(0, total.coerceAtLeast(0))
    }

    /** Loads a book at the newest known place. */
    fun open(id: Int, play: Boolean = true, at: Long? = null): Job {
        val before = opening
        return AppScope.launch {
            before?.cancelAndJoin()
            try {
                if (book?.id == id && !asleep) { if (at != null) seek(at, "jump"); if (play) resume() }
                else load(id, play, at)
            } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e.say(); loading = false; Toasts.show(e.say()); PlaybackService.tell(e.say()) }
        }.also { opening = it }
    }

    private var choices = 0
    /** A book was chosen in the car and is on its way. */
    var choosing = false; private set
    var playChosen = false; private set
    /** Chosen in the car or by voice. The book before stops at once, and "play" waits until the chosen one is there. */
    fun choose(id: Int, chapter: Int? = null): Job {
        val mine = ++choices
        choosing = true; playChosen = false
        if (book?.id != id) exo.pause()
        return AppScope.launch {
            try { open(id, play = false).join(); if (mine == choices && book?.id == id && chapter != null) chapters.getOrNull(chapter)?.let { pausedAt = 0; seek(it.start) } }
            finally { if (mine == choices) { choosing = false; if (playChosen && book?.id == id) resume(); face.changed() } }
        }
    }
    /** The chapters of a book that is not loaded. */
    suspend fun chaptersOf(id: Int): List<Chapter> = look(id).chapters

    private suspend fun load(id: Int, play: Boolean, at: Long? = null, quiet: Boolean = false) {
        cancelUpcoming()
        if (book != null && book?.id != id) close(keep = true)
        loading = !quiet
        error = null
        // What the server said the last time is enough to start with. Its new answer is compared with that afterwards.
        val ask = AppScope.async { runCatching { PlaybackSync.load(id) } }
        val saved = try { withContext(FromCache()) { look(id) } } catch (_: IOException) { null }
        val k = saved ?: look(id)
        show(k)
        val b = k.book
        val mine = parseObj(withContext(Dispatchers.IO) { Db.get("audio:$id") })
        val before = try { withContext(FromCache()) { Api.obj("/audiobooks/$id/playback-state") } } catch (_: IOException) { null }
        val quick = if (at != null) null else withTimeoutOrNull(if (mine.isEmpty() && before == null) 6000 else 400) { ask.await() }
        val place = at ?: if (quick != null) newest(id, mine, quick) else placeIn(latest(mine, before)) ?: 0
        speed = speedOf(id)
        val items = k.assets.map { a -> Sound.item(id, a, k.revision, stored(id, a)) }
        val (index, offset) = locate(place)
        exo.setMediaItems(items, index, offset)
        exo.setPlaybackSpeed(speed)
        applyBoost()
        position = place
        exo.prepare()
        exo.playWhenReady = false
        asleep = false
        Prefs.lastPlayed.value = jo("id" to id); Prefs.lastHeard.value = id; app.perigee.data.used(b, true)
        // The version that is heard stands for the book. Getting the last one ready at the start of the app decides nothing.
        if (!quiet) Versions.choose(id)
        // How long ago it was stopped counts for the smart resume, also when the app was closed since.
        pausedAt = if (at != null || place <= 0) 0 else latest(mine, quick?.getOrNull() ?: before)?.let { instant(it.s("capturedAt")) }?.toEpochMilli() ?: 0
        face.changed()
        PlaybackService.moved(books = true)
        if (play) { connect(); resume() }
        loading = false
        AppScope.launch {
            if (saved != null) runCatching { look(id) }.getOrNull()?.let { fresh ->
                if (book?.id != id) return@launch
                if (fresh.revision != k.revision) { val was = position; val on = playing; opening?.join(); if (book?.id == id) load(id, on, was) } else book = fresh.book
            }
            if (at == null && quick == null) {
                val late = newest(id, mine, ask.await()); if (book?.id != id || abs(late - place) < 5000) return@launch
                // Hardly started: go there. Otherwise ask first.
                if (mine.isEmpty() && abs(position - place) < 4000) seek(late, null) else if (abs(late - position) > 60_000) elsewhere = late
            }
        }
    }

    private class Known(val book: Book, val assets: List<Asset>, val chapters: List<Chapter>, val total: Long, val revision: String)
    /** What the book is made of. */
    private suspend fun look(id: Int): Known = withContext(Dispatchers.Default) {
        val m = Api.obj("/audiobooks/$id/manifest")
        val b = runCatching { Books.detail(id) }.getOrNull()?.let(Book::of)?.let(Versions::named) ?: Book.light(id, m.obj("book").s("title"), m.obj("book").sl("authors"))
        var start = 0L
        val list = m.a("assets").sortedBy { it.int("sequence") }.map { a -> Asset(a.str("assetId"), a.int("fileId"), start, a.l("durationMs") ?: 0, a.str("format")).also { start += it.length } }
        val total = m.long("totalDurationMs").takeIf { it > 0 } ?: start
        Known(b, list, m.a("chapters").map { c -> Chapter(c.str("id"), c.str("title").ifBlank { "Chapter ${c.int("sequence") + 1}" }, c.long("startMs"), c.long("endMs")) }.ifEmpty { listOf(Chapter("0", b.title, 0, total)) }, total, m.str("revision"))
    }
    private fun show(k: Known) { total = k.total; chapters = k.chapters; assets = k.assets; manifest = k.revision; book = k.book }
    private fun speedOf(id: Int) = if (Prefs.speedPerBook.value) (Prefs.bookSpeeds.value.d("$id")?.toFloat() ?: Prefs.lastSpeed.value) else Prefs.lastSpeed.value
    private fun latest(vararg places: J?): J? = places.filterNotNull().filter { it.isNotEmpty() }.maxByOrNull { instant(it.s("capturedAt")) ?: Instant.EPOCH }
    private fun placeIn(p: J?): Long? = p?.let(::toBook)?.takeIf { it < total - 2000 }
    /** The newer of the place here and the server's. One the server once had and no longer knows was reset. */
    private fun newest(id: Int, mine: J, answer: Result<J?>): Long {
        val theirs = answer.getOrNull()
        if (mine.b("sent") && theirs == null && answer.isSuccess && !Api.offline.value) { Db.put("audio:$id", "{}"); return 0 }
        return placeIn(latest(mine, theirs)) ?: 0
    }

    private fun locate(at: Long): Pair<Int, Long> {
        val i = assets.indexOfLast { at >= it.start }.coerceAtLeast(0)
        return i to (at - (assets.getOrNull(i)?.start ?: 0)).coerceAtLeast(0)
    }
    private fun toBook(state: J): Long? = assets.firstOrNull { it.id == state.str("assetId") }?.let { it.start + state.long("positionMs") }

    /** Keeps the playback service alive, which shows the notification. */
    private fun connect() {
        if (controller != null) return
        val future = MediaController.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java))).buildAsync()
        future.addListener({ controller = runCatching { future.get() }.getOrNull() }, context.mainExecutor)
    }

    fun toggle() = if (playing || exo.playWhenReady && loading) pause() else resume()

    fun resume() {
        if (choosing) { playChosen = true; face.changed(); return }
        val b = book ?: return
        if (asleep) { open(b.id); return }
        connect()
        PlaybackService.show(face)
        app.perigee.speech.Speech.pause()
        if (exo.playbackState == androidx.media3.common.Player.STATE_IDLE) exo.prepare()
        if (exo.playbackState == androidx.media3.common.Player.STATE_ENDED || position >= total - 500) seek(0, "jump")
        if (Prefs.smartResume.value && pausedAt > 0) {
            val away = System.currentTimeMillis() - pausedAt
            val rewind = when { away < 30_000 -> 0L; away < 5 * 60_000 -> 3_000L; away < 60 * 60_000 -> 10_000L; away < 24 * 3600_000 -> 20_000L; else -> 30_000L }
            // Never back into the chapter before.
            if (rewind > 0) seek((position - rewind).coerceAtLeast(current?.start ?: 0), null)
        }
        error = null
        exo.play()
        moment("Started")
        Downloads.opened(b)
    }

    fun pause() { playChosen = false; exo.pause(); if (choosing) face.changed() }

    private fun started() {
        pausedAt = 0
        lastPlayTick = SystemClock.elapsedRealtime()
        val now = System.currentTimeMillis()
        // A short break belongs to the same sitting.
        if (session == null || now - sessionEnd > 10 * 60_000) { session = UUID.randomUUID().toString(); sessionStart = now; sessionSeconds = 0; sessionFrom = position }
        sessionEnd = now
    }
    private var sessionEnd = 0L
    private var sessionFrom = 0L

    private fun paused() {
        count()
        pausedAt = System.currentTimeMillis()
        if (book != null) { moment("Paused"); save(); record() }
    }

    private fun count() {
        if (lastPlayTick > 0) sessionSeconds += (SystemClock.elapsedRealtime() - lastPlayTick) / 1000
        lastPlayTick = if (exo.isPlaying) SystemClock.elapsedRealtime() else 0
        sessionEnd = System.currentTimeMillis()
    }

    private fun tick() {
        ticker?.cancel()
        ticker = AppScope.launch {
            var n = 0
            var before = chapter
            while (true) {
                read()
                feel()
                watchSleep()
                if (chapter != before) { before = chapter; save(); face.changed(); PlaybackService.moved(books = false); Widget.update(context); toLocal() }
                if (++n % 30 == 0) save()
                if (n % 120 == 0) { count(); record() }
                delay(500)
            }
        }
    }

    fun seek(to: Long, why: String? = "jump") {
        if (book == null) return
        if (asleep) { open(book!!.id, false, to); return }
        val target = to.coerceIn(0, (total - 300).coerceAtLeast(0))
        if (why != null && abs(target - position) > 45_000) moment("Jumped")
        val (i, offset) = locate(target)
        val before = chapter
        exo.seekTo(i, offset)
        position = target
        elsewhere = null
        save()
        face.changed()
        if (chapter != before) PlaybackService.moved(books = false)
    }
    fun skip(seconds: Int) = seek(position + (seconds * 1000L), null)
    fun back() = skip(-Prefs.skipBack.value)
    fun forward() = skip(Prefs.skipForward.value)
    fun nextChapter() { chapters.getOrNull(chapter + 1)?.let { seek(it.start) } ?: seek(total) }
    fun previousChapter() { val c = current ?: return; if (position - c.start > 4000 || chapter == 0) seek(c.start) else seek(chapters[chapter - 1].start) }

    fun changeSpeed(to: Float) {
        speed = (kotlin.math.round(to * 20) / 20).coerceIn(.5f, 4f)
        exo.setPlaybackSpeed(speed)
        Prefs.lastSpeed.value = speed
        book?.let { if (Prefs.speedPerBook.value) Prefs.bookSpeeds.value = Prefs.bookSpeeds.value.with("${it.id}" to speed) }
        face.changed()
    }

    /** Keeps the current place. */
    fun bookmark(): Boolean {
        val b = book ?: return false
        val made = Marks.bookmarkAudio(b.id, position, "${current?.title ?: b.title} - ${clock(position - (current?.start ?: 0))}", current?.id)
        Toasts.show("Bookmark added", "Undo") { Marks.deleteBookmark(b.id, made.id, true) }
        return true
    }

    private fun save() {
        val b = book ?: return
        if (assets.isEmpty()) return
        val (i, offset) = locate(position)
        val a = assets[i]
        val now = Instant.now()
        val state = jo("assetId" to a.id, "positionMs" to offset, "capturedAt" to now.toString())
        AppScope.launch(Dispatchers.IO) { Db.put("audio:${b.id}", state.with("percent" to if (total > 0) position * 100.0 / total else null, "file" to "${a.file}").toString()) }
        if (total > 0) app.perigee.work.Downloads.reached(b.id, position * 100.0 / total)
        PlaybackSync.save(b.id, a.id, if (a.length > 0) offset.coerceAtMost(a.length) else offset, manifest, now)
    }

    private fun record() {
        val b = book ?: return
        val id = session ?: return
        if (sessionSeconds < 5) return
        val file = assets.getOrNull(locate(position).first)?.file ?: return
        Outbox.add(
            "session", "POST", "/books/files/$file/sessions",
            joSet("sessionId" to id, "startedAt" to Instant.ofEpochMilli(sessionStart).toString(), "endedAt" to Instant.ofEpochMilli(sessionEnd).toString(), "durationSeconds" to sessionSeconds, "progressDelta" to if (total > 0) (position - sessionFrom) * 100.0 / total else null, "endProgress" to if (total > 0) position * 100.0 / total else null, "sessionType" to "listen", "source" to "android"),
            dedupe = "session:$id", then = Event.Progress(b.id),
        )
    }

    /** Every start, pause and jump is kept, so a place lost by accident can be found again. */
    private fun moment(kind: String) {
        val b = book ?: return
        val v = values("book" to b.id, "session" to (session ?: ""), "kind" to kind, "position" to position, "chapter" to current?.title, "at" to System.currentTimeMillis())
        AppScope.launch(Dispatchers.IO) {
            Db.it.writableDatabase.insert("moments", null, v)
            Db.it.writableDatabase.execSQL("DELETE FROM moments WHERE book = ${b.id} AND id NOT IN (SELECT id FROM moments WHERE book = ${b.id} ORDER BY id DESC LIMIT 400)")
            app.perigee.sync.Backup.note("moments:${b.id}", quietly = true)
        }
    }

    val liveFrom: Double get() = if (total > 0) sessionFrom * 100.0 / total else 0.0
    val liveSession: Pair<String, Long>? get() = session?.takeIf { playing }?.let { it to sessionStart }
    val liveSeconds: Long get() = sessionSeconds + if (lastPlayTick > 0) (SystemClock.elapsedRealtime() - lastPlayTick) / 1000 else 0

    /** Stops and removes the book from the mini player. */
    fun close(keep: Boolean = false) {
        if (book == null) return
        exo.pause()
        if (!keep) { controller?.release(); controller = null }
        exo.stop()
        exo.clearMediaItems()
        ticker?.cancel()
        cancelUpcoming()
        sleep = null
        Shake.stop()
        session = null
        val id = book!!.id
        asleep = false
        book = null
        chapters = emptyList()
        assets = emptyList()
        position = 0
        total = 0
        elsewhere = null
        error = null; changing = false
        if (!keep) Prefs.lastPlayed.reset()
        face.changed()
        PlaybackService.hide()
        Widget.update(context)
        Bus.send(Event.Progress(id))
    }

    // What plays next

    private fun ended() {
        val b = book ?: return
        position = total
        count()
        moment("Finished")
        val a = assets.lastOrNull() ?: return
        PlaybackSync.save(b.id, a.id, a.length, manifest)
        record()
        session = null
        Downloads.finished(b.id)
        Bus.send(Event.Books(setOf(b.id)))
        if (sleep is Sleep.Place) return finishSleep()
        AppScope.launch {
            val queued = Queue.items.value.firstOrNull()
            val next = queued?.let { Book.light(it.id, it.title, listOf(it.author), it.version) } ?: if (Prefs.continueSeries.value) nextInSeries(b) else null
            if (next == null) return@launch
            if (queued != null) { Queue.remove(queued.id); return@launch load(next.id, true) }
            upcoming = next
            coming = AppScope.launch {
                for (s in 8 downTo 1) { upcomingIn = s; delay(1000) }
                upcoming = null
                load(next.id, true)
            }
        }
    }

    private suspend fun nextInSeries(b: Book): Book? {
        val series = b.seriesId ?: return null
        val n = runCatching { Api.obj("/series/$series/books/${b.id}/next", "formatGroup" to "audio").obj("next") }.getOrNull() ?: return null
        val id = n.i("bookId")?.let(Versions::current) ?: return null
        return runCatching { Book.of(Books.detail(id)) }.getOrNull() ?: Book.light(id, n.s("title"))
    }
    fun cancelUpcoming() { coming?.cancel(); coming = null; upcoming = null }

    // Sleep timer

    fun sleepIn(minutes: Int) { sleep = Sleep.At(System.currentTimeMillis() + minutes * 60_000L); lastSleep = sleep; afterSleepSet() }
    fun sleepAtChapterEnd(count: Int) { chapters.getOrNull((chapter + count - 1).coerceAtMost(chapters.lastIndex))?.let { sleepAt(it.end, count) } }
    fun sleepAt(place: Long, count: Int = 1) { sleep = Sleep.Place(place, count); lastSleep = sleep; afterSleepSet() }
    private fun afterSleepSet() { exo.volume = 1f; watchSleep(); if (Prefs.shakeExtend.value) Shake.start(context) { shaken() } }
    fun sleepOff() { sleep = null; exo.volume = 1f; Shake.stop() }

    fun sleepMore() {
        when (val s = sleep) {
            is Sleep.At -> sleep = Sleep.At(s.time + 15 * 60_000)
            is Sleep.Place -> chapters.firstOrNull { it.end > s.position + 500 }?.let { sleep = Sleep.Place(it.end, s.chapters + 1) }
            null -> Unit
        }
        exo.volume = 1f
        watchSleep()
    }

    /** When it would pause, counting the speed. */
    fun timeUntil(place: Long): Long = ((place - position).coerceAtLeast(0) / speed).toLong()

    private fun watchSleep() {
        val left = when (val s = sleep) { null -> return; is Sleep.At -> s.time - System.currentTimeMillis(); is Sleep.Place -> timeUntil(s.position) }
        sleepLeft = left.coerceAtLeast(0)
        if (left <= 0) finishSleep() else if (left < 8000) exo.volume = (left / 8000f).coerceIn(.05f, 1f)
    }

    private fun finishSleep() {
        sleep = null
        exo.pause()
        exo.volume = 1f
        stoppedBySleep = System.currentTimeMillis()
        val back = Prefs.sleepRewind.value
        if (back > 0) seek(position - back * 1000L, null)
        // Shaking still works for a little while after it stopped.
        AppScope.launch { delay(120_000); if (sleep == null && !playing) Shake.stop() }
    }

    private fun shaken() {
        if (sleep != null) { sleepMore(); Toasts.show("Sleep timer extended") }
        else if (System.currentTimeMillis() - stoppedBySleep < 120_000) {
            resume()
            if (lastSleep is Sleep.Place) sleepAtChapterEnd(1) else sleepIn(15)
        }
    }

    // Voice boost

    @SuppressLint("NewApi")
    fun applyBoost() {
        val id = exo.audioSessionId
        (boost as? DynamicsProcessing)?.release()
        (boost as? LoudnessEnhancer)?.release()
        boost = null
        val strong = when (Prefs.voiceBoost.value) { "balanced" -> false; "strong" -> true; else -> return }
        if (id == C.AUDIO_SESSION_ID_UNSET) return
        boost = runCatching {
            if (Build.VERSION.SDK_INT >= 28) {
                val config = DynamicsProcessing.Config.Builder(DynamicsProcessing.VARIANT_FAVOR_TIME_RESOLUTION, 2, false, 0, true, 1, false, 0, true).build()
                DynamicsProcessing(0, id, config).apply {
                    val band = DynamicsProcessing.MbcBand(true, 20_000f, 6f, 120f, if (strong) 5f else 3f, if (strong) -42f else -34f, 8f, -70f, 1f, 0f, if (strong) 14f else 8f)
                    setMbcBandAllChannelsTo(0, band)
                    setLimiterAllChannelsTo(DynamicsProcessing.Limiter(true, true, 0, 2f, 80f, 10f, -1.5f, 0f))
                    enabled = true
                }
            } else LoudnessEnhancer(id).apply { setTargetGain(if (strong) 1200 else 600); enabled = true }
        }.getOrNull()
    }

    val line: String get() = current?.title ?: clock(position)
}
