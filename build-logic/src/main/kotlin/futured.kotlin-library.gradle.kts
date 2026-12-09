import com.vanniktech.maven.publish.JavadocJar
import com.vanniktech.maven.publish.KotlinJvm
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


dependencies {
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.assertj.core)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}

mavenPublishing {
    // Maven Central needs a javadoc jar; the rules are documented in KDoc and the README.
    configure(KotlinJvm(javadocJar = JavadocJar.Empty(), sourcesJar = true))
}
