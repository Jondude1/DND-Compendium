package compendium.app.android

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import compendium.app.ai.KeyVault
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Keeps AI keys encrypted. The key that locks them is made inside the phone's own keystore and never leaves it,
 * and [dir] is left out of backups, so a copy of the files is no use anywhere else.
 */
class PhoneVault(private val dir: File) : KeyVault {
    private fun file(id: String) = File(dir, id.filter { it.isLetterOrDigit() || it == '-' })

    private fun lock(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build(),
            )
        }.generateKey()
    }

    @Synchronized
    override fun put(id: String, key: String) {
        val cipher = Cipher.getInstance(HOW).apply { init(Cipher.ENCRYPT_MODE, lock()) }
        val sealed = cipher.doFinal(key.toByteArray())
        dir.mkdirs()
        file(id).writeText(listOf(cipher.iv, sealed).joinToString(":") { Base64.encodeToString(it, Base64.NO_WRAP) })
    }

    @Synchronized
    override fun get(id: String): String? = runCatching {
        val (iv, sealed) = file(id).readText().split(":").map { Base64.decode(it, Base64.NO_WRAP) }
        Cipher.getInstance(HOW).apply { init(Cipher.DECRYPT_MODE, lock(), GCMParameterSpec(128, iv)) }.doFinal(sealed).toString(Charsets.UTF_8)
    }.getOrNull()

    @Synchronized
    override fun forget(id: String) { file(id).delete() }

    private companion object {
        const val ALIAS = "compendium-ai"
        const val HOW = "AES/GCM/NoPadding"
    }
}
