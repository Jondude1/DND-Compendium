package compendium.host

import compendium.rules.Content
import compendium.rules.FightState
import compendium.rules.Rules
import compendium.rules.Tactics
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant

/** Records what the host sends. */
class FakeLink : TableLink {
    val sent = ArrayList<Pair<String, HostFrame>>()
    val dropped = ArrayList<String>()
    override fun send(conn: String, frame: HostFrame) { sent += conn to frame }
    override fun drop(conn: String) { dropped += conn }
    inline fun <reified T : HostFrame> to(conn: String): List<T> = sent.filter { it.first == conn }.map { it.second }.filterIsInstance<T>()
    inline fun <reified T : HostFrame> last(conn: String): T? = to<T>(conn).lastOrNull()
}

/** Runs scheduled tasks when the test says time has passed. */
class FakeScheduler : Scheduler {
    private val tasks = ArrayList<Triple<Long, () -> Unit, BooleanArray>>()
    private var now = 0L
    override fun after(millis: Long, task: () -> Unit): () -> Unit {
        val cancelled = BooleanArray(1)
        tasks += Triple(now + millis, task, cancelled)
        return { cancelled[0] = true }
    }
    fun advance(millis: Long) {
        now += millis
        val due = tasks.filter { it.first <= now }
        tasks.removeAll(due)
        due.filter { !it.third[0] }.forEach { it.second() }
    }
}

class Recorder : HostListener {
    val actions = ArrayList<Triple<Seat, compendium.rules.Action, Boolean>>()
    val stunts = ArrayList<Pair<Seat, String>>()
    val chats = ArrayList<String>()
    override fun onAction(seat: Seat, action: compendium.rules.Action, byTactics: Boolean) { actions += Triple(seat, action, byTactics) }
    override fun onStunt(seat: Seat, words: String) { stunts += seat to words }
    override fun onChat(from: String, text: String, ooc: Boolean) { chats += "$from: $text" }
}

val SEATS = listOf(
    Seat("seat-1", "Tamsin", "fighter"),
    Seat("seat-2", "Pip", "rogue"),
    Seat("seat-3", "Dorrin", "cleric"),
    Seat("seat-4", "Ilyra", "wizard"),
)

fun json(frame: PlayerFrame): JsonElement = TableJson.encodeToJsonElement(PlayerFrame.serializer(), frame)
fun hello(name: String, pin: String? = "4321", resume: String? = null) = json(PlayerFrame.Hello(1, name, pin, resume))

/** The watchtower fight, played by tactics until [heroId] is choosing on its own turn. */
fun fightUntilTurnOf(heroId: String, seed: Long = 7): FightState {
    var s = Content.watchtower(seed).state
    repeat(500) {
        if (s.winner == null && s.prompt == null && s.current.id == heroId) return s
        s = Rules.perform(s, Tactics.choose(s)).state
    }
    error("$heroId never got a turn")
}

fun JsonElement.type(): String = jsonObject["t"]!!.jsonPrimitive.content
fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.content

class Table(settings: HostSettings = HostSettings(), seats: List<Seat> = SEATS) {
    val link = FakeLink()
    val clock = FakeScheduler()
    val listener = Recorder()
    val host = GroupHost("Watchtower", link, seats, settings, clock, PlayerBook(rounds = 1000), { Instant.parse("2026-12-27T12:00:00Z") }, listener)

    /** Connects [conn], says hello as [name] and seats them in [seat]. */
    fun join(conn: String, name: String, seat: String? = null, pin: String = "4321"): PlayerRecord {
        host.onConn(conn, true)
        host.onFrame(conn, hello(name, pin))
        val p = host.players.all.first { it.name == name }
        if (seat != null) host.seat(p.id, seat)
        return host.players[p.id]!!
    }
}
