package it.keysng.dx.security

import it.keysng.dx.model.VaultFormatException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultConfigTest {
    private val fp = "228B2285393C3881AB83EB8E137AD26CD11E6D2D"

    private fun json(extra: String = "", require: Boolean = true) =
        """{"schema":1,"recipients":["$fp"],"signer":"$fp","trusted_signers":["$fp"],
           "require_signature":$require,"catalog_privacy":"standard"$extra}"""

    @Test
    fun parsesDesktopConfig() {
        val config = VaultConfigParser.parse(json())
        assertTrue(config.requireSignature)
        assertEquals(listOf(fp), config.trustedSigners)
        assertEquals(fp, config.signer)
    }

    @Test
    fun rejectsUnknownKeysLikeDesktop() {
        // tree_startup_view in vault.json would make Keys NG desktop refuse the vault.
        assertThrows(VaultFormatException::class.java) {
            VaultConfigParser.parse(json(""","tree_startup_view":"compact""""))
        }
    }

    @Test
    fun requireSignatureNeedsSignerAndTrustedSigners() {
        assertThrows(VaultFormatException::class.java) {
            VaultConfigParser.parse("""{"schema":1,"recipients":["$fp"],"signer":null,"trusted_signers":[],"require_signature":true}""")
        }
        val relaxed = VaultConfigParser.parse("""{"schema":1,"recipients":["$fp"],"signer":null,"trusted_signers":[],"require_signature":false}""")
        assertFalse(relaxed.requireSignature)
    }

    @Test
    fun rejectsWrongTypes() {
        assertThrows(VaultFormatException::class.java) {
            VaultConfigParser.parse("""{"schema":1,"recipients":"$fp","signer":null,"require_signature":false}""")
        }
        assertThrows(VaultFormatException::class.java) {
            VaultConfigParser.parse("""{"schema":1,"recipients":["$fp"],"signer":"$fp","trusted_signers":["$fp"],"require_signature":"yes"}""")
        }
        assertThrows(VaultFormatException::class.java) {
            VaultConfigParser.parse("""{"schema":1,"recipients":["$fp"],"signer":"$fp","trusted_signers":["ABCD"],"require_signature":true}""")
        }
    }

    @Test
    fun keyIdFromFingerprint() {
        assertEquals(0x137AD26CD11E6D2DL, Fingerprints.keyId(fp))
        val v6 = "CB186C4F0609A697E4D52DFA6C722B0C1F1E27C18A56708F6525EC27BAD9ACC9"
        assertEquals(java.lang.Long.parseUnsignedLong("CB186C4F0609A697", 16), Fingerprints.keyId(v6))
        assertEquals("228B 2285 393C 3881 AB83 EB8E 137A D26C D11E 6D2D", Fingerprints.pretty(fp))
    }
}
