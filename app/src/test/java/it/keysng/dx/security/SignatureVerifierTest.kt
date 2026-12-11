package it.keysng.dx.security

import it.keysng.dx.crypto.SignatureInfo
import it.keysng.dx.crypto.SignatureStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SignatureVerifierTest {
    private val trusted = "228B2285393C3881AB83EB8E137AD26CD11E6D2D"
    private val other = "B".repeat(40)
    private val strict = VaultConfig(listOf(trusted), trusted, listOf(trusted), true, "standard")
    private val relaxed = strict.copy(requireSignature = false)
    private val valid = SignatureInfo(SignatureStatus.VALID_UNCONFIRMED, 0x1234L)

    private fun reason(check: SignatureCheck) = (check as SignatureCheck.Rejected).reason

    @Test
    fun unencryptedIsAlwaysRejected() {
        assertEquals(RejectionReason.NOT_ENCRYPTED, reason(SignatureVerifier.check(strict, false, valid, trusted)))
        assertEquals(RejectionReason.NOT_ENCRYPTED, reason(SignatureVerifier.check(relaxed, false, valid, trusted)))
    }

    @Test
    fun trustedSignerAccepted() {
        val check = SignatureVerifier.check(strict, true, valid, trusted.lowercase())
        assertEquals(trusted, (check as SignatureCheck.Trusted).signerFingerprint)
    }

    @Test
    fun strictPolicyRejections() {
        assertEquals(RejectionReason.UNSIGNED, reason(SignatureVerifier.check(strict, true, SignatureInfo(SignatureStatus.NONE, null), null)))
        assertEquals(RejectionReason.INVALID_SIGNATURE, reason(SignatureVerifier.check(strict, true, SignatureInfo(SignatureStatus.KEY_REVOKED, 1L), trusted)))
        assertEquals(RejectionReason.SIGNER_KEY_MISSING, reason(SignatureVerifier.check(strict, true, SignatureInfo(SignatureStatus.KEY_MISSING, 1L), null)))
        assertEquals(RejectionReason.SIGNER_KEY_MISSING, reason(SignatureVerifier.check(strict, true, valid, null)))
        assertEquals(RejectionReason.UNTRUSTED_SIGNER, reason(SignatureVerifier.check(strict, true, valid, other)))
    }

    @Test
    fun relaxedPolicyAcceptsEncryptedObjects() {
        val check = SignatureVerifier.check(relaxed, true, SignatureInfo(SignatureStatus.NONE, null), null)
        assertTrue(check is SignatureCheck.NotRequired)
    }
}
