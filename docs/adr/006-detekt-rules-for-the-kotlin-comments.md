# How do the comment rules reach the Kotlin code of coffee-kitty and campus-coffee-consumption?

## Decision Metadata

### Status

Proposed

### Date

2026-11-27

### Involved

* Sebastian Baltes (decision)
* Claude Code (analysis and implementation)

## Context

coffee-kitty and campus-coffee-consumption check their Kotlin comments with six detekt rules of their own subproject
`detekt-rules`, two copies of the same code. Five of the rules need the syntax tree of the Kotlin compiler: the kind of
a declaration, its visibility and modifiers, the package of an interface, the parameters of a function, and the
arguments and imports of an annotation. The sheets of Coffee Kitty state that `gradle build` checks the comments of
every Kotlin file and names each violation with the file and the line, and students see these findings as detekt
findings of the task `detekt`.

## Considered Options

* The language-independent `check-comments` of the CLI checks Kotlin as well, with a lexer and a small parser.
* `check-comments` checks the comments with a lexer, and detekt keeps only the rules that need the syntax tree.
* The six rules move unchanged into the subproject `detekt` of code-slop, released as a third jar that the
  repositories load with `detektPlugins`.

## Decision(s)

The six rules move into the subproject `detekt` (the third option), as the detectors of the comment rules for the Kotlin
profile. `check-comments` covers the languages without a linter such as detekt.

* Each release attaches `code-slop-detekt-<version>.jar` with its checksum next to the other two jars. The jar holds
  only the rules and compiles against `detekt-api` of the detekt version in `gradle/libs.versions.toml`.
* The rule set is `code-slop-comments`, and the rules keep their names, settings, and messages. `LineComment` reads
  the folder of the ADRs from the setting `adrDirectory`, which is `doc/adr` by default.
* The rules name no layout of one repository. `LineComment` accepts the number of an ADR in any count of digits, as
  adr-tools and MADR write four. `UndocumentedContract` takes the packages of the interfaces of a contract from
  `packages` (every package by default), and the classes of configuration properties from `classAnnotations`
  (`ConfigurationProperties` by default) and `classSuffixes`. coffee-kitty and campus-coffee-consumption set
  `packages: [ports]` and `classSuffixes: [Properties]` for their layout.
* `plugins/code-slop/profiles/kotlin/comments/detekt.yml` activates the rule set and holds the patterns of
  `ForbiddenComment` for the rules `no-filler-in-comments`, `typed-characters-in-comments`, `no-unfinished-work-marker`,
  and `name-target-not-position`, which a repository merges into its configuration.

## Consequences

* The findings, `@Suppress`, the baseline, and the SARIF report of detekt stay as they are, so students notice no
  change.
* A consumer and code-slop must use the same detekt version, because a detekt 2.0 alpha runs only on the Kotlin
  compiler that it was built with.
* A parser for Kotlin in the CLI is not needed.
