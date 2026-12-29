# How do consumers get the checks of code-slop?

## Decision Metadata

### Status

Accepted

### Date

2026-12-27

### Involved

* Sebastian Baltes (decision)
* Claude Opus 5.5 (implementation)

## Context

Four repositories each had an agent hook and checks of Markdown files and comments of their own: Coffee Kitty in Bash
and Gradle, campus-coffee-consumption in Python, mattermost-plugins in Go, and pi-mail in Node. The copies no longer
matched. The students of a course work in a fork of its repository with the tools that its setup installs, and a new
dependency of code-slop must not change that setup.

## Considered Options

* Keep one implementation per consumer.
* One implementation in Python or Node, which every consumer installs.
* One implementation in Kotlin on the JVM, released as self-contained jars.

## Decision(s)

One implementation in Kotlin on the JVM (the third option), because a consumer that builds with Gradle already
installs Java, while Python or Node would add a runtime to the setup of its students.

Every change of code-slop must meet these requirements of the consumers:

* The students of a course whose repository uses code-slop notice no change. code-slop adds no runtime to their setup
  and needs no tool that the mise configuration of the course does not install. The students install no plugin, they
  get no prompt to install anything, and the fork of a student still builds after the student edits a vendored skill.
* Each check and each command for the hooks has one implementation, in the jars of code-slop, and no consumer keeps a
  copy of its own.
* Each consumer registers the commands for the hooks in the hook configuration of its own agentic coding tools, such as
  `.claude/settings.json` and `.codex/hooks.json`. The plugin and its vendored copy hold no hook configuration, and no
  global configuration registers the commands, so a repository without code-slop is unaffected.

code-slop releases two jars:

* `code-slop-cli-<version>.jar` holds the commands and the files of `plugins/code-slop`, such as the rules, the
  profiles, the skills, and the wrapper script. The Gradle plugin Shadow builds it with the Kotlin standard library,
  commonmark-java ([ADR 030](030-a-commonmark-parser-for-review-reports.md)), tomlj, and jackson-core
  ([ADR 033](033-libraries-for-toml-and-json.md)), so `java -jar` needs only a JDK, and merges the files in
  `META-INF/services`, so the services of [ADR 004](004-layers-of-the-catalog.md) load from the jar. Shadow moves
  commonmark-java, tomlj, and jackson-core to packages below `de.seuhd.codeslop.shaded`, so that they cannot clash with
  another version of the same library on the classpath of a Gradle task that runs the CLI. It keeps their licenses in
  `META-INF`, such as `META-INF/LICENSE-commonmark-java.txt`. The task `jar` is disabled, so `cli/build/libs/` holds one
  jar, which the wrapper script and the release find by its name.
* `code-slop-detekt-<version>.jar` holds the detekt rules of the Kotlin comments
  ([ADR 006](006-detekt-rules-for-the-kotlin-comments.md)).
* Both jars target Java 25, the Java of the build: their class files have the major version 69, and their code calls
  only the API of Java 25 (`java-target` in `gradle/libs.versions.toml`). The maintainer chose Java 25 on 2026-12-17,
  because it is the current release with Long-Term Support (LTS), so that the jars, their tests, and the build use one
  Java and one JDK API. On 2026-12-19, the Oracle Java SE Support Roadmap
  (<https://www.oracle.com/java/technologies/java-se-support-roadmap.html>) stated: "Java SE 8, 11, 17, 21, and 25 are
  LTS releases." A lower target would serve no known consumer: On 2026-12-27, six repositories of the maintainer pinned
  Java 25, although their releases of code-slop needed only Java 17. `ClassFileVersionTest` checks the major version in
  `cli` and `detekt`, and the wrapper script skips a Java older than 25.

A consumer gets the jars from a GitHub release:

* Each release attaches both jars with their SHA-256 checksums and attests their build provenance. The jars are
  reproducible, without file timestamps and in a fixed file order, so a build of a release commit gives the checksums
  of the release. `gradle copyReleaseJars` copies both jars into `build/release/<version>/` in the layout of a GitHub
  release, so that a consumer can test a build before its release.
* A consumer pins one version. mise installs the CLI jar through its `http:` backend with the checksum of the release
  (`http:code-slop-cli` in `mise.toml`), and the wrapper script compares the jar with that checksum before each run.
  Gradle reads the version from `mise.toml`, resolves the detekt jar from the release, and checks it against
  `gradle/verification-metadata.xml`.
* `scan-tests` reads shell files through shfmt, which a consumer pins with mise beside the jar. shfmt is a tool of the
  consumer, not a dependency of the jar ([ADR 029](029-files-of-a-language.md)).
* A contributor installs the plugin `code-slop` in Claude Code or Codex, or the pi package of code-slop. Its skills run
  the pinned jar through the wrapper script.

A consumer whose contributors install no plugin gets a vendored copy:

* `install-vendored-copy` copies the plugin without its skills into `[install] plugin-dir`, and each skill of
  `[install] skills` (by default `review-tests` and `review-tests-diff`) into each folder of `[install] skills-dir`. The
  copy holds every rule, profile, mutation guide, and Vale rule of the plugin, whatever the languages of the consumer.
  On 2026-12-27, the plugin had 322 KB, and a selection by language could leave out at most 89 KB, the profiles and the
  mutation guides. With a selection, the copy would also lack a profile after the first file in a new language.
* `install-vendored-copy` changes nothing when HEAD does not hold the content of a file that it would overwrite or
  delete, because Git could not restore that file. `--force` overwrites and deletes such files.
* `check-vendored-copy` derives the expected files from `[install]` and the running jar and writes nothing. It reports
  each file of the copy that is missing, differs, or is a script without the execute permission as `differing-copy`,
  and each other file in a directory of the copy as `extra-file`.

## Consequences

* A new dependency of the CLI jar needs a new ADR that weighs it against code in the CLI.
* A consumer that pins Java 17 or 21 must move its pin to Java 25 before it pins a release of code-slop, and a consumer
  that loads the detekt jar runs its Gradle on Java 25 or later.
* A consumer with a vendored copy runs `install-vendored-copy` at each upgrade, because `check-vendored-copy` compares
  the copy with the running jar.
* A change that a consumer would notice, such as a new runtime or a hook outside the repository, needs a new ADR that
  replaces this one.
