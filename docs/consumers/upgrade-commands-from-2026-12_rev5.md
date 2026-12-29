# Commands, hooks, and copies in an upgrade from 2026-12_rev5

A repository that pins 2026-12_rev5 changes the calls of the commands, its hooks, its vendored copy, and its review
records in the upgrade commit, as step 3 of [Update a consumer](../release.md#update-a-consumer) states.
[Upgrade from 2026-12_rev5](upgrade-from-2026-12_rev5.md) lists the changes of the tools, the configuration file, the
rule IDs, the baseline, and the texts.

## Commands and flags

Replace each command of 2026-12_rev5 in the build, CI, the Git hooks, and the scripts, because the old command names
have no aliases:

| 2026-12_rev5 | 2026-12_rev7 |
| --- | --- |
| `check-commit --message-file <file>` | `git-sumi --config <file> --file <file>` ([Git hooks and commit checks](#git-hooks-and-commit-checks)) |
| `check-commit --range <range>` | git-sumi for each commit of the range ([Git hooks and commit checks](#git-hooks-and-commit-checks)) |
| `scan-tests --candidates` | `scan-tests --warnings` |
| `scan-tests --create-baseline` | `update-baseline`, which writes a missing baseline |
| `scan-tests --update-baseline` | `update-baseline` |
| `scan-tests --check-baseline-against <rev>` | `check-baseline <rev>` |
| `scan-tests --list`, `scan-tests --list-data` | `scan-tests --list` |
| `vendor` | `install-vendored-copy` |
| `vendor --check` | `check-vendored-copy` |
| `review-record --kind full`, `short`, or `verify` | `write-review-record --type full`, `short`, or `follow-up`, without `--run` |
| `review-record --plan` | `show-review-plan` |
| `check-review --pre-push <remote> <url>` | `check-push <remote> <url>` |
| `check-review <base>..<head>` | `check-push <base>..<head>` |
| `mutation --tool <tool> <report>` | `summarize-mutants --tool <tool> <report>` |
| `glossary` | the skill `write-repo-glossary` of ai-slop |
| `glossary --check` | the skill `check-repo-glossary` of ai-slop |
| `version` | `--version` |
| `hook` | the commands for the hooks ([Commands and configurations of the hooks](#commands-and-configurations-of-the-hooks)) |

Delete each call of `check-markdown --fix`, `check-markdown --only`, `check-comments --drafts`, `check-messages`,
`check-text`, `writing`, `writing-rules`, `catalog`, `tropes`, `scan-tests --update-follows`, `mutation --targets`,
`mutation --list-unmutated`, `mutation --list-shard`, and `mutation --run`, which this release does not replace.

## Output of the commands

- Each row of a command has the form `<place>: [<kind>] <message>`, a refusal of the push guard has the form
  `[<kind>] <reason>` without a place, and a usage error prints `code-slop <command>: [<kind>] <message>`, such as
  the kind `usage-error` or `unknown-option`. Adapt each script that reads the output.
- The kinds of the rows include those in this table, and the documents of `docs/consumers/` and `docs/reviews/` list
  the others:

  | Commands | Kinds |
  | --- | --- |
  | the commands for the hooks | `blocking-issues` |
  | the push guard | `no-verify-option`, `hooks-path-change`, `code-slop-folder-change` |
  | `check-markdown` | `missing-status`, `skipped-adr-number`, `duplicate-adr-number` |
  | `check-comments` | `comment-that-is-not-a-reference`, `long-comment-line` |
  | `install-vendored-copy`, `check-vendored-copy`, `suggest-tools` | `differing-copy`, `extra-file`, `written-file`, `tool` |
  | the commands of the review records, `check-push` | `open-issue` |
  | `scan-tests`, `scan-commit-tests`, the baseline commands | `unused-suppression-comment`, `raised-baseline-count`, in place of `[exemption-comment]` and `[change-weakens-test]` |

- `scan-tests --list` prints the rows `[test-file] <path>`, `[support-file] <path>`, and `[data-file] <path>` in place
  of bare paths, so a script that reads them drops the kind.
- `summarize-mutants` prints only rows with a kind: `mutant-count`, `mutation-score`,
  `test-that-passes-with-every-mutant` or `unknown-mutant-killing-tests`, and `surviving-mutant`.
- `write-review-record` prints `[record-id] <ID>`.

## Commands and configurations of the hooks

- Delete the launcher `code-slop-hook.sh`, the pi extension, and every hook group of `.claude/settings.json` and
  `.codex/hooks.json` that calls `code-slop-hook.sh`, with or without `--session`. With such a group left, Claude Code
  shows a permission prompt for each shell command and edit once the launcher is gone, and Codex refuses the call. Then
  delete the state files `guard`, `reminders.json`, and `reminders.lock` of 2026-12_rev5 in
  `<git-common-dir>/code-slop/` from a terminal, since the push guard refuses this change to an agent.
- The end of a turn no longer names unpushed commits, pushes without a review record, or a change of the push hooks,
  which the launcher of 2026-12_rev5 named. The push guard and the `pre-push` hook protect a push, and a push that
  skips the hook goes unreported ([ADR 015](../adr/015-refusals-that-protect-the-push-check.md)).
- Call the commands for the hooks from the hook configurations, with one hook command per hook that reads the event with
  jq, and with the arguments and the handling of the exit codes in
  [Commands for the hooks](agent-clients.md#commands-for-the-hooks) and
  [Call the commands from an agentic coding tool](agent-clients.md#call-the-commands-from-an-agentic-coding-tool).

## Git hooks and commit checks

- Add the Git hook `post-commit` with `scan-commit-tests HEAD`, beside the `pre-push` hook of
  [Vendored copies](#vendored-copies) with `[review] required = true`. In CI, call `check-baseline <rev>`.
- code-slop checks no commit message. Delete `[commit]` and each call of `check-commit`. For a body of bullets, run
  the `commit-msg` hook that `install-lint-hooks` of ai-slop installs.
- git-sumi checks the subject, its length, its period, and the length of the body lines. Pin git-sumi in `mise.toml`
  with the checksum of each platform, and write the subject rules of the repository into a configuration of git-sumi,
  as `config/sumi.toml` of code-slop does.
- Run `git-sumi --config <file> --file "$1" || exit 1` in `commit-msg`, and in CI for each commit of the range that is
  no merge and no commit of a bot, as `.github/workflows/run-build.yml` of code-slop does. Start git-sumi without
  `exec`, so that the line that `install-lint-hooks` of ai-slop appends to `commit-msg` runs after it.

## Vendored copies

1. Write `[install] plugin-dir`, the folder of the copy of the plugin, and `skills-dir`, a list of the folders of the
   skills. Neither has a default, and `skills-dir` may be missing only with `skills = []`. `plugin-dir` must be a
   folder of its own, because `install-vendored-copy` deletes each file in its `hooks/`, `rules/`, `profiles/`,
   `mutation/`, and `vale/` that is not a copy. While `<plugin-dir>/hooks/run-code-slop.sh` of an earlier copy is
   missing, both commands refuse a `plugin-dir` with such a file, or with another `.gitattributes`, and report each as
   `foreign-file`. For the layout of 2026-12_rev5, write `plugin-dir = ".claude/code-slop"`, not `".claude"`, whose
   `hooks/` can hold the hook scripts of the project, and `skills-dir = [".claude/skills", ".agents/skills"]`.
2. Delete the TSV manifest, by default `.claude/code-slop/vendor.tsv`, and each copy in it, such as the launcher, the
   extension, the wrapper script `.claude/hooks/code-slop.sh` with its `.gitattributes`, the copied `pre-push` hook,
   and the folder `.claude/code-slop/catalog/`. `install-vendored-copy` reads no manifest and deletes no file outside
   the directories of its copy. Then run `install-vendored-copy`, which overwrites or deletes a file with content that
   HEAD does not hold only with `--force`, and commit these changes together. It writes the copy of the plugin without
   its skills to `plugin-dir`: `hooks/run-code-slop.sh`, `hooks/pre-push`, `rules/`, `profiles/` with every profile,
   `mutation/`, `vale/`, and a `.gitattributes`. In a skills folder, it writes and deletes only in the folders of the
   skills of `[install] skills`. It keeps the folder of another code-slop skill, such as a skill of another plugin with
   the same name.
3. Call the wrapper script `<plugin-dir>/hooks/run-code-slop.sh` in the hook commands, the Git hooks, the build, CI,
   and the scripts, and run `check-vendored-copy` through it in place of `vendor --check`.
4. With `[review] required = true`, the repository writes its own Git hook `pre-push` in `[hook] git-hooks-path`, an
   executable file with the lines `#!/bin/sh` and `exec sh <plugin-dir>/hooks/pre-push "$@"`, and deletes the hook
   `code-slop-pre-push`. A `pre-push` of the repository with more steps runs
   `sh <plugin-dir>/hooks/pre-push "$@" || exit 1` with the standard input of the hook. Add or keep the mise
   `[hooks] postinstall` that sets `core.hooksPath` to that directory, which no command checks any more.
5. Run `suggest-tools` once, since `install-vendored-copy` no longer runs it.
6. Leave the skill copies out of a check of the line length of Markdown files: A copy names `plugin-dir` by a
   longer path than the plugin, so a line can exceed the 120 characters of the plugin.
7. Remove the files `.code-slop-<n>.tmp` that killed writes of 2026-12_rev5 left, which no command removes.

## Mutation testing

- The mutation adapter of PIT has the ID `pitest` in place of `pit`, and its guide is in `mutation/pitest/`. Pass
  `--tool pitest` to `summarize-mutants`, and run `install-vendored-copy` again.
- The shell sampler and the commands that list the classes of PIT for a change, a shard, or a full run have no
  successor. Delete each call of them and each script that calls them, such as a copy of `mutation-run.sh`.

## Review records and skills

- This release ignores a review record of 2026-12_rev5, which holds `run`, `witnessed`, `client`, `session`,
  `subagents`, `cost`, or `findings`, with a note. Move these records away, and review their commits again (step 7 of
  [Update a consumer](../release.md#update-a-consumer)).
- A new record holds its findings under the key `issues` of `record.json` in place of `findings` and leaves out the
  other keys of that list, so 2026-12_rev5 counts it as changed.
- `--type` and the plan line `type:` replace `--kind` and `kind:`, and the review type `follow-up` replaces `verify`.
- `show-review-plan` prints the line `categories:` in place of `areas:`, with `tests` for the test rule set. A report
  has the lines `Categories:` and `Verdict:` in place of `Areas:`, and it numbers its findings `I<n>` in place of
  `F<n>`, because `write-review-record` reads no heading `### F<n>.`.
- The rule categories `security`, `maintainability`, and `root-cause` replace `safety-and-security`,
  `maintainability-and-readability`, and `fixes-at-the-root-cause`.
- Rename the skills in `[install] skills` and in the slash commands, and add each skill that the repository uses:

  | 2026-12_rev5 | 2026-12_rev7 |
  | --- | --- |
  | `adversarial-review` | `review-repo` |
  | `adversarial-review-diff` | `review-diff` |
  | `adversarial-review-diff --previous <record>` | `review-rework <record>` |
  | `review-comments --diff` | `review-comments-diff` |
  | `glossary` | `write-repo-glossary` of ai-slop |
  | `glossary --convert` | `convert-repo-glossary` of ai-slop |
  | `glossary --check` | `check-repo-glossary` of ai-slop |

- Drop `--disprovers` from the calls of `review-repo` and `review-diff`, which start one critic per batch of at most 20
  findings.
- Delete each call of `review-record --accepted` and `review-record --fixed`, which have no successor. A follow-up, or
  a full review with `--previous`, accepts a finding in its own record when the verifier confirms the reason, and a
  maintainer who accepts a risk that the verifier does not confirm pushes from a terminal with `git push --no-verify`.
- A follow-up covers fewer than `[review] short-lines` changed lines, and a larger rework needs
  `review-diff --previous <record>`.

## Java, Gradle, and the models library

- The jars target Java 25, and the wrapper script needs Java 25 or later. Move the Java pin of the repository, and of
  the Gradle that loads the detekt jar, to Java 25.
- The library `code-slop-models`, the rule set `models`, and the skills `statechart` and `domain-model` moved to
  [model-diagram-review-skill](https://github.com/se-uhd/model-diagram-review-skill), which has releases of its own.
  Delete `statechart` and `domain-model` from `[install] skills`, and install the plugin `model-diagram-review`. In a
  repository without a plugin system, run `scripts/install-skills.sh <project root> <skills folder>...` of a checkout
  of model-diagram-review-skill at a release tag, which copies the skills `write-statecharts` and `write-domain-model`
  and their rule set. A skill folder copied alone does not find the rule set. Move the keys of a table `[models]` of the
  configuration file, such as `tla` and `statecharts`, to the top level of `model-diagram-review.toml`, before any
  table, as the README of model-diagram-review-skill shows, because code-slop fails on the table
  ([ADR 025](../adr/025-no-code-for-an-earlier-release.md)).
- In the build of the models, declare `de.seuhd.modeldiagramreview:model-diagram-review` with its own version in place
  of `codeSlop.models`, resolve it from an Ivy repository for the group `de.seuhd.modeldiagramreview` below
  `https://github.com/se-uhd/model-diagram-review-skill/releases/download`, and give it a component in
  `gradle/verification-metadata.xml` in place of `code-slop-models`, as the README of model-diagram-review-skill
  shows. Replace the package `de.seuhd.codeslop.models` with `de.seuhd.modeldiagramreview` in the imports and in the
  main class of the class diagram tasks, and `-PcodeSlopReleases` with `-PmodelDiagramReviewReleases` for a build of
  the library before its release.
- The Gradle task `copyReleaseJars` of code-slop-skill replaces `localRelease`, so a script that tests a build before
  its release calls `gradle copyReleaseJars`.
