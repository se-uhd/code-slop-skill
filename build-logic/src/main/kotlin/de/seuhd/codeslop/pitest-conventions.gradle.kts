package de.seuhd.codeslop

import info.solidsoft.gradle.pitest.PitestPluginExtension
import org.gradle.api.artifacts.VersionCatalogsExtension

// ADR-007 mutation testing with the thresholds that ADR 007 measured
plugins {
    id("info.solidsoft.pitest")
}

val libs = the<VersionCatalogsExtension>().named("libs")
val timeoutMillis = 2000
val slowerByFactor = "1.25"

configure<PitestPluginExtension> {
    pitestVersion.set(libs.findVersion("pitest-tool").get().requiredVersion)
    junit5PluginVersion.set(libs.findVersion("pitest-junit5").get().requiredVersion)
    // ADR-011 every class of the subproject. -PpitTargets=<glob>,<glob> limits a run to some classes, and
    // -PpitExcluded=<glob>,<glob> leaves out the classes of the other runs, so that the jobs of CI split the classes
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
    // ADR-007 the test of the launcher starts a JVM for each case, and the test of the guide compiles its examples with
    // the classpath of Gradle, which the minions of PIT do not have
    excludedTestClasses.set(listOf("de.seuhd.codeslop.cli.hook.LauncherTest", "de.seuhd.codeslop.models.GuideTest"))
    // ADR-007 a mutant that makes a lexer or a parser loop forever counts as killed once its test runs 2 seconds longer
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
    // ADR-011 -PpitHistory=<directory> reads the results of an earlier run from <directory>/<subproject>.bin and writes
    // the new ones there, so that PIT analyzes again only the mutants whose class or covering tests changed
    providers.gradleProperty("pitHistory").orNull?.let { directory ->
        historyInputLocation.set(file("$directory/${project.name}.bin"))
        historyOutputLocation.set(file("$directory/${project.name}.bin"))
    }
}

// ADR-011 after an incremental run, the mutants of the source files that changed since -PpitBase=<rev> meet the
// thresholds on their own, so that a change cannot hide its surviving mutants among the others
tasks.register<PitestChanged>("pitestChanged") {
    description = "Checks the mutants of the source files that changed since -PpitBase against the thresholds."
    base.set(providers.gradleProperty("pitBase"))
    mutations.set(layout.buildDirectory.file("reports/pitest/mutations.xml"))
    sources.set(layout.projectDirectory.dir("src/main/kotlin"))
    mutationThreshold.set(providers.gradleProperty("mutationThreshold").map { it.toInt() }.orElse(0))
    testStrengthThreshold.set(providers.gradleProperty("testStrengthThreshold").map { it.toInt() }.orElse(0))
    mustRunAfter(tasks.named("pitest"))
}
