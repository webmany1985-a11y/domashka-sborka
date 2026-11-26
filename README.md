# Домашка

Помощник второкласснику (РБ) с домашним заданием по чтению: фото страницы →
текст → чтение вслух со сверкой → отзыв → вопросы голосом с подсказками →
беседа «Спросить» (без решения задания за ребёнка) → история для родителя.

Задача и критерии приёмки: `tasks/2026-10-06-domashka/README.md`.

**Состояние:** каркас (06.10.2026). Собирается, тесты зелёные, приложение
запускается на заглушках; прикладная логика — у исполнителей по контрактам
ниже.

## Сборка

```bash
export ANDROID_HOME=$HOME/android-sdk      # sh tools/ustanovit-sdk.sh
./gradlew :core:test :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease -PnomerSborki=1
```

- `-PnomerSborki=N` → `versionCode = N`, `versionName = 1.N` (без свойства — 1).
  В GitHub Actions N = номер запуска, выпуск `domashka-N`, файл `domashka-N.apk`
  (`.github/workflows/sborka-domashka.yml`).
- Release APK — около 7,6 МБ (сборка 06.10.2026), только `arm64-v8a`.
- **Облачная сессия:** Maven Central отвечает 429 на частые запросы. Помогает
  зеркало Google, подключаемое вне проекта:
  `~/.gradle/init.d/zerkalo-central.gradle.kts` (зеркало
  `https://maven-central.storage-download.googleapis.com/maven2/` первым в
  репозиториях) и для Robolectric —
  `export JAVA_TOOL_OPTIONS="$JAVA_TOOL_OPTIONS -Drobolectric.dependency.repo.url=https://maven-central.storage-download.googleapis.com/maven2"`.
  В GitHub Actions не нужно.

### Подпись

Ключ в репозитории **не хранится**. Выпускную сборку подписывает GitHub
Actions ключом из секрета `DOMASHKA_KLYUCH` (base64 от PKCS12-хранилища,
пароль `android`, алиас `podpis`), передавая его свойствами
`-Pandroid.injected.signing.*`. Секрет заводит сессия Claude Code на
компьютере пользователя (облачная сессия секреты записать не может); файл
хранилища держится у пользователя вне репозитория.

Ключ один на все сборки: другим ключом обновление не встанет поверх
установленного. Без секрета на ветке собирается неподписанный APK (только
проверка сборки), на `main` сборка красная. Debug подписан отладочным
ключом — поверх release не ставится.

## Устройство

### Модули

| Модуль | Что | Почему |
|---|---|---|
| `:core` | Чистый Kotlin/JVM, пакет `by.semya.domashka.core`. Сверка чтения, логика вопросов, запросы к модели (сборка JSON, разбор ответов, промпты), формат истории, настройки, обновление | Проверяется `:core:test` за секунды, без сборки APK и телефона |
| `:app` | Android, пакет `by.semya.domashka`. Экраны, микрофон, синтез речи, сеть (HttpURLConnection), файлы, Keystore | Всё, что требует Android API |

Граница: в `:core` нет ни одного класса Android. Сеть для `:core` —
интерфейс `AiTransport`, реализация `cloud/HttpTransport` в `:app`; в
тестах — подставной транспорт, тело запроса и разбор ответа проверяются на JVM.

### Стек — как у JARVIS, а не по умолчанию из CLAUDE.md

- **Без Hilt** — ручной контейнер `AppContainer` (десяток объектов, граф
  плоский). Hilt добавил бы kapt/ksp, время сборки и вес ради того, что
  укладывается в 40 строк.
- **Без Room** — история занятий в одном JSON-файле `files/history.json`
  (десятки записей в месяц). JARVIS с тем же подходом работает на телефоне
  пользователя. Отвергнуто: Room — схема и миграции ради одного списка.
- **Без OkHttp** — `HttpURLConnection`, как в JARVIS: один POST к модели и
  GitHub API. Разбор JSON — kotlinx.serialization в `:core` (тестируется на JVM).
