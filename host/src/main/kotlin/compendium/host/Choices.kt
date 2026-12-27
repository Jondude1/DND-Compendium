package compendium.host

import compendium.rules.Action
import compendium.rules.Cell
import compendium.rules.CastTime
import compendium.rules.Chair
import compendium.rules.Combatant
import compendium.rules.EffectKind
import compendium.rules.FightState
import compendium.rules.Forecast
import compendium.rules.Prompt
import compendium.rules.Rules
import compendium.rules.Spell
import compendium.rules.Trait
import kotlin.math.roundToInt

/**
 * One thing a player can pick. Most map to a fixed action; a choice with [cells] needs a square,
 * and [build] turns the square into the action.
 */
class Option(
    val label: String,
    val detail: String? = null,
    val cells: List<Cell>? = null,
    val build: (Cell?) -> Action?,
)

/**
 * Lists the legal choices for a hero, as the design asks: the rules decide what is legal, the
 * seat only picks. Every option is checked with [Rules.whyNot] before it is offered.
 */
object Choices {
    /** Most choices one prompt carries, as the protocol allows. */
    const val MAX = 60

    fun forHero(state: FightState, heroId: String, views: FightViews): List<Option> {
        if (state.winner != null || state.deciding.id != heroId) return emptyList()
        state.prompt?.let { return reaction(state, it) }
        val c = state.current
        val out = ArrayList<Option>()
        fun legal(a: Action) = Rules.whyNot(state, a, Chair.PLAYER) == null
        fun offer(label: String, a: Action, detail: String? = null) { if (legal(a)) out += Option(label, detail) { a } }
        fun offerAt(label: String, detail: String? = null, make: (Cell) -> Action) {
            val cells = state.map.cells().filter { legal(make(it)) }
            if (cells.isNotEmpty()) out += Option(label, detail, cells) { cell -> cell?.let(make) }
        }
        val seen = state.combatants.filter { !it.dead && it.id != c.id && views.knows(state, heroId, it) }
        val foes = seen.filter { it.side != c.side }
        val allies = seen.filter { it.side == c.side }

        val reach = state.reachable().keys.filter { it != c.at }
        if (reach.isNotEmpty()) out += Option("Move", "${state.movementLeft} ft left", reach) { cell -> cell?.let { Action.Move(it) } }

        for (w in c.stats.weapons) for (f in foes) {
            val a = Action.Attack(w.name, f.id)
            if (!legal(a)) continue
            val odds = Forecast.attack(state, c.id, w.name, f.id)
            out += Option("Attack ${f.name} with ${w.name}", oddsText(odds.hitChance, odds.averageDamage, odds.reasons)) { a }
        }
        c.effects.firstOrNull { it.kind == EffectKind.SPIRITUAL_WEAPON && it.source == c.id }?.let {
            for (f in foes) offerAt("Spiritual Weapon strikes ${f.name}") { at -> Action.SpiritualStrike(at, f.id) }
        }

        for (spell in c.stats.casting?.known.orEmpty().sortedBy { it.level }) spells(state, c, spell, foes, allies, ::legal, ::offer, ::offerAt)

        for (bonus in listOf(false, true)) {
            val tag = if (bonus) " (bonus action)" else ""
            offer("Dash$tag", Action.Dash(bonus))
            offer("Disengage$tag", Action.Disengage(bonus))
            offer("Hide$tag", Action.Hide(bonus))
        }
        offer("Dodge", Action.Dodge)
        offer("Search for hidden foes", Action.Search)
        offer("Stand up", Action.StandUp)
        offer("Steady Aim", Action.SteadyAim)
        offer("Second Wind", Action.SecondWind)
        offer("Action Surge", Action.ActionSurge)
        for (f in foes) offer("Help against ${f.name}", Action.Help(f.id))
        for (a in allies) offer("Stabilize ${a.name}", Action.Stabilize(a.id))
        if (Trait.DIVINE_SPARK in c) {
            for (a in allies + c) offer("Divine Spark: heal ${a.name}", Action.DivineSpark(a.id, heal = true))
            for (f in foes) offer("Divine Spark: strike ${f.name}", Action.DivineSpark(f.id, heal = false))
        }
        if (Trait.PRESERVE_LIFE in c) preserveLife(state, c)?.let { offer("Preserve Life", it, "Heal bloodied allies within 30 ft") }

        val end = Option("End turn") { Action.EndTurn }
        return out.take(MAX - 1) + end
    }

