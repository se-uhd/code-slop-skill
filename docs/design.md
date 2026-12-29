# Design notes

These notes describe the parts of code-slop and the interfaces between them, for a contributor who adds a language, a
profile, a detector, a check, or a mutation adapter. Every change must meet the requirements that
[ADR 001](adr/001-one-jar-for-the-hooks-and-checks.md) sets for consumers: A repository that uses code-slop gets it
through tools that it already has (mise and Gradle on Java 25), and each check and each command for the hooks has
exactly one implementation.

## Documents of the design

| Part | Document | Content |
| --- | --- | --- |
| Comments and strings of each language | [design/languages.md](design/languages.md) | How a language declares its comments and strings, how the configuration formats are read, how the rule of long comment lines measures a line, and how the lexers treat strings and heredocs |
| Detectors of `scan-tests` | [design/detectors.md](design/detectors.md) | An overview of what each detector reads and decides, and where its code, its tests, and its profile examples hold its exact rules |
| Files and paths | [design/files.md](design/files.md) | How code-slop reads the configuration file, confines the paths of a configuration, writes a file of the repository, and passes paths to Git, and where the skill reports and the session state go |
| Commands for the hooks | [design/hook-checks.md](design/hook-checks.md) | What `check-files`, `check-changed-files`, and `scan-commit-tests` check, and when they block |
| Build, hooks, and CI of this repository | [design/checkout.md](design/checkout.md) | Where each threshold comes from, how the tests of the running time and the weekly PIT run work, and which jar the hooks of a checkout run |
| Mutation testing of a change | [design/mutation-testing.md](design/mutation-testing.md) | How `scripts/check-mutation-score.sh` chooses, filters, and reruns the mutants on the changed lines |
| Choices of the maintainer about the checks | [design/choices-of-the-checks.md](design/choices-of-the-checks.md) | Which choices about the checks of tests, comments, and Markdown files have no source, default, or measurement, and which alternative code-slop does not use |
| Choices of the maintainer about the reviews and hooks | [design/choices-of-the-reviews-and-hooks.md](design/choices-of-the-reviews-and-hooks.md) | Which choices about the reviews, the hooks, the build, and the releases have no source, default, or measurement, and which alternative code-slop does not use |

