package by.semya.domashka.ui.screens

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import by.semya.domashka.R
import by.semya.domashka.ui.UiText
import by.semya.domashka.ui.asString
import by.semya.domashka.ui.viewmodel.UiError

/** Крупная кнопка для ребёнка: высота не меньше 64 dp, значок слева. */
@Composable
fun BigButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    enabled: Boolean = true,
    outlined: Boolean = false,
) {
    val content: @Composable () -> Unit = {
        if (icon != null) {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(12.dp))
        }
        Text(text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
    }
    val base = modifier
        .fillMaxWidth()
        .heightIn(min = 64.dp)
    if (outlined) {
        OutlinedButton(onClick = onClick, enabled = enabled, modifier = base) { content() }
    } else {
        Button(onClick = onClick, enabled = enabled, modifier = base) { content() }
    }
}

/** Сообщение об ошибке на экране с «Повторить» — не пустой лист и не падение. */
@Composable
fun ErrorCard(error: UiError, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                error.message.asString(),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            if (error.canRetry) {
                Button(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.retry))
                }
            }
        }
    }
}

/** Спокойная подсказка: нет голоса, не расслышал, нет доступа к микрофону. */
@Composable
fun NoticeCard(text: UiText, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text.asString(),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            action?.invoke()
        }
    }
}

@Composable
fun SmallTextButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    TextButton(onClick = onClick, enabled = enabled, modifier = modifier.heightIn(min = 48.dp)) { Text(text) }
}

@Composable
fun LabeledRow(label: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        content()
    }
}

/**
 * Возвращает действие «нажали на микрофон»: если разрешения на запись ещё нет —
 * сначала просит его, при отказе зовёт [onDenied].
 */
@Composable
fun rememberMicAction(onDenied: () -> Unit, onGranted: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val granted by rememberUpdatedState(onGranted)
    val denied by rememberUpdatedState(onDenied)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) granted() else denied()
    }
    return remember(context, launcher) {
        {
            if (hasMicPermission(context)) granted() else launcher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
}

private fun hasMicPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED

/**
 * «Глазок» у поля пароля и ПИН (указание пользователя 29.10.2026): нажал — видно, что вписано; ещё раз — снова точки.
 * Состояние не сохраняется: открыли экран заново — пароль скрыт.
 */
class SecretField(private val shown: androidx.compose.runtime.MutableState<Boolean>) {
    val transformation: androidx.compose.ui.text.input.VisualTransformation
        get() = if (shown.value) androidx.compose.ui.text.input.VisualTransformation.None
        else androidx.compose.ui.text.input.PasswordVisualTransformation()

    val icon: @Composable () -> Unit = {
        androidx.compose.material3.IconButton(onClick = { shown.value = !shown.value }, modifier = Modifier.size(48.dp)) {
            Text(if (shown.value) "🙈" else "👁", fontSize = 22.sp)
        }
    }
}

@Composable
fun rememberSecret(): SecretField = remember { SecretField(androidx.compose.runtime.mutableStateOf(false)) }
