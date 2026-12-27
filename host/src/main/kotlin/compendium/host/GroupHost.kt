package compendium.host

import compendium.rules.Action
import compendium.rules.Cell
import compendium.rules.Chair
import compendium.rules.Event
import compendium.rules.FightState
import compendium.rules.Rules
import compendium.rules.Tactics
import kotlinx.serialization.json.JsonElement
import java.time.Instant
import java.util.UUID

/** A hero's place at the table. [combatant] links it to a creature in the fight, if there is one. */
data class Seat(val id: String, val hero: String, val combatant: String? = null)

/** How the table runs. */
data class HostSettings(
    /** Seconds a player has for a turn or reaction before built-in tactics choose. Null waits forever. */
    val turnSeconds: Int? = 120,
    val sharedVision: Boolean = true,
    val showAllyHp: Boolean = true,
    /** Seat new players in the next free hero without waiting for the DM. */
    val autoSeat: Boolean = false,
)

/** Where the host sends frames. The relay link implements it; tests use a fake. */
interface TableLink {
    fun send(conn: String, frame: HostFrame)
    fun drop(conn: String)
}

/** Runs one task later; the returned function cancels it. */
fun interface Scheduler {
    fun after(millis: Long, task: () -> Unit): () -> Unit
}

/** What the host tells the app. The app owns the fight and the campaign. */
interface HostListener {
    /** A player's seat chose a legal action. The app performs it with [Rules.perform] and calls [GroupHost.showFight]. */
    fun onAction(seat: Seat, action: Action, byTactics: Boolean) {}

    /** A player wants to try something; the DM (a person or the AI DM) rules on it as an [Action.Stunt]. */
    fun onStunt(seat: Seat, words: String) {}

    fun onChat(from: String, text: String, ooc: Boolean) {}

    /** Someone joined, left, was seated or removed. */
    fun onPlayersChanged() {}
}

/**
 * The host: everything about group play that isn't the rules. It checks who people are, seats them,
 * sends each player only what their hero can know, asks them for choices, and passes legal actions to
 * the app. It never changes a fight itself.
 *
 * Not thread-safe. Call it from one thread; [RelayLink] delivers its callbacks on that thread.
 */
