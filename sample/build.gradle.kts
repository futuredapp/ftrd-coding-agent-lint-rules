plugins {
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.futured.lint) apply false
}

// The KMP template's task that runs every lint tool, and what its CI runs.
// app.futured.lint fails it while it skips detekt, ktlint or Konsist of a module.
tasks.register("lintCheck") {
    dependsOn(":app:detekt", ":app:ktlintCheck", ":konsistTest:test")
}
