plugins {
    id("de.seuhd.codeslop.kotlin-conventions")
    id("de.seuhd.codeslop.pitest-conventions")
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

// External: https://openjdk.org/jeps/498 JDK 25 warns when the Kotlin compiler of detekt-test-utils calls
// sun.misc.Unsafe, and neither a forked test JVM nor a minion of PIT inherits the flags of the Gradle daemon.
val compilerFlags = listOf("--sun-misc-unsafe-memory-access=allow", "--enable-native-access=ALL-UNNAMED")

tasks.withType<Test>().configureEach {
    jvmArgs(compilerFlags)
}

pitest {
    jvmArgs.set(compilerFlags)
}
