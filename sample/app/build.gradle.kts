plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.ktlint)
    alias(libs.plugins.detekt)
}

kotlin {
    jvmToolchain(17)
}

val futuredDetektConfig by configurations.creating {
    isCanBeConsumed = false
}

dependencies {
    ktlintRuleset(libs.futured.lint.ktlintRules)
    detektPlugins(libs.futured.lint.detektRules)
    futuredDetektConfig(variantOf(libs.futured.lint.detektConfig) { artifactType("yml") })
}

ktlint {
    version.set(libs.versions.ktlint)
    ignoreFailures.set(false)
    outputToConsole.set(true)
}

detekt {
    buildUponDefaultConfig.set(true)
    ignoreFailures.set(false)
    // Team config first, project config second: keys in the project file win.
    config.setFrom(futuredDetektConfig, rootDir.resolve("config/detekt.yml"))
}