    private fun reaction(state: FightState, p: Prompt): List<Option> = when (p) {
        is Prompt.OpportunityAttack -> listOf(
            Option("Make an opportunity attack on ${state[p.target].name}") { Action.React(true) },
            Option("Let them go") { Action.React(false) },
        )
        is Prompt.CastShield -> listOf(
            Option("Cast Shield", "+5 AC until your next turn, using a level 1 slot") { Action.React(true) },
            Option("Don't cast it") { Action.React(false) },
        )
    }

    private fun spells(
        state: FightState,
        c: Combatant,
        spell: Spell,
        foes: List<Combatant>,
        allies: List<Combatant>,
        legal: (Action) -> Boolean,
        offer: (String, Action, String?) -> Unit,
        offerAt: (String, String?, (Cell) -> Action) -> Unit,
    ) {
        if (spell.time == CastTime.REACTION) return
        val slot = spell.level
        val name = spell.label
        when (spell) {
            Spell.SHATTER, Spell.MISTY_STEP -> offerAt("Cast $name", null) { at -> Action.Cast(spell, slot, at = at) }
            Spell.SPIRITUAL_WEAPON -> {
                offerAt("Cast $name", null) { at -> Action.Cast(spell, slot, at = at) }
                for (f in foes) offerAt("Cast $name and strike ${f.name}", null) { at -> Action.Cast(spell, slot, listOf(f.id), at) }
            }
            Spell.MAGIC_MISSILE, Spell.SCORCHING_RAY -> for (f in foes) {
                offer("Cast $name: all ${if (spell == Spell.MAGIC_MISSILE) "darts" else "rays"} at ${f.name}", Action.Cast(spell, slot, List(3) { f.id }), null)
            }
            Spell.BLESS -> {
                val picks = (listOf(c) + allies.sortedBy { it.area.distanceTo(c.area) })
                    .filter { legal(Action.Cast(spell, slot, listOf(it.id))) }
                    .take(3)
                if (picks.isNotEmpty()) offer("Cast $name on ${picks.joinToString { it.name }}", Action.Cast(spell, slot, picks.map { it.id }), null)
            }
            else -> {
                val healing = spell == Spell.CURE_WOUNDS || spell == Spell.HEALING_WORD || spell == Spell.SHIELD_OF_FAITH || spell == Spell.MAGE_ARMOR
                val targets = if (healing) listOf(c) + allies else foes
                for (t in targets) offer("Cast $name on ${t.name}", Action.Cast(spell, slot, listOf(t.id)), if (slot == 0) "Cantrip" else "Level $slot slot")
            }
        }
    }

    /** Shares Preserve Life's pool among bloodied allies in reach, as far as it goes. */
    private fun preserveLife(state: FightState, c: Combatant): Action? {
        var left = c.stats.level * 5
        val shares = LinkedHashMap<String, Int>()
        for (a in (state.alliesOf(c) + c).filter { it.standing && it.bloodied && it.area.distanceTo(c.area) <= 30 }.sortedBy { it.hp }) {
            val give = minOf(left, a.stats.maxHp / 2 - a.hp)
            if (give > 0) { shares[a.id] = give; left -= give }
        }
        return if (shares.isEmpty()) null else Action.PreserveLife(shares)
    }

    private fun oddsText(hit: Double, damage: Double, reasons: List<String>): String {
        val base = "${(hit * 100).roundToInt()}% to hit, about ${damage.roundToInt()} damage"
        return if (reasons.isEmpty()) base else "$base (${reasons.joinToString("; ")})"
    }
}
