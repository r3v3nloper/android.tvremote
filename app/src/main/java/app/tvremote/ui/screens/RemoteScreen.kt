package app.tvremote.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Input
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.tvremote.MainViewModel
import app.tvremote.R
import app.tvremote.data.AppNames
import app.tvremote.data.AppShortcut
import app.tvremote.protocol.ConnectionState
import app.tvremote.protocol.ImeField
import app.tvremote.protocol.LaunchStep
import app.tvremote.protocol.TvEvent
import app.tvremote.protocol.AppLinks
import app.tvremote.InstalledApps
import app.tvremote.protocol.KeyDirection
import app.tvremote.protocol.TvKey
import app.tvremote.protocol.TvState
import app.tvremote.ui.components.DirectionLabels
import app.tvremote.ui.components.DirectionPad
import app.tvremote.ui.components.IconKey
import app.tvremote.ui.components.PressBehavior
import app.tvremote.ui.components.RemoteKey
import app.tvremote.ui.components.Rocker
import app.tvremote.ui.components.Touchpad

/** Everything the remote screen can ask for; implemented by [MainViewModel], or by fakes in previews. */
interface RemoteActions {
    fun sendKey(keyCode: Int, direction: KeyDirection)
    fun launchShortcut(shortcut: AppShortcut)
    fun sendText(text: String)
    fun typeLive(old: String, new: String)
    fun setAutoKeyboard(enabled: Boolean)
    fun setLiveTyping(enabled: Boolean)
    fun addShortcut(label: String, link: String)
    fun removeShortcut(shortcut: AppShortcut)
    fun moveShortcut(from: Int, to: Int)
    fun restoreBuiltInShortcuts()
    fun setHardwareVolumeKeys(enabled: Boolean)
    fun pairAgain()
    fun close()
    fun describe(error: Throwable): String
    fun consumeNotice()
    fun setAdbEnabled(enabled: Boolean)
    fun loadInstalledApps()
    fun pressInput()
    fun learnInputScreen()
    fun resetInputScreen()
}

@Composable
fun RemoteScreen(viewModel: MainViewModel) {
    val device by viewModel.currentDevice.collectAsStateWithLifecycle()
    val connection by viewModel.connectionState.collectAsStateWithLifecycle()
    val tv by viewModel.tvState.collectAsStateWithLifecycle()
    val shortcuts by viewModel.shortcuts.collectAsStateWithLifecycle()
    val hardwareVolumeKeys by viewModel.hardwareVolumeKeys.collectAsStateWithLifecycle()
    val imeField by viewModel.imeField.collectAsStateWithLifecycle()
    val keyboardRequest by viewModel.keyboardRequest.collectAsStateWithLifecycle()
    val keyboardDismissal by viewModel.keyboardDismissal.collectAsStateWithLifecycle()
    val autoKeyboard by viewModel.autoKeyboard.collectAsStateWithLifecycle()
    val liveTyping by viewModel.liveTyping.collectAsStateWithLifecycle()
    val notice by viewModel.notice.collectAsStateWithLifecycle()
    val lastLaunch by viewModel.lastLaunch.collectAsStateWithLifecycle()
    val tvEvents by viewModel.tvEvents.collectAsStateWithLifecycle()
    val installedApps by viewModel.installedApps.collectAsStateWithLifecycle()

    LifecycleStartEffect(device?.id) {
        viewModel.connect()
        onStopOrDispose { viewModel.disconnect() }
    }
    BackHandler { viewModel.closeRemote() }

    val actions = remember(viewModel) {
        object : RemoteActions {
            override fun sendKey(keyCode: Int, direction: KeyDirection) = viewModel.sendKey(keyCode, direction)
            override fun launchShortcut(shortcut: AppShortcut) = viewModel.launchShortcut(shortcut)
            override fun sendText(text: String) = viewModel.sendText(text)
            override fun typeLive(old: String, new: String) = viewModel.typeLive(old, new)
            override fun setAutoKeyboard(enabled: Boolean) = viewModel.setAutoKeyboard(enabled)
            override fun setLiveTyping(enabled: Boolean) = viewModel.setLiveTyping(enabled)
            override fun addShortcut(label: String, link: String) = viewModel.addShortcut(label, link)
            override fun removeShortcut(shortcut: AppShortcut) = viewModel.removeShortcut(shortcut)
            override fun moveShortcut(from: Int, to: Int) = viewModel.moveShortcut(from, to)
            override fun restoreBuiltInShortcuts() = viewModel.restoreBuiltInShortcuts()
            override fun setHardwareVolumeKeys(enabled: Boolean) = viewModel.setHardwareVolumeKeys(enabled)
            override fun pairAgain() {
                viewModel.currentDevice.value?.let(viewModel::startPairing)
            }
            override fun close() = viewModel.closeRemote()
            override fun describe(error: Throwable) = viewModel.describe(error)
            override fun consumeNotice() = viewModel.consumeNotice()
            override fun setAdbEnabled(enabled: Boolean) = viewModel.setAdbEnabled(enabled)
            override fun loadInstalledApps() = viewModel.loadInstalledApps()
            override fun pressInput() = viewModel.pressInput()
            override fun learnInputScreen() = viewModel.learnInputScreen()
            override fun resetInputScreen() = viewModel.resetInputScreen()
        }
    }

    RemoteScreenContent(
        deviceName = device?.name.orEmpty(),
        connection = connection,
        tv = tv,
        shortcuts = shortcuts,
        hardwareVolumeKeys = hardwareVolumeKeys,
        keyboard = KeyboardUi(imeField, keyboardRequest, autoKeyboard, liveTyping, keyboardDismissal),
        notice = notice,
        lastLaunch = lastLaunch,
        adbEnabled = device?.adbEnabled == true,
        tvEvents = tvEvents,
        installedApps = installedApps,
        inputComponent = device?.inputComponent,
        actions = actions,
    )
}

