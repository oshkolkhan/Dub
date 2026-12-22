package com.qwaicode.dobleparsi.core

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

data class UiLanguage(val code: String, val nativeName: String, val isRtl: Boolean = false)

object Loc {
    val languages: List<UiLanguage> = listOf(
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

    private val rtlCodes = setOf("fa", "ku", "ar", "ur", "ckb")
    private val codeSet = languages.map { it.code }.toSet()
    private val resourcesCache = mutableMapOf<String, android.content.res.Resources>()

    fun defaultUiLang(): String {
        val lang = Locale.getDefault().language.lowercase(Locale.ROOT)
        val normalized = when (lang) {
            "in" -> "id"
            "zh" -> "zh-CN"
            "iw" -> "he"
            else -> lang
        }
        return if (normalized in codeSet) normalized else "en"
    }

    fun normalizeUiLang(raw: String?): String {
        if (raw.isNullOrBlank()) return defaultUiLang()
        var candidate = raw.trim().lowercase(Locale.ROOT).replace('_', '-')
        if (candidate == "in") candidate = "id"
        if (candidate == "zh" || candidate.startsWith("zh-")) candidate = "zh-CN"
        if (candidate.length > 2 && candidate[2] == '-') candidate = candidate.substring(0, 2)
        if (candidate in codeSet) return candidate
        val primary = candidate.substringBefore('-')
        val mapped = when (primary) {
            "in" -> "id"
            "zh" -> "zh-CN"
            else -> primary
        }
        return if (mapped in codeSet) mapped else defaultUiLang()
    }

    fun isRtl(code: String): Boolean =
        languages.firstOrNull { it.code == normalizeUiLang(code) }?.isRtl
            ?: code.substringBefore('-') in rtlCodes

    @Synchronized
    fun resources(context: Context, uiLang: String): android.content.res.Resources {
        val lang = normalizeUiLang(uiLang)
        resourcesCache[lang]?.let { return it }
        val configuration = Configuration(context.applicationContext.resources.configuration)
        configuration.setLocale(Locale.forLanguageTag(lang))
        val res = context.applicationContext.createConfigurationContext(configuration).resources
        resourcesCache[lang] = res
        return res
    }

    fun string(context: Context, uiLang: String, resId: Int): String = try {
        resources(context, uiLang).getString(resId)
    } catch (e: Exception) {
        context.getString(resId)
    }

    fun string(context: Context, uiLang: String, resId: Int, vararg args: Any): String = try {
        resources(context, uiLang).getString(resId, *args)
    } catch (e: Exception) {
        context.getString(resId, *args)
    }
}
