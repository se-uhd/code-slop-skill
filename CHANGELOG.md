# Changelog

Notable changes to code-slop. The project uses CalVer with a revision counter per month (`YYYY-MM_revN`), as described
in the README. Every release is also a Git tag.

## [Unreleased]

### Added

- The writing rules W1 to W52 of `rules/writing.toml` check the prose of a repository by kind of text, after the tropes
  of tropes.fyi, and a repository opts in per kind with `[writing] kinds` (ADR 014).
- The kind `instruction` covers the skills, `AGENTS.md`, `CLAUDE.md`, the rules of `.claude/`, and the prose fields of
  the catalogs. `check-markdown` and `catalog --check` apply its rules when `[writing] kinds` names it.
- W3 limits the sentences of instructions and briefs to 35 words, and W24 refuses a repository, a record, or a rule as
  the subject of a verb of a person. Both refuse a brief in the hooks.
- The heuristic rules W48 to W52 report long sentences, light verbs, passives without an actor, sentences that announce
  a list, and abbreviations without a definition in instructions and briefs.
- `check-messages` checks the messages of the code, and the checks of comments, Markdown files, and commit messages
  apply the writing rules of their kind.
- `gradle syncWritingRules` copies the selected rules of ai-slop-skill at a pinned version into `rules/ai-slop/`, and
  `writingRulesCheck` fails when the copy no longer matches that version.
- `code-slop writing` reports the writing rules with candidates, `code-slop glossary` lists and checks the terms of a
  repository, and `code-slop tropes` fetches the trope catalog of tropes.fyi.
- `code-slop tropes --file <file>` checks local copies of the trope catalog as a download and as UTF-8, with the white
  space of `fetch_tropes.py`, and prints the same hash. The review skills pass `--tropes` through it.
- The review skills treat the trope catalog as data, and a review reports a line of the catalog that asks for an action
  as a defect of the catalog and does not follow it.
- The skills `/code-slop:review-writing` and `/code-slop:glossary`, and the trope catalog in `review-comments`.
- The skills `/code-slop:adversarial-review` and `/code-slop:adversarial-review-diff` review a repository or a change
  with one reviewer per area of `rules/review.toml` and a pass that tries to disprove each finding.
- The adversarial review has a reviewer for fixes at the root cause. It reports workarounds, shortcuts, weakened
  checks, and detours, and each fix that the review proposes removes the cause of its defect.
- `vendor` refuses a list of skills that names a skill without the skill that it reads, such as `review-tests-diff`
  without `review-tests`.
- `[vocabulary] glossary` adds the rows of a glossary whose scope starts with `Retired`, the word of ai-slop for
  retired vocabulary, to the avoided words.
- `[writing] exclude` leaves out vendored or generated text only with a reason per path, and `code-slop writing` names
  each path that it leaves out.
- The kinds `post`, `brief`, `report`, and `reply` of the texts of a session, `candidate-kinds` of a writing rule, and
  `code-slop writing --as <kind>`, which reads files as texts of a kind.
- The repository has a Gradle build with the subprojects `cli` (artifact `code-slop-cli`) and `models` (artifact
  `code-slop-models`), and a `mise.toml` that pins Java, Gradle, and TLC.
- The manifests of the Claude Code plugin and of the pi package, and the MIT license.
- The interface `Check` connects the checks of commit messages, Markdown files, and comments to the command line and
  to the hook dispatcher, with the exit codes 0 for clean, 2 for violations, and 1 for a check that failed.
- `code-slop.toml` in the root of a repository configures the checks, and the command line reads its TOML without a
  dependency.
- `scan-tests` checks test files in Kotlin, Go, TypeScript and JavaScript, Swift, and shell against the test catalog.
- `scan-tests` accepts the exemption comment `code-slop: allow <ID> <reason>`, a baseline that may only fall, and hashes
  of the production functions that a test-side copy follows.
- The test catalog has general rules in `plugins/code-slop/rules/tests.toml`, which name no language or tool, and
  profiles for 16 frameworks with a bad and a good example per detector.
- `catalog --check` keeps the layers apart, and `docs/catalog/tests.md` is generated from the rules and profiles.
- `hook` dispatches the events of Claude Code, Codex, and pi after a tool call and at the end of a turn.
- The Stop hook blocks the end of a turn while the test files that the agent edited in the turn have findings, committed
  or not, at most three times after a prompt of the user. A change by others never blocks the turn (ADR 010).
- A TLA+ model that `gradle check` runs with TLC for the limits 0, 1, and 3 shows that every turn ends.
- The hook checks a commit only when HEAD moved since the start of the turn or the last check, also after a shell
  command that failed, and it reads `code-slop.toml` of HEAD, so that an agent cannot turn the check off in a turn.
- The POSIX launcher `code-slop-hook.sh` starts the JVM only for an event that a check needs, and it exits 0 with a
  note when Java or the jar is missing. The hooks of Claude Code and Codex and the pi extension call it.
- With `[hook] posts`, the hook refuses a pull request, merge request, issue, or comment of `gh`, `glab`, or `git push
  -o` before it runs while its text has findings, and asks the user when the agent sends the same text again.
- The hook of the posts also checks the calls of `gh api`, `glab api`, and `curl` to the API of GitHub or GitLab.
- pi checks the tools of `[[hook.post-tools]]` too, and `vendor --check` needs a matcher for each of them in the
  hooks of Claude Code and Codex.
- It reads the commands of loops, conditions, substitutions, wrappers such as `timeout`, and `bash -c`, and it refuses
  a post whose text it cannot read, such as a body from a variable.
- With `[hook] stop-texts`, the Stop hook also blocks while an edited Markdown file or comment has findings.
- With `[session]`, the hooks of the plugin refuse a brief or a report of a subagent once and note the findings of a
  reply at the next prompt. All parts are off by default, and a reply never blocks.
