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
