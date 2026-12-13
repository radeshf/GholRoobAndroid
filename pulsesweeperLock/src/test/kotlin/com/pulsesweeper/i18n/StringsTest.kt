package com.pulsesweeper.i18n

import com.pulsesweeper.core.Difficulty
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StringsTest {

    @After
    fun reset() {
        Strings.language = Language.EN
    }

    @Test
    fun englishKeepsAsciiDigits() {
        Strings.language = Language.EN
        assertEquals("1,234,567", Strings.num(1234567))
        assertEquals("1:05", Strings.time(65))
        assertEquals("2.5", Strings.combo(2.5f))
        assertEquals("3", Strings.combo(3f))
        assertEquals("9×9 · 10 mines", Strings.fmt(Str.CARD_SIZE, 9, 9, 10))
        assertEquals("Easy", Strings.label(Difficulty.EASY))
        assertFalse(Strings.isRtl)
    }

    @Test
    fun persianUsesPersianDigitsAndSeparators() {
        Strings.language = Language.FA
        assertTrue(Strings.isRtl)
        assertEquals("۱٬۲۳۴٬۵۶۷", Strings.num(1234567))
        assertEquals("۱:۰۵", Strings.time(65))
        assertEquals("۲٫۵", Strings.combo(2.5f))
        assertEquals("۹×۹ · ۱۰ مین", Strings.fmt(Str.CARD_SIZE, 9, 9, 10))
        assertEquals("آسان", Strings.label(Difficulty.EASY))
        assertEquals("ادامه · ۱٬۲۰۰ امتیاز · ۳ بخش", Strings.fmt(Str.INF_CONTINUE, 1200, 3))
    }

    @Test
    fun everyStringHasBothLanguagesAndMatchingPlaceholders() {
        for (s in Str.values()) {
            assertTrue("${s.name} en", s.en.isNotBlank())
            assertTrue("${s.name} fa", s.fa.isNotBlank())
            assertEquals("${s.name} placeholders", s.en.count { it == '%' }, s.fa.count { it == '%' })
        }
    }

    @Test
    fun languageResolution() {
        assertEquals(Language.EN, Strings.resolve(Language.EN, Language.FA, "fa"))
        assertEquals(Language.FA, Strings.resolve(Language.AUTO, Language.FA, "en"))
        assertEquals(Language.FA, Strings.resolve(Language.AUTO, null, "fa"))
        assertEquals(Language.FA, Strings.resolve(Language.AUTO, null, "fa-IR"))
        assertEquals(Language.EN, Strings.resolve(Language.AUTO, null, "de"))
        assertEquals(Language.EN, Strings.resolve(Language.AUTO, null, null))
        assertEquals(Language.FA, Language.fromTag("fa"))
        assertEquals(null, Language.fromTag("xx"))
    }
}