- Распознавание речи — системный `SpeechRecognizer` (ru-RU / be-BY по языку
  занятия), синтез — `TextToSpeech`. Vosk отвергнут: детскую речь Google
  распознаёт лучше, и модель 32+ МБ.

### Поток данных

UI (Compose) → ViewModel (StateFlow, одно состояние экрана — один класс) →
интерфейсы из `AppContainer`: `HomeworkAssistant`, `HistoryStore`,
`SpeechInput`/`SpeechOutput`, `SettingsStore`. ViewModel не знает о сети,
файлах и Keystore. Экран получает контейнер через `LocalAppContainer` и
создаёт ViewModel `viewModel { XViewModel(container.assistant, …) }`.
Поворот экрана: состояние в ViewModel; результат чтения и вопросов —
неизменяемые классы `ReadingResult`, `QuestionFlowState`.

### Язык — на каждое занятие

Учебники и русские, и белорусские. `core/Language.kt` (`RU`/`BE`, тег
`ru-RU`/`be-BY`): модель определяет язык по фото (`PageContent.language`),
переключатель «Русский / Беларуская» на экране чтения поправляет;
`LessonRecord.language` хранит его. Все методы `HomeworkAssistant`,
`SpeechInput.start`, `SpeechOutput.speak` принимают язык. Голоса или
распознавания для be-BY на телефоне может не быть — `support(language)`
возвращает `LanguageSupport` (TTS: `isLanguageAvailable`; распознавание:
`SpeechRecognizer.checkRecognitionSupport` с API 33, ниже —
`RecognizerIntent.getVoiceDetailsIntent` + `EXTRA_SUPPORTED_LANGUAGES`).
`Settings.defaultLanguage` (RU) — только для «Спросить» без занятия.

### Облачная служба

По умолчанию — **OpenRouter, только бесплатные модели** (указание
пользователя 06.10.2026), протокол OpenAI-совместимый,
`https://openrouter.ai/api/v1`. Две модели: фото страницы —
`google/gemma-4-31b-it:free` (качество чтения кириллицы), остальное —
`google/gemma-4-26b-a4b-it:free` (скорость), запасная — `openrouter/free`
(ввод изображений сверен координатором по `/api/v1/models` 06.10.2026).
Выбираются также aiai.by (OpenAI-совместимый) и Anthropic (Messages API).
Изображение: OpenAI — `image_url` с `data:<mime>;base64,…`; Anthropic — блок
`image`, `source.type = base64`. Наборы — `core/ai/AiPresets.kt`.
Поддержка изображений у aiai.by не проверена (нет ключа).

### Что переживает обновление (решено сейчас)

- **Файл истории** `files/history.json`: `{"version":1,"lessons":[…]}`,
  `core/history/HistoryCodec.kt`. Незнакомые поля пропускаются, новые — только
  со значением по умолчанию; поля `LessonRecord`, `ReadingResult`, `WordMark`,
  `QuestionOutcome` и константы enum не переименовывать. Тест —
  `HistoryCodecTest`.
- **Настройки** — SharedPreferences `domashka`, ключи = имена полей `Settings`.
- **Секреты** — EncryptedSharedPreferences `domashka_secure`, ключи
  `api_key`, `github_token` (`storage/SecureStore.kt`, перенесено из JARVIS и
  упрощено: только шифрованное хранилище, без отката в открытое).
- **Ученики** — `files/pupils.json` (version 1); дневник и история на
  ученика — `diary[-<id>].json`, `history[-<id>].json` (см. «Ученики…»);
  секреты schools.by — `schools_password_<id>`, `schools_token_<id>` в
  `domashka_secure`. id ученика не меняется: из него имена файлов.
- `allowBackup=false`: данные ребёнка и ключ в резервную копию не уходят.

### Манифест

Разрешения: `INTERNET`, `RECORD_AUDIO`, `REQUEST_INSTALL_PACKAGES`. `CAMERA`
**не объявлено**: фото — `ActivityResultContracts.TakePicture` + FileProvider
(`storage/PhotoFiles.kt`, `cache/foto/`); объявленное и не выданное CAMERA
ломает интент камеры. `<queries>`: `android.speech.RecognitionService`,
`android.intent.action.TTS_SERVICE` (developer.android.com,
package-visibility/use-cases), `IMAGE_CAPTURE`. FileProvider
`${applicationId}.files`: `cache/foto/`, `cache/obnovlenie/`.

