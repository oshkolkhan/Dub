package com.darkdub.app.core

data class DubLanguage(val code: String, val nativeName: String, val en: String, val fa: String)

object Languages {
    private val special: List<DubLanguage> = listOf(
        DubLanguage("fa", "فارسی", "Persian", "فارسی"),
        DubLanguage("en", "English", "English", "انگلیسی"),
        DubLanguage("ar", "العربية", "Arabic", "عربی"),
        DubLanguage("tr", "Türkçe", "Turkish", "ترکی استانبولی"),
        DubLanguage("ur", "اردو", "Urdu", "اردو"),
        DubLanguage("hi", "हिन्दी", "Hindi", "هندی"),
        DubLanguage("ru", "Русский", "Russian", "روسی"),
        DubLanguage("es", "Español", "Spanish", "اسپانیایی"),
        DubLanguage("fr", "Français", "French", "فرانسوی"),
        DubLanguage("de", "Deutsch", "German", "آلمانی"),
        DubLanguage("pt", "Português", "Portuguese", "پرتغالی"),
        DubLanguage("zh", "中文", "Chinese", "چینی"),
        DubLanguage("it", "Italiano", "Italian", "ایتالیایی"),
        DubLanguage("ja", "日本語", "Japanese", "ژاپنی"),
        DubLanguage("id", "Bahasa Indonesia", "Indonesian", "اندونزیایی"),
        DubLanguage("ko", "한국어", "Korean", "کره‌ای"),
    )

    private val othersRaw: List<DubLanguage> = listOf(
        DubLanguage("af", "Afrikaans", "Afrikaans", "آفریکانس"),
        DubLanguage("ak", "Akan", "Akan", "آکان"),
        DubLanguage("sq", "Shqip", "Albanian", "آلبانیایی"),
        DubLanguage("am", "አማርኛ", "Amharic", "امهری"),
        DubLanguage("hy", "Հայերեն", "Armenian", "ارمنی"),
        DubLanguage("az", "Azərbaycanca", "Azerbaijani", "آذربایجانی"),
        DubLanguage("eu", "Euskara", "Basque", "باسکی"),
        DubLanguage("be", "Беларуская", "Belarusian", "بلاروسی"),
        DubLanguage("bn", "বাংলা", "Bengali", "بنگالی"),
        DubLanguage("bg", "Български", "Bulgarian", "بلغاری"),
        DubLanguage("my", "မြန်မာ", "Burmese", "برمه‌ای"),
        DubLanguage("ca", "Català", "Catalan", "کاتالانی"),
        DubLanguage("ceb", "Cebuano", "Cebuano", "سبوانو"),
        DubLanguage("hr", "Hrvatski", "Croatian", "کرواتی"),
        DubLanguage("cs", "Čeština", "Czech", "چکی"),
        DubLanguage("da", "Dansk", "Danish", "دانمارکی"),
        DubLanguage("nl", "Nederlands", "Dutch", "هلندی"),
        DubLanguage("eo", "Esperanto", "Esperanto", "اسپرانتو"),
        DubLanguage("et", "Eesti", "Estonian", "استونیایی"),
        DubLanguage("fil", "Filipino", "Filipino / Tagalog", "فیلیپینی"),
        DubLanguage("fi", "Suomi", "Finnish", "فنلاندی"),
        DubLanguage("gl", "Galego", "Galician", "گالیسی"),
        DubLanguage("ka", "ქართული", "Georgian", "گرجی"),
        DubLanguage("el", "Ελληνικά", "Greek", "یونانی"),
        DubLanguage("gu", "ગુજરાતી", "Gujarati", "گجراتی"),
        DubLanguage("ht", "Kreyòl ayisyen", "Haitian Creole", "کرئول هائیتی"),
        DubLanguage("ha", "Hausa", "Hausa", "هوسا"),
        DubLanguage("he", "עברית", "Hebrew", "عبری"),
        DubLanguage("hu", "Magyar", "Hungarian", "مجاری"),
        DubLanguage("is", "Íslenska", "Icelandic", "ایسلندی"),
        DubLanguage("ig", "Igbo", "Igbo", "ایگبو"),
        DubLanguage("ga", "Gaeilge", "Irish", "ایرلندی"),
        DubLanguage("jv", "Jawa", "Javanese", "جاوه‌ای"),
        DubLanguage("kn", "ಕನ್ನಡ", "Kannada", "کانادایی"),
        DubLanguage("kk", "Қазақша", "Kazakh", "قزاقی"),
        DubLanguage("km", "ខ្មែរ", "Khmer", "خمری"),
        DubLanguage("rw", "Kinyarwanda", "Kinyarwanda", "کینیارواندا"),
        DubLanguage("lo", "ລາວ", "Lao", "لائوسی"),
        DubLanguage("lv", "Latviešu", "Latvian", "لتونیایی"),
        DubLanguage("lt", "Lietuvių", "Lithuanian", "لیتوانیایی"),
        DubLanguage("mk", "Македонски", "Macedonian", "مقدونی"),
        DubLanguage("ms", "Bahasa Melayu", "Malay", "مالایی"),
        DubLanguage("ml", "മലയാളം", "Malayalam", "مالایالامی"),
        DubLanguage("mr", "मराठी", "Marathi", "مراتی"),
        DubLanguage("mn", "Монгол", "Mongolian", "مغولی"),
        DubLanguage("ne", "नेपाली", "Nepali", "نپالی"),
        DubLanguage("no", "Norsk", "Norwegian", "نروژی"),
        DubLanguage("pl", "Polski", "Polish", "لهستانی"),
        DubLanguage("pa", "ਪੰਜਾਬੀ", "Punjabi", "پنجابی"),
        DubLanguage("ro", "Română", "Romanian", "رومانیایی"),
        DubLanguage("sr", "Српски", "Serbian", "صربی"),
        DubLanguage("sk", "Slovenčina", "Slovak", "اسلواکی"),
        DubLanguage("sl", "Slovenščina", "Slovenian", "اسلوونیایی"),
        DubLanguage("so", "Soomaali", "Somali", "سومالیایی"),
        DubLanguage("sw", "Kiswahili", "Swahili", "سواحیلی"),
        DubLanguage("sv", "Svenska", "Swedish", "سوئدی"),
        DubLanguage("ta", "தமிழ்", "Tamil", "تامیلی"),
        DubLanguage("te", "తెలుగు", "Telugu", "تلوگو"),
        DubLanguage("th", "ไทย", "Thai", "تایلندی"),
        DubLanguage("uk", "Українська", "Ukrainian", "اوکراینی"),
        DubLanguage("uz", "Oʻzbekcha", "Uzbek", "ازبکی"),
        DubLanguage("vi", "Tiếng Việt", "Vietnamese", "ویتنامی"),
        DubLanguage("cy", "Cymraeg", "Welsh", "ولزی"),
        DubLanguage("yi", "ייִדיש", "Yiddish", "ییدیش"),
        DubLanguage("yo", "Yorùbá", "Yoruba", "یوروبا"),
        DubLanguage("zu", "isiZulu", "Zulu", "زولو"),
    )

