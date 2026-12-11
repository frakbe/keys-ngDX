package it.keysng.dx.security

import it.keysng.dx.crypto.SignatureInfo
import it.keysng.dx.crypto.SignatureStatus

/** Outcome of applying the vault signature policy to one decrypted object. */
sealed interface SignatureCheck {
    /** Signed by a key listed in `trusted_signers`. */
    data class Trusted(val signerFingerprint: String) : SignatureCheck

    /** The vault does not require signatures; [status] is informational only. */
    data class NotRequired(val status: SignatureStatus) : SignatureCheck

    data class Rejected(val reason: RejectionReason, val detail: String = "") : SignatureCheck
}

enum class RejectionReason { NOT_ENCRYPTED, UNSIGNED, INVALID_SIGNATURE, SIGNER_KEY_MISSING, UNTRUSTED_SIGNER }

object SignatureVerifier {
    /**
     * Applies the policy of Keys NG desktop (`Vault._verify`): when signatures are
     * required, the provider must report a valid signature and the signer's
     * primary-key fingerprint must be in `trusted_signers`.
     *
     * [resolvedSignerFingerprint] is the primary fingerprint the app computed
     * from the provider's key ring for [signature]'s key ID, or null if unknown.
     */
    fun check(
        config: VaultConfig,
        encrypted: Boolean,
        signature: SignatureInfo,
        resolvedSignerFingerprint: String?,
    ): SignatureCheck {
        if (!encrypted) return SignatureCheck.Rejected(RejectionReason.NOT_ENCRYPTED)
        if (!config.requireSignature) return SignatureCheck.NotRequired(signature.status)
        return checkSigner(config.trustedSigners, signature, resolvedSignerFingerprint)
    }

    /** Signature check against an explicit set of authorized primary fingerprints. */
    fun checkSigner(
        authorized: Collection<String>,
        signature: SignatureInfo,
        resolvedSignerFingerprint: String?,
    ): SignatureCheck {
        when (signature.status) {
            SignatureStatus.NONE -> return SignatureCheck.Rejected(RejectionReason.UNSIGNED)
            SignatureStatus.KEY_MISSING -> return SignatureCheck.Rejected(RejectionReason.SIGNER_KEY_MISSING)
            SignatureStatus.VALID_CONFIRMED, SignatureStatus.VALID_UNCONFIRMED -> Unit
            else -> return SignatureCheck.Rejected(RejectionReason.INVALID_SIGNATURE, signature.status.name)
        }
        if (signature.keyId == null || resolvedSignerFingerprint == null) {
            return SignatureCheck.Rejected(RejectionReason.SIGNER_KEY_MISSING)
        }
        val signer = Fingerprints.normalize(resolvedSignerFingerprint)
        val trusted = authorized.map(Fingerprints::normalize).toSet()
        return if (signer in trusted) {
            SignatureCheck.Trusted(signer)
        } else {
            SignatureCheck.Rejected(RejectionReason.UNTRUSTED_SIGNER, signer)
        }
    }
}
