package com.example.jellytune.lyrics

import com.example.jellytune.api.LyricDto
import com.example.jellytune.api.LyricLineDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class LyricsTest {
    @Test
    fun lrcRoundTrip() {
        val synced = Lyrics.Synced(listOf(LyricLine(0, ""), LyricLine(1230, "Hola"), LyricLine(61_050, "Adiós")))
        val parsed = LrcParser.parse(LyricsConvert.toLrc(synced))
        assertEquals(synced, parsed)
    }

    @Test
    fun parserHandlesSeveralTagsOffsetAndHeaders() {
        val l = assertIs<Lyrics.Synced>(LrcParser.parse("[ti:Song]\n[offset:+500]\n[00:10.5][00:20]A\n[00:05.123]B"))
        assertEquals(listOf(LyricLine(4623, "B"), LyricLine(10000, "A"), LyricLine(19500, "A")), l.lines)
        assertEquals(-1, l.indexAt(4622))
        assertEquals(0, l.indexAt(4623))
        assertEquals(2, l.indexAt(99_999))
    }

    @Test
    fun dtoWithAnyLineWithoutStartIsPlain() {
        val dto = LyricDto(listOf(LyricLineDto("a", 10_000_000), LyricLineDto("b", null)))
        assertEquals(Lyrics.Plain("a\nb"), LyricsConvert.fromDto(dto))
        assertNull(LyricsConvert.fromDto(LyricDto(emptyList())))
        assertEquals(Lyrics.Plain("text"), LrcParser.parse("text"))
    }
}
