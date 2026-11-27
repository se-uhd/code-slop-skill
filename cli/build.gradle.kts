// The command line of code-slop: the hook dispatcher, the checks, the test scanner, and vendor. The jar is
// self-contained and needs only a JDK.
base {
    archivesName.set("code-slop-cli")
}

dependencies {
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.assertj.core)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.jar {
    manifest {
        attributes("Main-Class" to "de.seuhd.codeslop.cli.MainKt", "Implementation-Version" to project.version)
    }
    // The jar holds the Kotlin standard library, so that `java -jar` needs nothing else.
    from(configurations.runtimeClasspath.map { classpath -> classpath.map { zipTree(it) } })
    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA", "META-INF/versions/*/module-info.class")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}
