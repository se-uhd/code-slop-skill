# Push check

`code-slop check-push` refuses a push that no review record lets pass, in a repository with `[review] required = true`
([ADR 009](../adr/009-adversarial-review-before-a-push.md)). [ADR 027](../adr/027-a-record-of-the-pushed-tip.md)
states which record lets a push pass. The `pre-push` hook of the repository runs the check
([agent-clients.md](../consumers/agent-clients.md#the-pre-push-hook)). The code is in `cli/.../review/`.
[review-records.md](review-records.md) describes the records, and [require-review.md](require-review.md#review) the
keys of `[review]`.

## Commits and configurations of a push

`code-slop check-push <remote> <url>` reads the lines that Git passes to the hook `pre-push` on stdin, and
`check-push <base>..<head>` checks a range with the running jar and the configuration of the base (`PushCheck`). A
single argument without `..` is a usage error that names both forms, and so are no argument and more than two. Two
arguments always name a remote, because Git passes `..` in the first argument for a remote named `a..b` and for a push
to the URL `../other.git`.

For each ref, the check reads `[review]` from the commit of the ref on the remote and from the default branch that the
remote advertises, the first of `HEAD`, `main`, and `master` (`RemoteCommits.default`). It takes the stricter rules of
both (`ReviewConfig.stricter`): `required` when either sets it, the lower limits, and only the remotes and the entries
of `exempt` that both have. A pushed commit or an old ref therefore cannot weaken a key. Only the first push of a
repository, to a remote that does not advertise refs, reads the first pushed commit that has the table. A remote counts
as one without refs only when `git ls-remote` succeeds with an empty answer, and when `git ls-remote` fails, the check
stops. The check lists the refs of the URL that Git passes to the hook, which is the destination of the push, also
with a `pushurl` or with `pushInsteadOf`. It does not use the settings of the remote, so a remote that needs
`remote.<name>.uploadpack` stops the check as well.

When none of these configurations sets `required`, the check reads no record and passes the ref. It then prints the note
`missing-setting`, once for all refs of a push, because an installed `pre-push` hook does not protect such a repository.
With `required = false`, the check passes the ref without this note.

A pushed commit is a commit that neither the commit of the ref on the remote, the default branch, nor a remote in
`[review] remotes` contains, so a push to an old ref does not let its commits pass the next push of the default branch.
When the clone lacks the commit of the ref or of the default branch, the check stops with a message that names
`git fetch`. A configuration of these commits that Git cannot read, or that is not TOML, stops the check, which then
names the commit, and for a configuration that Git cannot read also `git fetch`.

Of these commits, the pin of the latest release decides which jar runs the check, and a commit without a pin stands
for the running jar (`PinnedJar`). When that pin names another code-slop jar, by version or by checksum, the command
runs that jar from the mise data directory for the lines of this ref, after it verifies the checksum, and it fails
when no installed jar matches the pin. The command refuses a push of a ref below `refs/code-slop/`, also from
`git push --mirror`, because these refs belong to the records of the clone. It also refuses a call without a line on
stdin, because Git passes `pre-push` a line for each pushed ref. A missing line means that a hook of the repository
read the standard input before it called the code-slop hook, as `git lfs pre-push` does. A hook with such a command
must save the input in a variable and pass it to both commands with `printf`
([agent-clients.md](../consumers/agent-clients.md#the-pre-push-hook)).

## Decision by the tree of the tip

`PushReport` decides each ref by the tree of its tip. A record may start at the tree of the commit of the ref on the
remote, at the tree of a parent of a pushed commit that is not pushed itself, and at the empty tree when a pushed
commit has no parent. A record that ends at the tree of the tip and has an open finding, or a finding closed in part,
refuses the push, unless another record that ends at that tree names it with `--previous`. A second review of the same
change without the finding therefore does not pass the push, and only a record with `--previous` of that record ends the
refusal. Otherwise the push passes when a record without an open finding starts at one of these trees and ends at the
tree of the tip, or when the change from one of these trees to the tip holds only exempt changes. A record of a
reviewed working tree also ends at the tree of a commit that adds some of its untracked files with the same content.

Only the tip counts, so the commits before it need no record of their own. A merge, an empty commit, a squash, and a
split of a reviewed change pass while the tip keeps the reviewed tree. A rebase, a cherry-pick, and a merge of the
remote after the review give the tip another tree, so they need a new review, and so does a prefix of a reviewed range.
A commit before the tip that adds a secret, which a later commit removes, passes, and so does a commit with a defect
that a later commit fixes. A repository that must keep secrets out of each pushed commit therefore runs a tool that
finds secrets, such as gitleaks, on the pushed commits in its own `pre-push` hook beside `check-push`. Two records count
together only through `--previous`, and a reviewed change with an exempt change before or after it needs one review of
both, in which the exempt change adds no lines.

## Rows of the check

When no record lets the push pass, `check-push` prints the command for a review to the tip from the tree with the
fewest changed lines, short or full by those lines. It prints each open finding with the commands for the follow-up and,
after a rework of `[review] short-lines` changed lines or more, for a full review with `--previous`. When a record lets
the push pass, the check prints that record with its review type. At each push, it verifies the hash of each record and
of its report again, and it ignores a record whose file or report changed after `write-review-record` wrote it, with a
note. Exit code 1 refuses the push, and exit code 2 names a check that could not run. Git stops the push at either
code, and with several refs, a finding of one ref gives exit code 1 also when the check of another ref could not run. A
row of `check-push` starts with its ref, or with the range, if it has one, and names its kind:

| Rows | Kinds |
|---|---|
| Findings | `commit-without-review-record`, `open-issue`, and `push-of-code-slop-refs` |
| Notes | `reviewed-push`, `invalid-review-record`, `missing-setting` when no configuration sets `required`, and `delegated-check` when the jar of the remote commit runs the check |
| A check that cannot run | `push-without-refs`, `invalid-commit-range`, `unreachable-remote`, `missing-remote-commits`, `remote-without-default-branch`, `unreadable-configuration-file`, `invalid-configuration`, `invalid-setting` for a key of `[review]` that the check refuses, and `missing-pinned-jar` |

## Exempt changes

`ExemptChanges` takes each key from the stricter configuration of the ref commit and of the default branch: each Git
hooks directory that either of them names, but only the copies that both install with the same text and the
directories of the copy that both name. It exempts the change of a tree when each changed file is one of these:

- a copy of `install-vendored-copy` with the text that this jar writes, or a deleted file in a directory of the copy
  when the commit before holds the wrapper script of an earlier copy, as `install-vendored-copy` deletes such a file
  only then;
- a line of the code-slop pin in a mise configuration that moves to a later version with its checksum and keeps the rest
  of the line, so that the URL stays that of the code-slop releases. This change is exempt, because the configuration of
  code-slop requires review records for the pushes to code-slop (`config/code-slop.toml`). `check-push` reads no
  review record of another repository, so a new version of another tool is not exempt;
- a change of `gradle/verification-metadata.xml` that moves code-slop components to later versions;
- a file in `[review] exempt` whose changed lines match its pattern;
- a binary file, which has no lines.

The check of `gradle/verification-metadata.xml` compares the XML nodes of both versions of the file and not their lines,
so the line layout cannot hide an element. The rest of the file, including the XML declaration, must stay equal, and a
component that keeps its version must stay equal. A removed component needs a later version of the same name. An added
component needs at least one version of its name before the change and a later version than each of them, and it may
only have the elements that Gradle writes in a component. The text of an element must not contain a reference, because
Gradle reads such a text in parts and keeps only the last part.

In a mise configuration and in a file in `[review] exempt` with a line pattern, a changed line with a carriage return
inside it is never exempt, because a reader of the file can end the line there, and neither is a file whose mode changes
or differs from 100644. A change to the code-slop configuration or to a file in the Git hooks directory is never exempt,
also as a binary file. The script `hooks/pre-push` of the copy lies outside the Git hooks directory, so an update of its
text to this version is exempt, as an update of the wrapper script is. A configuration that `install-vendored-copy`
refuses exempts no change to a path of `install-vendored-copy`.

A binary file adds no changed lines to a plan, a record, or the command that `check-push` names. A file is binary when
one of its two blobs, read with `git cat-file --batch`, holds a NUL in its first 8,000 bytes, as
[`buffer_is_binary`](https://github.com/git/git/blob/v2.54.0/xdiff-interface.c#L197-L203) of Git decides. An attribute
cannot change that, whether `.gitattributes`, `.git/info/attributes`, or `core.attributesFile` sets it, so that a line
such as `*.kt -diff` cannot hide a text file from the review. A text file counts the lines of `git diff --numstat`, and
the lines of `git diff --text -U0` where an attribute makes `--numstat` count it as binary.
