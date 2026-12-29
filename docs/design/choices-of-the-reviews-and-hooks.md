# Choices of the reviews and hooks

The tables list choices of the maintainer that neither a published source nor a default of a tool nor a measurement
decides, each with an alternative that code-slop does not use. They cover the hooks, the reviews, the build, and the
releases, and [Choices of the checks](choices-of-the-checks.md) covers the checks.

## Hooks and push guard

| Choice | Alternative not taken | Where |
| --- | --- | --- |
| Without jq, the jar, or Java 25, a hook command prints a note and lets the call run. | A refusal of each call until the tool is installed, or one block at the end of a turn. | [ADR 017](../adr/017-commands-without-knowledge-of-the-clients.md) |
| `scan-commit-tests` runs in the Git hook `post-commit`, which cannot stop the commit. | `pre-commit`, which can stop it and which `--no-verify` skips. | [hook-checks.md](hook-checks.md) |
| A finding that stays in a file of the session blocks the end of each new turn once, also when no file changed. | A new block only after a file changed. | [ADR 003](../adr/003-end-of-a-turn-without-a-loop.md) |
| A check that fails counts as a finding and blocks, in `check-changed-files` for every check and in `check-files` for the test scan. | Exit code 2 for an error in a check, so that the call runs, and a block only for an unreadable file. | [ADR 016](../adr/016-issues-that-the-hook-commands-report.md) |
| `stop-texts` is off by default, so a finding in a Markdown file or a comment does not block the end of a turn. | A block for Markdown files and comments by default too. | [configuration.md](../consumers/configuration.md) |
| `[hook] stop = false` turns off the checks at the end of a turn, but not the notes or the blocking question of `review-documents`. | `stop = false` for the question too. | [configuration.md](../consumers/configuration.md) |
| For a merge commit, `scan-commit-tests` scans the test files that differ from the first parent. | No scan, or only of files that differ from every parent. | [hook-checks.md](hook-checks.md) |
| code-slop limits neither the size of a file nor the time of a Git call. In a hook of an agentic coding tool, the hook timeout of the tool ends a slow command. | A size limit and a timeout in code-slop. | [hook-checks.md](hook-checks.md) |
| The hook commands for Codex set a timeout of 600 seconds, the default of Codex. | No timeout entry, as for Claude Code. | [`.codex/hooks.json`](../../.codex/hooks.json) |
| `[hook] git-hooks-path` is `.githooks` by default. | No default, or the value of `core.hooksPath` in the clone. | [configuration.md](../consumers/configuration.md) |
| The push guard reads a command as text, so it also refuses a form on a line of a heredoc or of a quoted text with several lines. | A reading of the syntax tree of shfmt. Of the 127 commands from 2026-12-08 to 2026-12-27 that the guard refuses, 21 hold the form as a command in this tree. | [ADR 015](../adr/015-refusals-that-protect-the-push-check.md) |
| The guard protects the whole code-slop folder of the Git directory, also the session states. | Only the review records. | [ADR 015](../adr/015-refusals-that-protect-the-push-check.md) |
| The guard counts 13 programs, `sed -i`, `find -delete`, and a redirection as writes into this folder, so it refuses a copy out of it with `cp`. Other programs run. | `cp`, `ln`, and `rsync` as writes only when their last operand names the folder. | [push-guard.md](../reviews/push-guard.md) |
| The guard refuses `git -c core.hooksPath=<hooks folder>` but not `git config core.hooksPath <hooks folder>`. | A comparison of the value for both forms. | [push-guard.md](../reviews/push-guard.md) |

## Distribution and output

| Choice | Alternative not taken | Where |
| --- | --- | --- |
| code-slop has one implementation on the JVM, so each consumer needs Java. | A native binary for each platform, next to the jar that detekt needs. | [ADR 001](../adr/001-one-jar-for-the-hooks-and-checks.md) |
| `install-vendored-copy` writes no hook configuration and no Git hook. | A first version of a missing file, or a command that tests hook commands with sample events. | [install.md](../consumers/install.md) |
| By default, `install-vendored-copy` copies `review-tests` and `review-tests-diff`, but not `review-diff`, which writes the review records. | No default, as for `plugin-dir` and `skills-dir`. | [install.md](../consumers/install.md) |
| Every command prints its findings on stderr, except the warnings of `scan-tests --warnings`, which go to stdout. | stdout, as the Command Line Interface Guidelines advise for primary output. | [ADR 028](../adr/028-commands-of-the-cli.md) |
| Without a hard link, the wrapper script runs the jar by its path and prints no note. | A note on stderr. | [ADR 011](../adr/011-one-jar-per-run.md) |

