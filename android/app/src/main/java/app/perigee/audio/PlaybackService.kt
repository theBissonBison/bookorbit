package app.perigee.audio

import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Bundle
import android.view.KeyEvent
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.IntentCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import androidx.media3.session.listChanged
import app.perigee.MainActivity
import app.perigee.R
import app.perigee.core.AppScope
import app.perigee.core.Bus
import app.perigee.core.Event
import app.perigee.core.Prefs
import app.perigee.data.Book
import app.perigee.data.Books
import app.perigee.net.Session
import app.perigee.speech.Speech
import app.perigee.system.CoverProvider
import app.perigee.work.Downloads
import app.perigee.work.Notes
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.launch

/** Keeps playing with the screen off, shows the controls in the notification, and answers headphones and Android Auto. */
@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {
    private var session: MediaLibrarySession? = null
    private var shown: List<Any> = emptyList()
    private var watch: Job? = null

    override fun onCreate() {
        super.onCreate()
        it = this
        val open = PendingIntent.getActivity(this, 9, Intent(this, MainActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra("open", "player").addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        shown = state()
        // Whatever changes the books changes the car's lists.
        watch = AppScope.launch {
            launch { Session.state.drop(1).collect { changed(Shelf.ROOT, Shelf.LISTEN, Shelf.CHAPTERS, Shelf.LIBRARY, Shelf.PHONE) } }
            launch { Downloads.all.map { all -> all.values.filter { it.stored }.map { it.id } }.distinctUntilChanged().drop(1).collect { changed(Shelf.PHONE, Shelf.LISTEN) } }
            Bus.events.collect { if (it is Event.Books || it == Event.Resume) changed() }
        }
        session = MediaLibrarySession.Builder(this, wanted, Library).setBitmapLoader(androidx.media3.session.CacheBitmapLoader(Pictures(this))).setSessionActivity(open).setMediaButtonPreferences(buttons()).build()
        setMediaNotificationProvider(DefaultMediaNotificationProvider.Builder(this).setChannelId(Notes.PLAYBACK).setChannelName(R.string.app_name).build().apply { setSmallIcon(R.drawable.ic_note) })
    }

    /** What the buttons depend on. */
    private fun state(): List<Any> = listOf(Prefs.skipBack.value, Prefs.skipForward.value, wanted === app.perigee.audio.Player.face, app.perigee.audio.Player.chapters.size > 1)

    /** Beside play: a small step back and forward. Outside of them the chapters. A car has room for exactly these: with one more, "next chapter" would hide behind a menu. */
    private fun buttons(): List<CommandButton> = buildList {
        add(CommandButton.Builder(backIcon()).setDisplayName("Back ${Prefs.skipBack.value} seconds").setPlayerCommand(Player.COMMAND_SEEK_BACK).setSlots(CommandButton.SLOT_BACK).build())
        add(CommandButton.Builder(forwardIcon()).setDisplayName("Forward ${Prefs.skipForward.value} seconds").setPlayerCommand(Player.COMMAND_SEEK_FORWARD).setSlots(CommandButton.SLOT_FORWARD).build())
        if (wanted !== app.perigee.audio.Player.face) return@buildList
        if (app.perigee.audio.Player.chapters.size > 1) {
            add(CommandButton.Builder(CommandButton.ICON_PREVIOUS).setDisplayName("Previous chapter").setSessionCommand(PREVIOUS).setSlots(CommandButton.SLOT_BACK_SECONDARY, CommandButton.SLOT_OVERFLOW).build())
            add(CommandButton.Builder(CommandButton.ICON_NEXT).setDisplayName("Next chapter").setSessionCommand(NEXT).setSlots(CommandButton.SLOT_FORWARD_SECONDARY, CommandButton.SLOT_OVERFLOW).build())
        }
    }
    private fun backIcon() = when (Prefs.skipBack.value) { 5 -> CommandButton.ICON_SKIP_BACK_5; 10 -> CommandButton.ICON_SKIP_BACK_10; 15 -> CommandButton.ICON_SKIP_BACK_15; 30 -> CommandButton.ICON_SKIP_BACK_30; else -> CommandButton.ICON_SKIP_BACK }
    private fun forwardIcon() = when (Prefs.skipForward.value) { 5 -> CommandButton.ICON_SKIP_FORWARD_5; 10 -> CommandButton.ICON_SKIP_FORWARD_10; 15 -> CommandButton.ICON_SKIP_FORWARD_15; 30 -> CommandButton.ICON_SKIP_FORWARD_30; else -> CommandButton.ICON_SKIP_FORWARD }

    override fun onGetSession(info: MediaSession.ControllerInfo): MediaLibrarySession? = session

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int { val result = super.onStartCommand(intent, flags, startId); newest = startId; keepPromise(intent); return result }

    private var promise: Job? = null
    private var newest = 0
    /** True while the book to go on with is looked for. */
    private var looking = false

    /**
     * "Play" on a headset starts the service with a promise to Android: a notification within seconds. The player shows one once it plays.
     * With nothing to go on with, or a book that can't be opened, nobody would, and Android ends the app for it. So one is shown then
     * as well, and the service stops.
     */
    private fun keepPromise(intent: Intent?) {
        val player = app.perigee.audio.Player
        val key = intent?.let { IntentCompat.getParcelableExtra(it, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java) }?.keyCode
        // Other buttons only start it this way when nothing is loaded.
        if (isPlaybackOngoing || promise?.isActive == true || key !in PLAY && (player.book != null || Speech.active)) return
        promise = AppScope.launch {
            var shown = false; var waited = 0; var idle = 0
            while (waited < 60_000) {
                delay(250); waited += 250
                if (it !== this@PlaybackService || isPlaybackOngoing) return@launch
                if (waited < 3000) continue
                if (!shown) { shown = true; hold() }
                // Between a book that is there and the player's own notification lies a moment.
                idle = if (looking || player.loading || Speech.loading || session?.player?.playWhenReady == true) 0 else idle + 1
                if (idle > 3) break
            }
            val empty = player.book == null && !Speech.active
            ServiceCompat.stopForeground(this@PlaybackService, if (empty) ServiceCompat.STOP_FOREGROUND_REMOVE else ServiceCompat.STOP_FOREGROUND_DETACH)
            // By number: a start that is on its way right now brings a promise of its own, and must still be answered.
            if (empty) stopSelf(newest) else triggerNotificationUpdate()
        }
    }

    /** Stands in for the player's notification, under the same number, so that one replaces the other. */
    private fun hold() {
        Notes.channels(this)
        val note = NotificationCompat.Builder(this, Notes.PLAYBACK).setSmallIcon(R.drawable.ic_note).setContentTitle(getString(R.string.app_name)).setContentText("Looking for your audiobook").setContentIntent(Notes.open(this, "home")).setSilent(true).build()
        // It is refused when nobody asked for it, and then there was no promise either.
        try { ServiceCompat.startForeground(this, DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) } catch (_: IllegalStateException) { } catch (_: SecurityException) { }
    }

    override fun onTaskRemoved(rootIntent: Intent?) { if (session?.player?.playWhenReady != true) stopSelf() }

    override fun onDestroy() {
        it = null
        watch?.cancel(); Shelf.forget()
        session?.release()
        session = null
        super.onDestroy()
    }

    companion object {
        private var it: PlaybackService? = null
        private val PLAY = setOf(KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK)
        private var wanted: Player = app.perigee.audio.Player.face
        private val PREVIOUS = SessionCommand("app.perigee.PREVIOUS_CHAPTER", Bundle.EMPTY)
        private val NEXT = SessionCommand("app.perigee.NEXT_CHAPTER", Bundle.EMPTY)
        /** The apps that asked for the lists, such as Android Auto. They may see the cover of what plays, too. */
        private val guests = mutableSetOf<String>()
        private fun showCover() { val s = it ?: return; val b = app.perigee.audio.Player.book ?: return; guests.forEach { g -> CoverProvider.allow(s, g, listOf(CoverProvider.uri(b))) } }

        /** The audiobook and the reading voice share one notification: whichever was started last owns it. */
        fun show(player: Player) {
            wanted = player
            it?.session?.let { s -> if (s.player !== player) s.player = player }
            refresh()
        }
        fun hide() { if (Speech.active) show(Speech.face) }
        /** Draws the buttons again when something about them changed. */
        fun refresh() { val s = it ?: return; val now = s.state(); if (now != s.shown) { s.shown = now; s.session?.setMediaButtonPreferences(s.buttons()) } }
        /** Another chapter or book: the lists in the car are asked for again. */
        fun moved(books: Boolean) {
            val s = it?.session ?: return
            if (books) showCover()
            s.listChanged(Shelf.CHAPTERS, app.perigee.audio.Player.chapters.size)
            if (books) s.listChanged(Shelf.LISTEN, 20)
        }
        /** Whether anybody could be looking at the lists. */
        val watched: Boolean get() = it != null
        private val due = LinkedHashSet<String>()
        private var soon: Job? = null
        /** These lists may be others now, so the car asks for them again. Several changes in a moment count as one. */
        fun changed(vararg lists: String = arrayOf(Shelf.LISTEN, Shelf.LIBRARY, "authors", "series")) {
            due += lists
            if (soon?.isActive != true) soon = AppScope.launch { delay(400); val now = due.toList(); due.clear(); it?.session?.let { s -> now.forEach { l -> s.listChanged(l, 20) } } }
        }
        /** Says something on the car's screen, where the app's own messages can't be seen. */
        fun tell(message: String) { it?.session?.sendError(SessionError(SessionError.ERROR_IO, message)) }
    }

    private object Library : MediaLibrarySession.Callback {
        /** The app's own buttons go to everyone who may steer the player: the notification, the headphones and the car. */
        override fun onConnectAsync(session: MediaSession, controller: MediaSession.ControllerInfo): ListenableFuture<MediaSession.ConnectionResult> {
            val result = MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
            if (controller.isTrusted) result.setAvailableSessionCommands(MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon().add(PREVIOUS).add(NEXT).build())
            return Futures.immediateFuture(result.build())
        }

        override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo, command: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
            val p = app.perigee.audio.Player
            when (command) {
                PREVIOUS -> p.previousChapter()
                NEXT -> p.nextChapter()
                else -> return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        private fun signedOut() = SessionError(SessionError.ERROR_SESSION_AUTHENTICATION_EXPIRED, "Open Perigee on your phone and sign in")
        private fun list(browser: MediaSession.ControllerInfo, items: List<MediaItem>, page: Int, size: Int, params: LibraryParams?): LibraryResult<ImmutableList<MediaItem>> {
            val from = (page.toLong() * size).coerceIn(0, items.size.toLong()).toInt(); val part = items.subList(from, (from + size.toLong()).coerceAtMost(items.size.toLong()).toInt())
            it?.let { s -> CoverProvider.allow(s, browser.packageName, part.mapNotNull { i -> i.mediaMetadata.artworkUri?.takeIf { u -> u.scheme == "content" } }) }
            return LibraryResult.ofItemList(part, params)
        }

        override fun onGetLibraryRoot(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, params: LibraryParams?): ListenableFuture<LibraryResult<MediaItem>> {
            if (guests.add(browser.packageName)) showCover()
            // The library is asked for while the driver still looks at the first list. Android itself only wants to know what was played last.
            if (params?.isRecent != true && browser.packageName != it?.packageName && Session.state.value == Session.State.In) AppScope.launch { delay(1500); Shelf.children(Shelf.LIBRARY) }
            return Futures.immediateFuture(LibraryResult.ofItem(Shelf.list(Shelf.ROOT)!!, params))
        }

        override fun onGetChildren(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String, page: Int, pageSize: Int, params: LibraryParams?): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = AppScope.future {
            if (Session.state.value != Session.State.In) LibraryResult.ofError(signedOut()) else list(browser, Shelf.children(parentId), page, pageSize, params)
        }

        override fun onGetItem(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, mediaId: String): ListenableFuture<LibraryResult<MediaItem>> = AppScope.future {
            Shelf.list(mediaId)?.let { return@future LibraryResult.ofItem(it, null) }
            mediaId.removePrefix("book:").toIntOrNull()?.let { id -> runCatching { LibraryResult.ofItem(Shelf.book(Book.of(Books.detail(id))), null) }.getOrNull() } ?: LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
        }

        override fun onSearch(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, params: LibraryParams?): ListenableFuture<LibraryResult<Void>> = AppScope.future { session.notifySearchResultChanged(browser, query, Shelf.search(query).size, params); LibraryResult.ofVoid() }
        override fun onGetSearchResult(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, page: Int, pageSize: Int, params: LibraryParams?): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = AppScope.future { list(browser, Shelf.search(query).map { Shelf.book(it) }, page, pageSize, params) }

        /** A book or chapter chosen in the car, or a book asked for by voice. Asking for nothing in particular goes on with the last one. */
        override fun onAddMediaItems(session: MediaSession, controller: MediaSession.ControllerInfo, items: MutableList<MediaItem>): ListenableFuture<MutableList<MediaItem>> = AppScope.future {
            items.mapNotNull { i ->
                val said = i.requestMetadata.searchQuery?.trim().orEmpty()
                when {
                    i.mediaId.startsWith("chapter:") -> i
                    i.mediaId.startsWith("book:") -> i.mediaId.removePrefix("book:").toIntOrNull()?.takeIf { it > 0 }?.let { Shelf.row(it) }
                    said.isNotEmpty() -> Shelf.search(said).firstOrNull()?.let { Shelf.book(it) } ?: null.also { tell("No audiobook found for “$said”") }
                    else -> Shelf.last()?.let { Shelf.row(it) }
                }
            }.toMutableList()
        }

        /** "Play" from a car or a headset, however long ago the book was stopped. */
        override fun onPlaybackResumption(session: MediaSession, controller: MediaSession.ControllerInfo, isForPlayback: Boolean): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = AppScope.future {
            it?.looking = true
            val id = try { Shelf.last() } finally { it?.looking = false } ?: throw UnsupportedOperationException("Nothing to go on with")
            MediaSession.MediaItemsWithStartPosition(ImmutableList.of(Shelf.row(id)), 0, 0)
        }
    }
}
