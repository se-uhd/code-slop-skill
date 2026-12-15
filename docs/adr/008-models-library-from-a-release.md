# How do the repositories get the models library?

## Decision Metadata

### Status

Accepted

### Date

2026-11-27

### Involved

* Sebastian Baltes (decision)
* Claude Code (analysis and implementation)

## Context

Coffee Kitty and campus-coffee-consumption each had a copy of about 1,800 lines of Kotlin in their subproject `models`:
the TLC runner, the parser for its output, the PlantUML statechart, the Alloy model reader, and the class diagram. Five
of the nineteen shared files differed by 3 to 35 lines. Three differences were extensions or fixes that only campus
had, such as a separate temporary directory for each TLC run. One difference was formatting, and one changed the title
and the caption of the class diagram. In Coffee Kitty, the models are optional (`-Pmodels`, ADR 012 of Coffee Kitty),
so that a student needs neither TLA+ nor Alloy, and `gradle build` without `-Pmodels` must not download anything new.

## Considered Options

* Keep a copy in each repository.
* Publish the library to Maven Central or through JitPack.
* Attach the jar to each GitHub release, and resolve it through an Ivy repository that points at the download URL of
  the release.

## Decision(s)

The third option, because it does not need an account or another service, and Gradle checks the jar against a checksum
that the repository commits.

* The jar `code-slop-models-<version>.jar` does not bundle a dependency. A repository declares PlantUML, the Alloy
  Analyzer, and the Kotlin standard library itself, with the versions in its own version catalog, because an Ivy
  repository that serves only the jar does not give Gradle dependency metadata. The Kotlin standard library must have at
  least the `kotlin` version in `gradle/libs.versions.toml` of the release. A Kotlin build declares it already, and a
  Java build adds `org.jetbrains.kotlin:kotlin-stdlib`.
* A repository declares the Ivy repository with the pattern `[revision]/[artifact]-[revision](-[classifier]).[ext]`
  below `https://github.com/se-uhd/code-slop-skill/releases/download`, as exclusive content for the group
  `de.seuhd.codeslop`, so that Gradle does not look up another dependency there. With the classifier in the pattern, a
  request for the sources jar does not get the main jar under another name.
* `gradle/verification-metadata.xml` of the repository holds the SHA-256 checksum of the jar. A repository without
  dependency verification trusts every other artifact in that file and checks only this one.
* The tool `http:code-slop-cli` in `mise.toml` pins the version once, and `settings.gradle.kts` reads it from there
  into a version catalog `codeSlop` for the jars (`docs/design.md`, "Version of code-slop in a repository").
* A repository with optional models declares the Ivy repository only when it includes the subproject, so that a build
  without the models resolves nothing from the release.
* Each difference between the two copies that changes an output became a command option, such as
  `--model-name-in=title` for the class diagram of Coffee Kitty. Each repository keeps its views, its `main` function
  that passes the views to `runStatecharts`, its TLA+ and Alloy models, and its conformance tests.
* `gradle localRelease` writes the jars to `build/release` in the layout of a release. In a repository,
  `-PcodeSlopReleases=<URL>` points the Ivy repository there, to test a build before the release.

## Consequences

* A new release of the library needs a new checksum in each repository, in the same commit as the new version.
* A repository and the library must agree on the versions of PlantUML and the Alloy Analyzer. The library compiles
  against the versions in the version catalog of this repository, which both repositories use today.
* The diagrams of both repositories stay byte-identical after the switch, because each output difference is an option.
