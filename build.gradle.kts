plugins {
    id("de.seuhd.codeslop.checks-conventions")
}

tasks.named("check") {
    dependsOn(gradle.includedBuild("build-logic").task(":ktlintCheck"))
}
