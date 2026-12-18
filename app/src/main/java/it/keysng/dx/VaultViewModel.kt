package it.keysng.dx

import android.app.Activity
import android.app.Application
import android.content.IntentSender
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.activity.result.ActivityResult
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import it.keysng.dx.crypto.DecryptedMessage
import it.keysng.dx.crypto.OpenPgpProviderClient
import it.keysng.dx.crypto.ProviderResponse
import it.keysng.dx.crypto.SignatureInfo
import it.keysng.dx.crypto.SignatureStatus
import it.keysng.dx.model.CatalogItem
import it.keysng.dx.model.CredentialEntry
import it.keysng.dx.model.EntryJsonParser
import it.keysng.dx.model.VaultCatalog
import it.keysng.dx.model.VaultFolder
import it.keysng.dx.model.VaultFormatException
import it.keysng.dx.model.VaultIndexParser
import it.keysng.dx.security.Fingerprints
import it.keysng.dx.security.PolicyChange
import it.keysng.dx.security.PolicyDecision
import it.keysng.dx.security.PolicyPinStore
import it.keysng.dx.security.PublicKeyInspector
import it.keysng.dx.security.RejectionReason
import it.keysng.dx.security.SignatureCheck
import it.keysng.dx.security.SignatureVerifier
import it.keysng.dx.security.VaultConfig
import it.keysng.dx.security.VaultConfigParser
import it.keysng.dx.security.VaultPolicy
import it.keysng.dx.security.VerifiedStatement
import it.keysng.dx.storage.RecentVault
import it.keysng.dx.storage.RecentVaults
import it.keysng.dx.storage.VaultAccessException
import it.keysng.dx.storage.VaultDocumentTree
import it.keysng.dx.util.decodeUtf8Strict
import it.keysng.dx.util.sha256Hex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class ProviderStatus { CONNECTING, READY, UNAVAILABLE }

/** How the vault policy was accepted on this device. */
enum class PolicyOutcome { FIRST_USE, PINNED, SIGNED_UPDATE, APPROVED_BY_USER }

data class TrustSummary(
    val signaturesRequired: Boolean,
    val signers: List<String>,
    val policy: PolicyOutcome,
)

class OpenVault(
    val uri: Uri,
    val name: String,
    val tree: VaultDocumentTree,
    val config: VaultConfig,
    val catalog: VaultCatalog,
    val folders: List<VaultFolder>,
    val recordUris: Map<String, Uri>,
    val trust: TrustSummary,
)

class OpenEntry(
    val item: CatalogItem,
    val entry: CredentialEntry,
    val signature: SignatureCheck,
    val resolved: Map<String, String> = emptyMap(),
)

data class PolicyPrompt(val vaultName: String, val changes: List<PolicyChange>)

data class UiState(
    val provider: ProviderStatus = ProviderStatus.CONNECTING,
    val recentVaults: List<RecentVault> = emptyList(),
    @StringRes val loadingMessage: Int? = null,
    val vault: OpenVault? = null,
    val entry: OpenEntry? = null,
    val query: String = "",
    val collapsedFolders: Set<String> = emptySet(),
    val policyPrompt: PolicyPrompt? = null,
)

data class UiMessage(@StringRes val text: Int, val args: List<String> = emptyList(), val isError: Boolean = false)

/** An error whose text comes from resources and never contains decrypted data. */
class UserFacingException(@StringRes val text: Int, vararg val args: String) : Exception()

private class VaultFiles(
    val tree: VaultDocumentTree,
    val name: String,
    val config: ByteArray,
    val statement: ByteArray?,
    val catalog: ByteArray,
    val folders: ByteArray?,
    val recordUris: Map<String, Uri>,
)

class VaultViewModel(application: Application) : AndroidViewModel(application) {
    private val provider = OpenPgpProviderClient(application)
    private val recents = RecentVaults(application)
    private val pins = PolicyPinStore(application)

    private val _state = MutableStateFlow(UiState(recentVaults = recents.load()))
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val _messages = MutableSharedFlow<UiMessage>(extraBufferCapacity = 8)
    val messages: SharedFlow<UiMessage> = _messages.asSharedFlow()

    private val interactionChannel = Channel<IntentSender>(Channel.BUFFERED)
    /** Provider screens (consent, unlock) that the activity must launch. */
    val interactions = interactionChannel.receiveAsFlow()

    private var pendingInteraction: CompletableDeferred<ActivityResult>? = null
    private var pendingPolicyAnswer: CompletableDeferred<Boolean>? = null
    private var workJob: Job? = null
    private var connectJob: Job? = null
    private var lockJob: Job? = null
    private var backgroundSince: Long? = null

