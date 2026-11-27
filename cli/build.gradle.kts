plugins {
    id("de.seuhd.codeslop.kotlin-conventions")
}

base {
    archivesName.set("code-slop-cli")
}

tasks.jar {
    manifest {
        attributes("Main-Class" to "de.seuhd.codeslop.cli.MainKt", "Implementation-Version" to project.version)
    }
    // ADR-001 the jar holds the Kotlin standard library, so that `java -jar` needs only a JDK
    from(configurations.runtimeClasspath.map { classpath -> classpath.map { zipTree(it) } })
    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA", "META-INF/versions/*/module-info.class")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}

// ADR-004 the jar holds the general rules and the profiles under code-slop/
val catalogData =
    tasks.register<Sync>("catalogData") {
        from(rootProject.layout.projectDirectory.dir("rules")) { into("code-slop/rules") }
        from(rootProject.layout.projectDirectory.dir("profiles")) { into("code-slop/profiles") }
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
