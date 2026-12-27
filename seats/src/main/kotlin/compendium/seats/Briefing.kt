package compendium.seats

import compendium.campaign.CampaignDb
import compendium.campaign.Fact
import compendium.campaign.Hero
import compendium.campaign.Item
import compendium.campaign.Person
import compendium.campaign.Quest
import compendium.campaign.contextFor
import compendium.campaign.recap

/**
 * The packet a seat is shown before it chooses anything.
 *
 * The knowledge boundary is the whole point. A player seat's briefing is
 * built from the campaign's knowledge-filtered context, so it contains
 * only what that hero knows: another hero's secrets are not in it at all,
 * and the seat cannot act on what it was never shown. The DM seat's
 * briefing is the opposite — everything, including what turned out to be
 * wrong — because the DM runs the world and has to know all of it.
 */
data class Briefing(
    val seat: Seat,
    /** The hero this seat plays; null for the DM, who plays the world. */
    val hero: Hero?,
    val facts: List<Fact>,
    val people: List<Person>,
    val activeQuests: List<Quest>,
    val carriedItems: List<Item>,
    val recap: List<String>,
) {
    /** The briefing as plain words, ready to hand to a person or a model. */
    fun text(): String {
        val out = StringBuilder()
        val ai = seat.controller as? Controller.Ai
        if (seat.role == SeatRole.DM) {
            out.appendLine("You are the DM. You run the world; your rulings bind every seat.")
        } else if (hero != null) {
            out.appendLine("You play ${hero.name}, ${hero.className} level ${hero.level}.")
            out.appendLine("The DM's rulings bind you. You may only act on what ${hero.name} knows.")
        }
        if (ai != null) {
            out.appendLine("Personality: ${ai.persona.personality}")
            out.appendLine("Goal: ${ai.persona.goal}")
            out.appendLine("Flaw: ${ai.persona.flaw}")
        }
        if (facts.isNotEmpty()) {
            out.appendLine()
            out.appendLine(if (seat.role == SeatRole.DM) "Everything that is (or was) true:" else "What you know:")
            for (fact in facts) {
                out.appendLine("- ${fact.text}" + if (fact.superseded) " (turned out wrong)" else "")
            }
        }
        if (people.isNotEmpty()) {
            out.appendLine()
            out.appendLine("People:")
            for (person in people) out.appendLine("- ${person.name}")
        }
        if (activeQuests.isNotEmpty()) {
            out.appendLine()
            out.appendLine("Open quests:")
            for (quest in activeQuests) out.appendLine("- ${quest.title}: ${quest.stage}")
        }
        if (carriedItems.isNotEmpty()) {
            out.appendLine()
            out.appendLine("Carried:")
            for (item in carriedItems) out.appendLine("- ${item.name}")
        }
        if (recap.isNotEmpty()) {
            out.appendLine()
            out.appendLine("The story so far:")
            for (line in recap) out.appendLine("- $line")
        }
        return out.toString().trimEnd()
    }
}

object Briefings {

    private const val RECAP_LINES: Int = 10

    /**
     * A player seat's briefing: only what its hero knows, optionally
     * limited to the people at one place. Refuses a seat that does not
     * play a hero in this campaign.
     */
    fun forPlayer(db: CampaignDb, seat: Seat, placeId: String? = null): Briefing {
        require(seat.role == SeatRole.PLAYER) { "A DM seat takes the DM briefing, not a player briefing" }
        val heroId = seat.heroId ?: throw IllegalArgumentException("A player seat must name its hero")
        val context = db.contextFor(heroId, placeId)
        return Briefing(
            seat = seat,
            hero = context.hero,
            facts = context.knownFacts,
            people = context.people,
            activeQuests = context.activeQuests,
            carriedItems = context.carriedItems,
            recap = db.recap(RECAP_LINES, viewerId = heroId),
        )
    }

    /** The DM seat's briefing: the whole campaign, nothing filtered out. */
    fun forDm(db: CampaignDb, seat: Seat): Briefing {
        require(seat.role == SeatRole.DM) { "A player seat takes a player briefing, not the DM briefing" }
        return Briefing(
            seat = seat,
            hero = null,
            facts = db.state.facts.values.toList(),
            people = db.state.people.values.toList(),
            activeQuests = db.state.quests.values.filter { it.status == compendium.campaign.QuestStatus.ACTIVE },
            carriedItems = db.state.items.values.toList(),
            recap = db.recap(RECAP_LINES),
        )
    }
}
