plugins {
    id("futured.kotlin-library")
}

dependencies {
    // Consumers extend FuturedArchitectureTests, so Konsist and the JUnit annotations are part of the API.
    api(libs.konsist)
    api(platform(libs.junit.bom))
    api(libs.junit.jupiter.api)
}
