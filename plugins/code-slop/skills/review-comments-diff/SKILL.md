---
name: review-comments-diff
description: Review only the comments and doc comments on the lines that a change adds or modifies, and in its untracked files, against the comment conventions of the repository and the documentation rules of code-slop. Finds comments that narrate or restate the code, explanations that belong in an architecture decision record, references to missing records, doc comments that are too long or document private code, missing contracts, and markers of unfinished work. Use when the user has uncommitted changes or a branch and asks to review or clean up its comments, such as "review the comments I just wrote" or "check the doc comments of my branch before the merge". Uses the rules, the profiles, and the steps of review-comments, and writes `build/code-slop/review-comments-diff.md`. For all comments of a repository, use review-comments.
license: MIT
metadata:
  version: "2026-12_rev9"
  homepage: https://github.com/se-uhd/code-slop-skill
---

# Comment review of a change

This skill reviews the comments of one change: the comments on the lines that differ between a base and the working
tree, and the comments in the untracked files. In these comments, it finds what `review-comments` finds in a whole
repository.

## Paths

The paths are those of `review-comments`. `<skill-dir>` is the directory of this `SKILL.md`, and the plugin is in
`<skill-dir>/../../`.
`code-slop check-comments` runs through the wrapper script as in `review-comments`, whose steps are in
`<skill-dir>/../review-comments/SKILL.md`.

## Inputs

The base is `git merge-base HEAD <default>` unless the user names a ref, such as `HEAD` for only the uncommitted
changes. `<default>` is the branch that `git symbolic-ref --quiet --short refs/remotes/origin/HEAD` prints, or else the
first of `main` and `master` that exists. For a named branch, use `git merge-base <ref> HEAD` as the base. When no
default branch exists or the change is empty, stop and ask for a ref. Outside a Git repository, stop and suggest the
skill `review-comments`.

## Workflow

1. **Diff.** Run `git -c core.quotePath=false diff <base> --stat` and `git -c core.quotePath=false diff <base>`, and
   add the untracked files that `git -c core.quotePath=false ls-files --others --exclude-standard` lists. With
   `core.quotePath=false`, Git prints a non-ASCII name as it is. The comments in scope are those on the changed lines
   and in the untracked files. When the change has no comment in scope, write a report with that result, and stop.

2. **Review.** Do steps 1 to 4 of `review-comments` with the changed and the untracked code files as the paths in
   scope, and with these changes:
   - Step 2 runs `check-comments` with these files. Report only the findings on the changed lines and in the untracked
     files.
   - Step 3 judges only the comments in scope, each with the code around it.
   - Step 4 writes the report to `build/code-slop/review-comments-diff.md` below the root, or to a path that the user
     names, and the scope of the report also names the base.

3. **Answer.** Do step 5 of `review-comments`.
