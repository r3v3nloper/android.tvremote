package app.tvremote.protocol

/**
 * Messages of the remote-control channel (TCP port 6466), see `remotemessage.proto`
 * of the Android TV Remote Service v2 protocol. Only the parts this app uses are
 * modelled.
 */
object RemoteProtocol {
    // Fields of RemoteMessage
    const val FIELD_CONFIGURE = 1
    const val FIELD_SET_ACTIVE = 2
    const val FIELD_ERROR = 3
    const val FIELD_PING_REQUEST = 8
    const val FIELD_PING_RESPONSE = 9
    const val FIELD_KEY_INJECT = 10
    const val FIELD_IME_KEY_INJECT = 20
    const val FIELD_IME_BATCH_EDIT = 21
    const val FIELD_IME_SHOW_REQUEST = 22
    const val FIELD_START = 40
    const val FIELD_SET_VOLUME_LEVEL = 50
    const val FIELD_APP_LINK_LAUNCH = 90

    // Feature bits negotiated in RemoteConfigure / RemoteSetActive
    const val FEATURE_PING = 1 shl 0
    const val FEATURE_KEY = 1 shl 1
    const val FEATURE_IME = 1 shl 2
    const val FEATURE_POWER = 1 shl 5
    const val FEATURE_VOLUME = 1 shl 6
    const val FEATURE_APP_LINK = 1 shl 9
    const val SUPPORTED_FEATURES =
        FEATURE_PING or FEATURE_KEY or FEATURE_IME or FEATURE_POWER or FEATURE_VOLUME or FEATURE_APP_LINK

    fun configure(features: Int, model: String, vendor: String, appVersion: String): ByteArray =
        ProtoWriter().message(FIELD_CONFIGURE) {
            int(1, features)
            message(2) { // device_info
                string(1, model)
                string(2, vendor)
                int(3, 1)
                string(4, "1")
                string(5, "atvremote")
                string(6, appVersion)
            }
        }.toByteArray()

    fun setActive(features: Int): ByteArray =
        ProtoWriter().message(FIELD_SET_ACTIVE) { int(1, features) }.toByteArray()

    fun pingResponse(value: Int): ByteArray =
        ProtoWriter().message(FIELD_PING_RESPONSE) { int(1, value) }.toByteArray()

    fun keyInject(keyCode: Int, direction: KeyDirection): ByteArray =
        ProtoWriter().message(FIELD_KEY_INJECT) {
            int(1, keyCode)
            int(2, direction.wireValue)
        }.toByteArray()

    fun appLink(link: String): ByteArray =
        ProtoWriter().message(FIELD_APP_LINK_LAUNCH) { string(1, AppLinks.normalize(link)) }.toByteArray()

    /**
     * Sets the focused text field on the TV to [text] with the cursor / selection at
     * [selectionStart]..[selectionEnd] (by default after the text). The TV reports a field's full
     * content in the same shape, which is what makes live typing on the phone possible.
     */
    fun imeBatchEdit(
        imeCounter: Int,
        fieldCounter: Int,
        text: String,
        selectionStart: Int = text.length,
        selectionEnd: Int = selectionStart,
    ): ByteArray =
        ProtoWriter().message(FIELD_IME_BATCH_EDIT) {
            int(1, imeCounter)
            int(2, fieldCounter)
            message(3) { // edit_info
                int(1, 1) // insert
                message(2) { // text_field_status
                    int(1, selectionStart)
                    int(2, selectionEnd)
                    string(3, text)
                }
            }
        }.toByteArray()
}

/**
 * App links may be any URI the TV can resolve (https://…, netflix://, …). A bare application ID
 * such as `com.netflix.ninja` is turned into `market://launch?id=…`, which starts the installed app,
 * exactly like the reference implementation does. A bare ID sent as is makes some TVs drop the connection.
 */
object AppLinks {
    private const val LAUNCH_BY_ID = "market://launch?id="
    private val SCHEME = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")

    fun normalize(input: String): String {
        val trimmed = input.trim()
        return if (SCHEME.containsMatchIn(trimmed)) trimmed else LAUNCH_BY_ID + trimmed
    }

