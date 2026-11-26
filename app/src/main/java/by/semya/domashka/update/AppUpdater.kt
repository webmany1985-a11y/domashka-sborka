package by.semya.domashka.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import android.util.Log
import by.semya.domashka.core.update.UpdateLogic
import by.semya.domashka.core.update.UpdateLogic.UpdateException
import by.semya.domashka.storage.SecureStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Что сейчас происходит с обновлением — для карточки «О приложении». */
sealed interface UpdateStatus {
    data object Idle : UpdateStatus
    data object Checking : UpdateStatus
    data class Downloading(val percent: Int) : UpdateStatus

    /** Файл скачан и ждёт нажатия «Установить» (из фона установщик не открыть). */
    data class Downloaded(val number: Int, val path: String) : UpdateStatus

    /** Итог для человека: последняя сборка, установщик открыт или ошибка. */
    data class Done(val text: String, val isError: Boolean = false) : UpdateStatus
}

/**
 * Обновление приложения из выпусков GitHub закрытого репозитория.
 *
 * Телефон сам находит выпуск `domashka-<N>` с наибольшим номером, сравнивает
 * с установленной сборкой, скачивает `domashka-<N>.apk` потоком в файл и
 * передаёт системному установщику. Подтверждает установку человек.
 *
 * Токен уходит только на api.github.com. Скачивание вложения GitHub
 * отвечает редиректом на хранилище по подписанной ссылке; на неё заголовок
 * доступа не передаётся (хранилище отвечает на него ошибкой 400) — редирект
 * идёт вручную.
 *
 * Журнал (Log): ход обновления без токена и без адресов подписанных ссылок.
 *
 * Перенесено из приложения-образца (JARVIS, core/AppUpdater.kt):
 * свой журнал заменён на Log, настройки — на SecureStore, authority
 * FileProvider — `.files`.
 */
class AppUpdater(context: Context, private val secure: SecureStore) {

    private val app = context.applicationContext

    /** Установленная сборка: versionCode равен номеру выпуска. */
    fun installedBuild(): Int = runCatching {
        @Suppress("DEPRECATION")
        app.packageManager.getPackageInfo(app.packageName, 0).versionCode
    }.getOrDefault(0)

    /** Может ли приложение открыть установщик. До Android 8 разрешения нет. */
    fun canInstall(): Boolean = app.packageManager.canRequestPackageInstalls()

    /** Экран, где включается «Установка неизвестных приложений» для «Домашки». */
    fun installPermissionIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /**
     * Проверяет, скачивает, открывает установщик. Ход — через [onStatus].
     * Не бросает исключений: итог всегда приходит как [UpdateStatus.Done].
     */
    suspend fun run(
        onStatus: (UpdateStatus) -> Unit,
        isForeground: () -> Boolean = { true }
    ) = withContext(Dispatchers.IO) {
        val result = try {
            update(onStatus, isForeground)
        } catch (e: CancellationException) {
            throw e
        } catch (e: UpdateException) {
            log("Обновление остановлено: ${e.message}")
            UpdateStatus.Done(e.message ?: "Обновление не удалось", isError = true)
        } catch (e: IOException) {
            log("Сеть: ${e::class.simpleName}")
            UpdateStatus.Done(UpdateLogic.NO_NETWORK, isError = true)
        } catch (e: Exception) {
            log("Сбой обновления: ${e::class.simpleName}")
            UpdateStatus.Done("Обновление не удалось: ${e::class.simpleName}", isError = true)
        }
        onStatus(result)
    }

