package compendium.campaign

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The campaign database: the only source of truth for a campaign.
 *
 * It is an event log, not a pile of tables. Every accepted [Change] is
 * appended to the timeline, and [state] is the fold of that timeline. That
 * gives the design its promises cheaply:
 *
 * - **Checks.** [propose] validates a change against the current state
 *   before anything is saved, and answers in plain English when it refuses.
 * - **Rewind.** [rewind] replays a shorter timeline; nothing is edited in
 *   place, so going back can never corrupt what came after.
 * - **Backups.** The whole database is one JSON document ([toJson]), so a
 *   backup is a copy of a file.
 */
class CampaignDb private constructor(
    val name: String,
    changes: List<Change>,
) {
    constructor(name: String) : this(name, emptyList())

    private val log: MutableList<Change> = changes.toMutableList()

    /** The accepted changes, in order. */
    val entries: List<TimelineEntry>
        get() = log.mapIndexed { index, change -> TimelineEntry(index, change) }

    /** Everything currently true, folded from the timeline. */
    var state: CampaignState = fold(log)
        private set

    /**
     * Check [change] against the current state and, if it holds up, append
     * it to the timeline. A refused change alters nothing.
     */
    fun propose(change: Change): ApplyResult {
        val problem = validate(state, change)
        if (problem != null) return ApplyResult.Rejected(problem)
        state = applyUnchecked(state, change)
        log.add(change)
        return ApplyResult.Accepted(TimelineEntry(log.size - 1, change))
    }

    /** A new database holding only the first [entryCount] timeline entries. */
    fun rewind(entryCount: Int): CampaignDb {
        require(entryCount in 0..log.size) { "Cannot rewind to entry $entryCount of ${log.size}" }
        return CampaignDb(name, log.subList(0, entryCount).toList())
    }

    fun toJson(): String = json.encodeToString(SavedCampaign.serializer(), SavedCampaign(name, log.toList()))

    @Serializable
    private data class SavedCampaign(val name: String, val changes: List<Change>)

    companion object {
        private val json = Json { prettyPrint = true; encodeDefaults = true }

        /** Rebuild a database from [toJson] output, replaying and re-checking every change. */
        fun fromJson(text: String): CampaignDb {
            val saved = json.decodeFromString(SavedCampaign.serializer(), text)
            val db = CampaignDb(saved.name)
            for (change in saved.changes) {
                val result = db.propose(change)
                check(result is ApplyResult.Accepted) {
                    "Saved campaign does not replay: $change was refused (${(result as ApplyResult.Rejected).problem})"
                }
            }
            return db
        }

        private fun fold(changes: List<Change>): CampaignState {
            var state = CampaignState()
            for (change in changes) {
                val problem = validate(state, change)
                require(problem == null) { "Timeline does not replay: $change ($problem)" }
                state = applyUnchecked(state, change)
            }
            return state
        }

        /** Why [change] cannot be saved against [state], or null when it can. */
        private fun validate(state: CampaignState, change: Change): String? = when (change) {
            is Change.AddHero ->
                if (change.hero.id in state.heroes) "A hero with id '${change.hero.id}' already exists"
                else if (change.hero.level !in 1..20) "Hero level must be between 1 and 20"
                else if (change.hero.hpMax < 1) "A hero needs at least 1 maximum hit point"
                else null

            is Change.AddPerson -> when {
                change.person.id in state.people -> "A person with id '${change.person.id}' already exists"
                change.person.placeId != null && change.person.placeId !in state.places ->
                    "Person '${change.person.id}' is placed at unknown place '${change.person.placeId}'"
                else -> null
            }

            is Change.AddPlace ->
                if (change.place.id in state.places) "A place with id '${change.place.id}' already exists" else null

            is Change.AddQuest -> when {
                change.quest.id in state.quests -> "A quest with id '${change.quest.id}' already exists"
                change.quest.giverId != null && change.quest.giverId !in state.people ->
                    "Quest '${change.quest.id}' was given by unknown person '${change.quest.giverId}'"
                else -> null
            }

            is Change.AddItem -> when {
                change.item.id in state.items -> "An item with id '${change.item.id}' already exists"
                !state.holderExists(change.item.holderId) -> "Item '${change.item.id}' is held by unknown '${change.item.holderId}'"
                change.item.qty < 1 -> "An item's quantity must be at least 1"
                else -> null
            }

            is Change.AddFact -> when {
                change.fact.id in state.facts -> "A fact with id '${change.fact.id}' already exists"
                else -> change.fact.knownBy.firstOrNull { !state.characterExists(it) }
                    ?.let { "Fact '${change.fact.id}' is known by unknown character '$it'" }
            }

            is Change.MoveItem -> when {
                change.itemId !in state.items -> "Unknown item '${change.itemId}'"
                !state.holderExists(change.toHolderId) -> "Cannot move '${change.itemId}' to unknown holder '${change.toHolderId}'"
                else -> null
            }

            is Change.AdvanceQuest -> when {
                change.questId !in state.quests -> "Unknown quest '${change.questId}'"
                state.quests.getValue(change.questId).status != QuestStatus.ACTIVE ->
                    "Quest '${change.questId}' is already finished"
                else -> null
            }

            is Change.FinishQuest -> when {
                change.questId !in state.quests -> "Unknown quest '${change.questId}'"
                change.status == QuestStatus.ACTIVE -> "Finishing a quest needs DONE or FAILED, not ACTIVE"
                state.quests.getValue(change.questId).status != QuestStatus.ACTIVE ->
                    "Quest '${change.questId}' is already finished"
                else -> null
            }

            is Change.TeachFact -> when {
                change.factId !in state.facts -> "Unknown fact '${change.factId}'"
                !state.characterExists(change.learnerId) -> "Unknown character '${change.learnerId}'"
                else -> null
            }

            is Change.SupersedeFact -> when {
                change.oldFactId !in state.facts -> "Unknown fact '${change.oldFactId}'"
                state.facts.getValue(change.oldFactId).superseded -> "Fact '${change.oldFactId}' is already superseded"
                change.newFact.id in state.facts -> "A fact with id '${change.newFact.id}' already exists"
                else -> change.newFact.knownBy.firstOrNull { !state.characterExists(it) }
                    ?.let { "Fact '${change.newFact.id}' is known by unknown character '$it'" }
            }

            is Change.SetHeroLevel -> when {
                change.heroId !in state.heroes -> "Unknown hero '${change.heroId}'"
                change.level !in 1..20 -> "Hero level must be between 1 and 20"
                else -> null
            }

            is Change.AdjustGold -> when {
                change.heroId !in state.heroes -> "Unknown hero '${change.heroId}'"
                state.heroes.getValue(change.heroId).gold + change.delta < 0 ->
                    "That would take '${change.heroId}' below 0 gold"
                else -> null
            }

            is Change.NoteScene -> null

            is Change.RecordFight -> when {
                change.record.fightId.isBlank() -> "A recorded fight needs an id"
                change.record.title.isBlank() -> "A recorded fight needs a title"
                change.record.fightJson.isBlank() -> "A recorded fight needs its saved fight state"
                change.record.fightJson.length > MAX_FIGHT_JSON ->
                    "That fight state is too large to keep (over $MAX_FIGHT_JSON characters)"
                !isJson(change.record.fightJson) -> "That fight state is not valid JSON"
                else -> null
            }
        }

        /** The largest saved fight state campaign will keep: the table protocol's 1 MB frame limit. */
        private const val MAX_FIGHT_JSON: Int = 1_000_000

        private fun isJson(text: String): Boolean = try {
            Json.parseToJsonElement(text)
            true
        } catch (e: Exception) {
            false
        }

        /** Apply a change that [validate] has already cleared. */
        private fun applyUnchecked(state: CampaignState, change: Change): CampaignState = when (change) {
            is Change.AddHero -> state.copy(heroes = state.heroes + (change.hero.id to change.hero))
            is Change.AddPerson -> state.copy(people = state.people + (change.person.id to change.person))
            is Change.AddPlace -> state.copy(places = state.places + (change.place.id to change.place))
            is Change.AddQuest -> state.copy(quests = state.quests + (change.quest.id to change.quest))
            is Change.AddItem -> state.copy(items = state.items + (change.item.id to change.item))
            is Change.AddFact -> state.copy(facts = state.facts + (change.fact.id to change.fact))
            is Change.MoveItem -> state.copy(
                items = state.items + (change.itemId to state.items.getValue(change.itemId).copy(holderId = change.toHolderId)),
            )
            is Change.AdvanceQuest -> state.copy(
                quests = state.quests + (change.questId to state.quests.getValue(change.questId).copy(stage = change.stage)),
            )
            is Change.FinishQuest -> state.copy(
                quests = state.quests + (change.questId to state.quests.getValue(change.questId).copy(status = change.status)),
            )
            is Change.TeachFact -> state.copy(
                facts = state.facts + (change.factId to state.facts.getValue(change.factId).let {
                    it.copy(knownBy = it.knownBy + change.learnerId)
                }),
            )
            is Change.SupersedeFact -> state.copy(
                facts = state.facts +
                    (change.oldFactId to state.facts.getValue(change.oldFactId).copy(superseded = true)) +
                    (change.newFact.id to change.newFact),
            )
            is Change.SetHeroLevel -> state.copy(
                heroes = state.heroes + (change.heroId to state.heroes.getValue(change.heroId).copy(level = change.level)),
            )
            is Change.AdjustGold -> state.copy(
                heroes = state.heroes + (change.heroId to state.heroes.getValue(change.heroId).let {
                    it.copy(gold = it.gold + change.delta)
                }),
            )
            is Change.NoteScene -> state
            is Change.RecordFight -> state.copy(fights = state.fights + change.record)
        }
    }
}
