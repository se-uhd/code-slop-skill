plugins {
    id("de.seuhd.codeslop.kotlin-conventions")
    id("de.seuhd.codeslop.pitest-conventions")
}

base {
    archivesName.set("code-slop-models")
}

// ADR-008 the jar contains no dependency, so a repository declares PlantUML, the Alloy Analyzer, and kotlin-stdlib
dependencies {
    compileOnly(libs.plantuml.mit)
    compileOnly(libs.alloy.core)

    testImplementation(libs.plantuml.mit)
    testImplementation(libs.alloy.core)
    testImplementation(libs.kotlin.compiler.embeddable)
    testImplementation(libs.kotlin.reflect)
    testRuntimeOnly(libs.slf4j.nop)
}

val guide = rootProject.file("docs/models/jvm.md")

// ADR-018 the task testReads runs the tests with the same flags and properties as the task test
tasks.withType<Test>().configureEach {
    // External: https://openjdk.org/jeps/498 JDK 25 warns when the Kotlin compiler of GuideTest calls
    // sun.misc.Unsafe, and a forked test JVM does not inherit the flags of the Gradle daemon.
    jvmArgs("-Djava.awt.headless=true", "--sun-misc-unsafe-memory-access=allow", "--enable-native-access=ALL-UNNAMED")
    systemProperty("guide", guide.absolutePath)
}

tasks.test {
    inputs.file(rootProject.file("mise.toml"))
    inputs.file(guide)
}

tasks.jar {
    manifest {
        attributes("Implementation-Version" to project.version)
    }
}

// ADR-008 a repository tests a build before its release with build/release as its Ivy repository
tasks.register<Copy>("localRelease") {
    group = "distribution"
    description = "Copies the jar to build/release/<version>/ of the root, the path of the asset of a GitHub release."
    from(tasks.jar)
    into(rootProject.layout.buildDirectory.dir("release/${project.version}"))
}
