# Measurements of the test scanner and of the writing rules in the hooks

`code-slop scan-tests --candidates` ran read-only over clones of the main checkouts of the five repositories that use
code-slop, on 2026-11-27, with the defaults and without a configuration file. The clone of mattermost-plugins leaves out
`coffeekitty/server/knowledge/` and `coffeekitty/spec/`, and the clone of pi-mail leaves out `local/`. The table counts
the errors per rule and repository after the tuning that the next sections describe. A false positive is a hit where
the pattern of the rule is absent. A justified hit has the pattern on purpose, and the repository allows it with an
escape hatch, a configuration, or the baseline. The time is the median of three runs of the jar on one machine (16
cores, Apple M4 Max), with other builds running.

| Repository | Commit | Test files | Time |
| --- | --- | --- | --- |
| coffee-kitty | b8fb740 | Kotlin | 1.2 s |
| campus-coffee-consumption | 80944ccf | Kotlin, TypeScript | 2.9 s |
| mattermost-plugins | dd58a65 | Go, TypeScript | 1.5 s |
| pi-mail | dd986d0 | TypeScript, shell | 1.0 s |
| seuhd-infra | v7.1.1 (35007b5) | bats | 0.5 s |

## Errors

| Rule | coffee-kitty | campus | mattermost | pi-mail | seuhd-infra | False positives | Justified |
| --- | --- | --- | --- | --- | --- | --- | --- |
| T2b | 14 | 37 | | | | 0 | 26 in `models/`, whose model abstracts the numbers by design |
| T1b | | | 6 | | | 0 | 0; the timeouts of the unit under test, which the rule defines as findings |
| I3 | 6 | 7 | | | | 0 | all 13 in `models/`, which checks the code by reflection by design |
| I4b | 4 | | | | | 0 | 0; 4 lines in 2 tests |
| I5 | | 1 | 6 | 8 | 1 | 0 | delays of a fake server or a route on purpose, and a lock released from a background job |
| I6 | 5 | 8 | | | | 0 | all 13 in `models/`, whose rule checks read the models and the source on purpose |
| N9 | | 1 | | 3 | | 0 | 0 |
| F6 | | 1 | | | | 0 | 0; `retries: process.env.CI ? 1 : 0` of `frontend/playwright.config.ts` |
| T11 | | | | | 1 | 0 | 0; a check before `&&` in the middle of a test. The 46 `[[ ]]` in the middle of a test count only with `[tests.bats] bash` before 4.1, and seuhd-infra runs Bash 5 on Ubuntu 26.04 |
| I2 (baseline) | 1 | 54 | | | | not classified | the call orders in campus that ADR 020 of campus requires |
| I1 (baseline) | 6 | 196 | 406 | 470 | 23 | not classified | see below |

I1 and I2 are heuristic and run against a baseline: a repository records the current count per file once, and a new
occurrence fails. I2 in campus has 43 hits in Kotlin and 11 in TypeScript. A check that a call did not happen, such as
`never()`, `times(0)`, or `verifyNoInteractions`, and a count of one, which the plain `verify` already expresses, are no
I2 hits. The four I1 hits of the first measurement in coffee-kitty are the incidental messages of finding I-1 of its
review, and the two new ones are expected messages of a check that an assertion lists over several lines. The reviews
counted 94 such assertions in mattermost-plugins with at least two words, and 201 test lines in pi-mail with at least
five words, against 406 and 470 here with at least three words on both sides. In mattermost-plugins, most hits are
`if !strings.Contains(got, "...")`, which the first version took for a check of absence. In pi-mail, 7 of the hits
come from the lexer of `fix-checkers`, which splits a template string of the production code at its interpolations.

The other deterministic rules (N1 to N6, N8, T3, T3c, and I1c) gave no hit in the five repositories.

## Candidates

Candidates need judgment, so the scan prints them only with `--candidates`, for the review skills.

| Rule | coffee-kitty | campus | mattermost | pi-mail | seuhd-infra |
| --- | --- | --- | --- | --- | --- |
| I1b | 8 | 30 | 91 | 198 | 60 |
| F2 | | 17 | 178 | 9 | 11 |
| N11 | 14 | 47 | | | |
| N8 | 1 | 14 | | | |
| T9 | | | 4 | | |
| I12 | | | | 9 | 2 |

## Tuning

The first run found these false positives, and the rules changed so that none remains:

- N1, 10 in campus: a test name in backticks with an apostrophe, such as `user's`, opened a character literal, so the
  detector took the next function for the test. The Kotlin adapter now reads a name in backticks as an identifier.
- I5, 13 in campus and pi-mail: `setTimeout` without a delay or with a delay of 0 yields one turn of the event loop and
  waits for nothing, and a sleep in a loop polls. I5 now skips both, in every language.
