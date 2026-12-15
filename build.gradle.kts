plugins {
    id("de.seuhd.codeslop.checks-conventions")
}

tasks.named("check") {
    dependsOn(
        gradle.includedBuild("build-logic").task(":ktlintCheck"),
        gradle.includedBuild("build-logic").task(":test")
    )
}

// ADR-008 the three jars in the release layout, so that a consumer can test a build before it is released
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
