package app.perigee.net

import android.util.Log
import app.perigee.core.Bus
import app.perigee.core.Event
import app.perigee.core.i
import app.perigee.core.il
import app.perigee.core.parseObj
import io.socket.client.IO
import io.socket.client.Socket
import org.json.JSONObject
import java.net.URI

/**
 * Live updates over Socket.IO at /api/v1/socket.io. They only speed things up: every screen also refreshes when it opens
 * and when the app comes back.
 */
object Live {
    private val sockets = mutableListOf<Socket>()
    private var connectedTo: String? = null

    @Synchronized fun connect() {
        val address = Server.current.value ?: return
        val token = Session.socketToken() ?: return
        // Only an address that has already proved itself is given the key.
        if (Server.answers.value[address.url] != true) return
        if (connectedTo == address.url + token && sockets.isNotEmpty()) return sockets.forEach { if (!it.connected()) it.connect() }
        close()
        connectedTo = address.url + token
        val base = address.http
        val path = base.encodedPath.trimEnd('/') + "/api/v1/socket.io"
        val origin = "${base.scheme}://${base.host}:${base.port}"
        fun open(name: String, listen: Socket.() -> Unit) {
            val options = IO.Options().apply {
                this.path = path
                transports = arrayOf("websocket")
                auth = mapOf("token" to token)
                extraHeaders = address.headers.mapValues { listOf(it.value) }
                reconnectionDelay = 2_000
                reconnectionDelayMax = 60_000
            }
            runCatching {
                IO.socket(URI.create("$origin/$name"), options).apply {
                    on(Socket.EVENT_CONNECT_ERROR) { Log.d("Perigee", "live $name: ${it.firstOrNull()}") }
                    listen()
                    connect()
                    sockets += this
                }
            }.onFailure { Log.w("Perigee", "live $name", it) }
        }
        open("scan") {
            for (name in listOf("scan:books:added", "book:missing", "book:restored", "book:moved", "book:transferred", "book:merged", "book:links-changed", "cover:refreshed", "books:changed"))
                on(name) { Bus.send(Event.Books(idsOf(it))) }
            on("book:progress-changed") { Bus.send(Event.Progress(dataOf(it).i("bookId"))) }
        }
        if (Session.can("notification_access")) open("notifications") {
            for (name in listOf("notification:new", "notification:updated", "notification:refresh", "notification:unread-count", "notification:read", "notification:dismissed", "notification:all-read", "notification:cleared"))
                on(name) { Bus.send(Event.Notifications) }
        }
        if (Session.can("book_request_access")) open("book-requests") {
            on("book-requests:changed") { Bus.send(Event.Requests) }
            on("book-requests:progress") { Bus.send(Event.RequestProgress(dataOf(it))) }
        }
        if (Session.can("book_dock_access")) open("book-dock") { on("book-dock:changed") { Bus.send(Event.Docks) } }
        if (Session.full && Session.has("story-guides")) open("story-guides") {
            for (name in listOf("story-guide:changed", "story-guide:queue-changed")) on(name) { Bus.send(Event.StoryGuide(dataOf(it).i("bookId"))) }
        }
    }

    @Synchronized fun close() {
        sockets.forEach { it.off(); it.disconnect() }
        sockets.clear()
        connectedTo = null
    }

    private fun dataOf(args: Array<Any?>) = parseObj((args.firstOrNull() as? JSONObject)?.toString())
    private fun idsOf(args: Array<Any?>): Set<Int>? = dataOf(args).let { d -> (d.il("bookIds") + listOfNotNull(d.i("bookId"))).toSet().ifEmpty { null } }
}
