package app.tvremote.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Saved TVs, the user's ordered app shortcuts and settings, persisted in SharedPreferences. */
class DeviceRepository(context: Context) {
    private val prefs = context.getSharedPreferences("devices", Context.MODE_PRIVATE)

    private val _devices = MutableStateFlow(loadDevices())
    val devices: StateFlow<List<TvDevice>> = _devices.asStateFlow()

    private val _shortcuts = MutableStateFlow(loadShortcuts())
    /** All app shortcuts in the order the user chose, built-in ones included. */
    val shortcuts: StateFlow<List<AppShortcut>> = _shortcuts.asStateFlow()

    private val _hardwareVolumeKeys = MutableStateFlow(prefs.getBoolean(KEY_HW_VOLUME, true))
    val hardwareVolumeKeys: StateFlow<Boolean> = _hardwareVolumeKeys.asStateFlow()

    fun device(id: String): TvDevice? = _devices.value.firstOrNull { it.id == id }

    fun add(name: String, host: String, port: Int = TvDevice.DEFAULT_REMOTE_PORT): TvDevice {
        val device = TvDevice(id = UUID.randomUUID().toString(), name = name, host = host, port = port)
        mutateDevices { it + device }
        return device
    }

    fun update(id: String, transform: (TvDevice) -> TvDevice) =
        mutateDevices { list -> list.map { if (it.id == id) transform(it) else it } }

    fun remove(id: String) = mutateDevices { list -> list.filterNot { it.id == id } }

    fun addShortcut(shortcut: AppShortcut) = mutateShortcuts { it + shortcut.copy(builtIn = false) }

    fun removeShortcut(shortcut: AppShortcut) = mutateShortcuts { list -> list.filterNot { it == shortcut } }

    /** Remembers the launch method that worked for [shortcut]. */
    fun updateShortcutLink(shortcut: AppShortcut, link: String) =
        mutateShortcuts { list -> list.map { if (it == shortcut) it.copy(link = link) else it } }

    fun moveShortcut(from: Int, to: Int) = mutateShortcuts { it.moved(from, to) }

    fun restoreBuiltInShortcuts() = mutateShortcuts { it + it.missingBuiltIns() }

    private val _autoKeyboard = MutableStateFlow(prefs.getBoolean(KEY_AUTO_KEYBOARD, true))
    val autoKeyboard: StateFlow<Boolean> = _autoKeyboard.asStateFlow()

    private val _liveTyping = MutableStateFlow(prefs.getBoolean(KEY_LIVE_TYPING, true))
    val liveTyping: StateFlow<Boolean> = _liveTyping.asStateFlow()

    fun setAutoKeyboard(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_AUTO_KEYBOARD, enabled) }
        _autoKeyboard.value = enabled
    }

    fun setLiveTyping(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_LIVE_TYPING, enabled) }
        _liveTyping.value = enabled
    }

    fun setHardwareVolumeKeys(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_HW_VOLUME, enabled) }
        _hardwareVolumeKeys.value = enabled
    }

    @Synchronized
    private fun mutateDevices(transform: (List<TvDevice>) -> List<TvDevice>) {
        val updated = transform(_devices.value)
        val json = JSONArray()
        updated.forEach { d ->
            json.put(
                JSONObject()
                    .put("id", d.id)
                    .put("name", d.name)
                    .put("host", d.host)
                    .put("port", d.port)
                    .put("pairingPort", d.pairingPort)
                    .put("paired", d.paired)
                    .put("fingerprint", d.certificateFingerprint ?: JSONObject.NULL)
                    .put("lastUsed", d.lastUsed)
                    .put("adbEnabled", d.adbEnabled)
                    .put("adbPort", d.adbPort)
                    .put("inputComponent", d.inputComponent ?: JSONObject.NULL),
            )
        }
        prefs.edit { putString(KEY_DEVICES, json.toString()) }
        _devices.value = updated
    }

    @Synchronized
    private fun mutateShortcuts(transform: (List<AppShortcut>) -> List<AppShortcut>) {
        val updated = transform(_shortcuts.value)
        val json = JSONArray()
        updated.forEach { json.put(JSONObject().put("label", it.label).put("link", it.link).put("builtIn", it.builtIn)) }
        prefs.edit { putString(KEY_SHORTCUT_ORDER, json.toString()) }
        _shortcuts.value = updated
    }

    private fun loadDevices(): List<TvDevice> = parseArray(prefs.getString(KEY_DEVICES, null)) { o ->
        TvDevice(
            id = o.getString("id"),
            name = o.getString("name"),
            host = o.getString("host"),
            port = o.optInt("port", TvDevice.DEFAULT_REMOTE_PORT),
            pairingPort = o.optInt("pairingPort", TvDevice.DEFAULT_PAIRING_PORT),
            paired = o.optBoolean("paired", false),
            certificateFingerprint = if (o.isNull("fingerprint")) null else o.optString("fingerprint"),
            lastUsed = o.optLong("lastUsed", 0L),
            adbEnabled = o.optBoolean("adbEnabled", false),
            adbPort = o.optInt("adbPort", TvDevice.DEFAULT_ADB_PORT),
            inputComponent = if (o.isNull("inputComponent")) null else o.optString("inputComponent"),
        )
    }

    private fun loadShortcuts(): List<AppShortcut> {
        prefs.getString(KEY_SHORTCUT_ORDER, null)?.let { raw ->
            return parseArray(raw) { o -> AppShortcut(o.getString("label"), o.getString("link"), o.optBoolean("builtIn")) }
        }
        // First start after the update: built-ins first, then the custom ones saved by older versions.
        val legacyCustom = parseArray(prefs.getString(KEY_SHORTCUTS, null)) { o ->
            AppShortcut(o.getString("label"), o.getString("link"))
        }
        return BuiltInShortcuts.all + legacyCustom
    }

    private fun <T> parseArray(raw: String?, parse: (JSONObject) -> T): List<T> {
        if (raw.isNullOrEmpty()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { i -> runCatching { parse(array.getJSONObject(i)) }.getOrNull() }
        }.getOrDefault(emptyList())
    }

    private companion object {
        const val KEY_DEVICES = "devices"
        const val KEY_SHORTCUTS = "shortcuts" // custom shortcuts only, before they could be ordered
        const val KEY_SHORTCUT_ORDER = "shortcut_order"
        const val KEY_HW_VOLUME = "hardware_volume_keys"
        const val KEY_AUTO_KEYBOARD = "auto_keyboard"
        const val KEY_LIVE_TYPING = "live_typing"
    }
}
