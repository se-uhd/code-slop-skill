---
name: review-rework
description: Check the rework after an adversarial review of a change, in a follow-up of the review record that review-diff or an earlier follow-up wrote. Use when the user has fixed the findings of such a review and asks to verify the fixes, to close the open findings of a review record, or to check a rework before a push, or when the push check or a note of the hooks names a follow-up of a record. Starts one verifier (a subagent) that reruns the reproduction of each open finding on the new tree, states each finding as closed, closed in part, open, or accepted, judges each reason for risk acceptance, and reviews the changed lines for new defects in any file. A rework of `[review] short-lines` changed lines or more needs review-diff with --previous instead. Writes `build/code-slop/review-rework.md`, and records the follow-up for the push check. For a new change, use review-diff.
license: MIT
metadata:
  version: "2026-12_rev7"
  homepage: https://github.com/se-uhd/code-slop-skill
---

# Follow-up of an adversarial review of a change

This skill checks the rework after a review of a change that `review-diff` recorded. It does not review a new change:
One verifier reruns the evidence of each open finding of the record on the new tree, judges each reason for risk
acceptance, and reviews the changed lines for new defects. The base is the head of the record, and the target is the
working tree or a commit that the user names. The last step writes a review record of the review type `follow-up`,
which the push check (`code-slop check-push`) reads. A follow-up covers fewer than `[review] short-lines` changed lines,
100 by default, and a larger rework needs a full review with `review-diff --previous <record id>`.

## Paths

`<skill-dir>` is the directory of this `SKILL.md`, `<diff-dir>` is `<skill-dir>/../review-diff`, and `<review-dir>` is
`<skill-dir>/../review-repo`. Read `<diff-dir>/SKILL.md` and `<review-dir>/SKILL.md` first. Their paths, the sections
"Rules of the review" and "Without subagents" of `<review-dir>/SKILL.md`, `<review-dir>/references/briefs.md`,
`<review-dir>/references/report-template.md`, and `<diff-dir>/references/briefs.md` apply here unchanged.

## Inputs

- `<record id>`: the record of the review, or of the last follow-up, whose rework the skill checks.
- A commit: the target. Without one, the target is the working tree, with its untracked files.
- `--report <path>`, as in `review-diff`.

When the push check or a note of the hooks names a record, check the rework of that record. The user can also name
the claims of the fixes, and each finding that the fixes leave as it is, with the reason to accept it.

## Workflow

1. **Scope and record.** Do step 1 of `review-diff` with `--previous <record id>`, which takes the head of the record
   as the base and reads the folder of the record. When the `lines:` line of the plan reaches `[review] short-lines`,
   stop, and run `review-diff --previous <record id>` instead.

2. **Scratch copy and checks.** Do step 3 of `review-diff` with `--previous <record id>`, with
   `build/code-slop/review-rework.md` below the root, or the path of `--report`, as the path of the report. Then do
   step 4 of `review-diff`.

3. **Verifier.** Start one verifier with the brief in the section "Brief of the follow-up" of
   `<review-dir>/references/briefs.md`. Add to the brief the reasons for risk acceptance that the report of the record
   holds or that the user names. Also add the text of "Addition to the brief of a reviewer of a change" of
   `<diff-dir>/references/briefs.md`, with the claims of the fixes, the text of "Addition for the reviewer of the tests
   of a change" when the changed files need the reviewer of the tests, and the text of "Addition for the reviewer of
   maintainability, architecture, and documentation".

4. **Report.** Do step 7 of `review-diff` with the review type `follow-up`. Section 3 of the report must list each
   finding of the record with the status of its verdict, and the new findings of the verifier.

5. **Record.** In the repository, run the command below, where `$report` is the path of the report, `<base>` is the
   commit ID of `refs/code-slop/reviews/<record id>`, and `<target>` is the full commit ID of the target, or `worktree`
   for the working tree:

   ```sh
   CODE_SLOP_ROOT="$root" sh <skill-dir>/../../hooks/run-code-slop.sh write-review-record --root "$root" \
     --report "$report" --base <base> --head <target> --type follow-up --previous <record id>
   ```

   The record starts at the base of the record `<record id>` and takes the status of each finding from the report. The
   rest of step 8 of `review-diff` applies here.

6. **Answer.** Do step 9 of `review-diff` with `--previous <record id>`, which also says when to stop the rework and
   what the status `accepted` means for a push.
