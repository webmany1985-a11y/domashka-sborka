package by.semya.domashka.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

/**
 * Текст для экрана, который ViewModel выбирает, не зная Context: либо строка
 * из strings.xml, либо готовая строка (сообщение модели или распознавателя).
 */
sealed interface UiText {
    data class Res(@StringRes val id: Int, val args: List<Any> = emptyList()) : UiText
    data class Raw(val value: String) : UiText

    fun resolve(context: Context): String = when (this) {
        is Res -> context.getString(id, *args.toTypedArray())
        is Raw -> value
    }
}

@Composable
fun UiText.asString(): String = resolve(LocalContext.current)