- Every hook reads the configuration that HEAD held at the last prompt from the session record, `[session]` included,
  so that no edit, untracked file, or commit in the turn turns a check off.
- The user gets a `systemMessage` when a report or a text goes through with findings that the hook refused before, and
  a refusal says what Claude Code, `claude -p`, Codex, and pi do with the identical text.
- The session record keeps the hash of every refused text, quotes of at most four words of a reply, and no decision
  after the next prompt, which also deletes old records in a repository with only the hooks of the plugin.
- An `allow-file` comment in a code block or a code span of a post exempts nothing.
- `check-text` checks a post, a brief, a report, or a reply with the writing rules of the hooks.
- `vendor` copies the skills, the catalogs, the launcher, and the pi extension into a repository with a manifest of
  hashes, names each file that it writes or deletes, and replaces a foreign file only with `--force`.
- Next to the launcher and the runner, `vendor` writes a `.gitattributes` that keeps their LF line endings.
- `vendor --check` fails on a vendored file that was edited, deleted, renamed, or added, a launcher that is not
  executable, and a copy of another version. `docs/consumers.md` shows the step in the CI of a consumer.
- No path from `code-slop.toml` or a manifest leads out of the repository: the paths of `[vendor]`, the manifest,
  the baseline, and the files of `check-markdown` and `check-comments`.
- Every command refuses a configuration file that links out of the repository, and the hook never follows such a link.
- `vendor` writes through no symbolic link, and `check-markdown --fix` writes no file that Git ignores.
- The runner `.claude/hooks/code-slop.sh`, which `vendor` copies, runs a check from a script or a Git hook with the
  pinned Java and jar, also without mise on the `PATH`, and skips with a note when they are missing or stale.
- `vendor --check` fails when the jar that runs differs from the version or the checksum that `mise.toml` pins, and
  when the hook registrations of Claude Code or Codex miss an event of the launcher, with the snippet to add.
- `vendor --check` counts a group with the matcher `*` or an empty matcher as a group that reaches every tool.
- The hook launcher runs the jar through the runner, so the hooks find Java and the jar without mise as well.
- `check-markdown --only rule-index` checks only the lists of the rule files, and `[markdown.rule-index]` takes
  `in-limits` and `stale-message`, so that a repository keeps a separate task with its own message.
- `sentencesInFirstLine` of a changelog counts the sentences of the first line of a bullet, as mattermost-plugins did.
- A2 runs in diff mode in the hooks: The Stop hook and the commit check block a removed assertion, a new skip, a lower
  threshold of a build file, and a raised count or a new entry of the baseline, and so does an edit of the baseline.
- `[tests.bats] bash` names the Bash of the Bats tests, and T11 flags a `[[ ]]` in the middle of a test only before
  Bash 4.1.
- `[tests] heuristics = "report"` only reports the findings of the heuristic rules I1 and I2, in the scan and in the
  hooks, and the default `"baseline"` counts them against the baseline. I2 is a heuristic rule with a baseline.
- `mutation` reads the reports of PIT, Stryker, Gremlins, and a shell sampler, and prints the score, the test
  strength, the tests that kill no mutant, and the surviving mutants.
- `mutation --tool pit --targets` chooses the classes of a change for PIT from the report of a full run, and CI runs
  PIT over these classes for a change and over every class each night and before a release.
- The skills `review-tests` and `review-tests-diff` review the tests of a repository or of a change, confirm the
  strongest findings in a scratch worktree, and write their reports to `build/code-slop/`, which Git ignores.
- `docs/measurements.md` records the findings of the scanner in five repositories and the false positives that the
  tuning of the detectors removed.
- The build fails on a warning of the compiler, a finding of ktlint or detekt, coverage below a minimum, or a duplicate
  of 45 tokens. CI also runs PIT, the toolchain check, the check of the commit messages, and Qodana.
- The release workflow builds with a read-only token and publishes the three jars with their SHA-256 checksums and
  provenance attestations from a separate job, once per version (immutable releases).
- The library `code-slop-models` runs TLC and the Alloy Analyzer, draws statecharts and class diagrams with PlantUML,
  and reads the mapping between a model and the code. A Gradle build resolves it from a GitHub release (ADR 008).
- The checks of `code-slop-models` fail on a counterexample to an Alloy assertion, a sentence of a view for an
  unchecked rule, a diagram without a model, and a diagram that PlantUML cannot read.
- The library reads the comments of a TLC configuration and every action of `Next`, tells overloaded functions
  apart, and finds TLC without mise on the `PATH`. A test compiles the examples of `docs/models/jvm.md`.
- The skills `/code-slop:statechart` and `/code-slop:domain-model`, the rules M1 to M12 for models of the code in
  `plugins/code-slop/rules/models.toml`, and the guide `docs/models/jvm.md` on connecting a JVM app to its models.
- `check-commit` checks commit messages, `check-markdown` the Markdown limits, the changelog, the ADRs, and the lists
  of the rule files, and `check-comments` the comments of the languages that `code-slop.toml` names.
- An exemption comment exempts only the rules that it names, and `[exemptions] after` keeps it inside a comment of an
  allowed form, such as `// ADR-024 code-slop: allow N5 <reason>`.
- `[commit] scope-directories` adds the folders of a repository, such as the plugins of a monorepo, to the scopes.
- The Markdown limits of pi-mail and mattermost-plugins: long lines that an entry keeps, the lines of several files
  together, the sentences of a changelog bullet, sections in any order, and the record of older releases.
- The rule lists take the markers and the table of mattermost-plugins, and `check-paths` checks the paths of the rules.
- `check-comments --drafts` accepts a pointer to a draft ADR where `[comments] draft-flag` allows it.
- The subproject `detekt` (artifact `code-slop-detekt`) holds the detekt rules that check the comment rules in Kotlin.
- The catalogs `rules/comments.toml`, `rules/commits.toml`, and `rules/markdown.toml`, the comment profiles of eight
  languages, and the skill `/code-slop:review-comments`.
