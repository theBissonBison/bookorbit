package app.perigee.speech

import android.content.Context
import android.net.Uri
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.SilenceMediaSource
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.perigee.audio.PlaybackService
import app.perigee.core.AppScope
import app.perigee.core.Bus
import app.perigee.core.Event
import app.perigee.core.Prefs
import app.perigee.core.Toasts
import app.perigee.core.joSet
import app.perigee.core.say
import app.perigee.data.Book
import app.perigee.data.Covers
import app.perigee.net.Api
import app.perigee.sync.Outbox
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.time.Instant
import java.util.UUID

/** One sentence of a chapter. [clip] is set when the book brings its own narration. */
data class Sentence(val text: String, val paragraph: Int, val cfi: String? = null, val clip: Narration? = null)
/** A piece of the book's own narration: a sound file inside the book, and from where to where. */
data class Narration(val uri: String, val startMs: Long, val endMs: Long?, val fragment: String?)

/** What the open book can tell the reading voice. The reader provides it. */
interface Script {
    val book: Book
    val file: Int
    val chapterCount: Int
    suspend fun sentences(chapter: Int): List<Sentence>
    fun title(chapter: Int): String
    /** Shows where the voice is. A word range counts characters inside the sentence. */
    fun mark(chapter: Int, sentence: Int, from: Int?, to: Int?)
    fun unmark()
    fun percent(chapter: Int, sentence: Int, of: Int): Double
}

/** Reads a book aloud, sentence by sentence, also with the screen off. The voice has its own place, apart from the page on screen. */
@OptIn(UnstableApi::class)
object Speech {
    private lateinit var context: Context
    var script: Script? = null; private set
    var active by mutableStateOf(false); private set
    var playing by mutableStateOf(false); private set
    var loading by mutableStateOf(false); private set
    var chapter by mutableIntStateOf(0); private set
    var sentence by mutableIntStateOf(0); private set
    var count by mutableIntStateOf(0); private set
    var title by mutableStateOf(""); private set
    var speed by mutableFloatStateOf(1f); private set
    var voice by mutableStateOf<VoiceInfo?>(null); private set
    /** The book reads itself: a Read Along file. */
    var narrated by mutableStateOf(false); private set
    var stopAt by mutableStateOf<Long?>(null); private set
    var stopAtChapterEnd by mutableStateOf(false); private set
    var timeLeft by mutableLongStateOf(0); private set

    private var sentences: List<Sentence> = emptyList()
    private val clips = HashMap<Int, Clip>()
    private var filler: Job? = null
    private var ticker: Job? = null
    private var queued = -1
    private var controller: MediaController? = null
    private val folder: File get() = File(context.cacheDir, "speech").apply { mkdirs() }
    private var session = ""; private var sessionStart = 0L; private var spoken = 0L; private var tickAt = 0L

