package com.aether.home.system

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Verschlüsselt kleine Geheimnisse (Passwörter, API-Schlüssel aus Skill-Einstellungen) mit einem Schlüssel
 * aus dem Android-Keystore. Der Schlüssel verlässt das Gerät nie; Backups enthalten nur den unlesbaren Text.
 */
object SecretBox {
    const val PREFIX = "enc1:"
    private const val ALIAS = "aether.skill.secrets"

    fun isSealed(value: String) = value.startsWith(PREFIX)

    fun seal(plain: String): String {
        if (plain.isEmpty() || isSealed(plain)) return plain
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
            PREFIX + Base64.encodeToString(cipher.iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        }.getOrDefault(plain) // ohne Keystore (sehr alte/defekte Geräte) bleibt es wie bisher lesbar gespeichert
    }

    /** Entschlüsselt; nicht verschlüsselte Altwerte kommen unverändert zurück, kaputte als leerer Text. */
    fun open(value: String): String {
        if (!isSealed(value)) return value
        return runCatching {
            val bytes = Base64.decode(value.removePrefix(PREFIX), Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            }
            cipher.doFinal(bytes, 12, bytes.size - 12).toString(Charsets.UTF_8)
        }.getOrDefault("")
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
        }.generateKey()
    }
}
