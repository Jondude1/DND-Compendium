package compendium.host

import kotlinx.serialization.json.jsonObject
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** A pretend relay: records what the host sends and lets the test speak for the relay. */
class RelayLinkTest {
    private val server = MockWebServer()
    private val thread = Executors.newSingleThreadExecutor()
    private val fromHost = LinkedBlockingQueue<String>()
    private val relaySide = LinkedBlockingQueue<WebSocket>()

    @AfterTest
    fun done() {
        thread.shutdownNow()
        server.shutdown()
    }

    private fun acceptOne() = server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) { relaySide.put(webSocket) }
        override fun onMessage(webSocket: WebSocket, text: String) { fromHost.put(text) }
    }))

    private fun next() = assertNotNull(fromHost.poll(5, TimeUnit.SECONDS), "the host sent nothing")

    @Test
    fun `opens a room, passes player frames to the host and the host's frames back`() {
        acceptOne()
        val link = RelayLink(server.url("/").toString().replace("http", "ws"), "test-key-0123456789", thread, Scheduler { _, _ -> {} })
        val rooms = LinkedBlockingQueue<String>()
        link.onRoom = { room, _ -> rooms.put(room) }
        val host = GroupHost("Watchtower", link, SEATS, scheduler = Scheduler { _, _ -> {} }, players = PlayerBook(rounds = 1000))
        link.host = host
        link.start()

        assertEquals("""{"t":"open","v":1,"key":"test-key-0123456789"}""", next())
        val relay = assertNotNull(relaySide.poll(5, TimeUnit.SECONDS))
        relay.send("""{"t":"opened","room":"ABC234","secret":"s3cret","conns":[]}""")
        assertEquals("ABC234", rooms.poll(5, TimeUnit.SECONDS))

        relay.send("""{"t":"conn","conn":"c1","open":true}""")
        relay.send("""{"t":"from","conn":"c1","msg":{"t":"ping","n":3}}""")
        assertEquals("""{"t":"to","conn":"c1","msg":{"t":"pong","n":3}}""", next())

        relay.send("""{"t":"from","conn":"c1","msg":{"t":"hello","v":1,"name":"Jess","pin":"4321"}}""")
        val welcome = TableJson.parseToJsonElement(next()).jsonObject
        assertEquals("to", welcome.str("t"))
        assertEquals("welcome", welcome["msg"]!!.jsonObject.str("t"))
    }

    @Test
    fun `takes its room back with the secret after the connection drops`() {
        acceptOne()
        acceptOne()
        val link = RelayLink(server.url("/").toString().replace("http", "ws"), "test-key-0123456789", thread, Scheduler { _, task -> task(); {} })
        link.host = GroupHost("Watchtower", link, SEATS, scheduler = Scheduler { _, _ -> {} }, players = PlayerBook(rounds = 1000))
        link.start()
        next()
        val first = assertNotNull(relaySide.poll(5, TimeUnit.SECONDS))
        first.send("""{"t":"opened","room":"ABC234","secret":"s3cret","conns":[]}""")
        Thread.sleep(200)
        first.close(1001, "going away")
        assertEquals("""{"t":"open","v":1,"key":"test-key-0123456789","room":"ABC234","secret":"s3cret"}""", next())
    }
}
