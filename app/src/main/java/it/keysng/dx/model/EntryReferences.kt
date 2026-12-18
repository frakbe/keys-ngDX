package it.keysng.dx.model

/** Same whole-field UUID subset and depth limit as Keys NG desktop. */
object EntryReferences {
    private val pattern = Regex("""\{REF:([UP])@I:([0-9A-Fa-f-]{32,36})\}""")

    fun isReference(value: String) = pattern.matches(value.trim())

    suspend fun resolve(value: String, load: suspend (String) -> CredentialEntry): String {
        var result = value
        val seen = mutableSetOf<Pair<String, String>>()
        while (true) {
            val match = pattern.matchEntire(result.trim()) ?: return result
            val (field, raw) = match.destructured
            val hex = raw.replace("-", "").lowercase()
            formatCheck(hex.length == 32) { "UUID del riferimento non valido" }
            val id = listOf(hex.take(8), hex.substring(8, 12), hex.substring(12, 16),
                hex.substring(16, 20), hex.substring(20)).joinToString("-")
            formatCheck(seen.add(id to field)) { "Riferimento ciclico fra voci" }
            formatCheck(seen.size <= 32) { "Troppi riferimenti concatenati" }
            val entry = load(id)
            result = (if (field == "U") entry.usernames.firstOrNull() else entry.password)
                ?: throw VaultFormatException("Campo di destinazione assente")
        }
    }
}