`docs/consumers/` and `docs/reviews/` specify the components that a consumer or the author of a push uses, such as
`scan-tests`, `check-comments`, the review records, and the push guard, and [Documents](../README.md#documents) lists
every document with its reader. [release.md](release.md) describes the releases of code-slop.

## Layers

The repository keeps the rules apart from their implementations for languages, frameworks, and tools
([ADR 004](adr/004-layers-of-the-catalog.md)). A new language, framework, mutation tool, or pattern then changes neither
the rules nor the core. Each layer has its own place:

| Layer | Place | Content |
| --- | --- | --- |
| Rules | `plugins/code-slop/rules/<rule set>.toml` | One file per rule set: `tests`, `markdown`, and `review`, whose rule categories are the scopes of the reviewers of the adversarial review, beside `tests`, which one reviewer applies as a whole. Each rule has a rule ID, a title, a principle, a rationale, a value of `detection`, a fix, the suppression comment of a justified finding in `exemption`, and references, and its variations in `[[rule.variation]]` have the same fields and a rule ID of their own only where a source names them ([ADR 018](adr/018-rule-ids-from-established-terms.md)). A deterministic rule can list in `judgment` the cases that it leaves to a review. A rule must not contain the name of a language, framework, or tool. |
| Profiles | `plugins/code-slop/profiles/<language>/<framework>/profile.toml` | How each rule appears in a framework, with a bad and a good example, the rules that do not apply with a reason, and the tool that already checks a rule. `markers` and `[[build]]` select the test files that the profile applies to, `header` is the import that the examples need to match `markers`, and `names` lists other names of the framework besides its ID. `[diff]` gives the assertion and skip syntax of the framework, the files of a tool with the keys of its thresholds (`[[diff.thresholds]]`), and the build files whose keys a repository names itself (`build-files`), which `diff` compares in a change for `workaround`. `[queries]` lists the queries of the framework and `[doubles]` the expectations of its test doubles, which `fragile-test` reads. A profile with `kind = "comments"`, such as `profiles/<language>/comments/`, belongs to the comment check, and `scan-tests` ignores it. A profile with `kind = "tools"`, such as `profiles/markdown/linters/`, applies to the files that its `files` globs match and only names tools for `suggest-tools`. |
| Language adapters | `cli/.../lang/<language>/` and `cli/.../lang/CommentLanguages.kt` | `LanguageAdapter`: the language names, file name globs, and file extensions, the interpreters that a shebang names in a script without an extension, the test file patterns with an example path, the languages whose code its tests also run (`alsoRuns`), the syntax of comments and string literals, whether type arguments stand in angle brackets, the words after which they start, the declaration head of a named function, and the files that a file loads by path. A configuration file format, such as TOML, is a language too. A language with test files has a class of its own. A language without test files, such as jq or TOML, is a row of `CommentLanguages` with its ID, syntax, extensions, file names, and interpreters. |
| Detectors | `cli/.../tests/detectors/<language>/` | `Detector`: one rule for one profile, or for every language with the profile `*`. |
| Checks | `cli/.../checks/` | `Check`: the checks for Markdown files and comments (see below). |
| Mutation adapters | `plugins/code-slop/mutation/<tool>/README.md` and `cli/.../mutation/<tool>/` | How to run the tool, and a parser that reads its report into the common model of mutants and killing tests. When the report does not list the killing tests of each mutant or every test, the parser states that the tests that do not kill any mutant are unknown. `summarize-mutants` runs the adapter of `--tool` without importing it. |
| Skills | `plugins/code-slop/skills/` | The review skills, which read the rules and look up the profiles and adapters that a repository needs. |

`Languages.of` in `cli/.../lang/LanguageAdapter.kt` is the only place that determines the language of a file. It tries
the file name globs first, such as `Dockerfile`, then the extension, and for a file without an extension the interpreter
that the shebang names, such as `#!/usr/bin/env bash` in `bin/deploy`. It reads the first line only for a file that has
neither an extension nor a known name. `scan-tests`, the checks, and the commands for the hooks all use it, so a script
without an extension counts as code of its language everywhere.

`cli/...` stands for `cli/src/main/kotlin/de/seuhd/codeslop/cli`. The data files are in the plugin directory, which the
jar holds under `code-slop/`, so `scan-tests` and `install-vendored-copy` work without a checkout of this repository.
Below, `rules/`, `profiles/`, and `mutation/` mean these directories in `plugins/code-slop/`.

### Registries

The adapters of the languages with test files, the detectors, and the mutation adapters are services of
`java.util.ServiceLoader`. Each implementation must be a public class with a constructor without parameters, and it must
be listed in the file of `cli/src/main/resources/META-INF/services/` that is named after its interface:

- `de.seuhd.codeslop.cli.lang.LanguageAdapter`;
- `de.seuhd.codeslop.cli.tests.Detector`;
- `de.seuhd.codeslop.cli.mutation.MutationAdapter`.

A new implementation is a class plus one line in that file, and no other code changes. `RegistryTest` fails when a class
is missing from its file. A language without test files is a row in `CommentLanguages.all` instead, which
`Languages.all` adds after the services, so such a new language is one row. The consistency check (below) also fails for
most missing classes, through the rules and files that the class serves, but not for a detector of a heuristic rule.

### Consistency check

`CatalogCheck`, which `CatalogCheckoutTest` runs on this checkout in `gradle test`, enforces the separation of the
layers:

- every detector, profile entry, and adapter names a rule ID in `rules/`, every detector names a profile, and every
  reference ID names an entry in `rules/references.toml` or in its profile. A profile entry names the variation by its
  title in `variation` where several variations report its rule ID;
- every rule and variation has the value `deterministic`, `heuristic`, or `judgment` in `detection`, a rule ID whose
  rules and variations are all judgment has no detector, and a rule ID whose findings count against the baseline has no
  deterministic variation. A rule has `on`, `off`, or no value in `default`, and a variation takes the value of its rule
  ([ADR 021](adr/021-one-table-that-switches-the-rules.md));
- every deterministic rule and variation of the test rule set has, in each test profile, an entry with a detector of its
  rule ID, an entry in `[[not-applicable]]` with a reason, or a tool in `[[native]]` that covers the rule ID and names
  the variation in `variations`. For a rule that is checked by comparing a change (`checked-by = ["diff"]`), a `[diff]`
  table with assertions or skips also counts. A detector for `*` counts for every profile, and a detector or an entry in
  a profile without markers counts for every profile of its language, because such a profile applies to every test file
  of its language. A profile without markers also counts as covered when every other profile of its language covers the
  rule with its own detector or entry;
- every deterministic rule or variation outside the test rule set names in `checked-by` what checks it: a check command,
  such as `check-markdown`, `detekt:<rule>`, `test:<path>`, `profiles` for the tool of each profile, or `diff` for the
  comparison of a change with its base. Each entry must exist in the checkout, also in a rule of the test rule set that
  has `checked-by`. The vocabulary check skips this field;
- every detector has an entry with a bad and a good example in its profile, and a detector for `*` has one in at least
  one profile. `ProfileExamplesTest` runs each example through `scan-tests` as a test file at the example path of the
  language adapter, after the `header` of the profile, so that `scan-tests` selects the profiles as it does in a
  repository. The bad example must give a finding of the detectors of its rule ID in its profile and for `*`, and the
  good example none, and each detector must find the bad example of at least one entry;
- no field of a rule, and no field of a rule category besides its rule ID, names a language, a framework, or a tool.
  These names are the IDs and `names` of the language adapters, profiles, and mutation adapters, the tools of the
  profiles, a list of tools without a profile, and the repositories that `CatalogCheckoutTest` lists. The references of
  a rule may name these repositories. A name matches in any case, with hyphens, dots, or spaces between its parts, and
  with a plural or version suffix. A name that is also an English word, such as `Go`, matches only in its exact
  spelling;
- every rule ID has one or more lowercase words with hyphens, and so does every rule ID of a rule category, with one
  word only for a title of one word ([ADR 018](adr/018-rule-ids-from-established-terms.md)). A rule ID names one rule,
  or variations of one rule, across all rule sets, and neither it nor the rule ID of a rule category names anything
  else. Each differs from every ID in `rules/references.toml`, and does not contain a number word other than `one`;
- every rule in `rules/review.toml` has a rule category of its rule set in `category`, which its variations take unless
  they name another, every rule category has a rule or a variation, and a rule in another rule set has no `category`;
- `docs/catalog/rules.md` holds exactly what `gradle :cli:writeCatalogDocuments` generates from these files: for each
  rule set, a table with the rule ID, the title, the detection, and the detectors of each rule and variation.

Each finding of the check names the defect in its kind:

| Requirement | Kinds |
|---|---|
| Names that exist | `detector-of-unknown-rule`, `unknown-profile-reference`, `unknown-reference`, `unknown-variation-title`, `tool-without-name` |
| Values of `detection` and `default` | `invalid-rule-field`, `detector-of-judgment-rule`, `deterministic-variation-of-baseline-rule`, `detector-of-tool-variation` |
| Coverage and examples | `deterministic-variation-without-entry`, `missing-checked-by`, `detector-without-examples`, `adapter-without-readme` |
| Names of languages and tools | `name-of-a-language-or-tool` |
| Rule IDs and rule categories | `malformed-rule-id`, `duplicate-rule-id`, `duplicate-variation-title`, `rule-id-that-is-a-reference-id`, `invalid-rule-category` |
| Generated documents | `outdated-catalog-document` |

`ExtensionTest` adds a language, a profile, a detector, and a mutation adapter that exist only in the test, and shows
that they pass the check and the example test without a change to other code.

## Check interface

The checks for Markdown files (`check-markdown`) and comments (`check-comments`) implement the interface `Check` in
`cli/src/main/kotlin/de/seuhd/codeslop/cli/check/Check.kt`. The command line runs each check as a subcommand of the same
name, and `check-files` and `check-changed-files` call it on the files of an agent.

```kotlin
interface Check {
    val name: String
    fun check(request: CheckRequest): CheckResult
}

data class CheckRequest(
    val root: Path,
    val config: Config,
    val target: CheckTarget,
    val advised: (String) -> Boolean = { true }
)
```

- `root` is the root of the worktree that the check inspects.
- `config` is the repository configuration ([design/files.md](design/files.md#reading-of-the-configuration-file)).
- `target` is one of these kinds:
  - `Files(paths)` lists files relative to the root. An empty list means every file that the check covers, which is what
    the build and CI check.
  - `Commits(range)` names a revision range, such as `HEAD^!` after a commit, which `scan-commit-tests` scans.
- `advised` tells whether a note may advise a change of the file at a path. `check-changed-files` passes false for a
  file that did not change in the session.

`CheckResult` holds these lists:

- `issues` holds the findings, each printed as `path:line: [kind] message`, or as `path: [kind] message` when the rule
  concerns a whole file or a commit, where the kind names what the check found, such as `missing-status`;
- `failures` are reasons why the check could not run, such as a file that it could not read;
- `notes` do not block, such as the advice to enable the Git hooks.

`row` in `Check.kt` prints a failure or a note with its kind as well, such as `[advice] <message>` for the advice after
the findings of a kind.

The exit code is 0 when the target is clean, 1 when it has findings, and 2 when the check failed
([ADR 017](adr/017-commands-without-knowledge-of-the-clients.md)). A target with findings and failures gives 1. The
command line prints findings and failures on stderr and notes on stdout.

`Checks` in `cli/.../checks/Checks.kt` registers the two checks. Their implementations, `MarkdownCheck.kt` and
`CommentCheck.kt`, are in the same package, next to the files that they use
([`[markdown]`](consumers/check-markdown.md#markdown), [`[comments]`](consumers/check-comments.md#comments)).

### Check commands

```text
code-slop check-markdown [--root <dir>] [--config <file>] [<path>...]
code-slop check-comments [--root <dir>] [--config <file>] [<path>...]
```

Without `--root`, the root is the worktree that contains the working directory. A path argument names a file or a
folder. A folder stands for the files below it that Git lists, tracked or untracked but not ignored, and outside a Git
repository for every file below it (`util/PathArguments.kt`). A folder without such files leaves nothing to check, and a
command without paths checks the whole repository, outside Git the files on disk (`check/CheckedFiles.kt`). When
`exclude` leaves out every file of a path, a note names the path. `--help` after a command prints its usage on stdout
and exits with 0 before the command reads an option or its input, and `code-slop --help` prints the usage of all
commands.
