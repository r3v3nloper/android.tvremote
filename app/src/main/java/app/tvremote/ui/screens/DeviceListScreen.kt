package app.tvremote.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.WifiFind
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.tvremote.MainViewModel
import app.tvremote.R
import app.tvremote.data.TvDevice
import app.tvremote.discovery.DiscoveredTv

interface DeviceListActions {
    fun open(device: TvDevice)
    fun pair(device: TvDevice)
    fun openDiscovered(tv: DiscoveredTv)
    fun addManually(name: String, host: String)
    fun rename(device: TvDevice, name: String)
    fun forget(device: TvDevice)
}

@Composable
fun DeviceListScreen(viewModel: MainViewModel) {
    val devices by viewModel.devices.collectAsStateWithLifecycle()
    val discovered by viewModel.discovered.collectAsStateWithLifecycle()
    val online by viewModel.onlineDeviceIds.collectAsStateWithLifecycle()
    val searching by viewModel.searching.collectAsStateWithLifecycle()

    LifecycleStartEffect(Unit) {
        viewModel.startDiscovery()
        onStopOrDispose { viewModel.stopDiscovery() }
    }

    val actions = remember(viewModel) {
        object : DeviceListActions {
            override fun open(device: TvDevice) = viewModel.selectDevice(device)
            override fun pair(device: TvDevice) = viewModel.startPairing(device)
            override fun openDiscovered(tv: DiscoveredTv) = viewModel.selectDiscovered(tv)
            override fun addManually(name: String, host: String) = viewModel.addManually(name, host)
            override fun rename(device: TvDevice, name: String) = viewModel.renameDevice(device, name)
            override fun forget(device: TvDevice) = viewModel.forgetDevice(device)
        }
    }
    DeviceListContent(devices, discovered, online, searching, actions)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceListContent(
    devices: List<TvDevice>,
    discovered: List<DiscoveredTv>,
    online: Set<String>,
    searching: Boolean,
    actions: DeviceListActions,
) {
    var showAddDialog by rememberSaveable { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<TvDevice?>(null) }
    var forgetting by remember { mutableStateOf<TvDevice?>(null) }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                scrollBehavior = scrollBehavior,
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showAddDialog = true },
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text(stringResource(R.string.devices_add_manually)) },
            )
        },
    ) { padding ->
        LazyColumn(
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = padding.calculateTopPadding(),
                bottom = padding.calculateBottomPadding() + 96.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            if (devices.isNotEmpty()) {
                item { SectionHeader(stringResource(R.string.devices_saved)) }
                items(devices.sortedByDescending { it.lastUsed }, key = { it.id }) { device ->
                    SavedDeviceItem(
                        device = device,
                        online = device.id in online,
                        onClick = { actions.open(device) },
                        onPair = { actions.pair(device) },
                        onRename = { renaming = device },
                        onForget = { forgetting = device },
                    )
                }
            }

            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionHeader(stringResource(R.string.devices_in_network), Modifier.weight(1f))
                    if (searching) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    }
                }
            }
            if (discovered.isEmpty()) {
                item { EmptyDiscovery(searching) }
            } else {
                items(discovered, key = { "found-" + it.name }) { tv ->
                    DiscoveredItem(tv, onClick = { actions.openDiscovered(tv) })
                }
            }
        }
    }

    if (showAddDialog) {
        AddDeviceDialog(
            onDismiss = { showAddDialog = false },
            onAdd = { name, host ->
                showAddDialog = false
                actions.addManually(name, host)
            },
        )
    }
    renaming?.let { device ->
        RenameDialog(
            current = device.name,
            onDismiss = { renaming = null },
            onRename = {
                actions.rename(device, it)
                renaming = null
            },
        )
    }
    forgetting?.let { device ->
        AlertDialog(
            onDismissRequest = { forgetting = null },
            title = { Text(stringResource(R.string.devices_forget_title, device.name)) },
            text = { Text(stringResource(R.string.devices_forget_text)) },
            confirmButton = {
                TextButton(onClick = {
                    actions.forget(device)
                    forgetting = null
                }) { Text(stringResource(R.string.devices_forget)) }
            },
            dismissButton = {
                TextButton(onClick = { forgetting = null }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

@Composable
private fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(start = 4.dp, top = 16.dp, bottom = 4.dp),
    )
}

private val OnlineGreen = Color(0xFF2E9D4F)

@Composable
private fun TvAvatar(online: Boolean) {
    Box {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Tv, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        if (online) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(12.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(2.dp)
                    .clip(CircleShape)
                    .background(OnlineGreen),
            )
        }
    }
}

@Composable
private fun SavedDeviceItem(
    device: TvDevice,
    online: Boolean,
    onClick: () -> Unit,
    onPair: () -> Unit,
    onRename: () -> Unit,
    onForget: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Card(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        ListItem(
            colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            leadingContent = { TvAvatar(online) },
            headlineContent = { Text(device.name) },
            supportingContent = {
                val status = when {
                    !device.paired -> stringResource(R.string.devices_not_paired)
                    online -> stringResource(R.string.devices_online)
                    else -> stringResource(R.string.devices_paired)
                }
                Column {
                    Text(status)
                    Text(device.host, style = MaterialTheme.typography.bodySmall)
                }
            },
            trailingContent = {
                Box {
                    IconButton(onClick = { menu = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.action_more))
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.devices_pair_again)) },
                            onClick = {
                                menu = false
                                onPair()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.devices_rename)) },
                            onClick = {
                                menu = false
                                onRename()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.devices_forget)) },
                            onClick = {
                                menu = false
                                onForget()
                            },
                        )
                    }
                }
            },
        )
    }
}

@Composable
private fun DiscoveredItem(tv: DiscoveredTv, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        ListItem(
            colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            leadingContent = { TvAvatar(online = true) },
            headlineContent = { Text(tv.name) },
            supportingContent = {
                Column {
                    Text(stringResource(R.string.devices_tap_to_pair))
                    Text(tv.host, style = MaterialTheme.typography.bodySmall)
                }
            },
        )
    }
}

@Composable
private fun EmptyDiscovery(searching: Boolean) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            Icons.Filled.WifiFind,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(40.dp),
        )
        Text(
            stringResource(if (searching) R.string.devices_searching else R.string.devices_search_off),
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            stringResource(R.string.devices_search_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun AddDeviceDialog(onDismiss: () -> Unit, onAdd: (name: String, host: String) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var host by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.devices_add_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.devices_add_text), style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it.trim() },
                    label = { Text(stringResource(R.string.devices_add_host)) },
                    placeholder = { Text("192.168.1.50") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.devices_add_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onAdd(name, host) }, enabled = host.isNotBlank()) {
                Text(stringResource(R.string.devices_add_confirm))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun RenameDialog(current: String, onDismiss: () -> Unit, onRename: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.devices_rename)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = { onRename(name) }, enabled = name.isNotBlank()) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
