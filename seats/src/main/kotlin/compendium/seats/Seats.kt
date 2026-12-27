package compendium.seats

import compendium.campaign.CampaignDb
import kotlinx.serialization.Serializable

/**
 * Who sits in which chair at the table, and who is really choosing for them.
 *
 * A seat is one chair: the DM's, or one player's. A person can hold a seat
 * themselves, or an AI can hold it — and an AI seat is a real party member,
 * so it must carry a [Persona]: a personality, a goal and a flaw, as the
 * design requires. An AI never writes anything itself; it picks from legal
 * actions in a fight, or proposes campaign changes that the campaign
 * database checks first.
 */

/** The DM's chair runs the world and may overrule; a player's chair may not. */
@Serializable
enum class SeatRole { DM, PLAYER }

@Serializable
data class Persona(
    val personality: String,
    val goal: String,
    val flaw: String,
) {
    /** Why this persona is not usable, in plain English, or null when it is. */
    fun problem(): String? = when {
        personality.isBlank() -> "An AI seat needs a personality"
        goal.isBlank() -> "An AI seat needs a goal"
        flaw.isBlank() -> "An AI seat needs a flaw"
        else -> null
    }
}

@Serializable
sealed interface Controller {
    @Serializable
    data object Human : Controller

    /**
     * An AI holds this seat. [model] is only a label for which connected
     * model drives it ("claude", "local", ...): keys and endpoints live
     * outside this public repo, behind [ModelClient].
     */
    @Serializable
    data class Ai(val persona: Persona, val model: String) : Controller
}

@Serializable
data class Seat(
    /** The hero this seat plays. The DM's seat has none: it plays the world. */
    val heroId: String?,
    val role: SeatRole,
    val controller: Controller,
)

/**
 * The full table. A roster is only usable when [problem] finds nothing
 * wrong with it against the campaign it will play in.
 */
@Serializable
data class Roster(val seats: List<Seat>) {

    val dm: Seat? get() = seats.firstOrNull { it.role == SeatRole.DM }

    fun seatFor(heroId: String): Seat? = seats.firstOrNull { it.heroId == heroId }

    /** Why this roster cannot run [db]'s campaign, in plain English, or null when it can. */
    fun problem(db: CampaignDb): String? {
        val dmSeats = seats.filter { it.role == SeatRole.DM }
        if (dmSeats.isEmpty()) return "The table has no DM seat"
        if (dmSeats.size > 1) return "The table has ${dmSeats.size} DM seats; it needs exactly one"
        if (dmSeats.single().heroId != null) return "The DM seat plays the world, not a hero"
        val heroes = seats.mapNotNull { it.heroId }
        val doubled = heroes.groupBy { it }.entries.firstOrNull { it.value.size > 1 }?.key
        if (doubled != null) return "Two seats both play hero '$doubled'"
        for (seat in seats) {
            if (seat.role == SeatRole.PLAYER && seat.heroId == null) return "A player seat must name its hero"
            if (seat.heroId != null && seat.heroId !in db.state.heroes) return "Seat plays unknown hero '${seat.heroId}'"
            val ai = seat.controller as? Controller.Ai
            if (ai != null) {
                ai.persona.problem()?.let { return it }
                if (ai.model.isBlank()) return "An AI seat needs a model label"
            }
        }
        return null
    }
}

/**
 * The seam a seat's model is called through. Implementations live outside
 * this repo (the app supplies them, with whatever keys they need); seats
 * only ever hands one a [Briefing] and reads back its words.
 */
fun interface ModelClient {
    /** Send [prompt] to the model behind [modelLabel] and return its reply. */
    fun complete(modelLabel: String, prompt: String): String
}
