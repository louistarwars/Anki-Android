// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.notionbridge

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import timber.log.Timber
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The Notion integration token, encrypted with an AES-GCM key of the Android Keystore (which can't be
 * exported), in [Context.getNoBackupFilesDir]: it is never in the preferences, the backups or the
 * exports, and never logged.
 */
class NotionTokenStore(
    context: Context,
) {
    private val file = File(context.noBackupFilesDir, FILE_NAME)

    /** Whether a token was saved (without decrypting it) */
    val isConfigured: Boolean get() = file.exists()

    /** The token, or `null` if none was saved or it can't be decrypted (a restored device, for example) */
    fun get(): String? {
        if (!file.exists()) return null
        return try {
            val (iv, encrypted) = file.readText().split(SEPARATOR).map { Base64.decode(it, Base64.NO_WRAP) }
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, iv))
            String(cipher.doFinal(encrypted), Charsets.UTF_8)
        } catch (e: Exception) {
            Timber.tag(NotionClient.LOG_TAG).w("the saved token can't be read: %s", e.javaClass.simpleName)
            null
        }
    }

    fun set(token: String) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        file.parentFile?.mkdirs()
        file.writeText(Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + SEPARATOR + Base64.encodeToString(encrypted, Base64.NO_WRAP))
    }

    fun clear() {
        file.delete()
    }

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator
            .getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
            .apply {
                init(
                    KeyGenParameterSpec
                        .Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        .build(),
                )
            }.generateKey()
    }

    companion object {
        private const val FILE_NAME = "notion_bridge_token"
        private const val KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "notion_bridge_token"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val TAG_BITS = 128
        private const val SEPARATOR = ":"
    }
}