- `scan-tests --list` prints the test files among the given files, which `review-tests-diff` uses to split a diff.
- `[vocabulary.avoid]` maps the words that the prose of a repository avoids to the text to use instead, and
  `check-markdown` (MD9), `check-comments` (CM13), and `catalog --check` refuse them outside an exemption comment.
- `[comments] rules` limits `check-comments` to some of its rules, such as CM13 where detekt checks the others.
- `gradle check` runs `check-comments` over the comments of this repository with the words of `config/code-slop.toml`.

### Changed

- The three jars have the class files and the JDK API of Java 17, while the build runs on Java 25, so the hooks and
  the jars of detekt and of the models run in a repository that pins Java 17 or 21 (ADR 001).
- ADR 008 and `models/README.md` name the Kotlin standard library among the dependencies that a repository declares
  for `code-slop-models`.
- `check-commit` and the hook check a commit format only in a repository with a table `[commit]`, which checks what
  Conventional Commits 1.0.0 requires, with an optional free body and no limit of length.
- `[commit]` takes `body`, `body-required`, `summary`, `max-summary-sentences`, `scope-pattern`, and `subject-period`,
  and `max-subject` and `max-line` have no default, as `config/code-slop.toml` of this repository sets them.
- A message that Git writes for a revert, a fixup, a squash, or an amend passes the commit check, a footer
  `BREAKING CHANGE: ...` or `Refs #12` is a trailer, and a message names the scope when only the scope is wrong.
- The note on Git hooks that are off names `git config core.hooksPath` instead of `mise install`.
- `vendor` copies the skills to `.claude/skills/` for Claude Code and to `.agents/skills/` for Codex and pi, and each
  copy names the shared catalog by its path relative to the skill. `[vendor] skills-dir` takes a list.
- `vendor` writes a launcher of `[vendor] launcher` into the pi extension and the snippets of `vendor --check`, which
  compares the whole path, and puts the runner next to the launcher.
- `vendor` notes each copy that Git ignores, and `vendor --check` fails on it, because a clone lacks the file.
- `mutation --tool pit --targets` reads the class files of Maven in `target/classes` and `target/test-classes` as well,
  and the reason for a full run names the directories that hold no class of a changed file.
- The shell sampler swaps `-n` and `-z` after `[` as well as `[[`, and its operator `guard` mutates `|| cmd` for any
  command but `true`, not only for a function `die`.
- The jar `code-slop-detekt` registers only the rule set `code-slop-comments`, without the alias
  `campus-coffee-comments` of the two course repositories, which rename it in their `detekt.yml`.
- `LineComment` accepts the number of an ADR in any count of digits and compares the numbers, so `ADR-0001` of
  adr-tools and MADR passes.
- `UndocumentedContract` reports each public interface and each class with `@ConfigurationProperties` by default, and
  `packages`, `classSuffixes`, and `classAnnotations` choose others, such as the package `ports`.
- `profiles/kotlin/comments/detekt.yml` holds the patterns of `ForbiddenComment` for CM8, CM9, CM10, and CM12, which
  the profile names instead of the configuration of a consumer.
- The commands of `code-slop-models` take `--write-command=<command>` for the message about a diagram that differs,
  and without an option, the message names the mode `write` instead of the Gradle task of one repository.
- `class-diagram` fails for a class sig without an instance, such as with a field of the built-in `String`, instead
  of a diagram whose multiplicities at the source ends are wrong.
- M7, M8, M10, M11, and M12 need judgment, because a test of the repository checks them, and M1, M5, and M7 give
  examples of no one repository.
- A full scan that finds no test file says so and names the languages that the scanner reads, so a repository with
  tests in another language, such as Java, no longer passes without a word.
- The skills `statechart` and `domain-model` run the commands of the repository in any JVM build, with `java -cp` and
  `TLA2TOOLS` as well as Gradle, run TLC or the Alloy Analyzer by hand without the library, and use general examples.
- The review skills check with `git check-ignore` that Git ignores the path of the report, and tell the user when not.
- The adversarial review finds the manifest of `[vendor] manifest`, and starts subagents in pi with pi-subagents.
- RS6 accepts a lock file with hashes, and exempts the version range of a library that the builds of its users
  resolve.
- The runner of the hooks exits 1 with a note when a check cannot run, also outside of CI, so a Git hook stops the
  commit, and Claude Code, Codex, and the pi extension show the note. It skips a Java older than Java 17.
- The runner and `vendor --check` read the pin of the jar from each configuration file of mise and from a table
  `[tools."http:code-slop-cli"]`, and `vendor --check` fails on a configuration that is no TOML.
- `mutation --tool pit --targets` follows a test class that moved to another file and the subclasses of a changed
  test class (ADR 011).
- `--targets` chooses the classes that Kotlin generates for an inlined lambda, and a class with a mutant without a test
  that a changed or new test names.
- `--targets` chooses every class unless the commit of the report is an ancestor of `--base`, the report holds a
  mutant, and each class of the job has a mutant or stands in the list of `mutation --tool pit --list-unmutated`.
- A pull request restores only a report of PIT that a run on `main` wrote, and installs the tools of mise without a
  cache.
- PIT counts a mutant as detected by a timeout after 3 times the normal time of its test plus 4 seconds, and
  `pit-job.sh` runs PIT once more when a minion died.
- `pit-job.sh` passes `--rerun` to the PIT tasks, so that Gradle runs PIT in the second run after a lost minion
  instead of skipping the task as up to date, and no run takes the result of PIT from the build cache.
- ADR 011 records the full runs of the six jobs of PIT, as PIT counts them and with only the killed mutants counted
  as detected, and `docs/measurements.md` lists the equivalent mutants.