### Связка с JARVIS (задача 2026-10-11-domashka-dnevnik)

Контракт — `core/diary/Diary.kt` (`DiaryLink`, `DiaryProviderContract`);
JARVIS повторяет его значения у себя (`jarvis/.../core/Homework.kt`,
`DomashkaBridge.kt`), общей библиотеки нет — проекты собираются отдельно.

- **Глубокая ссылка** `domashka://dnevnik[?predmet=math][&proverka=1]` —
  intent-filter VIEW/DEFAULT/BROWSABLE у `.ui.MainActivity`; разбор —
  `DiaryLink.parse` в MainActivity. Тест `DiaryContentProviderTest.deepLinkResolvesToMainActivity`.
- **Поставщик** `storage/DiaryContentProvider.kt`,
  `content://by.semya.domashka.dnevnik/zadaniya`, только чтение
  (insert/update/delete — `UnsupportedOperationException`, `writePermission`
  нет). Строки — `DiaryProviderRows` (чистая функция): день >= сегодня, по
  возрастанию дня. Столбцы: `data` (ISO), `predmet` — название для
  произнесения (`Subject.title`, для OTHER — `subjectName`), `tekst`,
  `provereno` (1/0). Сбой чтения хранилища — `null`, а не пустой курсор.
- **Разрешение** `by.semya.domashka.permission.CHITAT_DNEVNIK`, `normal`:
  ключи подписи JARVIS и «Домашки» разные, `signature` не выдалось бы.
  Normal выдаётся JARVIS при его установке, только если «Домашка» уже стоит;
  иначе — после очередного обновления JARVIS. На этот случай JARVIS читает
  через root (`content query`).

Переименовывать столбцы, authority и параметры ссылки нельзя: установленный
JARVIS перестанет понимать «Домашку».

### Ученики, дневник-неделя, schools.by (задача 2026-10-21-domashka-dva-uchenika)

**Ученики** — `core/pupil/`. `Pupil(id, name, className, schoolsLogin)`,
`PupilStore` (потоки `pupils`, `selected`; add/update/remove/select),
реализация `FilePupilStore` — `files/pupils.json`
(`{"version":1,"selectedId":…,"pupils":[…]}`). Пароль и токен schools.by —
только `PupilSecrets` (реализует `storage/SecureStore`, ключи
`schools_password_<id>`, `schools_token_<id>`); журнал вырезает их буквально
(`AppContainer.journal`). Логин — в профиле: не секрет, его видно в поле.

**Дневник и история — отдельный файл на ученика** (`PupilDataStores`):
первый ученик (`Pupil.FIRST_ID = "1"`) — прежние `diary.json` и
`history.json`, прочие — `diary-<id>.json`, `history-<id>.json`. Перенос при
обновлении: файла учеников нет → создаётся ученик `"1"` с именем из
`Settings.childName` (пусто — «Иван»); его файлы — прежние, ничего не
переписывается, поэтому и потерять при переносе нечего. Тест —
`core/pupil/PupilDataMigrationTest`. Отвергнуто: поле `pupilId` в каждой
записи одного файла — слияние, дубли и все выборки пришлось бы фильтровать
по ученику в уже проверенном коде, и ошибка фильтра смешала бы задания Ивана
и Анны; отдельные файлы делают смешение невозможным по устройству.

Хранилище на файл создаётся один раз за процесс (`PupilDataStores`
кэширует): у каждого свой замок. Экранам контейнер отдаёт
`SelectedPupilDiaryStore` / `SelectedPupilHistoryStore` — дневник и историю
выбранного ученика на момент вызова, поэтому прежние ViewModel не менялись.
Фоновые операции, которые могут пережить переключение ученика (загрузка из
schools.by), берут `pupilData.diary(id)` с явным id. Удаление ученика файлы
не удаляет. `Settings.childName` оставлен как источник переноса; обращение
модели к ребёнку переводится на `pupilStore.selected.value.name`.

