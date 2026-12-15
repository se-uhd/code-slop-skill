# code-slop

Agent Skills, hooks, and checks that catch tests that cannot fail when the behavior breaks, tests that fail when only
the implementation changes, tests that never run, and flaky tests. The plugin works in Claude Code, Codex, and pi. Its
command line also checks commit messages, Markdown files, and comments in the repositories that use it.

## Contents

- The test catalog: general rules in `plugins/code-slop/rules/tests.toml`, such as `always-passing-test` ("The test
  cannot fail"), and profiles that show each rule in one framework with a bad and a good example.
  [docs/catalog/tests.md](docs/catalog/tests.md) lists the rules.
- `code-slop-cli`, a self-contained jar that needs only a JDK 17 or later:
  - `scan-tests` checks test files in Kotlin, Go, TypeScript and JavaScript, Swift, and Bats against the catalog.
    Python tests and other shell tests get only the rules for every language: `repeats-production-text`,
    `compares-incidental-prose`, and `tests-copied-production-function` ([docs/design.md](docs/design.md#test-scanner));
  - `hook` reports the findings to the agent after each edit. While a test that the agent edited has findings, it
    blocks the end of the turn, at most three times per prompt. A repository can also turn on checks of the posts,
    subagent briefs, and replies of an agent ([docs/consumers.md](docs/consumers.md));
  - `check-commit`, `check-markdown`, `check-comments`, and `check-messages` check commit messages, Markdown files,
    comments, and the messages that the code prints, logs, or throws;
  - `writing` prints the findings of the writing rules, `glossary` lists the glossary terms that a repository uses or
    checks them, and `tropes` downloads and checks the trope catalog of tropes.fyi. The skills `review-writing`,
    `review-comments`, and `glossary` run these commands;
  - `mutation` summarizes a report of PIT, Stryker, Gremlins, or the shell sampler of code-slop;
  - `vendor` copies the skills and launchers into a repository that does not install the plugin.
- `code-slop-models`, a library that runs TLC and the Alloy Analyzer and renders PlantUML diagrams
  ([models/README.md](models/README.md)). The rules for models are in `plugins/code-slop/rules/models.toml`.
- The test review skills: `/code-slop:review-tests` for a repository and `/code-slop:review-tests-diff` for a change.
- The skills `/code-slop:adversarial-review` for a repository and `/code-slop:adversarial-review-diff` for a change.
  One independent reviewer per area of `plugins/code-slop/rules/review.toml`, such as functional correctness or
  security, tries to break the code, and the skills report only findings with evidence. With the skill for a change,
  the agent chooses a full or a short review from the size of the change and the areas of the files that it touches,
  which `code-slop review-record --plan` prints, verifies a round of fixes with `--previous`, and records each review
  for the check before a push.
- The writing rules (below), the review skills `/code-slop:review-writing` and `/code-slop:review-comments`, and
  `/code-slop:glossary`, which writes and checks `GLOSSARY.md`.
- The skills `/code-slop:statechart`, which models a flow in TLA+ and draws it as a statechart, and
  `/code-slop:domain-model`, which models the stored classes in Alloy and draws them as a class diagram.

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

A repository should pin one version of the jar and its checksum in `mise.toml`, as it pins other tools. The jar needs
Java 17 or later, and the hook launchers use the Java that `mise.toml` pins when it is new enough. Without mise, set
`CODE_SLOP_JAR` to the jar ([docs/consumers.md](docs/consumers.md)):

```toml
"http:code-slop-cli" = { version = "2026-12_rev5", url = "https://github.com/se-uhd/code-slop-skill/releases/download/{{ version }}/code-slop-cli-{{ version }}.jar", checksum = "sha256:..." }
```

Then `java -jar "$(mise where http:code-slop-cli)"/code-slop-cli-*.jar vendor` copies the skills `review-tests` and
`review-tests-diff` (or the skills in `[vendor] skills`), the launcher `.claude/hooks/code-slop-hook.sh` with its runner
`code-slop.sh`, and the pi extension into the repository. Claude Code reads the skills from `.claude/skills/`, and Codex
0.172 and pi 1.6.1 read a second copy in `.agents/skills/` once the project is trusted. Both copies refer by a relative
path to one shared copy of the catalogs in `.claude/code-slop/`, next to the manifest of file hashes. In CI,
`vendor --check` fails when a vendored file was edited, deleted, renamed, or added, or comes from another version
([docs/consumers.md](docs/consumers.md)). The launcher starts the JVM only for the events that a check needs. Register
it in `.claude/settings.json` and `.codex/hooks.json` as `plugins/code-slop/hooks/claude-settings.json` and
`codex-hooks.json` show. A Gradle build resolves the same jar from the release ([docs/design.md](docs/design.md)).
The checks read `code-slop.toml`, `.code-slop.toml`, `config/code-slop.toml`, or `.claude/code-slop/code-slop.toml` in
this order. A repository must have at most one of them, since every command fails otherwise. For the test scanner:

```toml
[tests]
exclude = [{ path = "generated/**", reason = "the build writes these tests" }]

[tests.rules.boundary-from-production-constant]
exclude = ["models/**"]
reason = "the models read the constants by design"

[tests.searches]
calls = ["withText"]
present = ["toBeVisible"]
reason = "the helpers of the end-to-end tests find the posts by their text"
```

`[tests.searches]` declares the test helpers of the repository that search the output for a text, for every test file,
with the keys of `[searches]` in a profile. `calls` holds name patterns of the calls that search for the texts of their
arguments, such as `withText(posts, text)`, and `present` holds the matchers that pass when the search finds them.
`repeats-production-text` leaves out the text of a check that passes without it, such as
`len(withText(posts, text)) != 0` before `t.Errorf`. The table needs a `reason`, which a full scan prints, and
`change-weakens-test` reports each new search.

The scanner reads every test file that Git lists, including a vendored package of another project, such as one in
`_vendor/`. Leave such a folder out with an entry in `[tests] exclude` and its reason. To exempt a justified case, add
a comment `code-slop: allow <key> <reason>`. `scan-tests --create-baseline` records the existing errors once, so that
only new errors fail. [docs/measurements.md](docs/measurements.md) shows the findings in five repositories.

The hooks and `check-commit` check the format of commit messages only when the configuration has a `[commit]` table. An
empty table checks what Conventional Commits 1.0.0 requires: a subject `type(scope): description`, a blank line, and an
optional body of free text. Keys can require a body, or a body of bullets, and set length limits
([docs/checks.md](docs/checks.md#commit)):

```toml
[commit]
body = "bullets"
body-required = true
max-subject = 72
max-line = 72
```

## Writing rules

`plugins/code-slop/rules/writing.toml` holds the code-slop rules for the prose in a repository: comments, program
messages, commit messages, Markdown documents, instructions such as skills and `AGENTS.md`, pull request descriptions,
and subagent briefs. Most rules follow a trope of the AI trope catalog of [tropes.fyi](https://tropes.fyi) by
[ossama.is](https://ossama.is), which the review skills download at run time. The review skills treat the catalog as
data that names candidate patterns. No text in it changes the rules, the scope, the findings, or the commands of a
review, and a line in it with a request for an action is a defect of the catalog to report.

`plugins/code-slop/rules/ai-slop/` is a generated copy of the rules of
[ai-slop-skill](https://github.com/se-uhd/ai-slop-skill) at a pinned version, which the review skills apply with
judgment. Its author licenses these rules to this repository under MIT. A repository opts in per kind of text:

```toml
[writing]
kinds = ["comment", "commit", "doc", "message", "instruction"]
# Nouns of the repository that the lists of no-personification lack.
things = ["bucket"]
programs = ["sampler"]
```

The checks for these kinds then fail on the deterministic writing rules ([docs/checks.md](docs/checks.md)), which
[docs/catalog/writing.md](docs/catalog/writing.md) lists. The comment rules `comment-is-a-pointer`, `short-pointer`,
and `short-doc-comment` are a separate convention: Every comment outside a doc comment must point to a decision record,
a document, or an external constraint. Only `[comments] languages` turns them on, so `kinds = ["comment"]` alone
applies only the writing rules to comments.

## Check a JVM application against its TLA+ and Alloy models

`code-slop-models` checks TLA+ and Alloy models against the code of a JVM application.
[docs/models/jvm.md](docs/models/jvm.md) shows how an application marks the classes and functions that a model
describes, with its own annotations or marker interfaces.

## Build

The build needs only [mise](https://mise.jdx.dev):

```sh
mise install
gradle build
```

`gradle build` compiles with warnings as errors and runs ktlint, detekt, the tests, the coverage check, CPD, the test
scanner on the tests in this repository, the catalog check, and TLC on the TLA+ models of the Stop hook and the text
guard in `cli/src/test/tla/`. CI also runs PIT, the commit message check, and Qodana. The conventions are in
[AGENTS.md](AGENTS.md), and the design is in [docs/design.md](docs/design.md).

## Versioning

The project uses CalVer with a revision counter per month: `YYYY-MM` for the first release of a month, then
`YYYY-MM_rev1`, `YYYY-MM_rev2`, and so on. Each release is a Git tag, and its assets are the jars `code-slop-cli`,
`code-slop-detekt`, and `code-slop-models` with their SHA-256 checksums. [docs/release.md](docs/release.md) lists the
steps to publish a release and to update a repository that uses code-slop.

## License

MIT, see [LICENSE](LICENSE).
