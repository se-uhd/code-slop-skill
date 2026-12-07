package de.seuhd.codeslop

import info.solidsoft.gradle.pitest.PitestPluginExtension
import org.gradle.api.artifacts.VersionCatalogsExtension

// ADR-011 mutation testing with the thresholds of gradle.properties
plugins {
    id("info.solidsoft.pitest")
}

val libs = the<VersionCatalogsExtension>().named("libs")
val timeoutMillis = 4000
val slowerByFactor = "3"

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
    // ADR-020 every test, or -PpitTests=<class>,<class> for the test classes that can cover the classes of a change
    targetTests.set(
        providers
            .gradleProperty("pitTests")
            .map { it.split(',') }
            .orElse(listOf("de.seuhd.codeslop.*"))
    )
    // ADR-007 the test of the launcher starts a JVM for each case, and the test of the guide compiles its examples with
    // the classpath of Gradle, which the minions of PIT do not have
    excludedTestClasses.set(listOf("de.seuhd.codeslop.cli.hook.LauncherTest", "de.seuhd.codeslop.models.GuideTest"))
    // ADR-011 a test may take 3 times its normal time plus 4 seconds before its mutant counts as timed out. A busy
    // machine slows a test down by less, and a lexer or a parser that loops forever still ends (ADR 007)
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
    // ADR-011 -PpitFullMatrix=true runs every covering test of a mutant and lists all killing tests for the summary of
    // `code-slop mutation`. The runs of CI leave it out, because the choice of the classes of a change needs only the
    // first killing test of each mutant (docs/mutation-testing.md)
    fullMutationMatrix.set(providers.gradleProperty("pitFullMatrix").map { it.toBoolean() }.orElse(false))
}

// ADR-011 the two classpaths of the task pitest, PIT and the runtime of the tests. One job of a CI run downloads them,
// and its jobs of PIT run offline
tasks.register("downloadPitDependencies") {
    group = "verification"
    description = "Downloads the classpaths of PIT and of the tests that PIT runs, without a run of PIT."
    val classpaths = files(configurations.named("pitest"), configurations.named("testRuntimeClasspath"))
    inputs.files(classpaths).withPropertyName("classpaths")
    doLast { logger.lifecycle("{} files on the classpaths of PIT", classpaths.files.size) }
}
