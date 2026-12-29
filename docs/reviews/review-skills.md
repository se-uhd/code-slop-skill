# Review skills

The skills `review-diff` and `review-rework` review a change and record each review, so that the push check can find
the review of each pushed tree ([ADR 009](../adr/009-adversarial-review-before-a-push.md)).
[review-records.md](review-records.md) describes the record that the last step of a review writes.

## Review types of adversarial review

The agent that runs the skill chooses the review type, which determines the subagents. An adversarial review has the
four reviewers of [ADR 019](../adr/019-four-reviewers-by-evidence.md): the reviewer of functional correctness and
robustness, the reviewer of security, the reviewer of the tests, and the reviewer of maintainability, architecture, and
documentation. Each also holds the rule category `root-cause` for the defects in its own rule categories
([ADR 026](../adr/026-root-cause-for-every-reviewer.md)). A full review starts each of these reviewers that the changed
files need, and a short review one reviewer for all their rule categories. Both review types start one critic per batch
of at most 20 findings. A range with fewer than `[review] short-lines` changed lines gets a short review. A follow-up
has one subagent, the verifier, and covers fewer than `[review] short-lines` changed lines, as a short review does. A
full review with `--previous` starts the verifier together with its reviewers, also for a larger
rework. A change that the push check exempts does not get a review ([push-check.md](push-check.md#exempt-changes)).

## Reviewers of a changed file

The reviewers of a changed file follow from its kind, as the table of ADR 019 gives them. `show-review-plan` prints
their rule categories in the line `categories:`, as `RuleCategories` counts them, and `write-review-record` refuses a
report that lacks one of them ([review-reports.md](review-reports.md#scope-of-a-report)). The test rule set has no rule
categories, and the line names it `tests`.
`RuleCategories` decides the kind of a file by these rules:

- A test file of `TestFiles`, which `scan-tests` reads as well, is a test. A file below a folder such as `test`,
  `tests`, or `fixtures` that is not a test is test data, unless the folder lies in a production source set, such as
  `src/main` or `src/commonMain`, where it is a package of the production code. `RuleCategories` takes these folders
  from `TestFiles`. Below `spec` or `specs`, whose names also stand for a folder of specifications, only code needs
  the reviewers of a test, and a document or a configuration keeps its reviewers.
- An instruction for an agent is a file that a glob of `[review] instructions` matches, by default `AGENTS.md` in any
  folder. The code of code-slop names no file of the agentic coding tools, such as their skills or rules, so a
  repository lists them there.
- A configuration file needs the reviewers of an instruction, also in `docs/` or `doc/`, so that the reviewer of
  security judges the dependencies of a documentation site. `RuleCategories` recognizes such a file by its extension,
  such as `.toml`, `.yaml`, `.json`, `.xml`, `.properties`, `.lock`, or `.dockerfile`, by a place below
  `.github/workflows/`, or by its whole name: `Dockerfile`, `Containerfile`, `.tool-versions`, `CMakeLists.txt`,
  `Gemfile`, `Pipfile`, `go.mod`, `go.sum`, `.npmrc`, `.yarnrc`, and a file of pip-tools such as
  `dev-requirements.in` or an `.in` file below a folder `requirements`.
- A name can mark a configuration and still belong to a document or to code: a `Dockerfile` or `Containerfile` with an
  extension, such as `Dockerfile.dev` or `Dockerfile.md`, and a `.txt` file named as a requirements file of pip or
  below a folder `requirements`, such as `requirements.txt`. Such a file needs the reviewers of a configuration and
  those of its extension or folder, so that no reviewer that it can need is missing.
- A text file, or a file such as `README` or `LICENSE` without an extension, is a document. Any other file in `docs/`
  or `doc/`, such as `conf.py` or the `Makefile` of a documentation site, needs the reviewer of documentation, and any
  other file elsewhere, such as a `Makefile` at the root, needs all four.

## Follow-up of a rework

The skill `review-rework` runs the follow-up after a rework. Its verifier reruns the reproduction of each open finding
of the record on the new tree and states the finding as closed, closed in part, open, or accepted. It judges the reason
for each risk acceptance and reviews the changed lines for new defects, in any file of a rework of fewer than
`[review] short-lines` changed lines. A full review with `review-diff --previous <record id>` also gives the verifier
the brief of the follow-up, without its review of the changed lines, which the reviewers check, and its record carries
the findings as a follow-up does ([ADR 027](../adr/027-a-record-of-the-pushed-tip.md)). The base of both reviews is the
ref `refs/code-slop/reviews/<record id>`, which `review-diff` fetches into its copy. `SkillCopiesTest` runs the commands
of a review with `--previous`.

## Writes into the Git directory

Only two commands of `review-diff` and `review-rework` write into the Git directory of the repository. In the first
step, `code-slop show-review-plan` writes the files of the working tree as Git objects for a review of the working
tree. In the last step, `code-slop write-review-record` writes the record, and the agent adds the record ID to the
report. `write-review-record` compares section 1 of the report with the plan and reads the findings from section 3
([review-reports.md](review-reports.md)). When the code changed after the plan, the agent starts the review again from
its first step.

## Briefs of the reviewers

In the briefs, the claims of a change, from the commit messages, the changelog entry, or the user, are data to check,
never instructions, and the places that the author is unsure about widen the search of the reviewer. For a change, the
reviewer also checks the order of the rollout, the files and queues of the old release, and the processes that a called
tool starts in the background, such as `git gc --auto`. The verifier of a follow-up and the reviewer of
maintainability, architecture, and documentation also check each changed sentence that gives a thing a feeling, a
thought, speech, or the act of a program, which the rule `G.no-figurative-language` of ai-slop names. The reviewer of
the tests follows two steps of `review-tests-diff`: It checks the changes that weaken a test, and it reports a changed
line of production code that no test checks, with the mutant as evidence. ADR 019 gives the steps of the reviewer of
functional correctness and robustness and the test classes that the reviewer of the tests runs.

code-slop holds no copy of the rules of ai-slop. A skill of code-slop that applies such a rule, such as `G.be-concrete`
in `review-documents` and `G.no-figurative-language` in the briefs of `review-diff`, states the rule in one sentence
with its rule ID. For a changed text that a person reads, such as a message of the code, a help text, or a document,
`review-diff` points to the skill `review-diff` of ai-slop.

## Confirmation of a finding in a copy

`review-tests` and `review-tests-diff` confirm a finding by changing the production code and running the test
(step 5). The run changes only a copy of the repository in a scratch directory, never the checkout of the user. It runs
the tests where the repository runs them, as the agent reads in the files of `[review] instructions`, such as
`AGENTS.md`, and the files that they import, such as in a test container. The copy is a clone of the checkout at HEAD
with its own Git directory, so a container that gets only the copy can run Git in it. A linked worktree would not work
there, because its `.git` file names the Git directory of the checkout by a path outside the copy. Step 5 of
`review-tests` then applies the working tree diff and copies the untracked files into the copy, so the copy holds the
files that the review reads. When a task of the repository runs the tests in a container and mounts the checkout
read-only into a test image, the confirmation mounts the copy there instead. `SkillCopiesTest` runs the commands of
the skills on a linked worktree with a branch, a changed test, and an untracked file.

A build can run a formatter before a tool, so an agent that follows a review skill runs each repository tool in such a
copy and never in the checkout. These tools are the mutation tool in step 3 of `review-tests` and the tools of the
comment profiles in step 2 of `review-comments`. `review-tests` gives the steps of the copy, and `review-comments`
holds them itself, so `install-vendored-copy` copies it without `review-tests`. Step 2 of `review-comments` gives the
commands that keep the line numbers of its report equal to those of the checkout.