    val OTHERS: List<DubLanguage> = othersRaw.sortedBy { it.en }

    val ALL: List<DubLanguage> = special + OTHERS

    // Kept for compatibility with existing UI call sites.
    val all: List<DubLanguage> get() = ALL

    val MODELS: List<String> = LiveModels.BUILT_IN

    fun find(code: String): DubLanguage? {
        val query = code.trim().lowercase(java.util.Locale.ROOT)
        ALL.firstOrNull { it.code == query }?.let { return it }
        return ALL.firstOrNull { query.startsWith(it.code + "-") }
    }

    fun english(code: String): String = find(code)?.en ?: code

    fun localizedName(lang: DubLanguage, uiLang: String): String {
        val normalized = Loc.normalizeUiLang(uiLang)
        if (normalized == "fa" && lang.fa.isNotBlank()) return lang.fa
        if (normalized == "en") return lang.en
        val display = try {
            android.icu.util.ULocale.forLanguageTag(lang.code)
                .getDisplayName(LocaleFormat.uLocale(normalized))
        } catch (e: Exception) {
            null
        }
        return if (display.isNullOrBlank() || display.equals(lang.code, ignoreCase = true)) {
            lang.en
        } else {
            display
        }
    }

    fun displayLabel(lang: DubLanguage, uiLang: String): String {
        val localized = localizedName(lang, uiLang)
        return if (!localized.equals(lang.nativeName, ignoreCase = true)) {
            "${lang.nativeName} · $localized"
        } else {
            lang.nativeName
        }
    }

    fun label(code: String, uiLang: String): String =
        find(code)?.let { displayLabel(it, uiLang) } ?: code

    // Kept for compatibility with existing UI call sites.
    fun byCode(code: String): DubLanguage = find(code) ?: ALL.first()

    fun displayName(lang: DubLanguage, uiLang: String): String = label(lang.code, uiLang)
}
