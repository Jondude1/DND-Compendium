package compendium.rules

/** Things that must be true of every fight, whatever has happened in it. */
object Invariants {
    fun check(s: FightState): List<String> = buildList {
        val taken = HashMap<Cell, String>()
        // While a reaction is being decided, the walker may be halfway through an ally's square.
        val walking = if (s.prompt == null) emptySet() else s.queue.filterIsInstance<Step.Walk>().map { it.who }.toSet()
        for (c in s.combatants) {
            if (c.hp !in 0..c.stats.maxHp) add("${c.name} has ${c.hp} HP")
            if (c.tempHp < 0) add("${c.name} has ${c.tempHp} temporary HP")
            if (c.slots.any { it < 0 }) add("${c.name} has slots ${c.slots}")
            if (c.resources.values.any { it < 0 }) add("${c.name} has resources ${c.resources}")
            if (c.dead && c.hp > 0) add("${c.name} is dead with ${c.hp} HP")
            if (!c.dead && c.hp == 0 && Condition.UNCONSCIOUS !in c.conditions) add("${c.name} is awake at 0 HP")
            if (!c.dead && c.hp == 0 && !c.stats.character) add("${c.name} should be dead")
            if (c.concentration != null && !c.canAct) add("${c.name} concentrates while unable to act")
            for (e in c.effects) if (e.concentration && s.find(e.source)?.concentration == null) add("${e.kind.label} on ${c.name} outlived its caster's concentration")
            if (c.dead) continue
            for (cell in c.area.cells) {
                if (s.map.terrainAt(cell).solid) add("${c.name} is inside a wall at $cell")
                if (c.id !in walking) taken.put(cell, c.name)?.let { add("${c.name} and $it are both at $cell") }
            }
        }
        if (s.winner == null) {
            if (s.queue.isNotEmpty() && s.prompt == null) add("Unfinished steps with nobody to ask")
            if (s.prompt == null && !s.current.canAct) add("${s.current.name} is up but can't act")
        }
        if (s.turn.actions < 0 || s.movementLeft < 0) add("Overspent turn: ${s.turn}")
    }
}
