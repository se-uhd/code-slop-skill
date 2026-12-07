package de.seuhd.codeslop

import dev.detekt.gradle.Detekt
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile
import org.jlleitschuh.gradle.ktlint.KtlintExtension
import org.jlleitschuh.gradle.ktlint.tasks.BaseKtLintCheckTask

// ADR-002 the Kotlin compiler, ktlint, detekt, and JaCoCo of every subproject
plugins {
    kotlin("jvm")
    id("org.jlleitschuh.gradle.ktlint")
    id("dev.detekt")
    jacoco
}

repositories {
    mavenCentral()
}

val libs = the<VersionCatalogsExtension>().named("libs")
val javaVersion = libs.findVersion("java").get().requiredVersion
val javaTarget = libs.findVersion("java-target").get().requiredVersion

// ADR-001 the build runs on the JDK of the toolchain and writes class files for the JDK of java-target, which the
// code of a jar may call. The tests run on the toolchain and may use its API.
kotlin {
    jvmToolchain(javaVersion.toInt())
    compilerOptions {
        jvmTarget.set(JvmTarget.fromTarget(javaTarget))
        allWarningsAsErrors.set(true)
    }
}
tasks.named<KotlinCompile>("compileKotlin") {
    compilerOptions.freeCompilerArgs.add("-Xjdk-release=$javaTarget")
}
tasks.withType<JavaCompile>().configureEach {
    options.release.set(javaTarget.toInt())
}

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

detekt {
    buildUponDefaultConfig = true
    parallel = true
    config.from(rootProject.file("config/detekt/detekt.yml"))
}

// ADR-006 the comment rules of code-slop-detekt on the own code, as in coffee-kitty and campus-coffee-consumption
dependencies {
    "detektPlugins"(project(":detekt"))
}

// ADR-002 all rules on the tests as well
tasks.named<Detekt>("detekt") {
    setSource(files("src/main/kotlin", "src/test/kotlin"))
}

// ADR-002 the rules of type-resolution.yml with type resolution, in check as well
val typeResolved = tasks.withType<Detekt>().matching { it.name in setOf("detektMain", "detektTest") }
typeResolved.configureEach {
    config.setFrom(rootProject.file("config/detekt/type-resolution.yml"))
    buildUponDefaultConfig.set(false)
}
tasks.named("check") { dependsOn(typeResolved) }

// ADR-002 detekt reads its friend paths, but no task dependency orders it after the tasks that write them. A jar
// among them is read while it is written, as the jar of shadowJar was. gradle.properties keeps the jars out.
tasks.withType<Detekt>().configureEach {
    val friends = friendPaths
    doFirst {
        val jars = friends.filter { it.extension == "jar" }.files
        check(jars.isEmpty()) {
            "detekt reads these jars as friend paths before the tasks that write them end: $jars. Set " +
                "kotlin.build.archivesTaskOutputAsFriendModule=false in gradle.properties."
        }
    }
}

jacoco {
    toolVersion = libs.findVersion("jacoco").get().requiredVersion
}

// ADR-017 the test classes run in parallel JVMs, one for every second processor, so that a build on a shared machine
// leaves processors to the others. -PtestForks=<n> sets the number. The tasks of the subprojects share one slot, since
// Gradle would run them at the same time.
val testSlot = gradle.sharedServices.registerIfAbsent("testSlot", TestSlot::class) { maxParallelUsages.set(1) }

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    usesService(testSlot)
    maxParallelForks =
        providers
            .gradleProperty("testForks")
            .map { it.toInt() }
            .orElse((Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1))
            .get()
}

// ADR-020 the tests once more, each test class in a JVM of its own, so that a cache of an earlier class cannot hide a
// read. Each JVM writes a recording of JFR with the classes that it loads, the files that it reads, and the processes
// that it starts. The full runs of PIT make the record of the reads from these recordings (scripts/pit-job.sh)
val testSources = the<SourceSetContainer>().named("test")
val recordings = layout.buildDirectory.dir("test-reads")
val recordingSettings = layout.buildDirectory.file("tmp/test-reads.jfc")
tasks.register<Test>("testReads") {
    group = "verification"
    description = "Runs each test class in a JVM of its own and records the files that it reads with JFR."
    testClassesDirs = testSources.get().output.classesDirs
    classpath = testSources.get().runtimeClasspath
    forkEvery = 1
    val folder = recordings.get().asFile
    val settings = recordingSettings.get().asFile
    jvmArgs(
        "-XX:StartFlightRecording:filename=$folder/%p.jfr,settings=$settings,dumponexit=true",
        "-Xlog:jfr+startup=error"
    )
    doNotTrackState("Each run records the reads anew.")
    extensions.configure<JacocoTaskExtension> { isEnabled = false }
    doFirst {
        folder.deleteRecursively()
        folder.mkdirs()
        settings.parentFile.mkdirs()
        settings.writeText(RECORDING_SETTINGS)
    }
}

dependencies {
    "testImplementation"(platform(libs.findLibrary("junit-bom").get()))
    "testImplementation"(libs.findLibrary("junit-jupiter").get())
    "testImplementation"(libs.findLibrary("assertj-core").get())
    "testRuntimeOnly"(libs.findLibrary("junit-platform-launcher").get())
}

tasks.named<JacocoReport>("jacocoTestReport") {
    dependsOn(tasks.named("test"))
    reports {
        xml.required.set(true)
        html.required.set(true)
    }
}

// ADR-007 the check of the coverage minimums of gradle.properties
val coverageCheck =
    tasks.named<JacocoCoverageVerification>("jacocoTestCoverageVerification") {
        dependsOn(tasks.named("test"))
        val lines =
            providers
                .gradleProperty("coverageLines")
                .orElse("0.90")
                .get()
                .toBigDecimal()
        val branches =
            providers
                .gradleProperty("coverageBranches")
                .orElse("0.80")
                .get()
                .toBigDecimal()
        violationRules {
            rule {
                limit {
                    counter = "LINE"
                    minimum = lines
                }
                limit {
                    counter = "BRANCH"
                    minimum = branches
                }
            }
            // ADR-011 a test runs a line of every function, as in Coffee Kitty
            rule {
                element = "METHOD"
                // ADR-011 the methods that Kotlin generates for default arguments, which a full call skips
                excludes = listOf("*lambda*", $$"*$default(*", "*DefaultConstructorMarker*")
                limit {
                    counter = "LINE"
                    value = "COVEREDCOUNT"
                    minimum = "1".toBigDecimal()
                }
            }
        }
    }
tasks.named("check") { dependsOn(coverageCheck) }

// ADR-001 reproducible jars, so that a build of a commit has the checksum of its release
tasks.withType<AbstractArchiveTask>().configureEach {
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}
