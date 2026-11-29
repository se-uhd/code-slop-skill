# Report template

Write the report in Markdown with these sections, in this order.

## 1. Scope

The repository, the commit, the parts reviewed, the number of test files and tests per language, the profiles that
applied, the version of code-slop, and the mutation data that you used.

## 2. Findings

One table per category (T, N, I, F, D, and for a diff A), with these columns:

| Location | Rule | Quote | Why it is a problem | Fix | Confirmed |
| --- | --- | --- | --- | --- | --- |
| `path:line`, or all locations of a pattern with the count | the key | a short quote of the test | the change that goes unnoticed, or the refactoring that breaks the test | the suggested fix | how you ran it, or "no" |

## 3. Accepted cases

Borderline cases that are not findings, each with the reason, including the exemption comments with a reason that holds
and the false positives of the scanner.

## 4. Rule checks over the source

One line per deliberate check of the source, such as an architecture test.

## 5. Deterministic checks

| Check | Tool | What it flags | Limits of the scanner | Findings now | False positives | Exemption |
| --- | --- | --- | --- | --- | --- | --- |

Say which numbers you measured and which you estimated, and which patterns need judgment.
