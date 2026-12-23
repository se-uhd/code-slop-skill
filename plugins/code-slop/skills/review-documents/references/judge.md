# Brief of a judge

Contents:

- [Examples of results](#examples-of-results)

Fill in each part in angle brackets, and give the brief to the subagent without other changes, together with the
examples below it. The prompt of the subagent must be the full text of the brief, never the path of a file that holds
it. A subagent gets only its brief, so the brief must hold every path and repeat the rules of the review word for word.

```text
You judge the Markdown files of <repository> against two rules: A document states what holds now, and a record of past
events goes once its facts are where a reader needs them. Your goal is to find each passage that records history and
each record that no reader needs, not to approve the files. Read the files yourself, and do not trust a status line of
a file.

Context
- Repository: <root> at <commit>. Read only there. Search its tracked files and its untracked files that Git does not
  ignore with `git -C <root> grep --untracked -z -n -E -f PATTERN | tr '\0' ':'`. PATTERN is the path of a new file in
  <scratch> that holds the pattern, which you write with your file-writing tool. The command prints each place as
  `path:line:text`, with the path as it is. Never put a name or a text from the repository into the text of a shell
  command. When `git` is the shim of a tool manager that refuses the configuration of the repository, run the system
  Git by its path.
- Files to judge: <the paths of the batch, each with its number of words>.
- Places that cite each file by its path, or by its file name where no other file has that name:
  <scratch>/citations.txt. Leave out a place where the path leads to a file of the same name in another repository,
  such as the glossary of a source that a note describes.
- Rules of the repository about documents, records, logs, and commit messages: <the list of step 1, word for word, or
  "none">.

Rules of the review
<the four rules of the review, word for word>

Rules to apply
<the principle, the fix, and the exemption of timeless-documentation and of its variations in
<catalog>/rules/review.toml, word for word>
An issue needs this evidence: <the evidence of the rule category documentation>.

How to judge
1. Decide for each file whether it is a document, a record of past events, or a finished plan. A document states
   a plan, a specification, a decision, a guide, a reference, or a glossary. A record holds the events of the
   repository at their times. It grows by dated entries, such as a test log, a journal, a progress file, or a file of
   review issues, or documents cite it by the number of an entry or a review. A plan is finished when it holds no open
   task and no other file cites a procedure or a rule of it. A plan in which all phases are marked done is a document
   while it holds open tasks, or procedures or rules that other files cite.
2. In a document, find each passage that records what happened when, with the principle of `timeless-documentation` and
   its exemption. The forms of the principle are examples, not a complete list. Each such passage, also a citation of an
   entry of a journal or of a review by its number, as in `(docs/journal.md, entry 125)`, is an issue of
   `timeless-documentation`. The fix states the content of the passage or of the cited entry as it holds now, as the fix
   of the rule describes it. The fix of a reference to a phase or a step names its content, such as the modules or the
   procedure. A passage that states as true now what no longer holds, such as an open question that an architecture
   decision record has settled, breaks `incorrect-documentation` instead. Report it under Other defects.
3. Decide for each record and each finished plan, by whether a document needs a fact of it and whether the rest of it
   holds evidence that no test, source file, or commit message holds:
   - keep, when no document needs a fact of it and it holds such evidence. A place that only links the record as a
     whole, such as an index, needs no fact of it;
   - keep, when the maintainers keep it on purpose and an architecture decision record gives the reason (rule 3 of the
     review);
   - move and keep, when documents cite some of its entries or need a fact of it by its path, and the rest holds such
     evidence;
   - move and delete, when documents cite some of its entries or need a fact of it by its path, and the rest does not
     hold such evidence;
   - delete, when no document needs a fact of it and the commit history holds its content, it only points to details
     elsewhere, or its task is finished.
   For a move, name the fact that moves to each document that cites the record, and give the number of the places
   that cite it and the command that lists them, such as `grep -F -f PATTERN <scratch>/citations.txt` with the path
   of the record in PATTERN.
4. In a file of more than 24,000 words, read its headings, its first and last entries, every tenth entry, and each
   entry that another document cites. Name the parts that you did not read.

Output
Return your result as your final message, with one section per file, in the order of the batch:

### <path>
- Kind: document, record, or finished plan
- Decision: keep or revise for a document, and keep, move and keep, move and delete, or delete for a record or a
  finished plan
- Reason: one or two sentences
- Cited by: the number of the places in citations.txt that cite the file and of the places that cite one of its
  entries or reviews by number, each with the command that lists them, or "none"
- Issues, or "none", each in this form:
  1. `path:line`, `<rule ID>`: "<a verbatim quote of at most 20 words>". Fix: <the passage as it holds now, the
     document that takes the fact, or "delete the passage">.

Then three sections:
- Other defects: each passage that breaks another rule of `<catalog>/rules/review.toml`, such as
  `incorrect-documentation`, in the form of an issue, with the case in which the text and the repository differ
  before the fix.
- Questions: each with its place, such as a conflict with a decision of the repository.
- Not read: the parts of the batch that you did not read.
```

## Examples of results

The examples show the form and the evidence of a result in an invented project.

```markdown
### docs/run-log.md
- Kind: record
- Decision: move and delete
- Reason: The log has 41 dated entries of runs of the checks, and the commit messages hold the changes that they belong
  to. Two architecture decision records cite entries as the only source of a measurement and of a decision.
- Cited by: 2 places by the number of an entry, which
  `git -C /work/app grep --untracked -z -n -E -f /tmp/judge-1/entries.txt | tr '\0' ':'` lists
- Issues:
  1. `adr/0004-cache.md:31`, `timeless-documentation`: "The cache holds 300 entries (docs/run-log.md, entry 12)".
     Fix: "On 2026-11-28, a replay of a day of traffic filled the cache with 300 entries of 2 KB each."
  2. `adr/0006-client.md:18`, `timeless-documentation`: "The limit stays at 5 retries, as decided in
     docs/run-log.md, entry 30". Fix: "A client retries a request at most 5 times."

### adr/0007-retries.md
- Kind: document
- Decision: revise
- Reason: The record holds its decision, and two lines record how it came about.
- Cited by: none
- Issues:
  1. `adr/0007-retries.md:5`, `timeless-documentation`: "Revised: 2026-11-25 after the third review". Fix: delete the
     passage.
  2. `adr/0007-retries.md:40`, `timeless-documentation`: "Phase 2 measured 4 retries per hour". Fix: "A client retries
     4 times per hour on average, measured on 2026-11-26 over a day of traffic."

### docs/guide.md
- Kind: document
- Decision: keep
- Reason: The guide states how to set up and run the service, and its dates are those of the releases that it
  requires.
- Cited by: 3 places by path, which `grep -F -f /tmp/judge-1/guide.txt /tmp/judge-1/citations.txt` lists
- Issues: none
```

A measurement with its date and setup in the document that uses it is not an issue, and neither is the status line
`Superseded by ADR-009` of an architecture decision record.
