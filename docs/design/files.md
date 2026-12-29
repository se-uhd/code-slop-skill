# Files that code-slop reads and writes

## Reading of the configuration file

[Configuration file](../consumers/configuration.md#configuration-file) gives the names of the file and the order in
which the commands look for it. The file is TOML 1.1.0, and `config/Toml.kt` reads it with the library tomlj
([ADR 033](../adr/033-libraries-for-toml-and-json.md)). A file that is not TOML, such as one that defines a table twice,
gives a `TomlException` with the line of the first error, which the command line reports as `invalid-configuration` with
exit code 2. Each check reads its own table, such as `[markdown]`, `[comments]`, or `[tests]`, with
`config.table("comments")` or with a dotted key such as `config.int("comments.max-line-length")`. The typed getters
`string`, `int`, `bool`, `strings`, `table`, and `tables` throw a `ConfigException` when the value has another type,
also for a date or a time, which no key takes. The exception names the key with its table and the value, such as
`[comments] max-line-length is "120", which is no integer.`, so a value of the wrong type cannot turn a setting off.
`value` does the same for a part of a dotted key that is not a table. The command line reports the exception with exit
code 2, as it does for two configuration files. A key that accepts two types, such as `exempt` in `[review]`, is read
with `value` first and then with the getter for its type. `Loosening` reads the configuration of a base revision with
`Config.lenient`, whose getters return null for a value of another type. The comparison then treats such a base value as
absent and still works when the working tree corrects the value.

## Paths in configuration files

Every path in a configuration goes through `RepositoryPaths` before code-slop reads, writes, or deletes the file. These
are the paths in `[install]`, the baseline of `scan-tests`, the file that
`[rules.architecture-decision-record] template` names, the ADR directory of `check-comments`, and the configuration file
itself, so every command refuses a configuration that links out of the repository. `check-comments` resolves the
document that a comment names as a reference in the same way.

The commands for the hooks read the configuration of HEAD instead and follow a committed link only to a file in the same
commit. `Config.committed` reads a committed configuration with one reader, `Config.committedTexts`, which lists the
configuration files of the commit with one `git ls-tree` and reads each blob with `git cat-file`. The commands for the
hooks run these Git calls with `GIT_NO_LAZY_FETCH=1`: the configuration of HEAD and the configurations of the upstream
commit and of the default branches (`ReviewRequirement`). These reads take only the objects in the clone, and for them,
a file that Git cannot read or that is not TOML counts as one that requires review records
([Push guard](../reviews/push-guard.md)). `BaselineGuard.at` and `BaselineGuard.check`, the note of
`check-changed-files` on a changed configuration (`Config.uncommitted`), and the other commands of the CLI read a
committed configuration with the default reader, so in a partial clone that lacks its blob, Git fetches it. When Git
cannot fetch the configuration or the baseline of the revision, `check-baseline` exits with 2, and the commands for the
hooks report the check of the baseline as failed.

`RepositoryPaths` refuses an absolute path, an empty, `.`, or `..` segment, and a symbolic link that leads out of the
root. `install-vendored-copy` writes through a symbolic link that stays inside the root, and it deletes such a link in a
directory of the copy as an extra file, without `--force` only when HEAD holds the link with the same target. The scan
does not read a file through a symbolic link on its path (`ScanContext.read`, `RepositoryPaths.link`).

## Writes of a repository file

`install-vendored-copy` and `update-baseline` replace a file of the repository with `RepositoryPaths.write`, through a
new temporary file `.code-slop-write-<n>.tmp` in its directory and one atomic move. The write holds a lock on its
temporary file from the creation to the move, and it first removes each such file of the directory that no write holds a
lock on. A kill therefore leaves at most one temporary file per file, which the next write in that directory removes.
`install-vendored-copy` reports such a file in a directory of the copy as `uncommitted-file` before it writes. Two of
these commands can write one file at once, such as two sessions of one worktree that run `update-baseline`, and each
moves only its own temporary file, so the file ends with the whole text of one of them. A write can remove the temporary
file of another write between its creation and its lock. That write then takes a new temporary file, and since each
write lists the directory once, before it creates its own, it removes at most one temporary file of another write. A JVM
runs one write at a time, since Java refuses a second lock of the same JVM on a file instead of waiting for it, so
code-slop relies on the file locks only between the writes of different processes.

`StateFiles.replace` writes a fixed name under a lock that every writer of the file takes, and `RecordStore` removes the
folders of an interrupted write under the lock of the store. No such lock exists for a file of the repository: A lock
file beside the file would stay after each write, and the Git directory is missing outside a Git repository. A fixed
name could also replace a file of the repository that has that name.

## Paths in Git calls

A Git call of the CLI reads each path as itself, so that a path with `*`, `?`, `[`, or a leading `:` names one file and
no glob or pathspec magic. `Git.exec` sets `GIT_LITERAL_PATHSPECS=1` and the other global pathspec settings to 0,
because Git refuses a setting of the caller, such as `GIT_ICASE_PATHSPECS=1`, together with the literal one. No call
needs a glob: the Markdown files come from `git ls-files` without a pathspec and keep the paths that end in `.md` in any
case. One call can run a hook of the repository and takes no path, `git update-ref` of the review records
(`reference-transaction`), so it keeps the settings of the caller for the hook. `git check-ignore` refuses every global
pathspec setting, so `Git.ignoreRules` sets them to 0, gives each path with `./` before it, so that a leading `:` is no
magic, and checks without the index (`--no-index`). With the index, the command would find a pathspec such as `a*` in a
tracked `ab`, and it refuses a whole call when one of its paths is in a submodule. `Git.ignoreRules` then drops the
tracked files that `git ls-files --cached` lists, because Git never ignores a tracked file. An ignore file that a sparse
checkout leaves out is only in the index. In a sparse checkout, `Git.ignoreRules` therefore checks with the index,
except for a path with `*`, `?`, `[`, or a backslash and for a call that Git refuses. For these paths, an ignore file
that the sparse checkout leaves out has no effect.

## Skill reports

Each review skill writes its report to `build/code-slop/<name>.md` below the root, or to a path that the user names.
Before the first write, it creates the folder with a `.gitignore` that contains `*`. Git then ignores every file in the
folder, including the `.gitignore`, also in a repository that does not ignore `build/`. `check-markdown` therefore does
not list a report. A report is neither a changelog nor an ADR, so the check of a named report has no finding either. The
`.gitignore` of the repository stays unchanged. The command that all skills share fails in any folder other than the
root of the working tree, also in the Git directory, so that a session in a folder below the root creates no second
folder of reports. At the root, it stops at a symbolic link on the way to the folder or in it, because a write through
such a link in a cloned repository changes a file outside the repository. When the command fails at the root, for this
or another reason such as a file named `build`, the skill writes its report to a path outside the repository and outside
its scratch directory and tells the user why. `SkillReportsTest` runs the command in such a repository, also from a
folder below the root, and checks that `git status` lists no report.

## Session state

`--session <id>` names the file `session-<hash>.json` in `<git-common-dir>/code-slop/`, which all worktrees of the
repository share. The hash is the SHA-256 of the ID, so every ID gives a file name of the same length. The file holds
the state at the start of the session (`start`) under the root of each worktree: the commit of HEAD, the SHA-256 of each
changed file, or `null` for a deleted one, and the object IDs of the build files, the test files, their helpers, and the
files without an extension in a known language, such as `Dockerfile` (`Weakening.compares`), whose content
`git hash-object -w` stores. It also holds
the hashes of the findings without a line that `check-files` reported (`reported`), one hash for each finding of the
last block of `check-changed-files` (`blocked`), and the paths of the new Markdown files that a block named (`named`).
The lock file `session.lock` serializes parallel calls, and a call deletes the file of a state without values. A user
may delete the files `session-*.json` at any time ([ADR 017](../adr/017-commands-without-knowledge-of-the-clients.md)),
but not the review records in the same folder. Without its state, every changed file counts as changed in a running
session.
