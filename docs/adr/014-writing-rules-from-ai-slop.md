# How does code-slop check the prose of a repository without a second copy of the writing rules?

## Decision Metadata

### Status

Accepted

### Date

2026-11-29

### Involved

* Sebastian Baltes (decision)
* Claude Code (analysis and implementation)

## Context

Agents write the comments, commit messages, program messages, and Markdown documents of the repositories that use
code-slop, and their prose shows the tropes that are described in ai-slop-skill. ai-slop is the single source of the
writing rules, and its author licenses them to code-slop under MIT. The trope catalog of tropes.fyi is third-party text
that ai-slop downloads at run time. A review applies these rules with judgment, but a check can decide some of them,
such as a typed em dash or a sentence of 50 words.

## Considered Options

* Point the skills of code-slop at an installed ai-slop, and check nothing in the build.
* Copy the writing rules of ai-slop by hand into code-slop, with code-slop's own checks.
* Generate a copy of selected ai-slop rules at a pinned version, check the copy against that version in the build,
  and add code-slop's own deterministic rules for code text, with the catalog of tropes.fyi downloaded at run time.

## Decision(s)

The third option.

* `config/writing-rules.toml` selects the rules of ai-slop by their IDs, with one reason each, in two subsets: one for
  comments, messages, and commit messages with the layer of Simplified Technical English, and one for Markdown
  documents. `gradle syncWritingRules` writes `plugins/code-slop/rules/ai-slop/` from the files at the pinned commit,
  which Gradle downloads from GitHub and checks with dependency verification. `writingRulesCheck` in `gradle check`
  fails when the copy no longer matches.
* `plugins/code-slop/rules/writing.toml` holds code-slop's own writing rules for the text of a repository, in its own
  words. Each rule lists the kinds of text where it applies, the trope that it follows, and examples per kind. A writing
  detector from a registry finds the cases of each deterministic and heuristic rule.
* The maintainer of a repository opts in per kind of text with `[writing] kinds`. The checks for comments, Markdown
  files, and commit messages apply the rules for their kind, and `check-messages` applies those for the messages in the
  code. Without the table, nothing new fails, so Coffee Kitty stays as it is (K1).
* The word lists use the avoided words of `check-markdown` and `check-comments`, plus the glossary rows that avoid a
  word in every sense.
* A listed word that also has a literal or a technical sense gives candidates (`candidate-words`), such as `quietly`
  for the volume of speech. `sentence-case-headings` and `no-stock-phrases` state conventions of ai-slop, so they give
  candidates until `[writing] conventions` of a repository names them.
* `code-slop tropes` downloads the trope catalog and checks it as ai-slop's `fetch_tropes.py` does. The review skills
  stop when the download fails, unless `--tropes=<path>` names a local copy. The build never reads the catalog.

## Consequences

* An update of ai-slop takes a new version and commit, a run of `syncWritingRules`, and a review of the diff of the
  copy. The build downloads the files of the pinned commit once, as it does the other dependencies.
* A rule is deterministic only where the measurements in `docs/measurements.md` did not find a false positive of it: in
  the five consumers, in the third-party text of Homebrew, oh-my-zsh, and 13 Go modules, and in eight public
  repositories that the tuning never read. A rule or a word with a false positive there gives candidates, which the
  review skills judge. A change to a rule repeats the measurement on all of this text.
* The copy, the tropes, and the rules of code-slop all have a reference to their source, so a reader can trace a rule to
  its origin.
