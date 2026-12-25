---
name: review-comments
description: Review the comments and doc comments of a repository against the comment conventions of the repository and the documentation rules of code-slop. Finds comments that narrate or restate the code, explanations that belong in an architecture decision record, references to missing records, doc comments that are too long or document private code, missing contracts, and markers of unfinished work. Use when the user asks to review, audit, or clean up the comments or doc comments of a repository, or asks which comments belong in a name, a test, or an architecture decision record. Runs `check-comments` and the tools that the profiles name, such as detekt, and writes `build/code-slop/review-comments.md`. Covers every language with a code-slop comment profile, such as Kotlin, TypeScript, Python, shell, configuration files, and jq or awk in a script. The wording of a comment and of any other text is the job of the review skills of ai-slop. For the comments of a change, use review-comments-diff.
license: MIT
metadata:
  version: "2026-12_rev7"
  homepage: https://github.com/se-uhd/code-slop-skill
---

# Comment review

This skill keeps the comments that contain what the code cannot show: the contract of an interface, the reason for a
decision, and an external constraint. For every other comment, it reports where the content belongs instead, such as in
a name, a type, a test, a check, or an architecture decision record. The agent must write only the report into the
repository, and it must run the tools of step 2 in a scratch copy and remove the copy afterwards.

## Paths

`<skill-dir>` is the directory of this `SKILL.md`, and the plugin is in `<skill-dir>/../../`.

- `rules/review.toml`: the review rules, among them `obvious-comment` and `incorrect-documentation`, each with the
  fields `principle`, `rationale`, `detection`, `fix`, and `exemption`.
- The table `[rules]` of the `code-slop.toml` of the repository turns rules on or off, each with its variations.
  Leave out each rule that it turns off, and each rule with `default = "off"` that it does not turn on.
- `profiles/<language>/comments/profile.toml`: the comment conventions of a language, such as the markers of a doc
  comment and the directives of its tools. A profile also has a bad and a good example per convention, and the tool
  that checks a convention, such as a detekt rule.

The check is `code-slop check-comments`. Run the `code-slop` command line through its wrapper script, with the path of
the wrapper script in each command:

```sh
CODE_SLOP_ROOT="$(git rev-parse --show-toplevel)" sh <skill-dir>/../../hooks/run-code-slop.sh <command>
```

The wrapper script starts the jar that `$CODE_SLOP_JAR` points to or the jar that the mise configuration of the
repository pins. When it cannot start the jar, it prints a note that starts with `code-slop:` and exits 2. Then tell the
user, and apply the deterministic rules by reading the code, with the examples of the profiles as a guide. Below,
`code-slop <command>` stands for this command line.

## Inputs

- No argument: the whole repository at the working directory.
- Paths: only these files or folders.

## Workflow

1. **Scope.** Record the repository, `git rev-parse HEAD`, and the code files per language. Read the rules
   `obvious-comment` and `incorrect-documentation` of `rules/review.toml` and the comment profiles of these languages,
   and no other profile. Read the comment policy of the repository: the `[comments]` table of `code-slop.toml`, the
   comment rules in the instructions for agents, which are the files that `[review] instructions` of `code-slop.toml`
   lists, such as `AGENTS.md`, and the architecture decision records that they name. The maintainers of the repository
   set its limits and its reference forms, and the review must apply them instead of the defaults.

