plugins {
    id("futured.kotlin-library")
}

description = "Futured custom detekt rules."

dependencies {
    compileOnly(libs.detekt.api)

    testImplementation(libs.detekt.api)
    testImplementation(libs.detekt.test)
    testImplementation(libs.detekt.test.assertj)
    // Only for DetektParityTest, which compares our copy of CyclomaticComplexMethod with the original.
    testImplementation(libs.detekt.metrics)
    testImplementation(libs.detekt.rules.complexity)
}
