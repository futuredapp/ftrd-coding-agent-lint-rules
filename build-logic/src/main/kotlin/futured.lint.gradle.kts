import io.gitlab.arturbosch.detekt.Detekt
import org.gradle.accessors.dm.LibrariesForLibs

/*
Lints this repository with the same strict team configuration it publishes.
Every finding fails the build.
 */
plugins {
    id("org.jlleitschuh.gradle.ktlint")
    id("io.gitlab.arturbosch.detekt")
}

val libs = the<LibrariesForLibs>()

ktlint {
    version.set(libs.versions.ktlint)
    ignoreFailures.set(false)
    outputToConsole.set(true)
}

detekt {
    buildUponDefaultConfig = true
    ignoreFailures = false
    config.setFrom(rootDir.resolve("detekt-config/detekt.yml"))
}

tasks.withType<Detekt>().configureEach {
    reports {
        txt.required.set(true)
        xml.required.set(true)
        html.required.set(false)
        sarif.required.set(false)
        md.required.set(false)
    }
}
