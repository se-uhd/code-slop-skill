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

// External: https://github.com/JLLeitschuh/ktlint-gradle/issues/532 the files of the ktlint report hold absolute
// paths, so the cache key includes the checkout path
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

// ADR-006 the comment rules of code-slop-detekt, which config/detekt/detekt.yml enables, also check build-logic
dependencies {
    "detektPlugins"(project(":detekt"))
}

// ADR-002 the subprojects check their own sources, and this task checks build-logic and the Gradle scripts
val detektBuildLogic =
    tasks.register<Detekt>("detektBuildLogic") {
        group = "verification"
        description = "Runs detekt with config/detekt/detekt.yml on build-logic and the Gradle scripts."
        setSource(
            listOf(
                fileTree(repository.dir("build-logic")) {
                    include("**/*.kt", "**/*.kts")
                    exclude("**/build/**", "**/.gradle/**")
                },
                fileTree(repository) {
                    include("*.kts", "cli/*.kts", "pitest-changed-lines-plugin/*.kts")
                }
            )
        )
        config.setFrom(repository.file("config/detekt/detekt.yml"))
        buildUponDefaultConfig.set(true)
    }

// ADR-002 the PMD copy-paste detector on the production code, at the default limit of maven-pmd-plugin (ADR 023)
val cpdClasspath =
    configurations.create("cpd") {
        isCanBeConsumed = false
        // External: https://repo1.maven.org/maven2/net/sourceforge/pmd/pmd-cli/7.30.0/pmd-cli-7.30.0.pom pmd-cli
        // depends on pmd-designer, whose JavaFX libraries CPD does not need
        exclude(group = "net.sourceforge.pmd", module = "pmd-designer")
    }
dependencies {
    cpdClasspath(libs.findLibrary("pmd-cli").get())
    cpdClasspath(libs.findLibrary("pmd-kotlin").get())
}
// External: https://maven.apache.org/plugins/maven-pmd-plugin/cpd-mojo.html#minimumTokens the default of
// minimumTokens, the fewest duplicated tokens that cause a violation
val cpdDefaultTokens = "100"
val cpdTokens = providers.gradleProperty("cpdTokens").orElse(cpdDefaultTokens)
val findDuplicatedCode =
    tasks.register<JavaExec>("findDuplicatedCode") {
        group = "verification"
        description = "Fails when the production code contains a duplicate of at least cpdTokens tokens (PMD CPD)."
        classpath = cpdClasspath
        mainClass.set("net.sourceforge.pmd.cli.PmdCli")
        val sources =
            listOf("cli", "detekt", "pitest-changed-lines-plugin")
                .map { repository.dir("$it/src/main/kotlin").asFile }
                .filter { it.isDirectory }
        args(
            listOf("cpd", "--language", "kotlin", "--minimum-tokens", cpdTokens.get()) +
                sources.flatMap { listOf("--dir", it.path) }
        )
    }

tasks.named("check") {
    dependsOn(detektBuildLogic, findDuplicatedCode)
}
