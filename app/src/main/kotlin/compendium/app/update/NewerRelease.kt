package compendium.app.update

import java.net.URI
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

data class Update(val build: Int, val version: String, val url: String, val bytes: Long, val notes: String)

@Serializable private data class Release(val tag_name: String, val body: String? = null, val assets: List<Asset> = emptyList())
@Serializable private data class Asset(val name: String, val browser_download_url: String, val size: Long = 0)

private val json = Json { ignoreUnknownKeys = true }
private val tag = Regex("""v\d+\.\d+\.(\d+)""")

/** Reads GitHub's latest release and returns it if it has an APK newer than the [installed] build. */
fun newerRelease(reply: String, installed: Int): Update? {
    val release = runCatching { json.decodeFromString(Release.serializer(), reply) }.getOrNull() ?: return null
    val build = tag.matchEntire(release.tag_name)?.groupValues?.get(1)?.toIntOrNull() ?: return null
    val apk = release.assets.find { it.name.endsWith(".apk") } ?: return null
    if (build <= installed || !trustedDownload(apk.browser_download_url)) return null
    return Update(build, release.tag_name.removePrefix("v"), apk.browser_download_url, apk.size, release.body.orEmpty().trim())
}

/** GitHub hands downloads to its own file servers. Nothing else is followed. */
fun trustedDownload(url: String): Boolean {
    val uri = runCatching { URI(url) }.getOrNull() ?: return false
    val host = uri.host ?: return false
    return uri.scheme == "https" && (host == "github.com" || host.endsWith(".githubusercontent.com"))
}
