pluginManagement {
    repositories {
        // Stands in for Maven Central, where the released plugin lives. scripts/verify.sh fills it.
        mavenLocal {
            content { includeGroup("app.futured.lint") }
        }
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        // Stands in for Maven Central, where the released rules live. scripts/verify.sh fills it.
        mavenLocal {
            content { includeGroup("app.futured.lint") }
        }
        mavenCentral()
    }
}

rootProject.name = "sample"

include(":app", ":konsistTest")
