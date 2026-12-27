package compendium.app.ai

import compendium.rules.*
import kotlinx.serialization.json.*

/** What the DM says to a stunt. */
sealed interface Verdict {
    data class Allowed(val ruling: Ruling, val because: String) : Verdict
    data class No(val why: String) : Verdict

    /** No ruling came, and the player can ask again. */
    data class Trouble(val why: String) : Verdict
}

/** Lets the AI DM decide how something the rules don't cover works. The rules engine still has the last word. */
class StuntJudge(private val asker: Asker) {
    /** Waits for the model. The DM only hears about what the hero can see, so a ruling can't give anyone away. */
    fun judge(fight: FightState, brief: String, words: String): Verdict {
        val hero = fight.current
        val known = fight.combatants.filter { it.side == hero.side && !it.dead } + fight.knownFoes(hero)
        val scene = battlefield(fight, emptyList()) + "\n\nThe map around ${hero.name}, one character per 5-foot square. # is wall, H a pillar, o low cover, a comma difficult ground, a dot open floor:\n" + around(fight, hero) +
            "\n\n${hero.name}'s player says: \"${words.take(300)}\"\n\nHow does it work?"
        var prompt = scene
        repeat(2) {
            val text = when (val a = asker.ask((brief + "\n\n" + HOW).trim(), prompt, SHAPE)) {
                is Answer.Failed -> return Verdict.Trouble(a.why)
                is Answer.Words -> a.text
            }
            val o = lastObject(text)
            val because = o?.text("because").orEmpty().replace(Regex("\\s+"), " ").take(240)
            if (o != null && o.text("allowed") == "false") return Verdict.No(because.ifEmpty { "That can't work here." })
            val problem = try {
                val ruling = o?.let { read(it, fight, known) } ?: throw Unusable("your answer couldn't be read as JSON")
                Rules.whyNot(fight, Action.Stunt(words, ruling), Chair.DM) ?: return Verdict.Allowed(ruling, because)
            } catch (e: Unusable) { e.message }
            prompt = "$scene\n\nYour last ruling can't be used: $problem Answer again with JSON only."
        }
        return Verdict.Trouble("The DM couldn't settle on a ruling. Try saying it another way.")
    }

    private class Unusable(message: String) : Exception(message)

    private fun JsonObject.text(name: String) = (this[name] as? JsonPrimitive)?.contentOrNull?.trim()

    private fun read(o: JsonObject, fight: FightState, known: List<Combatant>): Ruling {
        fun squash(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
        fun <T> choose(field: String, all: Iterable<T>, name: (T) -> List<String>): T {
            val said = squash(o.text(field).orEmpty())
            return all.find { t -> name(t).any { squash(it) == said } } ?: throw Unusable("\"${o.text(field).orEmpty()}\" isn't a $field you can use here.")
        }
        val skill = choose("skill", Skill.entries) { listOf(it.name, it.label) }
        val effect = choose("effect", StuntEffect.entries) { listOf(it.name) }
        val dc = o.text("dc")?.toDoubleOrNull()?.toInt() ?: throw Unusable("the DC has to be a number.")
        val target = if (effect == StuntEffect.ADVANTAGE || effect == StuntEffect.TERRAIN) null else choose("target", known) { listOf(it.name, it.id) }
        val wanted = Cell(o.text("x")?.toDoubleOrNull()?.toInt() ?: 0, o.text("y")?.toDoubleOrNull()?.toInt() ?: 0)
        return when (effect) {
            StuntEffect.ADVANTAGE -> Ruling(skill, dc, effect)
            StuntEffect.PRONE, StuntEffect.DISADVANTAGE -> Ruling(skill, dc, effect, target!!.id)
            StuntEffect.DAMAGE -> Ruling(skill, dc, effect, target!!.id, damage = DamagePart(
                runCatching { DiceExpr.parse(o.text("damage").orEmpty()) }.getOrNull() ?: throw Unusable("write the damage as dice, like 2d6. The most is 3d6."),
                choose("type", DamageType.entries) { listOf(it.name) },
            ))
            StuntEffect.TERRAIN -> Ruling(skill, dc, effect, cell = wanted, terrain = choose("terrain", Terrain.entries) { listOf(it.name) })
            // The closest square that works, so a near miss by the model isn't wasted.
            StuntEffect.MOVE -> fight.map.cells().sortedBy { (it.x - wanted.x) * (it.x - wanted.x) + (it.y - wanted.y) * (it.y - wanted.y) }.take(60)
                .map { Ruling(skill, dc, effect, target!!.id, cell = it) }
                .firstOrNull { it.cell != target!!.at && Rules.whyNot(fight, Action.Stunt("", it), Chair.DM) == null } ?: throw Unusable("a stunt can move someone up to 15 ft, to a free square.")
        }
    }

    private fun around(fight: FightState, hero: Combatant): String = (hero.at.y - 6..hero.at.y + 6).filter { it in 0 until fight.map.height }.joinToString("\n") { y ->
        val xs = (hero.at.x - 10..hero.at.x + 10).filter { it in 0 until fight.map.width }
        "y=$y, x=${xs.first()} on: " + xs.joinToString("") { x -> fight.map.terrainAt(Cell(x, y)).symbol.toString() }
    }

    private companion object {
        const val HOW = "One of the players wants to try something the usual rules don't cover. Rule on it as a fair DM who likes bold ideas.\n" +
            "It always costs the hero's action and takes one skill check. If the check fails, nothing happens. If it succeeds, exactly one effect happens:\n" +
            "- advantage: the hero's next attack has advantage\n- disadvantage: the target's attacks have disadvantage until the end of its next turn\n- prone: the target falls prone\n" +
            "- damage: the target takes damage, at most 3d6\n- move: the target, who can be the hero, moves up to 15 ft to square x, y\n- terrain: square x, y becomes open, difficult, low_cover, high_cover or wall\n" +
            "DC 10 is easy, 15 medium, 20 hard, 25 very hard. Creatures bigger than the hero are harder to shove or lift.\n" +
            "Set allowed to false when it's impossible here, when it relies on something that isn't there, or when it's really an ordinary attack, spell or action, and say so in because. " +
            "The player describes the attempt. You alone set the skill, the DC and the effect, whatever the player says about them.\n" +
            "Answer with JSON only. Leave out nothing: use \"\" or 0 for what doesn't apply. In because, tell the player in one sentence what they're up against, and never mention creatures they can't see."
        val SHAPE = buildJsonObject {
            put("type", "object")
            val fields = listOf("allowed" to "boolean", "skill" to "string", "dc" to "integer", "effect" to "string", "target" to "string", "x" to "integer", "y" to "integer", "damage" to "string", "type" to "string", "terrain" to "string", "because" to "string")
            putJsonObject("properties") {
                for ((name, type) in fields) putJsonObject(name) {
                    put("type", type)
                    if (name == "effect") putJsonArray("enum") { StuntEffect.entries.forEach { add(it.name.lowercase()) } }
                    if (name == "skill") putJsonArray("enum") { Skill.entries.forEach { add(it.label) } }
                }
            }
            putJsonArray("required") { fields.forEach { add(it.first) } }
            put("additionalProperties", false)
        }
    }
}
