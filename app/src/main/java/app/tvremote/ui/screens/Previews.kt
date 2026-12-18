package app.tvremote.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import app.tvremote.data.AppShortcut
import app.tvremote.data.BuiltInShortcuts
import app.tvremote.data.TvDevice
import app.tvremote.discovery.DiscoveredTv
import app.tvremote.protocol.ConnectionState
import app.tvremote.protocol.KeyDirection
import app.tvremote.protocol.TvState
import app.tvremote.protocol.VolumeInfo
import app.tvremote.ui.theme.TvRemoteTheme

/** Sample data for Android Studio previews and screenshot checks. */
object PreviewData {
    val tvState = TvState(
        powerOn = true,
        volume = VolumeInfo(level = 18, max = 100, muted = false),
        currentApp = "com.netflix.ninja",
    )

    val devices = listOf(
        TvDevice(id = "1", name = "Wohnzimmer", host = "192.168.178.40", paired = true, lastUsed = 2),
        TvDevice(id = "2", name = "Schlafzimmer", host = "192.168.178.41", paired = false, lastUsed = 1),
    )

    val discovered = listOf(DiscoveredTv("Chromecast Küche", "192.168.178.57", 6466))

    val remoteActions = object : RemoteActions {
        override fun sendKey(keyCode: Int, direction: KeyDirection) = Unit
        override fun launchShortcut(shortcut: AppShortcut) = Unit
        override fun sendText(text: String) = Unit
        override fun typeLive(old: String, new: String) = Unit
        override fun setAutoKeyboard(enabled: Boolean) = Unit
        override fun setLiveTyping(enabled: Boolean) = Unit
        override fun addShortcut(label: String, link: String) = Unit
        override fun removeShortcut(shortcut: AppShortcut) = Unit
        override fun moveShortcut(from: Int, to: Int) = Unit
        override fun restoreBuiltInShortcuts() = Unit
        override fun setHardwareVolumeKeys(enabled: Boolean) = Unit
        override fun pairAgain() = Unit
        override fun close() = Unit
        override fun describe(error: Throwable) = error.message.orEmpty()
        override fun consumeNotice() = Unit
        override fun setAdbEnabled(enabled: Boolean) = Unit
        override fun loadInstalledApps() = Unit
        override fun pressInput() = Unit
        override fun learnInputScreen() = Unit
        override fun resetInputScreen() = Unit
    }

    val deviceListActions = object : DeviceListActions {
        override fun open(device: TvDevice) = Unit
        override fun pair(device: TvDevice) = Unit
        override fun openDiscovered(tv: DiscoveredTv) = Unit
        override fun addManually(name: String, host: String) = Unit
        override fun rename(device: TvDevice, name: String) = Unit
        override fun forget(device: TvDevice) = Unit
    }
}

@Preview(showSystemUi = true)
@Composable
private fun RemotePreview() = TvRemoteTheme(dynamicColor = false) {
    RemoteScreenContent(
        deviceName = "Wohnzimmer",
        connection = ConnectionState.Connected,
        tv = PreviewData.tvState,
        shortcuts = BuiltInShortcuts.all,
        hardwareVolumeKeys = true,
        actions = PreviewData.remoteActions,
    )
}

@Preview(showSystemUi = true)
@Composable
private fun DeviceListPreview() = TvRemoteTheme(dynamicColor = false) {
    DeviceListContent(
        devices = PreviewData.devices,
        discovered = PreviewData.discovered,
        online = setOf("1"),
        searching = true,
        actions = PreviewData.deviceListActions,
    )
}