- zizmor checks the workflows online in CI, and `mise.toml` pins shellcheck for the shell checks of actionlint.
- `check-toolchain-versions.sh` compares each pin of an action with the tag of its release, and checks the Gradle
  calls of the scripts that the workflows run.
- W1 and W3 leave out the code of a comment, such as an indented block or a commented-out declaration. A row of a table
  is a paragraph of its own, and a `\n` of a message breaks its line.
- A sentence ends after a URL, after a quotation that ends with its mark, and after `etc.` before a capital, and the
  mark of inches in `12"` opens no quotation.
- W23 keeps `need not`, and the heuristic rule W47 gives `need only` as a candidate, because the main verb `need`
  takes an object, as in `need only Docker`.
- `check-messages` honors exemption comments, and in `check-comments` an exemption comment covers the comment or the
  declaration below it, never the comments in the body of that declaration.
- `check-markdown` applies MD9 and the writing rules also without a limits file.
- A writing rule leaves a word that the repository also avoids to CM13, MD9, or W4 only where that check runs on the
  same text and fails as the rule does, so the texts of a session keep the refusal of the rule.
- W1 finds every arrow but the symbols of keys, and W2 the hourglass, the star, and the other emoji of the technical and
  arrow blocks.
- The word rules match a phrase across a line break and a hyphen and despite a character of zero width.
- The writing rules read the text of an HTML line, of a GitHub alert, and of the columns after the first of a table of
  avoided words, and they skip the indented code blocks of Markdown and an HTML comment over several lines.
- A paragraph such as `Note: ...` at the end of a commit message stays prose, and only trailers end the message.
- An exemption comment in a code block of a Markdown file exempts nothing.
- `[writing]` refuses an unknown key, a value of the wrong type, and a `max-sentence-words` above 35 without a reason.
- The definitions of `glossary --check` follow `scan_glossary.py` of ai-slop: the first sentence counts, `e.g.` ends no
  sentence, a term inside a longer term is no use, and an article in lowercase counts.
- `glossary --check` skips quotations and the lines of an exemption comment of MD9 or CM13, and MD9 leaves a glossary
  the words of its own table.
- `writing-rules` accepts only a version label of ai-slop, and `code-slop tropes` names a failure of DNS, TLS, or the
  connection.
- `review-comments`, `review-writing`, and `glossary` find the catalog that `vendor` writes to
  `.claude/code-slop/catalog/`, and every skill takes a directory in `CODE_SLOP_JAR`.
- `vendor` reads, writes, and deletes every path through `RepositoryPaths`, also one that no check of the configuration
  saw, and the usage of the command line names `check-messages` and every place of the configuration.
- `scripts/check-models.sh` names the missing jar of TLC also when `mise where` fails.
- T6c hashes the expression body of a function, and it refuses a followed file outside the repository.
- The Stop hook keeps a file that a parallel tool call touches during its scan, asks Git once for the ignored files,
  and shares the limit `stop-blocks` with the hooks of the texts through one function.
- `scan-tests --update-follows` replaces a file through a temporary file, and the baseline guard follows a committed
  link of the configuration.
- `check-markdown` and `check-comments` find a file that an absolute path names through a symbolic link, and a check
  refuses an unknown option, a named file that does not exist, and a malformed limits file with its key.
- An I/O error ends a command with one line, `tropes` stops a body that stalls, and `vendor` completes an update that
  stopped before the manifest.
- `code-slop writing` applies the exemption comments, the hooks block by the rule ID of a finding, and a misplaced
  exemption comment shows the form of the repository.
- `scripts/update-consumer.py` and the pin of the design read the keys of `http:code-slop-cli` in any order.
- A2 counts the assertions and skips that `[diff]` of a profile names, such as `test.fixme` of Playwright, and
  compares the build files of `[diff]`. `catalog --check` needs `[diff]` or a reason in each profile of the tests.
- The shell sampler writes a tab of a mutated line as a space, and its adapter reads the killing tests from the last
  field of `results.tsv`, so the summary keeps them.
- The shell sampler stops when the run without a mutant exits with an error or reports no test, or when
  `git worktree add` fails, and it records a mutant whose run reports no test as `invalid` instead of `survived`.
- The checks of the writing rules leave out the generated files of a language adapter, as `code-slop writing` does,
  and both take the files that they read from `WritingChecks`.
- The runner `code-slop.sh` skips the run with a note, and exits 1 under CI, when neither `sha256sum` nor `shasum`
  computes the checksum of the jar that `mise.toml` pins.
- An exemption comment takes the comment markers of its language, and `check-comments` finds the language of a script
  without an extension by the interpreters of the adapters, such as `lua` and `osascript`.
- The pi extension lets a call run without the hook when Git is not on the `PATH`, instead of throwing a `TypeError`.
- `--targets` and `--list-unmutated` are modes of the PIT adapter (`MutationMode`), so the command line imports no
  mutation adapter, and the adapter no class of the command line.
- `check-commit` accepts one sentence of at most 25 words on 2 lines before the bullets of a body (CO10), and
  `[commit] max-summary-words` and `max-summary-lines` set the limits. The bullets stay required.
- A finding of CM13 in a doc comment names the line of its text instead of the line of the opening marker.
- `check-markdown` leaves the copies that `vendor` manages out of MD9, so a repository with its own avoided words or
  `[exemptions] after` gets no finding in a copy.
- `PrivateKDoc` reports the KDoc of an internal declaration with the setting `internal: true`, which this repository
  sets. The default `false` keeps the rule as the consumers run it.
- The generated catalog documents keep each code span on one line, where a check sees it whole.
- `[tests] heuristics = "baseline"` and the field `baseline` of a catalog rule replace their earlier figurative names,
  without an alias, since no release had them.
- The messages of `LineComment` and `PrivateKDoc`, of the runner, and of some detectors say the same in plainer words.
- A detector returns a `Finding`, the former `Hit`, and the finding of a scan with its path and rule is a `ScanFinding`.
- The build runs the detekt rules `PrivateKDoc` and `KDocLength` of `code-slop-detekt` on this repository, as
  coffee-kitty and campus-coffee-consumption do, and KDoc stays on public declarations.
