# How does code-slop apply the comment rules to the Kotlin code of coffee-kitty and campus-coffee-consumption?

## Decision Metadata

### Status

Proposed

### Date

2026-11-27

### Involved

* Sebastian Baltes (decision)
* Claude Code (analysis and implementation)

## Context

coffee-kitty and campus-coffee-consumption check their Kotlin comments with six detekt rules in a subproject
`detekt-rules` of their own, two copies of the same code. Five of the rules need the syntax tree of the Kotlin compiler:
the kind of a declaration, its visibility and modifiers, the package of an interface, the parameters of a function, and
the arguments and imports of an annotation. The sheets of Coffee Kitty state that `gradle build` checks the comments in
every Kotlin file and reports each violation with its file and line. Students see these findings as detekt findings of
the task `detekt`.

## Considered Options

* The language-independent `check-comments` of the CLI checks Kotlin as well, with a lexer and a small parser.
* `check-comments` checks the comments with a lexer, and detekt keeps only the rules that need the syntax tree.
* The six rules move unchanged into the subproject `detekt` of code-slop, released as a third jar that the
  repositories load with `detektPlugins`.

## Decision(s)

The six rules move into the subproject `detekt` (the third option) and become the detectors of the comment rules in the
Kotlin profile. `check-comments` covers the languages that have no linter such as detekt.

* Each release attaches `code-slop-detekt-<version>.jar` with its checksum next to the other two jars. The jar holds
  only the rules and compiles against the `detekt-api` of the detekt version in `gradle/libs.versions.toml`.
* The rule set is `code-slop-comments`, and the rules keep their names, settings, and messages. `LineComment` reads
  the ADR folder from the setting `adrDirectory`, which is `doc/adr` by default.
* The rules do not require a repository layout. `LineComment` accepts ADR numbers with any number of digits, because
  adr-tools and MADR write four. `UndocumentedContract` reads the packages of contract interfaces from `packages` (every
  package by default). It finds the configuration property classes by `classAnnotations` (`ConfigurationProperties` by
  default) and `classSuffixes`. coffee-kitty and campus-coffee-consumption set `packages: [ports]` and `classSuffixes:
  [Properties]` for their layout.
* `plugins/code-slop/profiles/kotlin/comments/detekt.yml` activates the rule set and holds the `ForbiddenComment`
  patterns for the rules `no-filler-in-comments`, `typed-characters-in-comments`, `no-unfinished-work-marker`, and
  `name-target-not-position`. A repository merges this file into its detekt configuration.

## Consequences

* detekt's findings, `@Suppress`, baseline, and SARIF report stay as they are, so students do not notice a change.
* A consumer and code-slop must use the same detekt version, because a detekt 2.0 alpha runs only on the Kotlin
  compiler that it was built with.
* The CLI does not need a Kotlin parser.
