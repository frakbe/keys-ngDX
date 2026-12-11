package it.keysng.dx.security

import it.keysng.dx.model.VaultFormatException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultPolicyTest {
    private val a = "A".repeat(40)
    private val b = "B".repeat(40)
    private val c = "C".repeat(40)

    private fun config(
        require: Boolean = true,
        signer: String? = a,
        trusted: List<String> = listOf(a),
        recipients: List<String> = listOf(a),
    ) = VaultConfig(recipients, signer, trusted, require, "standard")

    private val baseSha = "0".repeat(64)
    private val newSha = "1".repeat(64)
    private val pin = PolicyPin.fromConfig(config(), baseSha, revision = 3)

    @Test
    fun firstUsePinsPolicy() {
        val decision = VaultPolicy.decide(null, config(), baseSha, null)
        assertTrue(decision is PolicyDecision.FirstUse)
        assertEquals(0, (decision as PolicyDecision.FirstUse).pin.revision)
    }

    @Test
    fun firstUseSeedsRevisionOnlyFromAuthorizedMatchingStatement() {
        val good = VaultPolicy.decide(null, config(), baseSha, VerifiedStatement(7, baseSha, a))
        assertEquals(7, (good as PolicyDecision.FirstUse).pin.revision)
        val foreign = VaultPolicy.decide(null, config(), baseSha, VerifiedStatement(7, baseSha, c))
        assertEquals(0, (foreign as PolicyDecision.FirstUse).pin.revision)
        val stale = VaultPolicy.decide(null, config(), baseSha, VerifiedStatement(7, newSha, a))
        assertEquals(0, (stale as PolicyDecision.FirstUse).pin.revision)
    }

    @Test
    fun strengtheningIsAdoptedSilently() {
        val stronger = config(recipients = emptyList<String>() + a)
        val decision = VaultPolicy.decide(pin, stronger, newSha, null)
        assertTrue(decision is PolicyDecision.Unchanged)
        assertEquals(newSha, (decision as PolicyDecision.Unchanged).pin!!.vaultJsonSha256)
        assertNull((VaultPolicy.decide(pin, config(), baseSha, null) as PolicyDecision.Unchanged).pin)
    }

    @Test
    fun detectsEveryWeakening() {
        val weaker = config(require = false, signer = c, trusted = listOf(a, b), recipients = listOf(a, c))
        val kinds = VaultPolicy.weakeningChanges(pin, weaker).map { it.kind }
        assertEquals(
            listOf(
                PolicyChangeKind.SIGNATURE_DISABLED,
                PolicyChangeKind.TRUSTED_SIGNER_ADDED,
                PolicyChangeKind.RECIPIENT_ADDED,
                PolicyChangeKind.SIGNER_CHANGED,
            ),
            kinds,
        )
    }

    @Test
    fun weakeningNeedsApprovalUnlessNewerTrustedStatement() {
        val weaker = config(trusted = listOf(a, b))
        assertTrue(VaultPolicy.decide(pin, weaker, newSha, null) is PolicyDecision.NeedsApproval)
        // Replay of an old (or equal) revision is refused.
        assertTrue(VaultPolicy.decide(pin, weaker, newSha, VerifiedStatement(3, newSha, a)) is PolicyDecision.NeedsApproval)
        // Signed by a key the pinned policy does not trust.
        assertTrue(VaultPolicy.decide(pin, weaker, newSha, VerifiedStatement(4, newSha, b)) is PolicyDecision.NeedsApproval)
        // Statement for different vault.json bytes.
        assertTrue(VaultPolicy.decide(pin, weaker, newSha, VerifiedStatement(4, baseSha, a)) is PolicyDecision.NeedsApproval)
        val ok = VaultPolicy.decide(pin, weaker, newSha, VerifiedStatement(4, newSha, a))
        assertEquals(4, (ok as PolicyDecision.AcceptedBySignature).pin.revision)
    }

    @Test
    fun pinRoundTripsThroughJson() {
        assertEquals(pin, PolicyPin.fromJson(pin.toJson()))
    }

    @Test
    fun parsesStatement() {
        val (revision, digest) = VaultPolicy.parseStatement(
            """{"purpose":"keys-ng-vault-policy","revision":3,"schema":1,"vault_json_sha256":"$baseSha"}""",
        )
        assertEquals(3, revision)
        assertEquals(baseSha, digest)
        assertThrows(VaultFormatException::class.java) {
            VaultPolicy.parseStatement("""{"purpose":"other","revision":3,"schema":1,"vault_json_sha256":"$baseSha"}""")
        }
    }
}
