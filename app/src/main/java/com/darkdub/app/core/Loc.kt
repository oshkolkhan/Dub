package com.darkdub.app.core

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import java.util.Locale

data class UiLanguage(val code: String, val nativeName: String, val isRtl: Boolean = false)

object Loc {
    val UI_LANGUAGES: List<UiLanguage> = listOf(
        UiLanguage("fa", "فارسی", true),
        UiLanguage("en", "English"),
        UiLanguage("ar", "العربية", true),
        UiLanguage("tr", "Türkçe"),
        UiLanguage("ur", "اردو", true),
        UiLanguage("hi", "हिन्दी"),
        UiLanguage("ru", "Русский"),
        UiLanguage("es", "Español"),
        UiLanguage("fr", "Français"),
        UiLanguage("de", "Deutsch"),
        UiLanguage("pt", "Português"),
        UiLanguage("zh-CN", "简体中文"),
        UiLanguage("ja", "日本語"),
        UiLanguage("ko", "한국어"),
        UiLanguage("id", "Bahasa Indonesia"),
        UiLanguage("it", "Italiano"),
        UiLanguage("ckb", "کوردیی سۆرانی", true)
    )

    // Kept for compatibility with existing UI call sites.
    val languages: List<UiLanguage> get() = UI_LANGUAGES

    private val SUPPORTED_CODES: Set<String> = UI_LANGUAGES.map { it.code }.toSet()
    private val RTL_CODES: Set<String> = setOf("fa", "ku")
    private val cache = HashMap<String, Resources>()

    fun defaultUiLang(): String {
        val lang = Locale.getDefault().language.lowercase(Locale.ROOT)
        return when (lang) {
            "in", "id" -> "id"
            "zh" -> "zh-CN"
            "ckb" -> "ckb"
            else -> if (lang in SUPPORTED_CODES) lang else "en"
        }
    }

    fun normalizeUiLang(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return defaultUiLang()
        val lower = trimmed.lowercase(Locale.ROOT)
        return when {
            lower == "in" || lower.startsWith("in-") || lower == "id" || lower.startsWith("id-") -> "id"
            lower.startsWith("zh") -> "zh-CN"
            lower == "ckb" || lower.startsWith("ckb-") -> "ckb"
            else -> {
                val primary = lower.substringBefore('-').substringBefore('_')
                if (primary in SUPPORTED_CODES) primary else "en"
            }
        }
    }

    fun isRtl(code: String): Boolean {
        val normalized = normalizeUiLang(code)
        return normalized in RTL_CODES || normalized.substringBefore('-') in RTL_CODES
    }

    fun locale(code: String): Locale {
        val normalized = normalizeUiLang(code)
        return when (normalized) {
            "id" -> Locale("in")
            "ckb" -> Locale("ckb")
            "zh-CN" -> Locale("zh", "CN")
            else -> Locale.forLanguageTag(normalized)
        }
    }

    @Synchronized
    fun resources(context: Context, uiLang: String): Resources {
        val normalized = normalizeUiLang(uiLang)
        cache[normalized]?.let { return it }
        val loc = locale(normalized)
        val configuration = Configuration(context.applicationContext.resources.configuration)
        configuration.setLocale(loc)
        configuration.setLayoutDirection(loc)
        val res = context.applicationContext.createConfigurationContext(configuration).resources
        cache[normalized] = res
        return res
    }

    fun string(context: Context, uiLang: String, resId: Int): String =
        try {
            resources(context, uiLang).getString(resId)
        } catch (e: Exception) {
            context.getString(resId)
        }

    fun string(context: Context, uiLang: String, resId: Int, vararg args: Any): String =
        try {
            resources(context, uiLang).getString(resId, *args)
        } catch (e: Exception) {
            context.getString(resId, *args)
        }

    fun uiLabel(code: String): String {
        for (lang in UI_LANGUAGES) {
            if (normalizeUiLang(code) == lang.code) {
                return lang.nativeName
            }
        }
        return code
    }
}
