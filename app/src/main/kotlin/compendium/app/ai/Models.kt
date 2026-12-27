package compendium.app.ai

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import compendium.seats.ModelClient
import java.io.File
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.*

sealed interface Answer {
    data class Words(val text: String, val tokensIn: Int = 0, val tokensOut: Int = 0) : Answer

    /** [why] is written for the person holding the phone. */
    data class Failed(val why: String) : Answer
}

/** What has been asked since the app started. */
data class Used(val questions: Int = 0, val tokensIn: Int = 0, val tokensOut: Int = 0)

private const val CLAUDE = "https://api.anthropic.com/v1"
private const val VERSION = "2026-10-21"

/** Room for the answer and for any thinking before it, which counts against the same limit. */
private const val ROOM = 4096

/** The connected models. Asking one waits for its answer, so never do it on the screen's thread. */
class Models(dir: File, private val vault: KeyVault, private val web: Web = PlainWeb(), private val pause: (Long) -> Unit = Thread::sleep) : ModelClient {
    private val file = File(dir, "connections.json")
    private val list = ListSerializer(Connection.serializer())
    var connections by mutableStateOf(runCatching { Json.decodeFromString(list, file.readText()) }.getOrDefault(emptyList())); private set
    var used by mutableStateOf(Used()); private set

    operator fun get(id: String): Connection? = connections.find { it.id == id }

    /** Adds or replaces a connection. A null [key] leaves any key it already has. */
    fun put(connection: Connection, key: String?) {
        if (key != null) vault.put(connection.id, key)
        keep(if (get(connection.id) == null) connections + connection else connections.map { if (it.id == connection.id) connection else it })
    }

    fun forget(id: String) { vault.forget(id); keep(connections.filter { it.id != id }) }

    private fun keep(next: List<Connection>) {
        connections = next
        file.parentFile?.mkdirs()
        file.writeText(Json.encodeToString(list, next))
    }

    /** How `seats` asks a model for words. */
    override fun complete(modelLabel: String, prompt: String): String = when (val a = ask(modelLabel, "", prompt)) {
        is Answer.Words -> a.text
        is Answer.Failed -> throw IllegalStateException(a.why)
    }

    /** Asks one question. [shape] is the JSON schema the answer should follow; check the answer anyway. */
    fun ask(id: String, system: String, prompt: String, shape: JsonObject? = null): Answer {
        val connection = get(id) ?: return Answer.Failed("That AI connection has been removed.")
        val key = vault.get(id)
        if (key == null && connection.kind == Kind.CLAUDE) return Answer.Failed("${connection.name}'s key can't be read on this device. Add it again.")
        var strict = shape != null
        var reply = web.send(question(connection, key, system, prompt, shape.takeIf { strict }))
        if (reply.status == 400 && (strict || connection.kind == Kind.CLAUDE)) {
            // Older models and some servers don't know about shapes or effort.
            strict = false
            reply = web.send(question(connection, key, system, prompt, null, plain = true))
        } else if (reply.status in listOf(408, 409, 429) || reply.status >= 500) {
            pause(1500)
            reply = web.send(question(connection, key, system, prompt, shape))
        }
        return read(connection, reply).also { if (it is Answer.Words) count(it) }
    }

    @Synchronized
    private fun count(a: Answer.Words) { used = Used(used.questions + 1, used.tokensIn + a.tokensIn, used.tokensOut + a.tokensOut) }

    /** The models a connection could use, newest first, as ids and names. */
    fun offered(connection: Connection, key: String?): Result<List<Pair<String, String>>> {
        val secret = key ?: vault.get(connection.id)
        val reply = web.send(WebRequest(base(connection) + "/models" + if (connection.kind == Kind.CLAUDE) "?limit=100" else "", headers(connection, secret), null))
        if (reply.status != 200) return Result.failure(IllegalStateException(trouble(connection, reply)))
        val found = runCatching {
            Json.parseToJsonElement(reply.body).jsonObject["data"]!!.jsonArray.map { it.jsonObject }.map { m ->
                val model = m["id"]!!.jsonPrimitive.content
                model to (m["display_name"]?.jsonPrimitive?.contentOrNull ?: model)
            }
        }.getOrNull()
        return if (found == null) Result.failure(IllegalStateException("That address answered, but not like an AI server.")) else Result.success(found)
    }

