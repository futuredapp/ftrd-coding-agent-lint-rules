/*
Publishes detekt.yml as a plain Maven artifact: app.futured.lint:detekt-config:<version>@yml.
Projects resolve it and pass it to detekt before their own config file.
 */
plugins {
    base
    `maven-publish`
}

publishing {
    publications {
        create<MavenPublication>("maven") {
            artifact(layout.projectDirectory.file("detekt.yml")) {
                extension = "yml"
            }
        }
    }
}
