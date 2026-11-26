package by.semya.domashka.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import by.semya.domashka.ui.visual.LiveSphere
import by.semya.domashka.ui.visual.StarField
import by.semya.domashka.R

/**
 * Общая рамка экрана: заголовок, «Назад», содержимое с отступами под системные
 * панели и клавиатуру. [scrollable] = false — когда экран сам делит высоту
 * (например, прокручиваемый текст и кнопка внизу).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScreenFrame(
    title: String,
    onBack: (() -> Unit)?,
    scrollable: Boolean = true,
    /** Главное действие экрана в шапке (не больше трёх значков); редкое — в меню. */
    actions: @Composable RowScope.() -> Unit = {},
    /** Кнопка внизу экрана («Добавить»); у остальных экранов её нет. */
    floatingActionButton: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
    // «Орбита»: звёздное небо под каждым экраном, мини-сфера в шапке
    StarField(Modifier.fillMaxSize())
    Scaffold(
        containerColor = Color.Transparent,
        // прозрачный фон не даёт цвета текста — светлый текст задаётся явно
        contentColor = androidx.compose.material3.MaterialTheme.colorScheme.onBackground,
        floatingActionButton = floatingActionButton,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LiveSphere(Modifier.size(34.dp), mini = true)
                        Spacer(Modifier.width(8.dp))
                        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.back),
                            )
                        }
                    }
                },
                actions = actions,
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .let { if (scrollable) it.verticalScroll(rememberScrollState()) else it }
                .padding(16.dp),
            content = content,
        )
    }
    }
}
