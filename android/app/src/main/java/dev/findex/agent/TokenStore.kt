package dev.findex.agent

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The search API Token, encrypted with an AES key that never leaves the Android Keystore.
 * The password itself is never stored.
 */
object TokenStore {
    private const val PREFS = "search"
    private const val KEY_ALIAS = "findex-search-token"
    private const val GCM_TAG_BITS = 128

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return gen.generateKey()
    }

    fun save(context: Context, token: String) {
        if (Demo.on) return
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val sealed = cipher.iv + cipher.doFinal(token.toByteArray())
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            putString("token", Base64.encodeToString(sealed, Base64.NO_WRAP))
        }
    }

    fun load(context: Context): String? {
        if (Demo.on) return Demo.TOKEN
        val stored = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("token", null) ?: return null
        return try {
            val sealed = Base64.decode(stored, Base64.NO_WRAP)
            val iv = sealed.copyOfRange(0, 12)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(sealed.copyOfRange(12, sealed.size)))
        } catch (e: java.security.GeneralSecurityException) {
            clear(context) // key lost (e.g. restored backup): log in again
            null
        }
    }

    fun clear(context: Context) {
        if (Demo.on) return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { remove("token") }
    }
}
