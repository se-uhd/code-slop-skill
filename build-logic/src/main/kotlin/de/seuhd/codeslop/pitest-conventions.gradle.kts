package de.seuhd.codeslop

import info.solidsoft.gradle.pitest.PitestPluginExtension
import info.solidsoft.gradle.pitest.PitestTask
import org.gradle.api.artifacts.VersionCatalogsExtension

// ADR-011 mutation testing with the thresholds of gradle.properties
plugins {
    id("info.solidsoft.pitest")
}

val libs = the<VersionCatalogsExtension>().named("libs")
val timeoutMillis = 4000
val slowerByFactor = "3"

// ADR-021 -PpitLines=<file> keeps only the mutants on the lines that the file lists, with the filter of the subproject
// pit-lines (scripts/pit-lines.sh). A relative path starts at the root project. PIT splits its features at brackets,
// parentheses, and commas, so the path must not hold them
val rootDirectory = rootProject.layout.projectDirectory.asFile
val pitLines =
    providers.gradleProperty("pitLines").map { path ->
        val file = rootDirectory.resolve(path)
        require(file.path.none { it in "[]()," }) {
            "The path of -PpitLines must not hold [, ], (, ), or a comma: $file"
        }
        file
    }

configure<PitestPluginExtension> {
    pitestVersion.set(libs.findVersion("pitest-tool").get().requiredVersion)
    junit5PluginVersion.set(libs.findVersion("pitest-junit5").get().requiredVersion)
    // ADR-011 every class of the subproject by default. -PpitTargets=<glob>,<glob> limits a run to some classes, and
    // -PpitExcluded=<glob>,<glob> excludes the classes of the other runs, so that the CI jobs split the classes
    targetClasses.set(
        providers
            .gradleProperty("pitTargets")
            .map { it.split(',') }
            .orElse(listOf("de.seuhd.codeslop.*"))
    )
    excludedClasses.set(
        providers
            .gradleProperty("pitExcluded")
            .map { it.split(',') }
            .orElse(emptyList())
    )
    targetTests.set(listOf("de.seuhd.codeslop.*"))
    // ADR-007 LauncherTest starts a JVM for each case, and GuideTest compiles its examples with the Gradle classpath,
    // which the PIT minions do not have
    excludedTestClasses.set(listOf("de.seuhd.codeslop.cli.hook.LauncherTest", "de.seuhd.codeslop.models.GuideTest"))
    // ADR-011 a test may take 3 times its normal time plus 4 seconds before its mutant counts as timed out. A busy
    // machine slows a test down by less than that, and a lexer or a parser that loops forever still ends (ADR 007)
    timeoutConstInMillis.set(timeoutMillis)
    timeoutFactor.set(slowerByFactor.toBigDecimal())
    outputFormats.set(listOf("HTML", "XML"))
    timestampedReports.set(false)
    avoidCallsTo.set(setOf("kotlin.jvm.internal"))
    threads.set(
        providers
            .gradleProperty("pitThreads")
            .map { it.toInt() }
            .orElse(Runtime.getRuntime().availableProcessors())
    )
    mutationThreshold.set(providers.gradleProperty("mutationThreshold").map { it.toInt() }.orElse(0))
    testStrengthThreshold.set(providers.gradleProperty("testStrengthThreshold").map { it.toInt() }.orElse(0))
    // ADR-021 -PpitFullMatrix=true runs every covering test of a mutant and lists all killing tests for the summary of
    // `code-slop mutation`. The runs for the thresholds leave it off, because they need only the first killing test
    fullMutationMatrix.set(providers.gradleProperty("pitFullMatrix").map { it.toBoolean() }.orElse(false))
    features.set(pitLines.map { listOf("+CHANGEDLINES(file[$it])") }.orElse(emptyList()))
    // ADR-021 a change of a comment alone leaves no mutant on the changed lines of a class
    failWhenNoMutations.set(pitLines.map { false }.orElse(true))
}

dependencies {
    "pitest"(project(":pit-lines"))
}

// ADR-021 the file of line ranges is an input, so that Gradle does not take the result of other ranges from its cache
tasks.named<PitestTask>("pitest") {
    inputs.files(pitLines.map { listOf(it) }.orElse(emptyList())).withPropertyName("pitLines")
}

// ADR-011 the two classpaths of the pitest task: PIT and the test runtime. One job of a CI run downloads them, and the
// PIT jobs of the run work offline
tasks.register("downloadPitDependencies") {
    group = "verification"
    description = "Downloads the classpaths of PIT and of the tests that PIT runs, without running PIT."
    val classpaths = files(configurations.named("pitest"), configurations.named("testRuntimeClasspath"))
    inputs.files(classpaths).withPropertyName("classpaths")
    doLast { logger.lifecycle("{} files on the PIT classpaths", classpaths.files.size) }
}