/** What the TV reports about its focused text field, plus the user's keyboard settings. */
data class KeyboardUi(
    val field: ImeField? = null,
    /** Increases every time the TV asks for a keyboard. */
    val request: Long = 0,
    val autoOpen: Boolean = true,
    val live: Boolean = true,
    /** Increases every time the TV reports that no text field has focus any more. */
    val dismissal: Long = 0,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteScreenContent(
    deviceName: String,
    connection: ConnectionState,
    tv: TvState,
    shortcuts: List<AppShortcut>,
    hardwareVolumeKeys: Boolean,
    actions: RemoteActions,
    keyboard: KeyboardUi = KeyboardUi(),
    notice: String? = null,
    lastLaunch: List<LaunchStep> = emptyList(),
    adbEnabled: Boolean = false,
    tvEvents: List<TvEvent> = emptyList(),
    installedApps: InstalledApps = InstalledApps.Idle,
    inputComponent: String? = null,
    initialTouchpadMode: Boolean = false,
) {
    var showInputSetup by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(notice) {
        if (notice != null) {
            actions.consumeNotice()
            snackbar.showSnackbar(notice, withDismissAction = true, duration = SnackbarDuration.Long)
        }
    }
    var showDeviceInfo by rememberSaveable { mutableStateOf(false) }
    var touchpadMode by rememberSaveable { mutableStateOf(initialTouchpadMode) }
    var showNumpad by rememberSaveable { mutableStateOf(false) }
    var showKeyboard by rememberSaveable { mutableStateOf(false) }
    // Which keyboard request the open dialog belongs to; a new one (another field) resets its text.
    var keyboardSession by rememberSaveable { mutableStateOf(0L) }
    var openedAutomatically by rememberSaveable { mutableStateOf(false) }

    // Open the phone keyboard as soon as the TV focuses a text field. Only requests that arrive while
    // this screen is shown count, so coming back to the remote does not reopen an old one.
    var handledRequest by rememberSaveable { mutableStateOf(keyboard.request) }
    LaunchedEffect(keyboard.request) {
        if (keyboard.request > handledRequest) {
            handledRequest = keyboard.request
            if (keyboard.autoOpen && connection is ConnectionState.Connected && !showKeyboard) {
                keyboardSession = keyboard.request
                openedAutomatically = true
                showKeyboard = true
            }
        }
    }
    // Close the keyboard when the TV says the text field lost focus (only if it opened by itself).
    var handledDismissal by rememberSaveable { mutableStateOf(keyboard.dismissal) }
    LaunchedEffect(keyboard.dismissal) {
        if (keyboard.dismissal > handledDismissal) {
            handledDismissal = keyboard.dismissal
            if (showKeyboard && openedAutomatically) showKeyboard = false
        }
    }
    var showAddShortcut by rememberSaveable { mutableStateOf(false) }
    var showAppPicker by rememberSaveable { mutableStateOf(false) }
    var pickedApp by remember { mutableStateOf<AppShortcut?>(null) }
    var editingShortcuts by rememberSaveable { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }

    val connected = connection is ConnectionState.Connected
    val onKey: (Int, KeyDirection) -> Unit = { key, direction -> actions.sendKey(key, direction) }
    fun key(code: Int): (KeyDirection) -> Unit = { direction -> actions.sendKey(code, direction) }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = actions::close) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                title = {
                    Column {
                        Text(deviceName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            statusLine(connection, tv),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                actions = {
                    IconButton(onClick = {
                        keyboardSession = keyboard.request
                        openedAutomatically = false
                        showKeyboard = true
                    }, enabled = connected) {
                        Icon(Icons.Filled.Keyboard, contentDescription = stringResource(R.string.remote_keyboard))
                    }
                    Box {
                        IconButton(onClick = { menu = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.action_more))
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.remote_hardware_volume)) },
                                trailingIcon = { Checkbox(checked = hardwareVolumeKeys, onCheckedChange = null) },
                                onClick = { actions.setHardwareVolumeKeys(!hardwareVolumeKeys) },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.remote_auto_keyboard)) },
                                trailingIcon = { Checkbox(checked = keyboard.autoOpen, onCheckedChange = null) },
                                onClick = { actions.setAutoKeyboard(!keyboard.autoOpen) },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.adb_menu)) },
                                trailingIcon = { Checkbox(checked = adbEnabled, onCheckedChange = null) },
                                onClick = {
                                    menu = false
                                    actions.setAdbEnabled(!adbEnabled)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.device_info)) },
                                onClick = {
                                    menu = false
                                    showDeviceInfo = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.devices_pair_again)) },
                                onClick = {
                                    menu = false
                                    actions.pairAgain()
                                },
                            )
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ConnectionBanner(
                state = connection,
                describe = actions::describe,
                onPair = actions::pairAgain,
            )

            // Power and system keys
            Row(
                modifier = Modifier.fillMaxWidth().widthIn(max = 420.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconKey(
                    icon = Icons.Filled.PowerSettingsNew,
                    contentDescription = stringResource(R.string.key_power),
                    onKey = key(TvKey.POWER),
                    behavior = PressBehavior.LongPress,
                    containerColor = if (tv.powerOn == false) {
                        MaterialTheme.colorScheme.surfaceContainerHighest
                    } else {
                        MaterialTheme.colorScheme.errorContainer
                    },
                    contentColor = if (tv.powerOn == false) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onErrorContainer
                    },
                    enabled = connected,
                    size = 52,
                )
                Spacer(Modifier.weight(1f))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Switches between direction pad and touchpad (shows the mode it switches to).
                    RemoteKey(
                        onKey = { if (it == KeyDirection.SHORT) touchpadMode = !touchpadMode },
                        contentDescription = stringResource(
                            if (touchpadMode) R.string.remote_mode_dpad else R.string.remote_mode_touchpad,
                        ),
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            if (touchpadMode) Icons.Filled.Gamepad else Icons.Filled.TouchApp,
                            contentDescription = null,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    // Tap: input key, or the learned input screen over ADB. Hold: set up what it opens.
                    IconKey(
                        Icons.Filled.Input,
                        stringResource(R.string.key_input),
                        onKey = { direction ->
                            when (direction) {
                                KeyDirection.SHORT -> actions.pressInput()
                                KeyDirection.START_LONG -> showInputSetup = true
                                KeyDirection.END_LONG -> Unit
                            }
                        },
                        behavior = PressBehavior.LongPress,
                        enabled = connected,
                        size = 48,
                    )
                    IconKey(Icons.Filled.Settings, stringResource(R.string.key_settings), key(TvKey.SETTINGS), enabled = connected, size = 48)
                    RemoteKey(
                        onKey = { if (it == KeyDirection.SHORT) showNumpad = true },
                        contentDescription = stringResource(R.string.remote_numpad),
                        enabled = connected,
                        modifier = Modifier.size(48.dp),
                    ) { Icon(Icons.Filled.Dialpad, contentDescription = null, modifier = Modifier.size(22.dp)) }
                }
            }

            // Navigation: direction pad or touchpad
            Crossfade(targetState = touchpadMode, label = "navMode") { touchpad ->
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    val navModifier = Modifier.fillMaxWidth(0.74f).widthIn(max = 290.dp)
                    if (touchpad) {
                        Touchpad(
                            onKey = onKey,
                            hint = stringResource(R.string.remote_touchpad_hint),
                            enabled = connected,
                            modifier = navModifier,
                        )
                    } else {
                        DirectionPad(
                            onKey = onKey,
                            labels = DirectionLabels(
                                up = stringResource(R.string.key_up),
                                down = stringResource(R.string.key_down),
                                left = stringResource(R.string.key_left),
                                right = stringResource(R.string.key_right),
                                ok = stringResource(R.string.key_ok),
                            ),
                            enabled = connected,
                            modifier = navModifier,
                        )
                    }
                }
            }

            // Back / Home / Menu
            Row(
                horizontalArrangement = Arrangement.spacedBy(24.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconKey(Icons.AutoMirrored.Filled.Undo, stringResource(R.string.key_back), key(TvKey.BACK), behavior = PressBehavior.LongPress, size = 56, enabled = connected)
                IconKey(Icons.Filled.Home, stringResource(R.string.key_home), key(TvKey.HOME), behavior = PressBehavior.LongPress, size = 56, enabled = connected)
                IconKey(Icons.Filled.Menu, stringResource(R.string.key_menu), key(TvKey.MENU), size = 56, enabled = connected)
            }

            // Volume, media, channel: one compact block in the middle
            Row(
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Rocker(
                    label = stringResource(R.string.remote_volume_short),
                    upKey = TvKey.VOLUME_UP,
                    downKey = TvKey.VOLUME_DOWN,
                    upDescription = stringResource(R.string.key_volume_up),
                    downDescription = stringResource(R.string.key_volume_down),
                    onKey = onKey,
                    enabled = connected,
                )
                MediaCluster(onKey = ::key, muted = tv.volume?.muted == true, enabled = connected)
                Rocker(
                    label = stringResource(R.string.remote_channel_short),
                    upKey = TvKey.CHANNEL_UP,
                    downKey = TvKey.CHANNEL_DOWN,
                    upDescription = stringResource(R.string.key_channel_up),
                    downDescription = stringResource(R.string.key_channel_down),
                    onKey = onKey,
                    enabled = connected,
                )
            }

            AnimatedVisibility(visible = tv.volume != null && connected) {
                tv.volume?.let { volume -> VolumeIndicator(volume.level, volume.max, volume.muted) }
            }

            AppShortcuts(
                shortcuts = shortcuts,
                enabled = connected,
                onLaunch = actions::launchShortcut,
                onEdit = { editingShortcuts = true },
                onAdd = { showAddShortcut = true },
            )

            Spacer(Modifier.height(8.dp))
        }
    }

    if (showInputSetup) {
        InputSetupDialog(
            adbEnabled = adbEnabled,
            current = inputComponent,
            onLearn = {
                actions.learnInputScreen()
                showInputSetup = false
            },
            onReset = {
                actions.resetInputScreen()
                showInputSetup = false
            },
            onDismiss = { showInputSetup = false },
        )
    }
    if (showDeviceInfo) {
        DeviceInfoDialog(
            deviceName = deviceName,
            tv = tv,
            lastLaunch = lastLaunch,
            events = tvEvents,
            onDismiss = { showDeviceInfo = false },
        )
    }
    if (showNumpad) {
        NumpadSheet(onKey = onKey, onDismiss = { showNumpad = false })
    }
    if (showKeyboard) {
        KeyboardDialog(
            session = keyboardSession,
            field = keyboard.field,
            live = keyboard.live,
            onLiveChange = actions::setLiveTyping,
            onTextChange = actions::typeLive,
            onSend = actions::sendText,
            onKey = { actions.sendKey(it, KeyDirection.SHORT) },
            onDismiss = { showKeyboard = false },
        )
    }
    if (showAddShortcut) {
        AddShortcutDialog(
            currentApp = tv.currentApp,
            prefill = pickedApp,
            onPickInstalled = if (adbEnabled) {
                {
                    showAddShortcut = false
                    showAppPicker = true
                    actions.loadInstalledApps()
                }
            } else {
                null
            },
            onAdd = { label, link ->
                actions.addShortcut(label, link)
                showAddShortcut = false
                pickedApp = null
            },
            onDismiss = {
                showAddShortcut = false
                pickedApp = null
            },
        )
    }
    if (showAppPicker) {
        AppPickerSheet(
            state = installedApps,
            existingPackages = shortcuts.mapNotNull { AppLinks.packageOf(it.link) }.toSet(),
            onRetry = actions::loadInstalledApps,
            onSelect = { app ->
                pickedApp = AppShortcut(app.name, app.packageName)
                showAppPicker = false
                showAddShortcut = true
            },
            onDismiss = { showAppPicker = false },
        )
    }
    if (editingShortcuts) {
        ShortcutEditorSheet(
            shortcuts = shortcuts,
            onMove = actions::moveShortcut,
            onRemove = actions::removeShortcut,
            onRestore = actions::restoreBuiltInShortcuts,
            onDismiss = { editingShortcuts = false },
        )
    }
}

