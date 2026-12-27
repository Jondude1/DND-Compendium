package compendium.app.ai

import compendium.rules.Ability
import compendium.rules.Action
import compendium.rules.Combatant
import compendium.rules.FightState
import kotlinx.serialization.json.*

/** What a model decided. With no [actions], the built-in tactics should choose, and [trouble] says why. */
data class Thought(val actions: List<Action>, val says: String? = null, val trouble: String? = null)

fun interface Asker { fun ask(system: String, prompt: String, shape: JsonObject): Answer }

/** Plays one seat with a model: gives it the scene and the legal choices, and checks what comes back. */
class Mind(private val asker: Asker) {
    /** Waits for the model, so call it off the screen's thread. [brief] says who the model is and what they know. */
    fun think(fight: FightState, brief: String, recent: List<String>): Thought {
        val choices = choicesFor(fight)
        val system = (brief + "\n\n" + HOW).trim()
        val scene = battlefield(fight, recent) + "\n\nWhat you can do:\n" + choices.withIndex().joinToString("\n") { (i, c) -> "${i + 1}. ${c.words}" } + "\n\nWhat does ${fight.deciding.name} do?"
        var prompt = scene
        repeat(2) {
            val words = when (val a = asker.ask(system, prompt, SHAPE)) {
                is Answer.Failed -> return Thought(emptyList(), trouble = a.why)
                is Answer.Words -> a.text
            }
            val o = lastObject(words)
            val pick = (o?.get("choice") as? JsonPrimitive)?.content?.trim()?.toDoubleOrNull()?.toInt()
            if (pick != null && pick in 1..choices.size) return Thought(choices[pick - 1].actions, spoken((o["say"] as? JsonPrimitive)?.contentOrNull).takeIf { fight.deciding.talks })
            prompt = scene + "\n\n" + (if (pick != null) "You answered $pick, which isn't on the list." else "Your last answer couldn't be read.") + " Answer with JSON only, and choose a number from 1 to ${choices.size}."
        }
        return Thought(emptyList(), trouble = "The AI's answers didn't make sense just now.")
    }

    /** Beasts have an Intelligence of 3 or less. */
    private val Combatant.talks get() = canAct && stats.scores.getValue(Ability.INT) > 3

    private fun spoken(line: String?): String? {
        val one = line.orEmpty().replace(Regex("\\s+"), " ").trim().trim('"', '“', '”').trim()
        return if (one.isEmpty()) null else if (one.length <= 160) one else one.take(160).substringBeforeLast(' ') + "…"
    }

    private companion object {
        const val HOW = "You are in the middle of a fight. Play the creature named in the question the way it would really act, using only what it can see and know. " +
            "Choose one numbered choice from the list. You will be asked again until the turn is over, so you can move, act and use a bonus action in turn. " +
            "In \"say\", put one short line the creature says out loud, or an empty string. Most of the time leave it empty. Beasts don't talk. " +
            "Never describe results: the dice decide those.\n" +
            "Answer with JSON only, like {\"choice\": 3, \"say\": \"\"}."
        val SHAPE = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") { putJsonObject("choice") { put("type", "integer") }; putJsonObject("say") { put("type", "string") } }
            putJsonArray("required") { add("choice"); add("say") }
            put("additionalProperties", false)
        }
    }
}

/** The last complete JSON object in [text], whatever is around it. */
fun lastObject(text: String): JsonObject? {
    var found: JsonObject? = null
    var i = text.indexOf('{')
    while (i >= 0) {
        val end = closing(text, i)
        val o = if (end < 0) null else runCatching { Json.parseToJsonElement(text.substring(i, end + 1)) as? JsonObject }.getOrNull()
        if (o != null) found = o
        i = text.indexOf('{', if (o != null) end + 1 else i + 1)
    }
    return found
}

private fun closing(text: String, start: Int): Int {
    var depth = 0; var quoted = false; var i = start
    while (i < text.length) {
        when (text[i]) {
            '\\' -> if (quoted) i++
            '"' -> quoted = !quoted
            '{' -> if (!quoted) depth++
            '}' -> if (!quoted && --depth == 0) return i
        }
        i++
    }
    return -1
}
