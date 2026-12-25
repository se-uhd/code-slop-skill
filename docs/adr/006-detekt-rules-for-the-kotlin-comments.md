# How does code-slop apply the comment rules to the Kotlin code of coffee-kitty and campus-coffee-consumption?

## Decision Metadata

### Status

Accepted

### Date

2026-12-22

### Involved

* Sebastian Baltes (decision)
* Claude Opus 5.5 (implementation)

## Context

coffee-kitty and campus-coffee-consumption checked their Kotlin comments with detekt rules in a subproject
`detekt-rules` of their own, two copies of the same code. Most of these rules need the syntax tree of the Kotlin
compiler, such as the visibility of a declaration, the parameters of a function, or the package of an interface. The
exercise sheets of the course Coffee Kitty state that `gradle build` checks the comments in every Kotlin file and
reports each finding with its file and line. Students see these findings as the output of the task `detekt`.

## Considered Options

* The language-independent `check-comments` of the CLI checks Kotlin as well, with a lexer and a small parser.
* `check-comments` checks the comments with a lexer, and detekt keeps only the rules that need the syntax tree.
* The rules move unchanged into the subproject `detekt` of code-slop, released as a jar of its own that the consumers
  load with `detektPlugins`.

## Decision(s)

The rules move into the subproject `detekt` (the third option) and become the detectors of the comment convention
of the Kotlin profile. `check-comments` checks the comments of the other languages, and those of Kotlin only in a
repository that adds Kotlin to `[comments] languages`.

* Each release attaches `code-slop-detekt-<version>.jar` with its checksum next to the CLI jar
  ([ADR 001](001-one-jar-for-the-hooks-and-checks.md)). The jar holds only the rules and compiles against the
  `detekt-api` of the detekt version in `gradle/libs.versions.toml`.
* The rule set `code-slop-comments` holds `UndocumentedContract`, `UndocumentedFunctionParameter`, `KDocLength`,
  `LineComment`, and `PrivateKDoc`.
* The rules do not require a repository layout. `LineComment` reads the ADR folder from the setting `adrDirectory`,
  which is `doc/adr` by default, and accepts ADR numbers with any number of digits, because adr-tools and MADR write
  four. `UndocumentedContract` reads the packages of contract interfaces from `packages` (every package by default). It
  finds the classes that bind configuration properties by `classAnnotations` (`ConfigurationProperties` by default)
  and `classSuffixes`. coffee-kitty and campus-coffee-consumption set `packages: [ports]` and
  `classSuffixes: [Properties]` for their layout.
* `plugins/code-slop/profiles/kotlin/comments/detekt.yml` activates the rule set and holds the one `ForbiddenComment`
  pattern `TODO:|FIXME:|STOPSHIP:`, which finds markers of unfinished work. A consumer merges this file into its
  detekt configuration.
* The build of code-slop loads the rule set into its own detekt tasks, `build-logic` included, and
  `config/detekt/detekt.yml` activates `KDocLength` and `PrivateKDoc`, as coffee-kitty and campus-coffee-consumption
  do.

## Consequences

* detekt reports the findings as before, with `@Suppress`, the detekt baseline, and the SARIF report, so students do not
  notice a change.
* A consumer and code-slop must use the same detekt version, because a detekt 2.0 alpha runs only on the Kotlin
  compiler that it was built with.
* The CLI does not need a Kotlin parser.