@Composable
private fun statusLine(state: ConnectionState, tv: TvState): String = when (state) {
    ConnectionState.Connected -> {
        val app = tv.currentApp?.let(::friendlyAppName)
        when {
            tv.powerOn == false -> stringResource(R.string.status_standby)
            app != null -> stringResource(R.string.status_connected_app, app)
            else -> stringResource(R.string.status_connected)
        }
    }
    is ConnectionState.Connecting -> stringResource(R.string.status_connecting)
    ConnectionState.Disconnected -> stringResource(R.string.status_disconnected)
    ConnectionState.NeedsPairing -> stringResource(R.string.status_needs_pairing)
    ConnectionState.CertificateChanged -> stringResource(R.string.status_certificate_changed)
}

/** Known apps by name, others by package name (the status line has room for the exact ID). */
private fun friendlyAppName(packageName: String): String =
    AppNames.forPackage(packageName).takeIf { it != packageName.substringAfterLast('.').replaceFirstChar { c -> c.uppercase() } }
        ?: packageName

@Composable
private fun ConnectionBanner(state: ConnectionState, describe: (Throwable) -> String, onPair: () -> Unit) {
    val content: (@Composable () -> Unit)? = when (state) {
        is ConnectionState.Connecting -> {
            {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Column {
                        Text(stringResource(R.string.status_connecting), style = MaterialTheme.typography.titleSmall)
                        state.lastError?.let {
                            Text(describe(it), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
        ConnectionState.NeedsPairing -> {
            {
                BannerWithAction(
                    title = stringResource(R.string.status_needs_pairing),
                    text = stringResource(R.string.banner_needs_pairing),
                    action = stringResource(R.string.banner_pair_now),
                    onAction = onPair,
                )
            }
        }
        ConnectionState.CertificateChanged -> {
            {
                BannerWithAction(
                    title = stringResource(R.string.status_certificate_changed),
                    text = stringResource(R.string.banner_certificate_changed),
                    action = stringResource(R.string.banner_pair_now),
                    onAction = onPair,
                )
            }
        }
        else -> null
    }
    AnimatedVisibility(visible = content != null) {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = if (state is ConnectionState.Connecting) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    MaterialTheme.colorScheme.errorContainer
                },
            ),
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Box(Modifier.padding(16.dp)) { content?.invoke() }
        }
    }
}

@Composable
private fun BannerWithAction(title: String, text: String, action: String, onAction: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Text(text, style = MaterialTheme.typography.bodyMedium)
        Button(onClick = onAction) { Text(action) }
    }
}

@Composable
private fun MediaCluster(onKey: (Int) -> (KeyDirection) -> Unit, muted: Boolean, enabled: Boolean) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconKey(Icons.Filled.FastRewind, stringResource(R.string.key_rewind), onKey(TvKey.MEDIA_REWIND), size = 44, enabled = enabled)
            RemoteKey(
                onKey = onKey(TvKey.MEDIA_PLAY_PAUSE),
                contentDescription = stringResource(R.string.key_play_pause),
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                enabled = enabled,
                modifier = Modifier.size(60.dp),
            ) {
                Row {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(22.dp))
                    Icon(Icons.Filled.Pause, contentDescription = null, modifier = Modifier.size(22.dp))
                }
            }
            IconKey(Icons.Filled.FastForward, stringResource(R.string.key_fast_forward), onKey(TvKey.MEDIA_FAST_FORWARD), size = 44, enabled = enabled)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconKey(Icons.Filled.SkipPrevious, stringResource(R.string.key_previous), onKey(TvKey.MEDIA_PREVIOUS), size = 44, enabled = enabled)
            IconKey(
                icon = if (muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                contentDescription = stringResource(R.string.key_mute),
                onKey = onKey(TvKey.VOLUME_MUTE),
                size = 52,
                enabled = enabled,
                containerColor = if (muted) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
            )
            IconKey(Icons.Filled.SkipNext, stringResource(R.string.key_next), onKey(TvKey.MEDIA_NEXT), size = 44, enabled = enabled)
        }
    }
}

