package it.keysng.dx.security

import android.content.Context
import it.keysng.dx.model.VaultFormatException

/**
 * Local policy pins, one per vault tree URI, in app-private storage (not part
 * of any backup: `allowBackup=false` and data-extraction rules exclude it).
 */
class PolicyPinStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    // SharedPreferences can retain a failed commit in memory. Refuse further reads
    // of that vault until the process reloads its durable state.
    fun get(vaultUri: String): PolicyPin? {
        if (vaultUri in failedWrites) throw VaultFormatException("Salvataggio della policy fallito. Riavvia l’app.")
        return try {
            preferences.getString(vaultUri, null)?.let { PolicyPin.fromJson(it) }
        } catch (_: Exception) {
            throw VaultFormatException("Policy locale illeggibile. Apertura interrotta per proteggere il vault.")
        }
    }

    fun put(vaultUri: String, pin: PolicyPin) {
        failedWrites.add(vaultUri)
        if (!preferences.edit().putString(vaultUri, pin.toJson()).commit()) {
            throw VaultFormatException("Impossibile salvare la policy locale. Verifica lo spazio disponibile e riavvia l’app.")
        }
        failedWrites.remove(vaultUri)
    }

    private companion object {
        val failedWrites = mutableSetOf<String>()
        const val FILE = "vault_policy_pins"
    }
}
