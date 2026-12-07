# Glossary

This glossary defines one term for each concept of code-slop. Use these terms in the documentation, the skills, the
general rules and profiles, KDoc and comments, and the messages of the command line. Identifiers keep their spelling,
and the Code column lists the identifiers that name a concept. Each definition should name the broader concept and the
characteristics that set the concept apart, after ISO 704, so that it can replace the term. `[vocabulary.avoid]` of
`config/code-slop.toml` lists the words that the repository avoids, each with the text to use instead, and the checks
refuse them (`docs/checks.md`).

## Catalog

| Term | Definition | Code | Source |
|---|---|---|---|
| general rule | rule of a catalog that describes a smell without naming a language, a framework, or a tool. Note: Each general rule has a key, a principle, a rationale, a detection class, a fix, and references. | `CatalogRule`, `[[rule]]` in `plugins/code-slop/rules/*.toml` | `docs/adr/004-layers-of-the-catalog.md` |
| rule key | name of a general rule or of a group of rules in lowercase words with hyphens, such as `fixed-sleep`, that a finding, an exemption comment, a baseline, and a configuration use. Note: The key of a rule must have 2 to 5 words, and the key of a group 1 to 5. | `id` and `group` in `plugins/code-slop/rules/<catalog>.toml`, `CatalogRule.id` | `docs/adr/015-readable-rule-keys.md` |
| catalog | file of general rules on one subject, such as tests or comments | `Catalog`, `plugins/code-slop/rules/<catalog>.toml` | `docs/design.md`, Layers |
| detection class | property of a general rule that states whether the scanner decides its cases (deterministic), reports candidates (heuristic), or leaves them to a review (judgment) | `Detection` | `plugins/code-slop/rules/tests.toml` |
| profile | description of how the general rules appear in one framework of one language, with a bad and a good example per rule and the rules that do not apply | `Profile`, `plugins/code-slop/profiles/<language>/<framework>/profile.toml` | `docs/adr/004-layers-of-the-catalog.md` |
| language adapter | implementation that gives the core the file extensions, the patterns of test files, and the syntax of comments and string literals of one language | `LanguageAdapter` | `docs/design.md`, Layers |
| detector | implementation of one general rule for one profile that reports the lines of a test file where the rule applies | `Detector`, `PatternDetector` | `docs/design.md`, Layers |
| mutation adapter | implementation that reads the report of one mutation testing tool into mutants and their killing tests | `MutationAdapter`, `Mutant`, `MutationReport` | `docs/design.md`, Layers |
| adversarial review | review that tries to break the code of a repository or of a change in each area and reports only the defects that a reproduction or the exact lines show and that a second pass fails to disprove | `adversarial-review`, `adversarial-review-diff` | `plugins/code-slop/skills/adversarial-review/SKILL.md` |
| area | group of the general rules of `rules/review.toml` that one reviewer of an adversarial review checks, with the evidence that a finding of the group needs | `[[group]]` in `plugins/code-slop/rules/review.toml` | `plugins/code-slop/skills/adversarial-review/SKILL.md` |
| kind of review | category of an adversarial review of a change by the subagents that it needs: full (a reviewer for each area of the changed files and at least one disprover), short (one reviewer and one disprover), or verify (one subagent) | `--kind full\|short\|verify` of `code-slop review-record` | `plugins/code-slop/skills/adversarial-review-diff/SKILL.md` |
| verification pass | adversarial review of a fix round in one subagent that reruns the reproduction of each open finding of a review on the new tree and reviews the changed lines for new defects | `adversarial-review-diff --previous <record id>` | `plugins/code-slop/skills/adversarial-review-diff/SKILL.md` |
| run ID | name of one run of an adversarial review of a change, new for each run, that the line of the run of each brief and the review record name, so that the record counts only the subagents of that run | `--run` of `code-slop review-record`, `Briefs.Run` | `plugins/code-slop/skills/adversarial-review/references/briefs.md` |

## Test scanner

