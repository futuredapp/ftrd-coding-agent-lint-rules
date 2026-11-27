import org.gradle.api.tasks.testing.logging.TestExceptionFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    testImplementation(libs.futured.lint.konsistRules)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
    // Konsist reads source files of other modules. Declare them so the test runs again when they change.
    inputs.files(
        fileTree(rootDir) {
            include("**/*.kt", "**/*.kts")
            exclude("**/build/**", "**/.gradle/**")
        },
    ).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("konsistSources")
    testLogging {
        events("failed")
        exceptionFormat = TestExceptionFormat.FULL
    }
}
