package de.seuhd.codeslop

import dev.detekt.gradle.Detekt
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile
import org.jlleitschuh.gradle.ktlint.KtlintExtension
import org.jlleitschuh.gradle.ktlint.tasks.BaseKtLintCheckTask

// ADR-002 the Kotlin compiler, ktlint, detekt, and JaCoCo for every subproject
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

// ADR-001 the build runs on the toolchain JDK and writes class files for the java-target JDK, whose API the code in a
// jar may call. The tests run on the toolchain and may use its API.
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

detekt {
    buildUponDefaultConfig = true
    parallel = true
    config.from(rootProject.file("config/detekt/detekt.yml"))
}

// ADR-006 the comment rules of code-slop-detekt check this repository too, as in coffee-kitty and
// campus-coffee-consumption
dependencies {
    "detektPlugins"(project(":detekt"))
}

// ADR-002 all rules apply to the tests too
tasks.named<Detekt>("detekt") {
    setSource(files("src/main/kotlin", "src/test/kotlin"))
}

// ADR-002 the rules of type-resolution.yml run with type resolution, also in check
val typeResolved = tasks.withType<Detekt>().matching { it.name in setOf("detektMain", "detektTest") }
typeResolved.configureEach {
    config.setFrom(rootProject.file("config/detekt/type-resolution.yml"))
    buildUponDefaultConfig.set(false)
}
tasks.named("check") { dependsOn(typeResolved) }

// External: https://kotlinlang.org/docs/whatsnew2020.html the Kotlin plugin adds the jar of a subproject to the friend
// paths, and detekt may read them while the jar is written. gradle.properties keeps jars out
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

// ADR-010 the test classes run in parallel JVMs, one per two processors, so that a build on a shared machine leaves
// processors for other work. -PtestForks=<n> sets the number. The test tasks of the subprojects share one slot,
// because Gradle would otherwise run them at the same time.
val testSlot = gradle.sharedServices.registerIfAbsent("testSlot", TestSlot::class) { maxParallelUsages.set(1) }

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    // External: https://docs.junit.org/6.1.3/running-tests/discovery-issues.html fails on a test that never runs
    systemProperty("junit.platform.discovery.issue.severity.critical", "INFO")
    usesService(testSlot)
    maxParallelForks =
        providers
            .gradleProperty("testForks")
            .map { it.toInt() }
            .orElse((Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1))
            .get()
    withoutGitConfiguration()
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

// ADR-007 the coverage check with the minimums in gradle.properties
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
            // ADR-007 the tests must run at least one line of every function, as in Coffee Kitty
            rule {
                element = "METHOD"
                // ADR-007 the methods that Kotlin adds for default arguments, which a call with all arguments skips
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

// ADR-001 reproducible jars, so that building a commit gives the checksum of its release
tasks.withType<AbstractArchiveTask>().configureEach {
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}
