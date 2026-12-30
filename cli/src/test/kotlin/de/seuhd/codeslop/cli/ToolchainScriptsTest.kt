package de.seuhd.codeslop.cli

import de.seuhd.codeslop.cli.support.finish
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.yaml.snakeyaml.Yaml
import java.nio.file.Files
import java.nio.file.Path

/**
 * The six toolchain scripts, such as `scripts/check-java-versions.sh`, and the last step of the workflow
 * `report-outdated-version-pins` in `/bin/bash` on a copy in a fixture tree, with stubs on the `PATH` in place of the
 * network and the tools. Each script passes on a tree that meets its rule and fails with exit code 1 and a GitHub
 * Actions error annotation that names the file or the action that breaks it. The step exits with 0 and names an
 * outdated pin in a row of its issue.
 */
class ToolchainScriptsTest {
    @TempDir
    lateinit var work: Path

    private val checkout: Path = Path.of(System.getProperty("user.dir")).parent

    private val tree: Path get() = work.resolve("tree")

    private class Run(
        val exit: Int,
        val output: String
    ) {
        val errors: List<String> get() = output.lines().filter { it.startsWith("::error::") }
    }

    private fun write(
        path: String,
        text: String
    ) {
        val file = tree.resolve(path)
        Files.createDirectories(file.parent)
        Files.writeString(file, text)
    }

    private fun stub(
        name: String,
        text: String
    ) {
        val file = Files.createDirectories(work.resolve("bin")).resolve(name)
        Files.writeString(file, "#!/bin/sh\n$text")
        file.toFile().setExecutable(true)
    }

    private fun run(
        script: String,
        variables: Map<String, String> = emptyMap(),
        text: String = Files.readString(checkout.resolve("scripts/$script"))
    ): Run {
        val copy = tree.resolve("scripts/$script")
        Files.createDirectories(copy.parent)
        Files.writeString(copy, text)
        Files.createDirectories(work.resolve("bin"))
        val ended =
            ProcessBuilder("/bin/bash", copy.toString())
                .redirectErrorStream(true)
                .directory(tree.toFile())
                .apply {
                    environment().clear()
                    environment()["PATH"] = "${work.resolve("bin")}:/usr/bin:/bin:${System.getenv("PATH")}"
                    environment()["HOME"] = work.toString()
                    environment().putAll(variables)
                }.finish(TIMEOUT_SECONDS)
        Files.delete(copy)
        return Run(ended.code, ended.output)
    }

    private fun javaPins(
        mise: String,
        daemon: String
    ) {
        write("gradle/libs.versions.toml", "[versions]\njava = \"25\"\n")
        write("mise.toml", "[tools]\njava = 'temurin-$mise.0.5.1+2.0.LTS'\n")
        write("gradle/gradle-daemon-jvm.properties", "toolchainVendor=ADOPTIUM\ntoolchainVersion=$daemon\n")
    }

    @Test
    fun `check-java-versions fails when mise or the Gradle daemon pins another Java major than the version catalog`() {
        javaPins(mise = "25", daemon = "25")
        val same = run("check-java-versions.sh")
        javaPins(mise = "21", daemon = "25")
        val mise = run("check-java-versions.sh")
        javaPins(mise = "25", daemon = "21")
        val daemon = run("check-java-versions.sh")

        assertThat(same.exit).describedAs(same.output).isZero()
        assertThat(listOf(mise, daemon).map { it.exit }).containsExactly(1, 1)
        assertThat(mise.errors.single()).contains("mise.toml")
        assertThat(daemon.errors.single()).contains("gradle/gradle-daemon-jvm.properties")
    }

