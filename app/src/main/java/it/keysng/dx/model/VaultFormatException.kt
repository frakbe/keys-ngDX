package it.keysng.dx.model

/**
 * A vault object is malformed or inconsistent.
 *
 * The message is always written by this app and never contains decrypted
 * values, so it is safe to show to the user. Exceptions raised by org.json or
 * UUID parsing are *not* safe (Android's JSONException embeds the whole input
 * text) and must be converted with [parsingSafely].
 */
class VaultFormatException(message: String) : IllegalArgumentException(message)

internal inline fun formatCheck(condition: Boolean, message: () -> String) {
    if (!condition) throw VaultFormatException(message())
}

/** Runs [block] and replaces any non-app exception with a generic, data-free message. */
internal inline fun <T> parsingSafely(what: String, block: () -> T): T =
    try {
        block()
    } catch (error: VaultFormatException) {
        throw error
    } catch (_: Exception) {
        // Deliberately drop the original exception: its message may contain secrets.
        throw VaultFormatException("$what: JSON non valido o campo mancante")
    }
