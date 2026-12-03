package com.immerlex.core.secret

import android.content.Context

/**
 * Guardian Open Platform 的开发者 key。与 AI key 同一套加密存储，
 * 设备密钥库建不出来时只在内存里留一份，绝不退回明文。
 */
class GuardianKeyStore(context: Context) {

    private val store = SecretStore(context, KEY)

    fun key(): String = store.value()

    fun save(value: String) = store.save(value)

    private companion object {
        const val KEY = "guardian_key"
    }
}
