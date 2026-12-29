# Configure code-slop

The configuration file of a repository holds one table for each check and each command that reads settings. The
tables `[rules]`, `[tools]`, and `[hook]` and the suppression comments follow below, and the other tables are in the
documents of their commands:

| Table | Document |
| --- | --- |
| `[tests]` | [scan-tests.md](scan-tests.md#tests) |
| `[rules]` | [`[rules]`](#rules), and the options of a rule in [scan-tests.md](scan-tests.md#options-of-a-rule) and [check-markdown.md](check-markdown.md#markdown) |
| `[suppressions]` | [Suppression comments](#suppression-comments) |
| `[markdown]` | [check-markdown.md](check-markdown.md#markdown) |
| `[comments]` | [check-comments.md](check-comments.md#comments) |
| `[review]` | [require-review.md](../reviews/require-review.md#review) |
| `[install]` | [install.md](install.md#vendored-copy) |
| `[hook]` | [`[hook]`](#hook) |
| `[tools]` | [`[tools]`](#tools) |

## Configuration file

A repository configures code-slop in `code-slop.toml` at its root. The command line also looks for `.code-slop.toml` and
`config/code-slop.toml`, in this order, so a repository can keep the file with its other configuration or out of sight.
A repository must have at most one of these files. `Config.load` reads it, and a second file is an error in every
command (exit code 2), so that no file can override the configuration in another place. Without a file, every check uses
its defaults. The commands for the hooks read the file from a commit, the first one in this order when a commit contains
two, and the comparison with HEAD (`Loosening`) reports a worktree with two files as a `workaround` finding of the kind
`invalid-configuration`.

The file must be valid TOML 1.1.0 ([ADR 033](../adr/033-libraries-for-toml-and-json.md)). Each command that reads the
configuration of the worktree fails with exit code 2 on any other file, such as one that defines a table twice, and the
message names the line.

`ConfigKeys` lists the tables and the keys that the commands and the skills read, built from `TableKeys`, the one check
of the keys of a table ([ADR 025](../adr/025-no-code-for-an-earlier-release.md)). `[rules]` takes any key, since
`RuleSwitches` checks that a key names a rule ID, and the table of a rule takes its options. `Config.read` refuses a
configuration file with another key, so each command that reads the configuration of the worktree fails with exit
code 2, and the message names the table and the key and lists the keys of the table. A key of an earlier release fails
the same way, and no message names the key that replaced it. A value of the wrong type, such as
`max-line-length = "120"`, fails every command that reads the key, and the message names the key
([Reading of the configuration file](../design/files.md#reading-of-the-configuration-file)). `Config.committed` reads
the configuration of a commit as it is, so a commit from before an upgrade keeps its own keys and rule IDs. In such a
configuration, the scan names each key of `[tests]`, `[rules]`, and `[suppressions]` that no reader takes as a finding
of the configuration file, and `check-push` fails on such a key of `[review]`.

## `[rules]`

Each rule of the rule sets is enabled by default or not, as its field `default` (`on` or `off`) in
`plugins/code-slop/rules/<rule set>.toml` states ([ADR 021](../adr/021-one-table-that-switches-the-rules.md)). Every
rule of this release is enabled by default. A repository turns a rule on or off in one table `[rules]`, with
`<rule ID> = true` or with a table of the rule:

```toml
[rules.keep-a-changelog]
enabled = false
reason = "the release notes are on the releases page"

[rules.neverfail-test]
exclude = ["models/**"]
reason = "the models read the constants by design"
```

Turning off a rule that is enabled by default needs a `reason` with a letter
([ADR 023](../adr/023-a-source-for-each-number.md)), which a full scan of `scan-tests` prints in a row
`rule-turned-off`, and without it `scan-tests` fails with `rule-turned-off-without-reason`. A key that names no rule ID
of the rule sets fails `scan-tests` with `unknown-rule-id`, so that a misspelled key cannot leave its rule on without a
message. A rule switches with all its variations, and a variation has
no switch of its own: A key with the rule ID of a variation, such as `back-door-manipulation`, fails `scan-tests` with
`variation-in-rules-table` and a message that names its rule. The table of a rule also holds the options of
`scan-tests` for the rule and its variations, such as `exclude`, `min-words`, and `prefixes`
([Options of a rule](scan-tests.md#options-of-a-rule)), and the options of `check-markdown`
([`[markdown]`](check-markdown.md#markdown)). `check-markdown` applies `keep-a-changelog` and
`architecture-decision-record` only while they are enabled, and while `keep-a-changelog` is enabled, a check of the
whole repository with a configuration file needs a `CHANGELOG.md` at the root. The review skills leave out each rule
that the table turns off.

## `[tools]`

`code-slop suggest-tools [--root <dir>] [--config <file>]` names the tools that decide parts of the rules or the
conventions, such as hadolint for the base images of `unpinned-dependency` or markdownlint-cli2 for the length of a
Markdown line ([ADR 022](../adr/022-tools-that-the-profiles-name.md)). It reads the tools in `[[native]]` of each
profile that applies to the repository: the comment profile of each language of its files, each test profile that
applies to one of its test files, and each profile of the kind `tools` whose `files` match one of its files, such as
`profiles/markdown/linters`. A tool runs when a file of the repository matches an entry of its `configured`, such as a
`detekt.yml` or `"eslint-plugin-jest"` in a `package.json`. Of the tools with the same `one-of`, such as
markdownlint-cli2 and PyMarkdown, a repository runs one.

The command prints a row `[tool] <tool> (<profiles>) ...` on stdout for each tool that the repository neither runs nor
declines, with the profiles that name it, the rule IDs that it decides parts of, and its rules, and exits with 0. It
prints a finding on stderr and exits with 1 for an entry of `declined` without a reason
(`declined-tool-without-reason`), or with a tool that no profile names (`unknown-declined-tool`). It changes no file,
and the commands for the hooks do not run it.

| Key | Default | Meaning |
| --- | --- | --- |
| `declined` | none | the tools that the repository does not run, each as `{ tool = "<name>", reason = "<reason>" }` |

The check of the rule sets refuses a variation that the field `variations` of a `[[native]]` names while a detector of
code-slop in the same profile still reports it, because a variation that a tool decides leaves code-slop.

## `[hook]`

`[hook]` turns off parts of the commands for the hooks with `markdown`, `comments`, `tests`, or `stop` set to false,
where `stop` turns off the checks of `check-changed-files` and keeps its notes. It turns the text check at the end of a
turn on with `stop-texts`, and the question about new Markdown files with `review-documents`
([Text hooks](agent-clients.md#text-hooks)). It names the Git hooks directory in `git-hooks-path`, relative to the root
of a worktree (default `.githooks`, and an empty string turns the note `disabled-git-hooks` off). `GitHooksPath` in the
package `config` reads this key for `GitHooks`, the push guard, and the exempt changes alike. The exempt changes fail
with exit code 2 on a value of another type, such as an array. `GitHooks` and the push guard read such a value as no
folder (`GitHooksPath.orNone`), since their hook commands let a call that exits with 2 pass, and a commit of the agent
can hold the value.

The commands for the hooks read the configuration of HEAD, since no event marks the start of a turn. A change therefore
takes effect after its commit, which a reviewer sees, also when it makes the checks stricter, and no edit or untracked
file can turn a check off. A commit in a turn changes the checks for the rest of the turn.

## Suppression comments

The suppression comment `code-slop: allow <rule ID>[,<rule ID>...] <reason>` exempts the lines that it covers from the
rules that it names, and `code-slop: allow-file <rule ID> <reason>` exempts the file
([ADR 005](../adr/005-suppressions-and-baseline.md)). The reason must hold a letter
([ADR 023](../adr/023-a-source-for-each-number.md)). The suppression comment must start the text of its comment line,
or follow a pattern of `[suppressions] after`. `SuppressionComment` parses it for `scan-tests` and `check-comments`.

In `scan-tests`, a suppression comment after code covers its own line. On a line of its own, it covers the statement
after the comment with the blocks that the statement opens, such as an `if` with its whole condition, its block, and an
`else` after its closing brace. The statement ends at `;`, at an unmatched bracket, or at a line break outside brackets
that no operator continues, such as `||` at the end of the line. In Go, a `;` in the head of an `if`, `for`, `switch`,
or `select` belongs to the head. In Python, a statement that ends with `:` also covers the lines that are indented
deeper and each line of a text in them. Above a class or a `describe` block, the comment covers only the head, and the
tests inside need their own suppression comments. An unknown rule ID, and a suppression comment for a rule that the scan
checks in the file but that does not cover a finding, are errors of the check of the suppression comments, such as
`suppression-comment-with-unknown-rule-id`. The check has no rule ID, so `[rules]` cannot turn it off. A suppression
comment that covers no finding would hide a later finding that nobody has judged, its deletion changes no other result
of the scan, and `scan-tests` prints a warning only with `--warnings`.

In `check-comments`, a suppression comment covers its own line when it follows code. Otherwise it covers the rest of its
comment, or, as the last line of its comment, the comment or the declaration directly below, but never a comment inside
the body of that declaration. Of the names in `[comments] rules`, a suppression comment covers only
`short-comment-lines` and `contract-has-doc-comment`. No suppression comment covers `comment-is-a-reference`,
`short-reference`, or `short-doc-comment`. In `check-comments`, the lines of a valid suppression comment do not count as
comment text, and the rest of its comment still counts.

A suppression comment without code before it can continue on the next lines of its comment, up to three lines in total.
Three lines leave room for a reason of one long sentence. The Plain Language Association International asks for
"individual sentences no longer than 30–35 words" (<https://plainlanguage.com/what-is-plain-language/>). On 2026-12-27,
`docs/` and its folders `adr`, `consumers`, and `design` held 217 sentences of 30 to 35 words. After the text
`code-slop: allow fixed-wait` and an indentation of 4 characters, 214 of them fit three lines of 120 characters, and 140
fit two. `check-comments` does not count these lines as comment text, so without a maximum, a comment with any number of
lines would pass it. Line comments on consecutive lines without code before them form one comment. The keys are on the
first line, and the reason is the text after them on all lines, so the reason can start on the second line. The
suppression comment ends at an empty comment line, at a line with another code-slop directive, or at the end of the
comment. Its errors name its first line.

```kotlin
// ADR-039 code-slop: allow overcoupled-test the loser of the race retries once
// in a fresh transaction
```

| Key | Default | Meaning |
| --- | --- | --- |
| `after` | none | patterns of the text that may come right before `code-slop:`, such as `'ADR-\d{3} '` |

A repository whose comment rules allow only some forms of comment should set `after`, so that the suppression comment
stands inside such a comment, as in `// ADR-024 code-slop: allow neverfail-test <reason>`. A bare suppression comment
is then invalid, and the comment rules check it as any other comment. The detekt rule `LineComment` of
`code-slop-detekt` does not make an exception for suppression comments, because the comment forms of Kotlin already
accept one inside a reference. A reference whose first line holds a suppression comment may have up to three lines in
`LineComment`, and up to `max-reference-lines` in `check-comments` with `reference-lines = "one"`, as a reference to an
external constraint may.