## Review plan and records

| Choice | Alternative not taken | Where |
| --- | --- | --- |
| `check-push` refuses a push with an open finding, also a minor one. | A push with open minor findings. | [ADR 027](../adr/027-a-record-of-the-pushed-tip.md) |
| A binary file, such as a jar, needs no review unless it is the configuration file or a Git hook. | A review for each binary file. | [ADR 009](../adr/009-adversarial-review-before-a-push.md) |
| Only the verifier of a later review accepts a risk. Otherwise, the maintainer pushes with `--no-verify`. | A command such as `accept-risk`, or an acceptance by a critic of the first review. | [ADR 027](../adr/027-a-record-of-the-pushed-tip.md) |
| `write-review-record` records a new finding as open, without a message when the report gives another status. | A refusal of such a report. | [review-records.md](../reviews/review-records.md) |
| A review record stays in its clone, and `check-push` refuses a push of the refs below `refs/code-slop/`. | A shared ref with the record and its report, or an export and import. | [push-check.md](../reviews/push-check.md) |
| Code below a root folder `docs/` or `doc/` gets only the reviewer of documentation. | All four reviewers, as for other code. | [review-skills.md](../reviews/review-skills.md) |
| Deleted lines count, so the deletion of a file of 100 lines needs a full review. | One line for a deleted file. | [`Diffs.kt`](../../cli/src/main/kotlin/de/seuhd/codeslop/cli/review/Diffs.kt) |
| A renamed file counts as a deleted and an added file. | One line for an unedited file. | [`Diffs.kt`](../../cli/src/main/kotlin/de/seuhd/codeslop/cli/review/Diffs.kt) |
| `[review] exempt` is empty by default, so lock files and generated files count. | A count without lock files, which the reviewer of security still reads. | [require-review.md](../reviews/require-review.md) |
| A record leaves out the findings of the deterministic checks, so a push can pass while a check fails. | No record while a check reports an error in a changed file. | [`review-repo/SKILL.md`](../../plugins/code-slop/skills/review-repo/SKILL.md) |
| Without a tool for subagents, one session takes all roles, which the report states and the record does not. | A mark in the record and a note at the push. | [`review-repo/SKILL.md`](../../plugins/code-slop/skills/review-repo/SKILL.md) |

## Reviewers, findings, and reports

| Choice | Alternative not taken | Where |
| --- | --- | --- |
| A follow-up does not check closed or accepted findings again. | A rerun of their reproductions in the changed files. | [`review-rework/SKILL.md`](../../plugins/code-slop/skills/review-rework/SKILL.md) |
| `review-repo` starts four reviewers for a repository of any size. | More reviewers for a larger repository. | [`review-repo/SKILL.md`](../../plugins/code-slop/skills/review-repo/SKILL.md) |
| `review-repo` ranks entry points first, then code that writes, deletes, or starts processes, and then critical parts. | An order by the change history. | [`review-repo/SKILL.md`](../../plugins/code-slop/skills/review-repo/SKILL.md) |
| A reviewer never gets the findings of another reviewer. | Reviewers in sequence, each with the earlier findings, which takes longer. | [`review-repo/SKILL.md`](../../plugins/code-slop/skills/review-repo/SKILL.md) |
| A critic is never a reviewer of the findings that it checks. | A rerun of each reproduction by its own reviewer. | [`review-repo/SKILL.md`](../../plugins/code-slop/skills/review-repo/SKILL.md) |
| The prompt of a subagent holds its full brief. | The path of a file with the brief. | [`review-repo/references/briefs.md`](../../plugins/code-slop/skills/review-repo/references/briefs.md) |
| A container of a review gets the copy read-only and no network. | The options of the task of the repository, as in `review-tests`. | [`review-repo/SKILL.md`](../../plugins/code-slop/skills/review-repo/SKILL.md) |
| `review-tests` must confirm by a run only one finding of each rule for which a run can show the evidence. | A run for each finding. | [`review-tests/SKILL.md`](../../plugins/code-slop/skills/review-tests/SKILL.md) |
| `review-documents` starts one judge for each batch, which does not find every passage. | A second judge, which doubles the tokens. | [ADR 032](../adr/032-a-judge-for-the-content-of-an-adr.md) |
| In a file above 17,000 words, a judge reads the headings and the first, the last, every tenth, and the cited entries. | Several batches, or as many evenly spread entries as fit into one. | [`judge.md`](../../plugins/code-slop/skills/review-documents/references/judge.md) |
| A quote of a judge has at most 20 words. | The shortest quote that shows the finding. | [`judge.md`](../../plugins/code-slop/skills/review-documents/references/judge.md) |
| A finding is critical, major, or minor. A security hole is critical. An untested changed line is minor, or major in a check or guard. | A severity of a security hole by its impact, as in CVSS 4.0. | [`review-repo/references/briefs.md`](../../plugins/code-slop/skills/review-repo/references/briefs.md), [`review-diff/references/briefs.md`](../../plugins/code-slop/skills/review-diff/references/briefs.md) |
| A cause with effects at different places gives one finding for each effect. | One finding that names all places. | [`review-repo/SKILL.md`](../../plugins/code-slop/skills/review-repo/SKILL.md) |
| An exact version or a lock file pins a dependency. Only an action of an untrusted creator needs a commit ID, and only a downloaded program needs a checksum or a signature. | A hash for each action and image. | [`review.toml`](../../plugins/code-slop/rules/review.toml) |
| Each run of a review skill replaces the earlier report at the same path. Only a review record keeps a copy of its report. | A new name for the earlier report. | [files.md](files.md) |
| The skills write their reports to `build/code-slop/`, which `gradle clean` deletes. | A folder `.code-slop/` in the root. | [files.md](files.md) |

