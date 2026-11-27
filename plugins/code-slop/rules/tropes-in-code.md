# The tropes of tropes.fyi in the text of a code repository

This table names each trope of the catalog of [tropes.fyi](https://tropes.fyi) by [ossama.is](https://ossama.is), as
fetched on 2026-11-27 (49 tropes, sha256 `e6a703ee30d9`), and says in code-slop's own words where it shows up in a
repository and how code-slop finds it. The catalog itself is third-party text. The review skills fetch it live with
`code-slop tropes` and never copy it. A rule ID names the rule of `rules/writing.toml` that applies the trope. A trope
without a rule is a matter of judgment, which the review applies with the fetched catalog.

The kinds of text are those of `rules/writing.toml`: `comment` (line, block, and doc comments), `commit` (subjects and
bodies), `pr` (descriptions of pull requests and issues), `message` (output, logs, and errors of a program), and `doc`
(README, decision records, changelog, design notes, skills). Names, such as identifiers and test names, are a sixth
kind, which only the review and the glossary check read.

| Trope (status) | Kinds | How it looks there | code-slop |
| --- | --- | --- | --- |
| Negative parallelism (consistent) | commit, pr, doc | `This isn't a refactor; it's a fix.` | W30, heuristic |
| Em-dash addiction (consistent) | all | dashes as pauses in comments and commit bodies | W1; W45 for `--` and spaced hyphens, heuristic |
| Short punchy fragments (rising) | doc, pr, commit | `Fast. Simple. Tested.` in a README | W31, heuristic |
| Reasoning leak (new) | comment, commit, pr | `Let me fix this`, `As requested, ...`, `Now we call the parser` | W5; W32 for `now we`, heuristic |
| Premise stacking (new) | pr | three paragraphs of context before a one-line request | judgment |
| Preamble (new) | commit, pr, comment | `This commit updates ...`, `This function is responsible for` | W6; W46 in doc comments, heuristic |
| Grandiose stakes inflation (rising) | commit, pr, doc | `a critical fix that greatly improves the reliability` | W33, heuristic |
| Compulsive counting (new) | commit, pr, doc | `This change makes three improvements:` | W34, heuristic |
| Invented concept labels (rising) | comment, doc, name | `the retry paradox`, a test named after an invented label | candidates of `code-slop glossary --check` |
| Rule of Three (consistent) | doc, pr | `fast, reliable, and secure` in a README | judgment |
| Belaboring the unnecessary (new) | comment, pr | a comment that defends an obvious choice at length | judgment |
| Magic adverbs (consistent) | comment, commit, doc, message | `quietly drops the event`, `seamlessly` | W7 |
| The tie-back (consistent) | pr, doc | a closing `So, this answers the question of ...` | judgment |
| Vague attributions (consistent) | comment, doc, pr | `best practice says`, `experts recommend` | W35, heuristic |
| Self-echo (new) | doc, pr | a phrase that returns in every paragraph | judgment |
| Quotable one-liners (new) | doc, name | a tagline such as `Code that speaks for itself.` | judgment |
| Forced figurative language (new) | all, name | `footgun`, `under the hood`, `escape hatch` | W22, and `[vocabulary] avoid` (CM13, MD9, W4) |
| Never-ending conclusion (new) | pr | a final paragraph that adds clause after clause | judgment |
| Comma-clipped trailing phrase (new) | commit, pr | `Fixed the parser, finally.` | W36, heuristic |
| Synonym cycling (new) | comment, doc, message, name | one concept named `user`, `member`, and `account` | the glossary (CM13, MD9, W4), and the candidates of `code-slop glossary --check` |
| Appeal to familiarity (new) | comment, doc | `the classic double-checked locking`, `as everyone knows` | W8 |
| Promotional language (new) | doc, pr, message | `blazing fast`, `production-ready` | W9 |
| `Where / What / Why headers` (new) | doc, pr | `## Why this matters`, `## What changed` | W10 |
| `Where it actually lives` (new) | comment, doc | `the logic lives in` | W12 |
| Collaborative communication (consistent) | comment, commit | `here we check the header` | W32, heuristic |
| `Not X. Not Y. Just Z.` (consistent) | doc, pr | `Not a framework. Not a library. Just a script.` | W37, heuristic |
| `Here's the kicker` (consistent) | pr, doc, comment | `Here's the thing:` | W13 |
| Fractal summaries (rising) | pr, doc, comment | sections that repeat each other; a doc comment that repeats the name | judgment, and CM3 for doc comments |
| Excessive enumeration (rising) | commit, pr, doc | `The first change ... The second change ...` | W38, heuristic |
| Title case headings (consistent) | doc | `## Running The Tests Locally` | W11 |
| `Tapestry and landscape` (consistent) | doc, pr | `the landscape of test tools` | W14 |
| `The X? A Y.` (fading) | comment, pr, doc, commit | `The fix? A missing lock.` | W39, heuristic |
| Anaphora abuse (fading) | doc, pr | five bullets that start with `It` | W40, heuristic |
| Bold-first bullets (fading) | doc, pr | every bullet opens with a bold phrase | W41, heuristic |
| `Think of it as` (fading) | comment, doc | `Think of the cache as a notebook` | W15 |
| Unicode decoration (fading) | all | arrows, curly quotes, emoji in subjects and log lines | W1, W2 |
| Rapid-fire historical analogies (fading) | doc | `Git did this, Docker did that` | judgment |
| `Imagine a world where` (fading) | doc, pr | a README that opens with `Imagine` | W16 |
| False vulnerability (fading) | pr, commit | `To be honest, I wasn't sure` | W42, heuristic |
| False ranges (fading) | doc | `from parsing to deployment to observability` | W43, heuristic |
| `The serves-as dodge` (fading) | comment, doc | `This class serves as the entry point` | W17 |
| One-point dilution (fading) | doc, pr | one argument restated in every section | judgment |
| Content duplication (fading) | doc, comment | the same paragraph in the README and in AGENTS.md | judgment, and CM11 for comments that restate the code |
| `Delve and friends` (fading) | all | `delve`, `utilize`, `leverages` | W18 |
| `It's worth noting` (fading) | comment, commit, pr | `It's worth noting that`, `Importantly,` | W19 |
| `Let's break this down` (fading) | comment, doc, pr | `Let's walk through the steps` | W20 |
| Superficial analyses (fading) | commit, pr | `..., improving maintainability` | W44, heuristic |
| `Despite its challenges` (fading) | doc | rare in code text | judgment |
| Signposted conclusion (consistent) | pr, commit, comment | `In summary, ...` in a commit body | W21; judgment in a PR, where a summary section can stay |

## Code-text forms of the same habits

These forms belong to the tropes above, not to new ones:

- Comments that narrate the next line, such as `// increment the counter` or `// Step 1: parse`, are a reasoning leak
  in code. CM11 of the comment catalog covers them.
- Commit subjects that say nothing, such as `Update file`, `Improve code`, or `Fix bug`, are superficial analyses in a
  subject line.
- Descriptions of pull requests from a template with empty or repeated sections are fractal summaries.
- Emoji in log lines and commit subjects are Unicode decoration (W2).
- Test names such as `should work correctly` are quotable one-liners in a name. D3 of the test catalog covers names that
  do not match the assertion.
