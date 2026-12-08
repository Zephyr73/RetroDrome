package code.name.monkey.retromusic.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RomajiConverterTest {

    @Test
    fun `detects Japanese lyrics and ignores pure Latin or long pure-Hanzi`() {
        assertTrue(RomajiConverter.needsTransliteration("夜に駆ける"))
        assertTrue(RomajiConverter.needsTransliteration("カタカナ"))
        assertTrue(RomajiConverter.needsTransliteration("紅蓮華"))
        assertFalse(RomajiConverter.needsTransliteration("Hello World"))
        assertFalse(RomajiConverter.needsTransliteration("这是一首非常长的纯中文歌曲歌词没有任何日文假名出现在其中"))
    }

    @Test
    fun `converts kanji, kana, particles, and sokuon using Kuromoji and WanaKana`() {
        val result = RomajiConverter.transliterate("夜に駆ける")
        assertEquals("yoru ni kakeru", result)

        val particles = RomajiConverter.transliterate("君はここへ来て")
        assertTrue(particles.contains("kimi wa"))
        assertTrue(particles.contains("koko e"))
        assertTrue(particles.contains("kite"))

        val sokuon = RomajiConverter.transliterate("ちょっと待って")
        assertEquals("chotto matte", sokuon)
    }

    @Test
    fun `preserves mixed English words and LRC timestamps`() {
        val lrc = """
            [ar:YOASOBI]
            [00:12.34]夜に駆ける
            [00:15.00]Baby 今夜も
        """.trimIndent()

        val converted = RomajiConverter.transliterateLrc(lrc)
        val lines = converted.lines()
        assertEquals("[ar:YOASOBI]", lines[0])
        assertEquals("[00:12.34]yoru ni kakeru", lines[1])
        assertEquals("[00:15.00]Baby kon'ya mo", lines[2])
    }
}
