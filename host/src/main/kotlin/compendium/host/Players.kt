package compendium.host

import kotlinx.serialization.Serializable
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Someone who has joined the table. Only hashes are kept: the PIN through PBKDF2, the resume token
 * through SHA-256. The record can be saved with the campaign and loaded later.
 */
@Serializable
data class PlayerRecord(
    val id: String,
    val name: String,
    val pinSalt: String,
    val pinHash: String,
    val resumeHash: String,
    val seat: String? = null,
    val kicked: Boolean = false,
    /** Times of recent wrong PINs, in epoch milliseconds. */
    val badPins: List<Long> = emptyList(),
)

/** What happened when someone said hello. */
sealed interface Admission {
    data class Admitted(val player: PlayerRecord, val resume: String, val isNew: Boolean) : Admission
    data class Refused(val reason: String, val text: String) : Admission
}

/** The table's players. Not thread-safe: use it from the host's own thread. */
class PlayerBook(
    records: List<PlayerRecord> = emptyList(),
    /** PBKDF2 rounds. Lower only in tests. */
    private val rounds: Int = 120_000,
    private val maxPlayers: Int = 12,
    private val random: SecureRandom = SecureRandom(),
) {
    private val players = LinkedHashMap<String, PlayerRecord>().apply { records.forEach { put(it.id, it) } }

    val all: List<PlayerRecord> get() = players.values.toList()
    operator fun get(id: String): PlayerRecord? = players[id]
    fun bySeat(seat: String): PlayerRecord? = players.values.firstOrNull { it.seat == seat && !it.kicked }

    /** Checks a hello and returns the player, creating them when the name is new. */
    fun admit(hello: PlayerFrame.Hello, nowMs: Long): Admission {
        val name = hello.name.trim()
        val known = players.values.firstOrNull { it.name.equals(name, ignoreCase = true) }
        if (known == null) {
            val pin = hello.pin ?: return Admission.Refused("bad_pin", "Pick a PIN to join.")
            if (players.values.count { !it.kicked } >= maxPlayers) return Admission.Refused("full", "This table is full.")
            val salt = bytes(16)
            val resume = token()
            val record = PlayerRecord(
                id = "p-" + hex(bytes(4)),
                name = name,
                pinSalt = b64(salt),
                pinHash = b64(pbkdf2(pin, salt)),
                resumeHash = b64(sha256(resume)),
            )
            players[record.id] = record
            return Admission.Admitted(record, resume, isNew = true)
        }
        if (known.kicked) return Admission.Refused("kicked", "The DM removed you from this table.")
        val recent = known.badPins.filter { nowMs - it < LOCKOUT_MS }
        val byResume = hello.resume != null && same(sha256(hello.resume), unb64(known.resumeHash))
        if (!byResume) {
            if (recent.size >= MAX_BAD_PINS) {
                players[known.id] = known.copy(badPins = recent)
                return Admission.Refused("bad_pin", "Too many wrong PINs. Try again in 10 minutes.")
            }
            val pin = hello.pin
            if (pin == null || !same(pbkdf2(pin, unb64(known.pinSalt)), unb64(known.pinHash))) {
                players[known.id] = known.copy(badPins = recent + nowMs)
                return Admission.Refused("bad_pin", "That PIN doesn't match this name.")
            }
        }
        val resume = token()
        val updated = known.copy(resumeHash = b64(sha256(resume)), badPins = emptyList())
        players[known.id] = updated
        return Admission.Admitted(updated, resume, isNew = false)
    }

    fun seat(playerId: String, seat: String?): PlayerRecord? {
        val p = players[playerId] ?: return null
        if (seat != null) players.replaceAll { _, r -> if (r.seat == seat && r.id != playerId) r.copy(seat = null) else r }
        return p.copy(seat = seat).also { players[playerId] = it }
    }

    fun kick(playerId: String): PlayerRecord? {
        val p = players[playerId] ?: return null
        return p.copy(kicked = true, seat = null).also { players[playerId] = it }
    }

    fun unkick(playerId: String): PlayerRecord? {
        val p = players[playerId] ?: return null
        return p.copy(kicked = false).also { players[playerId] = it }
    }

    private fun pbkdf2(pin: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, rounds, 256)
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun bytes(n: Int) = ByteArray(n).also(random::nextBytes)
    private fun token() = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes(24))

    companion object {
        const val MAX_BAD_PINS = 5
        const val LOCKOUT_MS = 10 * 60_000L

        private fun sha256(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray())
        private fun same(a: ByteArray, b: ByteArray) = MessageDigest.isEqual(a, b)
        private fun b64(b: ByteArray) = Base64.getEncoder().encodeToString(b)
        private fun unb64(s: String) = Base64.getDecoder().decode(s)
        private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    }
}
