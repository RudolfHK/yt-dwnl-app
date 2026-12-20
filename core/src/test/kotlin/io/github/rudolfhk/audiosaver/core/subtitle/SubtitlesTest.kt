package io.github.rudolfhk.audiosaver.core.subtitle

import io.github.rudolfhk.audiosaver.core.audio.TimeRange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SubtitlesTest {

    private fun track(code: String, auto: Boolean = false) =
        SubtitleTrack("https://example.com/$code${if (auto) "-auto" else ""}", code, null, auto, SubtitleFormat.SRV1)

    @Test fun `phone language first, then English, then the first track`() {
        val tracks = listOf(track("ja"), track("en"), track("de-DE"))
        assertEquals("de-DE", SubtitleChooser.choose(tracks, listOf("de-AT", "fr"))?.languageCode, "same base language")
        assertEquals("en", SubtitleChooser.choose(tracks, listOf("fr"))?.languageCode)
        assertEquals("ja", SubtitleChooser.choose(listOf(track("ja"), track("ko")), listOf("fr"))?.languageCode)
    }

    @Test fun `an exact match beats a base language match`() {
        val tracks = listOf(track("pt"), track("pt-BR"))
        assertEquals("pt-BR", SubtitleChooser.choose(tracks, listOf("pt-BR"))?.languageCode)
        assertEquals("pt", SubtitleChooser.choose(tracks, listOf("pt-PT"))?.languageCode)
        assertEquals("pt-BR", SubtitleChooser.choose(tracks, listOf("pt_br"))?.languageCode, "underscores and case don't matter")
    }

    @Test fun `written by a person beats speech recognition in the phone language`() {
        val tracks = listOf(track("de", auto = true), track("en"))
        assertEquals("en", SubtitleChooser.choose(tracks, listOf("de"))?.languageCode)
        assertEquals("de", SubtitleChooser.choose(listOf(track("de", auto = true)), listOf("fr"))?.languageCode, "auto only: still saved")
        assertNull(SubtitleChooser.choose(emptyList(), listOf("de")))
    }

    @Test fun `srv1 with double escaping, overlaps and gaps`() {
        val xml = """<?xml version="1.0" encoding="utf-8" ?><transcript>
            <text start="0.5" dur="2.0">It&amp;#39;s &amp;quot;fine&amp;quot;</text>
            <text start="2" dur="1.5">Second &amp;amp; third</text>
            <text start="4" dur="1">Line one
Line two</text>
            <text start="6" dur="1"></text>
            <text start="7" dur="1"/><text start="8" dur="1">After an empty one</text>
        </transcript>"""
        val cues = SubtitleConverter.parseSrv1(xml)
        assertEquals(
            listOf(
                Cue(500, 2000, "It's \"fine\""),
                Cue(2000, 3500, "Second & third"),
                Cue(4000, 5000, "Line one\nLine two"),
                Cue(8000, 9000, "After an empty one"),
            ),
            cues,
        )
    }

    @Test fun `vtt with header, notes, settings, inline tags and hours`() {
        val vtt = """
            WEBVTT
            Kind: captions
            Language: en

            NOTE this is skipped

            1
            00:00:01.000 --> 00:00:03.500 align:start position:0%
            <c.colorE5E5E5>Hello</c> <i>there</i>

            01:02:03.004 --> 01:02:05.000
            Fish &amp; chips
        """.trimIndent()
        assertEquals(
            listOf(Cue(1000, 3500, "Hello there"), Cue(3_723_004, 3_725_000, "Fish & chips")),
            SubtitleConverter.parseVtt(vtt),
        )
    }

    @Test fun `youtube roll-up captions lose their repeated lines`() {
        val vtt = """
            WEBVTT

            00:00:00.000 --> 00:00:02.000
            first words

            00:00:02.000 --> 00:00:02.010
            first words

            00:00:02.010 --> 00:00:04.000
            first words
            then<00:00:02.500><c> more</c>

            00:00:04.000 --> 00:00:06.000
            then more
            and the end
        """.trimIndent()
        assertEquals(
            listOf(Cue(0, 2000, "first words"), Cue(2010, 4000, "then more"), Cue(4000, 6000, "and the end")),
            SubtitleConverter.parseVtt(vtt),
        )
    }

    @Test fun `srt output`() {
        val srt = SubtitleConverter.toSrt(listOf(Cue(500, 2000, "Hi"), Cue(3_723_004, 3_725_000, "Two\nlines")))
        assertEquals("1\n00:00:00,500 --> 00:00:02,000\nHi\n\n2\n01:02:03,004 --> 01:02:05,000\nTwo\nlines\n\n", srt)
    }

    @Test fun `cues without a duration still show until the next one`() {
        val cues = SubtitleConverter.tidy(listOf(Cue(1000, 1000, "a"), Cue(1500, 1200, "b"), Cue(9000, 9000, "c")))
        assertEquals(listOf(Cue(1000, 1500, "a"), Cue(1500, 3500, "b"), Cue(9000, 11000, "c")), cues)
    }

    @Test fun `lrc output with header, one line per cue and a blank line in longer breaks`() {
        val lrc = SubtitleConverter.toLrc(
            listOf(
                Cue(12_340, 15_000, "First line\nwraps here"),
                Cue(15_000, 17_000, "Right after"),
                Cue(61_005, 63_000, "After a break"),
                Cue(3_723_004, 3_725_000, "Over an hour in"),
            ),
            title = "Song [Live]",
            artist = "Artist",
        )
        assertEquals(
            "[ti:Song Live]\n[ar:Artist]\n" +
                "[00:12.34]First line wraps here\n" +
                "[00:15.00]Right after\n[00:17.00]\n" +
                "[01:01.00]After a break\n[01:03.00]\n" +
                "[62:03.00]Over an hour in\n[62:05.00]\n",
            lrc,
        )
    }

    @Test fun `lrc leaves out sound labels and music notes, they are not lyrics`() {
        val lrc = SubtitleConverter.toLrc(
            listOf(
                Cue(0, 1000, "[Music]"),
                Cue(1000, 2000, "♪ Hold on ♪"),
                Cue(2000, 3000, "[Chorus] We sing\n(Applause)"),
                Cue(3000, 4000, "♪♪"),
            ),
            title = null,
            artist = " ",
        )
        assertEquals("[00:01.00]Hold on\n[00:02.00]We sing\n[00:03.00]\n", lrc)
    }

    @Test fun `cut shifts the cues to the new start and drops what was cut off`() {
        val cues = listOf(Cue(500, 2000, "a"), Cue(2500, 4000, "b"), Cue(9000, 9500, "c"))
        assertEquals(cues, SubtitleConverter.cut(cues, TimeRange.ALL))
        assertEquals(
            listOf(Cue(0, 1000, "a"), Cue(1500, 3000, "b")),
            SubtitleConverter.cut(cues, TimeRange(1000, 5000)),
        )
        assertEquals(listOf(Cue(0, 500, "c")), SubtitleConverter.cut(cues, TimeRange(9000)))
    }
}
