// Top-level build file where you can add configuration options common to all sub-projects/modules.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.ksp) apply false
}

val resolvedGroup = providers.gradleProperty("group")
    .orNull
    ?.takeIf { it.isNotBlank() && it != "unspecified" }
    ?: "com.github.abbas-esfandiair.PagingSource"

val resolvedVersion = providers.gradleProperty("version")
    .orNull
    ?.takeIf { it.isNotBlank() && it != "unspecified" }
    ?: "1.0.0"

subprojects {
    if (name.startsWith("windowpaging-")) {
        group = resolvedGroup
        version = resolvedVersion

        pluginManager.withPlugin("maven-publish") {
            extensions.configure<PublishingExtension> {
                publications.withType<MavenPublication>().configureEach {
                    groupId = project.group.toString()
                    version = project.version.toString()
                    pom {
                        name.set(project.name)
                        description.set("High-performance offline-first Window Paging architecture replacing Android PagingSource / Paging3")
                        url.set("https://github.com/abbas-esfandiair/PagingSource")
                        licenses {
                            license {
                                name.set("The Apache License, Version 2.0")
                                url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                            }
                        }
                        scm {
                            url.set("https://github.com/abbas-esfandiair/PagingSource")
                            connection.set("scm:git:git://github.com/abbas-esfandiair/PagingSource.git")
                            developerConnection.set("scm:git:ssh://git@github.com/abbas-esfandiair/PagingSource.git")
                        }
                    }
                }
            }
        }
    }
}
