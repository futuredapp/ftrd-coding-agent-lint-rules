plugins {
    alias(libs.plugins.kotlin.jvm)
    // detekt and ktlint with the Futured rules and team config. Project changes go to config/lint-overrides.yml.
    alias(libs.plugins.futured.lint)
}

kotlin {
    jvmToolchain(17)
}
