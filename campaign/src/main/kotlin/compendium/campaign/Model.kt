package compendium.campaign

import kotlinx.serialization.Serializable

/**
 * The persistent people, places and things of one campaign.
 *
 * Campaign owns identity and history: who a hero is, what they carry, what is
 * true and who knows it. It never runs a fight: [compendium.rules] owns dice,
 * hit points in a fight and token movement, and hands finished results back
 * to be recorded here.
 */

@Serializable
data class Hero(
    val id: String,
    val name: String,
    val className: String,
    val level: Int,
    val hpMax: Int,
    val gold: Int = 0,
    val notes: String = "",
)

@Serializable
data class Person(
    val id: String,
    val name: String,
    /** Id of the [Place] this person is usually found at, if known. */
    val placeId: String? = null,
    val notes: String = "",
)

@Serializable
data class Place(
    val id: String,
    val name: String,
    val notes: String = "",
)

@Serializable
enum class QuestStatus { ACTIVE, DONE, FAILED }

@Serializable
data class Quest(
    val id: String,
    val title: String,
    /** Id of the [Person] who gave the quest, if any. */
    val giverId: String? = null,
    val stage: String = "Started",
    val status: QuestStatus = QuestStatus.ACTIVE,
    val notes: String = "",
)

@Serializable
data class Item(
    val id: String,
    val name: String,
    /** A hero id, a person id, a place id, or [PARTY] when the group holds it together. */
    val holderId: String,
    val qty: Int = 1,
    val notes: String = "",
) {
    companion object {
        const val PARTY: String = "party"
    }
}

@Serializable
data class Fact(
    val id: String,
    val text: String,
    /** Ids of heroes and people who know this is true. Nobody else may be told it by the app. */
    val knownBy: Set<String> = emptySet(),
    /** True once a later fact has replaced this one. Superseded facts stay in the record. */
    val superseded: Boolean = false,
)

/**
 * A fight the rules engine ran, kept with the campaign.
 *
 * [fightJson] is the rules module's own saved form of its fight state,
 * stored word for word and never picked apart here: `rules` owns fights,
 * campaign owns the record of them. Saving one mid-fight is fine; the
 * newest record for a [fightId] is the one to resume from.
 */
@Serializable
data class FightRecord(
    val fightId: String,
    val title: String,
    /** What happened, in plain words: who won, who fell, what it cost. */
    val summary: String,
    val fightJson: String,
)

/** An immutable snapshot of everything true in the campaign right now. */
@Serializable
data class CampaignState(
    val heroes: Map<String, Hero> = emptyMap(),
    val people: Map<String, Person> = emptyMap(),
    val places: Map<String, Place> = emptyMap(),
    val quests: Map<String, Quest> = emptyMap(),
    val items: Map<String, Item> = emptyMap(),
    val facts: Map<String, Fact> = emptyMap(),
    val fights: List<FightRecord> = emptyList(),
) {
    /** The newest saved record of a fight, or null when that fight was never recorded. */
    fun latestFight(fightId: String): FightRecord? = fights.lastOrNull { it.fightId == fightId }
    /** Every id a hero, person or place can be referenced by. */
    fun holderExists(id: String): Boolean =
        id == Item.PARTY || id in heroes || id in people || id in places

    fun characterExists(id: String): Boolean = id in heroes || id in people
}
