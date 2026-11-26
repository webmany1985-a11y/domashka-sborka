package by.semya.domashka.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import by.semya.domashka.R
import by.semya.domashka.ui.viewmodel.TextbookDownloadState
import by.semya.domashka.ui.viewmodel.megabytes

/** Ход загрузки: полоса и подпись («Скачиваю: 12,4 из 58,0 МБ», пауза с причиной, добавление в «Мои книги»). */
@Composable
fun DownloadProgress(state: TextbookDownloadState) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        when (state) {
            TextbookDownloadState.Queued -> {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(stringResource(R.string.textbook_downloading_start), style = MaterialTheme.typography.bodyMedium)
            }
            is TextbookDownloadState.Running -> {
                Bar(state.bytes, state.total)
                Text(bytesText(state.bytes, state.total), style = MaterialTheme.typography.bodyMedium)
            }
            is TextbookDownloadState.Paused -> {
                Bar(state.bytes, state.total)
                Text(bytesText(state.bytes, state.total), style = MaterialTheme.typography.bodyMedium)
                Text(
                    stringResource(R.string.textbook_paused, state.reason),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            TextbookDownloadState.Importing -> {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(stringResource(R.string.textbook_importing), style = MaterialTheme.typography.bodyMedium)
            }
            is TextbookDownloadState.Done -> Unit
            is TextbookDownloadState.Failed -> Text(
                state.message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun Bar(bytes: Long, total: Long?) {
    if (total != null && total > 0) {
        LinearProgressIndicator(progress = { (bytes.toFloat() / total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
    } else {
        LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}

@Composable
private fun bytesText(bytes: Long, total: Long?): String = when {
    total != null && total > 0 -> stringResource(R.string.textbook_downloading, megabytes(bytes), megabytes(total))
    bytes > 0 -> stringResource(R.string.textbook_downloading_unknown, megabytes(bytes))
    else -> stringResource(R.string.textbook_downloading_start)
}

/** Идёт ли ещё работа (можно отменить): всё, кроме готового и сорвавшегося. */
fun TextbookDownloadState.isActive(): Boolean =
    this is TextbookDownloadState.Queued || this is TextbookDownloadState.Running ||
        this is TextbookDownloadState.Paused || this is TextbookDownloadState.Importing

/** Вопрос перед отменой: недокачанное удалится. */
@Composable
fun CancelDownloadDialog(title: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.textbook_cancel_title)) },
        text = { Text(stringResource(R.string.textbook_cancel_text, title)) },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.textbook_cancel), fontSize = 18.sp)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.textbook_keep_downloading), fontSize = 18.sp)
            }
        },
    )
}
