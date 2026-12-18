package it.keysng.dx.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class ParserTest {
    private val id = "0b6f7d3e-8a43-4a51-9d0e-6d9f0b3a2c11"
    private val folder = "5d1c2b8e-1f4a-4c7e-9a2b-3c4d5e6f7a8b"

    @Test
    fun parsesEntry() {
        val entry = EntryJsonParser.parse(
            """{"schema":1,"id":"$id","title":"Banca","revision":2,"usernames":["mario"],
               "password":"s3cret","totp":[],"actions":[{"type":"url","url":"https://example.com"}],
               "tags":["web"],"notes":"","custom_fields":{"pin":"1234"},"folder_id":"$folder"}""",
        )
        assertEquals("Banca", entry.title)
        assertEquals("s3cret", entry.password)
        assertEquals("https://example.com", entry.actions.single().url)
        assertEquals(folder, entry.folderId)
    }

    @Test
    fun malformedEntryNeverLeaksDecryptedText() {
        val secret = "TopSecretPassword-42"
        val inputs = listOf(
            // Syntax error: Android's JSONException would embed the whole input.
            """{"schema":1,"id":"$id","title":"x","revision":1,"password":"$secret" """,
            // Type error: the value would appear in the exception message.
            """{"schema":1,"id":"$id","title":"x","revision":1,"password":"$secret","totp":["$secret"]}""",
            // Invalid UUID: UUID.fromString puts the value in its message.
            """{"schema":1,"id":"$secret","title":"x","revision":1}""",
        )
        inputs.forEach { json ->
            val error = assertThrows(VaultFormatException::class.java) { EntryJsonParser.parse(json) }
            assertFalse(error.message.orEmpty().contains(secret))
            assertEquals(null, error.cause)
        }
    }

    @Test
    fun rejectsFolderCycles() {
        val a = "11111111-1111-4111-8111-111111111111"
        val b = "22222222-2222-4222-8222-222222222222"
        assertThrows(VaultFormatException::class.java) {
            VaultIndexParser.parseFolders(
                """{"schema":1,"folders":[{"id":"$a","name":"A","parent_id":"$b"},{"id":"$b","name":"B","parent_id":"$a"}]}""",
            )
        }
    }

    @Test
    fun resolvesWholeFieldUuidChains() {
        val compact = id.replace("-", "").uppercase()
        val entry = EntryJsonParser.parse(
            """{"schema":1,"id":"$id","title":"T","revision":1,"usernames":["{REF:P@I:$id}"],"password":"sample"}""",
        )
        kotlinx.coroutines.runBlocking {
            val value = EntryReferences.resolve("{REF:U@I:$compact}") {
                assertEquals(id, it)
                entry
            }
            assertEquals("sample", value)
            val literal = "text {REF:P@I:$id}"
            assertEquals(literal, EntryReferences.resolve(literal) { error("Unexpected lookup") })
        }
    }

    @Test
    fun rejectsCyclesAndMissingFields() {
        val entry = EntryJsonParser.parse(
            """{"schema":1,"id":"$id","title":"T","revision":1,"password":"{REF:P@I:$id}"}""",
        )
        for (field in listOf("P", "U")) {
            assertThrows(VaultFormatException::class.java) {
                kotlinx.coroutines.runBlocking { EntryReferences.resolve("{REF:$field@I:$id}") { entry } }
            }
        }
    }

    @Test
    fun catalogRequiresSha256() {
        fun parse(extra: String) = VaultIndexParser.parseCatalog(
            """{"schema":1,"items":[{"id":"$id","title":"T","revision":1$extra}]}""",
        )
        for (extra in listOf("", ""","ciphertext_sha256":null""", ""","ciphertext_sha256":"oops"""")) {
            assertThrows(VaultFormatException::class.java) { parse(extra) }
        }
        val digest = "a".repeat(64)
        assertEquals(digest, parse(""","ciphertext_sha256":"$digest"""").items.single().ciphertextSha256)
    }

    @Test
    fun rejectsDuplicateCatalogIds() {
        val item = """{"id":"$id","title":"T","revision":1,"ciphertext_sha256":"${"a".repeat(64)}"}"""
        assertThrows(VaultFormatException::class.java) {
            VaultIndexParser.parseCatalog("""{"schema":1,"items":[$item,$item]}""")
        }
    }
}
