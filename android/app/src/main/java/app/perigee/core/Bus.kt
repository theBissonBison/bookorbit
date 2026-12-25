package app.perigee.core

import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow

/** Something changed, here or on another device. Open screens listen and refresh. */
sealed interface Event {
    /** Books, covers or shelves changed. Null means "some books". */
    data class Books(val ids: Set<Int>? = null) : Event
    data class Progress(val book: Int?) : Event
    data object Shelves : Event
    data object Requests : Event
    data class RequestProgress(val data: J) : Event
    data object Notifications : Event
    data object Transfers : Event
    data object Marks : Event
    data class StoryGuide(val book: Int?) : Event
    data object Docks : Event
    /** The app came back to the front, or the connection came back. */
    data object Resume : Event
}

object Bus {
    val events = MutableSharedFlow<Event>(extraBufferCapacity = 128)
    fun send(e: Event) { events.tryEmit(e) }
}

/** A short message near the bottom of the screen. */
data class Toast(val text: String, val action: String? = null, val run: (() -> Unit)? = null)

object Toasts {
    val flow = MutableSharedFlow<Toast>(extraBufferCapacity = 8)
    fun show(text: String, action: String? = null, run: (() -> Unit)? = null) { flow.tryEmit(Toast(text, action, run)) }
}

/** For work that must outlive the screen that started it. */
val AppScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, e -> android.util.Log.w("Perigee", "background work failed", e) })