- The config table `[escape-hatch]` is now `[exemptions]`, and the field `escape` of a catalog rule is `exemption`,
  without an alias, since no release had them.
- `catalog --check` checks the coverage of each deterministic rule per profile, and refuses an unknown detection
  class, an unknown reference ID, and a stale file in `docs/catalog/`.
- Each deterministic rule of the catalogs of comments, commits, Markdown, and models names what checks it in
  `checked-by`, which `catalog --check` resolves and `docs/catalog/` shows.
- `catalog --check` finds the names of languages and tools in every field of a rule, also in variants such as
  `JUnit-style`, and `docs/catalog/` renders the rules of catalogs without groups.
- New detectors: retries and focused tests in Bats, retries in Vitest, trivial assertions and untyped errors in
  Playwright, and call counts and unawaited rejections in `node:test`.
- New detectors: `verify` without a call in Mockito and assertions without a check in WebTestClient. T11 also flags
  `[[ ]]` and `(( ))` in a Bats test, I5 a sleep in a loop that counts, and N5 a JUnit reason of one word.
- The mutation summary says "unknown" for the tests that kill no mutant when the report cannot tell, and the shell
  sampler stops when a test fails without a mutant and identifies the tests by file and name.
- The profiles name only the native tools and settings that flag their bad examples, and the rules cite only sources
  that support them.
- The detectors of `scan-tests` match tokens, import aliases, call chains, and loops instead of regular expressions,
  and catch 79 of the 81 variants of the adversarial review, which `VariantsTest` checks one by one.
- A check that a call did not happen is not an I2 finding, and I1 compares only the values of assertions with the
  production code, without test names, messages, fixtures, and helpers.
- `--check-baseline-against` fails when the revision does not resolve, reads the baseline of the revision at the path
  that its configuration names, and keeps the count of a renamed file, as the scan and `--update-baseline` do.
- A rule that `code-slop.toml` turns off or narrows needs a `reason`, and a scan with errors shows an exemption comment
  in the comment form of the repository.
- Outside a Git working tree, `scan-tests` reads the files on disk, and it skips only the generated directories that a
  language adapter declares relative to the root.
- The hooks compare the baseline as `--check-baseline-against` does, and at the end of a turn with its start, so that a
  raised count or a new path blocks the turn also after a commit, and a deleted baseline does not (ADR 012).
- The Stop hook and the commit check read `code-slop.toml` of HEAD at the start of the turn, and a block shows the
  exemption comment in the comment form of the repository.
- T3c of Go finds the body of an `if` past a composite literal in its condition, such as `[]int{1}` in a call or in
  the statement before `;`, so that an `if` that only logs is no longer missed there.
- T6c hashes the body of a followed function past the brackets of its parameters, so that a default lambda such as
  `rule: (Int) -> Int = { it }` no longer stands for the body.
- T2b of Kotlin ends a declaration without a body also at a line that starts with a modifier, `companion`, `init`,
  or `typealias`, so that a constant of a companion object after a nested data class keeps its class.
- N3 of `node:test` finds the `await` of `assert.rejects` over several lines, such as in `await Promise.all([...])`,
  and only in the statement of the assertion, as the other N3 detectors of TypeScript do.
- T1b of Go knows a variable of a `var (...)` block also after a call on an earlier line of the block, which hid the
  block before.
- T3 treats grouping parentheses such as `(x + 1) * 2` as no call, and a pattern detector finds code after an import
  on the same line, such as `import ...; test.only(...)`.
- N3 of TypeScript finds the innermost open bracket of each token in one pass, so a Playwright test of 50,000 lines
  scans in about a second instead of 72 s.
- The TypeScript detectors resolve a test or an assertion through a namespace import such as `vt.it.only`, a member in
  brackets such as `test["only"]`, an optional call such as `waitForTimeout?.(1000)`, and a call on the next line.
- N5 of TypeScript finds a skip of the context of a test without a reason: `ctx.skip()` of Vitest, `testInfo.skip()`
  of Playwright, and `t.skip()` of `node:test`.
- N3 of TypeScript finds an assertion in a `map` whose array nobody uses, an unawaited `test.step` of Playwright, and
  an async function that runs at once and that nobody awaits.
- N9 of TypeScript finds `.rejects.toBeInstanceOf(Error)` and `toThrow(/.*/)`, T3 a comparison of constants and
  `toMatchObject` with the value itself, and F6 a `retry` of Vitest in one branch or from a `const` of the file.
- The detectors of `node:assert` find an assertion imported by name, such as `strictEqual`, through a namespace import,
  and through `assert.strict`. N9 finds `assert.throws(fn, Error)`, and N6 and N5 know `suite`.
- A rule gives one finding per line where the detectors of two profiles of a file find it, such as Vitest and
  `node:test`, and each finding of one detector stays, such as two texts of I1 on one line.
- I5 of Node stays an error for a `setTimeout` whose callback only resolves the wait of the test, such as `resolve` or
  `done`, and the new candidate detector `NodeTimer` reports one whose callback acts on the code under test.
- I5 of Node finds `promisify(setTimeout)` and `scheduler.wait` of `timers/promises`.
- N1 of JUnit finds a private test, a test of an inner class without `@Nested`, and a test in an annotation group such
  as `@[Test]`.
- N5 of JUnit finds an assumption with a constant that always skips, `Assumptions.abort()`, and a
  `TestAbortedException` without a reason.
- N8 of Kotlin finds a catch of `AssertionFailedError` from any import, and the new detector `JvmRunCatchingAssertion`
  finds `runCatching` around an assertion whose result nobody reads.
- N9 of Kotlin finds `assertThatException()`, `isInstanceOfAny` with a broad type, `catchThrowable` checked only for
  null, and `assertTrue(runCatching { }.isFailure)`.
