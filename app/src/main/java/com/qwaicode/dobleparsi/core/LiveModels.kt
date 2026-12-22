package com.qwaicode.dobleparsi.core

import java.util.Locale

enum class LiveModelMode { TRANSLATE, AUDIO }

object LiveModels {
    val BUILT_IN: List<String> = listOf(
        "gemini-4-live-translate",
        "gemini-3.5-live-translate-preview"
    )
    const val DEFAULT_MODEL = "gemini-4-live-translate"

    private val VALID_ID = Regex("^[a-z0-9][a-z0-9._-]*$")
    private val VERSION = Regex("(?:^|-|_)(\\d+(?:\\.\\d+)?)(?=-|$|_)")
    private val EXCLUDED = Regex("embedding|robotics|computer-use|image-generation")

    fun normalize(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val id = raw.trim().lowercase(Locale.ROOT).removePrefix("models/")
        return if (VALID_ID.matches(id)) id else null
    }

    fun resolve(raw: String?): String {
        val id = normalize(raw)
        return if (id != null && BUILT_IN.contains(id)) id else DEFAULT_MODEL
    }

    fun mode(id: String): LiveModelMode {
        val lower = id.lowercase(Locale.ROOT)
        return if (lower.contains("translate")) LiveModelMode.TRANSLATE else LiveModelMode.AUDIO
    }

    fun isTranslate(id: String): Boolean = mode(id) == LiveModelMode.TRANSLATE

    fun isPreview(id: String): Boolean = id.lowercase(Locale.ROOT).contains("preview")

    fun version(id: String): Double {
        val match = VERSION.find(id.lowercase(Locale.ROOT)) ?: return 0.0
        return match.groupValues.getOrNull(1)?.toDoubleOrNull() ?: 0.0
    }

    fun isLiveCandidate(id: String, supportedMethods: Collection<String> = emptyList()): Boolean {
        val normalized = normalize(id) ?: return false
        if (EXCLUDED.containsMatchIn(normalized)) return false
        if (supportedMethods.isNotEmpty()) {
            return supportedMethods.any { it.contains("bidiGenerateContent", ignoreCase = true) }
        }
        return normalized.contains("live") || isTranslate(normalized)
    }

    fun readableName(id: String): String {
        val clean = normalize(id) ?: return id
        val parts = clean.split('-', '_', '.', '/').filter { it.isNotEmpty() }
        return parts.joinToString(" ") { part ->
            if (part.all { it.isDigit() || it == '.' }) part
            else part.replaceFirstChar { it.titlecase(Locale.ROOT) }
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

    fun merge(discovered: Collection<String>, fresh: Collection<String>, selected: String?): List<String> {
        val merged = (BUILT_IN + discovered + fresh).mapNotNull { normalize(it) }.distinct().toMutableList()
        val sel = normalize(selected)
        if (sel != null && sel !in merged) merged.add(sel)
        return sortNewestFirst(merged)
    }
}
