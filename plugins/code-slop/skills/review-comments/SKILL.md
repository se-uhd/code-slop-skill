---
name: review-comments
description: Review the comments and doc comments of a repository, or of the files that a change touches, against the comment catalog of code-slop. Finds comments that narrate or restate the code, explanations that belong in a decision record, pointers to missing records, doc comments that are too long or document private code, missing contracts, filler phrases, and markers of unfinished work. Use when the user asks to review, audit, or clean up the comments of a repository or a change, or runs `/code-slop:review-comments`. Runs `check-comments` and the native tools that the language profiles name, judges the rest against the catalog, and writes `build/code-slop/review-comments.md`. Covers Kotlin, Go, TypeScript and JavaScript, Swift, shell, Lua, Python, and AppleScript.
license: MIT
metadata:
  version: "2026-11"
  homepage: https://github.com/se-uhd/code-slop-skill
---

# Review of the comments of a repository

This skill keeps the comments that state what the code cannot: the contract of an interface, the reason of a decision,
and a constraint from outside. It reports every other comment with the place where its content belongs, such as a name,
a type, a test, a check, or a decision record. The review is read-only and writes only the report.

## Client and paths

The skill works in Claude Code, Codex, and pi. `<skill-dir>` is the directory of this `SKILL.md`. The catalog is in the
first of these directories that exists: `<skill-dir>/catalog/` (a copy that `code-slop vendor` wrote) or
`<skill-dir>/../../` (the plugin).

- `rules/comments.toml` holds the general rules CM1 to CM12, each with its principle, rationale, detection class, fix,
  and exemption.
- `profiles/<language>/comments/profile.toml` holds the conventions of a language: the markers of a doc comment, the
  directives of its tools, a bad and a good example per rule, the rules that do not apply, and the native tool that
  checks a rule, such as a detekt rule.

The check is `code-slop check-comments`. Run it as `java -jar "$JAR" check-comments`, where `$JAR` is
`$CODE_SLOP_JAR`, or the `code-slop-cli-*.jar` in the directory that `mise where http:code-slop-cli` prints. Without a
jar, tell the user and apply the deterministic rules by reading the code, with the examples of the profiles as the
guide.

## Inputs

- No argument: the whole repository at the working directory.
- `--diff [<base>]`: only the comments in the lines that differ from `<base>` (default `HEAD`), plus the untracked
  files of `git -c core.quotePath=false ls-files --others --exclude-standard`, which prints a non-ASCII name as it is.
- Paths: only these files or folders.

## Workflow

1. **Scope.** Record the repository, `git rev-parse HEAD`, and the code files per language. Read `rules/comments.toml`
   and the comment profiles of these languages, and only these. Read the comment policy of the repository: the table
   `[comments]` of `code-slop.toml`, the comment rules of `CLAUDE.md`, `AGENTS.md`, or `.claude/rules/`, and the
   decision records that they name. A repository decides its own limits and pointer forms, and the review applies
   them, not the defaults.

2. **Deterministic checks.** Run `check-comments` with the paths of the scope. For a language whose profile names a
   native tool, run that tool as the repository runs it, such as `gradle detekt` for Kotlin with the rule set
   `code-slop-comments`, and read its report. Every reported violation is a finding unless you show that the check is
   wrong. Report such a violation as a false positive with the reason.
   The exemption comment `code-slop: allow <ID> <reason>` exempts only the rules that it names and no comment rule.
   Check that its reason holds.

3. **Judgment.** Read each remaining comment with the code around it, and apply the rules with the detection class
   `judgment` and the rules that no tool of the repository checks:
   - CM11: the comment restates the next statement, lists the steps of a function, or labels the phases of a test with
     nothing more. Propose the rename or the extraction that makes the comment unnecessary.
   - CM1 in a repository without pointers: the comment explains a decision. Propose the decision record and the
     pointer, and quote the text that moves.
   - CM3: the doc comment repeats the name or the signature, or narrates the implementation. Quote the sentence to
     delete.
   - CM8 to CM10 and CM12, also where no tool checks them: filler phrases, inflated words, typographic characters,
     markers of unfinished work, and positions such as "see above".
   - A doc comment that contradicts the code that it documents. This is the most important finding of a review: Read the
     code and name the case in which the comment is wrong.
   Apply each rule as a diagnostic, not as a word match. Keep a comment that states what the code cannot, and say so
   under accepted cases.

4. **Report.** Write `build/code-slop/review-comments.md` below the root. Git and the Markdown checks of a build ignore
   `build/`, so the report stays out of both. Do not commit it. The report has these sections:
   - Scope: the repository, the commit, the languages, the policy of the repository, and the version of code-slop.
   - Findings: one table per rule with the columns Location (`path:line`), Quote, Why it is a problem, and Fix. A
     finding of a tool names the tool.
   - Accepted cases: comments that look like findings and are not, each with the reason, and the exemption comments with
     a reason that holds.
   - Checks: which rules a check already enforces in the build, which rules only a review finds, and the configuration
     that would let a check enforce more, such as a `[comments]` table or a native rule in a profile.
   Report the numbers that you counted, and do not estimate them.

5. **Answer.** Tell the user the path of the report, the number of findings per rule, and the three findings that
   matter most. Do not change the code unless the user asks; then change one rule at a time and run the checks again.
