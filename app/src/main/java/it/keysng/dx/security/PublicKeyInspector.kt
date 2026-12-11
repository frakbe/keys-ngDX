package it.keysng.dx.security

import org.bouncycastle.openpgp.PGPPublicKeyRingCollection
import org.bouncycastle.openpgp.PGPUtil
import org.bouncycastle.openpgp.operator.bc.BcKeyFingerprintCalculator
import java.io.ByteArrayInputStream
import java.util.Locale

/** Fingerprint and key IDs of one public key ring returned by the provider. */
data class KeyRingInfo(val primaryFingerprint: String, val keyIds: Set<Long>)

/**
 * Parses public keys (binary or ASCII armored) to compute fingerprints locally.
 *
 * The OpenPGP provider API only reports the 64-bit key ID of a signer. Keys NG
 * authorizes signers by full primary-key fingerprint, so the app asks the
 * provider for the key ring holding that key ID and computes the fingerprints
 * itself instead of trusting a short ID.
 */
object PublicKeyInspector {
    fun inspect(encoded: ByteArray): List<KeyRingInfo> {
        val input = PGPUtil.getDecoderStream(ByteArrayInputStream(encoded))
        val rings = PGPPublicKeyRingCollection(input, BcKeyFingerprintCalculator())
        return rings.keyRings.asSequence().map { ring ->
            KeyRingInfo(
                primaryFingerprint = ring.publicKey.fingerprint.toHex(),
                keyIds = ring.publicKeys.asSequence().map { it.keyID }.toSet(),
            )
        }.toList()
    }

    /**
     * Returns the primary fingerprint of the single ring that contains [keyId],
     * or null when no ring (or more than one ring) contains it.
     */
    fun primaryFingerprintFor(encoded: ByteArray, keyId: Long): String? {
        val matches = inspect(encoded).filter { keyId in it.keyIds }
        return matches.singleOrNull()?.primaryFingerprint
    }

    private fun ByteArray.toHex(): String = joinToString("") { String.format(Locale.ROOT, "%02X", it) }
}
