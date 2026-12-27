package compendium.app.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Keeps map pictures in the app's own storage, one per map. The picture is copied in and shrunk, so it
 * still shows if the original is deleted from the phone, and it never leaves the device.
 */
class BackdropStore(files: File) {
    private val dir = File(files, "backdrops")

    private fun file(key: String) = File(dir, "$key.jpg")

    /** Copies the picture at [uri] in as [key]'s picture. False if it can't be read as a picture. */
    suspend fun save(context: Context, uri: Uri, key: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return@runCatching false
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching false
            val read = BitmapFactory.Options().apply { inSampleSize = Backdrop.sampleSize(bounds.outWidth, bounds.outHeight) }
            val raw = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, read) } ?: return@runCatching false
            val (w, h) = Backdrop.savedSize(raw.width, raw.height)
            val bitmap = if (w == raw.width && h == raw.height) raw else Bitmap.createScaledBitmap(raw, w, h, true).also { raw.recycle() }
            dir.mkdirs()
            // Written beside the old picture and swapped in, so a failed save never leaves half a file.
            val part = File(dir, "$key.part")
            part.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            bitmap.recycle()
            part.renameTo(file(key)) || run { part.delete(); false }
        }.getOrDefault(false)
    }

    suspend fun load(key: String): ImageBitmap? = withContext(Dispatchers.IO) {
        val f = file(key)
        if (!f.isFile) null else runCatching { BitmapFactory.decodeFile(f.path)?.asImageBitmap() }.getOrNull()
    }

    fun remove(key: String) { file(key).delete() }
}
