plugins {
    id("de.seuhd.codeslop.kotlin-conventions")
    alias(libs.plugins.shadow)
    id("de.seuhd.codeslop.pitest-conventions")
}

base {
    archivesName.set("code-slop-cli")
}

dependencies {
    implementation(libs.snakeyaml)
}

// ADR-009 the jar holds the Kotlin standard library and snakeyaml under a package of its own, so that `java -jar` needs
// only a JDK and a consumer cannot get a second snakeyaml on the classpath of the CLI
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

// ADR-003 TLC checks the model of the Stop hook in check
val checkModels =
    tasks.register<Exec>("checkModels") {
        group = "verification"
        description = "Checks the TLA+ model of the Stop hook with TLC."
        val root = rootProject.projectDir
        inputs.dir(layout.projectDirectory.dir("src/test/tla"))
        outputs.upToDateWhen { false }
        commandLine("sh", root.resolve("scripts/check-models.sh").absolutePath)
    }
tasks.named("check") { dependsOn(checkModels) }