    private fun toolPins(
        jq: String,
        wrapper: String,
        sum: String = "distributionSha256Sum=${"a".repeat(SHA256_LENGTH)}\n",
        release: String = "2026-12_rev5"
    ) {
        write("mise.toml", "[tools]\njava = 'temurin-25.0.5.1+2.0.LTS'\ngradle = \"9.9.3\"\njq = \"$jq\"\n")
        write(
            ".config/code-slop/mise.toml",
            "[tools]\n\"http:code-slop-cli\" = { version = \"$release\", url = \"https://example.org/a.jar\" }\n" +
                "\n[env]\nA = \"1\"\n"
        )
        write(
            "gradle/wrapper/gradle-wrapper.properties",
            "distributionUrl=https\\://services.gradle.org/distributions/gradle-$wrapper-bin.zip\n$sum"
        )
    }

    @Test
    fun `check-tool-version-pins fails on a prefix pin and on a wrapper with another Gradle or without a sum`() {
        toolPins(jq = "1.8.1", wrapper = "9.9.3")
        val exact = run("check-tool-version-pins.sh")
        toolPins(jq = "1.8", wrapper = "9.9.3")
        val prefix = run("check-tool-version-pins.sh")
        toolPins(jq = "1.8.1", wrapper = "9.9.2")
        val wrapper = run("check-tool-version-pins.sh")
        toolPins(jq = "1.8.1", wrapper = "9.9.3", sum = "")
        val unsummed = run("check-tool-version-pins.sh")
        toolPins(jq = "1.8.1", wrapper = "9.9.3", release = "2026")
        val release = run("check-tool-version-pins.sh")

        assertThat(exact.exit).describedAs(exact.output).isZero()
        assertThat(listOf(prefix, wrapper, unsummed, release).map { it.exit }).containsOnly(1)
        assertThat(prefix.errors.single()).contains("jq")
        assertThat(release.errors.single()).contains("http:code-slop-cli")
        assertThat(listOf(wrapper, unsummed).map { it.errors.single() })
            .allMatch { "gradle/wrapper/gradle-wrapper.properties" in it }
    }

    private fun actionPins(
        pin: String,
        tag: String?
    ) {
        write(
            ".github/workflows/run-build.yml",
            "jobs:\n  build:\n    steps:\n      - uses: $pin\n  check:\n    uses: ./.github/workflows/run-check.yml\n"
        )
        write(".github/workflows/run-check.yml", "on:\n  workflow_call:\n")
        stub(
            "git",
            if (tag == null) "exit 128\n" else $$"printf '%s\\trefs/tags/v7.0.1\\n' $$tag\n"
        )
    }

    @Test
    fun `check-action-commit-pins fails on an action without a commit pin and on a pin of another commit`() {
        actionPins("actions/checkout@$SHA # v7.0.1", tag = SHA)
        val pinned = run("check-action-commit-pins.sh")
        actionPins("actions/checkout@v7", tag = SHA)
        val unpinned = run("check-action-commit-pins.sh")
        actionPins("actions/checkout@$SHA # v7.0.1", tag = OTHER_SHA)
        val moved = run("check-action-commit-pins.sh")

        assertThat(pinned.exit).describedAs(pinned.output).isZero()
        assertThat(listOf(unpinned, moved).map { it.exit }).containsExactly(1, 1)
        assertThat(unpinned.errors.single()).contains(".github/workflows/run-build.yml:4")
        assertThat(moved.errors.single()).contains("actions/checkout@$SHA", OTHER_SHA)
    }

    @Test
    fun `check-action-commit-pins skips the tags that it cannot fetch only outside CI`() {
        actionPins("actions/checkout@$SHA # v7.0.1", tag = null)

        val local = run("check-action-commit-pins.sh")
        val ci = run("check-action-commit-pins.sh", mapOf("CI" to "true"))

        assertThat(local.exit).describedAs(local.output).isZero()
        assertThat(local.output).contains("::warning::")
        assertThat(ci.exit).isEqualTo(1)
        assertThat(ci.errors.single()).contains("actions/checkout")
    }

