package compendium.app.ai

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI

data class WebRequest(val url: String, val headers: Map<String, String>, val body: String?) {
    /** Leaves out the headers, because they can hold a key. */
    override fun toString() = "WebRequest($url)"
}

/** [status] is 0 when nothing came back, and then [problem] says why. */
data class WebReply(val status: Int, val body: String, val problem: String? = null)

fun interface Web { fun send(request: WebRequest): WebReply }

/** Plain requests. It never follows a redirect, so a key can't be carried off to another address. */
class PlainWeb(private val patience: Int = 90_000) : Web {
    override fun send(request: WebRequest): WebReply = try {
        val c = URI(request.url).toURL().openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects = false
            c.connectTimeout = 10_000
            c.readTimeout = patience
            for ((name, value) in request.headers) c.setRequestProperty(name, value)
            if (request.body != null) {
                c.requestMethod = "POST"
                c.setRequestProperty("Content-Type", "application/json")
                val bytes = request.body.toByteArray()
                c.doOutput = true
                c.setFixedLengthStreamingMode(bytes.size)
                c.outputStream.use { it.write(bytes) }
            }
            val status = c.responseCode
            WebReply(status, (if (status >= 400) c.errorStream else c.inputStream)?.use { it.upTo(2_000_000) } ?: "")
        } finally { c.disconnect() }
    } catch (e: SocketTimeoutException) {
        WebReply(0, "", "It took too long to answer.")
    } catch (e: IOException) {
        WebReply(0, "", "It couldn't be reached.")
    } catch (e: IllegalArgumentException) {
        WebReply(0, "", "That address doesn't work.")
    } catch (e: java.net.URISyntaxException) {
        WebReply(0, "", "That address doesn't work.")
    } catch (e: SecurityException) {
        WebReply(0, "", "This phone doesn't allow that address.")
    }

    private fun InputStream.upTo(limit: Int): String {
        val out = ByteArrayOutputStream(); val buffer = ByteArray(16_384)
        while (out.size() < limit) { val n = read(buffer); if (n < 0) break; out.write(buffer, 0, n) }
        return out.toByteArray().toString(Charsets.UTF_8)
    }
}