- N9, 1 in campus: `.not.toThrow()` asserts that nothing throws, so its missing argument is correct.
- T1b, 5 in mattermost-plugins: an exported field of a configuration that the test passes in, and a variable that the
  test file declares itself. T1b now flags unexported fields, package variables of the production code, and the
  timeout of an HTTP client.
- T3c, 6 in mattermost-plugins: probes under the build tag `probe` log by design. T3c and I5 skip the build tags `e2e`,
  `integration`, `probe`, and `smoke`, which `[tests.rules.<ID>] go-build-tags` changes.
- T11, 1 in seuhd-infra: `&&` inside `[[ ]]` is an operator of the condition, not a command list.
- T2b, 1 in coffee-kitty: `Int.MAX_VALUE` of the standard library. T2b now needs the class or object that declares the
  constant in the production code, or an import of the constant.
- I4b counted the imports of a test as well, so a pattern detector now skips import statements, and I6 flagged a test
  that writes a file under `src/main/`, so I6 now needs a read of the path.

## Tuning after the adversarial review

An adversarial review found 81 syntactic variants that passed 20 of the 21 deterministic rules, such as an import
alias of `@Test`, `it.only.each`, `void expect(...)`, a sleep in the loop over the cases of a table-driven test, and a
matcher on the next line. The detectors now match the tokens of the lexer, the aliases of the imports, the chains of
calls, and the loops, which a scan finds once per file. `VariantsTest` checks each variant. The scanner catches 78 of
the 81, with the lexer of the branch `fix-checkers`, which reads a here-string of bash. The rest:

- The exported field and the composite literal of T1b (G07, 2) set the configuration that a caller passes in, which
  the first tuning excluded after 5 false positives in mattermost-plugins.
- A test file whose name Git quotes (M2, 1) waits for the branch `fix-hooks`.

The same review changed the measurement in these ways:

- The scanner skips only the generated directories that a language adapter declares relative to the root, so the tests
  of a package named `build` or `vendor` count. Outside a Git work tree, the scanner walks the files on disk.
- N4 accepted only a check in parentheses. `assertThat(x).isNotNull` and `.singleElement()` are checks, and 14 false
  positives of the first version of the token detectors in campus are gone.
- I5 skips a polling loop without braces, such as `for (let i = 0; i < 150 && !done(); i++) await sleep(10)`, which gave
  4 false positives in pi-mail and 1 in mattermost-plugins, where the sleep is the post statement of the loop.
- I1 reads the values of assertions and the operands of `==` and `!=`, also over line breaks, and no longer the name of
  a test or the message of an assertion. A fixture or a helper under `test`, `e2e`, or `testdata` is no production code.
- I2 is heuristic, and checks that a call did not happen are no hits, as the student review of coffee-kitty asked.
- N4 of Mockito took `totpService.verify(...)` in a stub for a verification without its call, 8 false positives in
  campus. It now reads the chain of calls and needs a `verify` of Mockito.
- The scan of campus takes half the time, because a scan finds the loops of a file once.

## Configuration of the consumers

The justified hits in `models/` of coffee-kitty and campus follow from a decision of each repository, so the
repository configures them once:

```toml
[tests.rules.T2b]
exclude = ["models/**"]
reason = "The model abstracts the numbers of the domain by design."

[tests.rules.I3]
exclude = ["models/**"]
reason = "The conformance tests read the model classes by reflection by design."

[tests.rules.I6]
exclude = ["models/**"]
reason = "The rule checks of the models read the models and the source on purpose."
```

A rule that the configuration turns off or narrows needs such a `reason`, and a full scan prints it.

The call orders of campus that ADR 020 requires take `code-slop: allow-file I2 ADR-020 requires the lock order` in
each of the test files.

## Writing rules in the hooks