- T3 of Kotlin finds a self-comparison after another check of AssertJ, a constant, named arguments, a literal in
  `assertNotNull`, and the BDD `then` of AssertJ.
- N4 of Kotlin finds `also` without a check, `then` without a check, and `Mockito.verify` without its call, and skips
  an assertion that goes on to `with`, `run`, `apply`, or a variable that the test uses again.
- I5 of Kotlin finds `LockSupport.parkNanos`, an inline latch, `Thread::sleep`, the poll delay of Awaitility, and a
  delay on a dispatcher of threads or in a named block of `runBlocking`.
- I3 of Kotlin finds `FieldUtils` and the suppression of `INVISIBLE_MEMBER`, and I6 a source path below `..`, after
  `user.dir`, or after a variable that holds the working directory.
- T2b of Kotlin finds `Owner::NAME`, `it` of `let` and `also`, a qualified `with`, an extension of the owner, and a
  context receiver.
- A full scan indexes the production phrases of I1 and I1b and the constants of T2b once per scan, so its time grows
  linearly: 1,200 pairs of files take 4.1 s instead of 154 s.
- I1 and I1b find the asserted strings of a file by a binary search in the merged ranges of its assertions, so their
  time grows linearly with the length of a test.
- The scanner skips a test file that marks itself as generated, with `Code generated ... DO NOT EDIT.` before its code
  or `@generated` in a comment of its first ten lines.
- I5 and T3c of Go exempt a file only when plain `go test` builds it on no platform, by the `//go:build` constraint or
  the `// +build` lines before the package clause. The key `go-build-tags` is gone.
- I5 finds a sleep in a loop that runs once, such as `do { ... } while (false)` or `for { time.Sleep(d); break }`, in
  every language.
- The testify detectors of Go find an assertion through `assert.New(t)`, `require.New(t)`, and a suite, and T3 finds
  `Nil` of `nil`, `NotNil` of a literal, and a value compared with itself in more assertions.
- I1 finds a text that a testify assertion compares through `assert.New(t)`, `require.New(t)`, a suite, or the
  `Require()` of a suite, which it recognizes as T3 does.
- The lexers of Kotlin, TypeScript, Swift, and the shell keep the code of an interpolation of a template as code, so
  the detectors find a sleep, a self-comparison, or a constant in it, and each literal part is a string literal.
- The lexers read the interpolations `"${...}"` and `"$name"` of Kotlin, `` `${...}` `` of TypeScript, `"\(...)"` of
  Swift, and `"$(...)"` and `` "`...`" `` of the shell. T3 takes a template for a value that is never null.
- `check-messages`, the glossary, and the reasons of a skip read a template as written, with its interpolations.
- I1 takes the values of an assertion from its signature, as testify, JUnit, kotlin.test, XCTest, `node:assert`, and
  unittest document it, instead of from the end of its name, so it finds the text of `EqualError` and `EqualErrorf`.
- I1 leaves out the message of `Truef`, `Errorf`, `Fail`, `XCTAssert`, `assert.fail`, or `assertTrue(message) { ... }`,
  the code of `assertThrows`, `Panics`, or `XCTAssertThrowsError`, and the request of `HTTPBodyContains`.
- I1 reads the first two arguments and the lambda of a helper of the tests, whatever its name ends with.
- The Python lexer reads the replacement fields of an f-string or a t-string as code, and each literal part is a string
  literal. A prefix such as `rf` opens a string only where a word starts.
- The code of a field of Python ends at a conversion such as `!r`, at the `=` of the debug form, or at the `:` of a
  format spec with fields of its own, and holds the quotes and f-strings of Python 3.12. `{{` and `}}` are text.
- The shell lexer reads `$(...)` and `` `...` `` in the body of a heredoc with an unquoted delimiter as code, and the
  lines of the shell commands keep them as words without the text of the body, so I5 finds a sleep there.
- The body of `<<` ends only at a line that is its delimiter, and that of `<<-` also after tabs. A second body of a
  line no longer starts with the line break of the first delimiter line.
- The body of a heredoc is a string token, and `check-messages` reads the strings of a command in a substitution only
  up to the end of the substitution.
- I5 of Go finds a receive from `time.NewTimer`, `time.NewTicker`, or `time.Tick`, a `select` with one `time.After`,
  `Sleep` after a dot import of `time`, and `time.Sleep` as a function value.
- T3 of Go finds `if v := f(); v != v` and a negated `reflect.DeepEqual` of a value with itself, and T3c an error check
  that logs and returns and a print to `os.Stderr` or `os.Stdout`.
- T1b of Go matches timeout, wait, delay, or interval in any case, such as `c.retryDelay`, and skips a field of a value
  that the test passes on to the unit, such as `cfg.readTimeout` before `newServer(cfg)`.
- T3 of XCTest finds `XCTAssertNil(nil)`, `XCTAssertNotNil` of a literal, and `XCTAssertGreaterThanOrEqual(x, x)`, and
  N5 finds `XCTSkipIf(1 == 1)` and `XCTSkipUnless` under a comparison that never holds.
- I5 of XCTest finds `asyncAfter` whose block only fulfills an expectation of the test, and the new candidate detector
  `XctestDelayedAction` reports a block that acts on the code under test.
- I5 of Bats finds `sleep` by its path, through `command` or `env`, and in `$(...)`, and the new candidate detector
  `BatsDelayedAction` reports a sleep in the background, such as `( sleep 0.5; flock --unlock 9 ) &`.
- T3 of Bats finds a check of a value with itself in the new detector `BatsSelfComparison`, and a run in a test on one
  line or with its check on the same line.
- T3 of Bats and N2 and T3c of Go read a test in one pass, so a Go file of 100,000 lines scans in 2.6 s instead of 21 s.
- An exemption comment on its own line ends its statement at the partner of its first bracket, or at its own line, so
  a string with a parenthesis no longer stretches it to the end of the file.
