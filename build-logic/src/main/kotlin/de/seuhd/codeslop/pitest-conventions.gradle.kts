package de.seuhd.codeslop

import info.solidsoft.gradle.pitest.PitestPluginExtension
import org.gradle.api.artifacts.VersionCatalogsExtension

// ADR-007 mutation testing with the thresholds that ADR 007 measured
plugins {
    id("info.solidsoft.pitest")
}

val libs = the<VersionCatalogsExtension>().named("libs")
val timeoutMillis = 2000

configure<PitestPluginExtension> {
    pitestVersion.set(libs.findVersion("pitest-tool").get().requiredVersion)
    junit5PluginVersion.set(libs.findVersion("pitest-junit5").get().requiredVersion)
    // ADR-007 the detectors, the escape hatches, the baseline, the mutation adapters, and the Stop guard. The lexers
    // and parsers loop forever under many mutants, which makes a run take an hour.
    targetClasses.set(
        listOf(
            "de.seuhd.codeslop.cli.tests.detectors.*",
            "de.seuhd.codeslop.cli.tests.Allowances*",
            "de.seuhd.codeslop.cli.tests.Baseline",
            "de.seuhd.codeslop.cli.tests.Baseline$*",
            "de.seuhd.codeslop.cli.tests.Phrases*",
            "de.seuhd.codeslop.cli.mutation.*",
            "de.seuhd.codeslop.cli.hook.StopGuard*"
        )
    )
    targetTests.set(listOf("de.seuhd.codeslop.*"))
    excludedTestClasses.set(
        listOf(
            "de.seuhd.codeslop.cli.hook.DispatcherTest",
            "de.seuhd.codeslop.cli.hook.BaselineGuardTest",
            "de.seuhd.codeslop.cli.hook.LauncherTest",
            "de.seuhd.codeslop.cli.CliTest",
            "de.seuhd.codeslop.cli.vendor.VendorTest",
            "de.seuhd.codeslop.cli.tests.ScanTestsCommandTest",
            "de.seuhd.codeslop.cli.catalog.RegistryTest",
            "de.seuhd.codeslop.cli.catalog.VersionTest"
        )
    )
    timeoutConstInMillis.set(timeoutMillis)
    outputFormats.set(listOf("HTML", "XML"))
    timestampedReports.set(false)
    fullMutationMatrix.set(true)
    avoidCallsTo.set(setOf("kotlin.jvm.internal"))
    threads.set(Runtime.getRuntime().availableProcessors())
    mutationThreshold.set(providers.gradleProperty("mutationThreshold").map { it.toInt() }.orElse(0))
    testStrengthThreshold.set(providers.gradleProperty("testStrengthThreshold").map { it.toInt() }.orElse(0))
}
