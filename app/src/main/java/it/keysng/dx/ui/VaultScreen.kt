package it.keysng.dx.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import it.keysng.dx.OpenVault
import it.keysng.dx.PolicyOutcome
import it.keysng.dx.R
import it.keysng.dx.TrustSummary
import it.keysng.dx.model.CatalogItem
import it.keysng.dx.model.VaultFolder
import it.keysng.dx.security.Fingerprints
import java.util.Locale

private sealed interface TreeRow {
    val key: String

    data class Folder(val folder: VaultFolder, val depth: Int, val collapsed: Boolean, val count: Int) : TreeRow {
        override val key get() = "f:" + folder.id
    }

    data class Entry(val item: CatalogItem, val depth: Int, val subtitle: String?) : TreeRow {
        override val key get() = "e:" + item.id
    }

    data object LooseHeader : TreeRow {
        override val key get() = "loose"
    }
}

private fun buildTree(vault: OpenVault, collapsed: Set<String>): List<TreeRow> {
    val foldersByParent = vault.folders.groupBy(VaultFolder::parentId)
    val entriesByFolder = vault.catalog.items.groupBy(CatalogItem::folderId)
    val counts = mutableMapOf<String, Int>()
    fun count(folderId: String): Int = counts.getOrPut(folderId) {
        entriesByFolder[folderId].orEmpty().size + foldersByParent[folderId].orEmpty().sumOf { count(it.id) }
    }
    val rows = mutableListOf<TreeRow>()
    fun addFolder(folder: VaultFolder, depth: Int) {
        val isCollapsed = folder.id in collapsed
        rows += TreeRow.Folder(folder, depth, isCollapsed, count(folder.id))
        if (isCollapsed) return
        foldersByParent[folder.id].orEmpty().sortedBy { it.name.lowercase(Locale.ROOT) }.forEach { addFolder(it, depth + 1) }
        entriesByFolder[folder.id].orEmpty().sortedBy { it.title.lowercase(Locale.ROOT) }
            .forEach { rows += TreeRow.Entry(it, depth + 1, it.subtitle()) }
    }
    foldersByParent[null].orEmpty().sortedBy { it.name.lowercase(Locale.ROOT) }.forEach { addFolder(it, 0) }
    val loose = entriesByFolder[null].orEmpty().sortedBy { it.title.lowercase(Locale.ROOT) }
    if (loose.isNotEmpty()) {
        if (vault.folders.isNotEmpty()) rows += TreeRow.LooseHeader
        loose.forEach { rows += TreeRow.Entry(it, 0, it.subtitle()) }
    }
    return rows
}

private fun CatalogItem.subtitle(): String? = usernames.firstOrNull() ?: urlHosts.firstOrNull()

private fun folderPath(folderId: String?, byId: Map<String, VaultFolder>): String? {
    if (folderId == null) return null
    val names = mutableListOf<String>()
    var current: String? = folderId
    while (current != null) {
        val folder = byId[current] ?: break
        names += folder.name
        current = folder.parentId
    }
    return names.asReversed().joinToString(" / ").ifEmpty { null }
}

private fun search(vault: OpenVault, query: String): List<TreeRow.Entry> {
    val needle = query.trim().lowercase(Locale.ROOT)
    val byId = vault.folders.associateBy(VaultFolder::id)
    return vault.catalog.items.mapNotNull { item ->
        val path = folderPath(item.folderId, byId)
        val haystack = listOfNotNull(item.title, item.kind, item.id, path) +
            item.usernames + item.tags + item.urlHosts + item.capabilities
        if (haystack.any { it.lowercase(Locale.ROOT).contains(needle) }) TreeRow.Entry(item, 0, path) else null
    }.sortedBy { it.item.title.lowercase(Locale.ROOT) }
}

