package compendium.host

import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

/**
 * The host's connection to a relay, so friends' browsers can reach a host that can't take incoming
 * connections. Reconnects by itself and takes the same room back with its secret, so invites keep
 * working through a dropped connection.
 *
 * Every callback runs on [thread], which must be the thread that uses the [GroupHost].
 */
class RelayLink(
    /** Like wss://relay.example (no trailing /host). */
    private val relayUrl: String,
    private val hostKey: String,
    private val thread: Executor,
    private val scheduler: Scheduler,
    private val client: OkHttpClient = OkHttpClient.Builder().pingInterval(20, TimeUnit.SECONDS).build(),
    /** A room to take back, from an earlier session. */
    private var room: String? = null,
    private var secret: String? = null,
) : TableLink {
    /** Set before [start]. */
    var host: GroupHost? = null

    /** Called with the room code whenever a room is opened or taken back. */
    var onRoom: (room: String, secret: String) -> Unit = { _, _ -> }

    /** Called when the relay refuses the host for good (wrong key) or the room is lost. */
    var onError: (code: String) -> Unit = {}

    private var ws: WebSocket? = null
    private var stopped = false
    private var attempt = 0
    private val json: Json = TableJson

    fun start() {
        stopped = false
        connect()
    }

    /** Closes the room for everyone and stops reconnecting. */
    fun close() {
        stopped = true
        ws?.let {
            it.send(json.encodeToString(ToRelay.serializer(), ToRelay.Close))
            it.close(1000, "Room closed")
        }
        ws = null
    }

    override fun send(conn: String, frame: HostFrame) {
        val msg = json.encodeToJsonElement(HostFrame.serializer(), frame)
        ws?.send(json.encodeToString(ToRelay.serializer(), ToRelay.To(conn, msg)))
    }

    override fun drop(conn: String) {
        ws?.send(json.encodeToString(ToRelay.serializer(), ToRelay.Drop(conn)))
    }

    private fun connect() {
        val url = relayUrl.trimEnd('/') + "/host"
        val request = Request.Builder().url(url.replaceFirst("wss://", "https://").replaceFirst("ws://", "http://")).build()
        ws = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(json.encodeToString(ToRelay.serializer(), ToRelay.Open(key = hostKey, room = room, secret = secret)))
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val msg = runCatching { json.decodeFromString(FromRelay.serializer(), text) }.getOrNull() ?: return
                thread.execute { if (webSocket === ws) handle(msg) }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                lost(webSocket)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = lost(webSocket)
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = lost(webSocket)
        })
    }

    private fun handle(msg: FromRelay) {
        val h = host
        when (msg) {
            is FromRelay.Opened -> {
                attempt = 0
                val reclaimed = room == msg.room
                room = msg.room
                secret = msg.secret
                onRoom(msg.room, msg.secret)
                if (!reclaimed) h?.onLinkDown()
                for (c in msg.conns) h?.onConn(c, true)
            }
            is FromRelay.Conn -> h?.onConn(msg.conn, msg.open)
            is FromRelay.From -> h?.onFrame(msg.conn, msg.msg)
            is FromRelay.Error -> when (msg.code) {
                "bad_key", "version" -> {
                    stopped = true
                    onError(msg.code)
                }
                "bad_room" -> {
                    // The relay restarted or the room timed out: open a fresh one. Old invites stop working.
                    room = null
                    secret = null
                    onError(msg.code)
                }
                else -> Unit
            }
        }
    }

    private fun lost(webSocket: WebSocket) {
        thread.execute {
            if (webSocket !== ws) return@execute
            ws = null
            host?.onLinkDown()
            if (stopped) return@execute
            val wait = minOf(30_000L, 1000L shl minOf(attempt++, 5))
            scheduler.after(wait) { if (!stopped && ws == null) connect() }
        }
    }
}
