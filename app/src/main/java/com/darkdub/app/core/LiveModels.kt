package com.darkdub.app.core

import java.util.Locale

enum class LiveModelMode { TRANSLATE, INTERPRET }

object LiveModels {
    val BUILT_IN: List<String> = listOf(
        "gemini-4-live-translate",
        "gemini-3.5-live-translate-preview"
    )

    const val DEFAULT_MODEL = "gemini-4-live-translate"

    private val VALID_ID = Regex("^[a-z0-9][a-z0-9._-]*$")
    private val VERSION = Regex("(?:^|-)(\\d+(?:\\.\\d+)?)(?=-|$)")
    private val EXCLUDED = Regex("embedding|robotics|computer-use|image-generation")

    fun normalize(raw: String?): String? {
        var id = raw?.trim().orEmpty()
        if (id.startsWith("models/")) id = id.substring("models/".length)
        id = id.trim().lowercase(Locale.ROOT)
        return if (id.length in 1..120 && VALID_ID.matches(id)) id else null
    }

    fun resolve(raw: String?): String {
        val id = normalize(raw)
        return if (id != null && BUILT_IN.contains(id)) id else DEFAULT_MODEL
    }

    fun mode(id: String): LiveModelMode {
        val lower = id.lowercase(Locale.ROOT)
        return if (lower.contains("translate")) LiveModelMode.TRANSLATE else LiveModelMode.INTERPRET
    }

    fun isTranslate(id: String): Boolean = mode(id) == LiveModelMode.TRANSLATE

    private fun isPreview(id: String): Boolean =
        id.contains("preview") || id.contains("-exp")

    fun version(id: String): Double {
        val match = VERSION.find(id) ?: return 0.0
        return match.groupValues.getOrNull(1)?.toDoubleOrNull() ?: 0.0
    }

    fun isLiveCandidate(id: String, supportedMethods: Collection<String>): Boolean {
        val normalized = normalize(id) ?: return false
        if (EXCLUDED.containsMatchIn(normalized)) return false
        return supportedMethods.any { it.contains("bidiGenerateContent", ignoreCase = true) }
    }

    fun readableName(id: String): String {
        val tokens = id.split('-', '_')
            .filter { it.isNotBlank() && it != "preview" && it != "exp" }
        return tokens.joinToString(" ") { token ->
            when {
                token.equals("gemini", ignoreCase = true) -> "Gemini"
                token.equals("ai", ignoreCase = true) -> "AI"
                else -> token.replaceFirstChar { it.titlecase(Locale.ROOT) }
            }
        }
    }

    fun sortNewestFirst(ids: Collection<String>): List<String> {
        val normalized = ids.mapNotNull { normalize(it) }.distinct()
        return normalized.sortedWith(
            compareByDescending<String> { version(it) }
                .thenBy { if (isPreview(it)) 1 else 0 }
                .thenBy { it }
        )
    }

    fun fresh(models: Collection<String>, known: Collection<String>): List<String> = emptyList()

    fun merge(discovered: Collection<String>, fresh: Collection<String>, selected: String?): List<String> =
        BUILT_IN
}