    fun forPackage(packageName: String): String = LAUNCH_BY_ID + packageName.trim()

    private val PACKAGE = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")
    private val PACKAGE_PARAM = Regex("(?:[?&;]id=|package=)([A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)+)")

    /** The app a link starts, if it starts an app by its ID (bare ID, market:// or intent: link). */
    fun packageOf(link: String): String? {
        val trimmed = link.trim()
        if (PACKAGE.matches(trimmed)) return trimmed
        if (!trimmed.startsWith("market:") && !trimmed.startsWith("intent:")) return null
        return PACKAGE_PARAM.find(trimmed)?.groupValues?.get(1)
    }

    /**
     * Ways to start an installed app by its ID, most common first. TVs differ in which ones they
     * honour (and Play Store updates broke market://launch for many apps), so callers try them in turn.
     */
    fun launchCandidates(packageName: String): List<String> = listOf(
        LAUNCH_BY_ID + packageName,
        "intent:#Intent;action=android.intent.action.MAIN;category=android.intent.category.LEANBACK_LAUNCHER;" +
            "package=$packageName;launchFlags=0x10000000;end",
        "intent:#Intent;action=android.intent.action.MAIN;category=android.intent.category.LAUNCHER;" +
            "package=$packageName;launchFlags=0x10000000;end",
    )
}

/**
 * What to send so a TV text field that shows [old] ends up showing [new]. The TV inserts every
 * text edit at its cursor (which stays at the end), so live typing sends only the difference:
 * backspaces down to the first changed character, then the rest of the new text.
 */
data class TextDelta(val deletions: Int, val insertion: String) {
    companion object {
        fun between(old: String, new: String): TextDelta {
            var prefix = old.commonPrefixWith(new).length
            // Never split a surrogate pair (emoji): the TV deletes whole characters.
            if (prefix > 0 && prefix < old.length && Character.isHighSurrogate(old[prefix - 1])) prefix--
            return TextDelta(old.codePointCount(prefix, old.length), new.substring(prefix))
        }
    }
}

enum class KeyDirection(val wireValue: Int) {
    START_LONG(1),
    END_LONG(2),
    SHORT(3),
}

/** Key codes of the protocol; they are identical to Android's `KeyEvent.KEYCODE_*` values. */
object TvKey {
    const val HOME = 3
    const val BACK = 4
    const val NUM_0 = 7
    const val NUM_1 = 8
    const val NUM_2 = 9
    const val NUM_3 = 10
    const val NUM_4 = 11
    const val NUM_5 = 12
    const val NUM_6 = 13
    const val NUM_7 = 14
    const val NUM_8 = 15
    const val NUM_9 = 16
    const val STAR = 17
    const val POUND = 18
    const val DPAD_UP = 19
    const val DPAD_DOWN = 20
    const val DPAD_LEFT = 21
    const val DPAD_RIGHT = 22
    const val DPAD_CENTER = 23
    const val VOLUME_UP = 24
    const val VOLUME_DOWN = 25
    const val POWER = 26
    const val ENTER = 66
    const val DEL = 67
    const val MENU = 82
    const val SEARCH = 84
    const val MEDIA_PLAY_PAUSE = 85
    const val MEDIA_STOP = 86
    const val MEDIA_NEXT = 87
    const val MEDIA_PREVIOUS = 88
    const val MEDIA_REWIND = 89
    const val MEDIA_FAST_FORWARD = 90
    const val VOLUME_MUTE = 164
    const val INFO = 165
    const val CHANNEL_UP = 166
    const val CHANNEL_DOWN = 167
    const val GUIDE = 172
    const val CAPTIONS = 175
    const val SETTINGS = 176
    const val TV_INPUT = 178
    const val PROG_RED = 183
    const val PROG_GREEN = 184
    const val PROG_YELLOW = 185
    const val PROG_BLUE = 186
    const val ASSIST = 219

    fun digit(n: Int): Int {
        require(n in 0..9)
        return NUM_0 + n
    }
}
