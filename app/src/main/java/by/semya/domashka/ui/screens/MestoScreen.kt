package by.semya.domashka.ui.screens

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import by.semya.domashka.core.mesto.MestoJson
import by.semya.domashka.core.mesto.MestoRepo
import by.semya.domashka.core.mesto.Point
import by.semya.domashka.core.settings.Settings
import by.semya.domashka.location.PhoneLocation
import by.semya.domashka.mesto.MestoHub
import by.semya.domashka.ui.navigation.LocalAppContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * «Отслеживание» в разделе родителя (сборка 34). На телефоне ребёнка — «Телефон ребёнка»: он отправляет место;
 * на телефоне родителя — «Телефон родителя»: видно, где дети, и приходят уведомления. Связь — закрытый
 * репозиторий семьи на GitHub и ключ только к нему (один и тот же ключ вставляется на всех телефонах).
 */
@Composable
fun MestoScreen(onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val store = container.settingsStore
    val secure = container.secureStore
    val s by store.settings.collectAsState()
    val status by MestoHub.status.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tokenInput by rememberSaveable { mutableStateOf("") }
    var hasToken by remember { mutableStateOf(!secure.mestoToken.isNullOrBlank()) }
    var repo by rememberSaveable { mutableStateOf(s.mestoRepo) }
    var child by rememberSaveable { mutableStateOf(s.mestoChild.ifBlank { s.childName }) }
    var minutes by rememberSaveable { mutableStateOf(s.afterLessonsMin.toString()) }
    var note by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableStateOf(0) }

    fun set(t: (Settings) -> Settings) { store.update(t); MestoHub.apply(context, store.settings.value) }
    val perms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refresh++
        MestoHub.apply(context, store.settings.value)
    }

    ScreenFrame(title = "Отслеживание", onBack = onBack) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Этот телефон:", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("" to "Выключено", Settings.MESTO_CHILD to "Ребёнка", Settings.MESTO_PARENT to "Родителя").forEach { (role, label) ->
                    FilterChip(s.mestoRole == role, { set { it.copy(mestoRole = role) } }, label = { Text(label, fontSize = 17.sp) },
                        modifier = Modifier.heightIn(min = 48.dp))
                }
            }
            Text(
                when (s.mestoRole) {
                    Settings.MESTO_CHILD -> "Место включается само после уроков (за 10 минут до конца последнего) и выключается, когда ребёнок пришёл домой, — батарея не садится. В дороге — раз в минуту, на месте — раз в 5 минут. Для «пришёл домой» на этом телефоне нужна точка дома: «Я дома — запомнить»."
                    Settings.MESTO_PARENT -> "Раз в 2 минуты проверяю, где дети, и присылаю уведомления: дома, уже не дома, уже не в школе, не дома после уроков, нет связи."
                    else -> "Отслеживание выключено."
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            if (status.isNotBlank() && s.mestoRole.isNotEmpty()) Text("Сейчас: $status", color = MaterialTheme.colorScheme.primary)

            HorizontalDivider()
            Text("Связь между телефонами", style = MaterialTheme.typography.titleMedium)
            Text(
                "Один раз: 1) создайте закрытый репозиторий; 2) создайте ключ — в «Repository access» выберите «Only select repositories» и этот репозиторий, нажмите «Generate token», скопируйте; 3) вставьте ключ ниже — на каждом телефоне.",
                style = MaterialTheme.typography.bodyMedium,
            )
            BigButton("1. Создать репозиторий", { open(context, NEW_REPO_URL) }, outlined = true)
            BigButton("2. Создать ключ", { open(context, NEW_TOKEN_URL) }, outlined = true)
            val eye2 = rememberSecret()
            OutlinedTextField(
                value = tokenInput,
                onValueChange = { tokenInput = it.trim() },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                visualTransformation = eye2.transformation, trailingIcon = eye2.icon,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                label = { Text(if (hasToken) "Ключ сохранён — вставить новый" else "3. Вставьте ключ (github_pat_…)") },
            )
            if (tokenInput.isNotBlank()) BigButton("Сохранить ключ", {
                if (secure.saveMestoToken(tokenInput)) { hasToken = true; tokenInput = ""; note = "Ключ сохранён."; MestoHub.apply(context, store.settings.value) }
                else note = "Не сохранилось: шифрованное хранилище недоступно."
            })
            OutlinedTextField(
                value = repo,
                onValueChange = { repo = it; store.update { st -> st.copy(mestoRepo = it.trim().ifEmpty { Settings.DEFAULT_MESTO_REPO }) } },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Репозиторий") },
            )
            BigButton("Проверить связь", {
                note = "Проверяю…"
                scope.launch {
                    val r = withContext(Dispatchers.IO) { MestoHub.repo(context, store.settings.value)?.check() }
                    note = when (r) {
                        null -> "Сначала вставьте и сохраните ключ."
                        MestoRepo.Check.OK -> "Связь есть: репозиторий открыт этим ключом."
                        MestoRepo.Check.BAD_TOKEN -> "Ключ не подходит (неверный или отозван)."
                        MestoRepo.Check.NO_ACCESS -> "Ключ не открывает «${store.settings.value.mestoRepo}»: создан ли репозиторий и выбран ли он при создании ключа?"
                        MestoRepo.Check.NETWORK -> "Нет связи с GitHub. Проверьте интернет."
                    }
                }
            }, outlined = true)
            note?.let { Text(it, color = MaterialTheme.colorScheme.primary) }

            if (s.mestoRole == Settings.MESTO_CHILD) {
                HorizontalDivider()
                OutlinedTextField(
                    value = child,
                    onValueChange = { child = it; store.update { st -> st.copy(mestoChild = it.trim()) } },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Чей телефон (имя)") },
                )
                Permissions(context, refresh, child = true) { list -> perms.launch(list) }
            }
            if (s.mestoRole == Settings.MESTO_PARENT || s.mestoRole == Settings.MESTO_CHILD) {
                HorizontalDivider()
                Text("Дом", style = MaterialTheme.typography.titleMedium)
                val home = MestoJson.parsePoint(s.homePoint)
                Text(if (home != null) "Дом задан (${s.homePoint})." else "Дом не задан — «дома / не дома» не работает.", style = MaterialTheme.typography.bodyMedium)
                BigButton("Я дома — запомнить", {
                    note = "Определяю место…"
                    scope.launch {
                        val l = PhoneLocation.current(context)
                        if (l == null) note = "Не получилось определить место. Включите «Местоположение»."
                        else { store.update { it.copy(homePoint = MestoJson.formatPoint(Point(l.latitude, l.longitude))) }; note = "Дом запомнен." }
                    }
                }, outlined = true)
            }
            if (s.mestoRole == Settings.MESTO_PARENT) {
                OutlinedTextField(
                    value = minutes,
                    onValueChange = { v -> minutes = v.filter(Char::isDigit).take(3); minutes.toIntOrNull()?.let { m -> store.update { it.copy(afterLessonsMin = m) } } },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    label = { Text("Тревога, если не дома через … мин после уроков") },
                )
                Text("Школа — остановка «У школы» из «Дороги домой». Конец уроков — из расписания в дневнике.", style = MaterialTheme.typography.bodySmall)
                Permissions(context, refresh, child = false) { list -> perms.launch(list) }
            }
        }
    }
}

