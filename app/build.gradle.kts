plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "by.semya.domashka"
    compileSdk = 35

    defaultConfig {
        applicationId = "by.semya.domashka"
        minSdk = 26
        // 35, а не 34: на телефоне пользователя (Android 13) разницы нет, а на
        // Android 15 приложение уже готово к принудительному edge-to-edge —
        // MainActivity включает его на всех версиях одинаково.
        targetSdk = 35
        // Номер сборки приходит из GitHub Actions (-PnomerSborki): у каждой
        // следующей сборки он больше, иначе телефон не увидит обновления.
        // Смещение 120: нумерация в этом репозитории начинается с 1, а на
        // телефоне уже стоит сборка 120 — без смещения телефон счёл бы новую
        // версию старее и не поставил бы её.
        val nomerSborki = (project.findProperty("nomerSborki") as String?)?.toInt() ?: 121
        versionCode = nomerSborki
        versionName = "1.$nomerSborki"

        // Адрес раздачи сборок (кнопка «Обновить приложение») не хранится в
        // исходниках: приходит из секрета репозитория, иначе — пусто.
        buildConfigField(
            "String", "UPDATE_BASE",
            "\"${System.getenv("DOMASHKA_UPDATE_BASE") ?: ""}\""
        )

        ndk {
            // Два ABI: старые телефоны 32-битные (сборка 46: без armeabi-v7a
            // приложение на них не ставилось). Библиотека одна и маленькая (~10 КБ)
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    signingConfigs {
        create("release") {
            // Ключ подписи в репозиторий НЕ кладётся: он приходит из секретов GitHub
            // (ANDROID_KEYSTORE_BASE64, ANDROID_KEYSTORE_PASSWORD, ANDROID_KEY_ALIAS).
            // Ключ один и тот же на все сборки — иначе обновление не встанет поверх
            // уже установленного приложения. Ищем его в стандартном для gradle месте:
            // ~/.android/domashka-release.jks (workflow кладёт файл туда).
            val storePath = System.getenv("ANDROID_KEYSTORE_PATH")
                ?: "${System.getProperty("user.home")}/.android/domashka-release.jks"
            val storePass = System.getenv("ANDROID_KEYSTORE_PASSWORD") ?: "android"
            val alias = System.getenv("ANDROID_KEY_ALIAS") ?: "podpis"
            val keyPass = System.getenv("ANDROID_KEY_PASSWORD") ?: storePass
            val keyFile = file(storePath)
            if (keyFile.exists()) {
                storeFile = keyFile
                storePassword = storePass
                keyAlias = alias
                keyPassword = keyPass
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            // Сжатие выключено: kotlinx.serialization и Compose без правил
            // R8 проверять на телефоне нечем, а APK и так мал (см. README)
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    sourceSets {
        // Образцы книг лежат в :core (там их читают тесты разбора) и нужны тестам хранилища
        getByName("test").resources.srcDir("../core/src/test/resources")
    }

    testOptions {
        // Robolectric читает ресурсы и манифест приложения
        unitTests.isIncludeAndroidResources = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(project(":core"))

    // Шифрованные настройки: ключ службы и токен GitHub. Версия alpha —
    // стабильной у библиотеки нет с 2021 года; эта работает в JARVIS
    implementation(libs.androidx.security.crypto)

    // Поворот фото страницы по EXIF (storage/PhotoFiles)
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.webkit)
    implementation(libs.osmdroid.android)

    // Текстовый слой PDF-книг; сканы рисуются PdfRenderer и уходят модели как фото
    // BouncyCastle (подпись и шифрование открытым ключом в PDF) не нужен: он весит ~8 МБ в APK
    implementation(libs.pdfbox.android) {
        exclude(group = "org.bouncycastle")
    }

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
}
