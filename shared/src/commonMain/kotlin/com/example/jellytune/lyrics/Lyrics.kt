package com.example.jellytune.lyrics

import com.example.jellytune.api.LyricDto
import com.example.jellytune.api.TICKS_PER_MS

/** Lyrics of a track. */
sealed interface Lyrics {
    /** Synced lyrics. [lines] are in time order; an empty [LyricLine.text] starts a part without lyrics. */
    data class Synced(val lines: List<LyricLine>) : Lyrics {
        /** Index of the line sung at [positionMs]; -1 before the first line. */
        fun indexAt(positionMs: Long): Int {
            var low = 0
            var high = lines.size - 1
            var found = -1
            while (low <= high) {
                val mid = (low + high) ushr 1
                if (lines[mid].timeMs <= positionMs) {
                    found = mid
                    low = mid + 1
                } else {
                    high = mid - 1
                }
            }
            return found
        }
    }

    /** Unsynced lyrics, shown as is. */
    data class Plain(val text: String) : Lyrics
}

data class LyricLine(val timeMs: Long, val text: String)

object LyricsConvert {
    /** The server's LyricDto: synced when every line has a Start (ticks), plain otherwise. null when empty. */
    fun fromDto(dto: LyricDto): Lyrics? {
        if (dto.lyrics.isEmpty()) return null
        return if (dto.lyrics.all { it.start != null }) {
            Lyrics.Synced(dto.lyrics.map { LyricLine(it.start!! / TICKS_PER_MS, it.text) }.sortedBy { it.timeMs })
        } else {
            val text = dto.lyrics.joinToString("\n") { it.text }.trim()
            if (text.isEmpty()) null else Lyrics.Plain(text)
        }
    }

    /** LRC text of synced lyrics ([mm:ss.xx] per line), saved next to a downloaded track. */
    fun toLrc(lyrics: Lyrics.Synced): String = lyrics.lines.joinToString("\n") { line ->
        val totalCs = line.timeMs / 10
        val min = totalCs / 6000
        val sec = (totalCs / 100) % 60
        val cs = totalCs % 100
        "[" + min.toString().padStart(2, '0') + ":" + sec.toString().padStart(2, '0') + "." +
            cs.toString().padStart(2, '0') + "]" + line.text
    }
}

/**
 * LRC text → [Lyrics] (for the .lrc saved with a download). Handles `[mm:ss.xx] text` with 0–3 fraction
 * digits, several time tags on one line, lines with only a time tag, header tags (`[ti:…]`, not shown) and
 * `[offset:+500]` (milliseconds; positive makes the lyrics earlier). Text without time tags is [Lyrics.Plain].
 */
object LrcParser {
    private val TIME_TAG = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
    private val ID_TAG = Regex("""^\[([A-Za-z#]+):(.*)]$""")

    fun parse(raw: String): Lyrics? {
        val text = raw.replace("\r\n", "\n").replace('\r', '\n')
        if (text.isBlank()) return null
        val lines = ArrayList<LyricLine>()
        var offsetMs = 0L
        for (line in text.split('\n')) {
            val trimmed = line.trim()
            val id = ID_TAG.matchEntire(trimmed)
            if (id != null) {
                if (id.groupValues[1].equals("offset", ignoreCase = true)) {
                    offsetMs = id.groupValues[2].trim().removePrefix("+").toLongOrNull() ?: 0L
                }
                continue
            }
            var rest = trimmed
            val times = ArrayList<Long>()
            while (true) {
                val match = TIME_TAG.find(rest)
                if (match == null || match.range.first != 0) break
                times += toMillis(match)
                rest = rest.substring(match.range.last + 1).trimStart()
            }
            for (time in times) lines += LyricLine(time, rest.trim())
        }
        if (lines.isEmpty()) return Lyrics.Plain(text.trim())
        return Lyrics.Synced(lines.map { it.copy(timeMs = (it.timeMs - offsetMs).coerceAtLeast(0L)) }.sortedBy { it.timeMs })
    }

    private fun toMillis(match: MatchResult): Long {
        val minutes = match.groupValues[1].toLong()
        val seconds = match.groupValues[2].toLong()
        val fraction = match.groupValues[3]
        val millis = if (fraction.isEmpty()) 0L else fraction.padEnd(3, '0').toLong()
        return minutes * 60_000L + seconds * 1_000L + millis
    }
}
