package code.name.monkey.retromusic.lyrics

import java.util.Locale

/**
 * Pure Kotlin parser and serializer for LRC lyrics.
 */
object LrcParser {
    // Matches one timestamp like [01:23.45] or [01:23.456] or [01:23:45] or [01:23]
    private val TAG_REGEX = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")

    /**
     * Parse raw LRC text into a sorted list of [TimedLine]s.
     * Returns null if no valid timestamped lines are found.
     */
    fun parse(raw: String?): List<TimedLine>? {
        if (raw.isNullOrBlank()) return null

        val result = mutableListOf<TimedLine>()

        for (rawLine in raw.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue

            // Find all timestamps in this line (handles lines with multiple timestamps)
            val matches = TAG_REGEX.findAll(line).toList()
            if (matches.isEmpty()) continue

            // Strip all timestamps to extract the actual lyric text
            val text = line.replace(TAG_REGEX, "").trim()

            for (match in matches) {
                val minStr = match.groupValues[1]
                val secStr = match.groupValues[2]
                val subSecStr = match.groupValues[3]

                val min = minStr.toLongOrNull() ?: continue
                val sec = secStr.toLongOrNull() ?: continue

                val ms = when (subSecStr.length) {
                    1 -> (subSecStr.toLongOrNull() ?: 0L) * 100
                    2 -> (subSecStr.toLongOrNull() ?: 0L) * 10
                    3 -> subSecStr.toLongOrNull() ?: 0L
                    else -> 0L
                }

                val timeMs = min * 60_000L + sec * 1_000L + ms
                result.add(TimedLine(timeMs, text))
            }
        }

        if (result.isEmpty()) return null

        result.sortBy { it.timeMs }
        return result
    }

    /**
     * Checks if the given raw string contains valid LRC timestamp tags.
     */
    fun isLrc(raw: String?): Boolean {
        if (raw.isNullOrBlank()) return false
        return TAG_REGEX.containsMatchIn(raw)
    }

    /**
     * Convert a list of [TimedLine] back to standard LRC string format.
     */
    fun toLrc(lines: List<TimedLine>): String {
        return lines.joinToString(separator = "\n") { line ->
            val time = line.timeMs.coerceAtLeast(0L)
            val minutes = time / 60_000
            val seconds = (time % 60_000) / 1000
            val centiseconds = (time % 1000) / 10
            String.format(Locale.ROOT, "[%02d:%02d.%02d]%s", minutes, seconds, centiseconds, line.text)
        }
    }
}
