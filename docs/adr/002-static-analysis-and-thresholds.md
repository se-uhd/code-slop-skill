# Which static analysis and which thresholds does the build use?

## Decision Metadata

### Status

Accepted

### Date

2026-11-27

### Involved

* Sebastian Baltes (decision)
* Claude Code (analysis and implementation)

## Context

The repositories that use code-slop fail their builds on a Kotlin compiler warning, on a ktlint or detekt finding, and
when coverage or the mutation score drops (ADR 010 of Coffee Kitty, ADRs 075 and 082 of campus-coffee-consumption). The
tool that checks their tests must meet the same rules.

## Considered Options

* Adopt the rules and thresholds of Coffee Kitty.
* Adopt the rules, and measure each threshold on this repository.

## Decision(s)

The second option, because nobody can check a threshold that was not measured on this code.

* The Kotlin compiler treats warnings as errors in every compilation, Gradle scripts included.
* ktlint checks every Kotlin file and Gradle script against the official style, with lines of at most 120 characters.
  ktlint and detekt by default skip the lines inside a string, so detekt's `MaxLineLength` sets
  `excludeRawStrings: false` to apply the limit to strings as well.
* detekt applies its default rules and `config/detekt/detekt.yml` to `src/main` and `src/test` of each subproject, and
  `detektBuildLogic` applies them to `build-logic` and the Gradle scripts. `detektMain` and `detektTest` apply the
  rules of `config/detekt/type-resolution.yml` with type resolution. No detekt baseline accepts existing findings.
* ktlint and detekt each run on their own Kotlin compiler, `ktlint-kotlin` and `detekt-kotlin` in the version catalog.
* Qodana skips its inspection `DestructuringDeclaration`, which asks for more than the 3 entries that detekt's
  `DestructuringDeclarationWithTooManyEntries` allows.
  `config/detekt/detekt.yml` keeps that limit, which detekt 2.0.0-alpha.7 raises to 5 by default.
* `StringShouldBeRawString`, which detekt 2.0.0-alpha.7 turns on by default, stays off. A raw string holds a line
  break or a tab only as a literal one, and most of the 1950 strings that the rule reports are one-line records and
  fixtures of the tests with `\n` or `\t`. With `ignoredCharacters`, which takes such escapes out of the count, it
  still reports 570 strings, most of which also hold `\n`.

## Consequences

* Code that detekt's default rules reject, such as a class with more than 11 functions, has to be split.
* The coverage minimums, the mutation thresholds, and the duplicate limit come from the measurements in ADR 007 and
  ADR 011.
