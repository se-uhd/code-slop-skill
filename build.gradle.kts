plugins {
    id("de.seuhd.codeslop.checks-conventions")
}

tasks.named("check") {
    dependsOn(gradle.includedBuild("build-logic").task(":ktlintCheck"))
}

// ADR-008 the three jars in the layout of a release, for a consumer that tests a build before its release
tasks.register<Copy>("localRelease") {
    group = "distribution"
    description =
        "Copies the jars of cli, detekt, and models to build/release/<version>/, as a GitHub release has them."
    from(
        project(":cli").tasks.named("shadowJar"),
        project(":detekt").tasks.named("jar"),
        project(":models").tasks.named("jar")
    )
    into(layout.buildDirectory.dir("release/${project.version}"))
}
