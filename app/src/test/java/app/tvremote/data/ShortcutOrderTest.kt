package app.tvremote.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ShortcutOrderTest {
    @Test
    fun `moving changes only the order`() {
        val list = listOf("YouTube", "Netflix", "Prime", "Plex", "Televiso")
        assertEquals(listOf("Televiso", "YouTube", "Netflix", "Prime", "Plex"), list.moved(4, 0))
        assertEquals(listOf("YouTube", "Prime", "Netflix", "Plex", "Televiso"), list.moved(2, 1))
        assertEquals(listOf("Netflix", "YouTube", "Prime", "Plex", "Televiso"), list.moved(0, 1))
        assertEquals(list, list.moved(0, -1))
        assertEquals(list, list.moved(5, 0))
    }

    @Test
    fun `removed built-ins can be restored`() {
        val custom = AppShortcut("Televiso", "com.ottplay.ottplay")
        val withoutNetflix = BuiltInShortcuts.all.filterNot { it.label == "Netflix" } + custom
        assertEquals(listOf("Netflix"), withoutNetflix.missingBuiltIns().map { it.label })
        assertEquals(emptyList<AppShortcut>(), (withoutNetflix + withoutNetflix.missingBuiltIns()).missingBuiltIns())
    }
}
