package de.seuhd.codeslop

import dev.detekt.gradle.Detekt
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.jlleitschuh.gradle.ktlint.KtlintExtension

plugins {
    base
    id("org.jlleitschuh.gradle.ktlint")
    id("dev.detekt")
}

val libs = the<VersionCatalogsExtension>().named("libs")
val repository = layout.projectDirectory

configure<KtlintExtension> {
    version.set(libs.findVersion("ktlint-tool").get().requiredVersion)
}

// ADR-002 ktlint and detekt run on their own Kotlin compilers
configurations.matching { it.name.startsWith("ktlint") }.configureEach {
    resolutionStrategy.eachDependency {
        if (requested.group == "org.jetbrains.kotlin") {
            useVersion(libs.findVersion("ktlint-kotlin").get().requiredVersion)
        }
    }
}
configurations.matching { it.name.startsWith("detekt") }.configureEach {
    resolutionStrategy.eachDependency {
        if (requested.group == "org.jetbrains.kotlin") {
            useVersion(libs.findVersion("detekt-kotlin").get().requiredVersion)
        }
    }
}

// ADR-002 the subprojects check their own sources, and this task checks build-logic and the Gradle scripts
val detektBuildLogic =
    tasks.register<Detekt>("detektBuildLogic") {
        group = "verification"
        description = "Applies detekt with config/detekt/detekt.yml to build-logic and the Gradle scripts."
        setSource(
            listOf(
                fileTree(repository.dir("build-logic")) {
                    include("**/*.kt", "**/*.kts")
                    exclude("**/build/**", "**/.gradle/**")
                },
                fileTree(repository) { include("*.kts", "cli/*.kts", "models/*.kts") }
            )
        )
        config.setFrom(repository.file("config/detekt/detekt.yml"))
        buildUponDefaultConfig.set(true)
    }

tasks.named("check") {
}
