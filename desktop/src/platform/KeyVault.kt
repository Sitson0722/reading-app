package com.duiye.reader.platform

import android.content.Context

/** API Key：存在设置目录里单独的文件中，目录与文件都只允许本人读写。 */
class KeyVault(context: Context) {
    private val secret = context.getSharedPreferences("secret", Context.MODE_PRIVATE)
    val has get() = secret.contains("k")
    fun read(): String = secret.getString("k", null).orEmpty()
    fun write(key: String) { if (key.isEmpty()) secret.edit().remove("k").apply() else secret.edit().putString("k", key).apply() }
}
