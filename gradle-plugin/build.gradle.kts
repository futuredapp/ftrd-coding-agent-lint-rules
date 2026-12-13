import com.vanniktech.maven.publish.GradlePlugin
import com.vanniktech.maven.publish.JavadocJar
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

/*
The Gradle plugin `app.futured.lint`. It applies detekt and ktlint to a module, adds the Futured rules
at the plugin's own version and pins the tool versions, so a project bumps one version to update everything.
 */
plugins {
    id("org.jetbrains.kotlin.jvm")
    `java-gradle-plugin`
    id("futured.publishing")
    id("futured.lint")
}

description = "Gradle plugin that applies the Futured detekt and ktlint setup to a Kotlin module."

kotlin {
    jvmToolchain(17)
    // Gradle 8.14 runs plugins on Kotlin 2.0, so stay compatible with it.
    coreLibrariesVersion = "2.0.21"
    compilerOptions {
        apiVersion.set(KotlinVersion.KOTLIN_2_0)
        languageVersion.set(KotlinVersion.KOTLIN_2_0)
        // Kotlin 2.0 is deprecated on purpose here, see above.
        freeCompilerArgs.add("-Xsuppress-version-warnings")
    }
}

dependencies {
    implementation(libs.gradlePlugin.detekt)
    implementation(libs.gradlePlugin.ktlint)

    testImplementation(gradleTestKit())
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.junit.jupiter.params)
    testImplementation(libs.assertj.core)
    testRuntimeOnly(libs.junit.platform.launcher)
}

gradlePlugin {
    plugins {
        create("futuredLint") {
            id = "app.futured.lint"
            implementationClass = "app.futured.lint.gradle.FuturedLintPlugin"
            displayName = "Futured lint"
            description = project.description
        }
    }
}

// The plugin adds the rule artifacts at its own version and pins ktlint, so it carries those versions inside.
// It also carries the team .editorconfig block and swiftlint.sh, which futuredLintSync writes into the project.
val generateVersions by tasks.registering {
    val teamEditorconfig = rootProject.layout.projectDirectory.file("config/.editorconfig")
    val teamSwiftlintScript = rootProject.layout.projectDirectory.file("swiftlint-config/swiftlint.sh")
    val outputDir = layout.buildDirectory.dir("generated/futured-lint-versions")
    val values = mapOf(
        "group" to project.group.toString(),
        "version" to project.version.toString(),
        "ktlint" to libs.versions.ktlint.get(),
    )
    inputs.properties(values)
    inputs.file(teamEditorconfig)
    inputs.file(teamSwiftlintScript)
    outputs.dir(outputDir)
    doLast {
        val dir = outputDir.get().dir("app/futured/lint/gradle").asFile
        dir.mkdirs()
        dir.resolve("versions.properties")
            .writeText(values.entries.joinToString("\n", postfix = "\n") { "${it.key}=${it.value}" })
        teamEditorconfig.asFile.copyTo(dir.resolve("team.editorconfig"), overwrite = true)
        teamSwiftlintScript.asFile.copyTo(dir.resolve("team-swiftlint.sh"), overwrite = true)
    }
}
sourceSets.main {
    resources.srcDir(generateVersions)
}

tasks.test {
    useJUnitPlatform()
    // The TestKit builds resolve the plugin and the rule artifacts from Maven Local, so publish them first.
    dependsOn(
        ":ktlint-rules:publishToMavenLocal",
        ":detekt-rules:publishToMavenLocal",
        ":detekt-config:publishToMavenLocal",
        "publishToMavenLocal",
    )
    systemProperty("futuredLint.version", project.version.toString())
    systemProperty("futuredLint.teamEditorconfig", rootProject.file("config/.editorconfig").path)
    systemProperty("futuredLint.teamSwiftlintScript", rootProject.file("swiftlint-config/swiftlint.sh").path)
}

mavenPublishing {
    // Maven Central needs a javadoc jar; the plugin is documented in KDoc and the README.
    configure(GradlePlugin(javadocJar = JavadocJar.Empty(), sourcesJar = true))
}
