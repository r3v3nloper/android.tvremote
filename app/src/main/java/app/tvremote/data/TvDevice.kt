package app.tvremote.data

/** A TV the user has added. [name] is also the TV's mDNS service name when it was discovered. */
data class TvDevice(
    val id: String,
    val name: String,
    val host: String,
    val port: Int = DEFAULT_REMOTE_PORT,
    val pairingPort: Int = DEFAULT_PAIRING_PORT,
    val paired: Boolean = false,
    /** SHA-256 of the TV's certificate, learned on the first successful connection after pairing. */
    val certificateFingerprint: String? = null,
    val lastUsed: Long = 0L,
    /** Start apps over ADB network debugging instead of app links. */
    val adbEnabled: Boolean = false,
    val adbPort: Int = DEFAULT_ADB_PORT,
    /** Screen (package/activity) the input button opens over ADB, for TVs that ignore the input key. */
    val inputComponent: String? = null,
) {
    companion object {
        const val DEFAULT_REMOTE_PORT = 6466
        const val DEFAULT_PAIRING_PORT = 6467
        const val DEFAULT_ADB_PORT = 5555
    }
}

/** A button that opens an app on the TV through an app link (deep link). */
data class AppShortcut(val label: String, val link: String, val builtIn: Boolean = false)

/** Returns a copy with the element at [from] moved to index [to]; out-of-range moves change nothing. */
fun <T> List<T>.moved(from: Int, to: Int): List<T> {
    if (from !in indices || to !in indices || from == to) return this
    return toMutableList().apply { add(to, removeAt(from)) }
}

/** Built-in shortcuts the user removed, in their default order (to offer restoring them). */
fun List<AppShortcut>.missingBuiltIns(): List<AppShortcut> =
    BuiltInShortcuts.all.filter { builtIn -> none { it.link == builtIn.link } }

object BuiltInShortcuts {
    val all = listOf(
        AppShortcut("YouTube", "https://www.youtube.com", builtIn = true),
        AppShortcut("Netflix", "https://www.netflix.com/title", builtIn = true),
        AppShortcut("Prime Video", "https://app.primevideo.com", builtIn = true),
        AppShortcut("Disney+", "https://www.disneyplus.com", builtIn = true),
        AppShortcut("Spotify", "spotify://", builtIn = true),
        AppShortcut("Plex", "plex://", builtIn = true),
    )
}
