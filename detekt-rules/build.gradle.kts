plugins {
    id("futured.kotlin-library")
}

description = "Futured custom detekt rules."

dependencies {
    compileOnly(libs.detekt.api)
    compileOnly(libs.detekt.psi.utils)

    testImplementation(libs.detekt.api)
    testRuntimeOnly(libs.detekt.psi.utils)
    // Parses the shipped config.yml.
    testImplementation(libs.detekt.core)
    testImplementation(libs.detekt.test)
    testImplementation(libs.detekt.test.assertj)
}

mavenPublishing {
    pom {
        licenses {
            // For the files copied from detekt, see META-INF/licenses/detekt/LICENSE in the jar. futured.publishing adds MIT.
            license {
                name.set("Apache License, Version 2.0")
                url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                distribution.set("repo")
                comments.set("ReturnCount and GuardClauses, copied from detekt")
            }
        }
    }
}

tasks.test {
    val teamConfig = rootDir.resolve("detekt-config/detekt.yml")
    inputs.file(teamConfig).withPathSensitivity(PathSensitivity.NONE)
    systemProperty("teamDetektConfig", teamConfig.path)
}
