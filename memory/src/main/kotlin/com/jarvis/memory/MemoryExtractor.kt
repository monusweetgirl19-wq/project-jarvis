package com.jarvis.memory

/**
 * Lightweight local heuristic extractor that captures explicit user facts and preferences
 * without spending extra AI API calls.
 */
object MemoryExtractor {

    private data class Rule(val regex: Regex, val category: String, val importance: Int, val format: (MatchResult) -> String)

    private val rules = listOf(
        Rule(
            Regex("""(?i)\b(?:remember that|don't forget that|note that)\s+(.{4,160})"""),
            category = "fact",
            importance = 5,
            format = { it.groupValues[1].trim().trimEnd('.') }
        ),
        Rule(
            Regex("""(?i)\bmy name is\s+([A-Za-z][A-Za-z .'-]{1,40})"""),
            category = "person",
            importance = 5,
            format = { "User's name is ${it.groupValues[1].trim().trimEnd('.')}" }
        ),
        Rule(
            Regex("""(?i)\bcall me\s+([A-Za-z][A-Za-z .'-]{1,32})"""),
            category = "preference",
            importance = 5,
            format = { "User prefers to be called ${it.groupValues[1].trim().trimEnd('.')}" }
        ),
        Rule(
            Regex("""(?i)\bi live in\s+([A-Za-z0-9 ,.'-]{2,60})"""),
            category = "fact",
            importance = 4,
            format = { "User lives in ${it.groupValues[1].trim().trimEnd('.')}" }
        ),
        Rule(
            Regex("""(?i)\bi (?:prefer|like|love)\s+(.{3,100})"""),
            category = "preference",
            importance = 3,
            format = { "User prefers ${it.groupValues[1].trim().trimEnd('.')}" }
        ),
        Rule(
            Regex("""(?i)\bmy (?:favourite|favorite)\s+([a-z ]{2,25})\s+is\s+(.{2,60})"""),
            category = "preference",
            importance = 3,
            format = { "User's favorite ${it.groupValues[1].trim()} is ${it.groupValues[2].trim().trimEnd('.')}" }
        )
    )

    fun extract(userMessage: String): List<Pair<String, MemoryCandidate>> {
        val results = mutableListOf<Pair<String, MemoryCandidate>>()
        val trimmed = userMessage.trim()
        if (trimmed.length < 6) return results
        // Ignore questions so we don't save "my name is what?"
        if (trimmed.endsWith("?")) return results

        for (rule in rules) {
            val match = rule.regex.find(trimmed) ?: continue
            val content = rule.format(match)
            if (content.length in 5..180) {
                results += rule.category to MemoryCandidate(
                    category = rule.category,
                    content = content,
                    importance = rule.importance
                )
                // Only take highest-priority match for explicit "remember" phrasing
                if (rule.importance == 5) break
            }
        }
        return results.distinctBy { it.second.content.lowercase() }
    }

    data class MemoryCandidate(
        val category: String,
        val content: String,
        val importance: Int
    )
}
