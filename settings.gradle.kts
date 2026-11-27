pluginManagement {
    includeBuild("build-logic")
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        mavenCentral()
    }
}

rootProject.name = "ftrd-coding-agent-lint-rules"

include(
    ":ktlint-rules",
    ":detekt-rules",
    ":detekt-config",
    ":konsist-rules",
)
