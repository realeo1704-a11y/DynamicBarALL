package com.dynamicbar.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Keeps the keys of the AI services. They are encrypted with a key that never leaves the phone's
 * own key store, in a file that is left out of backups, and go nowhere but to the service they
 * belong to.
 */
class Vault(context: Context) {
    private val store = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    operator fun get(name: String): String? = store.getString(name, null)?.let { kept ->
        runCatching {
            val raw = Base64.decode(kept, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(HOW)
            cipher.init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, raw, 0, IV))
            String(cipher.doFinal(raw, IV, raw.size - IV))
        }.getOrNull()
    }

    operator fun set(name: String, value: String?) {
        if (value.isNullOrBlank()) return store.edit().remove(name).apply()
        val cipher = Cipher.getInstance(HOW).apply { init(Cipher.ENCRYPT_MODE, secret()) }
        store.edit().putString(name, Base64.encodeToString(cipher.iv + cipher.doFinal(value.trim().toByteArray()), Base64.NO_WRAP)).apply()
    }

    fun has(name: String) = store.contains(name)

    private fun secret(): SecretKey {
        val keys = KeyStore.getInstance(STORE).apply { load(null) }
        (keys.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE).apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build(),
            )
        }.generateKey()
    }

    private companion object {
        const val FILE = "vault"
        const val STORE = "AndroidKeyStore"
        const val ALIAS = "siri"
        const val HOW = "AES/GCM/NoPadding"
        const val IV = 12
    }
}
