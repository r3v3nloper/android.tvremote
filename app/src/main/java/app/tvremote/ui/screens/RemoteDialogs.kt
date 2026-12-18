package app.tvremote.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.VerticalAlignTop
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.tvremote.R
import app.tvremote.data.AppShortcut
import app.tvremote.data.missingBuiltIns
import app.tvremote.protocol.AppLinks
import app.tvremote.protocol.ImeField
import app.tvremote.protocol.TvEvent
import app.tvremote.data.AppNames
import app.tvremote.InstalledApp
import app.tvremote.InstalledApps
import app.tvremote.protocol.LaunchResult
import app.tvremote.protocol.LaunchStep
import app.tvremote.protocol.RemoteProtocol
import app.tvremote.protocol.TvState
import app.tvremote.protocol.KeyDirection
import app.tvremote.protocol.TvKey
import app.tvremote.ui.components.IconKey
import app.tvremote.ui.components.PressBehavior
import app.tvremote.ui.components.RemoteKey

/** Number keys, color keys and TV-guide keys, which are rarely needed and would crowd the main screen. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NumpadSheet(onKey: (Int, KeyDirection) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp)
                .navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val rows = listOf(listOf(1, 2, 3), listOf(4, 5, 6), listOf(7, 8, 9))
            for (row in rows) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    row.forEach { digit -> DigitKey(digit, onKey) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                IconKey(Icons.Filled.Info, stringResource(R.string.key_info), { onKey(TvKey.INFO, it) }, size = 64)
                DigitKey(0, onKey)
                IconKey(Icons.AutoMirrored.Filled.Backspace, stringResource(R.string.key_delete), { onKey(TvKey.DEL, it) }, size = 64, behavior = PressBehavior.Repeat)
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(top = 8.dp),
            ) {
                ColorKey(Color(0xFFE53935), stringResource(R.string.key_red)) { onKey(TvKey.PROG_RED, it) }
                ColorKey(Color(0xFF43A047), stringResource(R.string.key_green)) { onKey(TvKey.PROG_GREEN, it) }
                ColorKey(Color(0xFFFDD835), stringResource(R.string.key_yellow)) { onKey(TvKey.PROG_YELLOW, it) }
                ColorKey(Color(0xFF1E88E5), stringResource(R.string.key_blue)) { onKey(TvKey.PROG_BLUE, it) }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                @Suppress("DEPRECATION")
                IconKey(Icons.Filled.List, stringResource(R.string.key_guide), { onKey(TvKey.GUIDE, it) }, size = 52)
                IconKey(Icons.Filled.Subtitles, stringResource(R.string.key_captions), { onKey(TvKey.CAPTIONS, it) }, size = 52)
            }
        }
    }
}

@Composable
private fun DigitKey(digit: Int, onKey: (Int, KeyDirection) -> Unit) {
    RemoteKey(
        onKey = { onKey(TvKey.digit(digit), it) },
        contentDescription = digit.toString(),
        modifier = Modifier.size(64.dp),
    ) {
        Text(digit.toString(), style = MaterialTheme.typography.headlineSmall)
    }
}

@Composable
private fun ColorKey(color: Color, description: String, onKey: (KeyDirection) -> Unit) {
    RemoteKey(
        onKey = onKey,
        contentDescription = description,
        shape = RoundedCornerShape(12.dp),
        containerColor = color,
        contentColor = Color.White,
        modifier = Modifier.size(width = 56.dp, height = 28.dp),
    ) {}
}

/**
 * Text input for the focused field on the TV.
 *
 * Live mode mirrors the field: it starts with what the TV field contains and sends the whole
 * content after every change, so typing, deleting and correcting show up on the TV at once.
 * Send mode sends one piece of text at a time.
 */
