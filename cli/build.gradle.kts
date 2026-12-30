import de.seuhd.codeslop.InstallJar
import org.jetbrains.kotlin.gradle.dsl.JvmDefaultMode

plugins {
    id("de.seuhd.codeslop.kotlin-conventions")
    alias(libs.plugins.shadow)
    id("de.seuhd.codeslop.pitest-conventions")
}

base {
    archivesName.set("code-slop-cli")
}

kotlin {
    compilerOptions {
        jvmDefault.set(JvmDefaultMode.NO_COMPATIBILITY)
    }
}

dependencies {
    implementation(libs.commonmark)
    implementation(libs.tomlj)
    implementation(libs.jackson.core)
    testImplementation(libs.snakeyaml)
}

// ADR-001 the jar contains the Kotlin standard library, so `java -jar` needs only a JDK
// ADR-030 the jar contains commonmark-java in a package of its own, with its license
// ADR-033 the same holds for tomlj and Jackson, with the Apache license of both and the notice of each
tasks.shadowJar {
    archiveClassifier.set("")
    manifest {
        attributes("Main-Class" to "de.seuhd.codeslop.cli.MainKt", "Implementation-Version" to project.version)
    }
    relocate("org.commonmark", "de.seuhd.codeslop.shaded.commonmark")
    relocate("org.tomlj", "de.seuhd.codeslop.shaded.tomlj")
    relocate("com.fasterxml.jackson.core", "de.seuhd.codeslop.shaded.jackson.core")
    filesMatching("META-INF/LICENSE.txt") { path = "META-INF/LICENSE-commonmark-java.txt" }
    filesMatching("META-INF/LICENSE") { path = "META-INF/LICENSE-Apache-2.0.txt" }
    filesMatching("META-INF/NOTICE") { path = "META-INF/NOTICE-jackson-core.txt" }
    mergeServiceFiles()
    exclude(
        "META-INF/*.SF",
        "META-INF/*.DSA",
        "META-INF/*.RSA",
        "module-info.class",
        "META-INF/versions/*/module-info.class"
    )
    destinationDirectory.set(layout.buildDirectory.dir("shadow"))
    finalizedBy("installJar")
}
// ADR-001 shadowJar builds the only jar, so that the wrapper script and the release find exactly one file
tasks.jar {
    enabled = false
}
tasks.register<InstallJar>("installJar") {
    description =
        "Copies the jar of shadowJar into build/libs in one step and deletes the jars of other versions there."
    jar.set(tasks.shadowJar.flatMap { it.archiveFile })
    target.set(layout.buildDirectory.dir("libs").zip(tasks.shadowJar.flatMap { it.archiveFileName }, Directory::file))
    prefix.set(base.archivesName)
}

// ADR-004 the jar contains plugins/code-slop with the general rules, the profiles, the skills, and the wrapper script
val syncPluginFiles =
    tasks.register<Sync>("syncPluginFiles") {
        from(rootProject.layout.projectDirectory.dir("plugins/code-slop")) {
            into("code-slop")
            exclude(".claude-plugin/**")
        }
        into(layout.buildDirectory.dir("catalog-data"))
    }
sourceSets.main {
    resources.srcDir(syncPluginFiles)
}

