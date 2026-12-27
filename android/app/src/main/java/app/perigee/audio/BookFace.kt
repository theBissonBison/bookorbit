package app.perigee.audio

import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import app.perigee.core.Prefs
import app.perigee.core.span
import app.perigee.system.CoverProvider
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import app.perigee.data.Book

/**
 * The audiobook as Android sees it: a list of its chapters, or one item when the bar shows the whole book. The notification,
 * the lock screen, headphones and the car draw their progress bar from this and press its buttons.
 */
@OptIn(UnstableApi::class)
class BookFace(private val exo: ExoPlayer) : SimpleBasePlayer(Looper.getMainLooper()) {
    fun changed() { invalidateState(); PlaybackService.refresh() }

    private val whole: Boolean get() = Prefs.barWholeBook.value || app.perigee.audio.Player.chapters.size < 2

    override fun getState(): State {
        val p = app.perigee.audio.Player
        val book = p.book
        val commands = Player.Commands.Builder().addAll(
            Player.COMMAND_PLAY_PAUSE, Player.COMMAND_PREPARE, Player.COMMAND_STOP, Player.COMMAND_SEEK_BACK, Player.COMMAND_SEEK_FORWARD, Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_MEDIA_ITEM, Player.COMMAND_SET_SPEED_AND_PITCH, Player.COMMAND_GET_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_METADATA, Player.COMMAND_GET_TIMELINE, Player.COMMAND_SET_MEDIA_ITEM, Player.COMMAND_CHANGE_MEDIA_ITEMS, Player.COMMAND_RELEASE,
        ).build()
        val state = State.Builder().setAvailableCommands(commands).setSeekBackIncrementMs(Prefs.skipBack.value * 1000L).setSeekForwardIncrementMs(Prefs.skipForward.value * 1000L)
        // The chosen book is shown as loading from the first moment. A car gives up on a choice that shows nothing for a few seconds.
        picked?.takeIf { p.choosing && it.first != book?.id }?.let { (id, item) ->
            return state.setPlaylist(listOf(MediaItemData.Builder("picked:$id").setMediaItem(item).build())).setCurrentMediaItemIndex(0).setPlaybackState(Player.STATE_BUFFERING).setPlayWhenReady(p.playChosen, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST).setContentPositionMs(0).build()
        }
        if (book == null) return state.setPlaybackState(Player.STATE_IDLE).setPlayerError(p.error?.let { PlaybackException(it, null, PlaybackException.ERROR_CODE_IO_UNSPECIFIED) }).build()
        val chapter = p.current
        val from = if (whole) 0 else chapter?.start ?: 0
        val length = if (whole) p.total else chapter?.length ?: p.total
        return state.setPlaylist(items(book)).setCurrentMediaItemIndex(if (whole) 0 else p.chapter).setPlaylistMetadata(MediaMetadata.Builder().setTitle(book.title).build())
            .setPlaybackState(if (p.loading) Player.STATE_BUFFERING else when (exo.playbackState) { Player.STATE_IDLE -> Player.STATE_READY; Player.STATE_ENDED -> Player.STATE_READY; else -> exo.playbackState })
            // After an error the player is idle and still wants to play. To a car or a headset that would look like playing in silence.
            .setPlayWhenReady(exo.playWhenReady && exo.playbackState != Player.STATE_ENDED && (exo.playbackState != Player.STATE_IDLE || p.loading) || p.choosing && p.playChosen, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackSuppressionReason(exo.playbackSuppressionReason).setPlaybackParameters(PlaybackParameters(p.speed))
            .setContentPositionMs((p.position - from).coerceIn(0, maxOf(length, 0))).build()
    }

    private var made: Pair<List<Any?>, List<MediaItemData>> = emptyList<Any?>() to emptyList()
    /** The chapters are what the car shows as its list. They are made once for each book, as this is asked for many times a second. */
    private fun items(book: Book): List<MediaItemData> {
        val p = app.perigee.audio.Player
        val key = listOf(book.id, book.title, book.coverVersion, p.chapters, p.total, if (whole) p.chapter else -1)
        if (made.first == key) return made.second
        fun one(i: Int, length: Long): MediaItemData {
            val row = MediaMetadata.Builder().setTitle(p.chapters.getOrNull(i)?.title ?: book.title).setArtist(book.title).setAlbumTitle(book.author).setAlbumArtist(book.author).setSubtitle(book.author)
                .setIsPlayable(true).setIsBrowsable(false).setMediaType(MediaMetadata.MEDIA_TYPE_AUDIO_BOOK_CHAPTER).setTrackNumber(i + 1).setTotalTrackCount(p.chapters.size)
            // In the list of chapters the length says more than the title of the book on every row.
            val line = MediaMetadata.Builder().setTitle(p.chapters.getOrNull(i)?.title ?: book.title).setArtist(span(length)).setSubtitle(span(length)).setArtworkUri(CoverProvider.uri(book)).setIsPlayable(true).setIsBrowsable(false)
            return MediaItemData.Builder("${book.id}:${if (whole) "all" else i}").setMediaItem(MediaItem.Builder().setMediaId(if (whole) "book:${book.id}" else "chapter:${book.id}:$i").setMediaMetadata((if (whole) row else line).build()).build())
                
                .setMediaMetadata(row.setArtworkUri(CoverProvider.uri(book)).build()).setDurationUs(if (length > 0) length * 1000 else C.TIME_UNSET).setIsSeekable(true).build()
        }
        return (if (whole) listOf(one(p.chapter, p.total)) else p.chapters.mapIndexed { i, c -> one(i, c.length) }).also { made = key to it }
    }

    override fun handleSetPlayWhenReady(play: Boolean): ListenableFuture<*> { if (play) app.perigee.audio.Player.resume() else app.perigee.audio.Player.pause(); return Futures.immediateVoidFuture() }
    override fun handlePrepare(): ListenableFuture<*> = Futures.immediateVoidFuture()
    override fun handleStop(): ListenableFuture<*> { app.perigee.audio.Player.pause(); return Futures.immediateVoidFuture() }
    override fun handleRelease(): ListenableFuture<*> = Futures.immediateVoidFuture()
    override fun handleSetPlaybackParameters(p: PlaybackParameters): ListenableFuture<*> { app.perigee.audio.Player.changeSpeed(p.speed); return Futures.immediateVoidFuture() }

    override fun handleSeek(index: Int, positionMs: Long, command: Int): ListenableFuture<*> {
        val p = app.perigee.audio.Player
        when (command) {
            Player.COMMAND_SEEK_BACK -> p.back()
            Player.COMMAND_SEEK_FORWARD -> p.forward()
            Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> if (Prefs.headsetChapters.value) p.nextChapter() else p.forward()
            Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> if (Prefs.headsetChapters.value) p.previousChapter() else p.back()
            else -> { val start = if (whole) 0 else p.chapters.getOrNull(index)?.start ?: p.current?.start ?: 0; if (positionMs != C.TIME_UNSET || index != p.chapter) p.seek(start + if (positionMs == C.TIME_UNSET) 0 else positionMs) }
        }
        return Futures.immediateVoidFuture()
    }

    private var picked: Pair<Int, MediaItem>? = null
    /** A book or chapter picked in the car. */
    override fun handleSetMediaItems(items: MutableList<MediaItem>, index: Int, position: Long): ListenableFuture<*> {
        val (kind, id, chapter) = (items.getOrNull(index.coerceAtLeast(0))?.mediaId.orEmpty() + "::").split(':')
        val book = id.toIntOrNull()?.takeIf { it > 0 && (kind == "book" || kind == "chapter") } ?: return Futures.immediateVoidFuture()
        picked = book to items[index.coerceAtLeast(0)]
        app.perigee.audio.Player.choose(book, chapter.toIntOrNull())
        return Futures.immediateVoidFuture()
    }
}
