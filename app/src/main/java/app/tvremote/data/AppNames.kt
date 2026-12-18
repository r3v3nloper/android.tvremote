package app.tvremote.data

/**
 * Display names for apps known only by their package name. The ADB shell cannot read app labels
 * without extra tools on the TV, so well-known apps come from a table and others get a name
 * guessed from the package (the user can still edit it).
 */
object AppNames {
    private val known = mapOf(
        "com.google.android.youtube.tv" to "YouTube",
        "com.google.android.youtube.tvkids" to "YouTube Kids",
        "com.google.android.youtube.tvmusic" to "YouTube Music",
        "com.netflix.ninja" to "Netflix",
        "com.amazon.amazonvideo.livingroom" to "Prime Video",
        "com.disney.disneyplus" to "Disney+",
        "com.spotify.tv.android" to "Spotify",
        "com.plexapp.android" to "Plex",
        "org.xbmc.kodi" to "Kodi",
        "tv.twitch.android.app" to "Twitch",
        "com.apple.atve.androidtv.appletv" to "Apple TV",
        "com.wbd.stream" to "Max",
        "com.dazn" to "DAZN",
        "de.swr.ard.avp.mobile.android.amazon" to "ARD Mediathek",
        "com.zdf.android.mediathek" to "ZDFmediathek",
        "de.prosiebensat1digital.seventv" to "Joyn",
        "de.rtl.tvnow" to "RTL+",
        "com.waipu.tv" to "waipu.tv",
        "tv.zattoo.android" to "Zattoo",
        "com.google.android.tvlauncher" to "Startseite",
        "com.google.android.apps.tv.launcherx" to "Startseite",
        "com.android.vending" to "Play Store",
        "com.android.tv.settings" to "Einstellungen",
        "com.google.android.play.games" to "Play Games",
        "com.mitv.tvhome" to "Mi Startseite",
    )

    private val filler = setOf(
        "com", "de", "org", "net", "tv", "android", "app", "apps", "mobile", "atv", "androidtv",
        "leanback", "ui", "main", "client", "player", "google", "www", "io", "co",
    )

    fun forPackage(packageName: String): String {
        known[packageName]?.let { return it }
        val parts = packageName.split('.').filter { it.isNotBlank() }
        val meaningful = parts.lastOrNull { it.lowercase() !in filler } ?: parts.lastOrNull() ?: packageName
        return meaningful.replaceFirstChar { it.uppercase() }
    }
}
