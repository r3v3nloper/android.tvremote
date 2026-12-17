package app.tvremote.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tvremote.PairingUi
import app.tvremote.R
import app.tvremote.protocol.PairingProtocol

@Composable
fun PairingDialog(
    state: PairingUi,
    onSubmit: (String) -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    var code by rememberSaveable(state.device.id) { mutableStateOf("") }
    val canSubmit = code.length == PairingProtocol.CODE_LENGTH

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                if (state is PairingUi.Failed) Icons.Filled.ErrorOutline else Icons.Filled.Tv,
                contentDescription = null,
            )
        },
        title = { Text(stringResource(R.string.pairing_title, state.device.name)) },
        text = {
            when (state) {
                is PairingUi.Connecting -> Progress(stringResource(R.string.pairing_connecting))
                is PairingUi.Verifying -> Progress(stringResource(R.string.pairing_verifying))
                is PairingUi.Failed -> Text(state.message)
                is PairingUi.EnterCode -> {
                    val focus = remember { FocusRequester() }
                    LaunchedEffect(Unit) { focus.requestFocus() }
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(stringResource(R.string.pairing_enter_code))
                        OutlinedTextField(
                            value = code,
                            onValueChange = { input ->
                                code = input.uppercase()
                                    .filter { it in '0'..'9' || it in 'A'..'F' }
                                    .take(PairingProtocol.CODE_LENGTH)
                            },
                            singleLine = true,
                            isError = state.wrongCode,
                            supportingText = if (state.wrongCode) {
                                { Text(stringResource(R.string.pairing_wrong_code)) }
                            } else {
                                null
                            },
                            textStyle = MaterialTheme.typography.headlineMedium.copy(
                                fontFamily = FontFamily.Monospace,
                                letterSpacing = 6.sp,
                                textAlign = TextAlign.Center,
                            ),
                            keyboardOptions = KeyboardOptions(
                                capitalization = KeyboardCapitalization.Characters,
                                autoCorrectEnabled = false,
                                keyboardType = KeyboardType.Ascii,
                                imeAction = ImeAction.Done,
                            ),
                            keyboardActions = KeyboardActions(onDone = { if (canSubmit) onSubmit(code) }),
                            modifier = Modifier.fillMaxWidth().focusRequester(focus),
                        )
                    }
                }
            }
        },
        confirmButton = {
            when (state) {
                is PairingUi.EnterCode -> TextButton(onClick = { onSubmit(code) }, enabled = canSubmit) {
                    Text(stringResource(R.string.pairing_submit))
                }
                is PairingUi.Failed -> TextButton(onClick = {
                    code = ""
                    onRetry()
                }) { Text(stringResource(R.string.action_retry)) }
                else -> Unit
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

@Composable
private fun Progress(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
        Text(text)
    }
}