    private suspend fun update(
        onStatus: (UpdateStatus) -> Unit,
        isForeground: () -> Boolean
    ): UpdateStatus {
        // Ключ GitHub нужен выпускам и ветке; раздача без ключа (сборка 64) работает и без него — телефоны Ивана и жены
        val token = secure.githubToken
        val installed = installedBuild()

        onStatus(UpdateStatus.Checking)
        log("Проверка выпусков, установлена сборка $installed")

        // Выпуски GitHub и ветка со сборкой (сборка 62): берётся больший номер; ошибка одного источника не мешает другому
        val fromReleases = if (token == null) Result.failure(UpdateException(UpdateLogic.NO_TOKEN))
        else runCatching { UpdateLogic.parseReleases(fetchReleases(token)) }
        val fromBranch = token?.let { t -> runCatching { UpdateLogic.parseBranchManifest(fetchManifest(t)) }
            .onFailure { log("Ветка со сборкой не прочитана: ${it.message}") }.getOrNull() }
        val fromPublic = runCatching { UpdateLogic.parsePublicManifest(fetchPublic()) }
            .onFailure { log("Раздача без ключа не прочитана: ${it.message}") }.getOrNull()
        val latest = UpdateLogic.latest(fromReleases.getOrDefault(emptyList()) + listOfNotNull(fromBranch, fromPublic))
            ?: throw (fromReleases.exceptionOrNull() ?: UpdateException(UpdateLogic.NO_RELEASES))
        log("В выпусках: ${fromReleases.getOrNull()?.maxOfOrNull { it.number }}, в ветке: ${fromBranch?.number}, без ключа: ${fromPublic?.number}")

        val release = when (val d = UpdateLogic.decide(installed, latest)) {
            is UpdateLogic.Decision.UpToDate -> {
                log("Новее ничего нет: в выпусках ${latest.number}")
                return UpdateStatus.Done("Установлена последняя сборка ${d.installed}")
            }
            is UpdateLogic.Decision.Available -> d.release
        }

        // Разрешение проверяем до скачивания: качать впустую незачем
        if (!canInstall()) {
            log("Нет разрешения на установку, открываю настройки")
            app.startActivity(installPermissionIntent())
            return UpdateStatus.Done(
                "Разрешите «Домашке» устанавливать приложения и нажмите " +
                        "«Обновить приложение» ещё раз (доступна сборка ${release.number})."
            )
        }

        val file = download(token, release, onStatus)
        // Из фона установщик на Android 10+ молча блокируется: открываем сразу
        // только при видимом приложении, иначе ждём нажатия «Установить»
        if (isForeground()) {
            openInstaller(file)
            log("Установщик открыт для сборки ${release.number}")
            return UpdateStatus.Done(
                "Сборка ${release.number} скачана. Подтвердите установку в открывшемся окне."
            )
        }
        log("Сборка ${release.number} скачана, жду нажатия «Установить»")
        return UpdateStatus.Downloaded(release.number, file.absolutePath)
    }

    // ---------- Сеть ----------

