package it.keysng.dx.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fixture: GnuPG 2.4 ed25519 primary key + ed25519 signing subkey + cv25519 encryption subkey. */
class PublicKeyInspectorTest {
    private val key = requireNotNull(javaClass.classLoader?.getResourceAsStream("signer-key.asc")).use { it.readBytes() }
    private val primary = "228B2285393C3881AB83EB8E137AD26CD11E6D2D"
    private val signingSubkey = java.lang.Long.parseUnsignedLong("ADDDB554C29093ED", 16)
    private val encryptionSubkey = java.lang.Long.parseUnsignedLong("B8F67C3CA405ACB8", 16)

    @Test
    fun computesPrimaryFingerprintAndKeyIds() {
        val ring = PublicKeyInspector.inspect(key).single()
        assertEquals(primary, ring.primaryFingerprint)
        assertTrue(Fingerprints.keyId(primary) in ring.keyIds)
        assertTrue(signingSubkey in ring.keyIds)
        assertTrue(encryptionSubkey in ring.keyIds)
    }

    @Test
    fun mapsSubkeySignatureToPrimary() {
        assertEquals(primary, PublicKeyInspector.primaryFingerprintFor(key, signingSubkey))
        assertEquals(primary, PublicKeyInspector.primaryFingerprintFor(key, Fingerprints.keyId(primary)))
        assertNull(PublicKeyInspector.primaryFingerprintFor(key, 0x1234L))
    }
}
