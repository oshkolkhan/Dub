package com.qwaicode.dobleparsi.core

enum class VoiceGender { MALE, FEMALE }

data class NarratorVoice(val name: String, val gender: VoiceGender, val category: String)

object NarratorVoices {
    val all: List<NarratorVoice> = listOf(
        NarratorVoice("Bodi", VoiceGender.MALE, "tutor"),
        NarratorVoice("Zephyr", VoiceGender.FEMALE, "tutor"),
        NarratorVoice("Koda", VoiceGender.MALE, "commercial"),
        NarratorVoice("Tavi", VoiceGender.FEMALE, "commercial"),
        NarratorVoice("Rasalgethi", VoiceGender.MALE, "instructional"),
        NarratorVoice("Kira", VoiceGender.FEMALE, "instructional"),
        NarratorVoice("Alnilam", VoiceGender.MALE, "podcast"),
        NarratorVoice("Jori", VoiceGender.FEMALE, "podcast"),
        NarratorVoice("Enzo", VoiceGender.MALE, "storyteller"),
        NarratorVoice("Sami", VoiceGender.FEMALE, "storyteller"),
        NarratorVoice("Gero", VoiceGender.MALE, "assistant"),
        NarratorVoice("Aoede", VoiceGender.FEMALE, "assistant"),
        NarratorVoice("Daro", VoiceGender.MALE, "call_center"),
        NarratorVoice("Fola", VoiceGender.FEMALE, "call_center"),
        NarratorVoice("Finn", VoiceGender.MALE, "concierge"),
        NarratorVoice("Cleo", VoiceGender.FEMALE, "concierge"),
        NarratorVoice("Jett", VoiceGender.MALE, "tech_support"),
        NarratorVoice("Nyla", VoiceGender.FEMALE, "tech_support"),
        NarratorVoice("Elio", VoiceGender.MALE, "professional"),
        NarratorVoice("Zuri", VoiceGender.FEMALE, "professional")
    )

    val categories: List<String> = all.map { it.category }.distinct()

    fun resolveId(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return "Bodi"
        return all.firstOrNull { it.name.equals(trimmed, ignoreCase = true) }?.name ?: "Bodi"
    }

    fun byName(name: String): NarratorVoice =
        all.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: all.first()
}