    private fun base(c: Connection) = if (c.kind == Kind.CLAUDE) CLAUDE else c.address

    private fun headers(c: Connection, key: String?): Map<String, String> = when {
        c.kind == Kind.CLAUDE -> mapOf("x-api-key" to key.orEmpty(), "anthropic-version" to VERSION)
        key.isNullOrBlank() -> emptyMap()
        else -> mapOf("Authorization" to "Bearer $key")
    }

    private fun question(c: Connection, key: String?, system: String, prompt: String, shape: JsonObject?, plain: Boolean = false): WebRequest {
        fun says(role: String, words: String) = buildJsonObject { put("role", role); put("content", words) }
        val body = buildJsonObject {
            put("model", c.model)
            put("max_tokens", ROOM)
            if (c.kind == Kind.CLAUDE) {
                if (system.isNotBlank()) put("system", system)
                putJsonArray("messages") { add(says("user", prompt)) }
                if (!plain) putJsonObject("output_config") {
                    put("effort", "low")
                    if (shape != null) putJsonObject("format") { put("type", "json_schema"); put("schema", shape) }
                }
            } else {
                putJsonArray("messages") { if (system.isNotBlank()) add(says("system", system)); add(says("user", prompt)) }
                if (shape != null) putJsonObject("response_format") {
                    put("type", "json_schema")
                    putJsonObject("json_schema") { put("name", "answer"); put("strict", true); put("schema", shape) }
                }
            }
        }
        return WebRequest(base(c) + if (c.kind == Kind.CLAUDE) "/messages" else "/chat/completions", headers(c, key), body.toString())
    }

    private fun read(c: Connection, reply: WebReply): Answer {
        if (reply.status != 200) return Answer.Failed(trouble(c, reply))
        val o = runCatching { Json.parseToJsonElement(reply.body).jsonObject }.getOrNull() ?: return Answer.Failed("${c.name} answered with something that isn't AI output.")
        return runCatching {
            val usage = o["usage"] as? JsonObject
            fun tokens(name: String) = usage?.get(name)?.jsonPrimitive?.intOrNull ?: 0
            if (c.kind == Kind.CLAUDE) {
                val stop = o["stop_reason"]?.jsonPrimitive?.contentOrNull
                if (stop != "end_turn" && stop != "stop_sequence") return Answer.Failed(if (stop == "refusal") "${c.name} declined to answer." else "${c.name}'s answer was cut off.")
                Answer.Words(o["content"]!!.jsonArray.map { it.jsonObject }.filter { it["type"]?.jsonPrimitive?.content == "text" }.joinToString("") { it["text"]!!.jsonPrimitive.content }, tokens("input_tokens"), tokens("output_tokens"))
            } else {
                val choice = o["choices"]!!.jsonArray.first().jsonObject
                if (choice["finish_reason"]?.jsonPrimitive?.contentOrNull == "length") return Answer.Failed("${c.name}'s answer was cut off.")
                Answer.Words(choice["message"]!!.jsonObject["content"]!!.jsonPrimitive.content, tokens("prompt_tokens"), tokens("completion_tokens"))
            }
        }.getOrElse { Answer.Failed("${c.name} answered in a way this app doesn't understand.") }
    }

    /** What went wrong, in plain words. The server's own message is only used when it adds something. */
    private fun trouble(c: Connection, reply: WebReply): String {
        val said = runCatching { Json.parseToJsonElement(reply.body).jsonObject["error"]!!.let { (it as? JsonObject)?.get("message") ?: it }.jsonPrimitive.content }.getOrNull()?.take(200)
        return when (reply.status) {
            0 -> "${c.name}: ${reply.problem ?: "It couldn't be reached."}"
            in 300..399 -> "${c.name} sent the app somewhere else, so it stopped. Check the address."
            401, 403 -> "${c.name} didn't accept the key. Check it and add it again."
            402 -> "${c.name} says the account needs credit."
            404 -> "${c.name} doesn't have the model ${c.model}. Choose another."
            429 -> "${c.name} says that's too many questions for now."
            in 500..599 -> "${c.name} is busy or having trouble right now."
            else -> "${c.name} refused the question" + (said?.let { ": $it" } ?: ".")
        }
    }
}
