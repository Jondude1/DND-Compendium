package compendium.campaign

/**
 * What one seat at the table may be shown about the campaign.
 *
 * Before an AI takes a turn, and before the host sends a player their view,
 * the app looks up only what matters to the scene — and only what that
 * seat's hero could know. Facts a hero has never learned are not in their
 * [SceneContext] at all, so a seat cannot act on knowledge its hero does
 * not have.
 */
data class SceneContext(
    val hero: Hero,
    /** Facts this hero knows and that are still true. */
    val knownFacts: List<Fact>,
    /** People at [placeId], or everyone the campaign knows when no place is given. */
    val people: List<Person>,
    /** Quests still open. */
    val activeQuests: List<Quest>,
    /** What this hero is carrying, plus what the party holds together. */
    val carriedItems: List<Item>,
)

/** Build the [SceneContext] for [heroId], optionally limited to one [placeId]. */
fun CampaignDb.contextFor(heroId: String, placeId: String? = null): SceneContext {
    val hero = state.heroes[heroId]
        ?: throw NoSuchElementException("Unknown hero '$heroId'")
    if (placeId != null) require(placeId in state.places) { "Unknown place '$placeId'" }
    return SceneContext(
        hero = hero,
        knownFacts = state.facts.values.filter { !it.superseded && heroId in it.knownBy },
        people = state.people.values.filter { placeId == null || it.placeId == placeId },
        activeQuests = state.quests.values.filter { it.status == QuestStatus.ACTIVE },
        carriedItems = state.items.values.filter { it.holderId == heroId || it.holderId == Item.PARTY },
    )
}

/**
 * A plain-words recap of the last [count] timeline entries, oldest first.
 *
 * A fact's words are knowledge, like the fact itself: with a [viewerId],
 * a fact's text is only told to a viewer who knows that fact — everyone
 * else just hears that something was learned. With no [viewerId] (the
 * DM's own view) everything is told.
 */
fun CampaignDb.recap(count: Int, viewerId: String? = null): List<String> =
    entries.takeLast(count).map { entry -> describe(entry.change, viewerId) }

private fun describe(change: Change, viewerId: String?): String = when (change) {
    is Change.AddHero -> "${change.hero.name} joined the campaign (${change.hero.className}, level ${change.hero.level})"
    is Change.AddPerson -> "Met ${change.person.name}"
    is Change.AddPlace -> "Reached ${change.place.name}"
    is Change.AddQuest -> "Quest taken: ${change.quest.title}"
    is Change.AddItem -> "Gained ${change.item.name}"
    is Change.AddFact ->
        if (viewerId == null || viewerId in change.fact.knownBy) "Learned: ${change.fact.text}"
        else "Something was learned"
    is Change.MoveItem -> "An item changed hands"
    is Change.AdvanceQuest -> "Quest advanced: ${change.stage}"
    is Change.FinishQuest -> "Quest ${change.status.name.lowercase()}"
    is Change.TeachFact -> "A fact was shared"
    is Change.SupersedeFact ->
        if (viewerId == null || viewerId in change.newFact.knownBy) {
            "Something once believed turned out wrong: ${change.newFact.text}"
        } else {
            "Something once believed turned out wrong"
        }
    is Change.SetHeroLevel -> "A hero reached level ${change.level}"
    is Change.AdjustGold -> if (change.delta >= 0) "Gained ${change.delta} gold" else "Spent ${-change.delta} gold"
    is Change.NoteScene -> "${change.title}: ${change.summary}"
    is Change.RecordFight -> "Fight: ${change.record.title} — ${change.record.summary}"
}
