package compendium.app.table

import compendium.app.ui.heroTexts
import compendium.campaign.*
import compendium.rules.Cell
import compendium.rules.Content

private const val TOWER = "watchtower"

/** A new campaign with the four heroes and the job in front of them. */
fun newCampaign(name: String): CampaignDb = CampaignDb(name).apply {
    val at = Cell(0, 0)
    for (h in listOf(Content.fighter(at), Content.rogue(at), Content.cleric(at), Content.wizard(at)))
        must(Change.AddHero(Hero(h.id, h.name, heroTexts.getValue(h.id).kind, h.stats.level, h.stats.maxHp)))
    must(Change.AddPlace(Place(TOWER, "The old watchtower", "Hobgoblins hold it, and their fire is lit.")))
    must(Change.AddQuest(Quest(TOWER, "Take back the old watchtower", stage = "The hobgoblins hold it")))
}

/** For changes that can only be refused if this app has a mistake in it. */
internal fun CampaignDb.must(change: Change) { val r = propose(change); check(r is ApplyResult.Accepted) { (r as ApplyResult.Rejected).problem } }
