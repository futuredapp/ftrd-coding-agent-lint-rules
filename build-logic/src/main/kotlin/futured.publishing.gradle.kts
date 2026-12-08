import com.vanniktech.maven.publish.MavenPublishBaseExtension

/*
Shared publishing setup: POM metadata, signing and Maven Central.
Maven Central needs no credentials to read, so client projects and their CI build without a token.

The release workflow passes the credentials as Gradle properties:
mavenCentralUsername, mavenCentralPassword, signingInMemoryKey and signingInMemoryKeyPassword.
Gradle reads them only when a publish task runs, so builds without them still configure.
Without a signing key, publications stay unsigned, which is enough for publishToMavenLocal.
 */
plugins {
    id("com.vanniktech.maven.publish.base")
}

val repoUrl = "https://github.com/futuredapp/ftrd-coding-agent-lint-rules"

extensions.configure<MavenPublishBaseExtension> {
    publishToMavenCentral()
    if (providers.gradleProperty("signingInMemoryKey").isPresent) {
        signAllPublications()
    }
    pom {
        name.set(project.name)
        description.set(provider { project.description ?: "Futured lint rules: ${project.name}" })
        url.set(repoUrl)
        inceptionYear.set("2026")
        licenses {
            license {
                name.set("MIT License")
                url.set("https://opensource.org/licenses/MIT")
                distribution.set("repo")
            }
        }
        developers {
            developer {
                id.set("futured")
                name.set("Futured")
                url.set("https://www.futured.app")
            }
        }
        scm {
            url.set(repoUrl)
            connection.set("scm:git:$repoUrl.git")
            developerConnection.set("scm:git:ssh://git@github.com/futuredapp/ftrd-coding-agent-lint-rules.git")
        }
    }
}
