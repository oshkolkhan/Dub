package com.darkdub.app.core

import android.icu.text.DateFormat
import android.icu.text.NumberFormat
import android.icu.util.TimeZone
import android.icu.util.ULocale
import java.time.LocalDate
import java.util.Date
import java.util.Locale

object LocaleFormat {
    fun uLocale(lang: String): ULocale {
        val normalized = Loc.normalizeUiLang(lang)
        return when (normalized) {
            "ar" -> ULocale("ar@numbers=arab")
            "fa" -> ULocale("fa_IR@calendar=persian")
            "ur" -> ULocale("ur")
            "ckb" -> ULocale("ckb_IQ@numbers=arab")
            "zh-CN" -> ULocale("zh_Hans_CN")
            else -> ULocale.forLanguageTag(normalized)
        }
    }

    fun number(value: Long, lang: String): String =
        try {
            NumberFormat.getIntegerInstance(uLocale(lang)).format(value)
        } catch (e: Exception) {
            value.toString()
        }

    fun duration(ms: Long, lang: String): String {
        val totalSeconds = maxOf(0L, ms) / 1000L
        return try {
            val format = NumberFormat.getIntegerInstance(uLocale(lang))
            format.isGroupingUsed = false
            format.minimumIntegerDigits = 2
            val minutes = format.format(totalSeconds / 60L)
            val seconds = format.format(totalSeconds % 60L)
            "$minutes:$seconds"
        } catch (e: Exception) {
            String.format(Loc.locale(lang), "%02d:%02d", totalSeconds / 60L, totalSeconds % 60L)
        }
    }

    fun hoursMinutes(totalMinutes: Long, lang: String): String =
        try {
            val locale = uLocale(lang)
            val hoursFormat = NumberFormat.getIntegerInstance(locale).apply {
                isGroupingUsed = false
            }
            val minutesFormat = NumberFormat.getIntegerInstance(locale).apply {
                isGroupingUsed = false
                minimumIntegerDigits = 2
            }
            val hours = hoursFormat.format(totalMinutes / 60L)
            val minutes = minutesFormat.format(totalMinutes % 60L)
            "$hours:$minutes"
        } catch (e: Exception) {
            "${totalMinutes / 60L}:${totalMinutes % 60L}"
        }

    fun date(yyyyMmDd: String, lang: String): String =
        try {
            val millis = LocalDate.parse(yyyyMmDd)
                .atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
            val format = DateFormat.getDateInstance(2, uLocale(lang))
            format.timeZone = TimeZone.GMT_ZONE
            format.format(Date(millis))
        } catch (e: Exception) {
            yyyyMmDd
        }
}
