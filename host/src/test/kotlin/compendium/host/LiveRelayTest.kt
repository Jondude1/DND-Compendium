package compendium.host

import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Plays against a real relay and website client. Runs only when LIVE_RELAY_URL and LIVE_RELAY_KEY are
 * set; see host/README.md. It writes the room code to LIVE_ROOM_FILE and waits for a player's action.
 */
class LiveRelayTest {
    @Test
    fun `a real player picks an action through a real relay`() {
        val url = System.getenv("LIVE_RELAY_URL")
        val key = System.getenv("LIVE_RELAY_KEY")
        assumeTrue(url != null && key != null, "LIVE_RELAY_URL and LIVE_RELAY_KEY are not set")
        val thread = Executors.newSingleThreadScheduledExecutor()
        val scheduler = Scheduler { ms, task -> val f = thread.schedule(task, ms, TimeUnit.MILLISECONDS); { f.cancel(false) } }
        val acted = CountDownLatch(1)
        val link = RelayLink(url!!, key!!, thread, scheduler)
        val host = GroupHost(
            "Watchtower (live check)", link, SEATS, HostSettings(autoSeat = true), scheduler,
            listener = object : HostListener {
                override fun onAction(seat: Seat, action: compendium.rules.Action, byTactics: Boolean) {
                    println("ACTION from ${seat.hero}: $action (tactics: $byTactics)")
                    acted.countDown()
                }
            },
        )
        link.host = host
        link.onRoom = { room, _ -> File(System.getenv("LIVE_ROOM_FILE") ?: "build/live-room.txt").writeText(room) }
        val fight = fightUntilTurnOf("fighter")
        thread.execute { host.showFight(fight); link.start() }
        assertTrue(acted.await(60, TimeUnit.SECONDS), "no player action arrived")
        thread.execute { link.close() }
        thread.shutdown()
    }
}
