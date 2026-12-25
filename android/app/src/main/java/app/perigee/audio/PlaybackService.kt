package app.perigee.audio

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import app.perigee.MainActivity
import app.perigee.R
import app.perigee.core.AppScope
import app.perigee.core.Prefs
import app.perigee.core.a
import app.perigee.core.int
import app.perigee.core.objects
import app.perigee.data.AUDIO
import app.perigee.data.Book
import app.perigee.data.Books
import app.perigee.data.Covers
import app.perigee.data.Sort
import app.perigee.data.rule
import app.perigee.net.Api
import app.perigee.net.Session
import app.perigee.speech.Speech
import app.perigee.work.Downloads
import app.perigee.work.Notes
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.guava.future

/** Keeps playing with the screen off, shows the controls in the notification, and answers headphones and Android Auto. */
@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {
    private var session: MediaLibrarySession? = null

    override fun onCreate() {
        super.onCreate()
        it = this
        val open = PendingIntent.getActivity(this, 9, Intent(this, MainActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra("open", "player").addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        session = MediaLibrarySession.Builder(this, wanted, Library).setBitmapLoader(androidx.media3.session.CacheBitmapLoader(Pictures(this))).setSessionActivity(open).setMediaButtonPreferences(buttons()).build()
        setMediaNotificationProvider(DefaultMediaNotificationProvider.Builder(this).setChannelId(Notes.PLAYBACK).setChannelName(R.string.app_name).build().apply { setSmallIcon(R.drawable.ic_note) })
    }

    private fun buttons(): List<CommandButton> = listOf(
        CommandButton.Builder(backIcon()).setDisplayName("Back ${Prefs.skipBack.value} seconds").setPlayerCommand(Player.COMMAND_SEEK_BACK).setSlots(CommandButton.SLOT_BACK).build(),
        CommandButton.Builder(forwardIcon()).setDisplayName("Forward ${Prefs.skipForward.value} seconds").setPlayerCommand(Player.COMMAND_SEEK_FORWARD).setSlots(CommandButton.SLOT_FORWARD).build(),
    )
    private fun backIcon() = when (Prefs.skipBack.value) { 5 -> CommandButton.ICON_SKIP_BACK_5; 10 -> CommandButton.ICON_SKIP_BACK_10; 15 -> CommandButton.ICON_SKIP_BACK_15; 30 -> CommandButton.ICON_SKIP_BACK_30; else -> CommandButton.ICON_SKIP_BACK }
    private fun forwardIcon() = when (Prefs.skipForward.value) { 5 -> CommandButton.ICON_SKIP_FORWARD_5; 10 -> CommandButton.ICON_SKIP_FORWARD_10; 15 -> CommandButton.ICON_SKIP_FORWARD_15; 30 -> CommandButton.ICON_SKIP_FORWARD_30; else -> CommandButton.ICON_SKIP_FORWARD }

    override fun onGetSession(info: MediaSession.ControllerInfo): MediaLibrarySession? = session

    override fun onTaskRemoved(rootIntent: Intent?) { if (session?.player?.playWhenReady != true) stopSelf() }

    override fun onDestroy() {
        it = null
        session?.release()
        session = null
        super.onDestroy()
    }

    companion object {
        private var it: PlaybackService? = null
        private var wanted: Player = app.perigee.audio.Player.face

        /** The audiobook and the reading voice share one notification: whichever was started last owns it. */
        fun show(player: Player) {
            wanted = player
            it?.session?.let { s -> if (s.player !== player) s.player = player; s.setMediaButtonPreferences(it!!.buttons()) }
        }
        fun hide() { if (Speech.active) show(Speech.face) }
        fun refresh() { it?.session?.setMediaButtonPreferences(it!!.buttons()) }
    }

    /** The shelves shown in the car. */
    private object Library : MediaLibrarySession.Callback {
        private fun folder(id: String, title: String) = MediaItem.Builder().setMediaId(id).setMediaMetadata(MediaMetadata.Builder().setTitle(title).setIsBrowsable(true).setIsPlayable(false).setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_AUDIO_BOOKS).build()).build()
        private fun item(b: Book) = MediaItem.Builder().setMediaId("book:${b.id}").setMediaMetadata(
            MediaMetadata.Builder().setTitle(b.title).setArtist(b.author).setArtworkUri(Uri.parse(Covers.large(b))).setIsBrowsable(false).setIsPlayable(true).setMediaType(MediaMetadata.MEDIA_TYPE_AUDIO_BOOK).build(),
        ).build()

        /** The first entries bring their cover along, because another app can't fetch it from the server. */
        private suspend fun pictured(items: List<MediaItem>): List<MediaItem> = coroutineScope {
            val pictures = it?.let(::Pictures) ?: return@coroutineScope items
            items.mapIndexed { i, x -> async(Dispatchers.IO) { val art = x.mediaMetadata.artworkUri?.takeIf { i < 20 }?.let { u -> pictures.small(u.toString()) }; x.buildUpon().setMediaMetadata(x.mediaMetadata.buildUpon().setArtworkUri(null).apply { if (art != null) setArtworkData(art, MediaMetadata.PICTURE_TYPE_FRONT_COVER) }.build()).build() } }.awaitAll()
        }

        override fun onGetLibraryRoot(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, params: LibraryParams?): ListenableFuture<LibraryResult<MediaItem>> = Futures.immediateFuture(LibraryResult.ofItem(folder("root", "Perigee"), params))

        override fun onGetChildren(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String, page: Int, pageSize: Int, params: LibraryParams?): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = AppScope.future {
            val audio = listOf(rule("format", "includesAny", AUDIO.toList()))
            val items = runCatching {
                when (parentId) {
                    "root" -> listOf(folder("continue", "Continue listening"), folder("phone", "On this phone"), folder("all", "All audiobooks"))
                    "continue" -> Api.obj("/dashboard/scrollers/continue-listening", "limit" to 50).a("books").map(Book::of).map(::item)
                    "phone" -> Downloads.all.value.values.filter { it.stored && it.audio }.map { item(it.book) }
                    "all" -> Books.page("/books/query", Books.body(page, Sort("title", "asc"), audio, size = pageSize.coerceIn(1, 100))).items.map(::item)
                    else -> emptyList()
                }
            }.getOrDefault(emptyList())
            LibraryResult.ofItemList(ImmutableList.copyOf(pictured(items)), params)
        }

        override fun onGetItem(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, mediaId: String): ListenableFuture<LibraryResult<MediaItem>> = AppScope.future {
            mediaId.removePrefix("book:").toIntOrNull()?.let { runCatching { LibraryResult.ofItem(item(Book.of(Books.detail(it))), null) }.getOrNull() } ?: LibraryResult.ofError(androidx.media3.session.SessionError.ERROR_BAD_VALUE)
        }

        override fun onSearch(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, params: LibraryParams?): ListenableFuture<LibraryResult<Void>> = AppScope.future { session.notifySearchResultChanged(browser, query, search(query).size, params); LibraryResult.ofVoid() }
        override fun onGetSearchResult(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, page: Int, pageSize: Int, params: LibraryParams?): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = AppScope.future { LibraryResult.ofItemList(ImmutableList.copyOf(search(query).map(::item)), params) }
        private suspend fun search(q: String): List<Book> = runCatching { Books.page("/books/query", Books.body(0, Sort("relevance", "desc"), listOf(rule("format", "includesAny", AUDIO.toList())), q, 30)).items }.getOrDefault(emptyList())

        /** A book chosen in the car, or asked for by voice. Asking for nothing in particular goes on with the last one. */
        override fun onAddMediaItems(session: MediaSession, controller: MediaSession.ControllerInfo, items: MutableList<MediaItem>): ListenableFuture<MutableList<MediaItem>> = AppScope.future {
            items.mapNotNull { i ->
                if (i.mediaId.startsWith("book:")) i
                else i.requestMetadata.searchQuery?.trim().orEmpty().let { q -> if (q.isNotEmpty()) search(q).firstOrNull()?.let(::item) else Prefs.lastPlayed.value.int("id").takeIf { it > 0 }?.let { MediaItem.Builder().setMediaId("book:$it").build() } }
            }.toMutableList()
        }

        /** "Play" from a headset after a restart goes on with the last book. */
        override fun onPlaybackResumption(session: MediaSession, controller: MediaSession.ControllerInfo, isForPlayback: Boolean): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val id = Prefs.lastPlayed.value.int("id")
            return if (id > 0 && Session.state.value == Session.State.In) Futures.immediateFuture(MediaSession.MediaItemsWithStartPosition(ImmutableList.of(MediaItem.Builder().setMediaId("book:$id").build()), 0, 0))
            else Futures.immediateFailedFuture(UnsupportedOperationException())
        }
    }
}