    /** keyId -> primary fingerprint, computed from keys returned by the provider. Cleared on lock. */
    private val signerCache = mutableMapOf<Long, String>()

    init {
        connectProvider()
    }

    // region Provider

    fun connectProvider() {
        if (connectJob?.isActive == true) return
        _state.update { it.copy(provider = ProviderStatus.CONNECTING) }
        connectJob = viewModelScope.launch {
            val connected = provider.connect()
            _state.update { it.copy(provider = if (connected) ProviderStatus.READY else ProviderStatus.UNAVAILABLE) }
        }
    }

    fun onInteractionResult(result: ActivityResult) {
        pendingInteraction?.complete(result)
    }

    private suspend fun awaitInteraction(sender: IntentSender): ActivityResult {
        val deferred = CompletableDeferred<ActivityResult>()
        pendingInteraction = deferred
        try {
            interactionChannel.send(sender)
            return deferred.await()
        } finally {
            if (pendingInteraction === deferred) pendingInteraction = null
        }
    }

    private suspend fun decrypt(input: ByteArray): DecryptedMessage {
        var request = Intent()
        repeat(MAX_INTERACTIONS) {
            when (val response = provider.decryptVerify(input, request)) {
                is ProviderResponse.Success -> return response.value
                is ProviderResponse.Failure -> {
                    if (!provider.isConnected) _state.update { it.copy(provider = ProviderStatus.UNAVAILABLE) }
                    val detail = response.providerMessage
                    if (detail.isNullOrBlank()) throw UserFacingException(R.string.error_provider_generic)
                    throw UserFacingException(R.string.error_provider_detail, detail)
                }
                is ProviderResponse.InteractionRequired -> {
                    val result = awaitInteraction(response.pendingIntent.intentSender)
                    if (result.resultCode != Activity.RESULT_OK) {
                        throw UserFacingException(R.string.error_provider_cancelled)
                    }
                    request = result.data ?: request
                }
            }
        }
        throw UserFacingException(R.string.error_provider_generic)
    }

    /** Primary fingerprint of the key that made [signature], computed locally; null if unknown. */
    private suspend fun resolveSigner(signature: SignatureInfo): String? {
        val keyId = signature.keyId ?: return null
        if (signature.status != SignatureStatus.VALID_CONFIRMED && signature.status != SignatureStatus.VALID_UNCONFIRMED) {
            return null
        }
        signerCache[keyId]?.let { return it }
        val encodedKey = provider.getPublicKey(keyId) ?: return null
        val fingerprint = withContext(Dispatchers.Default) {
            runCatching { PublicKeyInspector.primaryFingerprintFor(encodedKey, keyId) }.getOrNull()
        } ?: return null
        signerCache[keyId] = fingerprint
        return fingerprint
    }

    /** Applies the vault signature policy; throws a user-facing error when the object must be rejected. */
    private suspend fun enforceSignature(config: VaultConfig, message: DecryptedMessage, objectName: String): SignatureCheck {
        val signer = if (message.encrypted && config.requireSignature) resolveSigner(message.signature) else null
        val check = SignatureVerifier.check(config, message.encrypted, message.signature, signer)
        if (check is SignatureCheck.Rejected) {
            val text = when (check.reason) {
                RejectionReason.NOT_ENCRYPTED -> R.string.reject_not_encrypted
                RejectionReason.UNSIGNED -> R.string.reject_unsigned
                RejectionReason.INVALID_SIGNATURE -> R.string.reject_invalid_signature
                RejectionReason.SIGNER_KEY_MISSING -> R.string.reject_signer_missing
                RejectionReason.UNTRUSTED_SIGNER -> R.string.reject_untrusted_signer
            }
            throw UserFacingException(text, objectName, check.detail.takeIf { it.length >= 40 }?.let(Fingerprints::pretty) ?: check.detail)
        }
        return check
    }

    // endregion

    // region Vault

    fun onVaultPicked(uri: Uri) = openVault(uri, knownName = null, newlySelected = true)

    fun openRecent(recent: RecentVault) = openVault(Uri.parse(recent.uri), recent.name, newlySelected = false)

    fun forgetRecent(recent: RecentVault) {
        recents.forget(recent.uri)
        _state.update { it.copy(recentVaults = recents.load()) }
    }

    fun refreshVault() {
        val vault = _state.value.vault ?: return
        openVault(vault.uri, vault.name, newlySelected = false)
    }

