package com.duiye.reader.platform

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** API Key：用系统密钥库里的 AES 密钥加密后再落盘。 */
class KeyVault(context: Context) {
    private val secret = context.getSharedPreferences("secret", Context.MODE_PRIVATE)
    val has get() = secret.contains("k")

    private fun aes(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey("duiye", null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder("duiye", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build()
            )
        }.generateKey()
    }

    fun read(): String {
        val v = secret.getString("k", null) ?: return ""
        return runCatching {
            val (iv, data) = v.split(':').map { Base64.decode(it, Base64.NO_WRAP) }
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, aes(), GCMParameterSpec(128, iv))
            String(c.doFinal(data))
        }.getOrDefault("")
    }

    /** 空串表示清除。 */
    fun write(key: String) {
        if (key.isEmpty()) { secret.edit().remove("k").apply(); return }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, aes())
        val b64 = { b: ByteArray -> Base64.encodeToString(b, Base64.NO_WRAP) }
        secret.edit().putString("k", b64(c.iv) + ":" + b64(c.doFinal(key.toByteArray()))).apply()
    }
}
