package app.tvremote.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.tvremote.MainViewModel
import app.tvremote.Screen
import app.tvremote.ui.screens.DeviceListScreen
import app.tvremote.ui.screens.PairingDialog
import app.tvremote.ui.screens.RemoteScreen

@Composable
fun TvRemoteAppContent(viewModel: MainViewModel) {
    val screen by viewModel.screen.collectAsStateWithLifecycle()
    val pairing by viewModel.pairing.collectAsStateWithLifecycle()

    AnimatedContent(
        targetState = screen,
        contentKey = { it::class },
        transitionSpec = { fadeIn() togetherWith fadeOut() },
        label = "screen",
    ) { target ->
        when (target) {
            Screen.Devices -> DeviceListScreen(viewModel)
            is Screen.Remote -> RemoteScreen(viewModel)
        }
    }

    pairing?.let { state ->
        PairingDialog(
            state = state,
            onSubmit = viewModel::submitPairingCode,
            onRetry = viewModel::retryPairing,
            onDismiss = viewModel::cancelPairing,
        )
    }
}