## Build and releases of code-slop

| Choice | Alternative not taken | Where |
| --- | --- | --- |
| At least 90% of the mutants on the changed lines must be killed, so all of them when there are fewer than 10. | For fewer than 10 mutants, a reason for each surviving one. | [ADR 012](../adr/012-mutants-on-the-changed-lines.md) |
| A score below 90% passes only for equivalent mutants in inlined Kotlin library code or class initialization. | Each equivalent mutant with its reason. | [ADR 012](../adr/012-mutants-on-the-changed-lines.md) |
| No CI job checks that the author ran `scripts/check-mutation-score.sh`. | A CI job that requires the table of scores. | [ADR 012](../adr/012-mutants-on-the-changed-lines.md) |
| PIT over every class runs weekly, and a release relies on the newest run. | A run before a release when Kotlin code changed since that run. | [release.md](../release.md) |
| PIT allows a test 3 times its normal time plus 4 seconds. | 1.25 times the normal time plus 4 seconds, the defaults of PIT. | [ADR 007](../adr/007-coverage-and-mutation-minimums.md) |
| The tests run in one JVM per two processors, also in CI. | Another number in CI. | [ADR 010](../adr/010-test-classes-in-parallel-processes.md) |
| The Gradle daemon has a heap of 2 GB, about 4 times the live data of a build. | 1.5 GB, about 3 times the live data. | [ADR 023](../adr/023-a-source-for-each-number.md) |
| The hooks of a checkout run the last built jar and print no note when it is older than the sources. | A note about the older jar. | [checkout.md](checkout.md) |
| Trailing commas in Kotlin are off. | Trailing commas, the default of ktlint. | [`.editorconfig`](../../.editorconfig) |
| The check of a background agent reports after 20 minutes without output. | 10 or 30 minutes. Of 1,326 agents from 2026-12-08 to 2026-12-27, 95% never paused for longer than 16.2 minutes. | [AGENTS.md](../../AGENTS.md) |
| A commit message has a subject of at most 72 characters and 1 to 5 bullets of at most 25 words on 2 lines. | A free-form body, as in Conventional Commits. | [AGENTS.md](../../AGENTS.md) |
| Administrators can bypass the required checks at each push to `main`. | No bypass, with a pull request for each commit. | [ADR 002](../adr/002-checks-of-the-build.md) |
| The versions are calendar versions, such as `YYYY-0M_rev1`. | Semantic versions. | [README.md](../../README.md#versioning) |
| `review-tests` runs on all tests before each release. | All tests only after a change of the rules, profiles, or skill, and otherwise the changed tests. | [release.md](../release.md) |