- In the scanner, an exemption comment above a class or a `describe` block covers only its head, and an exemption that
  covers no finding of a rule that the scan checks in the file is an `ALLOW` error.
- Each entry of `[tests] exclude` takes the form `{ path = "<glob>", reason = "<reason>" }`, and a plain glob excludes
  nothing and fails the scan. A full scan names each excluded path with its reason.
- `prefixes` of T2b that drop `MAX_` or `MIN_` and a `min-words` above its default need the `reason` of their rule
  table, as `enabled = false` and `exclude` do.
- `--check-baseline-against` and the baseline guard of the hooks fail when the configuration checks less than at the
  base revision, such as a rule turned off, a new glob of `exclude`, or `[exemptions] after` removed.
- A repository with more than one configuration file is an error of every command, and the baseline guard of the
  hooks reports it as an A2 violation.
- `scan-tests` reads a byte that is no UTF-8 as the replacement character, skips a test file that is a symbolic link
  with a note, and the hooks block on a test file that the scan cannot read.
- `scan-tests` resolves a path argument by its real path, so that a path through a symbolic link, such as `/tmp` on
  macOS, gets the counts of the baseline.
- T6c needs the 12 hexadecimal digits of the hash of `code-slop: follows`, and it reports a path that leads out of the
  repository instead of hashing a file there.
- A line of the baseline that is no entry is a failure that names the line, and `--update-baseline` leaves such a
  baseline as it is.
- The lexers close a raw string of Kotlin at the last three quotes of a run, read the raw strings of Swift with any
  number of `#`, and read the elements of JSX in a `.tsx` or `.jsx` file.
- A string that holds `code-slop: allow-file` therefore exempts nothing, and the code after it on the line is scanned.
- The advice after the errors of a scan takes its example from the first error that is no `ALLOW` error, and for an
  `ALLOW` error it shows the form of a valid exemption comment.
- The commit-msg hook of this repository builds the jar of the current version before each check, so that an older
  jar in `cli/build/libs` cannot check a message with older rules.
- The full runs of PIT in CI leave out the full mutation matrix, because the choice of the classes of a change needs
  only the first test that killed a mutant.
- No Markdown file of the plugin has a code span with a space next to its backticks, which MD038 of markdownlint
  refuses in the build of a consumer, and `ShippedMarkdownTest` fails on such a span.
- The launcher matches the names of the shell tools in any case, without a bracket expression inside a word, which
  codespell read as a misspelling in the copy that `vendor` writes.
- I1 leaves out the text of a check that passes without it, such as `strings.Contains` in an `if` of Go that fails
  the test, `assert.False` of testify, `assert.ok(!s.includes(x))`, `isFalse()`, and `[[ $output != *x* ]]` of Bats.
- I5 takes a timer in the array of `Promise.race` next to another promise as the deadline of a wait for an event, as
  the fix of the rule recommends, and no longer reports it.
- Each command prints its usage on stdout and exits with 0 on `--help`, which `scan-tests` refused as an unknown
  option, and `code-slop --help` prints the usage of all commands.
- W5 finds the pronoun I only with a verb after it, so a Roman numeral or a type variable passes. W10 keeps a heading
  that ends with a question mark, or whose question word an auxiliary verb follows in any case, also with not.
- A rule of words gives only candidates for its `candidate-words`, which also have a literal or a technical sense:
  `quietly` of W7, `seamless`, `elegant`, and `cutting-edge` of W9, `lives in` of W12, and `stands as` of W17.
- W12 fails on `actually lives`, the form of the trope, and gives a candidate for `lives in`.
- W18 leaves out the noun `utilization`, and W22 leaves out `escape hatch`, which this repository keeps in its
  `[vocabulary.avoid]`.
- A quotation in single or typographic quotes keeps its words in the writing rules, and W1 still finds the
  typographic quotes. An apostrophe, as in `it's` or `'90s`, opens no quotation.
- The writing rules leave out a passage in another language than English, and W1 finds the German quotes and the
  guillemets as well. The rationale of W1 names the typed characters as the convention of plain text.
- A table whose first column holds only short labels, such as words or symbols, quotes the words of that column,
  as a table of vocabulary to avoid does.
- W2 finds an emoji by its Unicode properties, so a symbol of text such as U+2718 passes, and the rules of words keep
  the words of a sentence with a keyword of BCP 14, such as SHOULD.
- W11 and W23 state conventions of ai-slop, so they give candidates until `[writing] conventions` names them, as
  `config/code-slop.toml` of this repository does.
- The text of an HTML element of code, such as `<kbd>`, is code for the writing rules, a single quote opens a quotation
  before an ellipsis, and a line in another language leaves the rules also inside an English passage.
- `a classic` of W8 and the bare `delve` of W18 give candidates, an emoji after an article names the symbol for W2,
  and `docs/measurements.md` measures the writing rules on third-party text and eight public repositories.
- MD5 accepts SemVer and CalVer versions, such as `2026-11_rev1`, and `versionPattern` of a changelog sets another
  pattern. The versions follow SemVer, their numbers, or the dates of their headings.
- A changelog heading that MD5 cannot read gives one violation, and MD5 still reads the sections below it.
- A limits file without `lineLength` allows 120 characters per line, as MD2 states.
- MD6 reads the status, the date, the people, and the options only where the template has them, also from the front
  matter of MADR or the `Date:` line of Michael Nygard, and the templates of both no longer stop the check.
- An optional section of the template may be missing from a record, and `fileName` of an `adr` entry sets the
  pattern of the name, by default a number of three or more digits, so MD7 also numbers `0001-name.md`.
- The rule index names `code-slop check-markdown --fix` by default, and its default marker line names the command and
  the folder, so a repository with `command = "gradle ruleIndex"` keeps the marker of Coffee Kitty and campus.
