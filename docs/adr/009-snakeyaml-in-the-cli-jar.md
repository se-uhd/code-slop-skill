# Which dependencies may the jar of the command line hold?

## Decision Metadata

### Status

Accepted, amends [ADR-001](001-one-jar-for-the-hooks-and-checks.md)

### Date

2026-11-27

### Involved

* Sebastian Baltes (decision)
* Claude Code (analysis and implementation)

## Context

ADR 001 keeps the jar of the command line free of dependencies besides the Kotlin standard library. `check-markdown`
reads the limits files of coffee-kitty and campus-coffee-consumption (`config/markdown/limits.yml`) and the front
matter of their rule files, which are YAML. Their build-logic read them with snakeyaml 2.7. A reader for the subset of
YAML that these files use would be a second parser to maintain, with its own differences from the files that people
write.

## Considered Options

* A reader for a subset of YAML in the command line.
* snakeyaml in the jar, relocated to a package of code-slop.

## Decision(s)

snakeyaml in the jar (the second option), because one maintained parser is better than a homegrown subset reader.

* The Gradle plugin Shadow builds `code-slop-cli-<version>.jar` with the Kotlin standard library and snakeyaml, and
  relocates snakeyaml to `de.seuhd.codeslop.shaded.snakeyaml`, so that it cannot clash with another snakeyaml on the
  classpath of a Gradle task that runs the command line.
* Shadow merges the files of `META-INF/services`, so the registries of ADR 004 keep working.
* The jar of the task `jar` is disabled, so that `cli/build/libs/` holds one jar, which the launcher and the release
  find by its name.
* Dependabot updates snakeyaml with the other entries of the version catalog.

## Consequences

* The jar grows by the size of snakeyaml, about 330 KB.
* A new dependency of the command line needs a new ADR that weighs it against a reader in the command line.