**Дневник «как на schools.by»**: в `DiaryEntry`/`DiaryDraft` добавлены
`lessonNumber`, `startTime` («ЧЧ:ММ»), `mark` (строкой: «9», «зач», «н») —
необязательные, старый файл читается (формат остаётся version 1). Запись с
пустым текстом — строка урока без задания (`DiaryEntry.hasHomework`):
показывается в сетке, не проверяется, в JARVIS не отдаётся. Неделя —
`core/diary/DiaryWeek.kt`: `DiaryWeeks.build(entries, день)` → пн–сб
(воскресенье — только если на него есть записи), в дне — по номеру урока,
затем по времени, затем по созданию. Экран только показывает.

**schools.by** — `core/eschools/`. `EschoolsClient` (login → `EschoolsSession`;
`weekLessons(session, день)` → `EschoolsLesson`), транспорт `EschoolsHttp`
(один запрос, перенаправления НЕ выполняются — вход через РИОС идёт цепочкой
302 с куками; ответ отдаёт все заголовки, `location`, `setCookies`),
куки — `EschoolsCookies` у клиента, не у транспорта. Разбор —
`EschoolsParser` по дереву JSON (неизвестные поля, числа строкой, обёртка
`results`), сбой — `EschoolsException(PARSE, rawBody)` для журнала;
`toDrafts` — урок → `DiaryDraft` (предмет — `SubjectNames.match`).
Синхронизация — интерфейс `SchoolsSync.syncWeek(pupilId, день)`. Порядок
входа и поля — из открытого клиента nadaroot/dnevnik (по документации не
сверено, из облака сервер недоступен).

**JARVIS**: поставщик отдаёт задания всех учеников; новые столбцы
`uchenik_id`, `uchenik`, `itog`, `otmetka`, `urok` (`DiaryProviderContract`).
Прежние четыре столбца — на прежних местах.

### Обновление с телефона

`core/update/UpdateLogic.kt` (+ тесты на образцах ответов GitHub),
`update/AppUpdater.kt` + `UpdateRunner`, `ui/UpdateCard.kt` — перенесены из
JARVIS. Выпуски `domashka-N` в `webmany1985-a11y/android-team` (закрытый),
токен GitHub — в настройках родителя (SecureStore). Экран «О приложении»
подключён.

### Раскладка по исполнителям (файлы не пересекаются)

| Зона | Файлы |
|---|---|
| ii-integraciya | `core/…/ai/*` (кодеки `AiProtocolCodec.kt`, `Prompts.kt`, `CloudHomeworkAssistant`), `app/…/cloud/HttpTransport.kt` |
| dannye | `core/…/reading/*`, `lesson/*`, `history/*`, `settings/*`; `app/…/speech/*`, `app/…/storage/*` (кроме готового `SecureStore`) |
| interfeys | `app/…/ui/**` (экраны, навигация, ViewModel, тема) |
| архитектура | `core/Language.kt`, `AppContainer.kt`, `DomashkaApp.kt`, `update/*`, сборка — менять через координатора |

### Версии

Android-часть — как у JARVIS (AGP 8.7.3, Kotlin 2.3.20, Compose BOM
2024.12.01, compileSdk 35, core-ktx 1.13.1, lifecycle 2.8.7, activity-compose
1.9.3, security-crypto 1.1.0-alpha06). Сверено с Maven Central / Google Maven
06.10.2026: kotlinx-serialization-json 1.11.0 (собрана Kotlin 2.3.20),
плагин serialization 2.3.20, navigation-compose 2.8.9 (ветка под compileSdk
35; 2.9+ тянет библиотеки под compileSdk 36), lifecycle-viewmodel-compose
2.8.7, Robolectric 4.14.1, androidx.test:core 1.6.1, JUnit 4.13.2,
kotlinx-coroutines-core 1.10.2 (только тесты `:core`). Gradle 8.14.3.
targetSdk 35: на Android 13 разницы нет, edge-to-edge включён на всех версиях.