- `includeUnscopedRules` counts the rule files of `[markdown.rule-index] folder`, and the advice of MD3 names no folder.
- `code-slop glossary` reads the concept tables headed `Preferred term` or `Concept` and the accepted forms of an
  older glossary of ai-slop, and it names each table that it does not read on stderr.
- `[writing] kinds = ["comment"]` alone applies the writing rules to the comments of every language, and only
  `[comments] languages` turns on the comment rules CM1 to CM3 and CM13.
- A license notice is no comment for CM1 to CM3 and no prose for the writing rules, so the checks never tell an agent
  to delete a copyright line, an SPDX line, or the text of a license.
- The comment profiles name the directives of the common tools of each language, such as `# pylint:`, `// +build`,
  and `biome-ignore`, and `[comments] directives` adds the patterns of a repository.
- A file that a generator marks, such as with `// Code generated ... DO NOT EDIT.` of Go, stays out of `check-comments`.
- A pointer of CM1 names a record as `ADR-1`, `ADR 1`, or `ADR-0001` and a document as any Markdown file of the
  repository, and `check-comments` finds the folder of the records among `docs/adr`, `doc/adr`, and `docs/decisions`.
- `[comments] external-prefix` sets the text before the link of a pointer to an external constraint.
- CM3 applies only with `[comments] max-doc-lines` or `max-package-lines`, because no default limit fits the doc
  comments of third-party code, and `rules` with CM3 and without a limit is a failure.
- `code-slop writing` and `check-messages` leave out a source file that a generator marks, as `check-comments` does.
- `numbered: false` of an `adr` entry leaves out MD7 for records named by their date, such as `20260101-name.md`.
- The hook runs `check-comments` after an edit also when `[writing] kinds` holds `comment` without
  `[comments] languages`, as `docs/design.md` states, so the writing rules of comments give feedback.
- N1 takes the type of an expression body from its last call, also in the lambda of `with`, so `assertEquals` gives no
  finding. The new candidate detector `Junit5UnknownReturn` reports a call of an unknown type, such as a helper.
- N4, T3, and N9 of AssertJ take a call for an entry of AssertJ only when the imports resolve its name to AssertJ, so
  a helper such as `assertThatStatusIs` and `MatcherAssert.assertThat` of Hamcrest give no finding.
- I1 ends an operand of `==` at the end of its statement, at a line break outside brackets and at `and` of Python, so
  the literals of the statements before and after an `assert` of Python no longer count as compared text.
- I1 reads the condition of an `assert` of Python as compared text, without the message after its comma, and a check
  of absence such as `not in` under it. `assert` of Python is no call.
- I1 compares the first two arguments of an assertion of the shell that no framework declares, as in the other
  languages, so the message of a helper such as `assert_eq` gives no finding. bats-assert compares every argument.
- I1 leaves the docstrings of Python out of the texts of the production code, as it leaves out the comments of the
  other languages. A language adapter declares them with `docstrings`.
- The scanner skips the packages of Python that a project vendors or installs, such as `_vendor`, `site-packages`,
  `.venv`, and `.tox`, so a full scan no longer fails on the tests of a vendored package.
- An exemption comment covers the whole statement after it, such as an `if` of Go whose condition starts with a call
  and goes on over several lines, and in Python the indented block of a statement that ends with `:`.
- T6c finds the body of a Python function by its indented block, so a change of another function of the file no
  longer changes its hash.
- The scanner reads the tests of Python with the rules of every language, as the README now says, and leaves out the
  tests of Lua, whose assertions of busted no detector reads. A language adapter declares it with `scanned`.
- T1b finds an exported timing field of an unexported field of the unit, such as `c.httpClient.Timeout`, whatever that
  field is called, instead of only `c.http.Timeout`.
- `catalog --check` refuses in a general rule the names of the repositories of `[catalog] repositories`, and the
  rationale of T1b names no repository.
- The profile of Bats applies to a file with `@test` or a shebang of `bats`, so a test of shunit2 no longer gets the
  rules and the advice of Bats, such as T11 on `[ -f a ] && [ -f b ]`.
- N11 finds the status matchers of Spring, such as `is2xxSuccessful()`, in the profile of Spring with the new
  detector `SpringWeakStatus`, also in a test without AssertJ, and the profile of AssertJ no longer knows them.
- T2b finds a constant by a word of a limit at any place of its name, such as `NAME_LENGTH_MAX`, but not a string, and
  `prefixes` adds the prefixes of a repository instead of replacing `MAX_` and `MIN_`.
- I1 counts the words of every script, and two characters of a script without spaces, such as Japanese, as a word, so
  a text in Cyrillic reaches `min-words`. N5 takes a reason of a disabled test in any script.
- I5 of XCTest takes `Task.sleep` in a child task of a task group that takes the first result with `next()` and then
  calls `cancelAll()` for the deadline of a wait, not for a fixed wait.
- I1 reads `expect(screen.queryByText(x)).not.toBeInTheDocument()` of Testing Library as a check of absence. The
  profiles of Jest and Vitest name the queries and the matcher in their new table `[searches]`.
- A2 reads a threshold of a build file by the path of its keys, also in an element of XML such as `<minimum>`, a
  nested key of JSON or JavaScript, and YAML, and `thresholds` of `[diff]` names the keys of nyc.
- N5 finds `@Ignore` of kotlin.test, I2 the bounds `atLeast` and `atMost` of Mockito and MockK and a count of
  `.mock.calls.length` of Jest or Vitest, and N9 of testify any error through `assert.New(t)` and a suite.
- `docs/design.md` lists the frameworks without a profile, such as pytest, Kotest, Mocha, and swift-testing, what the
  scanner does with their tests now, and the forms that the profiles miss.
- I1 leaves the files in a directory whose name starts with a dot, such as a fake server in `.cursor`, out of the
  production code, as it leaves out the fixtures in `test` or `e2e`.