The deterministic writing rules of the branch `writing-rules` (working tree on 2026-11-27 at 22:30) ran read-only over
texts of the kinds that the hooks check, with the rules of each kind in
[design.md](design.md#rules-of-each-kind-of-text):

- the last non-merge commits, up to 200, of the five consumers on `main` and of code-slop on `integration` (35b3e19),
  without the commits of Dependabot, with `commit` in `[writing] kinds` and the configuration of each repository;
- the descriptions and titles of the pull requests of the two consumers on GitHub (`gh pr list --state all`), without
  those of Dependabot and Qodana, as posts;
- the briefs (the inputs of `Agent` and `SendMessage`) and the replies (the text of the assistant) of the session that
  planned code-slop, and the 32 Markdown files that its `Write` calls created, with the configuration of code-slop. The
  repository holds counts and rules only, and no text of the session.

A hit is a finding of a rule. A false positive is a hit that the principle of the rule does not cover: a word of the
avoided vocabulary in a sense that the vocabulary does not avoid, a capital that the sentence case keeps, or a sentence
that names a pull request because it is about the pull request. A justified hit is one that the principle covers and
the writer keeps on purpose, such as an arrow character that the text talks about, which a code span or an exemption
comment allows. A rule blocks a kind of text in a hook only without a false positive in that kind, and
`plugins/code-slop/hooks/texts.toml` lists these rules.

| Texts | Count | Hits by rule |
| --- | --- | --- |
| commits of coffee-kitty (b8fb740) | 113 | none |
| commits of campus-coffee-consumption (80944ccf) | 170 | none |
| commits of mattermost-plugins (dd58a65) | 200 | none |
| commits of pi-mail (dafe4b7) | 150 | none |
| commits of seuhd-infra (a03508d) | 106 | W7 1 |
| commits of code-slop (35b3e19) | 200 | W4 22 |
| pull requests of coffee-kitty and campus | 45 | W1 24, W6 18, W10 7 |
| briefs | 198 | W4 91, W1 10, W10 2, W12 1 |
| replies | 595 | W4 75, W1 20, W10 6, W17 2, W11 2, W12 1 |
| Markdown files written in the session | 32 | W4 50, W1 5, W10 2, W11 2 |

| Rule | Kind | Hits | False positives | Justified | Decision |
| --- | --- | --- | --- | --- | --- |
| W4 | commit | 22 | 0 | 0; the names that code-slop renamed later, such as `escape hatch` and `gate` | deterministic |
| W7 | commit | 1 | 0 | 0; `skip quietly` | deterministic |
| W1 | post | 24 | 0 | 0; em dashes, arrows, and a dash for an empty cell of a table | blocks |
| W6 | post | 18 | 8: `This PR replaces #162` (5), `This PR supersedes` (2), `This PR is its own test` | 0 | note |
| W10 | post | 7 | 0 | 0 | blocks |
| W1 | brief | 10 | 0 | 6: the arrows of the labels of a statechart, which the brief talks about | blocks |
| W4 | brief | 91 | 1: `the visible surface` as a noun | many: names of other repositories, such as `drift check` | note |
| W10, W12 | brief | 3 | 0 | 0 | block |
| W1 | reply | 20 | 0 | 13: the arrows of a statechart and `(→)` as the topic | note, as every rule |
| W4 | reply | 75 | 1: `Visible surface` | names such as the branch `gates` and the `request gate` of campus | note |
| W11 | reply, written file | 4 | 2: `American vs. British` | 0 | note |
| W4 | written file | 50 | 43: the tables of the avoided words and `the surface that students see` | 0 | note |
| W10, W12, W17 | reply, written file | 11 | 0 | 0 | block in posts and briefs |

No rule with a hit on commit text had a false positive there, so no rule of commits becomes heuristic. The heuristic
rules gave 249 candidates, mostly W41 (bold first words of list items, 174) and W33 (`critical` and similar words,
35), and the three W33 candidates in the commits of campus are severities of advisories. They stay notes for the review
skills. The deterministic rules that apply to posts and briefs and had no hit in any of these texts block as well,
since the measurement found no false positive of them: W7, W8, W9, W13, W14, W15, W16, W18, W19, W20, W22, and W23. A
reply never blocks, so every finding in it is a note.

### Sessions of the hooks of the texts

One `claude -p` session per part (Claude Code 2.1.332, model Haiku 5.5) ran on 2026-11-27 in a scratch repository with
all parts switched on, a jar of `text-hooks` with the writing rules of `writing-rules`, and a fake `gh` on the `PATH`
that only records its arguments:

- Edits and commits: the hook after `Write` returned W1 for an em dash in `docs/notes.md`, and the agent replaced it.
  After `git commit`, the commit check returned W6 for `This commit adds the notes`, and the agent amended the commit.
  In a second session the agent kept the em dash, and the Stop hook blocked the end of the turn once and then let it
  end with the finding, as `stop-blocks` allows.
- Posts: `gh pr create` with an em dash in the body was refused with W1, and the agent posted the corrected body. When
  the agent sent the identical `gh issue comment` again, the hook answered `ask`, which `claude -p` denies, and the fake
  `gh` recorded nothing.
- Briefs and reports: a brief with an em dash was refused twice while it still had one. Its exemption comment was
  refused by the classifier of the auto mode of Claude Code, and the brief with a hyphen went through. A subagent whose
  report used `serves as` was refused once at `SubagentHandback`, sent the identical report again, and it went through
  with a note.
- Replies: a reply with an em dash and `gate` ended without a block, and the next prompt of the session got the
  additional context `code-slop: The previous reply has 2 findings of the writing rules of this repository:` with both
  findings, which the transcript shows as `hook_additional_context`.

The recorded events of Codex 0.172 show that it denies a call on `"deny"`, runs it without a word on `"ask"`, and gives
`additionalContext` to the model, so Codex gets the note instead of the question.
