package io.github.rudolfhk.audiosaver.core.pipeline

import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FileNamesTest {

    /** Runs [block] as if the phone were set to [tag], e.g. Arabic with its own digits. */
    private fun <T> inLocale(tag: String, block: () -> T): T {
        val before = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag(tag))
        return try {
            block()
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test fun `track numbers use plain digits whatever the phone's language`() {
        for (tag in listOf("ar-EG", "fa-IR", "bn-BD", "mr-IN", "de-DE")) {
            assertEquals("03 - Back In Black.m4a", inLocale(tag) { FileNames.forTrack("AC/DC", "Back In Black", "m4a", trackNumber = 3) }, tag)
        }
    }

    @Test fun `a long name is never cut through the middle of an emoji`() {
        // 119 letters, then an emoji (two UTF-16 chars): the cut at 120 falls between its halves.
        val title = "a".repeat(119) + "\uD83C\uDFB5 more"
        val name = FileNames.forTrack(null, title, "m4a")
        val base = name.removeSuffix(".m4a")
        assertTrue(base.length <= 120, "${base.length} chars")
        assertTrue(base.none { it.isSurrogate() } || base.windowed(2).any { Character.isSurrogatePair(it[0], it[1]) }, "half an emoji in \"$base\"")
        assertTrue(!base.last().isHighSurrogate(), "ends with half an emoji")
        assertEquals("a".repeat(119), base)
    }

    @Test fun `an emoji that fits is kept`() {
        val title = "a".repeat(118) + "\uD83C\uDFB5"
        assertEquals(title + ".m4a", FileNames.forTrack(null, title, "m4a"))
    }

    @Test fun `long titles in scripts with more bytes per letter still fit the file system`() {
        // A file name holds at most 255 bytes. 100 Japanese letters (YouTube's title limit) are 300.
        val title = "音".repeat(100)
        val names = listOf(
            FileNames.forTrack("アーティスト", title, "opus"),
            FileNames.forTrack(null, title, "mp4"),
            FileNames.forTrack(null, title, "m4a", trackNumber = 12),
            FileNames.forFolder(title),
            FileNames.forTrack(null, "🎵".repeat(100), "m4a"),
        )
        for (name in names) {
            val bytes = name.toByteArray(Charsets.UTF_8)
            // Leaves room for " (12)" after a name clash and for ".zh-Hant-TW.srt" next to a video.
            assertTrue(bytes.size <= 235, "${bytes.size} bytes: $name")
            assertEquals(name, String(bytes, Charsets.UTF_8), "cut through a letter")
        }
        assertEquals("音".repeat(60) + ".m4a", FileNames.forTrack(null, "音".repeat(60), "m4a"), "180 bytes are fine")
    }

    @Test fun `folder names are cut the same way`() {
        val album = "b".repeat(119) + "\uD83D\uDE00"
        assertEquals("b".repeat(119), FileNames.forFolder(album))
    }
}
