/*
Shared publishing setup: POM metadata and the GitHub Packages repository.
Credentials are the GitHubPackagesUsername and GitHubPackagesPassword Gradle properties,
for example ORG_GRADLE_PROJECT_GitHubPackagesPassword in CI.
Gradle reads them only when a publish task runs, so builds without them still configure,
and they never enter the configuration cache.
 */
plugins {
    `maven-publish`
}

val repoUrl = "https://github.com/futuredapp/ftrd-coding-agent-lint-rules"

publishing {
    publications.withType<MavenPublication>().configureEach {
        pom {
            name.set(project.name)
            description.set(provider { project.description ?: "Futured lint rules: ${project.name}" })
            url.set(repoUrl)
            scm {
                url.set(repoUrl)
                connection.set("scm:git:$repoUrl.git")
                developerConnection.set("scm:git:ssh://git@github.com/futuredapp/ftrd-coding-agent-lint-rules.git")
            }
        }
    }
    repositories {
        maven {
            name = "GitHubPackages"
            url = uri("https://maven.pkg.github.com/futuredapp/ftrd-coding-agent-lint-rules")
            // Reads the GitHubPackagesUsername and GitHubPackagesPassword Gradle properties when a publish task runs.
            credentials(PasswordCredentials::class)
        }
    }
}
