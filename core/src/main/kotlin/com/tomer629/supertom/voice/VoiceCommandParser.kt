package com.tomer629.supertom.voice

sealed interface VoiceCommand {
    enum class Control : VoiceCommand { PAUSE, RESUME, NEXT, SKIP, FINISHER, FINISH }
    data class Log(val reps: Int, val pounds: Double? = null, val rpe: Double? = null,
                   val drop: Boolean = false) : VoiceCommand
}

object VoiceCommandParser {
    private val units = "zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen".split(" ")
    private val tens = "twenty thirty forty fifty sixty seventy eighty ninety".split(" ")
    private val pattern = Regex("""(dropset )?(?:done )?(?:(\d+(?:\.\d+)?) (pounds? for|pounds?|for) )?(\d+)( reps?)?(?: (?:at )?rpe (\d+(?:\.\d+)?))?""")

    private fun normalize(input: String): String {
        val words = input.lowercase().replace(Regex("[,!?-]|\\.(?!\\d)"), " ")
            .trim().split(Regex("\\s+"))
        val output = mutableListOf<String>()
        var i = 0
        while (i < words.size) {
            val word = words[i++]
            val ten = tens.indexOf(word)
            val unit = units.indexOf(word)
            if (ten >= 0) {
                val next = units.indexOf(words.getOrNull(i).orEmpty())
                val ones = if (next in 1..9) { i++; next } else 0
                output += ((ten + 2) * 10 + ones).toString()
            } else output += if (unit >= 0) unit.toString() else word
        }
        return output.joinToString(" ").replace("drop set ", "dropset ").replace("r p e ", "rpe ")
    }

    fun parse(input: String): VoiceCommand? {
        val text = normalize(input)
        when (text) {
            "pause" -> return VoiceCommand.Control.PAUSE
            "resume" -> return VoiceCommand.Control.RESUME
            "next", "next exercise" -> return VoiceCommand.Control.NEXT
            "skip", "skip exercise" -> return VoiceCommand.Control.SKIP
            "finisher done" -> return VoiceCommand.Control.FINISHER
            "finish workout" -> return VoiceCommand.Control.FINISH
        }
        val match = pattern.matchEntire(text)?.groupValues ?: return null
        if (text.split(" ").none { it in setOf("done", "reps", "for", "dropset") }) return null
        val reps = match[4].toIntOrNull()?.takeIf { it in 1..999 } ?: return null
        val pounds = match[2].toDoubleOrNull()
        val rpe = match[6].toDoubleOrNull()
        if (pounds?.isFinite() == false || rpe != null && rpe !in 1.0..10.0) return null
        return VoiceCommand.Log(reps, pounds, rpe, match[1].isNotEmpty())
    }
}
