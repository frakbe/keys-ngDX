package it.keysng.dx.crypto

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Parcelable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.openintents.openpgp.IOpenPgpService2
import org.openintents.openpgp.OpenPgpDecryptionResult
import org.openintents.openpgp.OpenPgpError
import org.openintents.openpgp.OpenPgpSignatureResult
import org.openintents.openpgp.util.OpenPgpApi
import org.openintents.openpgp.util.OpenPgpServiceConnection
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlin.coroutines.resume

enum class SignatureStatus {
    NONE,
    VALID_CONFIRMED,
    VALID_UNCONFIRMED,
    KEY_MISSING,
    INVALID,
    KEY_REVOKED,
    KEY_EXPIRED,
    INSECURE,
    NOT_INTENDED_RECIPIENT,
    UNKNOWN,
}

data class SignatureInfo(val status: SignatureStatus, val keyId: Long?)

/** Plaintext returned by the provider. Call [wipe] once it has been parsed. */
class DecryptedMessage(
    val plaintext: ByteArray,
    val encrypted: Boolean,
    val signature: SignatureInfo,
) {
    fun wipe() = plaintext.fill(0)
}

sealed interface ProviderResponse<out T> {
    data class Success<T>(val value: T) : ProviderResponse<T>
    data class InteractionRequired(val pendingIntent: PendingIntent) : ProviderResponse<Nothing>
    data class Failure(val providerMessage: String?) : ProviderResponse<Nothing>
}

private class WipingByteArrayOutputStream(initialSize: Int) : ByteArrayOutputStream(initialSize) {
    fun wipe() {
        buf.fill(0)
        reset()
    }
}

/**
 * Boundary around a separate OpenPGP provider (PGPony by default), using the
 * OpenKeychain-compatible API. No key material or passphrase is handled here.
 *
 * Calls are synchronous binder calls executed on [Dispatchers.IO]; user
 * interaction (consent, unlock) is returned to the caller as a PendingIntent.
 */