/** Разрешения и настройки Xiaomi, без которых служба засыпает: место «всегда», уведомления, батарея, автозапуск. */
@Composable
private fun Permissions(context: Context, refresh: Int, child: Boolean, ask: (Array<String>) -> Unit) {
    // [refresh] меняется после ответа на запрос разрешений — блок перечитывает, что уже разрешено
    if (refresh < 0) return
    fun has(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
    HorizontalDivider()
    Text("Чтобы работало в фоне", style = MaterialTheme.typography.titleMedium)
    if (child) {
        if (!has(Manifest.permission.ACCESS_FINE_LOCATION)) {
            BigButton("Разрешить место", { ask(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) })
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !has(Manifest.permission.ACCESS_BACKGROUND_LOCATION)) {
            Text("Место: выберите «Разрешить в любом режиме» — иначе после перезагрузки телефон место не отправит.", style = MaterialTheme.typography.bodyMedium)
            BigButton("Место «всегда»", { ask(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION)) })
        } else Text("✅ Место разрешено всегда", style = MaterialTheme.typography.bodyMedium)
    }
    if (Build.VERSION.SDK_INT >= 33) {
        if (!has(Manifest.permission.POST_NOTIFICATIONS)) BigButton("Разрешить уведомления", { ask(arrayOf(Manifest.permission.POST_NOTIFICATIONS)) })
        else Text("✅ Уведомления разрешены", style = MaterialTheme.typography.bodyMedium)
    }
    val pm = context.getSystemService(PowerManager::class.java)
    if (!pm.isIgnoringBatteryOptimizations(context.packageName)) {
        BigButton("Батарея: без ограничений", {
            open(context, Intent(AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + context.packageName)))
        }, outlined = true)
    } else Text("✅ Батарея без ограничений", style = MaterialTheme.typography.bodyMedium)
    Text("На Xiaomi ещё нужен «Автозапуск» для «Домашки» — иначе после перезагрузки служба не поднимется.", style = MaterialTheme.typography.bodyMedium)
    BigButton("Автозапуск (Xiaomi)", {
        val miui = Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"))
        if (!open(context, miui)) open(context, Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName)))
    }, outlined = true)
}

private fun open(context: Context, url: String) = open(context, Intent(Intent.ACTION_VIEW, Uri.parse(url)))

private fun open(context: Context, intent: Intent): Boolean = try {
    context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
} catch (e: ActivityNotFoundException) {
    false
} catch (e: SecurityException) {
    false
}

/** Закрытый репозиторий с заполненными полями (github.com/new). */
private const val NEW_REPO_URL =
    "https://github.com/new?name=domashka-mesto&visibility=private&description=%D0%93%D0%B4%D0%B5%20%D0%B4%D0%B5%D1%82%D0%B8%20%E2%80%94%20%D0%94%D0%BE%D0%BC%D0%B0%D1%88%D0%BA%D0%B0"

/**
 * Ключ только с правом на содержимое, без срока; поля по документации GitHub «Pre-filling fine-grained personal
 * access token details using URL parameters» (сверено 29.10.2026). Выбор репозитория ссылкой не задаётся.
 */
private const val NEW_TOKEN_URL =
    "https://github.com/settings/personal-access-tokens/new?name=Domashka-mesto&description=%D0%9C%D0%B5%D1%81%D1%82%D0%BE%20%D0%B4%D0%B5%D1%82%D0%B5%D0%B9%20%E2%80%94%20%D1%82%D0%BE%D0%BB%D1%8C%D0%BA%D0%BE%20domashka-mesto&target_name=webmany1985-a11y&expires_in=none&contents=write"