@Composable
fun KeyboardDialog(
    session: Long,
    field: ImeField?,
    live: Boolean,
    onLiveChange: (Boolean) -> Unit,
    onTextChange: (old: String, new: String) -> Unit,
    onSend: (String) -> Unit,
    onKey: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val initial = if (live) field?.value.orEmpty() else ""
    var value by remember(session, live) { mutableStateOf(TextFieldValue(initial, TextRange(initial.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(session) { focus.requestFocus() }

    // Send mode: every way of confirming (arrow, button, the phone keyboard's enter key) sends the text.
    // A TV-side ENTER key is deliberately not offered: with the TV's on-screen keyboard focused it
    // just clicks the focused key, like OK.
    val send = {
        if (value.text.isNotEmpty()) {
            onSend(value.text)
            value = TextFieldValue("")
        }
    }
    val actions = if (live) {
        KeyboardActions(onDone = { onDismiss() }, onGo = { onDismiss() }, onSearch = { onDismiss() }, onSend = { onDismiss() })
    } else {
        KeyboardActions(onSend = { send() }, onDone = { send() }, onGo = { send() }, onSearch = { send() })
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(field?.label?.ifBlank { null } ?: stringResource(R.string.remote_keyboard)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.keyboard_live),
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(checked = live, onCheckedChange = onLiveChange)
                }
                Text(
                    stringResource(if (live) R.string.keyboard_live_hint else R.string.keyboard_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = value,
                    onValueChange = { new ->
                        val old = value.text
                        value = new
                        if (live && new.text != old) onTextChange(old, new.text)
                    },
                    singleLine = true,
                    // Autocorrect rewrites words after the fact; live, every rewrite means retyping on the TV.
                    keyboardOptions = KeyboardOptions(
                        autoCorrectEnabled = !live,
                        imeAction = if (live) ImeAction.Done else ImeAction.Send,
                    ),
                    keyboardActions = actions,
                    trailingIcon = if (live) {
                        null
                    } else {
                        {
                            IconButton(onClick = send, enabled = value.text.isNotEmpty()) {
                                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = stringResource(R.string.keyboard_send))
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                if (!live) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        FilledTonalIconButton(onClick = { onKey(TvKey.DEL) }) {
                            Icon(
                                Icons.AutoMirrored.Filled.Backspace,
                                contentDescription = stringResource(R.string.keyboard_delete_on_tv),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Button(onClick = send, enabled = value.text.isNotEmpty(), modifier = Modifier.weight(1f)) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text(stringResource(R.string.keyboard_send), modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_done)) }
        },
    )
}

@Composable
fun AddShortcutDialog(
    currentApp: String?,
    onAdd: (label: String, link: String) -> Unit,
    onDismiss: () -> Unit,
    prefill: AppShortcut? = null,
    /** Opens the list of apps installed on the TV; null when that needs ADB, which is off. */
    onPickInstalled: (() -> Unit)? = null,
) {
    var label by rememberSaveable(prefill) { mutableStateOf(prefill?.label.orEmpty()) }
    var link by rememberSaveable(prefill) { mutableStateOf(prefill?.link.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.shortcut_add_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.shortcut_add_text), style = MaterialTheme.typography.bodyMedium)
                if (onPickInstalled != null) {
                    Button(onClick = onPickInstalled, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Filled.Apps, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(stringResource(R.string.apps_pick_installed), modifier = Modifier.padding(start = 8.dp))
                    }
                }
                if (currentApp != null) {
                    FilledTonalButton(
                        onClick = {
                            link = AppLinks.forPackage(currentApp)
                            if (label.isBlank()) label = AppNames.forPackage(currentApp)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            stringResource(R.string.shortcut_use_current_app, currentApp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text(stringResource(R.string.shortcut_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = link,
                    onValueChange = { link = it.trim() },
                    label = { Text(stringResource(R.string.shortcut_link)) },
                    placeholder = { Text("com.beispiel.app / https://…") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onAdd(label, link) }, enabled = label.isNotBlank() && link.isNotBlank()) {
                Text(stringResource(R.string.devices_add_confirm))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** Reorder, remove and restore app shortcuts. The first entries appear first on the remote. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShortcutEditorSheet(
    shortcuts: List<AppShortcut>,
    onMove: (from: Int, to: Int) -> Unit,
    onRemove: (AppShortcut) -> Unit,
    onRestore: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
        ) {
            Text(
                stringResource(R.string.shortcuts_edit_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
            Text(
                stringResource(R.string.shortcuts_edit_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
            LazyColumn(modifier = Modifier.weight(1f, fill = false)) {
                itemsIndexed(shortcuts, key = { _, s -> s.builtIn.toString() + s.label + s.link }) { index, shortcut ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .animateItem()
                            .padding(start = 24.dp, end = 8.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(shortcut.label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                shortcut.link,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(onClick = { onMove(index, 0) }, enabled = index > 0) {
                            Icon(Icons.Filled.VerticalAlignTop, contentDescription = stringResource(R.string.shortcuts_move_first))
                        }
                        IconButton(onClick = { onMove(index, index - 1) }, enabled = index > 0) {
                            Icon(Icons.Filled.KeyboardArrowUp, contentDescription = stringResource(R.string.shortcuts_move_up))
                        }
                        IconButton(onClick = { onMove(index, index + 1) }, enabled = index < shortcuts.lastIndex) {
                            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = stringResource(R.string.shortcuts_move_down))
                        }
                        IconButton(onClick = { onRemove(shortcut) }) {
                            Icon(Icons.Filled.DeleteOutline, contentDescription = stringResource(R.string.shortcut_remove))
                        }
                    }
                }
            }
            if (shortcuts.missingBuiltIns().isNotEmpty()) {
                TextButton(onClick = onRestore, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(stringResource(R.string.shortcuts_restore))
                }
            }
        }
    }
}

/** What the TV announced about itself, mainly to see which remote features it supports. */
@Composable
fun DeviceInfoDialog(
    deviceName: String,
    tv: TvState,
    lastLaunch: List<LaunchStep>,
    events: List<TvEvent>,
    onDismiss: () -> Unit,
) {
    val features = listOf(
        R.string.feature_keys to RemoteProtocol.FEATURE_KEY,
        R.string.feature_app_links to RemoteProtocol.FEATURE_APP_LINK,
        R.string.feature_text to RemoteProtocol.FEATURE_IME,
        R.string.feature_volume to RemoteProtocol.FEATURE_VOLUME,
        R.string.feature_power to RemoteProtocol.FEATURE_POWER,
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(deviceName) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.verticalScroll(rememberScrollState()),
            ) {
                listOfNotNull(tv.vendor, tv.model).joinToString(" ").ifBlank { null }?.let {
                    Text(it, style = MaterialTheme.typography.bodyLarge)
                }
                val announced = tv.tvFeatures
                if (announced == null) {
                    Text(stringResource(R.string.feature_unknown))
                } else {
                    for ((label, bit) in features) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(label), modifier = Modifier.weight(1f))
                            Text(
                                stringResource(if (announced and bit != 0) R.string.feature_yes else R.string.feature_no),
                                color = if (announced and bit != 0) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                    Text(
                        stringResource(R.string.feature_raw, announced),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (events.isNotEmpty()) {
                    Text(
                        stringResource(R.string.tv_events_title),
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    val format = remember { java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.GERMANY) }
                    for (event in events.asReversed()) {
                        Text(
                            "${format.format(java.util.Date(event.time))} ${event.kind}\n${event.details}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                if (lastLaunch.isNotEmpty()) {
                    Text(
                        stringResource(R.string.launch_log_title),
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    lastLaunch.forEachIndexed { index, step ->
                        val outcome = when (step.result) {
                            is LaunchResult.Started -> stringResource(R.string.launch_step_started)
                            LaunchResult.StoreOpened -> stringResource(R.string.launch_step_store)
                            LaunchResult.Rejected -> stringResource(R.string.launch_step_dropped)
                            LaunchResult.NotConfirmed -> stringResource(R.string.launch_step_nothing, step.appInFront ?: "–")
                            LaunchResult.NotConnected -> stringResource(R.string.launch_step_not_connected)
                            LaunchResult.Unsupported -> stringResource(R.string.feature_no)
                        }
                        Text(
                            "${index + 1}. ${step.link}\n→ $outcome",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_done)) } },
    )
}

/** Apps installed on the TV (read over ADB), to create a shortcut with one tap. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppPickerSheet(
    state: InstalledApps,
    existingPackages: Set<String>,
    onRetry: () -> Unit,
    onSelect: (InstalledApp) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
        ) {
            Text(
                stringResource(R.string.apps_installed_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
            when (state) {
                InstalledApps.Idle, InstalledApps.Loading -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.padding(24.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 3.dp)
                    Text(stringResource(R.string.apps_loading))
                }
                is InstalledApps.Failed -> Column(
                    modifier = Modifier.padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(state.message)
                    Button(onClick = onRetry) { Text(stringResource(R.string.action_retry)) }
                }
                is InstalledApps.Loaded -> {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = { Text(stringResource(R.string.apps_search)) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 8.dp),
                    )
                    val visible = state.apps.filter {
                        query.isBlank() || it.name.contains(query, ignoreCase = true) ||
                            it.packageName.contains(query, ignoreCase = true)
                    }
                    if (visible.isEmpty()) {
                        Text(stringResource(R.string.apps_none), modifier = Modifier.padding(24.dp))
                    }
                    LazyColumn(modifier = Modifier.weight(1f, fill = false)) {
                        items(visible.size, key = { visible[it].packageName }) { index ->
                            val app = visible[index]
                            val added = app.packageName in existingPackages
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelect(app) }
                                    .padding(horizontal = 24.dp, vertical = 10.dp),
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(app.name, style = MaterialTheme.typography.bodyLarge)
                                    Text(
                                        app.packageName,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (added) {
                                    Icon(
                                        Icons.Filled.CheckCircle,
                                        contentDescription = stringResource(R.string.apps_already_added),
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Teaches the input button which screen to open, for TVs that ignore the input key. */
@Composable
fun InputSetupDialog(
    adbEnabled: Boolean,
    current: String?,
    onLearn: () -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.input_setup_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(if (adbEnabled) R.string.input_setup_text else R.string.input_setup_needs_adb))
                if (current != null) {
                    Text(
                        stringResource(R.string.input_setup_current, current),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            if (adbEnabled) TextButton(onClick = onLearn) { Text(stringResource(R.string.input_setup_learn)) }
        },
        dismissButton = {
            Row {
                if (current != null) TextButton(onClick = onReset) { Text(stringResource(R.string.input_setup_reset)) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
            }
        },
    )
}
