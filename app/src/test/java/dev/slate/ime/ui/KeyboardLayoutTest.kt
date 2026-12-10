package dev.slate.ime.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardLayoutTest {
    private val modes = KeyboardPanels()

    private fun keys() = KeyboardLayout.create(400, 232, 1f, modes).keys
    private fun key(token: String) = keys().first { it.token == token }
    private fun open(token: String) = assertTrue(modes.navigate(token, 0L))

    @Test fun everyLetterHasItsAssignedAlternateAndAccurateCenteredHit() {
        val layout = KeyboardLayout.create(400, 232, 1f, modes)
        val letters = layout.keys.filter { it.letter }
        assertEquals("qwertyuiopasdfghjklzxcvbnm", letters.joinToString("") { it.token })
        assertEquals("1234567890~!@#%“”*?()-_:;、", letters.joinToString("") { it.secondary })
        for (k in layout.keys) {
            assertEquals(k, layout.keys[layout.hit(k.center.x * 400, k.center.y * 232)])
            assertTrue(k.bounds.width > 0)
        }
        val bottom = layout.keys.filter { it.center.y > .75f }.map { it.token }
        assertEquals(listOf("SYMBOLS", "NUMBERS", "，", "SPACE", "。", "LANGUAGE", "ENTER"), bottom)
        assertTrue(keys().any { it.token == KeyboardLayout.SEPARATOR })
    }

    @Test fun languageChangesShiftAndPunctuationWithoutChangingLetterGeometry() {
        val chinese = keys().filter { it.letter }.map { it.center }
        modes.setChinese(false)
        assertEquals(chinese, keys().filter { it.letter }.map { it.center })
        assertTrue(keys().any { it.token == KeyboardLayout.SHIFT })
        assertTrue(keys().any { it.token == "." })
        assertTrue(keys().any { it.token == "," })
        modes.navigate(KeyboardLayout.SHIFT, 100L)
        assertEquals("Q", key("q").label)
        assertTrue(modes.afterText(true))
        assertEquals("q", key("q").label)
        modes.navigate(KeyboardLayout.SHIFT, 1000L)
        modes.navigate(KeyboardLayout.SHIFT, 1200L)
        assertEquals(LetterCase.CAPS, modes.letterCase)
        assertFalse(modes.afterText(true))
        modes.navigate(KeyboardLayout.SHIFT, 1800L)
        assertEquals(LetterCase.LOWER, modes.letterCase)
        modes.navigate(KeyboardLayout.SHIFT, 3000L)
        modes.navigate(KeyboardLayout.SHIFT, 3500L)
        assertEquals(LetterCase.LOWER, modes.letterCase)
    }

    @Test fun numericGridIsIndependentAndReturnsToLetters() {
        open(KeyboardLayout.NUMBERS)
        assertEquals(KeyboardPanel.NUMBERS, modes.panel)
        assertEquals(listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", ".", "0", "00"),
            keys().filter { !it.action }.map { it.token })
        assertTrue(keys().any { it.token == KeyboardLayout.BACKSPACE })
        assertTrue(keys().any { it.token == KeyboardLayout.ENTER })
        open(KeyboardLayout.RETURN)
        assertEquals(KeyboardPanel.LETTERS, modes.panel)
    }

    @Test fun allSymbolPagesAreReachableAndReturnToTheOriginPanel() {
        open(KeyboardLayout.NUMBERS)
        open(KeyboardLayout.SYMBOLS)
        open(KeyboardLayout.LOCK)
        for (group in SymbolCategory.entries) {
            open(group.name)
            val seen = mutableListOf<String>()
            repeat(group.pages) {
                seen += keys().filter { !it.action }.map { it.token }
                assertFalse(modes.afterText(false))
                if (group.pages > 1) open(KeyboardLayout.PAGE)
            }
            assertEquals(group.symbols, seen)
            assertEquals(0, modes.page)
        }
        assertEquals(32, SymbolCategory.ENGLISH.symbols.size)
        open(KeyboardLayout.LOCK)
        assertTrue(modes.afterText(false))
        assertEquals(KeyboardPanel.NUMBERS, modes.panel)
        open(KeyboardLayout.RETURN)
        open(KeyboardLayout.SYMBOLS)
        open(KeyboardLayout.RETURN)
        assertEquals(KeyboardPanel.LETTERS, modes.panel)
    }

    @Test fun everyModeFitsPortraitAndLandscape() {
        for ((width, height) in listOf(320 to 180, 900 to 150)) {
            for (panel in listOf(KeyboardLayout.RETURN, KeyboardLayout.NUMBERS, KeyboardLayout.SYMBOLS)) {
                open(panel)
                val layout = KeyboardLayout.create(width, height, 1f, modes)
                for ((index, key) in layout.keys.withIndex()) {
                    assertTrue(key.face.left >= 0f && key.face.right <= width)
                    assertTrue(key.face.bottom <= height && key.face.top < key.face.bottom)
                    assertEquals(index, layout.hit(key.center.x * width, key.center.y * height))
                }
            }
        }
    }
}