| Term | Definition | Code | Source |
|---|---|---|---|
| test scanner | subcommand of the command line that runs the detectors over test files and reports errors and candidates | `scan-tests`, `Scanner`, `TestScanCheck` | `docs/design.md`, Test scanner |
| finding | place in a test file where a detector reports that its rule applies, with a message for the agent. Note: A finding of a scan also carries the path, the rule, and the severity. | `Finding`, `ScanFinding` | `docs/design.md`, Test scanner |
| error | finding of a detector of a deterministic rule, or of a heuristic rule with a baseline, that fails the scan unless an exemption or the baseline covers it | `Severity.ERROR` | `docs/design.md`, Test scanner |
| candidate | finding of a detector of a heuristic rule that only a review judges | `Severity.CANDIDATE`, `--candidates` | `docs/design.md`, Test scanner |
| exemption | exception to one or more rules for the lines that a comment `code-slop: allow <key> <reason>` covers. Note: A rule that `code-slop.toml` turns off for globs, and the count of errors that the baseline tolerates, are not exemptions. | `Allowances` | `docs/adr/005-exemptions-and-baseline.md` |
| exemption comment | comment `code-slop: allow <key>[,<key>...] <reason>` or `code-slop: allow-file <key> <reason>` that states an exemption, with known rule keys and a reason of at least two words. Note: `[exemptions] after` of `code-slop.toml` names the text that may come before `code-slop:` in a repository with comment rules that allow only some forms of comment. Without code before it, the exemption comment continues on the next lines of its comment, up to three lines in all. | `ExemptionComment`, `ExemptionExample`, `[exemptions]` | `docs/adr/005-exemptions-and-baseline.md` |
| baseline | committed file of the number of errors per rule and file that a repository tolerates, which may only fall | `Baseline`, `code-slop-baseline.tsv` | `docs/adr/005-exemptions-and-baseline.md` |
| baseline guard | comparison that fails when the baseline allows more than an earlier baseline after both follow the renames: in CI against the base of a pull request, and in the hooks against HEAD, HEAD^, or the start of the turn | `--check-baseline-against`, `Baseline.raisesOver`, `BaselineGuard` | `docs/adr/012-baseline-guard-in-the-hooks.md` |
| support file of the tests (support file) | file that the tests use and that holds no test, such as a stub script that a test puts on its path or a file that a test imports. Note: On a support file, the scanner runs only the detectors that read support files. The scanner takes a script without an extension in a directory of the tests as a support file when the shebang of the script names an interpreter, and a file of the language of a test that the test imports by a relative path and that is neither a test nor production code. | `SupportDetector`, `SupportFiles`, `TestFiles.supportOf` | `docs/design.md`, Test scanner |
| data file of the production code (data file) | file of tab-separated values, comma-separated values, or JSON outside the directories of the tests and of the tools that a string literal of a production file names by its path, or that `[tests] data` names. Note: The values of a data file with at least the `min-words` of `repeats-production-text` count as production text of that rule. | `DataFiles`, `[tests] data`, `scan-tests --list-data` | `docs/design.md`, Test scanner |
| follows hash | hash of a production function that a test-side copy records in a comment `code-slop: follows`, so that a change of the function fails the scan | `Follows`, `--update-follows` | rule `tests-copied-production-function` |
| test | statement of a scanned file that is no class and no group such as `describe`, and that only a class or a group holds, with the lines of annotations above it, such as a function of Go or a call of `it` inside `describe`. Note: An exemption comment above a test covers it. | `TestRanges`, `TestStatements` | `docs/design.md`, Test scanner |
| unit test | test that runs a unit of the code without the infrastructure of the application, such as a test with `Unit` in its name or in a folder `unit`, or a test without a marker of another level | `Level.UNIT`, `Levels.unit` | rule `unit-test-starts-infrastructure` |
| integration test | test that runs a component of the application together with the components and the infrastructure that it needs, such as a test whose name ends in `IntegrationTest` or `IT` | `Level.INTEGRATION` | rule `integration-test-mocks-subject` |
| system test | test that runs the whole application and acts and checks only through the interface of its clients, such as a test whose name ends in `SystemTest` or one that sends requests to the application on a port | `Level.SYSTEM`, `Levels.system` | rule `system-test-checks-back-door` |
| back door | way into the application that bypasses the interface of its clients, such as a call of a service of the domain, a data adapter, or a query of the database | `Kind.COMPONENT`, `Kind.DATABASE` | rule `system-test-checks-back-door` |
| gray-box test | system test that uses a back door and whose KDoc, or the KDoc of its class, has the word gray-box and a reason before or after it, such as a fault that a spy injects or a race that no request can make | `GrayBox.declared` | rule `system-test-calls-back-door` |
| test double (double) | object of a test that stands in for a dependency of the code under test and returns results or records calls, such as a mock of MockK, Mockito, testify, or gomock | `[doubles]` | `docs/design.md`, Test scanner |
| expectation of a test double (expectation) | call of a test double that states a call that the double expects of the code under test, such as a stub that matches the arguments of the call or a verification. Note: The expectation ends at the call that gives the double its result, such as `Return`, whose values are test inputs. | `checks` and `results` of `[doubles]`, `Profile.Doubles` | `docs/design.md`, Test scanner |
| test input (input) | string literal of a test that the test gives the code under test, before an assertion of the same text and outside the checks of the test, such as the argument of a call or the result of a stub, or as an argument of a call inside a compared value, such as `f("x")` in `assertEquals("x", f("x"))`. Note: `repeats-production-text` and `compares-incidental-prose` leave out an asserted text that the test supplies as its input. A copy of a text that the production code spells out is no test input. The literal of a local value is a test input when the test uses the value outside the checks before a check reads it. | `Inputs` | `docs/design.md`, Test scanner |
| local value | variable that a test declares and assigns in its own body, such as `val expected = "..."` or `want := "..."`. Note: When a check of the same test compares the name as a whole, such as `isEqualTo(expected)`, `repeats-production-text` and `compares-incidental-prose` read the literals of the value as compared text, up to the next assignment of the name. | `LocalValue`, `LocalValues` | `docs/design.md`, Test scanner |
| search of a text (search) | call of a test that finds the parts of the output of the code under test that show a text given as an argument, such as `queryByText` of Testing Library or a helper of the tests of a repository. Note: `[searches]` of a profile and `[tests.searches]` of `code-slop.toml` name the searches and the matchers that pass when a search finds its text. A search looks for the texts of all its arguments. Testing Library calls a search a query. | `Profile.Searches`, `SearchSettings`, `[searches]`, `[tests.searches]` | `docs/design.md`, Test scanner |

