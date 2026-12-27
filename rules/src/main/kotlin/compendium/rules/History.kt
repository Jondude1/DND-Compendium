package compendium.rules

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

private val json = Json { classDiscriminator = "is"; ignoreUnknownKeys = true }

fun FightState.toJson(): String = json.encodeToString(FightState.serializer(), this)
fun FightState.Companion.fromJson(text: String): FightState = json.decodeFromString(FightState.serializer(), text)
fun eventsToJson(events: List<Event>): String = json.encodeToString(ListSerializer(Event.serializer()), events)
fun eventsFromJson(text: String): List<Event> = json.decodeFromString(ListSerializer(Event.serializer()), text)

/** A fight with its past, so that any step can be taken back. */
class History(start: FightState) {
    private class Entry(val before: FightState, val events: List<Event>)

    private val past = ArrayList<Entry>()
    var state = start
        private set
    val events: List<Event> get() = past.flatMap { it.events }

    fun perform(action: Action, chair: Chair = Chair.PLAYER): Outcome {
        val outcome = Rules.perform(state, action, chair)
        if (outcome.problem == null) {
            past += Entry(state, outcome.events)
            state = outcome.state
        }
        return outcome
    }

    /** Takes back the last action. Returns the restored fight, or null if there is nothing left to undo. */
    fun undo(): FightState? {
        val last = past.removeLastOrNull() ?: return null
        state = last.before
        return state
    }
}
