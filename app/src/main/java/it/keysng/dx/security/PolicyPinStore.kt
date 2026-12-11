package it.keysng.dx.security

import android.content.Context

/**
 * Local policy pins, one per vault tree URI, in app-private storage (not part
 * of any backup: `allowBackup=false` and data-extraction rules exclude it).
 */
class PolicyPinStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun get(vaultUri: String): PolicyPin? =
        preferences.getString(vaultUri, null)?.let { stored ->
            runCatching { PolicyPin.fromJson(stored) }.getOrNull()
        }

    /** Writes synchronously: a pin must not be lost if the process dies right after. */
    fun put(vaultUri: String, pin: PolicyPin) {
        preferences.edit().putString(vaultUri, pin.toJson()).commit()
    }

    private companion object {
        const val FILE = "vault_policy_pins"
    }
}