## Hooks

| Term | Definition | Code | Source |
|---|---|---|---|
| hook dispatcher | subcommand of the command line that reads one event of an agent and runs the checks that the event needs | `hook`, `Dispatcher`, `HookEvent` | `docs/design.md`, Hook dispatcher |
| launcher | POSIX shell script that filters the event of a hook and starts the command line only for an event that a check needs | `plugins/code-slop/hooks/code-slop-hook.sh` | `docs/adr/001-one-jar-for-the-hooks-and-checks.md` |
| touched file | file that an edit tool of a session changed since the Stop hook last let a turn of the session end, and that the Stop hook scans | `Session.Record.touched` | `docs/adr/010-files-that-a-turn-touched.md` |
| Stop guard | part of the hook dispatcher that decides whether the end of a turn is blocked, at most a fixed number of times after a prompt of the user | `StopGuard` | `docs/adr/003-stop-hook-without-a-loop.md` |
| check | implementation of one subcommand that reports the violations of a target, such as a commit or files | `Check`, `CheckRequest`, `CheckResult` | `docs/design.md`, Interface of the checks |
| violation | breach of a rule that a check reports as `path:line: message` | `Violation` | `docs/design.md`, Interface of the checks |
| vendored copy | copy of the skills, catalogs, and launchers that `vendor` writes into a repository without the plugin, with the hash of each file in a manifest | `Vendor`, `vendor.tsv` | `docs/adr/001-one-jar-for-the-hooks-and-checks.md` |

## Writing

