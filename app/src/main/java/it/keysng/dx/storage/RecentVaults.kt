package it.keysng.dx.storage

import android.content.Context
import android.content.Intent
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

data class RecentVault(val uri: String, val name: String)

/** The last vaults opened on this device (URI and display name only, no secrets). */
class RecentVaults(private val context: Context) {
    // Same file used by previous versions (Activity.getPreferences of MainActivity).
    private val preferences = context.getSharedPreferences("MainActivity", Context.MODE_PRIVATE)

    fun load(): List<RecentVault> {
        val stored = preferences.getString(PREF_RECENT_VAULTS, null)
        val parsed = if (stored != null) {
            runCatching {
                val array = JSONArray(stored)
                List(array.length()) { index ->
                    val item = array.getJSONObject(index)
                    RecentVault(item.getString("uri"), item.optString("name").ifBlank { "Vault" })
                }
            }.getOrDefault(emptyList())
        } else {
            preferences.getString(PREF_VAULT_URI, null)?.let { listOf(RecentVault(it, "Vault")) }.orEmpty()
        }
        return parsed.distinctBy(RecentVault::uri)
            .filter { hasPersistedReadPermission(Uri.parse(it.uri)) }
            .take(MAX_RECENT_VAULTS)
    }

    fun remember(uri: Uri, name: String) {
        val updated = listOf(RecentVault(uri.toString(), name)) + load().filterNot { it.uri == uri.toString() }
        val encoded = JSONArray().apply {
            updated.take(MAX_RECENT_VAULTS).forEach { recent ->
                put(JSONObject().put("uri", recent.uri).put("name", recent.name))
            }
        }
        preferences.edit()
            .putString(PREF_RECENT_VAULTS, encoded.toString())
            .remove(PREF_VAULT_URI)
            .apply()
    }

    fun forget(uri: String) {
        val updated = load().filterNot { it.uri == uri }
        val encoded = JSONArray().apply {
            updated.forEach { put(JSONObject().put("uri", it.uri).put("name", it.name)) }
        }
        preferences.edit().putString(PREF_RECENT_VAULTS, encoded.toString()).apply()
        runCatching {
            context.contentResolver.releasePersistableUriPermission(Uri.parse(uri), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun takePersistablePermission(uri: Uri): Boolean = try {
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        true
    } catch (_: SecurityException) {
        false
    }

    fun hasPersistedReadPermission(uri: Uri): Boolean =
        context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }

    private companion object {
        const val PREF_VAULT_URI = "selected_vault_tree_uri"
        const val PREF_RECENT_VAULTS = "recent_vaults"
        const val MAX_RECENT_VAULTS = 3
    }
}
