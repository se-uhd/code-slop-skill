# code-slop

Agent Skills, hooks, and checks that catch tests that cannot fail when the behavior breaks, tests that fail when only
the implementation changes, tests that never run, and flaky tests. Its command line also checks Markdown files and
comments in the repositories that use it.

## Contents

- The test rule set in `plugins/code-slop/rules/tests.toml`, with rules such as `neverfail-test` ("Make the neverfail
  test fail when the behavior breaks"), and profiles that show each rule in one framework with a bad and a good example.
  [docs/catalog/rules.md](docs/catalog/rules.md) lists the rules.
- `code-slop-cli`, a self-contained jar that needs only a JDK 25 or later:
  - `scan-tests` checks test files in Kotlin, Go, TypeScript and JavaScript, Swift, and Bats against the rule set.
    Python tests and other shell tests get only the detectors for every language, which belong to `fragile-test`
    ([docs/consumers/scan-tests.md](docs/consumers/scan-tests.md));
  - the commands that the hooks of an agentic coding tool call ([Commands for the hooks](#commands-for-the-hooks));
  - `check-markdown` checks the changelog and the architecture decision records, and `check-comments` the comments,
    while the Vale rules in `plugins/code-slop/vale` limit the words of a Markdown file;
  - `summarize-mutants` summarizes a report of PIT, Stryker, or Gremlins;
  - `install-vendored-copy` copies the plugin and its skills into a repository without the plugin;
  - `suggest-tools` names the linters of the profiles that apply to a repository and that it neither runs nor declines
    ([docs/consumers/configuration.md](docs/consumers/configuration.md#tools)).
- The test review skills: `/code-slop:review-tests` for a repository and `/code-slop:review-tests-diff` for a change.
- The skills `/code-slop:review-repo` for a repository, `/code-slop:review-diff` for a change, and
  `/code-slop:review-rework` for its rework. Four independent reviewers try to break the code, each with the rule
  categories whose evidence it produces, such as functional correctness and robustness or the test rule set, and the
  skills report only findings with evidence. For a change, `code-slop show-review-plan` prints the review type, full or
  short by the number of changed lines, and the rule categories of the changed files, and the skill records each
  review for the check before a push.
- The review skills `/code-slop:review-comments` for a repository and `/code-slop:review-comments-diff` for a change,
  which apply the comment convention (below).
- The skill `/code-slop:review-documents`, which starts judge subagents that find the history in the Markdown documents
  that Git tracks or does not ignore, and decide for each document that records past events, such as a file of review
  findings or a finished plan, whether it stays or goes. The subagents also check whether each section of an
  architecture decision record answers the questions in the comments of the template.

## Install the plugin

Claude Code:

```text
/plugin marketplace add se-uhd/code-slop-skill
/plugin install code-slop
```

Codex accepts the same manifests:

```text
codex plugin marketplace add se-uhd/code-slop-skill
codex plugin add code-slop@code-slop
```

The repository root is a pi package. Install it from a release tag, and invoke a skill with `/skill:review-tests`:

```text
pi install git:github.com/se-uhd/code-slop-skill@<tag>
```

## Use it in a repository

A repository should pin one version of the jar and its checksum in `mise.toml`, as it pins other tools. A repository
that is a plugin or a pi package pins them in `.config/code-slop/mise.toml`
([docs/consumers/install.md](docs/consumers/install.md#version-of-code-slop-in-a-repository)):

```toml
"http:code-slop-cli" = { version = "2026-12_rev9", url = "https://github.com/se-uhd/code-slop-skill/releases/download/{{ version }}/code-slop-cli-{{ version }}.jar", checksum = "sha256:..." }
```

A repository with shell files also pins shfmt ([docs/consumers/install.md](docs/consumers/install.md#pin-shfmt)). The
jar needs Java 25 or later, and the wrapper script uses the Java that `mise.toml` pins when it is new enough. Without
mise, set `CODE_SLOP_JAR` to the jar
([docs/consumers/agent-clients.md](docs/consumers/agent-clients.md#run-a-check-from-a-script-or-a-git-hook)).

After `mise install`, `java -jar "$(mise where http:code-slop-cli)"/code-slop-cli-*.jar install-vendored-copy` copies
the plugin without its skills into the folder of `[install] plugin-dir`, which must be a folder of its own, and the
skills `review-tests` and `review-tests-diff` (or the skills in `[install] skills`) into each folder of
`[install] skills-dir`, from which the agentic coding tools of the repository read skills. These two keys have no
default. With the pin in `.config/code-slop/mise.toml`, both calls of mise need `-C .config/code-slop`. In CI,
`check-vendored-copy` fails when a vendored file was edited, deleted, renamed, or added, or comes from another version
([docs/consumers/install.md](docs/consumers/install.md#check-the-vendored-copy)). A Gradle build resolves the same jar
from the release ([docs/consumers/install.md](docs/consumers/install.md#version-of-code-slop-in-a-repository)). The
checks read `code-slop.toml`, `.code-slop.toml`, or `config/code-slop.toml` in this order. A repository must have at
most one of them, since every command fails otherwise. Each command that reads the file fails on a key that no command
and no skill reads ([ADR 025](docs/adr/025-no-code-for-an-earlier-release.md)). For `scan-tests`:

```toml
[tests]
exclude = [{ path = "generated/**", reason = "the build writes these tests" }]

[rules.neverfail-test]
exclude = ["models/**"]
reason = "the models read the constants by design"

[tests.queries]
calls = ["withText"]
present = ["toBeVisible"]
reason = "the helpers of the end-to-end tests find the posts by their text"
```

`[tests.queries]` declares the queries of the repository, test helpers that find the output by a text, with the keys
of `[queries]` in a profile and a `reason` ([docs/consumers/scan-tests.md](docs/consumers/scan-tests.md#tests)).

`scan-tests` reads every test file that Git lists, except the generated files and the third-party code that a language
declares, such as `node_modules`. Leave another vendored package out with an entry in `[tests] exclude` and its
reason. For a justified finding, add the suppression comment `code-slop: allow <rule ID> <reason>`. `update-baseline`
records the existing errors once, so that only new errors fail.

code-slop checks no commit message. [git-sumi](https://sumi.rs) checks the subject `type(scope): description` of
Conventional Commits 1.0.0, its length, its period, and the length of the body lines, as `config/sumi.toml` of this
repository configures it. The commit format check of ai-slop, which its skill `install-lint-hooks` installs, counts
the bullets and their words, as `.ai-slop/commit-format.json` of this repository configures it.

## Commands for the hooks

The hooks of an agentic coding tool call five commands with plain arguments: `record-changed-files` at the start of a
session, `check-shell-command` before a shell command, `check-git-directory-paths` before an edit or a patch,
`check-files` after an edit, and `check-changed-files` at the end of a turn. Each repository calls them from its own
hook configurations, and its Git hook `post-commit` should run `scan-commit-tests HEAD`
([docs/consumers/agent-clients.md](docs/consumers/agent-clients.md#commands-for-the-hooks)).

## Writing rules

code-slop has no writing rules of its own: [ai-slop-skill](https://github.com/se-uhd/ai-slop-skill) reviews the prose
of a repository, such as its comments, its messages, its commit messages, and its documents
([ADR 020](docs/adr/020-prose-left-to-ai-slop.md)), and its glossary skills write and check the glossary of a
repository.

The comment checks `comment-is-a-reference`, `short-reference`, and `short-doc-comment` of `[comments] rules` are a
convention without a rule ID ([ADR 018](docs/adr/018-rule-ids-from-established-terms.md)): Every comment outside a doc
comment must point to an architecture decision record, a document, or an external constraint. `[comments] languages`
turns them on.

## Check a JVM application against its TLA+ and Alloy models

The skills `write-statecharts` and `write-domain-model` and the library that checks TLA+ and Alloy models
against the code of a JVM application are in
[model-diagram-review-skill](https://github.com/se-uhd/model-diagram-review-skill).

## Documents

| Document | Reader | Content |
| --- | --- | --- |
| [docs/consumers/install.md](docs/consumers/install.md) | maintainer of a repository that uses code-slop | the pins of code-slop and shfmt, the vendored copy and its check in CI, and the strict verification of the release jars |
| [docs/consumers/agent-clients.md](docs/consumers/agent-clients.md) | maintainer of a repository that uses code-slop | the commands for the hooks with their arguments and exit codes, the hook commands that call them, the Git hooks, and the wrapper script for scripts |
| [docs/consumers/configuration.md](docs/consumers/configuration.md) | maintainer of a repository that uses code-slop | the configuration file, `[rules]`, `[tools]`, `[hook]`, and the suppression comments |
| [docs/consumers/scan-tests.md](docs/consumers/scan-tests.md) | maintainer or developer who runs `scan-tests` | the files that `scan-tests` reads, its output, `[tests]`, the options of a rule, the heuristic rules, and the baseline |
| [docs/consumers/scan-tests-limits.md](docs/consumers/scan-tests-limits.md) | maintainer or developer who runs `scan-tests` | the test frameworks without detectors, and the forms that the profiles miss |
| [docs/consumers/check-markdown.md](docs/consumers/check-markdown.md) | maintainer of a repository with a changelog or architecture decision records | `[markdown]`, the word limits, and the rules of the changelog and of the architecture decision records |
| [docs/consumers/check-comments.md](docs/consumers/check-comments.md) | maintainer who turns on `[comments]` | the comments that pass, the rules, the length of a comment line, and the doc comments of each language |
| [docs/consumers/upgrade-from-2026-12_rev5.md](docs/consumers/upgrade-from-2026-12_rev5.md) | maintainer of a repository that pins 2026-12_rev5 | the changes of the tools, the configuration, the rule IDs, the baseline, and the texts |
| [docs/consumers/upgrade-commands-from-2026-12_rev5.md](docs/consumers/upgrade-commands-from-2026-12_rev5.md) | maintainer of a repository that pins 2026-12_rev5 | the changes of the commands, the hook commands, the Git hooks, the copies, the mutation tools, and the review records |
| [docs/reviews/review-skills.md](docs/reviews/review-skills.md) | author of a change, and contributor of a review skill | the subagents of a review, their briefs, and the confirmation of a finding in a copy |
| [docs/reviews/review-records.md](docs/reviews/review-records.md) | author whose push needs a review record | the content and the store of a record, and the findings of a rework |
| [docs/reviews/review-reports.md](docs/reviews/review-reports.md) | author whose report `write-review-record` refuses | the scope and the findings that the command reads from a report, and its refusals |
| [docs/reviews/push-check.md](docs/reviews/push-check.md) | author whose push is refused, and contributor of `check-push` | the commits and configurations that the check reads, the decision by the tree of the tip, and the exempt changes |
| [docs/reviews/push-guard.md](docs/reviews/push-guard.md) | contributor who changes the push guard | the refused forms, the repositories where the guard applies, and how it reads a command |
| [docs/reviews/require-review.md](docs/reviews/require-review.md) | maintainer who sets `[review] required = true` | `[review]`, the threat model, and the forms and refs that the guard leaves open |
| [docs/design.md](docs/design.md) | contributor | the layers, the registries, the consistency check, the check interface, and the documents of the design |
| [docs/design/languages.md](docs/design/languages.md) | contributor who adds a language or changes the comment check | the comments and strings of each language, the configuration formats, and the lexers |
| [docs/design/files.md](docs/design/files.md) | contributor who reads a key or writes a file | the reading of TOML, the paths, the writes of a repository file, the skill reports, and the session state |
| [docs/design/hook-checks.md](docs/design/hook-checks.md) | contributor who changes a command that the hooks call | the checks after an edit, at the end of a turn, and after a commit |
| [docs/design/detectors.md](docs/design/detectors.md) | contributor who changes a detector | what each detector reads and decides, and where its exact rules are |
| [docs/design/checkout.md](docs/design/checkout.md) | contributor who works in this repository | the thresholds, the tests of the running time, the weekly PIT run, and the hooks of a checkout |
| [docs/design/mutation-testing.md](docs/design/mutation-testing.md) | contributor before a pull request | `scripts/check-mutation-score.sh`, the results that it reuses, its gaps, and its costs |
| [docs/design/choices-of-the-checks.md](docs/design/choices-of-the-checks.md) | maintainer of code-slop who asks whether a behavior of a check is on purpose | the choices of the maintainer about the checks of tests, comments, and Markdown files, each with an alternative that code-slop does not use |
| [docs/design/choices-of-the-reviews-and-hooks.md](docs/design/choices-of-the-reviews-and-hooks.md) | maintainer of code-slop who asks whether a behavior of a review or a hook is on purpose | the choices of the maintainer about the reviews, the hooks, the build, and the releases, each with an alternative that code-slop does not use |
| [docs/release.md](docs/release.md) | maintainer of code-slop | the steps of a release, the update of a consumer, and the test of a consumer branch |
| [docs/copy-tlc.md](docs/copy-tlc.md) | maintainer of code-slop | the steps to pin a new version of TLC |
| [docs/roadmap.md](docs/roadmap.md) | maintainer of code-slop | the open work after 2026-12_rev9 |
| [docs/catalog/rules.md](docs/catalog/rules.md) | maintainer of a repository that uses code-slop, and contributor | the rules of the rule sets, generated from `plugins/code-slop/rules/` and the profiles |
| [docs/adr/](docs/adr/) | contributor | the architecture decision records |

## Build

The build needs only [mise](https://mise.jdx.dev):

```sh
mise -C .config/code-slop install
gradle build
```

`gradle build` compiles with warnings as errors and runs ktlint, detekt, the tests, the coverage check, CPD,
`scan-tests` on the tests in this repository, `check-markdown`, `check-comments`, markdownlint-cli2 and Vale on the
Markdown files, the check of the rule sets, and TLC on the TLA+ model of `check-changed-files` in `cli/src/test/tla/`.
CI also runs PIT, the commit message check, and Qodana. The conventions are in [AGENTS.md](AGENTS.md), and the design is
in [docs/design.md](docs/design.md).

## Versioning

The project uses CalVer: `YYYY-0M` for the first release of a month, then `YYYY-0M_rev1`,
`YYYY-0M_rev2`, and so on. Each release is a Git tag, and its assets are the jars `code-slop-cli` and
`code-slop-detekt` with their SHA-256 checksums. [docs/release.md](docs/release.md) lists the
steps to publish a release and to update a repository that uses code-slop.

## License

MIT, see [LICENSE](LICENSE).