@Composable
private fun VolumeIndicator(level: Int, max: Int, muted: Boolean) {
    Column(
        modifier = Modifier.fillMaxWidth().widthIn(max = 420.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row {
            Text(
                stringResource(R.string.remote_volume),
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f),
            )
            Text(
                if (muted) stringResource(R.string.remote_muted) else "$level / $max",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        LinearProgressIndicator(
            progress = { if (max > 0 && !muted) level.toFloat() / max else 0f },
            modifier = Modifier.fillMaxWidth().height(6.dp),
            drawStopIndicator = {},
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppShortcuts(
    shortcuts: List<AppShortcut>,
    enabled: Boolean,
    onLaunch: (AppShortcut) -> Unit,
    onEdit: () -> Unit,
    onAdd: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Apps, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(
                stringResource(R.string.remote_apps),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(start = 8.dp).weight(1f),
            )
            TextButton(onClick = onEdit) {
                Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(stringResource(R.string.shortcuts_edit), modifier = Modifier.padding(start = 6.dp))
            }
        }
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 4.dp),
        ) {
            items(shortcuts, key = { it.builtIn.toString() + it.label + it.link }) { shortcut ->
                ShortcutChip(
                    label = shortcut.label,
                    enabled = enabled,
                    onClick = { onLaunch(shortcut) },
                    onLongClick = onEdit,
                )
            }
            item {
                AssistChip(
                    onClick = onAdd,
                    label = { Text(stringResource(R.string.remote_add_app)) },
                    leadingIcon = { Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    colors = AssistChipDefaults.assistChipColors(containerColor = Color.Transparent),
                )
            }
        }
        Text(
            stringResource(R.string.remote_apps_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ShortcutChip(label: String, enabled: Boolean, onClick: () -> Unit, onLongClick: (() -> Unit)?) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(enabled = enabled, onClick = onClick, onLongClick = onLongClick)
            .alpha(if (enabled) 1f else 0.38f),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
        )
    }
}
