# Which dependencies may the CLI jar hold?

## Decision Metadata

### Status

Accepted

### Date

2026-11-27

### Involved

* Sebastian Baltes (decision)
* Claude Code (analysis and implementation)

## Context

ADR 001 keeps the CLI jar free of dependencies other than the Kotlin standard library. `check-markdown` reads two kinds
of YAML: the limits files of coffee-kitty and campus-coffee-consumption (`config/markdown/limits.yml`) and the front
matter of their rule files. Their build logic read these files with snakeyaml 2.7. A reader for the subset of YAML
that these files use would be a second parser to maintain, and people would write files outside its subset.

## Considered Options

* A reader for a subset of YAML in the CLI.
* snakeyaml in the jar, relocated to a package of code-slop.

## Decision(s)

snakeyaml in the jar (the second option), because one maintained parser is better than a second parser for a subset of
YAML.

* The Gradle plugin Shadow builds `code-slop-cli-<version>.jar` with the Kotlin standard library and snakeyaml. It
  relocates snakeyaml to `de.seuhd.codeslop.shaded.snakeyaml`, so that it cannot clash with another snakeyaml on the
  classpath of a Gradle task that runs the CLI.
* Shadow merges the files in `META-INF/services`, so the registries of ADR 004 keep working.
* The task `jar` is disabled, so that `cli/build/libs/` holds one jar, which the launcher and the release find by its
  name.
* The task `installJar` puts the Shadow jar into `cli/build/libs/`, as [ADR 020](020-one-jar-per-run.md) describes.
* Dependabot updates snakeyaml with the other entries of the version catalog.

## Consequences

* The jar grows by the size of snakeyaml, about 330 KB.
* A new CLI dependency needs a new ADR that weighs it against an implementation in the CLI.
