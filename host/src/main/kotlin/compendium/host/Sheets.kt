package compendium.host

import compendium.rules.Ability
import compendium.rules.Combatant
import compendium.rules.Trait

/** A hero's sheet as the player sees it, from the creature in the fight. */
object Sheets {
    fun of(c: Combatant, seat: Seat, className: String? = null): Hero {
        val s = c.stats
        val maxSlots = s.casting?.slots.orEmpty()
        val features = s.traits.map { Feature(label(it)) } +
            c.resources.map { (r, left) -> Feature(r.label, uses = "$left of ${s.resources[r] ?: left} left") }
        val items = s.weapons.map { w ->
            val dmg = w.damage.joinToString(" + ") { "${it.dice.count}d${it.dice.sides}${if (it.dice.bonus != 0) "%+d".format(it.dice.bonus) else ""} ${it.type.label}" }
            Item(w.name, equipped = true, text = "${"%+d".format(w.toHit)} to hit, $dmg")
        }
        return Hero(
            name = c.name.take(200),
            className = (className ?: s.id.replaceFirstChar { it.uppercase() }).take(200),
            level = s.level.coerceIn(1, 20),
            ac = c.armorClass,
            speed = c.speed,
            hp = Hp(c.hp, s.maxHp, c.tempHp),
            abilities = Abilities(
                s.scores.getValue(Ability.STR), s.scores.getValue(Ability.DEX), s.scores.getValue(Ability.CON),
                s.scores.getValue(Ability.INT), s.scores.getValue(Ability.WIS), s.scores.getValue(Ability.CHA),
            ),
            proficiency = s.proficiency.coerceIn(2, 6),
            slots = maxSlots.mapIndexed { i, max -> listOf(c.slots.getOrElse(i) { 0 }, max) },
            features = features,
            items = items,
            spells = s.casting?.known.orEmpty().sortedBy { it.level }.map { KnownSpell(it.label, it.level) },
        ).also { require(seat.hero.isNotEmpty()) }
    }

    private fun label(t: Trait) = t.name.lowercase().split('_').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
}
