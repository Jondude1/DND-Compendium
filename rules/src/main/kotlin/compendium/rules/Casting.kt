package compendium.rules

/** The attack roll a spell makes, at the level it is cast. */
fun spellStrike(c: Combatant, target: String, spell: Spell, slot: Int): Strike {
    val up = slot - spell.level
    val damage = when (spell) {
        Spell.FIRE_BOLT -> DamagePart(DiceExpr(1, 10), DamageType.FIRE)
        Spell.RAY_OF_FROST -> DamagePart(DiceExpr(1, 8), DamageType.COLD)
        Spell.GUIDING_BOLT -> DamagePart(DiceExpr(4 + up, 6), DamageType.RADIANT)
        Spell.SCORCHING_RAY -> DamagePart(DiceExpr(2, 6), DamageType.FIRE)
        else -> error("${spell.label} makes no attack roll")
    }
    return Strike(c.id, target, spell.label, c.stats.casting!!.toHit, listOf(damage), melee = false, reach = spell.range, spell = spell)
}

fun spiritualStrike(c: Combatant, target: String, at: Cell, slot: Int): Strike {
    val casting = c.stats.casting!!
    return Strike(
        c.id, target, Spell.SPIRITUAL_WEAPON.label, casting.toHit, listOf(DamagePart(DiceExpr(1 + maxOf(0, slot - 2), 8, casting.bonus), DamageType.FORCE)),
        melee = true, reach = 5, spell = Spell.SPIRITUAL_WEAPON, from = Area(at, 1),
    )
}

/** Everyone within 10 feet of [at] with a clear line from it. */
fun FightState.inShatter(at: Cell) =
    combatants.filter { !it.dead && it.area.distanceTo(at) <= 10 && map.cover(Area(at, 1), it.area) != Cover.TOTAL }

internal fun Engine.cast(c: Combatant, cast: Action.Cast) {
    val spell = cast.spell
    val casting = c.stats.casting!!
    val up = cast.slot - spell.level
    if (spell.time == CastTime.BONUS) turn { copy(bonusReady = false) } else spendAction(magic = true)
    spendSlot(c.id, cast.slot, spell, cast.targets)
    if (spell.concentration) {
        dropConcentration(c.id)
        edit(c.id) { copy(concentration = Concentration(spell, spell.concentrationRounds)) }
    }
    fun healing(dice: DiceExpr) {
        val extra = if (Trait.DISCIPLE_OF_LIFE in c) 2 + cast.slot else 0
        heal(cast.targets[0], spell.label, this.dice.roll(dice).dice, casting.bonus + extra)
    }
    when (spell) {
        Spell.FIRE_BOLT, Spell.RAY_OF_FROST, Spell.GUIDING_BOLT, Spell.SCORCHING_RAY ->
            next(*cast.targets.map { Step.RollAttack(spellStrike(c, it, spell, cast.slot)) }.toTypedArray())
        Spell.SACRED_FLAME -> {
            val target = cast.targets[0]
            val saved = save(target, Ability.DEX, casting.dc, spell.label, c.area, ignoreCover = true)
            if (!saved || Trait.POTENT_CANTRIP in c) hurt(target, spell.label, listOf(roll(DamagePart(DiceExpr(1, 8), DamageType.RADIANT))), halve = saved)
        }
        Spell.MAGIC_MISSILE -> next(*cast.targets.map { Step.Dart(c.id, it) }.toTypedArray())
        Spell.SHATTER -> {
            val damage = roll(DamagePart(DiceExpr(3 + up, 8), DamageType.THUNDER))
            for (target in s.inShatter(cast.at!!)) hurt(target.id, spell.label, listOf(damage), halve = save(target.id, Ability.CON, casting.dc, spell.label))
        }
        Spell.MISTY_STEP -> { edit(c.id) { copy(at = cast.at!!) }; log(Event.Moved(c.id, c.at, cast.at!!, 0)) }
        Spell.CURE_WOUNDS -> healing(DiceExpr(2 + 2 * up, 8))
        Spell.HEALING_WORD -> healing(DiceExpr(2 + 2 * up, 4))
        Spell.BLESS -> for (id in cast.targets) effect(id, Effect(EffectKind.BLESS, c.id, concentration = true))
        Spell.SHIELD_OF_FAITH -> effect(cast.targets[0], Effect(EffectKind.SHIELD_OF_FAITH, c.id, concentration = true))
        Spell.MAGE_ARMOR -> effect(cast.targets[0], Effect(EffectKind.MAGE_ARMOR, c.id))
        Spell.SPIRITUAL_WEAPON -> {
            effect(c.id, Effect(EffectKind.SPIRITUAL_WEAPON, c.id, concentration = true, at = cast.at, slot = cast.slot))
            cast.targets.firstOrNull()?.let { next(Step.RollAttack(spiritualStrike(c, it, cast.at!!, cast.slot))) }
        }
        Spell.SHIELD -> error("Shield is a reaction")
    }
}
