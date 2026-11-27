import org.gradle.accessors.dm.LibrariesForLibs
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

/*
A published JVM library.
ktlint and detekt load rule jars on their own Kotlin 2.0 standard library,
so the rules compile against Kotlin 2.0 to stay loadable there.
 */
plugins {
    id("org.jetbrains.kotlin.jvm")
    `java-library`
    id("futured.publishing")
    id("futured.lint")
}

val libs = the<LibrariesForLibs>()

kotlin {
    jvmToolchain(17)
    coreLibrariesVersion = "2.0.21"
    compilerOptions {
        apiVersion.set(KotlinVersion.KOTLIN_2_0)
        languageVersion.set(KotlinVersion.KOTLIN_2_0)
        // Kotlin 2.0 is deprecated on purpose here, see above.
        freeCompilerArgs.add("-Xsuppress-version-warnings")
    }
}

java {
    withSourcesJar()
}

dependencies {
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.assertj.core)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}

publishing {
    publications {
        create<MavenPublication>("maven") {
            from(components["java"])
        }
    }
}