| Term | Definition | Code | Source |
|---|---|---|---|
| kind of text | class of the prose of a repository that one check reads and one subset of the writing rules covers: a comment, a commit message, a Markdown document, a message, an instruction, or a text of a session: a post, such as the description of a pull request, a brief, a report, or a reply | `TextKind`, `[writing] kinds` | `docs/checks.md`, `[writing]` |
| instruction | text that tells an agent or a person what to do: a skill, the files of its references, `AGENTS.md`, `CLAUDE.md`, a file of `.claude/rules/`, `.claude/agents/`, or `.claude/commands/`, or a prose field of a rule of a catalog | `TextKind.INSTRUCTION`, `Instructions` | `docs/design.md`, Writing rules |
| message | string literal of the code outside the tests that a program prints, logs, or throws, as a call, a command, a variable, or a file of the comment profile of its language or of `[messages]` shows | `Sources.messages`, `check-messages` | `docs/checks.md`, `[messages]` |
| writing rule | general rule of `rules/writing.toml` for the prose of one or more kinds of text. Note: The rules of `rules/ai-slop/` are rules of ai-slop that the review skills apply, not writing rules of code-slop. | `WritingRule` | `docs/adr/014-writing-rules-from-ai-slop.md` |
| writing detector | implementation of one kind of detection for the writing rules that name it, such as a list of words or a set of characters | `WritingDetector`, `detector` in `rules/writing.toml` | `docs/design.md`, Writing rules |
| work for later | step of the task of an agent that a reply or a report leaves undone. Note: A text keeps such a step only when it names the reason: a decision or an action that only the user can make or do, a rule that forbids the step now, or an input that does not exist yet | `no-deferred-work`, `DeferralsDetector`, `[session] deferred-work` | `docs/adr/018-a-reply-that-leaves-work-for-later.md` |
| passage | piece of prose of one kind of text that a writing detector reads, such as a comment group, a block of a Markdown file, or a bullet of a commit message | `Passage`, `Sources` | `docs/design.md`, Writing rules |
| trope catalog | list of the AI writing tropes of tropes.fyi with a status each, which the review skills fetch live and never copy | `Tropes`, `TropesText`, `TropesCommand`, `code-slop tropes`, `rules/tropes-in-code.md` | `docs/adr/014-writing-rules-from-ai-slop.md` |

## Tools and records

| Term | Definition | Code | Source |
|---|---|---|---|
| decision record (ADR) | record of one decision of a repository with its context, the considered options, and the consequences, after the template of Michael Nygard | `docs/adr/` | `docs/adr/template.md` |
| PIT | mutation testing tool for the JVM that the build runs with the minimums of `gradle.properties` | `pitest`, `-PpitThreads` | `docs/mutation-testing.md` |
| record of the reads | list of the files of the checkout that each test class of a subproject read and of the main classes that it loaded in a JVM of its own, from which PIT takes the effect of a changed file outside the sources and the test classes that it runs | `TestReads`, `testReads`, `--list-reads`, `<project>.reads` | `docs/adr/020-files-that-the-tests-read.md` |
| CPD | copy-paste detector of PMD that fails the build on a duplicate of at least `cpdTokens` tokens in the production code | `cpd` | `docs/adr/007-measured-thresholds.md` |
| TLA+ | language for models of the behavior of a system as states and steps | `cli/src/test/tla/` | `docs/adr/003-stop-hook-without-a-loop.md` |
| TLC | model checker of TLA+ that explores every state of a model and reports each broken rule with a path to it | `checkModels`, `scripts/check-models.sh` | `docs/adr/003-stop-hook-without-a-loop.md` |
| Simplified Technical English (STE) | controlled language of ASD-STE100 for technical text, whose rules on sentences, voice, words, and articles ai-slop takes for its STE layer | `rules/ai-slop/ste.md` | ai-slop-skill, `rules-ste.md` |

## Git

| Term | Definition | Code | Source |
|---|---|---|---|
| working tree | checked-out files of a Git repository, which Git compares with the index and with HEAD | | `git help glossary`, "working tree" |
| worktree | checkout of a Git repository with a working tree, an index, and a HEAD of its own: the main worktree, or a linked worktree that `git worktree add` creates. Note: The worktrees of a repository share its commits and its common Git directory. | `Worktrees`, `git worktree` | `git help worktree` |
