package compendium.campaign

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * One proposed change to the campaign record.
 *
 * Nobody writes to the database directly, and an AI never writes at all: a
 * seat (a person, or an AI through the seats module) proposes a [Change], and
 * [CampaignDb.propose] checks it against what is already true before it is
 * saved. The accepted changes, in order, are the campaign's timeline: the
 * current state is what you get by replaying them from the beginning, which
 * is what makes rewind and backups simple.
 */
@Serializable
sealed interface Change {

    @Serializable
    @SerialName("addHero")
    data class AddHero(val hero: Hero) : Change

    @Serializable
    @SerialName("addPerson")
    data class AddPerson(val person: Person) : Change

    @Serializable
    @SerialName("addPlace")
    data class AddPlace(val place: Place) : Change

    @Serializable
    @SerialName("addQuest")
    data class AddQuest(val quest: Quest) : Change

    @Serializable
    @SerialName("addItem")
    data class AddItem(val item: Item) : Change

    @Serializable
    @SerialName("addFact")
    data class AddFact(val fact: Fact) : Change

    /** Move an item to a new holder: a hero, a person, a place, or the party. */
    @Serializable
    @SerialName("moveItem")
    data class MoveItem(val itemId: String, val toHolderId: String) : Change

    /** Record a quest's new stage, in the DM's or the table's own words. */
    @Serializable
    @SerialName("advanceQuest")
    data class AdvanceQuest(val questId: String, val stage: String) : Change

    @Serializable
    @SerialName("finishQuest")
    data class FinishQuest(val questId: String, val status: QuestStatus) : Change

    /** A character learns a fact. From now on the app may tell them about it. */
    @Serializable
    @SerialName("teachFact")
    data class TeachFact(val factId: String, val learnerId: String) : Change

    /** A newer fact replaces an older one. The old fact stays, marked superseded. */
    @Serializable
    @SerialName("supersedeFact")
    data class SupersedeFact(val oldFactId: String, val newFact: Fact) : Change

    @Serializable
    @SerialName("setHeroLevel")
    data class SetHeroLevel(val heroId: String, val level: Int) : Change

    @Serializable
    @SerialName("adjustGold")
    data class AdjustGold(val heroId: String, val delta: Int) : Change

    /** A scene marker in the timeline: where the story paused, in plain words. */
    @Serializable
    @SerialName("noteScene")
    data class NoteScene(val title: String, val summary: String) : Change

    /**
     * Save a fight the rules engine ran (or is still running) into the
     * campaign record. The fight's own saved JSON is stored untouched.
     */
    @Serializable
    @SerialName("recordFight")
    data class RecordFight(val record: FightRecord) : Change
}

/** One accepted change, with its place in the timeline. */
@Serializable
data class TimelineEntry(val index: Int, val change: Change)

/** The result of proposing a change: saved, or refused with the reason in plain English. */
sealed interface ApplyResult {
    data class Accepted(val entry: TimelineEntry) : ApplyResult
    data class Rejected(val problem: String) : ApplyResult
}
