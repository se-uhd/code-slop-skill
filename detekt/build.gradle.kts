plugins {
    id("de.seuhd.codeslop.kotlin-conventions")
}

// ADR-006 the detekt rules of the Kotlin profile, a jar that a consumer loads with detektPlugins
base {
    archivesName.set("code-slop-detekt")
}

dependencies {
    compileOnly(libs.detekt.api)

    testImplementation(libs.detekt.api)
    testImplementation(libs.detekt.test.utils)
}

tasks.withType<Test>().configureEach {
    // External: https://openjdk.org/jeps/498 JDK 25 warns when the Kotlin compiler of detekt-test-utils calls
    // sun.misc.Unsafe, and a forked test JVM does not inherit the flags of the Gradle daemon.
    jvmArgs("--sun-misc-unsafe-memory-access=allow", "--enable-native-access=ALL-UNNAMED")
}
