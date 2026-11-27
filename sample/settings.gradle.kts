pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        // Stands in for the real Maven repository until the rules are published. scripts/verify.sh fills it.
        mavenLocal {
            content { includeGroup("app.futured.lint") }
        }
        mavenCentral()
    }
}

rootProject.name = "sample"

include(":app", ":konsistTest")
