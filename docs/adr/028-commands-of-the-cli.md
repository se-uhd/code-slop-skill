# Which commands does the CLI offer?

## Decision Metadata

### Status

Accepted

### Date

2026-12-27

### Involved

* Sebastian Baltes (decision)
* Claude Opus 5.5 (implementation)

## Context

The CLI of code-slop serves the hooks of the agentic coding tools, the Git hooks, the skills, and the builds of the
consumers. Before the simplification of 2026-12-22, it had 57 commands, most of them one per question or per rule, such
as `find-neverfail-tests`, `list-test-files`, and `list-mutation-targets`. A caller had to know which command answers
which question, and the skills named the commands of every area. The commands of code-slop follow the naming rule that
Git follows for its own commands, such as `check-ignore` and `ls-files`: a lowercase verb and its object, joined by
hyphens, with one action per command.

## Considered Options

* One command per question or per rule, each of which prints one kind of row.
* One command per area, whose rows carry their kind, so that a caller selects the rows by kind.
* One command per area with subcommands, such as `code-slop tests scan`.

## Decision(s)

The second option, with 18 commands. A new question then needs a new kind of row, not a new command, and a caller learns
one command per area. A subcommand would break the naming rule, because the area would come before the verb.

| Area | Commands with their arguments |
| --- | --- |
| Markdown files and comments | `check-markdown [<path>...]`, `check-comments [<path>...]` |
| Tests | `scan-tests [<path>...]` with `--warnings` or `--list`, `scan-commit-tests <commit>`, `update-baseline`, `check-baseline <rev>` |
| Hooks of an agentic coding tool | `record-changed-files`, `check-files <path>...`, `check-changed-files`, `check-shell-command` with the command on stdin, `check-git-directory-paths <path>...` |
| Vendored copies and tools | `install-vendored-copy` with `--force`, `check-vendored-copy`, `suggest-tools` |
| Review records | `write-review-record`, `show-review-plan`, `check-push` with the refs of a push on stdin, `check-push <base>..<head>` |
| Mutation testing | `summarize-mutants --tool <tool> <report>` |

* The kind of a row of `scan-tests` is the rule ID of its finding, so a caller that needs the findings of one rule
  selects their rows. `--warnings` adds the warnings, and `--list` prints the rows `[test-file]`, `[support-file]`, and
  `[data-file]` and scans nothing.
* `check-comments` applies the rules that `[comments] rules` names, so a single rule of the comment convention needs no
  command of its own.
* `update-baseline` writes a missing baseline and lowers the counts of an existing one. `check-baseline <rev>` compares
  the baseline and the configuration file with a revision ([ADR 008](008-baseline-counts-that-only-fall.md)).
* The commands for the hooks follow [ADR 017](017-commands-without-knowledge-of-the-clients.md), the commands of the
  vendored copies and the tools follow [ADR 001](001-one-jar-for-the-hooks-and-checks.md) and
  [ADR 022](022-tools-that-the-profiles-name.md), and the commands of the review records follow
  [ADR 027](027-a-record-of-the-pushed-tip.md).
* Each row has the form `path:line: [kind] message`, or `path: [kind] message` and `[kind] message` without a line or a
  place. A command prints its findings and failures on stderr, and its other output on stdout. The commands for the
  hooks, `write-review-record`, and `show-review-plan` print their notes on stderr as well. Every command exits with the
  codes of ADR 017.
* The commands that read the configuration file of the worktree take `--root` and `--config`. The commands for the hooks
  and the commands of the review records read the configuration of a commit and take `--root` alone.
* The check of the rule sets and the writing of their documents are no commands, because no consumer runs them. The test
  class `CatalogCheckoutTest` checks the rule sets in `gradle test`, and `gradle :cli:writeCatalogDocuments` writes
  `docs/catalog/rules.md`. The commands of the glossary went to ai-slop with the glossary
  ([ADR 020](020-prose-left-to-ai-slop.md)).

## Consequences

* A new question adds a kind of row, not a command. A skill selects the rows by kind, such as `review-diff` with
  `scan-tests --warnings` and `review-tests` with the rows `[data-file]` of `scan-tests --list`.
* A removed command prints the usage and exits with 2. No alias keeps its name
  ([ADR 025](025-no-code-for-an-earlier-release.md)).
* `code-slop <command> --help` prints the arguments of a command, and `code-slop --help` lists all commands.
