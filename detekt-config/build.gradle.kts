/*
Publishes detekt.yml as a plain Maven artifact: app.futured.lint:detekt-config:<version>@yml.
Projects resolve it and pass it to detekt before their own config file.
 */
plugins {
    base
    id("futured.publishing")
}

description = "Futured team detekt configuration file."

publishing {
    publications {
        create<MavenPublication>("maven") {
            artifact(layout.projectDirectory.file("detekt.yml")) {
                extension = "yml"
            }
        }
    }
}
