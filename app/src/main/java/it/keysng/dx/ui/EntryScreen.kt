package it.keysng.dx.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import it.keysng.dx.OpenEntry
import it.keysng.dx.R
import it.keysng.dx.crypto.SignatureStatus
import it.keysng.dx.model.TotpField
import it.keysng.dx.model.TotpGenerator
import it.keysng.dx.security.Fingerprints
import it.keysng.dx.security.SignatureCheck

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EntryScreen(
    opened: OpenEntry,
    vaultName: String,
    snackbar: SnackbarHostState,
    onBack: () -> Unit,
    onCopy: (label: String, value: String) -> Unit,
    onResolve: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    val entry = opened.entry
    val usernameLabel = stringResource(R.string.field_username)
    val passwordLabel = stringResource(R.string.field_password)
    val urlLabel = stringResource(R.string.field_url)
    val hostLabel = stringResource(R.string.field_host)
    val notesLabel = stringResource(R.string.field_notes)

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                title = {
                    Column {
                        Text(entry.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            vaultName,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { SignatureBanner(opened.signature) }

            if (entry.usernames.isNotEmpty() || entry.password != null) {
                item {
                    SectionCard(stringResource(R.string.section_access)) {
                        entry.usernames.forEachIndexed { index, value ->
                            val label = if (entry.usernames.size == 1) usernameLabel else "$usernameLabel ${index + 1}"
                            AccessField(opened, label, value, false, onResolve, onCopy)
                        }
                        entry.password?.let { password ->
                            AccessField(opened, passwordLabel, password, true, onResolve, onCopy)
                        }
                    }
                }
            }

            if (entry.totp.isNotEmpty()) {
                item {
                    SectionCard(stringResource(R.string.section_totp)) {
                        entry.totp.forEachIndexed { index, token ->
                            val account = listOf(token.issuer, token.accountName).filter(String::isNotBlank).joinToString(" · ")
                            val label = account.ifEmpty { "TOTP ${index + 1}" }
                            TotpRow(label, token, onCopy = { code -> onCopy(label, code) })
                        }
                    }
                }
            }

            val urls = entry.actions.mapNotNull { it.url }.filter(String::isNotBlank)
            val hosts = entry.actions.mapNotNull { it.host }.filter(String::isNotBlank)
            if (urls.isNotEmpty() || hosts.isNotEmpty()) {
                item {
                    SectionCard(stringResource(R.string.section_addresses)) {
                        urls.forEachIndexed { index, url ->
                            val label = if (urls.size == 1) urlLabel else "$urlLabel ${index + 1}"
                            FieldRow(label, url, onCopy = { onCopy(label, url) }, onOpen = { onOpenUrl(url) })
                        }
                        hosts.forEachIndexed { index, host ->
                            val label = if (hosts.size == 1) hostLabel else "$hostLabel ${index + 1}"
                            FieldRow(label, host, onCopy = { onCopy(label, host) })
                        }
                    }
                }
            }

            if (entry.notes.isNotBlank()) {
                item {
                    SectionCard(notesLabel) {
                        NotesBlock(entry.notes, onCopy = { onCopy(notesLabel, entry.notes) })
                    }
                }
            }

            if (entry.customFields.isNotEmpty()) {
                item {
                    SectionCard(stringResource(R.string.section_custom)) {
                        entry.customFields.forEach { (label, value) ->
                            FieldRow(label, value, onCopy = { onCopy(label, value) })
                        }
                    }
                }
            }

            if (entry.tags.isNotEmpty()) {
                item {
                    SectionCard(stringResource(R.string.section_tags)) {
                        FlowRow(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            entry.tags.forEach { tag -> SuggestionChip(onClick = {}, label = { Text(tag) }) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SignatureBanner(check: SignatureCheck) {
    when (check) {
        is SignatureCheck.Trusted -> Banner(
            icon = R.drawable.ic_verified_user,
            title = stringResource(R.string.signature_trusted),
            body = stringResource(R.string.signature_signer, Fingerprints.pretty(check.signerFingerprint)),
            container = MaterialTheme.colorScheme.primaryContainer,
            content = MaterialTheme.colorScheme.onPrimaryContainer,
        )
        is SignatureCheck.NotRequired -> Banner(
            icon = R.drawable.ic_warning,
            title = stringResource(R.string.signature_not_required),
            body = stringResource(
                when (check.status) {
                    SignatureStatus.NONE -> R.string.signature_status_none
                    SignatureStatus.VALID_CONFIRMED, SignatureStatus.VALID_UNCONFIRMED -> R.string.signature_status_valid_unchecked
                    SignatureStatus.KEY_MISSING -> R.string.signature_status_key_missing
                    else -> R.string.signature_status_invalid
                },
            ),
            container = MaterialTheme.colorScheme.tertiaryContainer,
            content = MaterialTheme.colorScheme.onTertiaryContainer,
        )
        // Rejected objects are never displayed; this branch is not reachable from the UI.
        is SignatureCheck.Rejected -> Unit
    }
}

@Composable
private fun TotpRow(label: String, token: TotpField, onCopy: (String) -> Unit) {
    val now by rememberEpochSeconds()
    val counter = runCatching { TotpGenerator.counter(now, token.period) }.getOrNull()
    val code = remember(token, counter) {
        if (counter == null) null else runCatching { TotpGenerator.code(token, now) }.getOrNull()
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (code != null) {
                Text(
                    formatTotp(code),
                    style = MaterialTheme.typography.headlineMedium,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
            } else {
                Text(
                    stringResource(R.string.totp_invalid),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        if (code != null) {
            val remaining = TotpGenerator.secondsRemaining(now, token.period)
            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(40.dp)) {
                CircularProgressIndicator(
                    progress = { remaining.toFloat() / token.period },
                    modifier = Modifier.size(36.dp),
                    strokeWidth = 3.dp,
                    color = if (remaining <= 5) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                )
                Text(remaining.toString(), style = MaterialTheme.typography.labelSmall)
            }
            Spacer(Modifier.width(4.dp))
            IconButton(onClick = { onCopy(code) }) {
                Icon(painterResource(R.drawable.ic_content_copy), contentDescription = stringResource(R.string.action_copy))
            }
        }
    }
}

@Composable
private fun AccessField(
    opened: OpenEntry,
    label: String,
    raw: String,
    password: Boolean,
    onResolve: (String) -> Unit,
    onCopy: (String, String) -> Unit,
) {
    val resolved = opened.resolved[raw]
    val value = resolved ?: raw
    // A chain starting in a username can end in a password.
    FieldRow(label, value, masked = password || resolved != null, monospace = password,
        onCopy = { onCopy(label, value) })
    if (resolved == null && opened.signature is SignatureCheck.Trusted &&
        it.keysng.dx.model.EntryReferences.isReference(raw)
    ) {
        androidx.compose.material3.TextButton(onClick = { onResolve(raw) }) {
            Text(stringResource(R.string.resolve_reference))
        }
    }
}