class GroupHost(
    private val campaign: String,
    private val link: TableLink,
    seats: List<Seat>,
    private val settings: HostSettings = HostSettings(),
    private val scheduler: Scheduler,
    val players: PlayerBook = PlayerBook(),
    private val clock: () -> Instant = Instant::now,
    private val listener: HostListener = object : HostListener {},
) {
    private val views = FightViews(settings.sharedVision, settings.showAllyHp)
    private var seatList = seats
    val seats: List<Seat> get() = seatList

    /** conn -> player id, once they have said hello. */
    private val conns = LinkedHashMap<String, String?>()
    private var rev = 0L

    private var scene = SceneInfo("The table")
    private var fight: FightState? = null
    private val shared = ArrayList<LogLine>()
    private val heroLogs = HashMap<String, MutableList<LogLine>>()
    private val explored = HashMap<String, Set<Cell>>()
    private var lineNo = 0

    private class Open(
        val id: String,
        val seat: Seat,
        val frame: HostFrame.Prompt,
        val options: Map<String, Option>,
        val state: FightState?,
        val custom: ((PlayerFrame.Answer) -> Unit)?,
        var misses: Int = 0,
        var cancelTimer: () -> Unit = {},
    )

    private val open = HashMap<String, Open>() // by seat id

    /* ------------------------------------------------------------ link events */

    fun onConn(conn: String, isOpen: Boolean) {
        if (isOpen) conns[conn] = null else {
            conns.remove(conn)
            listener.onPlayersChanged()
        }
    }

    /** The link to players dropped: everyone is gone until they reconnect. */
    fun onLinkDown() {
        conns.clear()
        listener.onPlayersChanged()
    }

    fun onFrame(conn: String, raw: JsonElement) {
        if (conn !in conns) conns[conn] = null
        val frame = parsePlayerFrame(raw) ?: return
        when (frame) {
            is PlayerFrame.Ping -> link.send(conn, HostFrame.Pong(frame.n))
            is PlayerFrame.Hello -> hello(conn, frame)
            is PlayerFrame.Chat -> {
                val p = playerOn(conn) ?: return
                val line = HostFrame.Chat(p.name, frame.text, frame.ooc, clock().toString())
                for ((c, pid) in conns) if (pid != null) link.send(c, line)
                listener.onChat(p.name, frame.text, frame.ooc)
            }
            is PlayerFrame.Answer -> answer(conn, frame)
        }
    }

    /* ------------------------------------------------------------ what the app calls */

    /** Seats a player, or unseats them with null. */
    fun seat(playerId: String, seatId: String?) {
        require(seatId == null || seatList.any { it.id == seatId }) { "No seat $seatId" }
        val before = players.bySeat(seatId ?: "")
        val p = players.seat(playerId, seatId) ?: return
        if (before != null && before.id != playerId) refresh(before.id)
        refresh(p.id)
        listener.onPlayersChanged()
    }

    /** Removes a player. They can't rejoin under that name until [PlayerBook.unkick]. */
    fun kick(playerId: String) {
        val p = players.kick(playerId) ?: return
        for (c in connsOf(p.id)) {
            link.send(c, HostFrame.Denied("kicked", "The DM removed you from this table."))
            link.drop(c)
            conns.remove(c)
        }
        closePromptsFor(p.seat)
        listener.onPlayersChanged()
    }

    fun updateSeats(seats: List<Seat>) {
        seatList = seats
        for (p in players.all) if (p.seat != null && seats.none { it.id == p.seat }) players.seat(p.id, null)
        broadcast()
    }

    /** A scene outside a fight. */
    fun showScene(title: String, text: String? = null) {
        scene = SceneInfo(title.take(200), text?.take(4000))
        fight = null
        closeAllPrompts()
        broadcast()
    }

    /** A line of narration everyone sees, from the DM or the AI DM. */
    fun narrate(text: String, who: String? = null) {
        shared += LogLine(nextId(), if (who == null) "narration" else "speech", text.take(2000), who = who?.take(80))
        trim(shared)
        broadcast()
    }

    fun notice(text: String) {
        for ((c, pid) in conns) if (pid != null) link.send(c, HostFrame.Notice("info", text.take(500)))
    }

    /**
     * The fight as it stands, with the events of the last action. Sends every player their view and,
     * when a remote player's hero is choosing, asks them.
     */
    fun showFight(state: FightState, events: List<Event> = emptyList()) {
        fight = state
        for (seat in seatList) {
            val hero = seat.combatant ?: continue
            val log = heroLogs.getOrPut(seat.id) { ArrayList() }
            for (e in events) views.line(state, hero, e, nextId())?.let { log += it }
            trim(log)
        }
        // A prompt is only good for the state it was made for.
        for (o in open.values.toList()) if (o.state != null && o.state != state) close(o, null)
        broadcast()
        val deciding = state.deciding.id
        val seat = seatList.firstOrNull { it.combatant == deciding } ?: return
        if (state.winner != null || open[seat.id] != null) return
        val player = players.bySeat(seat.id) ?: return
        askFight(seat, player.id, state)
    }

    /**
     * A free-form question for one seat, such as a choice in a scene. [onAnswer] gets the answer,
     * or null if time ran out. Returns the prompt id.
     */
    fun ask(
        seatId: String,
        title: String,
        choices: List<Pair<String, String>>,
        text: String? = null,
        freeText: FreeText? = null,
        seconds: Int? = settings.turnSeconds,
        onAnswer: (PlayerFrame.Answer?) -> Unit,
    ): String {
        val seat = seatList.first { it.id == seatId }
        open[seatId]?.let { close(it, null) }
        val id = "q" + UUID.randomUUID().toString().take(8)
        val frame = HostFrame.Prompt(
            id = id,
            title = title.take(120),
            text = text?.take(2000),
            choices = choices.take(Choices.MAX).map { (cid, label) -> Choice(cid, label.take(120)) },
            freeText = freeText,
            deadline = seconds?.let { clock().plusSeconds(it.toLong()).toString() },
        )
        val o = Open(id, seat, frame, emptyMap(), null, onAnswer)
        open[seatId] = o
        if (seconds != null) o.cancelTimer = scheduler.after(seconds * 1000L) { if (open[seatId] === o) { close(o, "Time ran out."); onAnswer(null) } }
        sendToSeat(seat.id, frame)
        return id
    }

    /** Who is at the table right now, for the DM's screen. */
    fun connected(): List<PlayerRecord> = conns.values.filterNotNull().distinct().mapNotNull { players[it] }

    /* ------------------------------------------------------------ joining */

    private fun hello(conn: String, hello: PlayerFrame.Hello) {
        when (val r = players.admit(hello, clock().toEpochMilli())) {
            is Admission.Refused -> link.send(conn, HostFrame.Denied(r.reason, r.text))
            is Admission.Admitted -> {
                var p = r.player
                for (old in connsOf(p.id)) if (old != conn) {
                    link.drop(old)
                    conns.remove(old)
                }
                conns[conn] = p.id
                if (p.seat == null && settings.autoSeat) {
                    val taken = players.all.mapNotNull { it.seat }.toSet()
                    seatList.firstOrNull { it.id !in taken }?.let { p = players.seat(p.id, it.id) ?: p }
                }
                val seat = seatList.firstOrNull { it.id == p.seat }
                link.send(conn, HostFrame.Welcome(campaign = CampaignInfo(campaign.take(200)), you = You(p.id, p.name, seat?.let { SeatRef(it.id, it.hero) }), resume = r.resume))
                if (seat == null) link.send(conn, HostFrame.Waiting("The DM will seat you soon."))
                sendView(conn, p)
                open[seat?.id]?.let { link.send(conn, it.frame) }
                listener.onPlayersChanged()
                // Their hero may be the one choosing right now.
                val f = fight
                if (seat != null && f != null && open[seat.id] == null && f.winner == null && f.deciding.id == seat.combatant) askFight(seat, p.id, f)
            }
        }
    }

    /* ------------------------------------------------------------ choices */

    private fun askFight(seat: Seat, playerId: String, state: FightState) {
        val hero = seat.combatant ?: return
        val options = Choices.forHero(state, hero, views)
        if (options.isEmpty()) return
        val id = "q" + UUID.randomUUID().toString().take(8)
        val byId = LinkedHashMap<String, Option>()
        options.forEachIndexed { i, o -> byId["c${i + 1}"] = o }
        val reaction = state.prompt != null
        val canStunt = !reaction && state.turn.actions > 0
        val frame = HostFrame.Prompt(
            id = id,
            title = if (reaction) "${seat.hero}: reaction" else "${seat.hero}'s turn",
            text = if (reaction) null else "Round ${state.round}",
            choices = byId.map { (cid, o) -> Choice(cid, o.label.take(120), o.detail?.take(500), o.cells?.map { listOf(it.x, it.y) }) },
            freeText = if (canStunt) FreeText("Try something…", 300) else null,
            deadline = settings.turnSeconds?.let { clock().plusSeconds(it.toLong()).toString() },
        )
        val o = Open(id, seat, frame, byId, state, null)
        open[seat.id] = o
        settings.turnSeconds?.let { secs ->
            o.cancelTimer = scheduler.after(secs * 1000L) { if (open[seat.id] === o) timeUp(o) }
        }
        for (c in connsOf(playerId)) link.send(c, frame)
    }

    private fun answer(conn: String, a: PlayerFrame.Answer) {
        val p = playerOn(conn) ?: return
        val seatId = p.seat ?: return
        val o = open[seatId] ?: return
        if (o.id != a.promptId) return
        o.custom?.let { cb ->
            val ok = (a.choice != null && o.frame.choices.any { it.id == a.choice }) || (a.text != null && o.frame.freeText != null)
            if (!ok) return
            close(o, null)
            cb(a)
            return
        }
        val state = o.state ?: return
        if (a.text != null && a.choice == null) {
            if (o.frame.freeText == null) return retry(o, "That needs one of the listed choices.")
            close(o, "The DM is ruling on it.")
            listener.onStunt(o.seat, a.text)
            return
        }
        val option = a.choice?.let { o.options[it] } ?: return retry(o, "That isn't one of the choices.")
        val cell = a.cell?.let { Cell(it[0], it[1]) }
        if (option.cells != null && (cell == null || cell !in option.cells)) return retry(o, "Pick one of the highlighted squares.")
        val action = option.build(cell) ?: return retry(o, "That isn't one of the choices.")
        val why = Rules.whyNot(state, action, Chair.PLAYER)
        if (why != null) return retry(o, why)
        close(o, null)
        listener.onAction(o.seat, action, byTactics = false)
    }

    /** A wrong pick is asked for once more, then built-in tactics choose. */
    private fun retry(o: Open, why: String) {
        o.misses++
        if (o.misses >= 2 && o.state != null) {
            close(o, "Chosen for you: $why")
            listener.onAction(o.seat, Tactics.choose(o.state), byTactics = true)
            return
        }
        sendToSeat(o.seat.id, HostFrame.Notice("warn", why.take(500)))
        sendToSeat(o.seat.id, o.frame)
    }

    private fun timeUp(o: Open) {
        val state = o.state ?: return
        close(o, "Time ran out, so the hero acted on instinct.")
        listener.onAction(o.seat, Tactics.choose(state), byTactics = true)
    }

    private fun close(o: Open, result: String?) {
        o.cancelTimer()
        if (open[o.seat.id] === o) open.remove(o.seat.id)
        sendToSeat(o.seat.id, HostFrame.PromptDone(o.id, result?.take(500)))
    }

    private fun closePromptsFor(seatId: String?) {
        open[seatId ?: return]?.let { close(it, null) }
    }

    private fun closeAllPrompts() {
        for (o in open.values.toList()) close(o, null)
    }

    /* ------------------------------------------------------------ sending */

    private fun refresh(playerId: String) {
        val p = players[playerId] ?: return
        val seat = seatList.firstOrNull { it.id == p.seat }
        for (c in connsOf(playerId)) {
            link.send(c, HostFrame.Seated(You(p.id, p.name, seat?.let { SeatRef(it.id, it.hero) })))
            if (seat == null) link.send(c, HostFrame.Waiting("The DM will seat you soon."))
            sendView(c, p)
        }
    }

    private fun broadcast() {
        rev++
        for ((c, pid) in conns) {
            val p = pid?.let { players[it] } ?: continue
            sendView(c, p)
        }
    }

    private fun sendView(conn: String, p: PlayerRecord) {
        val seat = seatList.firstOrNull { it.id == p.seat }
        val f = fight
        val hero = seat?.combatant?.takeIf { f?.find(it) != null }
        if (f == null || hero == null) {
            link.send(conn, HostFrame.View(rev, scene, log = shared.takeLast(200)))
            return
        }
        val (built, known) = views.build(f, hero, explored[seat.id].orEmpty())
        explored[seat.id] = known
        val log = (shared + heroLogs[seat.id].orEmpty()).sortedBy { it.id.drop(1).toIntOrNull() ?: 0 }.takeLast(200)
        link.send(conn, HostFrame.View(rev, scene, built.map, built.tokens, built.turn, log))
        link.send(conn, HostFrame.Sheet(Sheets.of(f[hero], seat)))
    }

    private fun sendToSeat(seatId: String, frame: HostFrame) {
        val p = players.bySeat(seatId) ?: return
        for (c in connsOf(p.id)) link.send(c, frame)
    }

    private fun connsOf(playerId: String) = conns.filterValues { it == playerId }.keys.toList()
    private fun playerOn(conn: String) = conns[conn]?.let { players[it] }?.takeIf { !it.kicked }
    private fun nextId() = "l${++lineNo}"
    private fun trim(list: MutableList<LogLine>) { while (list.size > 200) list.removeAt(0) }
}
