pluginManagement {
    repositories {
        google()
        maven { url = uri("https://mirrors.tencent.com/nexus/repository/maven-public/") }
        maven { url = uri("https://repo1.maven.org/maven2/") }
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        maven { url = uri("https://mirrors.tencent.com/nexus/repository/maven-public/") }
        maven { url = uri("https://repo1.maven.org/maven2/") }
        mavenCentral()
    }
}

rootProject.name = "GitHubUpdateManager"

include(
    ":app",
    ":core:model",
    ":core:network",
    ":core:apk",
    ":core:storage",
    ":core:download",
    ":core:translate",
    ":ui:theme",
    ":feature:home",
    ":feature:detail",
    ":feature:repo",
    ":feature:settings",
    ":plugin:offline-translate",
)
