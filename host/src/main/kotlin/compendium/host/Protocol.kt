package compendium.host

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonClassDiscriminator
import kotlinx.serialization.json.JsonElement

/**
 * The table protocol, version 1, as the host sees it. The same frames are defined for the website in
 * `web/src/shared/protocol.ts`, and `web/PROTOCOL.md` explains the flow. Keep the three in step.
 */
const val PROTOCOL_VERSION = 1

/** Encodes frames the way the website expects: no nulls, defaults included, unknown fields ignored. */
@OptIn(ExperimentalSerializationApi::class)
val TableJson = Json {
    encodeDefaults = true
    explicitNulls = false
    ignoreUnknownKeys = true
    classDiscriminator = "t"
}

/* ------------------------------------------------------------------ player to host */

@OptIn(ExperimentalSerializationApi::class)
@Serializable
@JsonClassDiscriminator("t")
sealed interface PlayerFrame {
    @Serializable @SerialName("hello")
    data class Hello(val v: Int, val name: String, val pin: String? = null, val resume: String? = null, val client: String? = null) : PlayerFrame

    @Serializable @SerialName("answer")
    data class Answer(val promptId: String, val choice: String? = null, val cell: List<Int>? = null, val text: String? = null) : PlayerFrame

    @Serializable @SerialName("chat")
    data class Chat(val text: String, val ooc: Boolean = false) : PlayerFrame

    @Serializable @SerialName("ping")
    data class Ping(val n: Long) : PlayerFrame
}

private val ID = Regex("^[A-Za-z0-9_.:-]{1,64}$")
private val PIN = Regex("^\\d{4,8}$")
private val BAD_NAME_CHARS = Regex("[\\u0000-\\u001f<>]")

/** Same limits as the website's schema. Returns why a frame is unacceptable, or null. */
fun PlayerFrame.problem(): String? = when (this) {
    is PlayerFrame.Hello -> when {
        v != PROTOCOL_VERSION -> "version"
        name.trim().isEmpty() || name.trim().length > 32 || BAD_NAME_CHARS.containsMatchIn(name) -> "name"
        pin == null && resume == null -> "pin or resume"
        pin != null && !PIN.matches(pin) -> "pin"
        resume != null && resume.length > 128 -> "resume"
        client != null && client.length > 200 -> "client"
        else -> null
    }
    is PlayerFrame.Answer -> when {
        !ID.matches(promptId) -> "promptId"
        choice != null && !ID.matches(choice) -> "choice"
        cell != null && (cell.size != 2 || cell.any { it !in 0..199 }) -> "cell"
        text != null && text.length > 2000 -> "text"
        else -> null
    }
    is PlayerFrame.Chat -> if (text.isEmpty() || text.length > 1000) "text" else null
    is PlayerFrame.Ping -> if (n < 0) "n" else null
}

/** Reads a player frame, or null if it is malformed in any way. */
fun parsePlayerFrame(json: JsonElement): PlayerFrame? =
    runCatching { TableJson.decodeFromJsonElement(PlayerFrame.serializer(), json) }.getOrNull()?.takeIf { it.problem() == null }

/* ------------------------------------------------------------------ host to player */

@Serializable data class CampaignInfo(val name: String)
@Serializable data class SeatRef(val id: String, val hero: String)
@Serializable data class You(val playerId: String, val name: String, val seat: SeatRef? = null)
@Serializable data class Hp(val now: Int, val max: Int, val temp: Int = 0)
@Serializable data class SceneInfo(val title: String, val text: String? = null)

/** Terrain rows use the rules legend plus `?` for unseen squares; light rows use b, d, x. */
@Serializable
data class MapView(
    val name: String,
    val width: Int,
    val height: Int,
    val terrain: List<String>,
    val light: List<String>? = null,
    /** `v` for squares seen right now, `m` for squares only remembered (or unknown, where terrain is `?`). */
    val seen: List<String>? = null,
)

@Serializable
data class TokenView(
    val id: String,
    val name: String,
    val x: Int,
    val y: Int,
    val size: Int = 1,
    /** party, foe or neutral */
    val side: String,
    val seat: String? = null,
    val hp: Hp? = null,
    val health: String? = null,
    val conditions: List<String> = emptyList(),
    val concentrating: String? = null,
)

@Serializable data class TurnView(val round: Int, val order: List<String>, val current: String)

@Serializable
data class LogLine(
    val id: String,
    /** narration, action, roll, speech or system */
    val kind: String,
    val text: String,
    val math: String? = null,
    val who: String? = null,
)

