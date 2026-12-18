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
    // Only for DecisionComplexMethodCountingTest, which runs detekt's CyclomaticComplexMethod next to our rule.
    // It needs detekt-metrics at runtime, and its POM doesn't say so.
    testImplementation(libs.detekt.rules.complexity)
    testRuntimeOnly(libs.detekt.metrics)
}

mavenPublishing {
    pom {
        licenses {
            // For ReturnCount, copied from detekt, see META-INF/licenses/detekt/LICENSE in the jar. futured.publishing adds MIT.
            license {
                name.set("Apache License, Version 2.0")
                url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                distribution.set("repo")
                comments.set("ReturnCount, copied from detekt and changed")
            }
        }
    }
}

tasks.test {
    val teamConfig = rootDir.resolve("detekt-config/detekt.yml")
    inputs.file(teamConfig).withPathSensitivity(PathSensitivity.NONE)
    systemProperty("teamDetektConfig", teamConfig.path)
}
