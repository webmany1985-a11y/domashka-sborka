// Чистый Kotlin/JVM: ни одного класса Android. Всё, что можно проверить
// без телефона, живёт здесь и тестируется `gradle :core:test`.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    // api: LessonRecord и запросы к модели — @Serializable/JsonObject видны :app
    api(libs.kotlinx.serialization.json)
    // Mutex и Dispatchers.IO в FileHistoryStore
    implementation(libs.kotlinx.coroutines.core)
    // delay() в повторах обращения к модели (CloudHomeworkAssistant)
    implementation(libs.kotlinx.coroutines.core)

    testImplementation(libs.junit)
}
