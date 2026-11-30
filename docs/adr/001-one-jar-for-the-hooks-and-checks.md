# How do the repositories get the hook dispatcher and the checks?

## Decision Metadata

### Status

Accepted, amended by [ADR-009](009-snakeyaml-in-the-cli-jar.md)

### Date

2026-11-27

### Involved

* Sebastian Baltes (decision)
* Claude Code (analysis and implementation)

## Context

Four repositories each had their own hook for agents and their own checks of commit messages, Markdown files, and
comments: coffee-kitty in Bash and Gradle, campus-coffee-consumption in Python, mattermost-plugins in Go, and pi-mail in
Node. The copies no longer matched. The students of Coffee Kitty have mise, Java 25, Gradle 9.9, and Docker, and nothing
else. They must not notice a new dependency, and their setup must not change.

## Considered Options

* Keep one implementation per repository.
* One implementation in Python or Node, which every repository installs.
* One implementation in Kotlin on the JVM, released as a self-contained jar.

## Decision(s)

One implementation in Kotlin on the JVM (the third option), because every repository that students use already has
Java 25, and Python or Node would be a new runtime for them.

* `code-slop-cli-<version>.jar` holds the hook dispatcher, the checks, the test scanner, and `vendor`. It contains the
  Kotlin standard library and needs only a JDK. `code-slop-models-<version>.jar` holds the TLC and Alloy runners and
  the PlantUML rendering.
* The build runs on Java 25, and the three jars have the class files and the JDK API of Java 17 (`java-target` in
  `gradle/libs.versions.toml`). A repository runs the hooks on the Java that it pins, and it loads the jars of detekt
  and of the models into its own Gradle and detekt, so a target of Java 25 would turn off every check in a repository
  that pins Java 17 or 21. Java 17 is the oldest Java that the Alloy Analyzer supports.
* Each release attaches both jars with their SHA-256 checksums. A Gradle build resolves them from the release, and mise
  pins the CLI jar with its checksum for the hooks.
* A POSIX `sh` launcher filters the event of a hook with `grep` on its fields before it starts the JVM.
* `vendor` copies the skills and the launchers into a repository that does not install the plugin, and a manifest of
  hashes lets CI check that nobody edited the copy.

## Consequences

* A hook starts a JVM, which takes about 0.3 seconds, so the launcher skips events that no check needs.
* The CLI parses JSON and TOML itself, so that the jar has no dependency besides the Kotlin standard library.
* `docs/design.md` describes the interfaces and the place where each repository pins the version.
