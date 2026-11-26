package by.semya.domashka.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import by.semya.domashka.R
import by.semya.domashka.ui.theme.DomashkaTheme

/** Раздел родителя после ПИН: история занятий и настройки. */
@Composable
fun ParentScreen(
    onBack: () -> Unit,
    onHistory: () -> Unit,
    onSettings: () -> Unit,
    onJournal: () -> Unit,
    onPupils: () -> Unit = {},
    onRecorder: () -> Unit = {},
    onHomeRoad: () -> Unit = {},
    onMesto: () -> Unit = {},
    onKids: () -> Unit = {},
    onQwen: () -> Unit = {},
    onReadingNorm: () -> Unit = {},
) {
    ScreenFrame(title = stringResource(R.string.parent_title), onBack = onBack) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            BigButton(stringResource(R.string.parent_history), onHistory)
            BigButton(stringResource(R.string.parent_pupils), onPupils)
            BigButton(stringResource(R.string.parent_journal), onJournal, outlined = true)
            BigButton(stringResource(R.string.parent_recorder), onRecorder, outlined = true)
            BigButton("📍 Где дети", onKids)
            BigButton("Отслеживание", onMesto, outlined = true)
            BigButton("Помощник (Qwen)", onQwen, outlined = true)
            BigButton("Норма чтения", onReadingNorm, outlined = true)
            BigButton(stringResource(R.string.parent_home_road), onHomeRoad, outlined = true)
            BigButton(stringResource(R.string.parent_settings), onSettings, outlined = true)
        }
    }
}

@Preview(name = "Родителю, светлая", showBackground = true)
@Composable
private fun ParentLight() = DomashkaTheme(darkTheme = false) { ParentScreen({}, {}, {}, {}) }

@Preview(name = "Родителю, тёмная", showBackground = true)
@Composable
private fun ParentDark() = DomashkaTheme(darkTheme = true) { ParentScreen({}, {}, {}, {}) }
