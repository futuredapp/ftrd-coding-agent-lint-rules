import dev.detekt.gradle.Detekt
import org.gradle.accessors.dm.LibrariesForLibs

/*
Lints this repository with the same strict team configuration it publishes.
Every finding fails the build.
 */
plugins {
    id("org.jlleitschuh.gradle.ktlint")
    id("dev.detekt")
}

val libs = the<LibrariesForLibs>()

ktlint {
    version.set(libs.versions.ktlint)
    ignoreFailures.set(false)
    outputToConsole.set(true)
}

detekt {
    buildUponDefaultConfig.set(true)
    ignoreFailures.set(false)
    config.setFrom(rootDir.resolve("detekt-config/detekt.yml"))
}

tasks.withType<Detekt>().configureEach {
    reports {
        checkstyle.required.set(true)
        html.required.set(false)
        sarif.required.set(false)
        markdown.required.set(false)
    }
}

dependencies {
    // The Futured rules of this repository, so it passes them too.
    "detektPlugins"(project(":detekt-rules"))
}
