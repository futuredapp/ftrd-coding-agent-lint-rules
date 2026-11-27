plugins {
    id("futured.kotlin-library")
}

description = "Futured Konsist architecture tests to extend in a test module."

dependencies {
    // Consumers extend FuturedArchitectureTests, so Konsist and the JUnit annotations are part of the API.
    api(libs.konsist)
    api(platform(libs.junit.bom))
    api(libs.junit.jupiter.api)
}
