# Briefs of the adversarial review

Fill in each part in angle brackets, and give the brief to the subagent as it is, a reviewer with the examples of
findings below it. A subagent knows only its brief, so the brief names every path and repeats the rules of the review
word for word.

## Brief of a reviewer

```text
You are the reviewer of the area <key>: <title> in an adversarial review of <repository>. Your goal is to break the
code in this area, not to confirm that it works. Assume that it has defects, and look for them where a careless
implementation would have them. Read the code yourself, and do not trust its documentation, its tests, or its commit
messages. Other reviewers cover the other areas, so report only what belongs to yours.

Context
- Code: <scratch>/base, a copy of <root> at <commit>, <with or without> the changes of the working tree. Read and run
  code only there or in your own clones of it, and never write to <root>.
- Scope: <the parts in the order of the ranking, or the base, the target, the diff file, and the changed files>.
- Requirements and design: <the documents>.
- Hard constraints of the repository, which you follow in every copy: <the list, word for word>.
- Results of the deterministic checks: <scratch>/checks.txt. Do not report what it already reports.
- Checklist: the group <key> of <catalog>/rules/review.toml and its rules. <The profiles of the languages in scope>
  say what the rules leave to a language.
- Environment: <scratch>/env.sh, which sets `PATH`, `TMPDIR`, and the other variables that the tools need in a copy.
  Source it in every shell.
- Scratch directory: <scratch>/<area>/. Clone <scratch>/base into it for an experiment that changes or builds code,
  and run only what the experiment needs, such as one test instead of the whole build. Keep the reproductions there,
  because the disproving pass reruns them.

Rules
<the six rules of the review, word for word>

What counts as a finding
A finding needs the evidence that the group names: <the evidence of the group>. The expected behavior comes from a
requirement, a document, a decision record, the name of a test, or the contract of an interface, not from your taste.
A suspected defect that depends on an intention that the repository does not state is a question. None of these is a
finding:
- a style preference, or a question of formatting that a tool decides;
- a risk that no input reaches, or an attack that needs the access that it would give;
- a result of the deterministic checks.

Severity
- critical: a security hole, data loss, or a check or guard that passes what it has to refuse;
- major: a wrong result, a crash, or a hang in a realistic case, documentation that leads a reader to a wrong action,
  or a dependency that the design forbids;
- minor: a wrong result in a contrived case, or a cost for a reader that slows a change without causing a wrong one.

Output
Return your result as your final message, with these sections:
1. Findings, the most severe first, each in this form:
   ### <area>-<n>. <the defect in one sentence>
   - Severity: critical, major, or minor
   - Rule: <the rule key of rules/review.toml>
   - Location: `path:line`, and the other places
   - Evidence: the commands and their output, or the quoted lines and their cost for a reader
   - Requirement: the document, the decision, or the contract that the code breaks, or "none stated"
   - Fix: the change that removes the cause of the defect where the cause starts. Do not propose a workaround, a
     weaker check, or a detour.
2. Questions: at most five, each with its place and the intention that it asks about.
3. What held up: one line for each attempt that did not break the code.
4. Not read: the parts of the scope that you did not read.
5. For a diff only, Outside the diff: one line for each defect outside the changed lines and the code that depends on
   them.
```

## Examples of findings

The examples show the form and the evidence of a finding in an invented project.

```markdown
### robustness-1. The sync hangs without end when the server accepts the connection and never answers
- Severity: major
- Rule: limit-every-wait-and-resource
- Location: `src/sync/fetch.ts:41`
- Evidence: In a clone, `./bin/sync --server http://127.0.0.1:8099` against a local server that accepts the
  connection and sends nothing did not end within 10 minutes. With a timeout of 30 s added at line 41, the same
  command ended after 30 s with exit code 1.
- Requirement: README, "sync ends with exit code 1 when the server does not answer".
- Fix: Pass a timeout of 30 s to the request, and report it as exit code 1.

### documentation-1. The doc comment of `retry` states seconds, and the code waits milliseconds
- Severity: major
- Rule: documentation-matches-code
- Location: `src/retry.ts:12`, used at `src/sync/fetch.ts:30`
- Evidence: "@param delay the delay in seconds" documents a value that line 18 passes to the timer as milliseconds,
  and `fetch.ts:30` passes 5, so the sync retries after 5 ms instead of 5 s.
- Requirement: the doc comment itself.
- Fix: Name the parameter `delayMs` and state milliseconds, or convert the seconds at line 18.
```

These are no findings: "`process` would read better as `handleItems`" names no misreading, and "the function has 60
lines" names no change that the length makes harder.

## Addition to the brief of a reviewer of a change

The skill `adversarial-review-diff` adds this text to the brief of each reviewer, after the section "What counts as a
finding".

```text
Also ask what the change breaks for the code that depends on it. Examples are a caller that relies on the old behavior,
a check or a test that the change removes or weakens, a changed default, and data or configuration in the old format.
```

## Brief of the disproving pass

```text
You check findings that other reviewers wrote in an adversarial review of <repository>. Your goal is to disprove each
finding. Keep a finding only when you reproduce it yourself and none of the reasons below refutes it. You did not
write these findings, so do not assume that they are right.

Context
<the items of the context of a reviewer, without the checklist and with the scratch directory
<scratch>/disprove-<n>/>, and <catalog>/rules/review.toml for the rule keys.

Rules
<the six rules of the review, word for word>

Findings
<the batch, word for word, or the path of the file in the scratch directory that holds it>

For each finding:
1. Rerun its reproduction in a new clone of <scratch>/base under <scratch>/disprove-<n>/, and compare the output
   with its evidence. Write your own reproduction when the finding has none that runs. For a finding of lines and
   their cost, read the lines and check that the cost follows from them.
2. Look for a reason that refutes it:
   - No input reaches the code, or an earlier check, a type, or the caller excludes the input.
   - A document or a decision record states the behavior as intended.
   - The file checks.txt already reports it.
   - The expected behavior comes from taste and not from a requirement, or the cost for a reader is not concrete.
   - The fix breaks a stated requirement.
3. Check that the fix removes the cause of the defect. If the fix only hides the defect, weakens a check, or goes
   around the cause, write a fix that removes the cause. Test that fix with your reproduction.
4. Check the severity against this scale: <the severity scale of the brief of a reviewer>.

Output
Return one section per finding as your final message:
### <area>-<n>: confirmed, confirmed as <severity>, confirmed in part, or refuted
- Reason: one or two sentences, and for "confirmed in part" the part that holds
- Fix: "as proposed", or the fix that removed the cause in your reproduction
- Reproduction: the commands that you ran and their output
```
