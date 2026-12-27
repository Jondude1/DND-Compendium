package compendium.app.ai

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

/** A connection being added or changed. The key only lives here until it is stored, and is never written to a log or a screen. */
data class Draft(val id: String?, val kind: Kind, val name: String = "", val address: String = "", val key: String = "", val offered: List<Pair<String, String>>? = null) {
    override fun toString() = "Draft($kind)"
}

/** Everything behind the AI players page. [changed] runs when a connection changes. */
class AiDesk(val models: Models, private val changed: () -> Unit) {
    var draft by mutableStateOf<Draft?>(null); private set

    /** What it's waiting for, in words. */
    var busy by mutableStateOf<String?>(null); private set
    var problem by mutableStateOf<String?>(null); private set

    /** How the last test of each connection went. */
    var checks by mutableStateOf<Map<String, String>>(emptyMap()); private set
    private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun add(kind: Kind) { draft = Draft(null, kind); problem = null }
    fun edit(change: (Draft) -> Draft) { draft = draft?.let(change) }
    fun close() { draft = null; problem = null }

    /** Lists the models again so that another can be picked. */
    fun change(id: String) { val c = models[id] ?: return; draft = Draft(id, c.kind, c.name, c.address); find() }

    private fun Draft.connection(model: String = "") = Connection(
        id ?: "", kind, name.trim().take(40).ifEmpty { if (kind == Kind.CLAUDE) "Claude" else "My server" }, if (kind == Kind.SERVER) tidyAddress(address) else "", model,
    )

    fun find() {
        val d = draft ?: return
        if (busy != null) return
        problem = when {
            d.kind == Kind.CLAUDE && d.key.isBlank() && d.id == null -> "Paste your key first."
            d.kind == Kind.SERVER && d.address.isBlank() -> "Type the server's address first."
            d.kind == Kind.SERVER -> addressProblem(tidyAddress(d.address))
            else -> null
        }
        if (problem != null) return
        busy = "Looking for models"
        background.launch {
            val found = runCatching { models.offered(d.connection(), d.key.trim().ifEmpty { null }) }.getOrElse { Result.failure(it) }
            if (draft?.id == d.id && draft?.kind == d.kind) found.fold(
                { if (it.isEmpty()) problem = "It answered, but it has no models yet." else draft = draft?.copy(offered = it) },
                { problem = it.message ?: "That didn't work." },
            )
            busy = null
        }
    }

    fun choose(model: String) {
        val d = draft ?: return
        val c = d.connection(model).let { if (d.id == null) it.copy(id = UUID.randomUUID().toString().take(8), name = fresh(it.name)) else it }
        val stored = runCatching { models.put(c, d.key.trim().ifEmpty { null }) }
        if (stored.isFailure) { problem = "This device couldn't store the key safely, so nothing was saved."; return }
        close(); changed(); check(c.id)
    }

    /** Two connections never share a name, because the name is all you see when picking seats. */
    private fun fresh(name: String): String = generateSequence(1) { it + 1 }.map { if (it == 1) name else "$name $it" }.first { n -> models.connections.none { it.name == n } }

    fun remove(id: String) { models.forget(id); checks = checks - id; changed() }

    /** Asks a tiny question in the same form the game uses. */
    fun check(id: String) {
        val c = models[id] ?: return
        if (busy != null) return
        busy = "Testing ${c.name}"
        background.launch {
            val began = System.nanoTime()
            val shape = buildJsonObject {
                put("type", "object")
                putJsonObject("properties") { putJsonObject("choice") { put("type", "integer") }; putJsonObject("say") { put("type", "string") } }
                putJsonArray("required") { add("choice"); add("say") }
                put("additionalProperties", false)
            }
            val answer = runCatching { models.ask(id, "Answer with JSON only, like {\"choice\": 1, \"say\": \"\"}.", "1. Leave\n2. Stay and play\n\nChoose 2.", shape) }.getOrElse { Answer.Failed("That didn't work.") }
            val seconds = String.format(Locale.US, "%.1f", (System.nanoTime() - began) / 1e9)
            checks = checks + (id to when (answer) {
                is Answer.Failed -> answer.why
                is Answer.Words -> if ((lastObject(answer.text)?.get("choice") as? JsonPrimitive)?.content == "2") "Works. It answered in $seconds seconds."
                    else "It answered, but not in the way the game needs. Another model may do better."
            })
            changed()
            busy = null
        }
    }
}