// External: https://docs.gradle.org/current/userguide/incremental_build.html#sec:task_inputs_outputs The tests read
// these files outside the sources, so Gradle has to run the tests again when one of them changes
tasks.test {
    val root = rootProject.layout.projectDirectory
    inputs
        .files(
            listOf(
                ".ai-slop/check_commit_format.py",
                ".ai-slop/commit-format.json",
                ".claude-plugin/marketplace.json",
                ".claude/settings.json",
                ".codex/hooks.json",
                ".config/code-slop/mise.toml",
                ".gitattributes",
                ".github/workflows/report-outdated-version-pins.yml",
                ".vale.ini",
                "AGENTS.md",
                "CHANGELOG.md",
                "CLAUDE.md",
                "README.md",
                "cli/build.gradle.kts",
                "config/code-slop.toml",
                "docs/consumers/install.md",
                "gradle.properties",
                "mise.toml",
                "plugins/code-slop/.claude-plugin/plugin.json",
                "scripts/check-action-commit-pins.sh",
                "scripts/check-dependency-verification.sh",
                "scripts/check-detekt-kotlin-version.sh",
                "scripts/check-java-versions.sh",
                "scripts/check-models.sh",
                "scripts/check-mutation-score.sh",
                "scripts/check-qodana-linter-version.sh",
                "scripts/check-tool-version-pins.sh",
                "scripts/lint-markdown-files.sh",
                "scripts/run-pitest-job.sh",
                "scripts/update-consumer.py"
            ).map(root::file)
        ).withPropertyName("checkoutFiles")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    inputs
        .files(
            root.dir(".githooks"),
            root.dir("docs/catalog"),
            root.dir("detekt/src/main/kotlin"),
            root.dir("plugins/code-slop/vale"),
            layout.projectDirectory.dir("src/main/kotlin"),
            layout.projectDirectory.dir("src/test/tla")
        ).withPropertyName("checkoutFolders")
        .withPathSensitivity(PathSensitivity.RELATIVE)
}

// ADR-005 the tests in this repository must pass scan-tests
val scanTests =
    tasks.register<JavaExec>("scanTests") {
        group = "verification"
        description = "Scans the tests of the repository with code-slop scan-tests."
        classpath = sourceSets.main.get().runtimeClasspath
        mainClass.set("de.seuhd.codeslop.cli.MainKt")
        workingDir = rootProject.projectDir
        args("scan-tests", "--root", rootProject.projectDir.absolutePath)
    }
tasks.named("check") { dependsOn(scanTests) }

// ADR-021 keep-a-changelog and architecture-decision-record are enabled by default, here as in each consumer
val checkMarkdown =
    tasks.register<JavaExec>("checkMarkdown") {
        group = "verification"
        description = "Checks the changelog and the decision records of the repository with code-slop check-markdown."
        classpath = sourceSets.main.get().runtimeClasspath
        mainClass.set("de.seuhd.codeslop.cli.MainKt")
        workingDir = rootProject.projectDir
        args("check-markdown", "--root", rootProject.projectDir.absolutePath)
    }
tasks.named("check") { dependsOn(checkMarkdown) }

// ADR-002 the lines of the comments, as of the code, have at most 120 characters
val checkComments =
    tasks.register<JavaExec>("checkComments") {
        group = "verification"
        description = "Checks the comments of the repository with code-slop check-comments."
        classpath = sourceSets.main.get().runtimeClasspath
        mainClass.set("de.seuhd.codeslop.cli.MainKt")
        workingDir = rootProject.projectDir
        args("check-comments", "--root", rootProject.projectDir.absolutePath)
    }
tasks.named("check") { dependsOn(checkComments) }

// ADR-004 CatalogCheckoutTest checks the layers of the rule sets in this checkout and compares docs/catalog/ with what
// this task writes
tasks.register<JavaExec>("writeCatalogDocuments") {
    group = "documentation"
    description = "Writes docs/catalog/ from the rules and the profiles."
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("de.seuhd.codeslop.cli.catalog.WriteCatalogDocumentsKt")
    args(rootProject.projectDir.absolutePath)
}

// ADR-003 check runs TLC on CheckChangedFiles.tla, the TLA+ model of the blocks at the end of a turn
val checkModels =
    tasks.register<Exec>("checkModels") {
        group = "verification"
        description = "Checks CheckChangedFiles.tla, the TLA+ model of the blocks at the end of a turn, with TLC."
        val root = rootProject.projectDir
        inputs.dir(layout.projectDirectory.dir("src/test/tla"))
        outputs.upToDateWhen { false }
        commandLine("sh", root.resolve("scripts/check-models.sh").absolutePath)
    }
tasks.named("check") { dependsOn(checkModels) }

val lintMarkdownFiles =
    tasks.register<Exec>("lintMarkdownFiles") {
        group = "verification"
        description = "Checks the Markdown files of the repository with markdownlint-cli2 and the word limits of Vale."
        val root = rootProject.projectDir
        outputs.upToDateWhen { false }
        commandLine("sh", root.resolve("scripts/lint-markdown-files.sh").absolutePath)
    }
tasks.named("check") { dependsOn(lintMarkdownFiles) }
