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
        // The Gradle plugin builds against ktlint-gradle, which is published only to the Gradle Plugin Portal.
        gradlePluginPortal {
            content { includeGroup("org.jlleitschuh.gradle") }
        }
    }
}

rootProject.name = "ftrd-coding-agent-lint-rules"

include(
    ":ktlint-rules",
    ":detekt-rules",
    ":detekt-config",
    ":swiftlint-config",
    ":konsist-rules",
    ":gradle-plugin",
)