    private fun fetchReleases(token: String): String {
        val url = "$API/repos/$REPO/releases?per_page=100"
        val conn = open(url, token, "application/vnd.github+json")
        try {
            val code = conn.responseCode
            if (code != 200) throw UpdateException(UpdateLogic.httpErrorText(code))
            return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    /** Описание сборки из раздачи без ключа; нет — null. */
    private fun fetchPublic(): String? {
        val conn = open("${UpdateLogic.publicBase}/${UpdateLogic.MANIFEST}", null, "application/json")
        try {
            val code = conn.responseCode
            if (code == 404) return null
            if (code != 200) throw UpdateException(UpdateLogic.httpErrorText(code))
            return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    /** Описание сборки из ветки; нет ветки или файла — null. */
    private fun fetchManifest(token: String): String? {
        val conn = open("$API/repos/$REPO/contents/${UpdateLogic.MANIFEST}?ref=${UpdateLogic.BRANCH}", token, RAW)
        try {
            val code = conn.responseCode
            if (code == 404) return null
            if (code != 200) throw UpdateException(UpdateLogic.httpErrorText(code))
            return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private suspend fun download(token: String?, release: UpdateLogic.Release, onStatus: (UpdateStatus) -> Unit): File {
        val ctx = currentCoroutineContext()
        val dir = File(app.cacheDir, DIR).apply {
            deleteRecursively()
            mkdirs()
        }
        val part = File(dir, release.assetName + ".part")
        val target = File(dir, release.assetName)

        log("Скачиваю сборку ${release.number} (${release.assetSize / 1024 / 1024} МБ)")
        onStatus(UpdateStatus.Downloading(0))

        // Шаг 1: с токеном на api.github.com — ждём редирект на хранилище
        // Из ветки — Contents API в «сыром» виде (до 100 МБ); из выпуска — вложение
        val direct = release.url
        val first = if (direct != null) open(direct, null, "application/octet-stream")
        else if (token == null) throw UpdateException(UpdateLogic.NO_TOKEN)
        else if (release.path != null) open("$API/repos/$REPO/contents/${release.path}?ref=${UpdateLogic.BRANCH}", token, RAW)
        else open("$API/repos/$REPO/releases/assets/${release.assetId}", token, "application/octet-stream")
        var conn: HttpURLConnection = first
        try {
            var code = first.responseCode
            if (code in 301..303 || code == 307 || code == 308) {
                val next = UpdateLogic.redirectTarget(first.getHeaderField("Location"))
                    ?: throw UpdateException("GitHub вернул непонятный адрес для скачивания")
                first.disconnect()
                // Шаг 2: без заголовка доступа. Адрес подписан, в журнал не пишем
                conn = open(next, null, "application/octet-stream")
                code = conn.responseCode
            }
            if (code != 200) throw UpdateException(UpdateLogic.httpErrorText(code))

            val total = conn.contentLengthLong.takeIf { it > 0 } ?: release.assetSize
            var done = 0L
            var lastPercent = -1
            conn.inputStream.use { input ->
                FileOutputStream(part).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        ctx.ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        val p = UpdateLogic.percent(done, total)
                        if (p != lastPercent) {
                            lastPercent = p
                            onStatus(UpdateStatus.Downloading(p))
                        }
                    }
                }
            }
            if (total > 0 && done != total) {
                log("Скачивание оборвалось: $done из $total байт")
                throw UpdateException("Скачивание оборвалось — нажмите «Обновить приложение» ещё раз.")
            }
        } catch (e: Exception) {
            part.delete()
            throw e
        } finally {
            conn.disconnect()
        }

        if (!part.renameTo(target)) throw UpdateException("Не удалось сохранить скачанный файл")
        log("Скачано ${target.length()} байт")
        return target
    }

    /** Соединение с тайм-аутами; токен — только если передан. */
    private fun open(url: String, token: String?, accept: String): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        // Редирект ведём сами, чтобы не потащить токен на чужой хост
        conn.instanceFollowRedirects = false
        conn.setRequestProperty("Accept", accept)
        conn.setRequestProperty("User-Agent", "Domashka-Updater")
        if (token != null) {
            conn.setRequestProperty("Authorization", "Bearer $token")
            conn.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        }
        return conn
    }

    // ---------- Установка ----------

    fun openInstaller(file: File) {
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        app.startActivity(intent)
    }

    private fun log(text: String) {
        Log.i(TAG, text)
    }

    companion object {
        private const val TAG = "DomashkaUpdate"
        private const val RAW = "application/vnd.github.raw"

        /** Репозиторий с выпусками (закрытый), общий для приложений команды. */
        const val REPO = "webmany1985-a11y/android-team"
        private const val API = "https://api.github.com"
        private const val DIR = "obnovlenie"
    }
}

/**
 * Обновление на уровне процесса: живёт вне активности, поэтому поворот экрана
 * его не прерывает и не сбрасывает ход. Карточка подписывается на [status].
 * Пока обновление идёт, повторный запуск игнорируется.
 */
object UpdateRunner {
    private val _status = MutableStateFlow<UpdateStatus>(UpdateStatus.Idle)
    val status: StateFlow<UpdateStatus> = _status

    /** Видно ли приложение на экране; выставляет активность. */
    @Volatile
    var foreground: Boolean = false

    private val running = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** false — обновление уже идёт, запуск проигнорирован. */
    fun start(context: Context, secure: SecureStore): Boolean {
        if (!running.compareAndSet(false, true)) return false
        _status.value = UpdateStatus.Checking
        val updater = AppUpdater(context, secure)
        scope.launch {
            try {
                updater.run({ _status.value = it }, { foreground })
            } finally {
                running.set(false)
            }
        }
        return true
    }

    fun reset() {
        if (!running.get()) _status.value = UpdateStatus.Idle
    }
}