    private fun openVault(uri: Uri, knownName: String?, newlySelected: Boolean) {
        if (_state.value.provider != ProviderStatus.READY) {
            emit(UiMessage(R.string.error_provider_not_connected, isError = true))
            return
        }
        workJob?.cancel()
        signerCache.clear()
        _state.update {
            it.copy(
                loadingMessage = R.string.loading_vault,
                vault = null,
                entry = null,
                query = "",
                collapsedFolders = emptySet(),
            )
        }
        workJob = viewModelScope.launch {
            try {
                val persisted = if (newlySelected) recents.takePersistablePermission(uri) else recents.hasPersistedReadPermission(uri)
                val files = withContext(Dispatchers.IO) { readVaultFiles(uri) }
                val name = knownName ?: files.name
                val config = VaultConfigParser.parse(decodeUtf8Strict(files.config))
                val policy = applyPolicy(uri.toString(), name, config, sha256Hex(files.config), files.statement)

                _state.update { it.copy(loadingMessage = R.string.loading_catalog) }
                val signers = linkedSetOf<String>()
                val catalog = decryptAndParse(config, files.catalog, getString(R.string.object_catalog), signers) {
                    VaultIndexParser.parseCatalog(it)
                }
                val folders = files.folders?.let { encrypted ->
                    decryptAndParse(config, encrypted, getString(R.string.object_folders), signers) {
                        VaultIndexParser.parseFolders(it)
                    }.folders
                } ?: catalog.folders
                checkConsistency(catalog, folders, files.folders != null)

                if (persisted) recents.remember(uri, name)
                val vault = OpenVault(
                    uri = uri,
                    name = name,
                    tree = files.tree,
                    config = config,
                    catalog = catalog,
                    folders = folders,
                    recordUris = files.recordUris,
                    trust = TrustSummary(config.requireSignature, signers.toList(), policy),
                )
                _state.update {
                    it.copy(
                        loadingMessage = null,
                        vault = vault,
                        // The tree always starts collapsed; the choice is kept for the session.
                        collapsedFolders = folders.map(VaultFolder::id).toSet(),
                        recentVaults = recents.load(),
                    )
                }
                when (policy) {
                    PolicyOutcome.FIRST_USE -> emit(UiMessage(R.string.policy_first_use))
                    PolicyOutcome.SIGNED_UPDATE -> emit(UiMessage(R.string.policy_signed_update))
                    else -> Unit
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update { it.copy(loadingMessage = null, vault = null) }
                emit(error.toUiMessage(R.string.error_open_vault))
            }
        }
    }

    private fun readVaultFiles(uri: Uri): VaultFiles {
        val tree = VaultDocumentTree(getApplication<Application>().contentResolver, uri)
        val root = tree.rootDocumentId
        val children = tree.listChildren(root)
        fun file(name: String) = children.singleOrNull { it.name == name && !it.isDirectory }
        val config = file("vault.json") ?: throw UserFacingException(R.string.error_missing_file, "vault.json")
        val catalog = file("catalog.gpg") ?: throw UserFacingException(R.string.error_missing_file, "catalog.gpg")
        val records = children.singleOrNull { it.name == "records" && it.isDirectory }
            ?: throw UserFacingException(R.string.error_missing_file, "records/")
        return VaultFiles(
            tree = tree,
            name = runCatching { tree.rootDisplayName() }.getOrNull() ?: "Vault",
            config = tree.readBytes(config),
            statement = file(VaultPolicy.STATEMENT_FILE)?.let(tree::readBytes),
            catalog = tree.readBytes(catalog),
            folders = file("folders.gpg")?.let(tree::readBytes),
            recordUris = tree.findRecordUris(records.documentId),
        )
    }

    private suspend fun <T> decryptAndParse(
        config: VaultConfig,
        encrypted: ByteArray,
        objectName: String,
        signers: MutableSet<String>,
        parse: (String) -> T,
    ): T {
        val message = decrypt(encrypted)
        try {
            val check = enforceSignature(config, message, objectName)
            if (check is SignatureCheck.Trusted) signers += check.signerFingerprint
            return parse(decodeUtf8Strict(message.plaintext))
        } finally {
            message.wipe()
        }
    }

    private fun checkConsistency(catalog: VaultCatalog, folders: List<VaultFolder>, hasFolderFile: Boolean) {
        VaultIndexParser.validateFolderTree(folders)
        val folderIds = folders.map(VaultFolder::id).toSet()
        if (!catalog.items.all { it.folderId == null || it.folderId in folderIds }) {
            throw VaultFormatException("Il catalogo assegna una voce a una cartella inesistente")
        }
        if (hasFolderFile && catalog.folders.isNotEmpty() &&
            catalog.folders.sortedBy(VaultFolder::id) != folders.sortedBy(VaultFolder::id)
        ) {
            throw VaultFormatException("L'elenco cartelle non corrisponde allo snapshot del catalogo")
        }
    }

    private suspend fun applyPolicy(
        vaultKey: String,
        vaultName: String,
        config: VaultConfig,
        configSha256: String,
        statementBytes: ByteArray?,
    ): PolicyOutcome {
        val pinned = pins.get(vaultKey)
        val statement = if (statementBytes != null) {
            _state.update { it.copy(loadingMessage = R.string.loading_policy) }
            verifyStatement(statementBytes)
        } else {
            null
        }
        return when (val decision = VaultPolicy.decide(pinned, config, configSha256, statement)) {
            is PolicyDecision.FirstUse -> {
                pins.put(vaultKey, decision.pin)
                PolicyOutcome.FIRST_USE
            }
            is PolicyDecision.Unchanged -> {
                decision.pin?.let { pins.put(vaultKey, it) }
                PolicyOutcome.PINNED
            }
            is PolicyDecision.AcceptedBySignature -> {
                pins.put(vaultKey, decision.pin)
                PolicyOutcome.SIGNED_UPDATE
            }
            is PolicyDecision.NeedsApproval -> {
                if (!askPolicyApproval(vaultName, decision.changes)) {
                    throw UserFacingException(R.string.policy_rejected)
                }
                pins.put(vaultKey, decision.pinIfAccepted)
                PolicyOutcome.APPROVED_BY_USER
            }
        }
    }

    /** Verifies `vault.json.sig`: a signed, *not* encrypted message. Returns null if unusable. */
    private suspend fun verifyStatement(bytes: ByteArray): VerifiedStatement? {
        val message = try {
            decrypt(bytes)
        } catch (_: UserFacingException) {
            return null
        }
        try {
            if (message.encrypted) return null
            val signer = resolveSigner(message.signature) ?: return null
            val (revision, digest) = VaultPolicy.parseStatement(decodeUtf8Strict(message.plaintext))
            return VerifiedStatement(revision, digest, signer)
        } catch (_: VaultFormatException) {
            return null
        } finally {
            message.wipe()
        }
    }

    private suspend fun askPolicyApproval(vaultName: String, changes: List<PolicyChange>): Boolean {
        val answer = CompletableDeferred<Boolean>()
        pendingPolicyAnswer = answer
        _state.update { it.copy(policyPrompt = PolicyPrompt(vaultName, changes), loadingMessage = null) }
        val accepted = try {
            answer.await()
        } finally {
            pendingPolicyAnswer = null
            _state.update { it.copy(policyPrompt = null) }
        }
        _state.update { it.copy(loadingMessage = R.string.loading_vault) }
        return accepted
    }

    fun answerPolicyPrompt(accept: Boolean) {
        pendingPolicyAnswer?.complete(accept)
    }

    fun closeVault() = lock(auto = false)

    fun cancelLoading() {
        workJob?.cancel()
        pendingPolicyAnswer?.complete(false)
        _state.update { it.copy(loadingMessage = null, policyPrompt = null) }
    }

    // endregion

    // region Browsing

    fun setQuery(query: String) = _state.update { it.copy(query = query) }

    fun toggleFolder(folderId: String) = _state.update {
        val collapsed = it.collapsedFolders
        it.copy(collapsedFolders = if (folderId in collapsed) collapsed - folderId else collapsed + folderId)
    }

    fun setAllFoldersCollapsed(collapsed: Boolean) = _state.update { state ->
        val ids = state.vault?.folders?.map(VaultFolder::id)?.toSet().orEmpty()
        state.copy(collapsedFolders = if (collapsed) ids else emptySet())
    }

    fun openEntry(item: CatalogItem) {
        val vault = _state.value.vault ?: return
        if (_state.value.provider != ProviderStatus.READY) {
            emit(UiMessage(R.string.error_provider_not_connected, isError = true))
            return
        }
        workJob?.cancel()
        _state.update { it.copy(loadingMessage = R.string.loading_entry, entry = null) }
        workJob = viewModelScope.launch {
            try {
                val opened = readEntry(vault, item)
                _state.update { it.copy(loadingMessage = null, entry = opened) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update { it.copy(loadingMessage = null) }
                emit(error.toUiMessage(R.string.error_open_entry))
            }
        }
    }

    private suspend fun readEntry(vault: OpenVault, item: CatalogItem): OpenEntry {
        val uri = vault.recordUris[item.id] ?: throw UserFacingException(R.string.error_record_missing, item.title)
        val encrypted = withContext(Dispatchers.IO) { vault.tree.readBytes(uri, "${item.id}.gpg") }
        val expected = item.ciphertextSha256
        if (expected == null || !sha256Hex(encrypted).equals(expected, ignoreCase = true)) {
            throw UserFacingException(R.string.error_record_hash, item.title)
        }
        // The very bytes that were hashed are handed to the provider (no second read).
        val message = decrypt(encrypted)
        return try {
            val check = enforceSignature(vault.config, message, getString(R.string.object_entry, item.title))
            val entry = EntryJsonParser.parse(decodeUtf8Strict(message.plaintext))
            if (entry.id != item.id || entry.title != item.title ||
                entry.revision != item.revision || entry.folderId != item.folderId
            ) {
                throw UserFacingException(R.string.error_record_mismatch, item.title)
            }
            OpenEntry(item, entry, check)
        } finally {
            message.wipe()
        }
    }

    fun resolveReference(value: String) {
        val vault = _state.value.vault ?: return
        val opened = _state.value.entry ?: return
        if (_state.value.loadingMessage != null || !vault.config.requireSignature) return
        _state.update { it.copy(loadingMessage = R.string.loading_entry) }
        workJob = viewModelScope.launch {
            try {
                val resolved = it.keysng.dx.model.EntryReferences.resolve(value) { id ->
                    val target = vault.catalog.items.singleOrNull { it.id.equals(id, ignoreCase = true) }
                        ?: throw VaultFormatException("Voce di destinazione assente dal catalogo")
                    readEntry(vault, target).entry
                }
                if (_state.value.entry === opened) {
                    _state.update { it.copy(entry = OpenEntry(opened.item, opened.entry, opened.signature,
                        opened.resolved + (value to resolved)), loadingMessage = null) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update { it.copy(loadingMessage = null) }
                emit(error.toUiMessage(R.string.error_open_entry))
            }
        }
    }

    fun closeEntry() {
        workJob?.cancel()
        _state.update { it.copy(entry = null, loadingMessage = null) }
    }

    fun notifyCopied(label: String) = emit(UiMessage(R.string.copied, listOf(label)))

    fun notify(message: UiMessage) = emit(message)

    // endregion

    // region Session lock

    fun onAppBackground() {
        backgroundSince = SystemClock.elapsedRealtime()
        // Never leave a decrypted entry on screen (or in the recents thumbnail) in background.
        if (_state.value.entry != null) closeEntry()
        lockJob?.cancel()
        lockJob = viewModelScope.launch {
            delay(LOCK_TIMEOUT_MS)
            lock(auto = true)
        }
    }

    fun onAppForeground() {
        lockJob?.cancel()
        val since = backgroundSince
        backgroundSince = null
        // delay() does not advance in deep sleep: check real elapsed time as well.
        if (since != null && SystemClock.elapsedRealtime() - since >= LOCK_TIMEOUT_MS) lock(auto = true)
    }

    private fun lock(auto: Boolean) {
        val hadSession = _state.value.vault != null || _state.value.loadingMessage != null
        workJob?.cancel()
        pendingInteraction?.cancel()
        pendingPolicyAnswer?.complete(false)
        signerCache.clear()
        _state.update {
            it.copy(
                loadingMessage = null,
                vault = null,
                entry = null,
                query = "",
                collapsedFolders = emptySet(),
                policyPrompt = null,
                recentVaults = recents.load(),
            )
        }
        if (auto && hadSession) emit(UiMessage(R.string.locked_auto))
    }

    // endregion

    private fun emit(message: UiMessage) {
        _messages.tryEmit(message)
    }

    private fun getString(@StringRes id: Int, vararg args: Any): String =
        getApplication<Application>().getString(id, *args)

    private fun Throwable.toUiMessage(@StringRes fallback: Int): UiMessage = when (this) {
        is UserFacingException -> UiMessage(text, args.toList(), isError = true)
        // These messages are written by the app and never contain decrypted values.
        is VaultFormatException, is VaultAccessException ->
            UiMessage(R.string.error_with_detail, listOf(message.orEmpty()), isError = true)
        is SecurityException -> UiMessage(R.string.error_permission, isError = true)
        else -> UiMessage(fallback, isError = true)
    }

    override fun onCleared() {
        provider.disconnect()
        super.onCleared()
    }

    companion object {
        const val LOCK_TIMEOUT_MS = 5 * 60 * 1_000L
        private const val MAX_INTERACTIONS = 5
    }
}
