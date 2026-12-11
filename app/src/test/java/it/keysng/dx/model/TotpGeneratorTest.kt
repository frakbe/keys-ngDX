package it.keysng.dx.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** Test vectors from RFC 6238, appendix B. */
class TotpGeneratorTest {
    private fun token(secret: String, algorithm: String) =
        TotpField(secret = secret, issuer = "", accountName = "", algorithm = algorithm, digits = 8, period = 30)

    private val sha1 = token("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", "SHA1")
    private val sha256 = token("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZA====", "SHA256")
    private val sha512 = token(
        "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNA=",
        "SHA512",
    )

    @Test
    fun rfc6238Vectors() {
        assertEquals("94287082", TotpGenerator.code(sha1, 59))
        assertEquals("46119246", TotpGenerator.code(sha256, 59))
        assertEquals("90693936", TotpGenerator.code(sha512, 59))
        assertEquals("07081804", TotpGenerator.code(sha1, 1_111_111_109))
        assertEquals("68084774", TotpGenerator.code(sha256, 1_111_111_109))
        assertEquals("25091201", TotpGenerator.code(sha512, 1_111_111_109))
        assertEquals("65353130", TotpGenerator.code(sha1, 20_000_000_000))
        assertEquals("77737706", TotpGenerator.code(sha256, 20_000_000_000))
        assertEquals("47863826", TotpGenerator.code(sha512, 20_000_000_000))
    }

    @Test
    fun sixDigitsAndSecretFormatting() {
        val token = sha1.copy(digits = 6, secret = "gezd gnbv-gy3t qojq gezd gnbv gy3t qojq")
        assertEquals("287082", TotpGenerator.code(token, 59))
    }

    @Test
    fun rejectsInvalidSecretsAndParameters() {
        assertThrows(IllegalArgumentException::class.java) { TotpGenerator.code(sha1.copy(secret = "1!"), 59) }
        assertThrows(IllegalArgumentException::class.java) { TotpGenerator.code(sha1.copy(digits = 9), 59) }
        assertThrows(IllegalArgumentException::class.java) { TotpGenerator.code(sha1.copy(algorithm = "MD5"), 59) }
    }
}
