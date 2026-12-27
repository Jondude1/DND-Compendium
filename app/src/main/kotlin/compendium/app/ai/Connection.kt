package compendium.app.ai

import java.net.URI
import kotlinx.serialization.Serializable

@Serializable
enum class Kind { CLAUDE, SERVER }

/** One place a model lives. Its key is never in here: that stays in the [KeyVault]. */
@Serializable
data class Connection(val id: String, val kind: Kind, val name: String, val address: String = "", val model: String)

/** Keeps keys somewhere safer than a plain file. */
interface KeyVault {
    fun put(id: String, key: String)

    /** Null when there is no key, or when it can't be read any more, for example on a new phone. */
    fun get(id: String): String?
    fun forget(id: String)
}

/** Finishes a server address the way people type it: adds http or https and the /v1 at the end. */
fun tidyAddress(typed: String): String {
    var a = typed.trim().trimEnd('/')
    if ("://" !in a) a = (if (atHome(a.substringBefore('/').substringBefore(':'))) "http://" else "https://") + a
    a = a.removeSuffix("/chat/completions").trimEnd('/')
    return if (a.endsWith("/v1")) a else "$a/v1"
}

/** Why [address] can't be used, or null when it can. Plain http is only for your own network. */
fun addressProblem(address: String): String? {
    val uri = runCatching { URI(address) }.getOrNull()
    val host = uri?.host
    return when {
        host.isNullOrBlank() -> "That doesn't look like an address."
        uri.userInfo != null -> "Leave the name and password out of the address."
        uri.scheme == "https" -> null
        uri.scheme != "http" -> "The address has to start with http or https."
        !atHome(host) -> "Use https for a server outside your own network, so nobody can read along."
        else -> null
    }
}

/** True for this device, a home or private network, and Tailscale. */
private fun atHome(host: String): Boolean {
    val name = host.lowercase()
    val parts = name.split('.')
    val numbers = parts.map { it.toIntOrNull() ?: -1 }
    if (parts.size == 4 && numbers.all { it in 0..255 }) {
        val (a, b) = numbers
        return a == 10 || a == 127 || (a == 192 && b == 168) || (a == 172 && b in 16..31) || (a == 100 && b in 64..127)
    }
    return (parts.size == 1 && name.isNotEmpty() && name.all { it.isLetterOrDigit() || it == '-' }) || listOf(".local", ".lan", ".home.arpa", ".ts.net").any { name.endsWith(it) }
}
