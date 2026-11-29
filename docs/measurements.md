# Measurements of the test scanner, the writing rules, the hooks of the texts, and PIT

`code-slop scan-tests --candidates` ran read-only over clones of the main checkouts of the five repositories that use
code-slop, on 2026-11-27, with the defaults and without a configuration file. The clone of mattermost-plugins leaves out
`coffeekitty/server/knowledge/` and `coffeekitty/spec/`, and the clone of pi-mail leaves out `local/`. The table counts
the errors per rule and repository after the tuning that the next sections describe. A false positive is a finding where
the pattern of the rule is absent. A justified finding has the pattern on purpose, and the repository allows it with an
exemption, a configuration, or the baseline. The time is the median of three runs of the jar on one machine (16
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
| T2b | 14 | 37 | | | | 0 | 26 in `models/`, where the model abstracts the numbers by design |
| T1b | | | 6 | | | 0 | 0; the timeouts of the unit under test, which the rule defines as findings |
| I3 | 6 | 7 | | | | 0 | all 13 in `models/`, which checks the code by reflection by design |
| I4b | 4 | | | | | 0 | 0; 4 lines in 2 tests |
| I5 | | 1 | 6 | 8 | 1 | 0 | delays of a fake server or a route on purpose, and a lock released from a background job |
| I6 | 5 | 8 | | | | 0 | all 13 in `models/`, where the rule checks read the models and the source on purpose |
| N9 | | 1 | | 3 | | 0 | 0 |
| F6 | | 1 | | | | 0 | 0; `retries: process.env.CI ? 1 : 0` of `frontend/playwright.config.ts` |
| T11 | | | | | 1 | 0 | 0; a check before `&&` in the middle of a test. The 46 `[[ ]]` in the middle of a test count only with `[tests.bats] bash` before 4.1, and seuhd-infra runs Bash 5 on Ubuntu 26.04 |
| I2 (baseline) | 1 | 54 | | | | not classified | the call orders in campus that ADR 020 of campus requires |
| I1 (baseline) | 6 | 196 | 406 | 470 | 23 | not classified | see below |

I1 and I2 are heuristic and run against a baseline: A repository records the current count per file once, and a new
occurrence fails. I2 in campus has 43 findings in Kotlin and 11 in TypeScript. A check that a call did not happen, such
as `never()`, `times(0)`, or `verifyNoInteractions`, and a count of one, which the plain `verify` already expresses, are
not I2 findings. The four I1 findings of the first measurement in coffee-kitty are the incidental messages of finding
I-1 of its review, and the two new ones are expected messages of a check that an assertion lists over several lines. The
reviews counted 94 such assertions in mattermost-plugins with at least two words, and 201 test lines in pi-mail with at
least five words, against 406 and 470 here with at least three words on both sides. In mattermost-plugins, most findings
are `if !strings.Contains(got, "...")`, which the first version took for a check of absence. In pi-mail, 7 of the
findings come from the lexer of `fix-checkers`, which splits a template string of the production code at its
interpolations.

The other deterministic rules (N1 to N6, N8, T3, T3c, and I1c) gave no finding in the five repositories.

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

- N1, 10 in campus: A test name in backticks with an apostrophe, such as `user's`, opened a character literal, so the
  detector took the next function for the test. The Kotlin adapter now reads a name in backticks as an identifier.
- I5, 13 in campus and pi-mail: `setTimeout` without a delay or with a delay of 0 yields one turn of the event loop and
  waits for nothing, and a sleep in a loop polls. I5 now skips both, in every language.
- N9, 1 in campus: `.not.toThrow()` asserts that nothing throws, so its missing argument is correct.
- T1b, 5 in mattermost-plugins: an exported field of a configuration that the test passes in, and a variable that the
  test file declares itself. T1b now flags unexported fields, package variables of the production code, and the
  timeout of an HTTP client.
- T3c, 6 in mattermost-plugins: Probes under the build tag `probe` log by design. T3c and I5 skip a file that plain
  `go test` builds on no platform, by the build constraint before its package clause, such as `//go:build probe`.
- T11, 1 in seuhd-infra: `&&` inside `[[ ]]` is an operator of the condition, not a command list.
- T2b, 1 in coffee-kitty: `Int.MAX_VALUE` of the standard library. T2b now needs the class or object that declares the
  constant in the production code, or an import of the constant.
- I4b counted the imports of a test as well, so a pattern detector now skips import statements, and I6 flagged a test
  that writes a file under `src/main/`, so I6 now needs a read of the path.

## Tuning after the adversarial review

An adversarial review found 81 syntactic variants that passed 20 of the 21 deterministic rules, such as an import
alias of `@Test`, `it.only.each`, `void expect(...)`, a sleep in the loop over the cases of a table-driven test, and a
matcher on the next line. The detectors now match the tokens of the lexer, the aliases of the imports, the chains of
calls, and the loops, which a scan finds once per file. `VariantsTest` checks each variant. A new measurement on
2026-11-27, after the merge of `fix-checkers` and `fix-hooks`, found that the scanner catches 79 of the 81. The lexer
reads a here-string of bash, and a full scan reads a test file with a name that Git quotes (M2), such as
`ÜberweisungTest.kt`, `With SpaceTest.kt`, and names with a quote or a backslash. The scanner misses the exported field
and the composite literal of T1b (G07, 2), which set the configuration that a caller passes in. The first tuning
excluded them after 5 false positives in mattermost-plugins.

The same review changed the measurement in these ways:

- The scanner skips only the generated directories that a language adapter declares relative to the root, so the tests
  of a package named `build` or `vendor` count. Outside a Git working tree, the scanner walks the files on disk.
- N4 accepted only a check in parentheses. `assertThat(x).isNotNull` and `.singleElement()` are checks, and 14 false
  positives of the first version of the token detectors in campus are gone.
- I5 skips a polling loop without braces, such as `for (let i = 0; i < 150 && !done(); i++) await sleep(10)`, which gave
  4 false positives in pi-mail and 1 in mattermost-plugins, where the sleep is the post statement of the loop.
- I1 reads the values of assertions and the operands of `==` and `!=`, also over line breaks, and no longer the name of
  a test or the message of an assertion. A fixture or a helper under `test`, `e2e`, or `testdata` is not production
  code.
- I2 is heuristic, and checks that a call did not happen are not findings, as the student review of coffee-kitty asked.
- N4 of Mockito took `totpService.verify(...)` in a stub for a verification without its call, 8 false positives in
  campus. It now reads the chain of calls and needs a `verify` of Mockito.
- The scan of campus takes half the time, because a scan finds the loops of a file once.

## Configuration of the consumers

The justified findings in `models/` of coffee-kitty and campus follow from a decision of each repository, so the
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

## Writing rules

`code-slop writing --candidates --range HEAD --max-count 200` ran read-only over the main checkouts of the five
repositories and over this repository on 2026-11-27, with the defaults and without `[writing]`, so every kind of text
counted: the comments and the messages of every language, the Markdown files, and the last 200 commits without merges
(121 of coffee-kitty, 150 of pi-mail, and 105 of seuhd-infra). mattermost-plugins left out
`coffeekitty/server/knowledge/` and `coffeekitty/spec/`, and pi-mail left out `local/`, through `[writing] exclude`. The
commits were coffee-kitty b8fb740, campus-coffee-consumption 80944ccf, mattermost-plugins dd58a65, pi-mail dafe4b7, and
seuhd-infra 9387f27. A false positive is a finding on text that the rule does not mean, such as a key symbol for W1. A
finding in a copy of another text is a copy, which a repository excludes with `[writing] exclude`. The deterministic
rules without a column have no finding in any repository.

The adversarial review of 2026-11-28 found false positives that the sample of that run missed, and the branch
`fix-writing-review` removed them. `code-slop writing --range HEAD --max-count 200` of that branch then ran read-only
over the main checkouts again (coffee-kitty b8fb740, campus-coffee-consumption 80944ccf, mattermost-plugins dd58a65,
pi-mail c0ff870, and seuhd-infra 6c378d3), with the same exclusions and `**/.env*`. Every hit of a deterministic rule
was judged, except for W3 in campus and mattermost-plugins, which have more than 40 hits each: there a random sample of
40 per repository (seed 2026) was judged, and it holds every file kind of their hits (`.kt`, `.ts`, `.js`, and `.sh`
in campus, `.go` and `.sh` in mattermost-plugins), so no hit of another file kind was left to judge. The table holds
the counts of that run. The column of this repository keeps those of the first run, and its files on the branch have
no finding.

| Rule | coffee-kitty | campus | mattermost | pi-mail | seuhd-infra | code-slop | False positives |
| --- | --- | --- | --- | --- | --- | --- | --- |
| W3 sentence of more than 35 words | 11 | 284 | 217 | 34 | 15 | 0 (59 rewritten) | 0 of 140 judged; the first run had 6 |
| W4 avoided words in commits and messages | 0 | 0 | 0 | 0 | 0 | 29 commits | 0 |
| W7 magic adverb | 0 | 0 | 0 | 0 | 1 commit | 0 | 0 |
| W9 advertising | 0 | 0 | 0 | 2 copy | 0 | 0 | 0 |
| W10 heading as a question clause | 1 | 8 | 2 | 2 | 0 | 0 (3 rewritten) | 0 |
| W11 heading in title case | 0 | 8 | 0 | 0 | 0 | 0 | 0 |
| W14 ornate noun | 0 | 0 | 0 | 1 copy | 0 | 0 | 0 |
| W17 `serves as` | 0 | 1 | 0 | 1 copy | 1 | 0 | 0 |
| W18 inflated verb | 0 | 0 | 0 | 1 copy | 0 | 0 (1 rewritten) | 0 |
| W19 lead-in | 0 | 0 | 0 | 1 copy | 0 | 0 | 0 |
| W22 figurative jargon | 0 | 1 | 0 | 1 copy | 0 | 0 | 0 |
| W23 stock phrase of ai-slop | 0 | 0 | 0 | 0 | 0 | 0 | 0; the first run had 2, now W47 |

W1, W2, W5, W6, W8, W12, W13, W15, W16, W20, and W21 have no finding after the tuning below. The first run judged
a sample of 30 of the W3 findings and missed six blocks that are no sentence: the command list of a Go doc comment,
indented by a tab (`mattermost-plugins/textcheck/main.go:4`), the usage texts and tables of options of
`seuhd-infra/nas/acme/cert-install.sh:13`, `cert-renew.sh:17`, and `campus/scripts/deploy.sh:8`, the usage line of
`pi-mail/scripts/checks/session/calendar.mjs:2`, which W3 joined with the next sentence, and the table of inputs and
outputs of `campus/scripts/generate-frontend-dtos.sh:5`. It also counted the two W23 findings on `need only` as
justified, although both use the main verb `need` with an object (`campus/data/build.gradle.kts:22`,
`mattermost-plugins/README.md:70`). The second round below removed these eight, and the run of the branch differs
from the first run in nothing else. The copy is
`pi-extension/writing-rules.md` of pi-mail, which `/ai-slop:init` generated from the rules of ai-slop and the trope
catalog, and which names the words that it avoids. The 29 commits of this repository use the figurative names that
the commits of the branch `wording` replaced, and CI checks only the commits of a pull request.

The heuristic rules gave these candidates, which only the review skills judge:

| Rule | coffee-kitty | campus | mattermost | pi-mail | seuhd-infra | code-slop |
| --- | --- | --- | --- | --- | --- | --- |
| W30 negative parallelism | 0 | 0 | 1 | 1 | 0 | 0 |
| W31 fragments | 0 | 0 | 5 | 1 | 0 | 0 |
| W33 intensifiers | 0 | 12 | 0 | 1 | 0 | 2 |
| W34 counting | 0 | 7 | 6 | 5 | 1 | 4 |
| W35 vague authority | 0 | 1 | 0 | 0 | 0 | 0 |
| W38 ordinal openings | 0 | 0 | 0 | 1 | 0 | 0 |
| W40 same openings | 22 | 18 | 26 | 9 | 0 | 27 |
| W41 bold first words | 0 | 45 | 5 | 10 | 1 | 4 |
| W43 false ranges | 0 | 0 | 0 | 0 | 2 | 0 |
| W45 hyphen as a dash | 0 | 0 | 0 | 2 | 0 | 0 |
| W47 `need only` | 0 | 1 | 1 | 0 | 0 | 0 |

### Tuning of the writing rules

Each change below removed false positives of the first run, and no deterministic rule had to move to the heuristic
class:

- W1 took the whole range of arrows, so the shift key of pi-mail (U+21E7) counted. It takes the plain and the double
  arrows now. A code span or a quotation that a line opens and the next line closes hid nothing before, which exposed
  six ellipses in code spans of campus. Both now count as one word on the line that opens them.
- W1 and W12 found the bad examples of the Vale fixtures of campus and of a test fixture of pi-mail. Directories of
  test data, such as `fixtures` and `testdata`, keep their wording now.
- W3 joined two sentences when the second started in lowercase, such as with a command or a package name, and a
  finding in a doc comment named the line of `/**`. A sentence now ends at every mark before a space, except after
  `e.g.`, `i.e.`, `etc.`, `vs.`, and `cf.`, and the finding names the line of the sentence.
- W5 found the `I` of a quotation that a Go comment wraps over two lines, which the change of W1 fixed too.
- W10 found the question titles of the decision records of campus and of this repository. A direct question and the
  title of a document stay now.
- W11 took the ID of a requirement of coffee-kitty, as in `FR-10 Raise Kitty Balance`, for the first word, and a
  product name for title case. It now skips the IDs, counts a word as a proper noun when any Markdown file of the
  repository writes it with a capital in the middle of a sentence, and needs every other word in capitals. A part in
  parentheses, as in `Spelling (American vs. British)`, and the title of a document, such as `AI Slop Review` or the
  name of a requirement of coffee-kitty, keep their capitals.
- W17 found `can serve as` of pi-mail, which replaces no copula. It takes `serves as` and `stands as` only.
- W18 leaves out `harness`, because a test harness is an established term, and the bare `leverage`, which is also a
  noun. W22 leaves out `gate`, `drift`, and `lands`, which have literal senses in the consumers, and a repository adds
  them to `[vocabulary.avoid]` as this repository does.

### Second round of the tuning

The review of 2026-11-28 reproduced each false positive in a probe repository, and each fix has a test that failed
before it:

- W3 and W1 leave out the code of a comment: a fenced block, a line indented by a tab, as Go writes a code block, a
  block indented by four spaces more than the text after a blank line, and a commented-out declaration with its
  continuation lines. A row of a table, with a gap of two spaces between two words, is a paragraph of its own, and so
  is the line after it, which turns the six blocks of the first run into rows. A `\n` of a message breaks its line, so
  a help text that a program prints gets rows too.
- A sentence ends after a URL, after a quotation that ends with its mark, and after `etc.` before a capital. A quote
  opens after a space and before a character, and it closes an open quotation before a space or a mark, so a nested
  quotation stays one and the mark of inches in `12"` opens none. An earlier form of this change ended the quotation of
  `pi-mail/pi-extension/writing-rules.md:408` at its nested quote and gave a W1 finding, which the form on the branch
  does not.
- W23 keeps `need not`, and `need only` moves to the heuristic rule W47, because a list of words cannot tell the modal
  from the main verb with an object. Its two candidates are the two findings of the first run.
- Two judged hits of W3 are close calls, and both count as meant: `pi-mail/hammerspoon/pi_mail/thread.lua:456` runs the
  options of a function into one sentence of 37 words, and `seuhd-infra/tests/nas-acme.bats:11` names the line after
  `Synology Inc.`, where W3 splits a sentence of more than 50 words.
- The other changes of the round, such as the wider ranges of W1 and W2, the trailers of a commit message, the
  exemption comments, the HTML lines, the GitHub alerts, and the phrases across a line break or a hyphen, gave no
  further hit in the five repositories.

### Glossary check

`code-slop glossary --check` ran over the four repositories with a glossary, with the records of the scope paragraph
of campus (`CHANGELOG.md`, `doc/20*.md`, and `doc/adr/*`) left out:

| Repository | Violations | Uses in one sense | Identifiers | Head nouns | Without an entry | Definitions |
| --- | --- | --- | --- | --- | --- | --- |
| coffee-kitty | 0 | 325 | 127 | 62 | 100 | 1 |
| campus-coffee-consumption | 1 | 949 | 469 | 271 | 100 | 7 |
| mattermost-plugins | 1 | 345 | 123 | 738 | 100 | 2 |
| pi-mail | 0 | 174 | 9 | 242 | 100 | 0 |

The table holds the run of 2026-11-28 on the same commits as the writing rules above. It reads the prose of a file as
the writing rules do, without quotations, blockquotes, and the lines of an exemption comment of MD9 or CM13, so fewer
uses count than in the first run. It judges a definition as `scan_glossary.py` of ai-slop does, so the six own-term and
mutual candidates of the first run that it no longer gives all name a term inside a longer term of the same glossary,
such as `bean` in `bean catalog` of campus and `device` in `device token` of mattermost-plugins.

The violation of campus is `stream membership` in a test comment (`LoggedEntityTypeTest.kt:7`), which the row
`| membership | all users | Retired. |` of its glossary avoids in every sense. The row means the set of all users, so
the defect is in its scope, and with the scope `For the set of all users.` the use becomes a candidate that a review
judges. The violation of mattermost-plugins is `approval`, a term of the glossary that its table of vocabulary to avoid
also lists. The first
run had three more in campus: `event store` matched the verb in `an event stores`. A word of the glossary now matches as
a whole word, as every avoided word does. `system` of campus, which the glossary avoids only in lowercase, no longer
counts as the term `SYSTEM`. The candidates are many, so the check lists the five most used phrases per term and the
hundred most used compounds without an entry.

### Texts of a session

The hooks of the branch `text-hooks` check the texts of a session too, which the catalog names as the kinds `post`,
`brief`, `report`, and `reply`. `code-slop writing --as <kind> --candidates` read the texts that the measurement of
that branch collected, with the configuration of this repository: 196 descriptions of pull requests of coffee-kitty
and campus as posts, 198 briefs, 595 replies, and 32 Markdown files that a session wrote as documents.

| Rule | Posts | Briefs | Replies | Written files | False positives |
| --- | --- | --- | --- | --- | --- |
| W1 typed characters | 24 | 10 | 20 | 4 | 0; the arrows of a statechart that a text talks about are justified |
| W6 announcement | 10 | | | | 0 after the tuning below |
| W10 heading as a question clause | 7 | 2 | 6 | 2 | 0 |
| W12 `lives in` | 0 | 1 | 1 | 0 | 0 |
| W17 `serves as` | 0 | 0 | 2 | 0 | 0 |
| W4 avoided words, candidates | 37 | 89 | 74 | | names of branches and checks of other projects |

The first run of that branch found false positives of three rules, which this branch now handles:

- W6 matched `This PR replaces #162`, `This PR supersedes`, and `This PR is its own test`. It now leaves out a
  sentence that relates the change to another one and the forms of to be and to have, and its ten remaining findings in
  posts all announce the change, as in `This PR moves`.
- W4 matched the rows of tables that list the avoided words, and the noun in `the surface that students see`. A table
  whose first header is Avoid quotes its words now. W4 gives candidates in posts, briefs, reports, and replies,
  because these texts use such nouns and name the branches and checks of other projects, such as the branch `gates`,
  which keep their names (`candidate-kinds` of the rule).
- W11 matched `Spelling (American vs. British)`. A part in parentheses no longer counts, and W11 gives candidates in
  the texts of a session, which have no Markdown files around them that show the proper nouns.

### Third-party text and public repositories

The review of the overfitting of 2026-11-29 ran the writing rules over text that the tuning above never read, and it
found false positives of W5, W7, W9, W10, W12, W17, W18, and W22. The branch `fix-overfit-text` removed their causes,
and `code-slop writing --candidates` then ran read-only with the jar of 6e0ec74f and with the jar of the branch, with
the same configuration, over four groups of text:

| Group | Text |
| --- | --- |
| third-party | the 97 Markdown files of `docs/` of Homebrew/brew f0d978b35c and the commits of `HEAD~100..HEAD`, the Markdown files of oh-my-zsh c014070 and its last 100 commits, and 13 Go modules, such as testify, logrus, go-cmp, and uuid |
| holdout | the last 200 commits and the files of spring-petclinic-kotlin 9823b3a, okio f0e3f47, mattermost-plugin-github a4650a1, cobra adbc881, zod d40c329, swift-argument-parser d225b6f, rbenv 07e9b1e, and requests 3c7baaa |
| unseen | the last 100 commits and the files of hallucite 21c76a6, code-quality-mentor 83035cb, ai-slop-skill 2f90fa8, pymarkdown-skill b1aef99, and lecture-cut ecfe9ee9, which the group wrote and the tuning never read |
| consumers | the five consumers at coffee-kitty b8fb740, campus 7c3ddf9e, mattermost-plugins dd58a65, pi-mail aaed429, and seuhd-infra 406e72a |

lecture-cut left out the tables of `checks/overlay-scan.md` and the reports `courses/**/report.md`, which its programs
write, and mattermost-plugins and pi-mail left out the paths of the runs above. Claude Code judged every deterministic
hit outside the consumers, except those of W1 and W3: For W1 it read every arrow and ellipsis and a random sample of 30
of the quotes and dashes (seed 2026), and for W3 a random sample of 20 of the 91 hits of the holdout. The table holds
the deterministic findings with the jar of 6e0ec74f and with the jar of the branch, and the candidates that the changes
added:

| Rule | Third-party | Holdout | Unseen | Consumers |
| --- | --- | --- | --- | --- |
| W1 | 172 -> 165 | 677 -> 673 | 158 -> 152 | 1 -> 1 |
| W2 | 1 -> 0 | 37 -> 35 | 0 -> 0 | 0 -> 0 |
| W3 | 42 -> 26 | 91 -> 89 | 177 -> 165 | 583 -> 583 |
| W5 | 4 -> 0 | 35 -> 23 | 321 -> 4 | 0 -> 0 |
| W6 | 0 -> 0 | 18 -> 18 | 0 -> 0 | 0 -> 0 |
| W7 | 1 -> 1 | 12 -> 6 (+6 candidates) | 10 -> 5 (+5 candidates) | 1 -> 0 (+1 candidate) |
| W8 | 0 -> 0 | 11 -> 0 (+11 candidates) | 0 -> 0 | 0 -> 0 |
| W9 | 2 -> 1 (+1 candidate) | 3 -> 0 (+3 candidates) | 3 -> 0 (+2 candidates) | 2 -> 0 (+2 candidates) |
| W10 | 17 -> 8 | 11 -> 11 | 21 -> 21 | 13 -> 12 |
| W11 | 11 -> 0 (+11 candidates) | 43 -> 0 (+45 candidates) | 0 -> 0 | 8 -> 0 (+8 candidates) |
| W12 | 7 -> 0 (+7 candidates) | 12 -> 0 (+12 candidates) | 6 -> 0 (+5 candidates) | 1 -> 0 (+1 candidate) |
| W13 | 1 -> 1 | 0 -> 0 | 0 -> 0 | 0 -> 0 |
| W14 | 1 -> 1 | 0 -> 0 | 2 -> 1 | 1 -> 0 |
| W17 | 5 -> 3 (+2 candidates) | 1 -> 1 | 4 -> 1 (+3 candidates) | 3 -> 1 (+2 candidates) |
| W18 | 7 -> 5 | 8 -> 4 (+2 candidates) | 5 -> 4 | 1 -> 0 |
| W19 | 3 -> 3 | 2 -> 2 | 1 -> 1 | 1 -> 1 |
| W20 | 1 -> 1 | 4 -> 4 | 0 -> 0 | 0 -> 0 |
| W22 | 2 -> 1 | 18 -> 8 | 2 -> 1 | 2 -> 1 |
| W23 | 0 -> 0 | 1 -> 0 (+1 candidate) | 3 -> 0 (+3 candidates) | 0 -> 0 |

After the changes, Claude Code found no false positive among the deterministic findings, and these hits count as
meant:

- W3 drops in the Go modules from 42 to 26, because a license notice is no comment text now (the section on the comment
  rules below), and the other hits are sentences of more than 35 words.
- The typed characters of W1 are a convention of plain text, and the hits are typographic quotes, dashes, arrows, and
  ellipses in prose, also in text that people wrote years ago, such as the apostrophes of Homebrew and okio.
- W5 and W6 find the first person and the announcement of a change also in the commits of people, such as `I could
  never reproduce this myself` of rbenv and `This patch adds` of cobra. Both rules state what a commit message says, so
  these hits are meant.
- Two hits name the words of a style guide without a mark: `notably,` (W19) in `rules-general.md:53` and `landscape`
  (W14) in `rules-rationale.md:117` of ai-slop-skill. A style guide that lists the words that it restricts goes into
  `[writing] exclude`, as the copy of ai-slop in this repository does.

The changes that removed the false positives:

- W5 needs a verb after the pronoun I, so `Part I`, `func(T, I) bool`, and the Unicode name `LATIN SMALL LETTER I` pass.
- W10 keeps a heading that ends with a question mark, or whose question word an auxiliary verb follows in any case, also
  with not, as in `How Has This Been Tested?` and `Why don't you rewrite Homebrew in Rust to make it faster?`.
- A word of a list that also has a literal or a technical sense gives a candidate (`candidate-words`): `quietly` (W7)
  for the volume of speech in lecture-cut, `seamless`, `elegant`, and `cutting-edge` (W9), `lives in` (W12), `stands
  as` (W17) in `stands as a candidate`, `a classic` (W8) in the classic OAuth app of GitHub and the classic API of zod,
  and the bare `delve` (W18) for the debugger Delve. W12 fails on `actually lives`, and W18 on `delve into`.
- W18 leaves out the noun `utilization`, and W22 leaves out `escape hatch`, which this repository keeps in its
  `[vocabulary.avoid]`.
- A quotation in single or typographic quotes keeps its words, and W1 still finds the typographic quotes. A line or a
  passage in another language than English keeps its words and its typography, such as the German transcripts of
  lecture-cut.
- The first column of a table of short labels names its words, such as the symbols of the prompt of oh-my-zsh and the
  table of restricted words of ai-slop. The text of `<kbd>` is code, as in `<kbd>→</kbd>` of zsh-autosuggestions.
- W2 finds an emoji by its Unicode properties, so the ballot X that `brew info` prints passes, and an emoji after an
  article names the symbol, as in `a ⚠️ entry` of zod. The rules of words keep a sentence with a keyword of BCP 14, such
  as `Implementations SHOULD utilize UUID version 7` of uuid.
- W11, the sentence case of headings, and W23, the plain forms of the phrases of ai-slop, state conventions that people
  who write title case or `need not` do not follow, such as the 43 headings of the holdout. They give candidates until
  `[writing] conventions` names them, as `config/code-slop.toml` does.

## Writing rules in the hooks

The deterministic writing rules of the branch `writing-rules` (working tree on 2026-11-27 at 22:30) ran read-only over
texts of the kinds that the hooks check, with the rules of each kind in
[design.md](design.md#rules-of-each-kind-of-text):

- the last non-merge commits, up to 200, of the five consumers on `main` and of code-slop on `integration` (c55e1c1),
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
| commits of code-slop (c55e1c1) | 200 | W4 22 |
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

## Writing rules of instructions and briefs

The branch `instruction-rules` added the kind `instruction` and the rules W3, W24, and W48 to W52 for instructions and
briefs. On 2026-11-29, `code-slop writing --candidates` of that branch ran read-only over these texts:

- the skills, `AGENTS.md`, `CLAUDE.md`, and the prose fields of the catalogs of code-slop (6e0ec74f, with
  `--kinds instruction`);
- the skills, `AGENTS.md`, and `CLAUDE.md` of ai-slop-skill (2f90fa8), and its rule files `shared/rules-*.md` with
  `--as instruction`;
- `AGENTS.md`, `CLAUDE.md`, and `.claude/rules/` of the branches of the five consumers that switch to code-slop:
  coffee-kitty (d811316), campus-coffee-consumption (b3f255e7), mattermost-plugins (d74a4b7), pi-mail (09d643a), and
  seuhd-infra (4a3ab12);
- the 94 briefs of the Agent tool in the session that built this branch, with `--as brief` in an empty repository,
  so that no glossary defined an abbreviation.

A true finding is one that the principle of the rule covers. A false finding is one on text that the rule does not
mean, such as a word in capitals that is no abbreviation. The repository holds the counts only, and no text of the
session.

| Rule | code-slop | ai-slop | coffee-kitty | campus | mattermost | pi-mail | seuhd-infra | Briefs |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| W3 more than 35 words | 72, now 0 | 137 | 6 | 136 | 37 | 2 | 0 | 169 |
| W24 a thing as the actor | 3, now 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| W48 26 to 35 words | 164, now 192 | 269 | 38 | 235 | 80 | 5 | 1 | 264 |
| W49 light verb and noun | 3, now 1 | 2 | 1 | 1 | 0 | 0 | 0 | 6 |
| W50 passive without actor | 57, now 56 | 220 | 6 | 92 | 47 | 2 | 1 | 199 |
| W51 colon setup | 0 | 1 | 0 | 1 | 0 | 0 | 0 | 4 |
| W52 abbreviation | 29, now 9 | 40 | 24 | 80 | 15 | 2 | 1 | 167 |

| Rule | Judged | False | Decision |
| --- | --- | --- | --- |
| W3 | all 72 of code-slop, 25 of the consumers, 20 of ai-slop and the briefs, and 40 more of the briefs | 0 | fails in `instruction`, refuses a brief |
| W24 | every hit: 3 of code-slop | 0 | fails in `instruction`, refuses a brief |
| W48 | 20 | 9 with one point, which the rule keeps | candidate |
| W49 | all 13 of the first run | 9: a causative `make`, as in `make a failing check pass`, and `give` with two objects | candidate |
| W50 | 20 | 9: an adjective such as `is untrusted`, an idiom such as `what is left`, or an unknown actor | candidate |
| W51 | all 6 | 2: `They` after the sentence that names its subject | candidate |
| W52 | every distinct abbreviation of 338 hits | 4: `IntelliJ IDEA` twice, the level `AA` of WCAG, and the graph format `DOT` | candidate |

The first run found false findings that the tuning removed. Each change has a test that failed before it:

- W24 matched a denial that states the rule, as in `a repository cannot fix anything` in two briefs, and the command
  `Record changes to` of mattermost-plugins. It now leaves out a modal with not and a singular noun without an article.
  A probe over the other Markdown files of the repositories found three nouns after a preposition, as in `a change of
  the template changes the check`, and W24 now leaves out a noun after a preposition.
- W52 matched the key words of RFC 2119, the methods of HTTP, the levels of a log, a key word of the configuration of
  TLC such as `INVARIANT`, and an identifier with a hyphen such as `CC-BY-4.0`. The list `capitals` names the words
  that a convention writes in capitals, a word of more than five letters is no abbreviation, and an identifier with a
  hyphen keeps its name. The four false findings that remain are names in capitals, which a list of words cannot tell
  from an abbreviation, so W52 gives candidates. A repository can define such a name in its glossary.

Every rule of documents names the kind `instruction` too. These rules gave no finding in the prose fields of the
catalogs of code-slop. In the other instructions, they gave the findings of documents that the measurement above
judged, such as W11 in the rules of campus, and in the briefs, W1, W10, and W22 found true findings, such as
`escape hatch`.

The findings of code-slop are rewritten, and `gradle check` passes with `instruction` in `[writing] kinds`. The
remaining W52 candidates of code-slop are rule IDs, such as `CM13`, which a later change of the IDs replaces. The
rewrite split long sentences into sentences of 26 to 35 words, so W48 has more candidates than before.

## Comment rules on third-party code

The review of 2026-11-29 found that the comment rules fail the license notices and the directives of common tools in
code that the consumers did not write, and that the limit of CM3 came from the doc comments of the consumers. On the
same day, `check-comments` ran read-only before and after the fixes, with `[comments] languages` of all seven
languages and `**/_vendor/**` left out, as `configs/comments-own.toml` of the review sets it. The vendored Python ran
with `[comments] languages = ["python", "shell"]`. The corpora were:

- 267 Go files of 13 modules of `~/go/pkg/mod`, such as testify, logrus, go-cmp, and go-plugin;
- the 369 vendored Python files of pymarkdown-skill (`src/_vendor`), such as pymarkdown, wcwidth, and yaml;
- 397 JavaScript files of 20 packages of npm, such as lru-cache, semver, and marked, only for the doc comments;
- eight public repositories that no agent of the group wrote, each a clone of about 200 commits: spf13/cobra
  (adbc881), square/okio (f0e3f47), apple/swift-argument-parser (d225b6f), colinhacks/zod (d40c329),
  mattermost/mattermost-plugin-github (a4650a1), spring-petclinic/spring-petclinic-kotlin (9823b3a), rbenv/rbenv
  (07e9b1e), and psf/requests (3c7baaa).

| Corpus | CM1 | CM3 | On a license notice | On a directive |
| --- | --- | --- | --- | --- |
| 13 Go modules | 1,383 -> 1,170 | 217 -> 0 | 160 -> 0 | 39 -> 0 |
| vendored Python | 7,114 -> 6,085 | 1 -> 0 | 6 -> 0 | 1,036 -> 13 |
| swift-argument-parser | 928 -> 577 | 166 -> 0 | 174 -> 0 | 209 -> 30 |
| zod | 4,869 -> 4,860 | 20 -> 0 | 0 | 10 -> 0 |
| mattermost-plugin-github | 809 -> 640 | 12 -> 0 | 167 -> 0 | 2 -> 0 |
| requests | 574 -> 572 | 0 | 1 -> 1 | 2 -> 0 |
| rbenv | 46 -> 46 | 10 -> 0 | 0 | 0 |
| cobra | 512 -> 473 | 11 -> 0 | 36 -> 0 | 4 -> 0 |
| spring-petclinic-kotlin | 79 -> 55 | 10 -> 0 | 25 -> 0 | 1 -> 0 |
| okio | 1,658 -> 1,318 | 144 -> 0 | 307 -> 0 | 37 -> 0 |

CM2 had no finding before or after. A finding on a license notice is a finding whose comment holds a copyright line,
an SPDX line, or the text of a license. A finding on a directive is a finding on the line of a directive of a tool
that the profiles now name, such as `// swift-format-ignore`, `/* ktlint-disable */`, `// +build`, or `# pylint:`.
The remaining 43 findings on a directive are groups in which a comment follows the directive, such as
`// swift-format-ignore: NeverForceUnwrap` above `// Statically known valid raw value.`, and CM1 means that comment.
The remaining finding on a license notice is `docs/conf.py:204` of requests, a comment about the copyright line of
the documentation, which CM1 means. In the Go modules, the generated files, such as the assertion functions of
testify, held 28 findings of CM1 and 49 of CM3, and they now stay out of the check.

A sample of 22 of the remaining CM1 findings, two or three per repository, holds 20 comments that state a step, a
reason, or a value, such as `// Pass an array to subcommands to set up a nested tree of subcommands.`, which the
pointer convention of CM1 moves out of the code. The other two are in `gradlew` of spring-petclinic-kotlin, a copy of
the Gradle wrapper, which `[comments] exclude` leaves out. These repositories do not follow the convention, so only
`[comments] languages` turns on CM1 to CM3. With only `[writing] kinds = ["comment"]`, the eight repositories get no
finding of CM1 to CM3.

### Length of the doc comments

`check-comments` with `max-doc-lines = 0` printed the length of every doc comment, counted without its blank lines.
The docstrings of Python are strings, so requests has no doc comment.

| Corpus | Doc comments | Median | 90th percentile | 99th percentile | More than five lines |
| --- | --- | --- | --- | --- | --- |
| 13 Go modules | 2,701 | 2 | 5 | 17 | 217 (8%) |
| 20 npm packages | 768 | 2 | 5 | 14 | 76 (10%) |
| swift-argument-parser | 630 | 2 | 10 | 34 | 164 (26%) |
| zod | 477 | 1 | 3 | 12 | 20 (4%) |
| mattermost-plugin-github | 298 | 1 | 3 | 9 | 12 (4%) |
| rbenv | 34 | 3 | 8 | 14 | 10 (29%) |
| cobra | 329 | 1 | 4 | 8 | 11 (3%) |
| spring-petclinic-kotlin | 50 | 3 | 7 | 8 | 9 (18%) |
| okio | 889 | 2 | 10 | 25 | 143 (16%) |

The 90th percentile is between 3 and 10 lines, and 3 to 29 percent of the doc comments of a corpus have more than five
lines. A sample of 19 doc comments with more than five lines, 9 of the Go modules and 10 of the npm packages, holds 17
contracts with examples, lists, or notes, such as `NotSubsetf` of testify with four calls as examples. The other two
are one comment of lru-cache that repeats its first sentence, in two of its builds. No default limit fits these
corpora, so CM3 applies only with `max-doc-lines` or `max-package-lines`, which each repository sets from its own doc
comments, as mattermost-plugins (4) and pi-mail (5) do.

## Equivalent mutants of PIT

On 2026-11-27, the tests of the branches `kill-lang`, `kill-lang2`, `kill-ts`, `kill-kotlin`, `kill-go-core`, and
`tokens-api` killed most surviving mutants of `lang` and of the detectors, and the reviews on these branches judged the
rest equivalent or reachable only by contrived input. The list below keeps those that still survive or have no test in
the measurement of ADR 011 at c6c94bc, with the lines of c6c94bc. For each mutant that a review names, the PIT report of
its branch gave the class, the method, the signature, the mutator, and the description, and the source of the named line
at the commit of the review showed the code that the review describes. A lookup by these five fields found the mutant in
the reports of c6c94bc, and the source of its line there holds the same code.

Kotlin compiles the body of an inline function of the standard library, such as `any`, `all`, `count`, or
`forEachIndexed`, into its caller, under line numbers after the end of the source file. The reviews read some mutants of
such code and judged them equivalent, such as the shortcut for an empty `Collection` and the checks for an overflow of
an index or a count, which no input of this code reaches. In the reports of c6c94bc, 322 of the 814 mutants that survive
or have no test have a line after the end of their file, and 11 more are in the comparators of `sortedBy` and similar
functions, which Kotlin compiles into classes of their own. The table leaves these mutants out, except the comparator of
`Loops`, which a review named. The paths are relative to `cli/src/main/kotlin/de/seuhd/codeslop/cli/`.

| File | Lines (mutants) | Mutator of PIT | Why no test kills the mutant |
| --- | --- | --- | --- |
| `lang/Loops.kt` | 77, 151, 158, 172, 175, 197 | `CONDITIONALS_BOUNDARY` | No bracket is its own partner. |
| `lang/Chains.kt` | 110, 121 | `CONDITIONALS_BOUNDARY` | No bracket is its own partner. |
| `lang/Expressions.kt` | 71 | `CONDITIONALS_BOUNDARY` | No bracket is its own partner. |
| `lang/Loops.kt` | 166, 170, 184 | `CONDITIONALS_BOUNDARY` | The bound is at the end of the tokens. |
| `lang/Loops.kt`, `lang/Chains.kt` | 137, 263; 276 | `CONDITIONALS_BOUNDARY` | `isWord` of a negative index is false, so the guard `> 0` adds nothing. |
| `lang/Loops.kt` | 17 | `CONDITIONALS_BOUNDARY` | `it in innermost.indices` always holds. |
| `lang/Loops.kt` | 12, the comparator of `sortedBy` | `PRIMITIVE_RETURNS` | `find()` returns the loops in order. |
| `lang/Loops.kt` | 102 | `MATH` | Only `;` before `for` on the same line reaches it. |
| `lang/Chains.kt` | 157 | `CONDITIONALS_BOUNDARY` | Only an unbalanced `[` in a file that starts with `.` reaches it. |
| `lang/Expressions.kt` | 69 | `CONDITIONALS_BOUNDARY` | A comparison as the last token leaves an empty right side. |
| `lang/Tokens.kt` | 81 (2) | `CONDITIONALS_BOUNDARY`, `EMPTY_RETURNS` | The partner of an opening parenthesis comes after it, so it is never at index 0, and `Collections.emptyList()` is empty as well. |
| `lang/Tokens.kt` | 210 (3) | `CONDITIONALS_BOUNDARY` | The positions hold backticks, never a newline. |
| `lang/Lexer.kt` | 87 | `CONDITIONALS_BOUNDARY` | `previousWord` runs after a character that is not blank, so `end` never reaches 0. |
| `lang/Lexer.kt` | 93, 416 | `CONDITIONALS_BOUNDARY` | `indexOf` never returns 0 there. |
| `lang/Lexer.kt` | 185 (3) | `MATH` | The search for the close starts later only inside the opener `--[==[`, which holds no `]`. |
| `lang/Lexer.kt` | 220 | `VOID_METHOD_CALLS` | The loop steps over the closing bracket anyway. |
| `lang/Lexer.kt` | 447 | `CONDITIONALS_BOUNDARY` | The next line checks offset 0 again. |
| `lang/Imports.kt` | 55 | `MATH` | Only a Kotlin script line such as `PI * 2` right after an import reaches it. |
| `lang/LanguageAdapter.kt` | 15, 22, 35 (2) | `EMPTY_RETURNS` | `Collections.emptyList()` and `""` replace values that are empty already, and Kotlin never calls the bridges of `DefaultImpls`. |
| the adapters of AppleScript, Lua, Python, and the shell | 8 (2) and 13; 11; 8; 7 | `EMPTY_RETURNS` | The same. |
| `tests/detectors/common/AssertedTexts.kt` | 79 | `MATH` | The extra token is in the operand already, or holds no words. |
| `tests/detectors/kotlin/Jvm.kt` | 43 | `CONDITIONALS_BOUNDARY` | The last token of a lambda is never a call name. |
| `tests/detectors/kotlin/Jvm.kt` | 576 | `CONDITIONALS_BOUNDARY` | The bound is at the last token, which cannot start a constant. |
| `tests/detectors/kotlin/Jvm.kt` | 577 | `CONDITIONALS_BOUNDARY` | An owner is removed at its own brace. |
| `tests/detectors/kotlin/Jvm.kt` | 579 | `MATH` | `X::class <word>` adds no owner that holds a constant. |
| `tests/detectors/kotlin/Kotlin.kt` | 107 (2) | `CONDITIONALS_BOUNDARY` | The bounds are at the first and the last token. |
| `tests/detectors/kotlin/Kotlin.kt` | 127, 128 | `MATH` | `@Disabled` and `@Ignore` of JUnit take only `value`. |
| `tests/detectors/typescript/Script.kt` | 213, 225 | `MATH` | The walk to the enclosing bracket ends at the same bracket from either start. |

The list leaves out the entries of the reviews that the check could not confirm at c6c94bc:

- the two mutants of `tests/detectors/go/GoTesting.kt:223` of `tokens-api`, whose line is gone;
- `tests/detectors/common/AssertedTexts.kt:55` of `tokens-api`, because the test of a range moved into the class
  `Ranges`, and no review read its mutants;
- the entries of `kill-ts` and `kill-kotlin` for the files that `tokens-api` moved onto the navigation of the tokens,
  which `tokens-api` reports as gone with the guards that held them;
- the entries without a line, such as "about 40" in Go and the core and "index boundaries where 0 and -1 give the same
  result" in the TypeScript detectors.

The `interpreters` of `lang/LanguageAdapter.kt:29` and of the adapters of Go, Kotlin, Swift, and TypeScript came after
the reviews and have the same mutant of `emptyList()`, which no review read.
