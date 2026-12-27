package compendium.app.android

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import compendium.app.BuildConfig
import compendium.app.update.Update
import compendium.app.update.UpdateState
import compendium.app.update.Updater
import compendium.app.update.newerRelease
import compendium.app.update.trustedDownload
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

private const val LATEST = "https://api.github.com/repos/Jondude1/DND-Compendium/releases/latest"
private const val HALF_HOUR = 30 * 60 * 1000L

/** Installs new versions straight from this app's own GitHub releases. */
class AndroidUpdater(private val app: Application) : Updater {
    override val version: String = BuildConfig.VERSION_NAME
    override var state by mutableStateOf<UpdateState>(UpdateState.Idle)
        private set
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var lastCheck = -HALF_HOUR

    private fun show(next: UpdateState) = main.post { state = next }

    override fun check(asked: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (state is UpdateState.Downloading || state == UpdateState.Checking) return
        if (!asked && (now - lastCheck < HALF_HOUR || state is UpdateState.Available)) return
        lastCheck = now
        if (asked) state = UpdateState.Checking
        worker.execute {
            val next = try {
                val reply = open(LATEST).run { try { if (responseCode == 404) "" else inputStream.bufferedReader().readText() } finally { disconnect() } }
                newerRelease(reply, BuildConfig.VERSION_CODE)?.let { UpdateState.Available(it) } ?: if (asked) UpdateState.Current else UpdateState.Idle
            } catch (e: IOException) {
                Log.i("Updater", "Couldn't check for updates", e)
                if (asked) UpdateState.Failed("Couldn't reach GitHub. Check your connection and try again.") else UpdateState.Idle
            }
            show(next)
        }
    }

    override fun later() { state = UpdateState.Idle }

    override fun install() {
        val update = (state as? UpdateState.Available)?.update ?: return
        if (!app.packageManager.canRequestPackageInstalls()) {
            // Android asks for this once. Coming back and pressing Update again carries on.
            app.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        state = UpdateState.Downloading(update, 0f)
        worker.execute {
            try {
                val apk = download(update)
                main.post {
                    state = UpdateState.Available(update)
                    val uri = FileProvider.getUriForFile(app, "${app.packageName}.updates", apk)
                    app.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
                }
            } catch (e: IOException) {
                Log.i("Updater", "Couldn't download the update", e)
                show(UpdateState.Failed("The download stopped. Check your connection, then check for updates again."))
            }
        }
    }

    private fun open(address: String) = (URL(address).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000; readTimeout = 30_000
        instanceFollowRedirects = false
        setRequestProperty("Accept", "application/vnd.github+json")
        setRequestProperty("User-Agent", "DND-Compendium/${BuildConfig.VERSION_NAME}")
    }

    private fun download(update: Update): File {
        val dir = File(app.cacheDir, "updates").apply { mkdirs() }
        val file = File(dir, "compendium-${update.build}.apk")
        if (file.exists() && update.bytes > 0 && file.length() == update.bytes) return file
        dir.listFiles()?.forEach { it.delete() }
        var address = update.url
        repeat(6) {
            if (!trustedDownload(address)) throw IOException("Refused to download from $address")
            val connection = open(address).apply { setRequestProperty("Accept", "application/octet-stream") }
            try {
                val code = connection.responseCode
                if (code in 300..399) { address = connection.getHeaderField("Location") ?: throw IOException("Redirect to nowhere"); return@repeat }
                if (code != 200) throw IOException("GitHub answered $code")
                val total = if (update.bytes > 0) update.bytes else connection.contentLengthLong
                val part = File(dir, "download.part")
                connection.inputStream.use { from ->
                    part.outputStream().use { to ->
                        val buffer = ByteArray(64 * 1024); var done = 0L; var shown = 0L
                        while (true) {
                            val n = from.read(buffer)
                            if (n < 0) break
                            to.write(buffer, 0, n); done += n
                            if (total > 0 && done - shown > total / 50) { shown = done; show(UpdateState.Downloading(update, done.toFloat() / total)) }
                        }
                        if (total > 0 && done != total) throw IOException("Got $done of $total bytes")
                    }
                }
                if (!part.renameTo(file)) throw IOException("Couldn't keep the download")
                return file
            } finally { connection.disconnect() }
        }
        throw IOException("Too many redirects")
    }
}
