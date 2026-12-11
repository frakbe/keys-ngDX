package it.keysng.dx.security

import it.keysng.dx.model.VaultFormatException
import it.keysng.dx.model.formatCheck
import it.keysng.dx.model.parsingSafely
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * The clear-text vault policy (`vault.json`), parsed with the same rules as
 * Keys NG desktop (`storage/config.py`): the key set is frozen and unknown keys
 * are rejected.
 */
data class VaultConfig(
    val recipients: List<String>,
    val signer: String?,
    val trustedSigners: List<String>,
    val requireSignature: Boolean,
    val catalogPrivacy: String,
)

object VaultConfigParser {
    private val ALLOWED_KEYS = setOf(
        "schema", "recipients", "signer", "trusted_signers", "require_signature", "catalog_privacy",
    )
    private val PRIVACY_LEVELS = setOf("minimal", "standard", "full")

    fun parse(json: String): VaultConfig = parsingSafely("vault.json") {
        val root = JSONObject(json)
        val unknown = root.keys().asSequence().filterNot(ALLOWED_KEYS::contains).toList()
        formatCheck(unknown.isEmpty()) { "vault.json contiene chiavi non supportate" }
        formatCheck(root.opt("schema") == 1) { "Schema di vault.json non supportato" }

        val recipientsValue = root.opt("recipients")
        formatCheck(recipientsValue is JSONArray) { "In vault.json i destinatari devono essere un elenco di impronte" }
        val recipients = (recipientsValue as JSONArray).strings("destinatari")

        val trustedValue = if (root.has("trusted_signers")) root.get("trusted_signers") else JSONArray()
        formatCheck(trustedValue is JSONArray) { "In vault.json trusted_signers deve essere un elenco di impronte" }
        val trusted = (trustedValue as JSONArray).strings("trusted_signers")

        val requireValue = if (root.has("require_signature")) root.get("require_signature") else true
        formatCheck(requireValue is Boolean) { "In vault.json require_signature deve essere true o false" }
        val requireSignature = requireValue as Boolean

        val signer = if (!root.has("signer") || root.isNull("signer")) {
            null
        } else {
            val value = root.get("signer")
            formatCheck(value is String) { "In vault.json signer deve essere un'impronta o null" }
            value as String
        }

        val privacy = if (root.has("catalog_privacy")) root.get("catalog_privacy") else "standard"
        formatCheck(privacy is String && privacy in PRIVACY_LEVELS) { "Livello catalog_privacy non supportato" }

        formatCheck(recipients.isNotEmpty()) { "Il vault deve avere almeno un destinatario" }
        if (requireSignature) {
            formatCheck(signer != null) { "Il vault richiede le firme ma non indica il firmatario" }
            formatCheck(trusted.isNotEmpty()) { "Il vault richiede le firme ma non indica firmatari attendibili" }
            trusted.forEach { fingerprint ->
                formatCheck(Fingerprints.isValid(fingerprint)) {
                    "trusted_signers contiene un'impronta non valida (servono 40 o 64 cifre esadecimali)"
                }
            }
        }

        VaultConfig(
            recipients = recipients,
            signer = signer,
            trustedSigners = trusted,
            requireSignature = requireSignature,
            catalogPrivacy = privacy as String,
        )
    }

    private fun JSONArray.strings(label: String): List<String> = (0 until length()).map { index ->
        val value = get(index)
        if (value !is String) throw VaultFormatException("In vault.json l'elenco $label contiene valori non testuali")
        value
    }
}

object Fingerprints {
    private val HEX = Regex("[0-9A-Fa-f]+")

    fun normalize(fingerprint: String): String = fingerprint.uppercase(Locale.ROOT)

    fun isValid(fingerprint: String): Boolean =
        (fingerprint.length == 40 || fingerprint.length == 64) && HEX.matches(fingerprint)

    /**
     * 64-bit key ID of a primary key: the low 8 bytes of a v4 fingerprint, the
     * high 8 bytes of a v6 fingerprint (RFC 9580, 5.5.4).
     */
    fun keyId(fingerprint: String): Long {
        require(isValid(fingerprint)) { "Impronta non valida" }
        val hex = if (fingerprint.length == 40) fingerprint.substring(24) else fingerprint.substring(0, 16)
        return java.lang.Long.parseUnsignedLong(hex, 16)
    }

    fun keyIdHex(keyId: Long): String = String.format(Locale.ROOT, "%016X", keyId)

    /** Groups of four characters, as shown by GnuPG and PGPony. */
    fun pretty(fingerprint: String): String = normalize(fingerprint).chunked(4).joinToString(" ")
}
