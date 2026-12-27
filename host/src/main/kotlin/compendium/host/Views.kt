package compendium.host

import compendium.rules.Area
import compendium.rules.Cell
import compendium.rules.Combatant
import compendium.rules.Event
import compendium.rules.FightState
import compendium.rules.Light
import compendium.rules.Side
import compendium.rules.Skill
import compendium.rules.sentence

/**
 * Builds what one hero can know about a fight. A hero sees what their own eyes see; with
 * [sharedVision], also what any standing ally sees, since the party can call out what they spot.
 */
class FightViews(private val sharedVision: Boolean = true, private val showAllyHp: Boolean = true) {

    /** Creatures whose eyes count for [heroId]. */
    fun viewers(state: FightState, heroId: String): List<Combatant> {
        val hero = state.find(heroId) ?: return emptyList()
        if (!sharedVision) return listOf(hero)
        return listOf(hero) + state.alliesOf(hero).filter { it.standing }
    }

    /** Squares at least one viewer can see right now. */
    fun visibleCells(state: FightState, heroId: String): Set<Cell> {
        val eyes = viewers(state, heroId)
        val out = HashSet<Cell>()
        for (cell in state.map.cells()) {
            val at = Area(cell, 1)
            if (eyes.any { it.area.contains(cell) || state.couldSee(it, it.area, at) }) out += cell
        }
        return out
    }

    /** Whether [heroId] knows where [other] is: their own side always, anyone else only when seen. */
    fun knows(state: FightState, heroId: String, other: Combatant): Boolean {
        val hero = state.find(heroId) ?: return false
        if (other.side == hero.side) return true
        if (other.dead) return false
        return viewers(state, heroId).any { state.sees(it, other) }
    }

    /**
     * The map, tokens and turn order for [heroId]. [explored] holds squares this hero has seen before;
     * it comes back with today's squares added, for the host to keep.
     */
    fun build(state: FightState, heroId: String, explored: Set<Cell>): Pair<Built, Set<Cell>> {
        val seenNow = visibleCells(state, heroId)
        val known = explored + seenNow
        val map = state.map
        val terrain = (0 until map.height).map { y ->
            buildString { for (x in 0 until map.width) append(if (Cell(x, y) in known) map.terrainAt(Cell(x, y)).symbol else '?') }
        }
        val light = (0 until map.height).map { y ->
            buildString {
                for (x in 0 until map.width) append(
                    when (map.lightAt(Cell(x, y))) {
                        Light.BRIGHT -> 'b'
                        Light.DIM -> 'd'
                        Light.DARK -> 'x'
                    },
                )
            }
        }
        val seen = (0 until map.height).map { y -> buildString { for (x in 0 until map.width) append(if (Cell(x, y) in seenNow) 'v' else 'm') } }
        val hero = state.find(heroId)
        val tokens = state.combatants.filter { !it.dead && knows(state, heroId, it) }.map { c ->
            val ally = hero != null && c.side == hero.side
            val exact = c.id == heroId || (ally && showAllyHp)
            TokenView(
                id = c.id,
                name = c.name,
                x = c.at.x,
                y = c.at.y,
                size = c.stats.size.side,
                side = if (c.side == Side.HEROES) "party" else "foe",
                hp = if (exact) Hp(c.hp, c.stats.maxHp, c.tempHp) else null,
                health = if (exact) null else healthWord(c),
                conditions = c.conditions.map { it.label }.sorted(),
                concentrating = if (exact || ally) c.concentration?.spell?.label else null,
            )
        }
        val knownIds = tokens.map { it.id }.toSet()
        val order = state.order.filter { it in knownIds }
        val current = state.current.id.takeIf { it in knownIds } ?: UNSEEN
        return Built(
            MapView(map.name, map.width, map.height, terrain, light, seen),
            tokens,
            TurnView(state.round, order, current),
        ) to known
    }

    data class Built(val map: MapView, val tokens: List<TokenView>, val turn: TurnView)

    /** A fight event as one log line for [heroId], or null if they wouldn't know it happened. */
    fun line(state: FightState, heroId: String, event: Event, id: String): LogLine? {
        val hero = state.find(heroId)
        fun actorKnown(who: String): Boolean {
            val c = state.find(who) ?: return true
            return c.id == heroId || knows(state, heroId, c)
        }
        // How well someone hides and where unseen foes move stay secret.
        when (event) {
            is Event.Checked -> if (event.skill == Skill.STEALTH && hero != null && state.find(event.who)?.side != hero.side) return null
            is Event.Moved -> if (!actorKnown(event.who)) return null
            else -> Unit
        }
        val name: (String) -> String = { who -> state.find(who)?.takeIf { actorKnown(who) }?.name ?: "Someone" }
        val text = event.sentence(name)
        val kind = when (event) {
            is Event.AttackRolled, is Event.Saved, is Event.Checked, is Event.DeathSave, is Event.Initiative,
            is Event.Damaged, is Event.Healed -> "roll"
            is Event.Moved, is Event.Did, is Event.CastSpell -> "action"
            else -> "system"
        }
        return LogLine(id = id, kind = kind, text = text.take(2000))
    }

    companion object {
        const val UNSEEN = "unseen"

        fun healthWord(c: Combatant): String = when {
            c.dead -> "dead"
            c.hp <= 0 -> "down"
            c.bloodied -> "bloodied"
            c.hp < c.stats.maxHp -> "hurt"
            else -> "unhurt"
        }
    }
}