2. **Deterministic checks.** Run `check-comments` with the paths in scope. When the profile of a language lists a tool,
   run that tool with the configuration of the repository and read its report, such as `gradle detekt` with the rule
   set `code-slop-comments` for Kotlin. Run the tool in a scratch copy, never in the user's checkout, because a build
   can run a formatter before the tool. Make the copy with a Git directory of its own, where `$root` is the root of
   the repository and `$scratch` is the scratch directory:

   ```sh
   git clone --quiet --no-checkout "$root" "$scratch/copy"
   git -C "$scratch/copy" fetch --quiet "$root" HEAD && git -C "$scratch/copy" checkout --quiet --detach FETCH_HEAD
   ```

   Then apply the changes and the untracked files of the working tree to the copy. Commit nothing in the user's
   checkout:

   ```sh
   git -C "$root" diff --binary HEAD >"$scratch/change.diff"
   [ ! -s "$scratch/change.diff" ] || git -C "$scratch/copy" apply "$scratch/change.diff"
   git -C "$root" ls-files -z --others --exclude-standard | tar -C "$root" --null -T - -cf - | tar -C "$scratch/copy" -xf -
   ```

   Then stage all files of the copy in its own index, so that Git can compare each later state of the copy with the
   checkout:

   ```sh
   git -C "$scratch/copy" add -A
   ```

   Run the tool without a mode that fixes files, such as `eslint` without `--fix`, so that the line numbers of its
   report match the checkout. After the run, list the files that the tool changed or added in the copy:

   ```sh
   git -C "$scratch/copy" diff --name-only
   git -C "$scratch/copy" ls-files --others --exclude-standard
   ```

   When the list contains a file other than a report of the tool, restore the copy. Then run the tool again without the
   task that wrote the file, such as `gradle detekt -x ktlintFormat`:

   ```sh
   git -C "$scratch/copy" checkout -- .
   git -C "$scratch/copy" clean -fdq
   ```

   Remove the copy afterwards. Every reported finding stands unless you show that the check is wrong. Report such a
   finding as a false positive with the reason. A suppression comment `code-slop: allow <rule ID> <reason>` suppresses
   only the rules and the checks of `[comments] rules` that it names, and it does not suppress a finding of
   `[comments] references`, `max-reference-lines`, or `max-doc-lines`. Check that its reason holds.

3. **Judgment.** Read each remaining comment with the code around it. Apply these rules and conventions where no
   tool of the repository checks them:
   - `obvious-comment`: The comment restates the next statement, lists the steps of a function, or labels the
     phases of a test, and adds nothing else. Propose the rename or the extraction that makes the comment unnecessary.
   - The convention of references, in a repository without it: The comment holds the reason for a decision. Propose the
     architecture decision record and the reference, and quote the text that moves into the record.
   - The convention of short doc comments: The doc comment repeats the name or the signature, or narrates the
     implementation. Quote the sentence to delete.
   - `incorrect-documentation` of `rules/review.toml`: A doc comment contradicts the code that it documents. This is
     the most important finding of the review: Read the code, and name the case in which the comment is wrong.

   Apply each rule as a diagnostic, not as a word match. Keep a comment that contains what the code cannot show, and
   list it under accepted cases.

4. **Report.** Write the report to `build/code-slop/review-comments.md` below the root, or to a path that the user
   names. Before you write it, create the report folder at the root, with a `.gitignore` that ignores every file in the
   folder. A cloned repository can hold symbolic links on that way or in the folder, and a write through such a link
   changes a file outside the repository, so the command stops at such a link:

   ```sh
   prefix=$(git rev-parse --show-prefix) && test -z "$prefix" &&
       test "$(git rev-parse --is-inside-work-tree)" = true && test ! -L build && test ! -L build/code-slop &&
       mkdir -p build/code-slop && test -z "$(find build/code-slop -type l)" &&
       printf '*\n' >build/code-slop/.gitignore
   ```

   Run the command at the root. In any other folder, also in the Git directory, it fails and writes nothing. When it
   fails at the root, write the report to a new path outside the repository and outside the scratch directory. Tell the
   user why the command failed, such as a symbolic link or a file named `build`. Otherwise, write the report to a new
   temporary file in that folder, and move it to its name with `mv -f`, so that the file of that name never holds a part
   of the report. Git then ignores the report even in a repository that does not ignore `build/`, so that the checks of
   the repository do not read it. Do not commit the report. The report must have these sections:
   - Scope: the repository, the commit, the languages, the comment policy, and the version of code-slop.
   - Findings: one table per rule with the columns Location (`path:line`), Quote, Why it is a problem, and Fix. A
     finding of a tool must give the name of the tool.
   - Accepted cases: comments that look like findings but are not, each with the reason, and the suppression comments
     with a reason that holds.
   - Checks: the rules that a check of the build already enforces, and the rules that only a review finds. Add the
     configuration that would let a check enforce more, such as a `[comments]` table or a rule of a tool in a profile.

   Report the numbers that you counted, not estimates.

5. **Answer.** Tell the user the path of the report, the counts per rule ID, and one finding as an example for each rule
   ID that has findings. Change the code only when the user asks, and then fix one rule at a time and run the checks
   again.