    private fun verification(
        call: String = "gradle build --dependency-verification strict",
        strict: String = $$"[ -z \"${CI:-}\" ] || gradleArgs+=(--dependency-verification strict)",
        key: String = "<trusted-key id=\"ABCD\" group=\"org.example\"/>",
        properties: String = "org.gradle.parallel=true\n"
    ) {
        write(
            "gradle/verification-metadata.xml",
            "<verification-metadata>\n<configuration>\n<verify-signatures>true</verify-signatures>\n" +
                "<trusted-keys>\n$key\n</trusted-keys>\n</configuration>\n</verification-metadata>\n"
        )
        write(
            ".github/workflows/run-build.yml",
            "jobs:\n  build:\n    steps:\n      - run: $call\n      - run: scripts/run-job.sh\n"
        )
        write(".github/workflows/run-check.yml", "on:\n  workflow_call:\n")
        write(
            "scripts/run-job.sh",
            $$"#!/usr/bin/env bash\ngradleArgs=()\n$$strict\ngradle \"${gradleArgs[@]}\" build\n"
        )
        write("gradle.properties", properties)
    }

    @Test
    fun `check-dependency-verification fails on a lenient call, a script without strict CI, or a versioned key`() {
        verification()
        val strict = run("check-dependency-verification.sh")
        verification(call = "gradle build")
        val lenient = run("check-dependency-verification.sh")
        verification(strict = "gradleArgs+=(--offline)")
        val script = run("check-dependency-verification.sh")
        verification(key = "<trusted-key id=\"ABCD\" group=\"org.example\" version=\"1.0\"/>")
        val versioned = run("check-dependency-verification.sh")

        assertThat(strict.exit).describedAs(strict.output).isZero()
        assertThat(listOf(lenient, script, versioned).map { it.exit }).containsExactly(1, 1, 1)
        assertThat(lenient.errors.single()).contains(".github/workflows/run-build.yml:4")
        assertThat(script.errors.single()).contains("scripts/run-job.sh")
        assertThat(versioned.errors.single()).contains("gradle/verification-metadata.xml")
    }

    @Test
    fun `check-dependency-verification fails when the Gradle properties set another mode than strict`() {
        verification(properties = "org.gradle.dependency.verification=strict\n")
        val strict = run("check-dependency-verification.sh")
        verification(properties = "org.gradle.dependency.verification=lenient\n")
        val lenient = run("check-dependency-verification.sh")
        verification(properties = "org.gradle.dependency.verification = off\n")
        val off = run("check-dependency-verification.sh")

        assertThat(strict.exit).describedAs(strict.output).isZero()
        assertThat(listOf(lenient, off).map { it.exit }).containsExactly(1, 1)
        assertThat(listOf(lenient, off).map { it.errors.single() }).allMatch { "gradle.properties" in it }
    }

    private fun detekt(kotlin: String?): Map<String, String> {
        write("gradle/libs.versions.toml", "[versions]\ndetekt = \"2.0.0-alpha.8\"\ndetekt-kotlin = \"2.5.0\"\n")
        stub(
            "curl",
            $$"while [ $# -gt 0 ]; do\n  case \"$1\" in --output) out=$2; shift ;; *) url=$1 ;; esac\n  shift\ndone\n" +
                $$"printf '%s\\n' \"$url\" >> \"$WORK/urls\"\n[ -n \"${KOTLIN:-}\" ] || exit 22\n" +
                "printf '{\"variants\":[{\"dependencies\":[{\"group\":\"org.jetbrains.kotlin\"," +
                "\"module\":\"kotlin-analysis-api-implementation\",\"version\":{\"requires\":\"%s\"}}]}]}' " +
                $$"\"$KOTLIN\" > \"$out\"\n"
        )
        return listOfNotNull("WORK" to work.toString(), kotlin?.let { "KOTLIN" to it }).toMap()
    }

