# How does code-slop point a repository to the tools that decide parts of its rules?

## Decision Metadata

### Status

Accepted

### Date

2026-12-22

### Involved

* Sebastian Baltes (decision)
* Claude Opus 5.5 (implementation)

## Context

code-slop does not reimplement a linter or a static analysis tool. Where a tool decides a variation of a rule, code-slop
has no detector for it, and the profile names the tool and its rules in `[[native]]`, such as hadolint for a base image
without a tag. detekt decides a fixed wait in a Kotlin test only in part, because its rule `ForbiddenMethodCall` also
reports the pause of a polling loop, so code-slop keeps a detector. For call counts and call order, its rule
`ForbiddenImport` finds an import of `inOrder` but cannot tell `times(2)` from `times(1)`, so code-slop keeps that
detector as well. The maintainers of a repository decide whether it adopts a linter, so code-slop can suggest a tool but
cannot require it. Some tools are alternatives: markdownlint-cli2 and PyMarkdown use the same rule IDs, such as MD013
for the length of a line.

## Considered Options

* Each repository reads the profiles and finds the tools by hand.
* A command that names each tool of the profiles that apply to the repository and that the repository neither runs
  nor declines, with a table `[tools] declined` for the tools that its maintainers decided against.

## Decision(s)

The second option. The command reads only the files of the repository and the profiles, so its result is the same on
each machine, and the reason for a declined tool stays in the configuration file.

## Consequences

* `suggest-tools` prints one row per tool that a profile names, that applies, and that the repository neither runs nor
  declines, and exits with 0. An entry of `[tools] declined` without a reason that holds a letter, or with a tool that
  no profile names, is a finding with exit code 1.
* The field `configured` of a `[[native]]` lists the files, and optionally a pattern of their content, that show that a
  repository runs the tool. The field `one-of` names a group of tools of which a repository runs one, such as
  markdownlint-cli2 and PyMarkdown. A profile of the kind `tools` names tools for the files that its field `files`
  matches, such as `profiles/markdown/linters` with Vale for the word limits of Markdown files.
* The check of the rule sets and the profiles, which `CatalogCheckoutTest` runs in `gradle test`, refuses a `[[native]]`
  without the name of its tool. It also refuses a variation that the field `variations` of a `[[native]]` names while a
  detector of code-slop in the same profile still reports it. A `[[native]]` whose field `covers` names a rule ID, and
  whose field `variations` names the variation where several variations report that rule ID, leaves that deterministic
  variation to its tool in the check of each test profile ([ADR 004](004-layers-of-the-catalog.md)).
* The hooks do not run the command. `install-vendored-copy` does not run it either, so a repository runs `suggest-tools`
  on its own.
