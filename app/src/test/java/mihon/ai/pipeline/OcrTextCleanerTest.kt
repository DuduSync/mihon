package mihon.ai.pipeline

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class OcrTextCleanerTest {

    @Test
    fun `joins hyphenated line breaks and normalizes ellipsis and spaces`() {
        val raw = "Eu vou con-\ntinuar . . .   agora!!!"
        assertEquals("Eu vou continuar... agora!", OcrTextCleaner.cleanAndFilter(raw))
    }

    @Test
    fun `filters scanlation junk URLs and page numbers`() {
        assertNull(OcrTextCleaner.cleanAndFilter("Leia primeiro em https://exemplo.com/manga"))
        assertNull(OcrTextCleaner.cleanAndFilter("Traducao: Fulano | Discord.gg/abc"))
        assertNull(OcrTextCleaner.cleanAndFilter("12 / 24"))
        assertNull(OcrTextCleaner.cleanAndFilter("Pag. 7"))
    }

    @Test
    fun `filters standalone sfx and symbol-only noise`() {
        assertNull(OcrTextCleaner.cleanAndFilter("BOOM!"))
        assertNull(OcrTextCleaner.cleanAndFilter("KABOOM"))
        assertNull(OcrTextCleaner.cleanAndFilter("... ?!"))
    }

    @Test
    fun `preserves normal portuguese dialogue`() {
        assertEquals("O que você está fazendo aqui?", OcrTextCleaner.cleanAndFilter("O que você está fazendo aqui?"))
    }
}