class OpenPgpProviderClient(
    context: Context,
    val providerPackage: String = PGPONY_PACKAGE,
) {
    private val appContext = context.applicationContext

    @Volatile
    private var service: IOpenPgpService2? = null
    private var connection: OpenPgpServiceConnection? = null

    val isConnected: Boolean get() = service != null

    /** Binds to the provider service; Android starts it on demand. Returns false on failure. */
    suspend fun connect(): Boolean {
        disconnect()
        if (providerPackage != PGPONY_PACKAGE || !isTrustedProvider(appContext)) return false
        return suspendCancellableCoroutine { continuation ->
            val newConnection = OpenPgpServiceConnection(
                appContext,
                providerPackage,
                object : OpenPgpServiceConnection.OnBound {
                    override fun onBound(boundService: IOpenPgpService2) {
                        service = boundService
                        if (continuation.isActive) continuation.resume(true)
                    }

                    override fun onError(error: Exception) {
                        service = null
                        if (continuation.isActive) continuation.resume(false)
                    }
                },
            )
            connection = newConnection
            newConnection.bindToService()
        }
    }

    fun disconnect() {
        try {
            connection?.unbindFromService()
        } catch (_: IllegalArgumentException) {
            // A failed bind has no active service connection to unbind.
        }
        connection = null
        service = null
    }

    /**
     * Decrypts and/or verifies [input]. The caller decides whether an
     * unencrypted (signed-only) message is acceptable via [DecryptedMessage.encrypted].
     */
    suspend fun decryptVerify(input: ByteArray, requestData: Intent): ProviderResponse<DecryptedMessage> =
        withContext(Dispatchers.IO) {
            val boundService = service ?: return@withContext ProviderResponse.Failure(null)
            requestData.action = OpenPgpApi.ACTION_DECRYPT_VERIFY
            val output = WipingByteArrayOutputStream(maxOf(4_096, input.size * 2))
            val result = try {
                OpenPgpApi(appContext, boundService).executeApi(requestData, ByteArrayInputStream(input), output)
            } catch (_: Exception) {
                output.wipe()
                return@withContext ProviderResponse.Failure(null)
            }
            when (result.getIntExtra(OpenPgpApi.RESULT_CODE, OpenPgpApi.RESULT_CODE_ERROR)) {
                OpenPgpApi.RESULT_CODE_SUCCESS -> try {
                    val decryption = result.parcelable<OpenPgpDecryptionResult>(OpenPgpApi.RESULT_DECRYPTION)
                    val signature = result.parcelable<OpenPgpSignatureResult>(OpenPgpApi.RESULT_SIGNATURE)
                    ProviderResponse.Success(
                        DecryptedMessage(
                            plaintext = output.toByteArray(),
                            encrypted = decryption?.result == OpenPgpDecryptionResult.RESULT_ENCRYPTED,
                            signature = signature.toInfo(),
                        ),
                    )
                } finally {
                    output.wipe()
                }

                OpenPgpApi.RESULT_CODE_USER_INTERACTION_REQUIRED -> {
                    output.wipe()
                    result.interactionOrFailure()
                }

                else -> {
                    output.wipe()
                    // Provider messages are shown but never logged.
                    ProviderResponse.Failure(result.parcelable<OpenPgpError>(OpenPgpApi.RESULT_ERROR)?.message)
                }
            }
        }

    /**
     * Returns the public key ring (binary or armored) that contains [keyId], or
     * null if the provider does not have it. Interaction is never started for
     * this call: a missing key must not open a key-server search unasked.
     */
    suspend fun getPublicKey(keyId: Long): ByteArray? = withContext(Dispatchers.IO) {
        val boundService = service ?: return@withContext null
        val request = Intent(OpenPgpApi.ACTION_GET_KEY)
            .putExtra(OpenPgpApi.EXTRA_KEY_ID, keyId)
            .putExtra(OpenPgpApi.EXTRA_REQUEST_ASCII_ARMOR, true)
        val output = ByteArrayOutputStream()
        val result = try {
            OpenPgpApi(appContext, boundService).executeApi(request, null as InputStream?, output)
        } catch (_: Exception) {
            return@withContext null
        }
        if (result.getIntExtra(OpenPgpApi.RESULT_CODE, OpenPgpApi.RESULT_CODE_ERROR) != OpenPgpApi.RESULT_CODE_SUCCESS) {
            return@withContext null
        }
        output.toByteArray().takeIf { it.isNotEmpty() }
    }

    private fun Intent.interactionOrFailure(): ProviderResponse<Nothing> {
        val pendingIntent = parcelable<PendingIntent>(OpenPgpApi.RESULT_INTENT)
        return if (pendingIntent == null) ProviderResponse.Failure(null) else ProviderResponse.InteractionRequired(pendingIntent)
    }

    private fun OpenPgpSignatureResult?.toInfo(): SignatureInfo {
        if (this == null) return SignatureInfo(SignatureStatus.NONE, null)
        val status = when (result) {
            OpenPgpSignatureResult.RESULT_NO_SIGNATURE -> SignatureStatus.NONE
            OpenPgpSignatureResult.RESULT_VALID_KEY_CONFIRMED -> SignatureStatus.VALID_CONFIRMED
            OpenPgpSignatureResult.RESULT_VALID_KEY_UNCONFIRMED -> SignatureStatus.VALID_UNCONFIRMED
            OpenPgpSignatureResult.RESULT_KEY_MISSING -> SignatureStatus.KEY_MISSING
            OpenPgpSignatureResult.RESULT_INVALID_SIGNATURE -> SignatureStatus.INVALID
            OpenPgpSignatureResult.RESULT_INVALID_KEY_REVOKED -> SignatureStatus.KEY_REVOKED
            OpenPgpSignatureResult.RESULT_INVALID_KEY_EXPIRED -> SignatureStatus.KEY_EXPIRED
            OpenPgpSignatureResult.RESULT_INVALID_KEY_INSECURE -> SignatureStatus.INSECURE
            OpenPgpSignatureResult.RESULT_INVALID_NOT_INTENDED_RECIPIENT -> SignatureStatus.NOT_INTENDED_RECIPIENT
            else -> SignatureStatus.UNKNOWN
        }
        val id = keyId.takeIf { status != SignatureStatus.NONE && it != 0L }
        return SignatureInfo(status, id)
    }

    @Suppress("DEPRECATION")
    private inline fun <reified T : Parcelable> Intent.parcelable(key: String): T? =
        if (Build.VERSION.SDK_INT >= 33) getParcelableExtra(key, T::class.java) else getParcelableExtra(key)

    companion object {
        const val PGPONY_PACKAGE = "com.pgpony.android"

        // Current APK certificates published at https://github.com/norsehorse-dev/PGPonyAndroid
        private val trustedCertificates = setOf(
            "446bf9e621222a40c66cd2476e1a97105ccb2a9b16a01a91c1c7eb90765b50dc", // GitHub / F-Droid
            "f6f6b90ed8366b13f9457a1a19526d20ea618e2ab920ee8d55f9895654153188", // Google Play
        )

        @Suppress("DEPRECATION")
        fun isTrustedProvider(context: Context): Boolean = try {
            val pm = context.packageManager
            val signatures = if (Build.VERSION.SDK_INT >= 28) {
                pm.getPackageInfo(PGPONY_PACKAGE, android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES)
                    .signingInfo?.apkContentsSigners
            } else {
                pm.getPackageInfo(PGPONY_PACKAGE, android.content.pm.PackageManager.GET_SIGNATURES).signatures
            }
            val cert = signatures?.singleOrNull()
            cert != null && it.keysng.dx.util.sha256Hex(cert.toByteArray()) in trustedCertificates
        } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }
}
