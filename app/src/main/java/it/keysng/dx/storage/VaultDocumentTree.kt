package it.keysng.dx.storage

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract

/** File-access problem; the message is written by the app and safe to show. */
class VaultAccessException(message: String) : IllegalStateException(message)

data class VaultDocument(
    val name: String,
    val uri: Uri,
    val documentId: String,
    val isDirectory: Boolean,
)

class VaultDocumentTree(
    private val contentResolver: ContentResolver,
    val treeUri: Uri,
) {
    val rootDocumentId: String = DocumentsContract.getTreeDocumentId(treeUri)

    fun rootDisplayName(): String? {
        val documentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocumentId)
        val projection = arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        contentResolver.query(documentUri, projection, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val column = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                return cursor.getString(column)?.takeIf(String::isNotBlank)
            }
        }
        return null
    }

    fun listChildren(parentDocumentId: String): List<VaultDocument> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocumentId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        val result = mutableListOf<VaultDocument>()
        contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
            while (cursor.moveToNext()) {
                val id = cursor.getString(idColumn)
                val name = cursor.getString(nameColumn) ?: continue
                val mimeType = cursor.getString(mimeColumn)
                result += VaultDocument(
                    name = name,
                    uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id),
                    documentId = id,
                    isDirectory = mimeType == DocumentsContract.Document.MIME_TYPE_DIR,
                )
            }
        } ?: throw VaultAccessException("Android non riesce a leggere questa cartella")
        return result
    }

    fun requiredFile(parentDocumentId: String, name: String): VaultDocument =
        listChildren(parentDocumentId).singleOrNull { it.name == name && !it.isDirectory }
            ?: throw VaultAccessException("Nel vault manca il file '$name'")

    fun optionalFile(parentDocumentId: String, name: String): VaultDocument? =
        listChildren(parentDocumentId).singleOrNull { it.name == name && !it.isDirectory }

    fun requiredDirectory(parentDocumentId: String, name: String): VaultDocument =
        listChildren(parentDocumentId).singleOrNull { it.name == name && it.isDirectory }
            ?: throw VaultAccessException("Nel vault manca la cartella '$name'")

    fun readBytes(document: VaultDocument): ByteArray = readBytes(document.uri, document.name)

    /** Reads a whole vault file, refusing anything larger than [MAX_FILE_BYTES]. */
    fun readBytes(uri: Uri, displayName: String): ByteArray =
        contentResolver.openInputStream(uri)?.use { input ->
            val buffer = java.io.ByteArrayOutputStream()
            val chunk = ByteArray(8_192)
            while (true) {
                val read = input.read(chunk)
                if (read < 0) break
                if (buffer.size() + read > MAX_FILE_BYTES) throw VaultAccessException("Il file '$displayName' è troppo grande")
                buffer.write(chunk, 0, read)
            }
            buffer.toByteArray()
        } ?: throw VaultAccessException("Impossibile aprire '$displayName'")

    fun findRecordUris(recordsDocumentId: String): Map<String, Uri> =
        listChildren(recordsDocumentId)
            .filterNot(VaultDocument::isDirectory)
            .mapNotNull { document ->
                if (document.name.endsWith(".gpg")) {
                    document.name.removeSuffix(".gpg").let { id -> id to document.uri }
                } else {
                    null
                }
            }
            .toMap()

    companion object {
        const val MAX_FILE_BYTES = 32 * 1024 * 1024
    }
}
