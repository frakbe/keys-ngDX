package it.keysng.dx.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import it.keysng.dx.BuildConfigInfo
import it.keysng.dx.R
import it.keysng.dx.UiMessage
import it.keysng.dx.VaultViewModel
import it.keysng.dx.security.Fingerprints
import it.keysng.dx.security.PolicyChange
import it.keysng.dx.security.PolicyChangeKind
import it.keysng.dx.util.SecureClipboard
import kotlinx.coroutines.launch

private enum class Screen { HOME, VAULT, ENTRY }

@Composable
fun KeysApp(
    viewModel: VaultViewModel,
    onPickVault: () -> Unit,
    onOpenProviderApp: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var showAbout by remember { mutableStateOf(false) }

    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message ->
            snackbar.currentSnackbarData?.dismiss()
            val text = context.getString(message.text, *message.args.toTypedArray())
            scope.launch {
                snackbar.showSnackbar(
                    message = text,
                    withDismissAction = message.isError,
                    duration = if (message.isError) SnackbarDuration.Long else SnackbarDuration.Short,
                )
            }
        }
    }
    // Status messages may mention entry titles: do not leave them on screen in background.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { snackbar.currentSnackbarData?.dismiss() }

    val vault = state.vault
    val entry = state.entry
    val screen = when {
        vault != null && entry != null -> Screen.ENTRY
        vault != null -> Screen.VAULT
        else -> Screen.HOME
    }

    Box(Modifier.fillMaxSize()) {
        AnimatedContent(
            targetState = screen,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "screen",
        ) { target ->
            when (target) {
                Screen.HOME -> HomeScreen(
                    state = state,
                    snackbar = snackbar,
                    onOpenVault = onPickVault,
                    onOpenRecent = viewModel::openRecent,
                    onForgetRecent = viewModel::forgetRecent,
                    onRetryProvider = viewModel::connectProvider,
                    onOpenProviderApp = onOpenProviderApp,
                    onShowAbout = { showAbout = true },
                )

                Screen.VAULT -> state.vault?.let { current ->
                    BackHandler { viewModel.closeVault() }
                    VaultScreen(
                        vault = current,
                        query = state.query,
                        collapsedFolders = state.collapsedFolders,
                        snackbar = snackbar,
                        onQueryChange = viewModel::setQuery,
                        onToggleFolder = viewModel::toggleFolder,
                        onSetAllCollapsed = viewModel::setAllFoldersCollapsed,
                        onOpenEntry = viewModel::openEntry,
                        onRefresh = viewModel::refreshVault,
                        onClose = viewModel::closeVault,
                    )
                }

                Screen.ENTRY -> {
                    val current = state.entry
                    val currentVault = state.vault
                    if (current != null && currentVault != null) {
                        BackHandler { viewModel.closeEntry() }
                        EntryScreen(
                            opened = current,
                            vaultName = currentVault.name,
                            snackbar = snackbar,
                            onBack = viewModel::closeEntry,
                            onCopy = { label, value ->
                                SecureClipboard.copy(context, label, value)
                                viewModel.notifyCopied(label)
                            },
                            onResolve = viewModel::resolveReference,
                            onOpenUrl = { url ->
                                if (!openWebUrl(context, url)) {
                                    viewModel.notify(UiMessage(R.string.error_url, isError = true))
                                }
                            },
                        )
                    }
                }
            }
        }

        state.loadingMessage?.let { message ->
            LoadingOverlay(stringResource(message), onCancel = viewModel::cancelLoading)
        }
    }

    state.policyPrompt?.let { prompt ->
        PolicyDialog(
            vaultName = prompt.vaultName,
            changes = prompt.changes,
            onAccept = { viewModel.answerPolicyPrompt(true) },
            onReject = { viewModel.answerPolicyPrompt(false) },
        )
    }
    if (showAbout) AboutDialog(onDismiss = { showAbout = false })
}

@Composable
private fun PolicyDialog(vaultName: String, changes: List<PolicyChange>, onAccept: () -> Unit, onReject: () -> Unit) {
    AlertDialog(
        onDismissRequest = onReject,
        icon = { Icon(Icons.Filled.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
        title = { Text(stringResource(R.string.policy_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.policy_dialog_body, vaultName))
                changes.forEach { change ->
                    val value = if (Fingerprints.isValid(change.value)) Fingerprints.pretty(change.value) else change.value
                    val text = when (change.kind) {
                        PolicyChangeKind.SIGNATURE_DISABLED -> stringResource(R.string.policy_change_signature_disabled)
                        PolicyChangeKind.TRUSTED_SIGNER_ADDED -> stringResource(R.string.policy_change_trusted_added, value)
                        PolicyChangeKind.RECIPIENT_ADDED -> stringResource(R.string.policy_change_recipient_added, value)
                        PolicyChangeKind.SIGNER_CHANGED -> stringResource(R.string.policy_change_signer_changed, value)
                    }
                    Text("• $text", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                }
                Text(stringResource(R.string.policy_dialog_advice), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(
                onClick = onAccept,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) { Text(stringResource(R.string.policy_dialog_accept)) }
        },
        dismissButton = { TextButton(onClick = onReject) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun AboutDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.about_title)) },
        text = { Text(stringResource(R.string.about_body, BuildConfigInfo.versionName(LocalContext.current))) },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } },
    )
}
