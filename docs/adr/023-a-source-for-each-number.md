# Where does each number of code-slop come from?

## Decision Metadata

### Status

Accepted

### Date

2026-12-27

### Involved

* Sebastian Baltes (decision)
* Claude Opus 5.5 (implementation)

## Context

code-slop uses numbers as limits, thresholds, and defaults, such as 90% of the mutants on the changed lines or 1,190
words in an ADR. A reader cannot judge a number without a source, and nothing keeps a contributor from lowering it to
make a build pass. An audit on 2026-12-17 found that 87 of 139 such numbers had no source outside the files that they
limit.

## Considered Options

* A source next to each number, in a comment at the Kotlin constant or beside the number in a configuration file.
* One registry of the numbers with a source for each, and a test that fails on a number without an entry.

## Decision(s)

The first option. A source next to its number changes in the same edit as the number, and a reader finds it without a
second file. A registry needs an edit for each change of a constant, and its test has to find the numbers with regular
expressions over the Kotlin sources, while detekt `MagicNumber` already finds each number without a name in the syntax
tree.

* A number that a source outside its file decides names the source at the number. A Kotlin constant takes
  `// External: <url> <reason>` or `// ADR-NNN`, and a configuration file states the source in a comment beside the
  number. In the Kotlin production code, detekt `MagicNumber` requires the named constant, and a review judges the
  source of a new number.
* A source is a published guideline or study, a documented limit of a tool, a system, or a format, or a measurement.
  Where code-slop has no such source, it takes the default of the tool. CPD fails at a duplicate of 100 tokens, the
  default of the maven-pmd-plugin. The rule of detekt for destructuring declarations allows 5 entries, and Dependabot
  opens at most 5 pull requests for version updates.
* Where neither a source nor a default of a tool exists, an ADR records the decision of the maintainer. The maintainer
  set the limits of a KDoc at 6 lines on a type and 3 lines on another declaration.
  Where no ADR names the alternative to such a decision, [Choices of the checks](../design/choices-of-the-checks.md)
  or [Choices of the reviews and hooks](../design/choices-of-the-reviews-and-hooks.md) records the decision with its
  alternative.
* A measured number has its result, date, and setup in the ADR that relies on it, such as the memory of the Gradle
  daemon on an Apple M5 Pro with 64 GB. On 2026-12-17, a full build of code-slop with JDK 25.0.5 and Gradle 9.9.3 at
  the default heap of 512 MB kept 486 MB of live data after a full garbage collection, so the heap is 2 GB. On
  2026-12-19, two daemons at the default metaspace of 384 MB ended for their metaspace at their 3rd and 39th call, so
  the metaspace is 768 MB.
  In a script without spaces, `Phrases.words` counts two characters as a word. On 2026-12-27, the 24,900 words of only
  kana and kanji in the test file of the treebank UD Japanese-PUD had 1.73 characters on average, so three words have
  about 5.2, and the count gives 3 from 5 characters on.
* A threshold must not be lowered to make a build pass, and a new measurement can raise it.
* A reason, such as that of a suppression comment, a turned-off rule, or a declined tool, has no minimum length,
  because no source gives one. It must hold a letter.

## Consequences

* A number and its source change in one place, and a review of the change sees both.
* The comment checks confirm only the form of a reference and that the named ADR exists, so the review decides whether
  the source supports the number.
