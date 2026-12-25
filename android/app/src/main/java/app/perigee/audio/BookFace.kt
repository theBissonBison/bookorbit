package app.perigee.audio

import android.net.Uri
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import app.perigee.core.Prefs
import app.perigee.data.Covers
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * The audiobook as Android sees it: one item with the length of the chapter or of the book. The notification, the lock
 * screen, headphones and the car draw their progress bar from this and press its buttons.
 */
@OptIn(UnstableApi::class)
class BookFace(private val exo: ExoPlayer) : SimpleBasePlayer(Looper.getMainLooper()) {
    fun changed() = invalidateState()

    private val whole: Boolean get() = Prefs.barWholeBook.value || app.perigee.audio.Player.chapters.size < 2

    override fun getState(): State {
        val p = app.perigee.audio.Player
        val book = p.book
        val commands = Player.Commands.Builder().addAll(
            Player.COMMAND_PLAY_PAUSE, Player.COMMAND_PREPARE, Player.COMMAND_STOP, Player.COMMAND_SEEK_BACK, Player.COMMAND_SEEK_FORWARD, Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, Player.COMMAND_SET_SPEED_AND_PITCH, Player.COMMAND_GET_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_METADATA, Player.COMMAND_GET_TIMELINE, Player.COMMAND_SET_MEDIA_ITEM, Player.COMMAND_CHANGE_MEDIA_ITEMS, Player.COMMAND_RELEASE,
        ).build()
        val state = State.Builder().setAvailableCommands(commands).setSeekBackIncrementMs(Prefs.skipBack.value * 1000L).setSeekForwardIncrementMs(Prefs.skipForward.value * 1000L)
        if (book == null) return state.setPlaybackState(Player.STATE_IDLE).build()
        val chapter = p.current
        val from = if (whole) 0 else chapter?.start ?: 0
        val length = if (whole) p.total else chapter?.length ?: p.total
        val meta = MediaMetadata.Builder().setTitle(chapter?.title ?: book.title).setArtist(book.title).setAlbumTitle(book.title).setAlbumArtist(book.author).setSubtitle(book.author)
            .setArtworkUri(Uri.parse(Covers.large(book))).setIsPlayable(true).setIsBrowsable(false).setMediaType(MediaMetadata.MEDIA_TYPE_AUDIO_BOOK_CHAPTER).setTrackNumber(p.chapter + 1).setTotalTrackCount(p.chapters.size).build()
        val item = MediaItemData.Builder("${book.id}:${if (whole) "all" else p.chapter}").setMediaItem(MediaItem.Builder().setMediaId("book:${book.id}").setMediaMetadata(meta).build()).setMediaMetadata(meta)
            .setDurationUs(if (length > 0) length * 1000 else C.TIME_UNSET).setIsSeekable(true).build()
        return state.setPlaylist(listOf(item)).setCurrentMediaItemIndex(0)
            .setPlaybackState(when (exo.playbackState) { Player.STATE_IDLE -> Player.STATE_READY; Player.STATE_ENDED -> Player.STATE_READY; else -> exo.playbackState })
            .setPlayWhenReady(exo.playWhenReady && exo.playbackState != Player.STATE_ENDED, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackSuppressionReason(exo.playbackSuppressionReason).setPlaybackParameters(PlaybackParameters(p.speed))
            .setContentPositionMs((p.position - from).coerceIn(0, maxOf(length, 0))).build()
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
            else -> if (positionMs != C.TIME_UNSET) p.seek((if (whole) 0 else p.current?.start ?: 0) + positionMs)
        }
        return Futures.immediateVoidFuture()
    }

    /** A book picked in the car. */
    override fun handleSetMediaItems(items: MutableList<MediaItem>, index: Int, position: Long): ListenableFuture<*> {
        items.getOrNull(index.coerceAtLeast(0))?.mediaId?.removePrefix("book:")?.toIntOrNull()?.let { app.perigee.audio.Player.open(it) }
        return Futures.immediateVoidFuture()
    }
}