@Serializable data class Feature(val name: String, val text: String? = null, val uses: String? = null)
@Serializable data class Item(val name: String, val qty: Int = 1, val equipped: Boolean = false, val magic: Boolean = false, val attuned: Boolean = false, val text: String? = null)
@Serializable data class KnownSpell(val name: String, val level: Int, val prepared: Boolean = true)
@Serializable data class Abilities(val str: Int, val dex: Int, val con: Int, val int: Int, val wis: Int, val cha: Int)

@Serializable
data class Hero(
    val name: String,
    val species: String? = null,
    val className: String,
    val subclass: String? = null,
    val level: Int,
    val xp: Int? = null,
    val ac: Int,
    val speed: Int,
    val hp: Hp,
    val abilities: Abilities,
    val proficiency: Int,
    /** Spell slots by level: [left, max]. */
    val slots: List<List<Int>> = emptyList(),
    val features: List<Feature> = emptyList(),
    val items: List<Item> = emptyList(),
    val spells: List<KnownSpell> = emptyList(),
)

@Serializable
data class Choice(val id: String, val label: String, val detail: String? = null, val cells: List<List<Int>>? = null)

@Serializable data class FreeText(val placeholder: String = "", val maxLength: Int = 500)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
@JsonClassDiscriminator("t")
sealed interface HostFrame {
    @Serializable @SerialName("welcome")
    data class Welcome(val v: Int = PROTOCOL_VERSION, val campaign: CampaignInfo, val you: You, val resume: String) : HostFrame

    /** Who the player is now, after the DM seats or unseats them. */
    @Serializable @SerialName("you")
    data class Seated(val you: You) : HostFrame

    /** reason: bad_pin, name_taken, kicked, full, closed or version */
    @Serializable @SerialName("denied")
    data class Denied(val reason: String, val text: String? = null) : HostFrame

    @Serializable @SerialName("waiting")
    data class Waiting(val text: String) : HostFrame

    @Serializable @SerialName("view")
    data class View(
        val rev: Long,
        val scene: SceneInfo,
        val map: MapView? = null,
        val tokens: List<TokenView> = emptyList(),
        val turn: TurnView? = null,
        val log: List<LogLine> = emptyList(),
    ) : HostFrame

    @Serializable @SerialName("sheet")
    data class Sheet(val hero: Hero) : HostFrame

    @Serializable @SerialName("prompt")
    data class Prompt(
        val id: String,
        val title: String,
        val text: String? = null,
        val choices: List<Choice> = emptyList(),
        val freeText: FreeText? = null,
        /** ISO-8601 time when the host chooses for the player. */
        val deadline: String? = null,
    ) : HostFrame

    @Serializable @SerialName("promptDone")
    data class PromptDone(val id: String, val result: String? = null) : HostFrame

    @Serializable @SerialName("chat")
    data class Chat(val from: String, val text: String, val ooc: Boolean, val at: String) : HostFrame

    /** level: info or warn */
    @Serializable @SerialName("notice")
    data class Notice(val level: String, val text: String) : HostFrame

    @Serializable @SerialName("pong")
    data class Pong(val n: Long) : HostFrame

    @Serializable @SerialName("bye")
    data class Bye(val reason: String) : HostFrame
}

/* ------------------------------------------------------------------ relay link */

@OptIn(ExperimentalSerializationApi::class)
@Serializable
@JsonClassDiscriminator("t")
sealed interface ToRelay {
    @Serializable @SerialName("open")
    data class Open(val v: Int = PROTOCOL_VERSION, val key: String, val room: String? = null, val secret: String? = null) : ToRelay

    @Serializable @SerialName("to")
    data class To(val conn: String, val msg: JsonElement) : ToRelay

    @Serializable @SerialName("drop")
    data class Drop(val conn: String) : ToRelay

    @Serializable @SerialName("close")
    data object Close : ToRelay
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
@JsonClassDiscriminator("t")
sealed interface FromRelay {
    @Serializable @SerialName("opened")
    data class Opened(val room: String, val secret: String, val conns: List<String>) : FromRelay

    @Serializable @SerialName("conn")
    data class Conn(val conn: String, val open: Boolean) : FromRelay

    @Serializable @SerialName("from")
    data class From(val conn: String, val msg: JsonElement) : FromRelay

    /** code: bad_key, bad_room, bad_frame, too_big or version */
    @Serializable @SerialName("error")
    data class Error(val code: String) : FromRelay
}
