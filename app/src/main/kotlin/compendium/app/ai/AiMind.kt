package compendium.app.ai

import compendium.app.table.DM_SEAT
import compendium.app.table.Seat
import compendium.app.table.Setup
import compendium.app.table.TableMind
import compendium.app.ui.heroTexts
import compendium.campaign.CampaignDb
import compendium.rules.FightState
import compendium.rules.Side
import compendium.seats.Briefings
import compendium.seats.Controller
import compendium.seats.Persona
import compendium.seats.Roster
import compendium.seats.SeatRole
import java.util.concurrent.ConcurrentHashMap

/** What a seat without a model is called where a label is needed. */
private const val TACTICS = "built-in tactics"

private val dmPersona = Persona("Fair, vivid and quick, with a taste for a dramatic entrance", "Give the players real danger and a story worth retelling", "Gets fond of the villains")

/** Who sits where, in the form the briefings need. */
fun Setup.roster(): Roster {
    fun controller(seat: Seat?, id: String, persona: Persona) = if (seat == Seat.YOU) Controller.Human else Controller.Ai(persona, models[id] ?: TACTICS)
    return Roster(listOf(compendium.seats.Seat(null, SeatRole.DM, controller(dm, DM_SEAT, dmPersona))) + heroes.map { (id, seat) ->
        val t = heroTexts.getValue(id)
        compendium.seats.Seat(id, SeatRole.PLAYER, controller(seat, id, Persona(t.manner, t.goal, t.flaw)))
    })
}

/** How the enemies carry themselves. */
private val manners = mapOf(
    "hobgoblin-captain" to "Cold and clever. Gives orders, picks the target that matters most, and won't throw soldiers away.",
    "hobgoblin-warrior" to "Drilled and disciplined. Fights beside the others, uses cover and does as the captain says.",
    "dire-wolf" to "An animal. Goes for whoever is closest or already hurt. It can't talk, so it never says anything.",
)

/** Plays every seat that has a model, with what that seat is allowed to know. [setup] and [db] are read fresh each time. */
class AiMind(private val models: Models, private val setup: () -> Setup?, private val db: () -> CampaignDb?, private val now: () -> Long = System::currentTimeMillis) : TableMind {
    /** When a connection fails, it is left alone for a minute so that turns don't crawl. */
    private val resting = ConcurrentHashMap<String, Pair<Long, String>>()

    private fun asker(connection: String) = Asker { system, prompt, shape ->
        val rest = resting[connection]?.takeIf { now() < it.first }
        if (rest != null) Answer.Failed(rest.second)
        else models.ask(connection, system, prompt, shape).also { if (it is Answer.Failed) resting[connection] = now() + 60_000 to it.why else resting.remove(connection) }
    }

    /** Call this after a connection is changed, so it is tried again straight away. */
    fun tryAgain() = resting.clear()

    override fun question(fight: FightState, recent: List<String>): (() -> Thought)? {
        val who = fight.deciding
        val enemy = who.side == Side.ENEMIES
        val connection = connected(if (enemy) DM_SEAT else who.id) ?: return null
        val brief = (if (enemy) dmBrief() else heroBrief(who.id)) ?: return null
        val part = if (enemy) "\n\nRight now you are playing one of the enemies: ${who.name}. ${manners.entries.find { who.id.startsWith(it.key) }?.value.orEmpty()}" else ""
        return { Mind(asker(connection)).think(fight, brief + part, recent) }
    }

    override fun ruling(fight: FightState, words: String): (() -> Verdict)? {
        if (setup()?.dm != Seat.COMPUTER) return null
        val connection = connected(DM_SEAT) ?: return null
        val brief = dmBrief() ?: return null
        return { StuntJudge(asker(connection)).judge(fight, brief, words) }
    }

    /** The seat's connection, unless it has been removed. */
    private fun connected(seat: String) = setup()?.models?.get(seat)?.takeIf { models[it] != null }

    private fun dmBrief(): String? {
        val db = db() ?: return null
        return setup()?.roster()?.dm?.let { Briefings.forDm(db, it).text() }
    }

    private fun heroBrief(id: String): String? {
        val db = db()?.takeIf { id in it.state.heroes } ?: return null
        return setup()?.roster()?.seatFor(id)?.let { Briefings.forPlayer(db, it).text() }
    }
}
