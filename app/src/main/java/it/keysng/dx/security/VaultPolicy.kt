package it.keysng.dx.security

import it.keysng.dx.model.formatCheck
import it.keysng.dx.model.parsingSafely
import org.json.JSONArray
import org.json.JSONObject

/**
 * Port of Keys NG desktop `storage/policy.py`: a local pin (trust on first use)
 * of the vault policy and the optional signed statement `vault.json.sig`.
 */
data class PolicyPin(
    val requireSignature: Boolean,
    val signer: String?,
    val trustedSigners: List<String>,
    val recipients: List<String>,
    val revision: Int,
    val vaultJsonSha256: String,
) {
    val authorizedSigners: Set<String>
        get() = trustedSigners.toMutableSet().apply { signer?.let(::add) }

    fun toJson(): String = JSONObject()
        .put("require_signature", requireSignature)
        .put("signer", signer ?: JSONObject.NULL)
        .put("trusted_signers", JSONArray(trustedSigners))
        .put("recipients", JSONArray(recipients))
        .put("revision", revision)
        .put("vault_json_sha256", vaultJsonSha256)
        .toString()

    companion object {
        fun fromConfig(config: VaultConfig, vaultJsonSha256: String, revision: Int) = PolicyPin(
            requireSignature = config.requireSignature,
            signer = config.signer?.let(Fingerprints::normalize),
            trustedSigners = config.trustedSigners.map(Fingerprints::normalize).toSortedSet().toList(),
            recipients = config.recipients.map(Fingerprints::normalize).toSortedSet().toList(),
            revision = revision,
            vaultJsonSha256 = vaultJsonSha256,
        )

        fun fromJson(json: String): PolicyPin {
            val data = JSONObject(json)
            fun list(key: String): List<String> {
                val array = data.optJSONArray(key) ?: return emptyList()
                return (0 until array.length()).map { Fingerprints.normalize(array.getString(it)) }
            }
            return PolicyPin(
                requireSignature = data.optBoolean("require_signature", true),
                signer = if (data.isNull("signer")) null else Fingerprints.normalize(data.getString("signer")),
                trustedSigners = list("trusted_signers"),
                recipients = list("recipients"),
                revision = data.optInt("revision", 0),
                vaultJsonSha256 = data.optString("vault_json_sha256", ""),
            )
        }
    }
}

enum class PolicyChangeKind { SIGNATURE_DISABLED, TRUSTED_SIGNER_ADDED, RECIPIENT_ADDED, SIGNER_CHANGED }

data class PolicyChange(val kind: PolicyChangeKind, val value: String = "")

/** A `vault.json.sig` statement whose signature the provider verified. */
data class VerifiedStatement(val revision: Int, val vaultJsonSha256: String, val signerFingerprint: String)

sealed interface PolicyDecision {
    /** Nothing pinned yet: trust on first use. */
    data class FirstUse(val pin: PolicyPin) : PolicyDecision

    /** No weakening. [pin] is non-null when the stored pin must be refreshed. */
    data class Unchanged(val pin: PolicyPin?) : PolicyDecision

    /** Weakening authenticated by a newer statement signed by an already trusted key. */
    data class AcceptedBySignature(val pin: PolicyPin) : PolicyDecision

    /** Unauthenticated weakening: requires explicit user approval. */
    data class NeedsApproval(val changes: List<PolicyChange>, val pinIfAccepted: PolicyPin) : PolicyDecision
}

object VaultPolicy {
    const val STATEMENT_FILE = "vault.json.sig"
    private const val STATEMENT_PURPOSE = "keys-ng-vault-policy"

    fun weakeningChanges(pinned: PolicyPin, current: VaultConfig): List<PolicyChange> {
        val changes = mutableListOf<PolicyChange>()
        if (pinned.requireSignature && !current.requireSignature) {
            changes += PolicyChange(PolicyChangeKind.SIGNATURE_DISABLED)
        }
        val trusted = pinned.trustedSigners.toSet()
        current.trustedSigners.map(Fingerprints::normalize).toSortedSet().filterNot(trusted::contains).forEach {
            changes += PolicyChange(PolicyChangeKind.TRUSTED_SIGNER_ADDED, it)
        }
        val recipients = pinned.recipients.toSet()
        current.recipients.map(Fingerprints::normalize).toSortedSet().filterNot(recipients::contains).forEach {
            changes += PolicyChange(PolicyChangeKind.RECIPIENT_ADDED, it)
        }
        val signer = current.signer?.let(Fingerprints::normalize)
        if (signer != null && signer != pinned.signer && signer !in pinned.authorizedSigners) {
            changes += PolicyChange(PolicyChangeKind.SIGNER_CHANGED, signer)
        }
        return changes
    }

    /** Whether the caller should verify `vault.json.sig` before calling [decide]. */
    fun statementNeeded(pinned: PolicyPin?, current: VaultConfig): Boolean =
        pinned == null || weakeningChanges(pinned, current).isNotEmpty()

    /**
     * Decides how to treat the current policy. [statement] must already be
     * verified (valid signature, signer fingerprint resolved) or null.
     */
    fun decide(
        pinned: PolicyPin?,
        current: VaultConfig,
        vaultJsonSha256: String,
        statement: VerifiedStatement?,
    ): PolicyDecision {
        val matchingStatement = statement?.takeIf { it.vaultJsonSha256.equals(vaultJsonSha256, ignoreCase = true) }
        if (pinned == null) {
            // The statement cannot vouch for itself: it only seeds the replay counter, and only
            // when it is signed by a key that the policy it describes authorizes.
            val authorized = PolicyPin.fromConfig(current, vaultJsonSha256, 0).authorizedSigners
            val seed = matchingStatement?.takeIf { Fingerprints.normalize(it.signerFingerprint) in authorized }
            return PolicyDecision.FirstUse(PolicyPin.fromConfig(current, vaultJsonSha256, seed?.revision ?: 0))
        }
        val changes = weakeningChanges(pinned, current)
        if (changes.isEmpty()) {
            val refreshed = if (!vaultJsonSha256.equals(pinned.vaultJsonSha256, ignoreCase = true)) {
                PolicyPin.fromConfig(current, vaultJsonSha256, pinned.revision)
            } else {
                null
            }
            return PolicyDecision.Unchanged(refreshed)
        }
        if (matchingStatement != null &&
            Fingerprints.normalize(matchingStatement.signerFingerprint) in pinned.authorizedSigners &&
            matchingStatement.revision > pinned.revision
        ) {
            return PolicyDecision.AcceptedBySignature(
                PolicyPin.fromConfig(current, vaultJsonSha256, matchingStatement.revision),
            )
        }
        return PolicyDecision.NeedsApproval(changes, PolicyPin.fromConfig(current, vaultJsonSha256, pinned.revision))
    }

    /** Parses the JSON signed inside `vault.json.sig`; returns (revision, vault_json_sha256). */
    fun parseStatement(json: String): Pair<Int, String> = parsingSafely("vault.json.sig") {
        val data = JSONObject(json)
        val revision = data.getInt("revision")
        val digest = data.getString("vault_json_sha256")
        formatCheck(data.optString("purpose") == STATEMENT_PURPOSE && data.opt("schema") == 1 && revision >= 1) {
            "vault.json.sig non è una dichiarazione di policy valida"
        }
        revision to digest
    }
}
