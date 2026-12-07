package com.codetrio.spatialflow.data.lyrics

object QrcParser {
    private val linePattern = Regex("\\[(\\d+),(\\d+)]([^\\r\\n]*)")
    private val syllablePattern = Regex("(.*?)\\((\\d+),(\\d+)(?:,\\d+)?\\)")
    private val creditPattern = Regex("^(?:作词|作曲|编曲|词曲|制作人|词|曲|监制|演唱|发行|出品|混音|录音|和声|母带|composer|lyricist|arranger|lyrics\\s+by|composed\\s+by|arranged\\s+by|producer|copyright)\\s*[:：]", RegexOption.IGNORE_CASE)
    private val metadataPattern = Regex("^\\[(?:ti|ar|al|by|offset|id|hash|sign|qq|total|length):", RegexOption.IGNORE_CASE)
    private val contentAttribute = Regex("LyricContent=\"([\\s\\S]*?)\"", RegexOption.IGNORE_CASE)

    @JvmStatic fun isQrc(raw: String): Boolean = linePattern.containsMatchIn(raw) || raw.contains("LyricContent=", true)

    @JvmStatic fun parse(raw: String): List<LyricLine> {
        val source = contentAttribute.find(raw)?.groupValues?.get(1)?.let { TtmlParser.stripMarkup(it) } ?: raw
        val lines = linePattern.findAll(source.take(1_048_576)).mapNotNull { match ->
            val start = match.groupValues[1].toLongOrNull() ?: return@mapNotNull null
            val duration = match.groupValues[2].toLongOrNull() ?: return@mapNotNull null
            if (start > Long.MAX_VALUE - duration) return@mapNotNull null
            val body = match.groupValues[3]
            val words = parseSyllables(body)
            val text = syllablePattern.replace(body) { it.groupValues[1] }.trim()
            if (text.isBlank() || isMetadataOrCreditLine(text)) null else LyricLine(start, text, isWordByWord = words.isNotEmpty(), words = words, endTimeMs = start + duration)
        }.toList().sortedBy { it.startTimeMs }
        return insertInterludes(lines)
    }

    @JvmStatic fun parseSyllables(raw: String): List<LyricWord> {
        val words = ArrayList<LyricWord>()
        var offset = 0
        val leading = raw.length - raw.trimStart().length
        for (match in syllablePattern.findAll(raw)) {
            val text = match.groupValues[1]
            val start = match.groupValues[2].toLongOrNull() ?: continue
            val duration = match.groupValues[3].toLongOrNull() ?: continue
            val first = offset + text.length - text.trimStart().length - leading
            val last = offset + text.trimEnd().length - 1 - leading
            if (first >= 0 && last >= first && start <= Long.MAX_VALUE - duration) words.add(LyricWord(text.trim(), start, duration, first..last))
            offset += text.length
        }
        return words
    }

    @JvmStatic fun isMetadataOrCreditLine(line: String): Boolean = creditPattern.containsMatchIn(line.trim()) || metadataPattern.containsMatchIn(line.trim())

    @JvmStatic fun insertInterludes(lines: List<LyricLine>): List<LyricLine> {
        val sorted = lines.sortedBy { it.startTimeMs }
        val result = ArrayList<LyricLine>()
        for ((index, line) in sorted.withIndex()) {
            if (index == 0 && line.startTimeMs > 5000) result.add(LyricLine(0, "♪", true, endTimeMs = line.startTimeMs))
            result.add(line)
            val next = sorted.getOrNull(index + 1) ?: continue
            val end = line.endTimeMs.takeIf { it > line.startTimeMs } ?: line.words.maxOfOrNull { it.absoluteStartTimeMs + it.durationMs } ?: line.startTimeMs
            if (!line.isInterlude && next.startTimeMs - end > 5000) result.add(LyricLine(end, "♪", true, endTimeMs = next.startTimeMs))
        }
        return result
    }
}

