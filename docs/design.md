# Design notes

These notes record the design decisions of code-slop and the interfaces between its parts. The decisions and
constraints K1 to K5 of the plan apply. In short, every repository that uses code-slop gets it through tools that it
already has (mise and Gradle on Java 25), and each checker and the hook dispatcher have exactly one implementation.

## Interface of the checks

The checks of commit messages (`check-commit`), Markdown files (`check-markdown`), and comments (`check-comments`)
implement the interface `Check` in `cli/src/main/kotlin/de/seuhd/codeslop/cli/check/Check.kt`. The command line runs
each check as a subcommand of the same name, and the hook dispatcher calls it after a tool call of an agent.

```kotlin
interface Check {
    val name: String
    fun check(request: CheckRequest): CheckResult
}

data class CheckRequest(val root: Path, val config: Config, val target: CheckTarget)
```

- `root` is the root of the worktree that the check inspects.
- `config` is the configuration of the repository (see below).
- `target` is one of three kinds:
  - `Files(paths)` lists files relative to the root. An empty list stands for every file that the check covers, which
    is what the build and CI check.
  - `Commits(range)` names a revision range, such as `HEAD^!` after a commit or `origin/main..HEAD` in CI.
  - `MessageFile(path)` is the message file that the commit-msg hook of Git receives.

`CheckResult` holds three lists:

- `violations` are the violations of a rule, each printed as `path:line: message`, or as `path: message` when the rule
  concerns a whole file or a commit;
- `failures` are reasons why the check could not run, such as a file that it could not read;
- `notes` do not block and reach the agent as additional context, such as the advice to enable the Git hooks.

The exit code is that of the existing hooks: 0 when the target is clean, 2 when it has violations, and 1 when the check
failed. The command line prints the violations and failures on stderr and the notes on stdout.

`Checks` in `cli/.../checks/Checks.kt` registers the three checks. The branch `checkers` owns the files
`CommitCheck.kt`, `MarkdownCheck.kt`, and `CommentCheck.kt` in that package, which start as placeholders that report
nothing, and adds its own files next to them. The branch `main` does not edit these files, so that the merge of
`checkers` is free of conflicts.

### Command line of the checks

```text
code-slop check-commit   [--root <dir>] [--config <file>] (--range <range> | --message-file <file>)
code-slop check-markdown [--root <dir>] [--config <file>] [<file>...]
code-slop check-comments [--root <dir>] [--config <file>] [<file>...]
```

Without `--root`, the root is the worktree that holds the working directory.

## Configuration of a repository

A repository configures code-slop in `code-slop.toml` in its root. The command line also looks for
`.code-slop.toml` and `config/code-slop.toml`, in this order, so that a repository can keep the file with its other
configuration. `Config.load` reads the first file that exists. Without a file, every check uses its defaults.

The file is TOML. `config/Toml.kt` reads the subset that a configuration needs, which is everything except dates and
times, because the jar has no dependency besides the Kotlin standard library. Each check reads its own table, such as
`[commit]`, `[markdown]`, `[comments]`, or `[tests]`, with `config.table("markdown")` or a dotted key such as
`config.int("markdown.line-length")`.
