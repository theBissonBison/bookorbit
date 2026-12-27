package app.perigee.e2e

import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.media.browse.MediaBrowser
import android.media.browse.MediaBrowser.MediaItem
import android.media.session.MediaController
import android.os.Handler
import android.os.Looper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** What a car does: it lists books and chapters, and presses the same buttons a driver sees. */
class Car {
    private val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().context; private val main = Handler(Looper.getMainLooper())
    private lateinit var browser: MediaBrowser; lateinit var control: MediaController
    init {
        val ready = CountDownLatch(1)
        main.post { browser = MediaBrowser(context, android.content.ComponentName(Phone.app, "app.perigee.audio.PlaybackService"), object : MediaBrowser.ConnectionCallback() { override fun onConnected() = ready.countDown() }, null); browser.connect() }
        check(ready.await(15, TimeUnit.SECONDS)) { "The car could not connect" }; control = MediaController(context, browser.sessionToken)
    }
    fun list(id: String = browser.root): List<MediaItem> { val got = LinkedBlockingQueue<List<MediaItem>>(); main.post { browser.subscribe(id, object : MediaBrowser.SubscriptionCallback() { override fun onChildrenLoaded(parent: String, children: MutableList<MediaItem>) { got.offer(children) } }) }; return got.poll(20, TimeUnit.SECONDS) ?: error("The car got no answer for $id") }
    /** A list that stays on the car's screen. The app may change it while nobody touches anything. */
    class Shown { @Volatile var now: List<MediaItem> = emptyList(); @Volatile var times = 0; val titles get() = now.map { it.title } }
    fun watch(id: String) = Shown().also { s -> main.post { browser.subscribe(id, object : MediaBrowser.SubscriptionCallback() { override fun onChildrenLoaded(parent: String, children: MutableList<MediaItem>) { s.now = children; s.times++ } }) } }
    fun press(name: String) { val a = buttons().firstOrNull { it.name.toString().startsWith(name) } ?: error("No button $name among ${buttons().map { it.name }}"); control.transportControls.sendCustomAction(a, null) }
    fun buttons() = control.playbackState?.customActions.orEmpty()
    val title get() = control.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
    val book get() = control.metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty()
    val at get() = control.playbackState?.let { it.position + if (it.state == 3) ((android.os.SystemClock.elapsedRealtime() - it.lastPositionUpdateTime) * it.playbackSpeed).toLong() else 0 } ?: -1
    fun picture(i: MediaItem) = i.description.iconUri?.let { u -> context.contentResolver.openInputStream(u)!!.use { BitmapFactory.decodeStream(it) } }
    /** The way a car's screen looks a picture up: by its kind and name. */
    fun icon(i: MediaItem) = i.description.iconUri!!.let { u -> val (kind, name) = u.pathSegments; context.packageManager.getResourcesForApplication(u.authority!!).getIdentifier(name, kind, u.authority) != 0 }
    fun cover() = control.metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)?.let { u -> context.contentResolver.openInputStream(android.net.Uri.parse(u))!!.use { BitmapFactory.decodeStream(it) } }
    fun close() { main.post { browser.disconnect() } }
}
fun drive(what: (Car) -> Unit) = try { Phone.trusted(true); val c = Car(); try { what(c) } finally { Phone.shell("input keyevent 127"); c.close() } } finally { Phone.trusted(false) }
val MediaItem.title get() = description.title.toString()
fun MediaItem.group() = description.extras?.getString("android.media.browse.CONTENT_STYLE_GROUP_TITLE_HINT")
