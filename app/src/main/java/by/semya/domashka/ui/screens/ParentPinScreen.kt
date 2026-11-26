package by.semya.domashka.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import by.semya.domashka.R
import by.semya.domashka.ui.UiText
import by.semya.domashka.ui.asString
import by.semya.domashka.ui.navigation.LocalAppContainer
import by.semya.domashka.ui.theme.DomashkaTheme
import by.semya.domashka.ui.viewmodel.CorePinChecker
import by.semya.domashka.ui.viewmodel.ParentPinViewModel
import by.semya.domashka.ui.viewmodel.PinMode
import by.semya.domashka.ui.viewmodel.PinUiState
import by.semya.domashka.ui.viewmodel.PinVault
import by.semya.domashka.ui.viewmodel.SettingsStoreSource

/** Вход для родителя: первый раз — придумать ПИН и повторить, дальше — ввести. */
@Composable
fun ParentPinScreen(onBack: () -> Unit, onUnlocked: () -> Unit) {
    val container = LocalAppContainer.current
    val vm: ParentPinViewModel = viewModel {
        ParentPinViewModel(SettingsStoreSource(container.settingsStore), PinVault(CorePinChecker))
    }
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.unlocked) {
        if (state.unlocked) onUnlocked()
    }
    ParentPinContent(state, vm::onInput, onBack)
}

@Composable
fun ParentPinContent(state: PinUiState, onInput: (String) -> Unit, onBack: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(state.mode, state.lockedSeconds == 0) { if (state.lockedSeconds == 0) focus.requestFocus() }
    ScreenFrame(title = stringResource(R.string.parent_title), onBack = onBack) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(
                stringResource(
                    when (state.mode) {
                        PinMode.SET -> R.string.pin_set
                        PinMode.CONFIRM -> R.string.pin_confirm
                        PinMode.ENTER -> R.string.pin_enter
                    },
                ),
                style = MaterialTheme.typography.titleLarge,
            )
            val eye6 = rememberSecret()
            OutlinedTextField(
                value = state.pin,
                onValueChange = onInput,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focus),
                singleLine = true,
                visualTransformation = eye6.transformation, trailingIcon = eye6.icon,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                textStyle = MaterialTheme.typography.headlineMedium.copy(textAlign = TextAlign.Center, letterSpacing = 8.sp),
                label = { Text(stringResource(R.string.pin_label)) },
                enabled = state.lockedSeconds == 0,
                isError = state.error != null || state.lockedSeconds > 0,
                supportingText = {
                    if (state.lockedSeconds > 0) Text(stringResource(R.string.pin_locked, state.lockedSeconds))
                    else state.error?.let { Text(it.asString()) }
                },
            )
            if (state.mode == PinMode.SET) {
                Text(stringResource(R.string.pin_set_hint), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Preview(name = "ПИН, светлая", showBackground = true)
@Composable
private fun PinLight() = DomashkaTheme(darkTheme = false) {
    ParentPinContent(PinUiState(PinMode.ENTER, "12", UiText.Res(R.string.pin_wrong)), {}, {})
}

@Preview(name = "ПИН, тёмная", showBackground = true)
@Composable
private fun PinDark() = DomashkaTheme(darkTheme = true) {
    ParentPinContent(PinUiState(PinMode.SET), {}, {})
}
