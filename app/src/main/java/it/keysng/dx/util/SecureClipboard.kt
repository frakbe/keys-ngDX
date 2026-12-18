package it.keysng.dx.util

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle

/** Only clear our own clip. Retry on focus if Android hides clipboard metadata. */
object SecureClipboard {
    const val CLEAR_DELAY_MS = 30_000L

    private val handler = Handler(Looper.getMainLooper())
    private const val OWNER = "it.keysng.dx.clip"
    private var token: String? = null
    private var expiresAt = 0L

    fun copy(context: Context, label: String, value: String, sensitive: Boolean = true) {
        val appContext = context.applicationContext
        val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText("Keys NG · $label", value)
        val id = java.util.UUID.randomUUID().toString()
        clip.description.extras = PersistableBundle().apply {
            putString(OWNER, id)
            if (sensitive) {
                if (Build.VERSION.SDK_INT >= 33) {
                    putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                } else {
                    // Same key, honoured by some keyboards before Android 13.
                    putBoolean("android.content.extra.IS_SENSITIVE", true)
                }
            }
        }
        clipboard.setPrimaryClip(clip)
        token = id
        expiresAt = android.os.SystemClock.elapsedRealtime() + CLEAR_DELAY_MS
        handler.postDelayed({ clearExpired(appContext) }, CLEAR_DELAY_MS)
    }

    fun clearExpired(context: Context) {
        val id = token ?: return
        if (android.os.SystemClock.elapsedRealtime() < expiresAt) return
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        try {
            val current = clipboard.primaryClipDescription ?: return
            if (current.extras?.getString(OWNER) != id) {
                token = null
                return
            }
            if (Build.VERSION.SDK_INT >= 28) {
                clipboard.clearPrimaryClip()
            } else {
                clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
            }
            token = null
        } catch (_: SecurityException) {
            // Some OEM builds restrict clipboard access in background; retry when focus returns.
        }
    }
}
