/*
Publishes swiftlint.yml as a plain Maven artifact: app.futured.lint:swiftlint-config:<version>@yml.
Projects load it by URL from their .swiftlint.yml:
parent_config: https://repo1.maven.org/maven2/app/futured/lint/swiftlint-config/<version>/swiftlint-config-<version>.yml
 */
plugins {
    base
    id("futured.publishing")
}

description = "Futured team SwiftLint configuration file."

// Maven Central rejects a component without sources and javadoc jars, so publish empty ones.
val emptySourcesJar by tasks.registering(Jar::class) { archiveClassifier.set("sources") }
val emptyJavadocJar by tasks.registering(Jar::class) { archiveClassifier.set("javadoc") }

publishing {
    publications {
        create<MavenPublication>("maven") {
            artifact(layout.projectDirectory.file("swiftlint.yml")) {
                extension = "yml"
            }
            artifact(emptySourcesJar)
            artifact(emptyJavadocJar)
        }
    }
}