    @Test
    fun `check-detekt-kotlin-version fails on detekt built with another Kotlin, or in CI without its metadata`() {
        val same = run("check-detekt-kotlin-version.sh", detekt("2.5.0"))
        val other = run("check-detekt-kotlin-version.sh", detekt("2.4.0"))
        val local = run("check-detekt-kotlin-version.sh", detekt(null))
        val ci = run("check-detekt-kotlin-version.sh", detekt(null) + ("CI" to "true"))

        assertThat(listOf(same, local).map { it.exit }).describedAs(same.output).containsExactly(0, 0)
        assertThat(listOf(other, ci).map { it.exit }).containsExactly(1, 1)
        assertThat(other.errors.single()).contains("2.4.0", "2.5.0")
        assertThat(ci.errors.single()).contains("detekt 2.0.0-alpha.8")
        assertThat(Files.readAllLines(work.resolve("urls")))
            .hasSize(4)
            .allMatch { it.endsWith("/dev/detekt/detekt-core/2.0.0-alpha.8/detekt-core-2.0.0-alpha.8.module") }
    }

    private fun qodana(linter: String) {
        write(
            ".github/workflows/run-qodana.yml",
            "jobs:\n  qodana:\n    steps:\n      - name: Qodana\n" +
                "        uses: JetBrains/qodana-action@$SHA # v2026.3.1\n"
        )
        write("qodana.yaml", "version: \"1.0\"\nlinter: jetbrains/qodana-jvm-community:$linter\n")
    }

    @Test
    fun `check-qodana-linter-version fails when the linter is not the release of qodana-action`() {
        qodana("2026.3@sha256:0a")
        val same = run("check-qodana-linter-version.sh")
        qodana("2026.2")
        val other = run("check-qodana-linter-version.sh")

        assertThat(same.exit).describedAs(same.output).isZero()
        assertThat(other.exit).isEqualTo(1)
        assertThat(other.errors.single()).contains("qodana.yaml", "2026.3.1")
    }

    private fun step(workflow: String): String {
        val text = Files.readString(checkout.resolve(".github/workflows/$workflow.yml"))
        val jobs = Yaml().load<Map<String, Map<String, Map<String, List<Map<String, String>>>>>>(text).getValue("jobs")
        return jobs
            .getValue(workflow)
            .getValue("steps")
            .last()
            .getValue("run")
    }

    @Test
    fun `report-outdated-version-pins names the Qodana image only when its tag has another checksum`() {
        write(".config/code-slop/mise.toml", Files.readString(checkout.resolve(".config/code-slop/mise.toml")))
        qodana("2026.3@sha256:0a")
        stub("mise", "echo '{}'\n")
        stub(
            "gh",
            $$"case \"$1 $2\" in 'release view') echo 0 ;; 'issue create') echo \"$*\" > $$work/issue ;; esac\n"
        )
        val issues =
            listOf("sha256:0a", "sha256:0b").map { checksum ->
                stub("docker", $$"case \" $* \" in *' $$IMAGE '*) echo $$checksum ;; *) exit 1 ;; esac\n")
                val report = run("report.sh", text = step("report-outdated-version-pins"))
                assertThat(report.exit).describedAs(report.output).isZero()
                work
                    .resolve("issue")
                    .takeIf(Files::exists)
                    ?.let(Files::readAllLines)
                    .orEmpty()
            }

        assertThat(issues.first()).isEmpty()
        assertThat(issues.last().single { IMAGE in it }).containsSubsequence(IMAGE, "sha256:0a", "sha256:0b")
    }

    private companion object {
        const val TIMEOUT_SECONDS = 60L
        const val IMAGE = "jetbrains/qodana-jvm-community:2026.3"
        const val SHA256_LENGTH = 64
        const val SHA = "3d3c42e5aac5ba805825da76410c181273ba90b1"
        const val OTHER_SHA = "aa698739cd4b8204ad53291bea7e16cd75da3c9f"
    }
}
