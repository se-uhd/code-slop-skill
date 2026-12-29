# Upgrade from 2026-12_rev5

A repository that pins 2026-12_rev5 changes its tools, its configuration file, its rule IDs, its baseline, and its
texts in the upgrade commit, as step 3 of [Update a consumer](../release.md#update-a-consumer) states.
[Commands, hooks, and copies in an upgrade from 2026-12_rev5](upgrade-commands-from-2026-12_rev5.md) lists the changes
of the commands, the hooks, the vendored copy, and the review records.

## Tools

- Pin shfmt with `shfmt = '3.15.0'` in `[tools]` of `mise.toml` before `mise install` in step 4 of
  [Update a consumer](../release.md#update-a-consumer). `scan-tests` reads shell files through its syntax tree and
  fails when it needs to read one without shfmt ([Pin shfmt](install.md#pin-shfmt)).
- Pin Vale with `vale = '3.29.0'` in `[tools]` of `mise.toml`, and run it on the Markdown files where markdownlint runs,
  such as in the build and in CI. Vale checks the word limits that `check-markdown` checked
  ([Markdown files and comments](#markdown-files-and-comments)).

- Set detekt to 2.0.0-alpha.8 in a build that loads `code-slop-detekt`, which is built with this version.

## Configuration file and keys

- Move the configuration file `.claude/code-slop/code-slop.toml` to `code-slop.toml`, `.code-slop.toml`, or
  `config/code-slop.toml` before `install-vendored-copy` runs. The commands do not read a file at the old path, so
  its `[review] required = true` no longer counts. Move the file in the upgrade commit, because the hooks and
  `check-push` of this release find no configuration in a commit that holds only the old path.
- Rename `[vendor]` to `[install]`, `[exemptions] after` to `[suppressions] after`, `[tests.searches]` to
  `[tests.queries]`, the table `[searches]` of a profile to `[queries]`, and `pointers`, `pointer-lines`, and
  `max-pointer-lines` of `[comments]` to `references`, `reference-lines`, and `max-reference-lines`.
- Rename each `[tests.rules.<rule ID>]` to `[rules.<rule>]`, with the rule of the old rule ID in [Rule IDs](#rule-ids),
  and give a rule that the table turns off a reason that holds a letter. A table switches a rule with all its
  variations, and its options, such as `exclude`, apply to each variation.
- Rename all keys in one commit, because the commands for the hooks, the scan of `post-commit`, and `check-baseline`
  read the configuration of each commit as it is, so they report the keys of a parent from before the upgrade commit.
- Delete these keys and tables, which fail with exit code 2 as unknown keys:

  | Table | Keys and tables to delete |
  | --- | --- |
  | `[tests]` | `conventions` |
  | `[review]` | `witnessed`, `verify-lines`, `remind-commits`, `remind-hours` |
  | `[hook]` | `stop-blocks`, `commit`, `messages`, `posts`, `[[hook.post-tools]]` |
  | `[vendor]`, renamed `[install]` | `manifest`, `launcher`, `registrations`, `pi-extension`, `runner`, `catalog`, `languages` |
  | `[commit]` | the whole table ([Git hooks and commit checks](upgrade-commands-from-2026-12_rev5.md#git-hooks-and-commit-checks)) |
  | `[markdown]` | `line-length-skips-single-words`, `changelog-blank-line-ends-bullet`, `adr-bullets`, `adr-status-message`, `preface-is-section`, `[markdown.rule-index]` |
  | `[comments]` | `draft-flag` |
  | top level | `[session]`, `[writing]`, `[messages]`, `[glossary]`, `[vocabulary]` |

- Delete `config/markdown/limits.yml`, or the file that `[markdown] limits` names, which held the limits of
  `check-markdown`, and delete `limits`, `max-lines-advice`, and `rule-folder` from `[markdown]`. Move the settings of
  the changelog and of the architecture decision records into `[rules]`:

  | Entry of `config/markdown/limits.yml` | 2026-12_rev7 |
  | --- | --- |
  | `lastReleaseBeforeCap` or `recordDate` of the changelog | `[rules.keep-a-changelog] last-unchecked-release`, the newest release that the check skips |
  | `template` of `adr` | `[rules.architecture-decision-record] template`, unless the template is the first `template.md` in `docs/adr`, `doc/adr`, `docs/decisions`, and `doc/decisions` |
  | `minOptions` and `maxOptions` of `adr` | `min-options` and `max-options` of `[rules.architecture-decision-record]` |
  | `sections`, `versionPattern`, `maxBulletSentences`, and `sentencesAfter` of the changelog, and `fileName`, `numbered`, `maxSectionLines`, and `maxSectionWords` of `adr` | none: the check takes the sections and versions of Keep a Changelog, and the file names `001-name.md` |

- Order the sections of each release after `last-unchecked-release` in the changelog, and move each line outside a
  bullet into a bullet. The records of the check are the files in the folder of the template whose names start with a
  digit.
- `[review] short-lines` defaults to 100 instead of 30. Set `short-lines = 30` to keep the limit of 2026-12_rev5.
- The globs of `[review] instructions` match the instructions for an agent, `AGENTS.md` by default. Add the files that
  `show-review-plan` listed by name before, such as `CLAUDE.md` or the skills.
- While `keep-a-changelog` is enabled, `check-markdown` of the whole repository needs a `CHANGELOG.md`. Add the file,
  or turn the rule off in `[rules.keep-a-changelog]` with a reason.
- Add `adr-draft` to `[comments] references` to accept a reference to a draft architecture decision record, in place of
  `[comments] draft-flag` and `check-comments --drafts`.
- Add each generated file to `[tests] exclude` or `[comments] exclude` with a reason, because code-slop no longer finds
  generated files by `Code generated ... DO NOT EDIT.` or `@generated`.

## Rule IDs

- Rename each old rule ID of the table below in `[rules]`, in the suppression comments, and in the baseline, all in one
  commit, because `check-baseline` and the commands for the hooks read the baseline and the configuration of the base
  commit in their own rule IDs.
- Use the rule ID of the first column in a suppression comment and in a row of the baseline. A suppression comment
  covers each variation of its rule ID. In the baseline, add up the counts of the old rule IDs that one rule ID
  replaces.
- Use the rule of the second column as the key of `[rules]`, because `scan-tests` fails on a key with the rule ID of a
  variation, such as `[rules.fixed-wait]`. `sensitive-equality` keeps its rule ID, and its key moves to
  `[rules.fragile-test]`.

| Rule ID | Rule of `[rules]` | Replaces |
| --- | --- | --- |
| `architectural-violation` | `architectural-violation` | `dependencies-follow-layers`, `narrow-explicit-interfaces`, `variants-use-extension-path` |
| `architecture-decision-record` | `architecture-decision-record` | `decision-record-follows-template`, `decision-records-numbered-without-gaps` |
| `back-door-manipulation` | `fragile-test` | `system-test-calls-back-door`, `system-test-checks-back-door` |
| `change-detector-test` | `fragile-test` | `change-detector` |
| `dead-code` | `dead-code` | `no-unused-code` |
| `defect` | `defect` | `follow-contract-at-boundaries`, `follow-the-contract`, `handle-unusual-input`, `no-order-or-state-dependence` |
| `divergent-change` | `divergent-change` | `single-purpose-functions`, `single-responsibility-per-part` |
| `duplicated-code` | `duplicated-code` | `duplicated-tests`, `single-implementation-per-concept` |
| `failing-open` | `failing-open` | `fail-closed` |
| `fixed-wait` | `flaky-test` | `fixed-sleep`, `fixed-wait-to-settle` |
| `flaky-test` | `flaky-test` | `external-resource`, `parallel-tests-share-state`, `randomness-without-seed`, `retry-hides-flaky-test`, `uncontrolled-clock-or-locale` |
| `fragile-test` | `fragile-test` | `asserts-log-without-requirement`, `checks-generated-artifact-identifier`, `checks-structure-without-contract`, `compares-incidental-prose`, `double-instead-of-real-value`, `double-reads-arguments-by-position`, `proof-by-absent-log-line`, `repeats-production-text` |
| `incomplete-documentation` | `incomplete-documentation` | `document-where-readers-look` |
| `incomplete-fix` | `incomplete-fix` | `fix-every-place` |
| `incorrect-documentation` | `incorrect-documentation` | `documentation-matches-code` |
| `indirect-prompt-injection` | `injection` | `no-hidden-agent-instructions` |
| `injection` | `injection` | `outside-input-only-as-data` |
| `keep-a-changelog` | `keep-a-changelog` | `keep-a-changelog-format` |
| `magic-literal` | `magic-literal` | `named-values-and-visible-coupling` |
| `missing-authorization` | `missing-authorization` | `check-permission-on-every-path`, `endpoint-without-access-rule` |
| `mysterious-name` | `mysterious-name` | `precise-names-and-terms` |
| `neverfail-test` | `neverfail-test` | `always-passing-test`, `assertion-guarded-by-result`, `assertion-without-check`, `asserts-only-own-setup`, `broad-expected-failure`, `callback-assertion-never-runs`, `caught-assertion-in-double`, `double-discards-needed-data`, `expected-failure-around-several-statements`, `fixture-misses-failing-case`, `ignored-check-status`, `ignores-input-request-status`, `integration-test-mocks-subject`, `logs-instead-of-failing`, `mocks-behavior-under-test`, `name-does-not-match-assertion`, `race-bypasses-guard`, `runner-skips-test-form`, `runs-code-without-checking`, `sets-unit-configuration`, `skip-without-reason`, `swallowed-failure`, `tests-language-or-framework`, `verifies-own-interaction`, `weak-assertion-of-known-value` |
| `obvious-comment` | `obvious-comment` | `comments-narrate-test-steps`, `no-narrating-comment`, `no-repetition-in-documentation` |
| `order-dependent-test` | `flaky-test` | `order-dependent-tests` |
| `overcoupled-test` | `fragile-test` | `checks-calls-not-outcome` |
| `path-traversal` | `injection` | `contained-atomic-file-operations` |
| `production-logic-in-test` | `neverfail-test` | `boundary-from-production-constant`, `expected-from-code-under-test`, `harness-copies-production-sequence`, `logic-computes-expected-value`, `rewrites-own-expected-output`, `tests-copied-production-function` |
| `race-condition` | `race-condition` | `interruption-leaves-consistent-state`, `safe-concurrent-runs` |
| `sensitive-equality` | `fragile-test` | `compares-error-by-text` |
| `test-logic-in-production` | `fragile-test` | `production-code-only-for-tests` |
| `testing-implementation-details` | `fragile-test` | `reaches-into-internals`, `searches-source-text` |
| `unchecked-error` | `unchecked-error` | `check-every-call-result`, `report-errors-with-cause` |
| `uncontrolled-resource-consumption` | `uncontrolled-resource-consumption` | `limit-every-wait-and-resource` |
| `unpinned-dependency` | `unpinned-dependency` | `pin-and-verify-dependencies` |
| `untested-requirement` | `untested-requirement` | `data-row-without-test`, `derivation-without-golden-test`, `untested-documented-status` |
| `workaround` | `workaround` | `change-weakens-test`, `expected-value-follows-code`, `fix-the-cause`, `no-detour-around-constraint`, `no-weakened-check` |

- In the baseline, the name `suppression-comment` replaces `exemption-comment` for an unknown or unused suppression
  comment, which `[rules]` cannot turn off.
- Delete each suppression comment and each row of the baseline that names one of the rule IDs below, which this release
  removes. A suppression comment of `short-comment-lines` or `contract-has-doc-comment` stays, because these names are
  checks of `[comments] rules`.

| Rule set of 2026-12_rev5 | Removed rule IDs |
| --- | --- |
| `commits` | `conventional-commit-subject`, `short-commit-subject`, `no-period-after-subject`, `blank-line-after-subject`, `short-commit-body-lines`, `trailers-come-last`, `body-holds-only-bullets`, `short-commit-bullet`, `limited-number-of-bullets`, `short-summary-sentence` |
| `markdown` | `markdown-file-has-limits`, `short-prose-lines`, `file-within-line-limit`, `section-within-line-limit`, `rule-lists-match-front-matter`, `no-avoided-words-in-markdown` |
| `comments` | `comment-is-a-pointer`, `short-pointer`, `short-doc-comment`, `no-private-doc-comment`, `contract-has-doc-comment`, `short-comment-lines`, `document-each-parameter`, `short-generated-documentation`, `no-filler-in-comments`, `typed-characters-in-comments`, `no-unfinished-work-marker`, `name-target-not-position`, `no-avoided-words-in-comments` |
| `tests` | `unit-test-starts-infrastructure`, `controller-test-mocks-services`, `eager-test`, `focused-test`, `assertion-not-awaited`, `undiscovered-test`, `unread-large-snapshot`, `searches-console-for-log-level` |
| `review` | `keep-secrets-out`, which gitleaks decides |
| `writing` | each rule, such as `no-personification` and `plain-negation` |

## Baseline

- Convert the TSV baseline, by default `code-slop-baseline.tsv`, to CSV by hand, with the header `rule,file,count` and
  the columns in that order. Set `[tests] baseline` to its path, whose default is now `code-slop-baseline.csv`, and
  update each text that names the TSV baseline.
- Rename the rule IDs of its rows, and delete the rows of the removed rule IDs of [Rule IDs](#rule-ids).
- This release does not read a TSV baseline, so `check-baseline` and the commands for the hooks report the commit that
  converts the baseline as a move and as a raise of each row (step 6 of
  [Update a consumer](../release.md#update-a-consumer)).

## Glossary

- code-slop no longer reads a glossary. Install the plugin ai-slop, whose skills `write-repo-glossary`,
  `convert-repo-glossary`, and `check-repo-glossary` write, convert, and check `GLOSSARY.md`.
- Delete each call of `glossary` and `glossary --check` and the tables `[glossary]` and `[vocabulary]`
  ([Configuration file and keys](#configuration-file-and-keys)).

## Writing rules

- The rule set `writing` with its detectors and `rules/tropes-in-code.md` are gone, because ai-slop checks the prose of
  a repository ([ADR 020](../adr/020-prose-left-to-ai-slop.md)). Delete each suppression comment that names a writing
  rule.
- Delete the calls of `check-messages`, `check-text`, `writing`, and `tropes` from the hooks and the build.
- Delete `no-avoided-words-in-comments` from `[comments] rules`.
- Delete the skill `review-writing` from `[install] skills`, and review the prose with the skills `review-repo` and
  `review-diff` of ai-slop.
- code-slop holds no copy of the rules of ai-slop, so point each instruction that names such a copy, such as one for
  comments, to the plugin ai-slop.

## Markdown files and comments

- `check-markdown` checks no length. Run markdownlint, such as markdownlint-cli2, with MD013 for the line length that
  `config/markdown/limits.yml` named.
- Vale takes the place of the word limits: `maxWords` of a file becomes a rule of the kind `metric`, and `maxCellWords`
  and `maxBulletLines` become rules of the kind `occurrence` for a table cell and a list item. The vendored copy holds
  the rules of code-slop in `vale/CodeSlop` ([Word limits](check-markdown.md#word-limits)). A `.vale.ini` with
  `StylesPath` set to the folder `vale` of the vendored copy turns them on for the globs of
  `config/markdown/limits.yml`. Write a rule of the repository for another limit, with the source of the limit in its
  comment. `maxLines`, `maxSectionLines`, and `maxLinesTogether` have no successor.
- `CodeSlop.ListItemWords` applies to every release of the changelog. Put the line
  `<!-- vale CodeSlop.ListItemWords = NO -->` below the heading of the release that `last-unchecked-release` names, so
  that the older bullets keep their length.
- Put a blank line above each `---` that follows a line of text in an ADR or in the changelog. Without it,
  `check-markdown` reads the line of text as a heading, as CommonMark does.
- Write the anchor of GitHub in a comment that refers to a heading with a link, an image, an emoji, or emphasis in `_`,
  such as `docs/use.md#use-of-git` for `## Use of [git](git.md)`.
- In `[comments] rules`, `comment-is-a-reference` and `short-reference` replace `comment-is-a-pointer` and
  `short-pointer`.
- A comment `code-slop: follows <path>#<function> sha256:<hash>` is plain comment text, and `scan-tests` no longer
  compares the copy of a production function with its source. Run the production code in the test instead of a copy,
  as the fix of `production-logic-in-test` says, and delete the comment.
- Delete the detekt rule `OpenApiTextLength` from the rule set `code-slop-comments` of the `detekt.yml` of the
  repository, because Spectral checks the generated document.

## Languages

- `[tests] include` adds only files in Kotlin, Go, TypeScript and JavaScript, Swift, shell, and Python. A glob for the
  files of another language, such as TOML or YAML, adds no test any more, so delete it. A glob for Lua files added no
  test in 2026-12_rev5 either.
- A stub script in a test directory whose shebang names awk, Perl, sed, jq, or osascript is no longer a support file
  of the tests, and a Lua file, such as `cart_spec.lua`, is no longer a test file. No step is needed for either.
