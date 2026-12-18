package app.tvremote.data

import org.junit.Assert.assertEquals
import org.junit.Test

class AppNamesTest {
    @Test
    fun `known apps by name, others guessed from the package`() {
        assertEquals("Netflix", AppNames.forPackage("com.netflix.ninja"))
        assertEquals("Ottplay", AppNames.forPackage("com.ottplay.ottplay"))
        assertEquals("Kodi", AppNames.forPackage("org.xbmc.kodi"))
        assertEquals("Mediaplayer", AppNames.forPackage("com.example.mediaplayer.tv"))
    }
}
