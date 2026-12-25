plugins {
    id("futured.kotlin-library")
}

description = "Futured custom ktlint rules."

dependencies {
    compileOnly(libs.ktlint.cli.ruleset.core)
    compileOnly(libs.ktlint.rule.engine.core)

    testImplementation(libs.ktlint.cli.ruleset.core)
    testImplementation(libs.ktlint.ruleset.standard)
    testImplementation(libs.ktlint.test)
    testRuntimeOnly(libs.slf4j.simple)
}
