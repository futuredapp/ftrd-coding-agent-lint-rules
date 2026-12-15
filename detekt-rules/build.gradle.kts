plugins {
    id("futured.kotlin-library")
}

description = "Futured custom detekt rules."

dependencies {
    compileOnly(libs.detekt.api)

    testImplementation(libs.detekt.api)
    testImplementation(libs.detekt.test)
    testImplementation(libs.detekt.test.assertj)
    // Only for DecisionComplexMethodCountingTest, which runs detekt's CyclomaticComplexMethod next to our rule.
    // It needs detekt-metrics at runtime, and its POM doesn't say so.
    testImplementation(libs.detekt.rules.complexity)
    testRuntimeOnly(libs.detekt.metrics)
}
