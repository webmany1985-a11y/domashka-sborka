pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "Domashka"
// :core — чистый Kotlin без Android: сверка чтения, вопросы, запросы к модели,
// история, обновление. Проверяется на JVM за секунды.
// :app — Android: экраны, микрофон, синтез речи, сеть, файлы.
include(":core", ":app")
