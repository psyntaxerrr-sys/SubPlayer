package com.example.subplayer

data class Cue(val start: Long, val end: Long, val text: String)

object SubtitleParser {
    private val timing = Regex("""(?:(\d+):)?(\d{1,2}):(\d{2})[,.](\d{3})\s*-->\s*(?:(\d+):)?(\d{1,2}):(\d{2})[,.](\d{3})""")

    fun parse(raw: String): List<Cue> =
        raw.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')
            .split(Regex("\n[ \t]*\n"))
            .mapNotNull { block ->
                val lines = block.trim().lines()
                val i = lines.indexOfFirst { timing.containsMatchIn(it) }
                if (i < 0) return@mapNotNull null
                val g = timing.find(lines[i])!!.groupValues
                fun ms(o: Int) = (g[o].toLongOrNull() ?: 0L) * 3600000 +
                    g[o + 1].toLong() * 60000 + g[o + 2].toLong() * 1000 + g[o + 3].toLong()
                val text = lines.drop(i + 1).joinToString("\n")
                    .replace(Regex("<[^>]*>|\\{\\\\[^}]*\\}"), "")
                    .replace("&lt;", "<").replace("&gt;", ">")
                    .replace("&nbsp;", " ").replace("&amp;", "&")
                Cue(ms(1), ms(5), text)
            }.sortedBy { it.start }

    fun textAt(cues: List<Cue>, pos: Long) =
        cues.filter { pos >= it.start && pos < it.end }.joinToString("\n") { it.text }
}