    val exo: ExoPlayer by lazy {
        ExoPlayer.Builder(context).setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(context, OkHttpDataSource.Factory(Api.http as okhttp3.Call.Factory))))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(), true).setHandleAudioBecomingNoisy(true).setWakeMode(C.WAKE_MODE_NETWORK).build().apply { addListener(Listener) }
    }
    val face by lazy { Face() }

    fun init(c: Context) { context = c.applicationContext }

    private object Listener : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying; if (isPlaying) { tickAt = SystemClock.elapsedRealtime(); tick() } else { ticker?.cancel(); add(); record() }; face.changed() }
        override fun onMediaItemTransition(item: MediaItem?, reason: Int) { item?.mediaId?.toIntOrNull()?.let { moved(it) } }
        override fun onPlaybackStateChanged(state: Int) {
            if (state == Player.STATE_ENDED && active) { if (queued >= sentences.lastIndex && sentence >= sentences.lastIndex) nextAfterEnd() else { loading = true } }
            face.changed()
        }
        override fun onPlayerError(e: PlaybackException) { Toasts.show("The voice stopped: this part could not be played"); loading = false; exo.pause(); face.changed() }
    }

    private fun moved(i: Int) {
        sentence = i
        loading = false
        script?.mark(chapter, i, null, null)
        script?.let { s -> sentences.getOrNull(i)?.cfi?.let { cfi -> if (s.file > 0 && i % 4 == 0) Outbox.add("tts", "PUT", "/tts/position/${s.file}", joSet("cfi" to cfi, "chapterIndex" to chapter), dedupe = "tts:${s.file}") } }
        // Old sound files are not needed again.
        for (k in clips.keys.filter { it < i - 3 }) clips.remove(k)?.let { if (it.file.parentFile == folder) it.file.delete() }
        fill()
        face.changed()
    }

    /** Starts at a sentence. The audiobook player makes room. */
    fun start(s: Script, chapterIndex: Int, from: Int, with: VoiceInfo?, narration: Boolean, at: Float) {
        app.perigee.audio.Player.pause()
        if (!active || script !== s) { session = UUID.randomUUID().toString(); sessionStart = System.currentTimeMillis(); begun = null; spoken = 0 }
        script = s
        voice = with
        narrated = narration
        speed = at
        active = true
        connect()
        PlaybackService.show(face)
        go(chapterIndex, from)
    }

    private fun connect() {
        if (controller != null) return
        val future = MediaController.Builder(context, SessionToken(context, android.content.ComponentName(context, PlaybackService::class.java))).buildAsync()
        future.addListener({ controller = runCatching { future.get() }.getOrNull() }, context.mainExecutor)
    }

    private fun go(chapterIndex: Int, from: Int) {
        val s = script ?: return
        filler?.cancel()
        exo.stop(); exo.clearMediaItems()
        clips.values.forEach { if (it.file.parentFile == folder) it.file.delete() }
        clips.clear()
        loading = true
        filler = AppScope.launch {
            try {
                var c = chapterIndex
                var list = s.sentences(c)
                // Skip a cover or a blank page.
                while (list.isEmpty() && c < s.chapterCount - 1) list = s.sentences(++c)
                if (list.isEmpty()) { Toasts.show("There is no text to read here"); stop(); return@launch }
                chapter = c
                sentences = list
                count = list.size
                title = s.title(c)
                sentence = if (c == chapterIndex) from.coerceIn(0, list.lastIndex) else 0
                queued = sentence - 1
                exo.setPlaybackSpeed(speed)
                exo.playWhenReady = true
                s.mark(c, sentence, null, null)
                face.changed()
                prepareAhead()
            } catch (e: CancellationException) { throw e } catch (e: Exception) { failed(e) }
        }
    }

    private fun fill() { if (filler?.isActive != true) filler = AppScope.launch { try { prepareAhead() } catch (e: CancellationException) { throw e } catch (e: Exception) { failed(e) } } }

    private fun failed(e: Exception) {
        loading = false
        if (exo.mediaItemCount == 0 || queued <= sentence) { exo.pause(); Toasts.show("Reading aloud stopped: ${e.say()}") }
    }

    /** Keeps a few sentences ready, so there is no gap between them. */
    private suspend fun prepareAhead() {
        while (queued < sentences.lastIndex && queued < sentence + 5) {
            val i = queued + 1
            val s = sentences[i]
            val pause = Prefs.paragraphPause.value
            if (i > 0 && pause > 0 && exo.mediaItemCount > 0 && sentences[i - 1].paragraph != s.paragraph)
                exo.addMediaSource(SilenceMediaSource.Factory().setDurationUs((pause * speed * 1_000_000).toLong()).createMediaSource().apply { updateMediaItem(MediaItem.Builder().setMediaId("pause").setUri(Uri.EMPTY).build()) })
            val own = s.clip
            if (own != null) exo.addMediaItem(MediaItem.Builder().setMediaId("$i").setUri(own.uri).setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionMs(own.startMs).setEndPositionMs(own.endMs ?: C.TIME_END_OF_SOURCE).build()).build())
            else {
                val clip = Voices.speak(s.text, voice ?: throw java.io.IOException("No voice was found. Install one in the phone's settings, or add a speech service on the server."), folder)
                clips[i] = clip
                exo.addMediaItem(MediaItem.Builder().setMediaId("$i").setUri(Uri.fromFile(clip.file)).build())
            }
            queued = i
            if (exo.playbackState == Player.STATE_IDLE) exo.prepare()
            // It ran out of sound while the next sentence was being made.
            if (exo.playbackState == Player.STATE_ENDED) exo.seekTo(exo.mediaItemCount - 1, 0)
        }
    }

    private fun tick() {
        ticker?.cancel()
        ticker = AppScope.launch {
            var last = -1
            var n = 0
            while (true) {
                val at = exo.currentPosition
                clips[sentence]?.words?.let { w -> val i = w.indexOfLast { it.startMs <= at }; if (i >= 0 && (i != last)) { last = i; script?.mark(chapter, sentence, w[i].from, w[i].to) } }
                if (++n % 10 == 0) { watchTimer(); if (n % 600 == 0) { add(); record() } }
                delay(50)
            }
        }
    }

    private fun nextAfterEnd() {
        val s = script ?: return
        if (stopAtChapterEnd) { stopAtChapterEnd = false; return pause() }
        if (chapter < s.chapterCount - 1) go(chapter + 1, 0) else { pause(); Toasts.show("The end of the book") }
    }

    fun toggle() = if (playing) pause() else resume()
    fun pause() { if (active) exo.pause() }
    fun resume() { if (!active) return; app.perigee.audio.Player.pause(); PlaybackService.show(face); if (exo.mediaItemCount == 0 || exo.playbackState == Player.STATE_IDLE) go(chapter, sentence) else exo.play() }
    fun jump(to: Int) { val i = to.coerceIn(0, (sentences.size - 1).coerceAtLeast(0)); val here = (0 until exo.mediaItemCount).firstOrNull { exo.getMediaItemAt(it).mediaId == "$i" }; if (here != null) { exo.seekTo(here, 0); exo.play() } else go(chapter, i) }
    fun next() { if (sentence >= sentences.lastIndex) nextChapter() else jump(sentence + 1) }
    fun previous() { if (sentence == 0 && chapter > 0) previousChapter() else jump(sentence - 1) }
    fun nextChapter() { if (chapter < (script?.chapterCount ?: 1) - 1) go(chapter + 1, 0) }
    fun previousChapter() { if (chapter > 0) go(chapter - 1, 0) }
    fun changeSpeed(v: Float) { speed = v.coerceIn(.5f, 4f); exo.setPlaybackSpeed(speed); face.changed() }
    fun change(v: VoiceInfo?, narration: Boolean) { voice = v; narrated = narration; if (active) go(chapter, sentence) }

    fun timer(minutes: Int?) { stopAt = minutes?.let { System.currentTimeMillis() + it * 60_000L }; stopAtChapterEnd = false; timeLeft = (minutes ?: 0) * 60_000L }
    fun timerChapter() { stopAt = null; stopAtChapterEnd = true }
    private fun watchTimer() { val t = stopAt ?: return; timeLeft = (t - System.currentTimeMillis()).coerceAtLeast(0); if (timeLeft == 0L) { stopAt = null; pause() } }

    private fun add() { if (tickAt > 0) spoken += (SystemClock.elapsedRealtime() - tickAt) / 1000; tickAt = if (exo.isPlaying) SystemClock.elapsedRealtime() else 0 }
    private var begun: Double? = null
    private fun record() {
        val s = script ?: return
        val now = s.percent(chapter, sentence, count); if (begun == null) begun = now
        if (spoken < 5 || s.file <= 0) return
        Outbox.add("session", "POST", "/books/files/${s.file}/sessions", joSet("sessionId" to session, "startedAt" to Instant.ofEpochMilli(sessionStart).toString(), "endedAt" to Instant.now().toString(), "durationSeconds" to spoken, "progressDelta" to now - begun!!, "endProgress" to now, "sessionType" to "tts", "source" to "android"), dedupe = "session:$session", then = Event.Progress(s.book.id))
    }

    fun stop() {
        if (!active) return
        exo.pause(); add(); record()
        filler?.cancel(); ticker?.cancel()
        exo.stop(); exo.clearMediaItems()
        script?.unmark()
        active = false; loading = false; script = null; sentences = emptyList(); stopAt = null; stopAtChapterEnd = false
        controller?.release(); controller = null
        folder.deleteRecursively()
        clips.clear()
        PlaybackService.show(app.perigee.audio.Player.face)
        Bus.send(Event.Progress(null))
        face.changed()
    }

    /** The reading voice as the notification and the headphones see it. */
    class Face : SimpleBasePlayer(Looper.getMainLooper()) {
        fun changed() = invalidateState()
        override fun getState(): State {
            val commands = Player.Commands.Builder().addAll(Player.COMMAND_PLAY_PAUSE, Player.COMMAND_STOP, Player.COMMAND_SEEK_BACK, Player.COMMAND_SEEK_FORWARD, Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SET_SPEED_AND_PITCH, Player.COMMAND_GET_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_METADATA, Player.COMMAND_GET_TIMELINE).build()
            val b = script?.book ?: return State.Builder().setAvailableCommands(commands).setPlaybackState(Player.STATE_IDLE).build()
            val meta = MediaMetadata.Builder().setTitle(title.ifBlank { b.title }).setArtist(b.title).setArtworkUri(Uri.parse(Covers.large(b))).setIsPlayable(true).build()
            return State.Builder().setAvailableCommands(commands).setPlaylist(listOf(MediaItemData.Builder("speech:$chapter").setMediaItem(MediaItem.Builder().setMediaId("speech").setMediaMetadata(meta).build()).setMediaMetadata(meta).build()))
                .setPlaybackState(Player.STATE_READY).setPlayWhenReady(exo.playWhenReady, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST).setPlaybackSuppressionReason(exo.playbackSuppressionReason).setPlaybackParameters(PlaybackParameters(speed)).build()
        }
        override fun handleSetPlayWhenReady(play: Boolean): ListenableFuture<*> { if (play) resume() else Speech.pause(); return Futures.immediateVoidFuture() }
        override fun handleStop(): ListenableFuture<*> { Speech.pause(); return Futures.immediateVoidFuture() }
        override fun handleRelease(): ListenableFuture<*> = Futures.immediateVoidFuture()
        override fun handleSetPlaybackParameters(p: PlaybackParameters): ListenableFuture<*> { changeSpeed(p.speed); return Futures.immediateVoidFuture() }
        override fun handleSeek(index: Int, positionMs: Long, command: Int): ListenableFuture<*> {
            when (command) { Player.COMMAND_SEEK_BACK, Player.COMMAND_SEEK_TO_PREVIOUS -> previous(); Player.COMMAND_SEEK_FORWARD, Player.COMMAND_SEEK_TO_NEXT -> Speech.next() }
            return Futures.immediateVoidFuture()
        }
    }
}
