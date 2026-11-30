package de.seuhd.codeslop

import dev.detekt.gradle.Detekt
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.jlleitschuh.gradle.ktlint.KtlintExtension
import org.jlleitschuh.gradle.ktlint.tasks.BaseKtLintCheckTask

plugins {
    base
    id("org.jlleitschuh.gradle.ktlint")
    id("dev.detekt")
}

repositories {
    mavenCentral()
}

val libs = the<VersionCatalogsExtension>().named("libs")
val repository = layout.projectDirectory

configure<KtlintExtension> {
    version.set(libs.findVersion("ktlint-tool").get().requiredVersion)
}

// ADR-002 the result of ktlint names each file by its absolute path, so its cache key holds the checkout as well
tasks.withType<BaseKtLintCheckTask>().configureEach {
    inputs.property("checkout", layout.projectDirectory.asFile.absolutePath)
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

// ADR-006 the comment rules of code-slop-detekt, which config/detekt/detekt.yml activates, for build-logic as well
dependencies {
    "detektPlugins"(project(":detekt"))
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

// ADR-007 the copy-paste detector of PMD over the production code, with the limit that ADR 007 measured
val cpdClasspath = configurations.create("cpd") { isCanBeConsumed = false }
dependencies {
    cpdClasspath(libs.findLibrary("pmd-cli").get())
    cpdClasspath(libs.findLibrary("pmd-kotlin").get())
}
val cpdTokens = providers.gradleProperty("cpdTokens").orElse("45")
val cpd =
    tasks.register<JavaExec>("cpd") {
        group = "verification"
        description = "Fails when the production code contains a duplicate of at least cpdTokens tokens (PMD CPD)."
        classpath = cpdClasspath
        mainClass.set("net.sourceforge.pmd.cli.PmdCli")
        val sources =
            listOf("cli", "models", "detekt")
                .map { repository.dir("$it/src/main/kotlin").asFile }
                .filter { it.isDirectory }
        args(
            listOf("cpd", "--language", "kotlin", "--minimum-tokens", cpdTokens.get()) +
                sources.flatMap { listOf("--dir", it.path) }
        )
    }

tasks.named("check") {
    dependsOn(detektBuildLogic, cpd)
}