@DrawableRes
private fun CatalogItem.icon(): Int = when {
    capabilities.any { it == "ssh" || it == "rdp" || it == "command" } -> R.drawable.ic_computer
    capabilities.contains("url") || urlHosts.isNotEmpty() -> R.drawable.ic_language
    else -> R.drawable.ic_key
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VaultScreen(
    vault: OpenVault,
    query: String,
    collapsedFolders: Set<String>,
    snackbar: SnackbarHostState,
    onQueryChange: (String) -> Unit,
    onToggleFolder: (String) -> Unit,
    onSetAllCollapsed: (Boolean) -> Unit,
    onOpenEntry: (CatalogItem) -> Unit,
    onRefresh: () -> Unit,
    onClose: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    var showTrust by remember { mutableStateOf(false) }
    val searching = query.isNotBlank()
    val rows = remember(vault, collapsedFolders) { buildTree(vault, collapsedFolders) }
    val results = remember(vault, query) { if (searching) search(vault, query) else emptyList() }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.action_close_vault))
                    }
                },
                title = {
                    Column {
                        Text(vault.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            pluralStringResource(R.plurals.entries_count, vault.catalog.items.size, vault.catalog.items.size),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    IconButton(onClick = onRefresh) {
                        Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.action_refresh))
                    }
                    IconButton(onClick = onClose) {
                        Icon(Icons.Filled.Lock, contentDescription = stringResource(R.string.action_lock))
                    }
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.action_more))
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_expand_all)) },
                                onClick = { menuOpen = false; onSetAllCollapsed(false) },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_collapse_all)) },
                                onClick = { menuOpen = false; onSetAllCollapsed(true) },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.trust_details_title)) },
                                onClick = { menuOpen = false; showTrust = true },
                            )
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            SearchField(query, onQueryChange)
            TrustBanner(vault.trust, onClick = { showTrust = true })
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                if (searching) {
                    item(key = "count") {
                        Text(
                            pluralStringResource(R.plurals.results_count, results.size, results.size),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                    if (results.isEmpty()) {
                        item(key = "empty") { EmptyState(stringResource(R.string.search_empty)) }
                    }
                    items(results, key = { it.key }) { row -> EntryRow(row, onOpenEntry) }
                } else {
                    if (rows.isEmpty()) {
                        item(key = "empty") { EmptyState(stringResource(R.string.vault_empty)) }
                    }
                    items(rows, key = { it.key }) { row ->
                        when (row) {
                            is TreeRow.Folder -> FolderRow(row, onToggleFolder)
                            is TreeRow.Entry -> EntryRow(row, onOpenEntry)
                            TreeRow.LooseHeader -> Text(
                                stringResource(R.string.vault_loose_entries),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    if (showTrust) TrustDialog(vault.trust, onDismiss = { showTrust = false })
}

@Composable
private fun SearchField(query: String, onQueryChange: (String) -> Unit) {
    val focus = LocalFocusManager.current
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        placeholder = { Text(stringResource(R.string.search_hint)) },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(Icons.Filled.Clear, contentDescription = stringResource(R.string.action_clear))
                }
            }
        },
        singleLine = true,
        shape = RoundedCornerShape(28.dp),
        // No suggestions/learning: queries may contain usernames or hosts.
        keyboardOptions = KeyboardOptions(
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Password,
            imeAction = ImeAction.Search,
        ),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        colors = OutlinedTextFieldDefaults.colors(
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            unfocusedBorderColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
    )
}

@Composable
private fun TrustBanner(trust: TrustSummary, onClick: () -> Unit) {
    val modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
    if (trust.signaturesRequired) {
        Banner(
            icon = R.drawable.ic_verified_user,
            title = stringResource(R.string.trust_verified_title),
            body = stringResource(R.string.trust_verified_body),
            container = MaterialTheme.colorScheme.primaryContainer,
            content = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = modifier,
            onClick = onClick,
        )
    } else {
        Banner(
            icon = R.drawable.ic_warning,
            title = stringResource(R.string.trust_unsigned_title),
            body = stringResource(R.string.trust_unsigned_body),
            container = MaterialTheme.colorScheme.errorContainer,
            content = MaterialTheme.colorScheme.onErrorContainer,
            modifier = modifier,
            onClick = onClick,
        )
    }
}

@Composable
private fun TrustDialog(trust: TrustSummary, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(painterResource(if (trust.signaturesRequired) R.drawable.ic_verified_user else R.drawable.ic_warning), null) },
        title = { Text(stringResource(R.string.trust_details_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(
                        if (trust.signaturesRequired) R.string.trust_details_required else R.string.trust_details_not_required,
                    ),
                )
                if (trust.signers.isNotEmpty()) {
                    Text(stringResource(R.string.trust_details_signers), style = MaterialTheme.typography.labelLarge)
                    trust.signers.forEach {
                        Text(Fingerprints.pretty(it), style = MaterialTheme.typography.bodySmall)
                    }
                }
                Text(
                    stringResource(
                        when (trust.policy) {
                            PolicyOutcome.FIRST_USE -> R.string.trust_policy_first_use
                            PolicyOutcome.PINNED -> R.string.trust_policy_pinned
                            PolicyOutcome.SIGNED_UPDATE -> R.string.trust_policy_signed_update
                            PolicyOutcome.APPROVED_BY_USER -> R.string.trust_policy_approved
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } },
    )
}

@Composable
private fun FolderRow(row: TreeRow.Folder, onToggle: (String) -> Unit) {
    val rotation by animateFloatAsState(if (row.collapsed) 0f else 90f, label = "chevron")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onToggle(row.folder.id) }
            .padding(start = (8 + row.depth * 20).dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            modifier = Modifier.rotate(rotation),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(4.dp))
        Icon(
            painterResource(if (row.collapsed) R.drawable.ic_folder else R.drawable.ic_folder_open),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.width(12.dp))
        Text(
            row.folder.name,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            row.count.toString(),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun EntryRow(row: TreeRow.Entry, onOpen: (CatalogItem) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onOpen(row.item) }
            .padding(start = (16 + row.depth * 20).dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(icon = row.item.icon(), size = 36.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(row.item.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            row.subtitle?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.outline,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun EmptyState(text: String) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            painterResource(R.drawable.ic_folder),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.outlineVariant,
            modifier = Modifier.size(48.dp),
        )
        Spacer(Modifier.padding(4.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
