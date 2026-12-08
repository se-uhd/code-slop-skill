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

repositories {
    // ADR-014 the files of ai-slop-skill at the commit that config/writing-rules.toml pins, which the sync of the
    // writing rules copies and dependency verification checks
    exclusiveContent {
        forRepository {
            ivy {
                name = "aiSlopSkill"
                url = uri("https://raw.githubusercontent.com/se-uhd/ai-slop-skill")
                patternLayout { artifact("[revision]/plugins/ai-slop/shared/[artifact].[ext]") }
                metadataSources { artifact() }
            }
        }
        filter { includeGroup("se-uhd.ai-slop-skill") }
    }
}

// ADR-014 the files of ai-slop-skill that config/writing-rules.toml names, at its pinned commit
val writingRulesConfig = rootProject.layout.projectDirectory.file("config/writing-rules.toml")
val writingRulesText = providers.fileContents(writingRulesConfig).asText
val aiSlopCommit =
    writingRulesText.map { text ->
        Regex("""(?m)^commit = "([0-9a-f]{40})"""").find(text)?.groupValues?.get(1)
            ?: error("config/writing-rules.toml pins no commit")
    }
val aiSlopFiles =
    writingRulesText.map { text ->
        Regex(""""plugins/ai-slop/shared/([a-z-]+)\.md"""").findAll(text).map { it.groupValues[1] }.toSet()
    }
val aiSlop =
    configurations.create("aiSlop") {
        isCanBeConsumed = false
        isTransitive = false
    }

dependencies {
    implementation(libs.snakeyaml)
    aiSlopFiles.get().forEach { aiSlop("se-uhd.ai-slop-skill:$it:${aiSlopCommit.get()}@md") }
}

// ADR-009 the jar holds the Kotlin standard library and snakeyaml under a package of its own. Then `java -jar` needs
// only a JDK, and a consumer cannot get a second snakeyaml on the classpath of the CLI
tasks.shadowJar {
    archiveClassifier.set("")
    manifest {
        attributes("Main-Class" to "de.seuhd.codeslop.cli.MainKt", "Implementation-Version" to project.version)
    }
    relocate("org.yaml.snakeyaml", "de.seuhd.codeslop.shaded.snakeyaml")
    mergeServiceFiles()
    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA", "META-INF/versions/*/module-info.class")
}
// ADR-009 the jar of shadowJar is the only jar, so that the launcher and the release find one file
tasks.jar {
    enabled = false
}

// ADR-004 the jar holds the plugin, with the general rules, the profiles, the skills, and the launchers
val catalogData =
    tasks.register<Sync>("catalogData") {
        from(rootProject.layout.projectDirectory.dir("plugins/code-slop")) {
            into("code-slop")
            exclude(".claude-plugin/**")
        }
        into(layout.buildDirectory.dir("catalog-data"))
    }
sourceSets.main {
    resources.srcDir(catalogData)
}

// External: https://docs.gradle.org/current/userguide/incremental_build.html#sec:task_inputs_outputs the files of the
// checkout outside the sources that the tests read, so that Gradle runs the tests again after a change of one of them
tasks.test {
    val root = rootProject.layout.projectDirectory
    inputs
        .files(
            listOf(
                ".claude-plugin/marketplace.json",
                ".claude/settings.json",
                ".codex/hooks.json",
                ".gitattributes",
                ".pi/extensions/code-slop.ts",
                "config/code-slop.toml",
                "docs/adr/016-adversarial-review-before-a-push.md",
                "docs/design.md",
                "gradle.properties",
                "mise.toml",
                "models/README.md",
                "plugins/code-slop/.claude-plugin/plugin.json",
                "scripts/check-models.sh",
                "scripts/pit-job.sh",
                "scripts/update-consumer.py"
            ).map(root::file)
        ).withPropertyName("checkoutFiles")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    inputs
        .files(
            root.dir(".githooks"),
            root.dir("docs/catalog"),
            root.dir("detekt/src/main/kotlin"),
            root.dir("models/src/main/kotlin"),
            layout.projectDirectory.dir("src/test/tla")
        ).withPropertyName("checkoutFolders")
        .withPathSensitivity(PathSensitivity.RELATIVE)
}

// ADR-005 the tests of this repository pass the test scanner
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

// ADR-002 the Markdown of the repository passes the limits of config/markdown/limits.yml, as in each consumer
val checkMarkdown =
    tasks.register<JavaExec>("checkMarkdown") {
        group = "verification"
        description = "Checks the Markdown files of the repository with code-slop check-markdown."
        classpath = sourceSets.main.get().runtimeClasspath
        mainClass.set("de.seuhd.codeslop.cli.MainKt")
        workingDir = rootProject.projectDir
        args("check-markdown", "--root", rootProject.projectDir.absolutePath)
    }
tasks.named("check") { dependsOn(checkMarkdown) }

// ADR-002 the comments of the repository use none of the words of [vocabulary] in config/code-slop.toml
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

// ADR-014 the messages of the command line pass the writing rules that config/code-slop.toml opts in to
val checkMessages =
    tasks.register<JavaExec>("checkMessages") {
        group = "verification"
        description = "Checks the messages of the code of the repository with code-slop check-messages."
        classpath = sourceSets.main.get().runtimeClasspath
        mainClass.set("de.seuhd.codeslop.cli.MainKt")
        workingDir = rootProject.projectDir
        args("check-messages", "--root", rootProject.projectDir.absolutePath)
    }
tasks.named("check") { dependsOn(checkMessages) }

// ADR-004 the layers of the catalog stay apart, and the generated catalog documents are current
val catalogCheck =
    tasks.register<JavaExec>("catalogCheck") {
        group = "verification"
        description = "Checks the rules, profiles, detectors, and adapters of code-slop against each other."
        classpath = sourceSets.main.get().runtimeClasspath
        mainClass.set("de.seuhd.codeslop.cli.MainKt")
        args("catalog", "--check", "--root", rootProject.projectDir.absolutePath)
    }
tasks.named("check") { dependsOn(catalogCheck) }

tasks.register<JavaExec>("catalogDocs") {
    group = "documentation"
    description = "Writes docs/catalog/ from the rules and the profiles."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("de.seuhd.codeslop.cli.MainKt")
    args("catalog", "--write-docs", "--root", rootProject.projectDir.absolutePath)
}

// ADR-014 the files of ai-slop at their paths in its repository, for the sync of the writing rules and its check
val aiSlopSource =
    tasks.register<Sync>("aiSlopSource") {
        from(aiSlop)
        into(layout.buildDirectory.dir("ai-slop/plugins/ai-slop/shared"))
        rename { name -> name.replace(Regex("-[0-9a-f]{40}\\.md$"), ".md") }
    }

val writingRulesCheck =
    tasks.register<JavaExec>("writingRulesCheck") {
        group = "verification"
        description = "Checks plugins/code-slop/rules/ai-slop/ against the selection of config/writing-rules.toml."
        dependsOn(aiSlopSource)
        classpath = sourceSets.main.get().runtimeClasspath
        mainClass.set("de.seuhd.codeslop.cli.MainKt")
        args(
            "writing-rules",
            "--check",
            "--root",
            rootProject.projectDir.absolutePath,
            "--source",
            layout.buildDirectory
                .dir("ai-slop")
                .get()
                .asFile.absolutePath
        )
    }
tasks.named("check") { dependsOn(writingRulesCheck) }

tasks.register<JavaExec>("syncWritingRules") {
    group = "documentation"
    description = "Writes plugins/code-slop/rules/ai-slop/ from the rules that config/writing-rules.toml selects."
    dependsOn(aiSlopSource)
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("de.seuhd.codeslop.cli.MainKt")
    args(
        "writing-rules",
        "--root",
        rootProject.projectDir.absolutePath,
        "--source",
        layout.buildDirectory
            .dir("ai-slop")
            .get()
            .asFile.absolutePath
    )
}

// ADR-003 TLC checks the models of the Stop hook and of the refusals before a tool call in check
val checkModels =
    tasks.register<Exec>("checkModels") {
        group = "verification"
        description = "Checks the TLA+ models of the Stop hook and of the refusals before a tool call with TLC."
        val root = rootProject.projectDir
        inputs.dir(layout.projectDirectory.dir("src/test/tla"))
        outputs.upToDateWhen { false }
        commandLine("sh", root.resolve("scripts/check-models.sh").absolutePath)
    }
tasks.named("check") { dependsOn(checkModels) }
