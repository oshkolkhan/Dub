package com.darkdub.app.core

enum class VoiceGender { MALE, FEMALE }

data class NarratorVoice(val id: String, val gender: VoiceGender, val style: String)

object NarratorVoices {
    val ALL: List<NarratorVoice> = listOf(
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

    fun find(id: String?): NarratorVoice? {
        val query = id?.trim().orEmpty()
        return ALL.firstOrNull { it.id == query }
    }

    fun resolveId(id: String?): String =
        find(id)?.id ?: "Bodi"
}
