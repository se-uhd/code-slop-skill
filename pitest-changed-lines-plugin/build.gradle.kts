plugins {
    id("de.seuhd.codeslop.kotlin-conventions")
    id("de.seuhd.codeslop.pitest-conventions")
}

// ADR-012 the PIT plugin that keeps only the mutants on the changed lines, on the classpath of PIT in each subproject
base {
    archivesName.set("code-slop-pitest-changed-lines-plugin")
}

dependencies {
    compileOnly(libs.pitest.entry)

    testImplementation(libs.pitest.entry)
}
