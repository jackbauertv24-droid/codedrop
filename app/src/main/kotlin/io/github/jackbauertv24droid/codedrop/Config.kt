package io.github.jackbauertv24droid.codedrop

import android.content.Context
import android.content.SharedPreferences
import android.os.Build

/** The settings. They exist only on this phone, in the app's private storage. */
class Config(private val prefs: SharedPreferences) {
    val name get() = get("name").ifBlank { Build.MODEL ?: "Phone" }
    val server get() = get("server").ifBlank { DEFAULT_SERVER }
    val deviceKey get() = get("device_key")
    val encryptionKey get() = get("encryption_key")

    fun get(key: String): String = prefs.getString(key, "") ?: ""
    fun save(values: Map<String, String>) = prefs.edit().apply { values.forEach { (k, v) -> putString(k, v) } }.apply()

    /** The user's name for a SIM. Android gives a SIM the same number again when it returns to this phone. */
    fun simLabel(subscription: Int) = get("sim_$subscription")

    /** What must be corrected before anything can be sent, or null. */
    fun problem() = check(server, deviceKey, encryptionKey)

    companion object {
        const val DEFAULT_SERVER = "https://api.day.app"

        fun of(ctx: Context) = Config(ctx.getSharedPreferences("settings", Context.MODE_PRIVATE))

        fun check(server: String, deviceKey: String, encryptionKey: String): String? = when {
            !Regex("https://[A-Za-z0-9.-]+(:[0-9]+)?(/[A-Za-z0-9._~/-]*)?").matches(server) -> "The Bark server must be an address starting with https://"
            !Regex("[A-Za-z0-9_-]{4,100}").matches(deviceKey) -> if (deviceKey.isEmpty()) "Enter the Bark device key" else "The Bark device key may contain only letters and digits"
            encryptionKey.toByteArray().size != 32 -> "The encryption key must be exactly 32 characters (it has ${encryptionKey.length})"
            else -> null
        }
    }
}
