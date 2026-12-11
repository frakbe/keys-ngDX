package it.keysng.dx.util

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle

/**
 * Copies secrets to the clipboard and clears them after [CLEAR_DELAY_MS].
 *
 * - The clip is flagged as sensitive (Android 13+), so the system preview and
 *   keyboards that honour the flag do not show or store it.
 * - Clearing does not read the clipboard back: since Android 10 an app in the
 *   background cannot read it, which made the previous check always fail.
 *   Writing/clearing is allowed in background. A newer copy from this app
 *   cancels the pending clear of the older one.
 *
 * The timer lives at process level, so it survives activity recreation and
 * finishing; if Android kills the process the clear cannot run.
 */
object SecureClipboard {
    const val CLEAR_DELAY_MS = 30_000L

    private val handler = Handler(Looper.getMainLooper())
    private var generation = 0

    fun copy(context: Context, label: String, value: String, sensitive: Boolean = true) {
        val appContext = context.applicationContext
        val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText("Keys NG · $label", value)
        if (sensitive) {
            clip.description.extras = PersistableBundle().apply {
                if (Build.VERSION.SDK_INT >= 33) {
                    putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                } else {
                    // Same key, honoured by some keyboards before Android 13.
                    putBoolean("android.content.extra.IS_SENSITIVE", true)
                }
            }
        }
        clipboard.setPrimaryClip(clip)
        val current = ++generation
        handler.postDelayed({
            if (current == generation) clear(appContext)
        }, CLEAR_DELAY_MS)
    }

    private fun clear(context: Context) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        try {
            if (Build.VERSION.SDK_INT >= 28) {
                clipboard.clearPrimaryClip()
            } else {
                clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
            }
        } catch (_: SecurityException) {
            // Some OEM builds restrict clipboard access in background; nothing else to do.
        }
    }
}
