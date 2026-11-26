package by.semya.domashka.ui.screens

import androidx.compose.foundation.text.selection.SelectionContainer
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.sp
import by.semya.domashka.R
import by.semya.domashka.core.reading.ReadingResult
import by.semya.domashka.core.reading.WordStatus
import by.semya.domashka.ui.theme.MarkColors

/**
 * Текст с отметками (критерий 3): прочитано — обычно, пропущено — серое
 * зачёркнутое, прочитано иначе — оранжевое подчёркнутое с услышанным словом мелко.
 */
@Composable
fun MarkedText(
    result: ReadingResult,
    modifier: Modifier = Modifier,
    fontSize: Int = 22,
    /** false — снаружи уже есть SelectionContainer (подробности истории): вложенный не нужен. */
    selectable: Boolean = true,
) {
    val skipped = MarkColors.skipped
    val misread = MarkColors.misread
    val notReached = MarkColors.notReached
    val tailStart = result.words.size - result.notReachedCount
    val text = remember(result, skipped, misread, notReached, fontSize) {
        buildAnnotatedString {
            result.words.forEachIndexed { i, mark ->
                if (i > 0) append(" ")
                when (mark.status) {
                    WordStatus.READ -> append(mark.text)
                    // Недочитанный хвост: бледнее, без зачёркивания — это не пропуск
                    WordStatus.SKIPPED -> if (i >= tailStart) withStyle(SpanStyle(color = notReached)) {
                        append(mark.text)
                    } else withStyle(
                        SpanStyle(color = skipped, textDecoration = TextDecoration.LineThrough),
                    ) { append(mark.text) }
                    WordStatus.MISREAD -> {
                        withStyle(SpanStyle(color = misread, textDecoration = TextDecoration.Underline)) {
                            append(mark.text)
                        }
                        mark.heard?.takeIf { it.isNotBlank() }?.let {
                            withStyle(SpanStyle(color = misread, fontSize = (fontSize - 8).sp)) { append(" ($it)") }
                        }
                    }
                }
            }
        }
    }
    // Выделяется и копируется (критерий 1): долгое нажатие на тексте
    val body: @Composable () -> Unit = {
        Column(modifier) {
            Text(
                text,
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = fontSize.sp, lineHeight = (fontSize * 1.5f).sp),
            )
            if (result.notReachedCount > 0) {
                Text(
                    stringResource(R.string.not_reached_caption),
                    style = MaterialTheme.typography.bodyMedium,
                    color = notReached,
                )
            }
        }
    }
    if (selectable) SelectionContainer { body() } else body()
}

@Composable
fun MarkLegend(modifier: Modifier = Modifier) {
    Text(
        stringResource(R.string.marks_legend),
        modifier = modifier,
        style = MaterialTheme.typography.bodyMedium,
    )
}

/** «1 мин 20 с» / «45 с». */
fun formatDuration(context: Context, ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val minutes = (total / 60).toInt()
    val seconds = (total % 60).toInt()
    return if (minutes > 0) context.getString(R.string.duration_min_sec, minutes, seconds)
    else context.getString(R.string.duration_sec, seconds)
}

/** «48 слов в минуту» с верным склонением. */
fun formatWordsPerMinute(context: Context, wpm: Int): String =
    context.resources.getQuantityString(R.plurals.words_per_minute, wpm, wpm)

/** «Время: 1 мин 20 с · 48 слов в минуту» — без оценки и сравнения с нормой. */
@Composable
fun readingStatsLine(result: ReadingResult): String {
    val context = LocalContext.current
    return stringResource(
        R.string.reading_stats,
        formatDuration(context, result.durationMs),
        formatWordsPerMinute(context, result.wordsPerMinute),
    )
}
