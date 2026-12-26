package de.seuhd.codeslop

import info.solidsoft.gradle.pitest.PitestPluginExtension
import info.solidsoft.gradle.pitest.PitestTask
import org.gradle.api.artifacts.VersionCatalogsExtension

// ADR-007 mutation testing with the thresholds of gradle.properties
plugins {
    id("info.solidsoft.pitest")
}

val libs = the<VersionCatalogsExtension>().named("libs")
val timeoutMillis = 4000
val slowerByFactor = "3"

// ADR-012 -PpitestLines=<file> keeps only the mutants on the lines that the file lists, with the filter of the
// subproject pitest-changed-lines-plugin (scripts/check-mutation-score.sh). A relative path starts at the root project.
// PIT splits its features at brackets, parentheses, and commas, so the path must not hold them
val rootDirectory = rootProject.layout.projectDirectory.asFile
val pitestLines =
    providers.gradleProperty("pitestLines").map { path ->
        val file = rootDirectory.resolve(path)
        require(file.path.none { it in "[]()," }) {
            "The path of -PpitestLines must not hold [, ], (, ), or a comma: $file"
        }
        file
    }

// ADR-024 -PpitestHistory=<file> keeps the results of a run in the file, and the next run takes the result of each
// mutant that no change can affect from it, with the history of the subproject pitest-changed-lines-plugin.
// -PpitestFingerprint=<hash> names the hash of the files outside the class folders
val pitestHistory = providers.gradleProperty("pitestHistory").map(rootDirectory::resolve)
val historyFeature =
    pitestHistory.zip(providers.gradleProperty("pitestFingerprint").orElse("")) { _, fingerprint ->
        require(fingerprint.matches(Regex("[0-9a-f]+"))) {
            "-PpitestHistory needs -PpitestFingerprint=<hash>, the hexadecimal hash of the files outside the class " +
                "folders"
        }
        "+CHANGEDLINES_HISTORY(fingerprint[$fingerprint])"
    }

configure<PitestPluginExtension> {
    pitestVersion.set(libs.findVersion("pitest-tool").get().requiredVersion)
    junit5PluginVersion.set(libs.findVersion("pitest-junit5").get().requiredVersion)
    // ADR-007 every class of the subproject by default. -PpitestTargets=<glob>,<glob> limits a run to some classes, and
    // -PpitestExcluded=<glob>,<glob> excludes the classes of the other runs, so that the CI jobs split the classes
    targetClasses.set(
        providers
            .gradleProperty("pitestTargets")
            .map { it.split(',') }
            .orElse(listOf("de.seuhd.codeslop.*"))
    )
    excludedClasses.set(
        providers
            .gradleProperty("pitestExcluded")
            .map { it.split(',') }
            .orElse(emptyList())
    )
    targetTests.set(listOf("de.seuhd.codeslop.*"))
    // ADR-007 a test may take 3 times its normal time plus 4 seconds before its mutant counts as timed out. A busy
    // machine slows a test down by less than that, and a lexer or a parser that loops forever still ends
    timeoutConstInMillis.set(timeoutMillis)
    timeoutFactor.set(slowerByFactor.toBigDecimal())
    outputFormats.set(listOf("HTML", "XML"))
    timestampedReports.set(false)
    avoidCallsTo.set(setOf("kotlin.jvm.internal"))
    threads.set(
        providers
            .gradleProperty("pitestThreads")
            .map { it.toInt() }
            .orElse(Runtime.getRuntime().availableProcessors())
    )
    mutationThreshold.set(providers.gradleProperty("mutationThreshold").map { it.toInt() }.orElse(0))
    testStrengthThreshold.set(providers.gradleProperty("testStrengthThreshold").map { it.toInt() }.orElse(0))
    // ADR-012 -PpitestFullMatrix=true runs every covering test of a mutant and lists all killing tests for the summary
    // of `summarize-mutants`. The runs for the thresholds leave it off, because they need only the first killing test
    fullMutationMatrix.set(providers.gradleProperty("pitestFullMatrix").map { it.toBoolean() }.orElse(false))
    features.set(
        pitestLines
            .map { listOf("+CHANGEDLINES(file[$it])") }
            .orElse(emptyList())
            .zip(historyFeature.map { listOf(it) }.orElse(emptyList())) { lines, history -> lines + history }
    )
    historyInputLocation.set(layout.file(pitestHistory))
    historyOutputLocation.set(layout.file(pitestHistory))
    // ADR-012 a change of a comment alone leaves no mutant on the changed lines of a class
    failWhenNoMutations.set(pitestLines.map { false }.orElse(true))
}

dependencies {
    "pitest"(project(":pitest-changed-lines-plugin"))
}

// ADR-012 the file of line ranges is an input, so that Gradle does not take the result of other ranges from its cache
tasks.named<PitestTask>("pitest") {
    inputs.files(pitestLines.map { listOf(it) }.orElse(emptyList())).withPropertyName("pitestLines")
    withoutGitConfiguration()
}

// ADR-007 the two classpaths of the pitest task: PIT and the test runtime. One job of a CI run downloads them, and the
// PIT jobs of the run work offline
tasks.register("downloadPitestDependencies") {
    group = "verification"
    description = "Downloads the classpaths of PIT and of the tests that PIT runs, without running PIT."
    val classpaths = files(configurations.named("pitest"), configurations.named("testRuntimeClasspath"))
    inputs.files(classpaths).withPropertyName("classpaths")
    doLast { logger.lifecycle("{} files on the PIT classpaths", classpaths.files.size) }
}
