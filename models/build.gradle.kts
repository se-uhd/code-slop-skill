plugins {
    id("de.seuhd.codeslop.kotlin-conventions")
}

base {
    archivesName.set("code-slop-models")
}

// ADR-008 the jar has no dependencies, so a repository declares PlantUML and the Alloy Analyzer itself
dependencies {
    compileOnly(libs.plantuml.mit)
    compileOnly(libs.alloy.core)

    testImplementation(libs.plantuml.mit)
    testImplementation(libs.alloy.core)
    testRuntimeOnly(libs.slf4j.nop)
}

tasks.test {
    jvmArgs("-Djava.awt.headless=true")
    inputs.file(rootProject.file("mise.toml"))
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
