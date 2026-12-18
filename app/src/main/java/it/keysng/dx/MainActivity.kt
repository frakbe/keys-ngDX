package it.keysng.dx

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import it.keysng.dx.crypto.OpenPgpProviderClient
import it.keysng.dx.ui.KeysApp
import it.keysng.dx.ui.KeysTheme
import kotlinx.coroutines.launch

/**
 * Launches a provider PendingIntent (consent, key unlock) for a result.
 *
 * On Android 14+ a PendingIntent created by another app (the provider, which
 * is in background) may only start its activity if the sender opts in to
 * granting its own background-activity-start privilege.
 */
private class ProviderInteractionContract : ActivityResultContract<IntentSender, ActivityResult>() {
    override fun createIntent(context: Context, input: IntentSender): Intent {
        val intent = Intent(ActivityResultContracts.StartIntentSenderForResult.ACTION_INTENT_SENDER_REQUEST)
            .putExtra(
                ActivityResultContracts.StartIntentSenderForResult.EXTRA_INTENT_SENDER_REQUEST,
                IntentSenderRequest.Builder(input).build(),
            )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            @Suppress("DEPRECATION")
            val options = ActivityOptions.makeBasic()
                .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                .toBundle()
            intent.putExtra(ActivityResultContracts.StartActivityForResult.EXTRA_ACTIVITY_OPTIONS_BUNDLE, options)
        }
        return intent
    }

    override fun parseResult(resultCode: Int, intent: Intent?): ActivityResult = ActivityResult(resultCode, intent)
}

class MainActivity : ComponentActivity() {
    private val viewModel: VaultViewModel by viewModels()

    private val pickVault = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) viewModel.onVaultPicked(uri)
    }

    private val providerInteraction = registerForActivityResult(ProviderInteractionContract()) { result ->
        viewModel.onInteractionResult(result)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // No screenshots, screen recording or recents thumbnails of vault contents.
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.interactions.collect { sender -> providerInteraction.launch(sender) }
            }
        }

        setContent {
            KeysTheme {
                KeysApp(
                    viewModel = viewModel,
                    onPickVault = { pickVault.launch(viewModel.state.value.recentVaults.firstOrNull()?.uri?.let(Uri::parse)) },
                    onOpenProviderApp = ::openProviderApp,
                )
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) it.keysng.dx.util.SecureClipboard.clearExpired(this)
    }

    override fun onStart() {
        super.onStart()
        viewModel.onAppForeground()
    }

    override fun onStop() {
        super.onStop()
        // Not while rotating: the ViewModel and the open entry survive configuration changes.
        if (!isChangingConfigurations) viewModel.onAppBackground()
    }

    private fun openProviderApp() {
        val launchIntent = packageManager.getLaunchIntentForPackage(OpenPgpProviderClient.PGPONY_PACKAGE)
        if (launchIntent == null || !OpenPgpProviderClient.isTrustedProvider(this)) {
            viewModel.notify(UiMessage(R.string.error_pgpony_missing, isError = true))
        } else {
            startActivity(launchIntent)
        }
    }
}

object BuildConfigInfo {
    fun versionName(context: Context): String =
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?"
}
