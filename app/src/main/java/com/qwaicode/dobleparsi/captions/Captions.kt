package com.qwaicode.dobleparsi.captions

import java.util.Locale

data class Cue(
    val startMs: Long,
    val endMs: Long,
    val sourceText: String = "",
    val targetText: String = ""
)

object CueTiming {
    fun arrange(cues: List<Cue>): List<Cue> {
        val sorted = cues.filter { it.targetText.isNotBlank() || it.sourceText.isNotBlank() }
            .sortedBy { it.startMs }
        val result = mutableListOf<Cue>()
        for (i in sorted.indices) {
            var cue = sorted[i]
            val safeEnd = if (cue.endMs > cue.startMs) cue.endMs else cue.startMs + 1200L
            cue = cue.copy(endMs = safeEnd)
            if (i + 1 < sorted.size) {
                val nextStart = sorted[i + 1].startMs
                if (cue.endMs > nextStart && nextStart > cue.startMs) {
                    cue = cue.copy(endMs = nextStart)
                }
            }
            result.add(cue)
        }
        return result
    }
}

class CaptionTrack {
    private val _cues = mutableListOf<Cue>()

    @Synchronized
    fun add(cue: Cue) {
        _cues.add(cue)
    }

    @Synchronized
    fun cues(): List<Cue> = CueTiming.arrange(_cues.toList())

    @Synchronized
    fun clear() = _cues.clear()

    @Synchronized
    val size: Int get() = _cues.size
}

fun formatBidi(text: String): String {
    val rtl = text.any { ch ->
        ch in '\u0600'..'\u06FF' || ch in '\u0590'..'\u05FF' ||
            ch in '\uFB1D'..'\uFDFF' || ch in '\uFE70'..'\uFEFF'
    }
    return if (rtl) "\u202B$text\u202C" else text
}

object Subtitles {
    fun timestamp(ms: Long, separator: Char): String {
        val value = ms.coerceAtLeast(0L)
        val hours = value / 3600000L
        val minutes = (value % 3600000L) / 60000L
        val seconds = (value % 60000L) / 1000L
        val millis = value % 1000L
        return String.format(Locale.US, "%02d:%02d:%02d%s%03d", hours, minutes, seconds, separator, millis)
    }

    private fun cueText(cue: Cue, bilingual: Boolean): String {
        val target = cue.targetText.trim()
        val source = cue.sourceText.trim()
        return if (bilingual && source.isNotEmpty() && source != target) {
            val main = target.ifEmpty { source }
            main + "\n" + source
        } else {
            target.ifEmpty { source }
        }
    }

    fun srtFile(cues: List<Cue>, offsetMs: Long = 0L, bilingual: Boolean = false): String {
        val arranged = CueTiming.arrange(cues)
        val out = StringBuilder()
        arranged.forEachIndexed { index, cue ->
            out.append(index + 1).append('\n')
            out.append(timestamp(cue.startMs + offsetMs, ','))
            out.append(" --> ")
            out.append(timestamp(cue.endMs + offsetMs, ','))
            out.append('\n')
            out.append(cueText(cue, bilingual))
            out.append("\n\n")
        }
        return out.toString()
    }

    fun vttFile(cues: List<Cue>, offsetMs: Long = 0L, bilingual: Boolean = false): String {
        val arranged = CueTiming.arrange(cues)
        val out = StringBuilder("WEBVTT\n\n")
        arranged.forEachIndexed { index, cue ->
            out.append(index + 1).append('\n')
            out.append(timestamp(cue.startMs + offsetMs, '.'))
            out.append(" --> ")
            out.append(timestamp(cue.endMs + offsetMs, '.'))
            out.append('\n')
            out.append(cueText(cue, bilingual))
            out.append("\n\n")
        }
        return out.toString()
    }

    fun fileContent(format: String, cues: List<Cue>, offsetMs: Long, bilingual: Boolean): String =
        if (format.equals("vtt", ignoreCase = true)) vttFile(cues, offsetMs, bilingual)
        else srtFile(cues, offsetMs, bilingual)
}
