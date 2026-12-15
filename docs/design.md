# Design notes

These notes record the design decisions of code-slop and the interfaces between its parts. The requirements that
ADR 013 sets for consumers apply: Every repository that uses code-slop must get it through tools that it already has
(mise and Gradle on Java 25), and each check and the hook dispatcher must have exactly one implementation.

## Layers

The repository keeps the general rules apart from their implementations for languages, frameworks, and tools. A new
language, framework, mutation tool, or pattern then changes neither the general rules nor the core. Each layer has its
own place:

| Layer | Place | Content |
| --- | --- | --- |
| General rules | `plugins/code-slop/rules/<catalog>.toml` | One file per catalog: `tests`, `comments`, `commits`, `markdown`, `models`, and `review`, whose groups are the areas of the adversarial review. Each rule has a key, a title, a principle, a rationale, a detection class, a fix, an exemption, and references. A deterministic rule can list in `judgment` the cases that it leaves to a review. A general rule must not contain the name of a language, framework, or tool. |
| Profiles | `plugins/code-slop/profiles/<language>/<framework>/profile.toml` | How each rule appears in a framework, with a bad and a good example, the rules that do not apply with a reason, and the native tool that already checks a rule. `markers` and `[[build]]` select the test files that the profile applies to, `header` is the import that the examples need to match `markers`, and `names` lists other names of the framework besides its ID. `[diff]` gives the assertion and skip syntax of the framework and the build files of its tools, which `change-weakens-test` compares in a change. `[searches]` lists the text searches of the framework and `[doubles]` the expectations of its test doubles, which `repeats-production-text` reads. A profile with `kind = "comments"`, such as `profiles/<language>/comments/`, belongs to the comment check, and the scanner ignores it. |
| Language adapters | `cli/.../lang/<language>/` | `LanguageAdapter`: the language names, file name globs, and file extensions, the interpreters that a shebang names in a script without an extension, the test file patterns with an example path, the languages whose tests run its code (`testedThrough`), the syntax of comments and string literals, the declaration head of a named function, and the files that a file loads by path. A configuration file format, such as TOML, is a language too. |
| Detectors | `cli/.../tests/detectors/<language>/` | `Detector`: one rule for one profile, or for every language with the profile `*`. |
| Writing rules | `plugins/code-slop/rules/writing.toml`, `rules/ai-slop/`, and `cli/.../writing/` | The writing rules of code-slop, the generated copy of the ai-slop rules, and one `WritingDetector` per kind of detection, such as a word list (see below). |
| Checks | `cli/.../checks/` | `Check`: the checks for commit messages, Markdown files, comments, and program messages (see below). |
| Mutation adapters | `plugins/code-slop/mutation/<tool>/README.md` and `cli/.../mutation/<tool>/` | How to run the tool, and a parser that reads its report into the common model of mutants and killing tests. When the report does not list the killing tests of each mutant or every test, the parser states that the tests that do not kill any mutant are unknown. A `MutationMode` of an adapter adds a mode to `code-slop mutation`, such as `--targets` for PIT, which the command line runs without importing the adapter. |
| Skills | `plugins/code-slop/skills/` | The review skills, which read the general rules and look up the profiles and adapters that a repository needs. |

`Languages.of` in `cli/.../lang/LanguageAdapter.kt` is the only place that determines the language of a file. It tries
the file name globs first, such as `Dockerfile`, then the extension, and for a file without an extension the
interpreter that the shebang names, such as `#!/usr/bin/env bash` in `bin/deploy`. It reads the first line only for a
file that has neither an extension nor a known name, and the lookup by extension alone is private. The test scanner,
the checks, the writing report, the glossary, and the hook all use it, so a script without an extension counts as code
of its language everywhere.

`cli/...` stands for `cli/src/main/kotlin/de/seuhd/codeslop/cli`. The data files are in the plugin directory and not at
the repository root, because a client installs only that directory and a skill reads them relative to its own
directory. The maintainer accepted this layout on 2026-11-27. Below, `rules/`, `profiles/`, and `mutation/` mean these
directories in `plugins/code-slop/`. The jar holds the plugin directory under `code-slop/`, so the scanner and `vendor`
work without a checkout of this repository.

### Registries

Language adapters, detectors, mutation adapters, and writing detectors are services of `java.util.ServiceLoader`. Each
implementation must be a public class with a constructor without parameters, and it must be listed in the file of
`cli/src/main/resources/META-INF/services/` that is named after its interface:

- `de.seuhd.codeslop.cli.lang.LanguageAdapter`;
- `de.seuhd.codeslop.cli.tests.Detector`;
- `de.seuhd.codeslop.cli.mutation.MutationAdapter`;
- `de.seuhd.codeslop.cli.writing.WritingDetector`.

A new implementation is a class plus one line in that file, and no other code changes. `RegistryTest` fails when a
class is missing from its file. The consistency check (below) also fails for most missing classes, through the rules
and files that the class serves, but not for a detector of a heuristic rule.

### Consistency check

`code-slop catalog --check`, which `gradle check` runs as `catalogCheck`, enforces the separation of the layers:

- every detector, profile entry, and adapter names a rule key in `rules/`, every detector names a profile, and every
  reference ID names an entry in `rules/references.toml` or in its profile;
- every rule has the detection class `deterministic`, `heuristic`, or `judgment`, and a judgment rule has no detector;
- every deterministic rule of the test catalog has, in each test profile, a detector or an entry in
  `[[not-applicable]]` with a reason. For a rule that is checked by comparing a change (`checked-by = ["diff"]`, as for
  `change-weakens-test`), a `[diff]` table with assertions or skips also counts. A detector for `*` counts for every
  profile of its language, and so does a detector or an entry in a profile without markers, because such a profile
  applies to every test file of its language. A profile without markers also counts as covered when every other
  profile of its language covers the rule with its own detector or entry;
- every deterministic rule in the catalogs for comments, commits, Markdown, and models names in `checked-by` what
  checks it: a command-line check, `detekt:<rule>`, `models:<function or class>`, `test:<path>`, `profiles` for the
  native tool of each profile, or `check-text`, the check of session texts. Each entry must exist in the checkout. The
  vocabulary check skips this field and the word lists of the detector `deferrals`;
- every detector has an entry with a bad and a good example in its profile, and a detector for `*` has one in at least
  one profile. `ProfileExamplesTest` runs each example through the scanner as a test file at the example path of the
  language adapter, after the `header` of the profile, so that the scanner selects the profiles as it does in a
  repository. The bad example must give a finding of the detector, and the good example none;
- no field of a general rule, and no field of a group besides its key, names a language, a framework, or a tool. These
  names are the IDs and `names` of the language adapters, profiles, and mutation adapters, the native tools of the
  profiles, a list of tools without a profile, and the repositories in `[catalog] repositories` of the configuration.
  The references of a rule may name these repositories. A name matches in any case, with hyphens, dots, or spaces
  between its parts, and with a plural or version suffix. A name that is also an English word, such as `Go`, matches
  only in its exact spelling;
- no line of a catalog or a profile uses a word from the `[vocabulary.avoid]` of the repository (see Avoided words),
  except in `rules/writing.toml`, which lists the words that its rules detect;
- every rule in `rules/writing.toml` lists known kinds of text and gives a bad and a good example for each kind. Every
  rule except a judgment rule has a writing detector in the registry, and every writing detector serves a rule;
- the prose fields of the rules and groups in the catalogs pass the deterministic writing rules of the kind
  `instruction` when `[writing] kinds` of the repository includes it (`CatalogInstructions`);
- every rule key has 2 to 5 lowercase words with hyphens, and every group key 1 to 5, with one word only for a title
  of one word (ADR 015). A key names exactly one rule or group across all catalogs, differs from every ID in
  `rules/references.toml`, and does not contain a number word other than `one` or a common abbreviation of
  `define-abbreviations`. The words of a key do not give a finding of a deterministic writing rule for documents;
- every rule in `rules/tests.toml` and `rules/review.toml` has a group of its catalog in `group`, every group has a
  rule, and a rule in another catalog has no `group`. Every entry of a `blocking` list in `hooks/texts.toml` names a
  writing rule, and no file of the plugin or of `docs/catalog/` names a rule by an old ID, such as `I5`;
- `docs/catalog/*.md` holds exactly what `code-slop catalog --write-docs` generates from these files.

`ExtensionTest` adds a language, a profile, a detector, and a mutation adapter that exist only in the test, and shows
that they pass the check and the example test without a change to other code.

### Code from the branches `checkers` and `models`

The branches `checkers` and `models` are merged into this repository. The general rules for the checks from
`checkers` are in `rules/commits.toml`, `rules/markdown.toml`, and `rules/comments.toml`, in the format of
`rules/tests.toml`, and their implementations are in `cli/.../checks/`. `CommitFormat` reads `[commit]`: The subject
follows Conventional Commits by default, and `subject = "plain"` allows a plain subject without a type.
`CommitMessage` checks both forms with the same limits and the same body rules.

The comment check takes the comment syntax of a language from `LanguageAdapter.syntax`, also for the markers before an
exemption comment, and the language of a file from `Languages.of`. Language conventions, such as the KDoc tags, are in
`profiles/<language>/comments/profile.toml`. Every language that the comment check reads has an adapter in
`cli/.../lang/<language>/`, also a language without tests, such as jq and systemd unit files. Two flags of
`Syntax.CLike` change where a line comment starts and ends: `lineStartComments` starts one only at the start of a line,
as in a systemd unit, and `continuedComments` continues it on the next line after an odd number of backslashes, as in
jq. In a profile, `doc-lead` matches the lines, such as a function or a variable declaration, whose comment above
counts as a doc comment, and `function-lead` matches the start of a function. `FunctionBodies` finds the body of a
function by its braces, by a bracket of `body-brackets`, such as the `(` of a shell function that runs in a subshell,
or by the two characters of `body-delimiters`, such as `:` and `;` of a jq definition, skipping the bodies of the
definitions inside it. A comment in a body is therefore never a doc comment, also when it is above a function that the
body defines. In the shell, `function-lead` also finds a body that starts on a later line, and the body of a Bats test
counts as a function body as well. `contract-lead` names the declarations that form the contract of a library, which
is a file without a shebang outside the tests. `Contracts` reports each such declaration outside a function body that
has no doc comment right above it (`contract-has-doc-comment`). The configuration file formats have adapters and
comment profiles as well (see below).

A shell script can embed a program in another language: awk, perl, sed, or jq. `LanguageAdapter.programs` lists the
options through which the interpreter of a language takes its program (`ProgramArguments`). The shell lexer looks for
the program in the arguments after the first word of a command that names such an interpreter, also when another
command comes first, such as `with_timeout 5 perl -e '...'`. The program is either a word that consists of one string
without a command substitution (`'...'`, `"..."`, or `$'...'`), or the heredoc on the standard input of the command
when the program comes from stdin, as for `perl <<'EOF'` or `awk -f -`. A redirection and its target are not
arguments. `SourceFile.programs` returns each program as a source file of its language, with the script text outside
the program blanked, so the offsets and line numbers stay those of the script. `CommentExtractor` reads the comments of
each program with the comment profile of the program language. A comment in a program never documents the script: The
header of a program is not a doc comment, and `Contracts` reads only the script. The comment rules apply to the
programs in a file whose language `[comments] languages` names, and the writing rules apply to every comment. In perl
and sed, a `#` starts a comment only at the start of a line, because `$#array` and a pattern such as `s#a#b#` contain
one too. awk reads a regular expression between slashes as a string literal. `ShellCommands` skips the text of a
program, so no line of an awk or perl program counts as a shell command.

The shell sampler is in the jar (`ShellSampler`, `mutation --tool shell-sampler --run`).
`mutation/shell-sampler/mutation-run.sh` starts it through the runner `code-slop.sh`, with `CODE_SLOP_ROOT` set to its
repository argument, so that the runner reads the pin of that repository. The sampler creates the output directory. It
reads each file with the lexer of its language, so an operator changes only code. `ShellOperators` change shell code
outside strings, comments, and embedded programs, and `JqOperators` change a jq module and each jq program in a shell
script. An awk, perl, or sed program stays unchanged (`SamplerOperators`). `SamplerTests` picks the test files for a
file. A test file qualifies when a word of one of its commands ends with the path of the file or with its name and
extension, when it loads the file with a command of `ShellLanguage.LOADERS` (`load`, `source`, `.`, or
`bats_load_library`, read as the scanner reads them, also in a substitution, see [Test functions](#test-functions)), or
when it includes or imports the file as a jq module, also through other files. A word with a space outside its
expansions, such as a message, does not name a file. The path of a loading command runs the files that the scanner reads
for it and, by the name rule above, every file whose name with its extension ends that path, such as
`.github/scripts/release.sh` for `source "$SCRIPTS/release.sh"`. The sampler can therefore run a test for another file
of the same name, which costs time but does not change the results. The sampler runs each test file once without a
mutation, then each mutation in a worktree of `HEAD` in the report directory, with a timeout of three times the run time
of its test files plus 30 seconds. It writes `results.tsv`, `tests.tsv`, and the output of each run in the format that
`ShellSamplerAdapter` reads. `--targets --since <commit>` prints the shell scripts and jq modules outside the tests that
changed since the commit, and `--run --since` mutates them.

The guidance from `models` on TLA+, Alloy, statecharts, and class diagrams is in `rules/models.toml` and
`docs/models/`, and the JVM library is the subproject `models`. `docs/models/jvm.md`, which the README links, shows
how to connect a JVM application to its TLA+ and Alloy models through annotations or marker interfaces of the
application.

### Configuration file formats

The comment check reads configuration files in TOML (`toml`), YAML (`yaml`), XML (`xml`), Dockerfile (`dockerfile`),
the ShellCheck rc file (`shellcheckrc`), and newsyslog.conf (`newsyslog`), each with a language adapter and a comment
profile. The ID is the name of the format, or the name of its tool where the file name identifies the format, as for
`systemd`. `[comments] languages` names a format in the same way as a programming language. A format without
comments, such as JSON, has no adapter. `LanguageAdapter.fileNames` holds the globs for the files of a format
regardless of their extension, such as `Dockerfile`, `.shellcheckrc`, and `newsyslog.d/*.conf`, and `Languages.of`
tries them before the extensions.

Each profile defines which comments are doc comments, which `short-doc-comment` checks, and which are pointers. None
of the formats defines doc comments itself, so each profile follows the conventions of the tools for the format and
the comments in the consumer repositories on 2026-12-03:

| Format | Doc comment | Reason |
| --- | --- | --- |
| TOML | The comment at the start of a file, and a comment directly above a table or a key | A key is an assignment, and the description of its value is in a comment above it, as in a shell script. In seuhd-infra, pi-mattermost, pi-mail, and mattermost-plugins, the description of each table and key of `mise.toml` and `code-slop.toml` is in a comment above it, with a reference at the end. |
| YAML | The comment at the start of a file, and a comment directly above a key, also a key in a sequence entry, such as a workflow step | helm-docs reads a comment with `# --` above a key in `values.yaml` as the description of the key. In the consumer repositories, the description of a key of the workflows, Compose files, Spring settings, and `config/markdown/limits.yml` is in a comment above the key. |
| XML | The comment after the XML declaration and the document type, and a comment directly above an element | An element is a data entry, as a key is in TOML and YAML. In campus-coffee-consumption, the description of each element of `logback-spring.xml` is in a comment above it, and the description of the job in the property list of the seuhd-infra agent is in its first comment. |
| Dockerfile | The comment at the start of a file, after the parser directives, and a comment directly above `FROM` | An instruction is a build step, as a statement is a step of a script. A stage is the unit that `COPY --from` and `--target` refer to, so a comment above its `FROM` documents the stage, and a comment above any other instruction is in the body of a stage. In seuhd-infra, mattermost-plugins, and campus-coffee-consumption, the first comment of a Dockerfile shows what the image contains. |
| shellcheckrc, newsyslog.conf | The comment at the start of a file | The manual of the tool documents each key and field, as the systemd manual documents each unit setting, so a comment above a key or an entry repeats the manual or gives a reason. In seuhd-infra, the first comment of `.shellcheckrc` and of `mac/newsyslog.conf` shows what the file sets, and the last line of that comment in `mac/newsyslog.conf` lists the fields of an entry, as the macOS files do. |

Every other comment is a pointer, such as a comment after a value, a comment inside a multi-line TOML array, a comment
above a YAML sequence entry without a key, and a comment above a blank line. The version comment after the commit of a
pinned action, such as `# v7.0.1`, is a directive in the YAML profile, because Dependabot updates it together with the
commit, as in the workflows of campus-coffee-consumption.

YAML has its own lexer (`Syntax.Yaml`), as the shell does. In YAML, a quote opens a scalar only where a value starts,
so the apostrophe in `don't` stays text. A block scalar after `|` or `>` ends at the first line that is not indented
deeper than its key or its `-`, so a `#` in a workflow script is not a comment. The other formats use `Syntax.CLike`
with two more flags: `escapedComments` keeps `\#` in newsyslog.conf as text, and `heredocs` makes the body of a
Dockerfile heredoc a string, as Docker reads it. `doc-blocks` in a profile lets a block comment be a doc comment by its
position, which XML needs because its only comment form is a block. `prolog` names the lines that can come before the
comment at the start of a file, such as the XML declaration and the parser directives of a Dockerfile.

With `[writing] kinds = ["comment"]`, the writing rules read the comments in these formats in every repository, as
they read the comments in every language that code-slop reads. The comment rules apply only to the formats that
`[comments] languages` names. The copies in `.claude/code-slop/catalog/` stay out because `vendor` writes them, while
the configuration `.claude/code-slop/code-slop.toml` counts as a TOML file of the repository.

### Comment line length

`short-comment-lines` reads its maximum from `[comments] max-line-length`, as `short-doc-comment` reads
`max-doc-lines`. Without the key, it reports nothing, so a repository that does not set a maximum keeps its results. The
rule does not use `max_line_length` from `.editorconfig`, because every setting of a check belongs in the table of the
check, and `.editorconfig` would be a second place with its own globs and sections. It would also leave the maximum
unset where the rule is needed: On 2026-12-04, the `.editorconfig` files of coffee-kitty and campus-coffee-consumption
set a maximum only for Kotlin, whose lines ktlint already checks, and the other consumers set none. One maximum
applies to every language in `[comments] languages`.

The rule measures the whole line, including the indentation and any code before the comment, because a formatter
limits the whole line as well. It counts code points, as `[commit]` does by default, so a tab is one character. It does
not count the line end, so the carriage return of a Windows line end does not count either. The maximum applies to the
lines of a file and not to a kind of comment, so doc comments and pointers have the same maximum, and a line with
several comments, such as `call(/* force = */ true) // see the note`, gives one violation. `LongCommentLines`
therefore checks the lines of all comment groups in a file together. It looks up the text of a line by its line number
in `CommentGroup.textLines`, which the extractor sets. The index of a text line is not an offset from the first line,
because two doc comments on consecutive lines form one group, and the lines `/**` and `*/` of the second comment hold
no text. A comment in a program inside a string, such as an awk program in a shell script, is also a line of the
script. The program keeps the line numbers and offsets of the script, so the rule measures the line from its start in
the script, with the maximum of the script, in a file whose language `[comments] languages` names.

A line passes when no change to its comments can shorten it: a license notice, a directive, which the comment rules do
not treat as a comment, and a one-word comment. A directive passes even after code, because its tool reads it on the
line of the code, and moving it above the code changes what it applies to. Examples are `# zizmor: ignore[...]`,
`// eslint-disable-line`, and the version after the commit of a pinned action, which Dependabot reads and updates on
that line. The YAML profile declares that version a directive, so `LongCommentLines` does not handle it separately. A
one-word comment passes after code as well, because it is often a tool marker that the profiles cannot list in full,
such as `# v4` and `# tag=v4.2.3` after a pinned action, `/* @__PURE__ */` for a bundler, `# gitleaks:allow`, and
`// NOSONAR`, and its tool reads it on the line of the code. A link is the exception: It can move from after the code
to its own line above the code, so it passes only when no code precedes it. Any other comment after code can move as
well, so such a line fails when it exceeds the maximum.

The first line of a pointer to an external constraint holds the prefix, the link, and the first word of the reason,
which `comment-is-a-pointer` requires on one line. That line passes when it holds nothing more, as the pointer to the
bats manual in `tests/nas-cert-check.bats` of seuhd-infra does. `CommentRules.externalPointerStart` decides for both
rules which line starts such a pointer: the first text line of a comment that is not a doc comment, where `pointers`
includes `external`. `CommentRules.holdsOnlyLinkAndWord` decides whether that line holds only the prefix of the
repository, the link, and one word. A later line with the prefix in the same comment does not start a pointer, and
wrapping shortens it. An exemption comment exempts a line that must stay long, such as a table in a comment.

With a maximum of 120 characters, the rule finds the four catalog comments that pull request #61 wrapped, and on
2026-12-04 it found two comments in the workflows of code-slop. In the languages that each consumer lists in
`[comments] languages`, it found 2 lines in seuhd-infra, 15 in pi-mattermost, 200 in pi-mail (98 of them after test
code), and 12 in mattermost-plugins. On 2026-12-05, the version of the rule that checks each line once by its line
number found the same lines in the six consumers at 120 characters. None of them has a long line with several
comments, with a Windows line end, in the second of two doc comments on consecutive lines, with the prefix of an
external pointer on a later line of its comment, or with a directive, a link, or an external pointer after code. At 80
characters, the rule found one more line, the link after `management:` in `application.yaml` of
campus-coffee-consumption. The 19 version comments after the commits of pinned actions in campus-coffee-consumption
and coffee-kitty, and the two `zizmor: ignore` directives after `workflow_run:` in campus-coffee-consumption, pass as
directives. `cli/src/test/resources/variants/comment-lines/` and `directives-after-code/` hold such lines.

## Version of code-slop in a repository

A repository should pin one version in one place: the tool `http:code-slop-cli` in its `mise.toml`, with the URL and
the checksum of the release jar, as `README.md` shows. Everything else reads the version from there:

- The hook launcher runs the jar in `mise where http:code-slop-cli`, and `vendor --check` fails when the vendored
  files come from another version.
- A Gradle build reads the version from `mise.toml` in `settings.gradle.kts`, declares the library `code-slop-models`
  in its own version catalog, and resolves both jars from an Ivy repository with the release download URL as its
  pattern. Gradle reads the file itself instead of calling mise, so the build also works in an IDE that starts Gradle
  without mise on the `PATH`. Dependency verification checks the checksum of the library in
  `gradle/verification-metadata.xml`.

```kotlin
val pin = Regex("""^["']http:code-slop-cli["']\s*=\s*\{.*?\bversion\s*=\s*["']([^"']+)["']""")
val codeSlopVersion =
    file("mise.toml").readLines().firstNotNullOfOrNull { pin.find(it)?.groupValues?.get(1) }
        ?: error("mise.toml pins no version of http:code-slop-cli")

dependencyResolutionManagement {
    repositories {
        exclusiveContent {
            forRepository {
                ivy {
                    url = uri("https://github.com/se-uhd/code-slop-skill/releases/download")
                    patternLayout { artifact("[revision]/[artifact]-[revision](-[classifier]).[ext]") }
                    metadataSources { artifact() }
                }
            }
            filter { includeGroup("de.seuhd.codeslop") }
        }
    }
    versionCatalogs {
        create("codeSlop") {
            library("models", "de.seuhd.codeslop", "code-slop-models").version(codeSlopVersion)
            library("cli", "de.seuhd.codeslop", "code-slop-cli").version(codeSlopVersion)
        }
    }
}
```

A build task then runs `codeSlop.cli` with `JavaExec` under its old name, such as `markdownLimits`, and a subproject
depends on `codeSlop.models`. The regular expression `pin` accepts both TOML quote styles and the keys in any order. It
reads only an inline table in `mise.toml`. The runner and `vendor --check` also read the other mise configuration files
and a table `[tools."http:code-slop-cli"]` (consumers.md), so a repository that pins the version in such a place must
adapt the expression. A repository that needs only the library and makes the models optional should read the pin only
when it includes the subproject, as `models/README.md` shows, so that a build without the models does not depend on how
the pin is spelled.

The pattern of the Ivy repository contains the classifier, so IntelliJ, when it looks for a sources jar, requests a file
that the release does not have. Without the classifier, the request would return the jar under the name of the sources
jar, which fails dependency verification. On 2026-11-27, a consumer with a local Ivy repository in the same layout
resolved the jar this way, and mise installed it as `code-slop-cli-<version>.jar`, the name that the launcher looks for.
`gradle localRelease` writes such a repository with the three jars to `build/release`, and a consumer passes it as
`-PcodeSlopReleases=file://...`. The redirect of the GitHub download URL is untested until the first release. The jars
are reproducible, so a build of a release commit has the checksum of the release asset.

`vendor` writes the skills to `.claude/skills/` for Claude Code and to `.agents/skills/` for Codex and pi
(`[vendor] skills-dir`, a path or a list of paths). It writes one copy of the catalogs, its manifest `vendor.tsv`
(`[vendor] manifest`, default `.claude/code-slop/vendor.tsv`), and optionally the configuration `code-slop.toml` to
`.claude/code-slop/`, so none of these files is in the repository root. `[vendor]` also sets `skills` (default
`review-tests` and `review-tests-diff`), `catalog` (the parts `rules`, `profiles`, and `mutation`), `languages` (for the
profiles and the mutation tools), `launcher`, `runner`, `pi-extension`, and `registrations`. An empty path leaves the
file out. `vendor` refuses `runner = ""` in every layout, since the launcher, the `pre-push` hook, the skills, and
`mutation-run.sh` of the shell sampler run the runner. The runner stays next to the launcher, where the launcher looks
for it, and `vendor` writes the launcher path into the pi extension and into the snippets of `vendor --check`.

Each skill copy refers to the shared catalog and to the runner by their paths relative to the skill directory, such as
`<skill-dir>/../../../.claude/code-slop/catalog/` and `<skill-dir>/../../../.claude/hooks/code-slop.sh` in
`.agents/skills/` (`Layout.skillText`). The copy of `mutation-run.sh` gets the path of the runner relative to its own
directory, such as `$(dirname "$0")/../../../../hooks/code-slop.sh` for the default runner (`Layout.catalogText`). When
the longer path pushes a line of a paragraph or a list item in a copy past the 120 characters of the plugin, `vendor`
wraps that paragraph or item again, so the copy keeps the line limit of the plugin. Claude Code reads only
`.claude/skills/`, and pi 1.6.1 and Codex 0.172 read `.agents/skills/` but not `.claude/skills/`, as
`codex debug prompt-input` and the pi resolver showed on 2026-11-29. No client therefore sees two copies of a skill.
`review-comments` and `review-writing` hold the steps of their scratch copy themselves, so each of them works without
`review-tests`. `review-tests-diff` reads the files of `review-tests` when it runs, and `adversarial-review-diff` those
of `adversarial-review`, so `vendor` refuses a `skills` list that names a diff skill without the other skill of its pair
(`Layout.READS`). `SkillPathsTest` checks that this table holds every skill that names a file of another skill.

The launcher, the `pre-push` hook, the skills, and `mutation-run.sh` run the jar through the runner, which finds Java 17
or later and, in the mise data directory, the jar that the mise configuration pins. Each of them therefore needs the
runner. `vendor` does not rewrite `.claude/settings.json` and `.codex/hooks.json`, so `vendor --check` compares these
files, for the agents in `registrations`, with the templates of the plugin. Each event group must reach at least the
tools of the corresponding template group, and a matcher `*`, an empty matcher, or a missing matcher reaches every tool.
Each group that `vendor --check` requires must also run the command of the template. Before a shell command or an edit
tool, that command asks the user, or refuses the call in Codex, when the checked-out tree lacks the launcher and the
guard ran in the repository ([Push guard](#push-guard)). In the other groups, it exits 0 without output when the tree
lacks the launcher, so that the client does not show a hook error on a branch from before code-slop. `vendor --check`
names each group with another command, together with the group of the template. `vendor` notes each registration that
these files lack with the lines that `vendor --check` reports, so that the update of a consumer shows the matchers to
add before CI fails. Next to the launcher and the runner, `vendor` writes a `.gitattributes` that keeps their LF line
endings. Git for Windows checks out files with CRLF by default, and `sh` fails on CRLF with exit code 2, which Codex
reads as a block.

The package `vendored` holds the layout of the copies, their texts for given languages, the manifest, and the copies
in a given state (`VendoredTexts`). It reads neither test files nor hooks, so `Scanner` and `Weakening` get the copies
without the command `vendor`, which reads the languages of the test files in the repository and the repository's own
`pre-push` hook.

`vendor` writes and deletes only the paths that it manages: the launcher, the runner, their `.gitattributes`, the pi
extension, the directory of each plugin skill, `.claude/code-slop/catalog/`, and a `pre-push` or `code-slop-pre-push`
hook in any directory (see [The pre-push hook](#the-pre-push-hook) below). It deletes a file from the previous
manifest only when the file still has the hash that the manifest records. It refuses a manifest line outside these
paths, and it replaces a file that it did not write only with `--force`. `vendor --check` also lists the vendored
directories, so it fails on an added file as well as on an edited, deleted, or renamed one, on a launcher without the
executable bit, and on a manifest from another version. It reports one violation per copy, plus each violation in the
mise configuration, such as a pin of another version and a missing `postinstall`. The manifest records the languages
that `vendor` chose, and the check compares the profiles and mutation tools of these languages, so its result does not
depend on Git. Without `languages` in the configuration, it also names each language of the test files that has
neither profiles nor mutation tools in the copy. [consumers.md](consumers.md) shows the step in the CI of a consumer.

## Skill reports

Each review skill writes its report to `build/code-slop/<name>.md` below the root, or to a path that the user names.
Before the first write, it creates the folder with a `.gitignore` that contains `*`. Git then ignores every file in the
folder, including the `.gitignore`, also in a repository that does not ignore `build/`, as seuhd-infra,
mattermost-plugins, and pi-mail did not on 2026-12-03. The code-slop checks read only the files that Git lists or would
list, so neither `check-markdown` nor the hook after an edit checks a report, and the `.gitignore` of the consumer
stays unchanged. In seuhd-infra, `check-markdown` reported one `markdown-file-has-limits` violation per report before
this change and none after it. `SkillReportsTest` runs the command that all skills share in such a repository, and
passes the edit of a report to the hook with the events of Claude Code, Codex, and pi.

## Paths in configuration files and manifests

Every path in a configuration or a manifest goes through `RepositoryPaths` before code-slop reads, writes, or deletes
the file. These are the paths in `[vendor]` and in the manifest, the baseline of `scan-tests`, the limits file and the
rule index of `check-markdown`, the ADR directory of `check-comments`, and the configuration file itself, so every
command refuses a configuration that links out of the repository. The hook reads the configuration of HEAD instead and
follows a committed link only to a file in the same commit. `Config.committed` and the hooks read a committed
configuration with one reader, `Config.committedTexts`, which lists the configuration files of the commit with one
`git ls-tree` and reads each blob with `git cat-file`. The hooks run these Git calls with `GIT_NO_LAZY_FETCH=1` for the
configurations of the push guard: the configuration of HEAD at the prompt, which also gives the baseline of the turn,
the configurations of the upstream commit and of the default branches (`ReviewRequirement`), and the reads of the push
watch and the reminder. These reads take only the objects in the clone, and for them, a file that Git cannot read or
that is not TOML counts as one that requires review records ([Push guard](#push-guard)). The baseline guard of the test
scan after an edit, after a commit, and at Stop (`BaselineGuard.at` and `BaselineGuard.check`), the note of the Stop
hook on a changed configuration (`StopHook.uncommitted`), and the commands of the CLI read a committed configuration
with the default reader, so in a partial clone that lacks its blob, Git fetches it. `RepositoryPaths` refuses an
absolute path, an empty, `.`, or `..` segment, and a symbolic link that leads out of the root. `vendor` also refuses a
symbolic link inside the root, because a write through it would change a file that `vendor` does not manage. The scan
does not read a file through a symbolic link that leads out of the root (`ScanContext.read`, `RepositoryPaths.inside`).
`check-markdown --fix` does not write a file that Git ignores, and it replaces a file through a temporary file and an
atomic move, as `vendor` and the baseline code do.

## Thresholds after a merge

The coverage minimums and the PIT thresholds come from Coffee Kitty and campus (ADR 011), and the CPD limit is measured
on the code of `main` (ADR 007). After a merge, the values must be measured again and the new values must go into
ADR 011. A threshold must not be lowered.

CI runs PIT once a week in parallel jobs over groups of packages, each with the thresholds of `gradle.properties`, and
the last `cli` job takes every package that the other jobs leave out (ADR 011). A run on `main` keeps the report of
each job in the cache of `main`, and the next run splits the classes of each job into shards by the costs in that
report. Before its pull request, a change runs PIT over the mutants on its changed lines with `scripts/pit-lines.sh`
and the filter of the subproject `pit-lines`, and it must reach the same thresholds there (ADR 021,
`docs/mutation-testing.md`).

## Check interface

The checks for commit messages (`check-commit`), Markdown files (`check-markdown`), comments (`check-comments`), and
program messages (`check-messages`) implement the interface `Check` in
`cli/src/main/kotlin/de/seuhd/codeslop/cli/check/Check.kt`. The command line runs each check as a subcommand of the
same name, and the hook dispatcher calls it after a tool call of an agent.

```kotlin
interface Check {
    val name: String
    fun check(request: CheckRequest): CheckResult
}

data class CheckRequest(val root: Path, val config: Config, val target: CheckTarget)
```

- `root` is the root of the worktree that the check inspects.
- `config` is the repository configuration (see below).
- `target` is one of these kinds:
  - `Files(paths)` lists files relative to the root. An empty list means every file that the check covers, which is
    what the build and CI check.
  - `Commits(range)` names a revision range, such as `HEAD^!` after a commit or `origin/main..HEAD` in CI.
  - `MessageFile(path)` is the message file that the Git hook `commit-msg` receives.

`CheckResult` holds these lists:

- `violations` are rule violations, each printed as `path:line: message`, or as `path: message` when the rule concerns
  a whole file or a commit;
- `failures` are reasons why the check could not run, such as a file that it could not read;
- `notes` do not block and go to the agent as additional context, such as the advice to enable the Git hooks.

The exit codes follow the hooks of Claude Code, which the hooks of the four repositories in ADR 001 already used: 0
when the target is clean, 2 when it has violations, which blocks the agent, and 1 when the check failed. The command
line prints violations and failures on stderr and notes on stdout.

`Checks` in `cli/.../checks/Checks.kt` registers the four checks. Their implementations, `CommitCheck.kt`,
`MarkdownCheck.kt`, `CommentCheck.kt`, and `MessageCheck.kt`, are in the same package, next to the files that they
use.

### Check commands

```text
code-slop check-commit   [--root <dir>] [--config <file>] (--range <range> | --message-file <file>)
code-slop check-markdown [--root <dir>] [--config <file>] [--fix] [--only rule-index] [<path>...]
code-slop check-comments [--root <dir>] [--config <file>] [--drafts] [<path>...]
code-slop check-messages [--root <dir>] [--config <file>] [<path>...]
```

Without `--root`, the root is the worktree that contains the working directory. A path argument names a file or a
folder. A folder stands for the files below it that Git lists, tracked or untracked but not ignored, and outside a Git
repository for every file below it (`util/PathArguments.kt`). A folder without such files leaves nothing to check, and
a command without paths checks the whole repository. `--help` after a command prints its usage on stdout and exits
with 0 before the command reads an option or its input, and `code-slop --help` prints the usage of all commands.

## Repository configuration

A repository configures code-slop in `code-slop.toml` at its root. The command line also looks for `.code-slop.toml`,
`config/code-slop.toml`, and `.claude/code-slop/code-slop.toml`, in this order, so a repository can keep the file with
its other configuration or out of sight. A repository must have at most one of these files. `Config.load` reads it,
and a second file is an error in every command (exit code 1), so that no file can override the configuration in
another place. Without a file, every check uses its defaults. The hooks read the file from a commit, the first one in
this order when a commit contains two, and the baseline guard reports the second file as a `change-weakens-test`
violation.

The file is TOML. `config/Toml.kt` reads the subset that a configuration needs, which is everything except dates and
times, because the jar has no dependency besides the Kotlin standard library. Each check reads its own table, such as
`[commit]`, `[markdown]`, `[comments]`, or `[tests]`, with `config.table("markdown")` or with a dotted key such as
`config.int("markdown.line-length")`. The typed getters `string`, `int`, `bool`, `strings`, `table`, and `tables`
throw a `ConfigException` when the value has another type. The exception names the key with its table and the value,
such as `[comments] max-line-length is "120", which is no integer.`, so a value of the wrong type cannot turn a setting
off. `value` does the same for a part of a dotted key that is not a table. The command line reports the exception with
exit code 1, as it does for two configuration files. A key that accepts two types, such as `max-sentence-words` in
`[writing]` or `skills-dir` in `[vendor]`, is read with `value` first and then with the getter for its type.
`Loosening` reads the configuration of a base revision with `Config.lenient`, whose getters return null for a value of
another type, as all getters did before this check. The comparison then treats such a base value as absent and still
works when the working tree corrects the value.

### Avoided words

`[vocabulary.avoid]` is the one list of words and phrases that the prose of a repository avoids, each with the text to
use instead, and `check/AvoidedWords.kt` is the only matcher for it. A word or a phrase matches as a whole word in any
case, the words of a phrase match across any space or hyphen, and a zero-width character does not hide a word. `find`
returns the matches in a line in order and leaves out a word inside a longer phrase that the line also contains.
`findAt` returns their positions, so the writing rules can match a phrase across the lines of a paragraph. Code spans,
link targets, and URLs are not prose. These checks apply the list:

- `check-markdown`, to every line of a Markdown file outside the front matter and outside fenced or indented code
  blocks (`no-avoided-words-in-markdown`), also without a limits file. `checks/markdown/MarkdownExemptions.kt` reads
  the exemption comments of a file from HTML comments outside the code blocks. The glossary that
  `[vocabulary] glossary` names defines the words in its table of vocabulary to avoid, so
  `no-avoided-words-in-markdown` allows these words in the glossary itself.
- `check-comments`, to each comment line, except tool directives and code inside a comment
  (`no-avoided-words-in-comments`), with the exemption comments that `checks/comments/CommentExemptions.kt` reads. An
  exemption comment covers its own line after code, the rest of its comment, or, at the end of its comment, the
  comment or the declaration right below it without the body. `[comments] rules = ["no-avoided-words-in-comments"]`
  applies the list without the other comment rules.
- `catalog --check`, to every line of the catalogs and profiles of this repository, without exemptions, except
  `rules/writing.toml`, which lists the words that its rules detect.
- `no-avoided-words-in-messages` in `rules/writing.toml`, to commit messages, program messages, and session texts.

`ExemptionComment` parses every exemption, so the form that `[exemptions] after` sets applies to the avoided words as
well, and no other key exempts a file or a line. `AvoidedWords.forRepository(config, root)` adds the glossary rows that
avoid a word in every sense, and the checks of the repository take their words from it. Any further check, such as one
for program messages, must take an `AvoidedWords` from it, call `find` on each line of its text, and skip the lines
that an exemption comment covers.

## Test scanner

`code-slop scan-tests [<path>...]` scans the given test files and the test files in the given folders, or every test
file in the repository, and prints each error as `path:line: [key] message`. A detector runs on a test file when the
profile of the detector applies to the file and the file is in the language of that profile. The exit codes are those
of the checks.

The scanner reads test files in Kotlin, Go, TypeScript and JavaScript, Swift, shell, and Python. Each test file gets
the rules for every language (`repeats-production-text`, `compares-incidental-prose`, and
`tests-copied-production-function`) and the rules of the profiles that apply to it. Python has no profile yet, so
Python tests get only the rules for every language, which read the `assert` statement, docstrings, and indented blocks
of Python. The Bats profile applies to a file with `@test` or with a `bats` shebang, so a shunit2 test, such as
`files_test.sh`, also gets only the rules for every language. The scanner does not read Lua tests, because the Lua
adapter sets `scanned` to false. No profile covers busted, the Lua test framework, so `repeats-production-text`
cannot read its assertions, and `tests-copied-production-function` cannot find the `end` of a Lua function. A scan of
Lua tests would apply `repeats-production-text` to only some of their assertions. [Test scanner
limits](#test-scanner-limits) lists the frameworks without a profile.

A support file of the tests (support file) is a file that the tests use and that does not hold a test, such as a stub
script that a test puts on its path or a file that a test loads. The scanner treats a script without an extension in a
test directory, such as a stub in `tests/nas-acme/`, as a support file when its shebang names the interpreter of a
language that the scanner reads (`TestFiles.supportOf`). On such a stub, it runs only the detectors that read stubs
(`SupportDetector`), with the profiles of the stub language regardless of their markers. These are
`double-reads-arguments-by-position` for Bats and Node.js, which also finds `args.slice(4)`, and
`double-discards-needed-data` for Node.js, which finds a parameter with a leading underscore in a member of a fake class
that implements an interface of the production code.

The scanner also reads each file that a test loads, directly or through another loaded file, when the file is in the
language of the test file and is not a test, production code, a generated file, a file that a glob of `[tests] exclude`
matches, or a vendored copy (GLOSSARY, `SupportFiles`, `TestFiles.isExcluded`, `VendoredTexts.isCopy`). A vendored copy
is a file at a path that `vendor` writes under the layout, such as `.claude/hooks/code-slop-hook.sh`, whatever its
bytes. It is code of code-slop and does not hold test functions, and `vendor --check` reports an edited copy. A line of
the manifest does not make a path a copy. A `[vendor]` table that `vendor` refuses, such as one with a value of the
wrong type or an absolute `skills-dir`, does not make any file a copy (`VendoredTexts.of`), so the scan still reads
every file. The functions of an excluded file still count as checks of the tests that load it.

Examples of loaded files are the fake `test/launcher/fake-tmux.ts` that a TypeScript test imports by a relative path,
and `tests/helper.bash` for `load helper` in Bats ([Test functions](#test-functions)). The code of a loaded file runs
in the tests, so the scanner reads it with the detectors and settings of the test files that load it
(`TestFunctions.loaders`). For example, `ignored-check-status` reads `[tests.bats.bash-files]` for each of these tests,
and the oldest Bash decides. A helper that compares the output with itself, or a bare `skip` in a helper, gives a
finding, as in a test file. `fixed-sleep` and `uncontrolled-clock-or-locale` read neither stubs nor loaded files,
because a stub or a fake sleeps or reads the clock to stand in for a slow command, a hang, or a service that the test
needs. A command that names a loaded file, such as `scan-tests tests/helper.bash`, scans it, the hooks scan it after an
edit, and `--list` prints it.

The Bats detectors find these forms of an exit status that a test does not check:

- `ignored-check-status`: `! cmd` that does not end the test or the function, which bats ignores, and `local`,
  `export`, `readonly`, `declare`, or `typeset` with a command substitution in a value, such as `local out=$(render)`,
  which returns the status of the declaration instead. ShellCheck reports these forms as SC2314, SC2315, SC2251, and
  SC2155, and the profile names ShellCheck as the native tool. A command that ends a clause of a `case` statement,
  before `;;`, `;&`, `;;&`, or `esac`, ends the test or the function when only later clauses of the statement follow
  it. An example is `print) [[ -e $BATS_TEST_TMPDIR/loaded ]] ;;` in the `launchctl` stand-in of seuhd-infra, which
  the Bash 3.2 of macOS runs and which returns its status to its caller.
- `swallowed-failure`: a check followed by `|| true`, `|| :`, or `|| return 0` in a test. A check is `[`, `[[`, `((`,
  `test`, `grep -q`, or a bats-assert assertion. A cleanup, such as `kill "$pid" || true`, and a guard in a function,
  such as `[[ -n $x ]] || return 0` in `teardown`, stay allowed.
- `broad-expected-failure`: `run ! grep` and `! grep` as the last command, which also pass when grep fails with the
  error status 2, while `run -1 grep` passes only when nothing matches.
- `proof-by-absent-log-line`, a candidate: `[[ $output != *"<text>"* ]]` where the production code spells out the text
  with at least three words.

`JqCalls` reads the jq calls in a shell file from `ShellCommands.all`, which reads a command across continuation lines
and across quotes and command substitutions that span lines, and then the commands inside its substitutions, down to 200
nested substitutions. The filter of a call is its first argument that is not an option, the value of an option such as
`--argjson` or `-L`, or a redirection. Options after the filter count as well, as jq reads them. A filter in single
quotes, in double quotes without an expansion, or without quotes is a jq program (`JqProgram`) at its offset in the
shell file. A filter from `-f` and a filter with an expansion are not. `JqModules` links a test to the functions of the
production jq modules that its calls run. A module that a filter loads with `include` or `import` is `NAME.jq` or
`NAME/NAME.jq` in a `-L` directory, which is read like a path of `source` ([Test functions](#test-functions)), or in any
directory when the call has no `-L`. A name in the filter that the module defines is a call into the module, and so is
`alias::name` after `import`. `always-passing-test` and `expected-from-code-under-test` read the jq calls:

- `always-passing-test`: a call with `-e` or `--exit-status` and without `!` before it, whose last output compares an
  expression with itself by `==`, `<=`, or `>=`, such as `jq -e -n '"x" as $x | $x == $x'`. The last output is the last
  stage of the filter after `|` and `,` outside brackets, `if ... end`, and definitions. A comparison in an operand of
  `and`, `or`, `//`, or an assignment does not count, and neither does an expression with `input`, `inputs`, or `now`.
- `expected-from-code-under-test`, a candidate: the expected value of a check runs a function of a production module,
  such as `[ "$output" = "$(jq -L lib 'include "report"; summary' in.json)" ]`. The expected value is the right operand
  of a comparison in `[`, `[[`, or `test`, the second argument of `assert_equal`, and each argument of any other check,
  such as `assert_output` or the pattern of `grep`, as for the boundary values below (`CheckOperands`). A reviewer has
  to decide whether the module is the code under test. In seuhd-infra at 1181d5c, the five calls of `lib/mac-report.jq`
  in `tests/mac-agent.bats` compute the actual value, and the scanner reports none of them.

The Bats detector of `boundary-from-production-constant` finds a read of a limit constant from a production script
that the test sources (`BatsBoundaryConstant`). The scripts are the production scripts that the test file loads,
directly or through a loaded test file such as `tests/helper.bash` ([Test functions](#test-functions)). In the path
after `source` or `.`, a leading expansion other than the directory of the test or of the sourcing file stands for any
folders, and each later expansion for any name ([Test functions](#test-functions)). So `"$SOURCE_DIR/mac/$1"` matches
each script in a directory `mac`, also `mac/.agent.sh`, and `"$1"` matches every production script, since no
production script is in a folder with a leading dot. A constant is a name that such a script assigns a number at the
start of a line, also after `readonly`, `export`, or `declare -r`. A read is an expansion in code or in double quotes,
such as `"$BREW_SECONDS 501 "`, or a name in `$((...))` or `((...))`. After the test or function assigns the name
itself, a read gets the value that the test set, such as `LOCK_SECONDS=1` before `$((LOCK_SECONDS + 1))`, and does not
count. A line gives one finding with all the names that it reads.

In every language, `boundary-from-production-constant` reports a constant read only where the read supplies a boundary
value (`BoundaryValues`, and `ShellBoundaries` for Bats), so that every finding marks a check that still passes when
the constant has a wrong value:

- An arithmetic operand is a boundary value, such as `MAX_TITLE + 1` or a name in `$((...))`, and so is a value that a
  check compares, such as `assert.equal(slept(), WATCH_FOR_MS)` or `"$BREW_SECONDS 501 "*` in `[[ ]]`.
- An argument of a call inside the expected value of a check is not a boundary value, because the call builds that
  value and the constant only fills in its text, such as `"$(say timed_out "$RECEIVER" "$SEND_SECONDS")"` on the right
  of `==`. The expected value is the argument of a matcher after `expect(...)` or `assertThat(...)`, the first argument
  of a Kotlin assertion function such as `assertEquals`, the second argument of a Node.js assertion function such as
  `assert.equal`, the right operand of a comparison in `[`, `[[`, or `test`, the second argument of `assert_equal`,
  and the arguments of the other shell checks, such as the pattern of `grep`.
- An action is a call that forms a statement of its own and whose value the test discards, such as
  `mock.timers.tick(BATCH_MS)` or `advance_clock "$CACHE_SECONDS"`. An argument of an action is a boundary value only
  when a check in the same block follows the action before the next constant read, or when that check holds the next
  read. Otherwise the constant only moves the code under test into a state, and the test does not check a value that
  the constant sets. A command whose output goes into a pipe or a redirection is not an action.
- An argument of a call whose value the test uses is a boundary value, such as `"x".repeat(MAX_FIELD_BYTES)`, and so is
  a read in a command substitution that computes an argument of an action.

The scanner skips the files that Git ignores. It also skips the generated files and third-party code that a language
adapter declares as globs relative to the root: `build/**` and `.gradle` for Kotlin, `vendor/**` for Go, `.build/**`
for Swift, `node_modules`, `dist/**`, `*.d.ts`, and `*.min.js` for TypeScript, and the vendored and installed Python
packages, such as `_vendor`, `site-packages`, `.venv`, and `.tox`. A directory named `build` or `vendor` deeper in the
tree, such as a Go package, holds sources and is scanned. The scanner also skips a test file that marks itself as
generated, with the Go comment `Code generated ... DO NOT EDIT.` before its code or with `@generated` in a comment in
its first ten lines, since nobody can fix a finding there (`hasGeneratedHeader`). Outside a Git working tree, or
without Git, the scanner walks the files on disk without the generated ones and reports this. A root that does not exist
is a failure.

The scanner reads a test file as UTF-8 and replaces each byte that is not valid UTF-8 with the replacement character.
The lexer of the file language blanks the comments and the text of string literals, so the detectors match only code.
The code of a template interpolation stays code, such as `Thread.sleep(100)` in `"${Thread.sleep(100)}"` or `"$name"`
in Kotlin, `` `${...}` `` in TypeScript, `"\(...)"` in Swift, the replacement fields `{...}` of a Python f-string or
t-string, and `$(...)` and `` `...` `` in double quotes and in the body of a heredoc with an unquoted delimiter, such
as `<<EOF`. Each literal part of the template is a string literal. In a Kotlin string with an interpolation prefix,
such as `$$"$x $${y}"`, only a run of as many dollars as the prefix has interpolates. An expansion of a variable in a
shell string, such as `"${x:-y}"`, stays text. In a Python replacement field, the code ends at a conversion such as
`!r`, at the `=` of the debug form, or at the `:` of a format spec, which is text except for its nested fields, and
`{{` and `}}` are text. A Python string prefix, such as `rf`, opens a string only where a word starts. The body of a
heredoc ends at the line that is its delimiter, after the leading tabs for `<<-`, and it is a string token even
without substitutions.

In a shell `case` statement, a pattern starts after `in` or after the `;;`, `;&`, or `;;&` that ends the previous
clause, with an optional `(`, and ends at the `)` outside brackets on its line, such as `'print system' | -x)`. The
lexer keeps the patterns and blanks their brackets, which are not code brackets. It reads `case` and `esac` only where
a command starts. A command starts after each pattern, for the `ShellCommands` of the detectors and for
`check-messages`, and no command starts inside a pattern. The text of a program in another language inside a string or
a heredoc, such as the program of `awk '...'`, is a string literal, and none of its lines is a shell command. The scan
skips a test file that is a symbolic link and prints a note, and a full scan skips a test file that Git lists but the
working tree no longer has. A test file that the scan cannot read, such as one over 2 MB, is a failure, and the hooks
block on it. When the detectors of two profiles of a file, such as Vitest and `node:test`, find the same rule on a
line, the rule gives one finding for that line.

The detectors and `check-messages` read the calls in a file as chains of names (`Call.of`), such as
`assertThat(x).isEqualTo(y)`, and the imports resolve the first name of a chain. A reserved word of the language does
not start a chain. A chain can start at `this` or `super`, such as `this.notices.includes(text)` in a method of a
fake, and the call name keeps the word, so an import of the same name, such as `sleep`, does not resolve a method of
the object. `this(...)` and `super(...)` call a constructor, and neither the detectors nor the message check treat
them as calls. A Kotlin scope function on the object, such as `this.run { }`, keeps the scope of the surrounding code
for `boundary-from-production-constant`.

- A comment `code-slop: allow <key>[,<key>...] <reason>` after code covers its own line. On a line of its own, it
  covers the statement after the comment with the blocks that the statement opens, such as an `if` with its whole
  condition, its block, and an `else` after its closing brace. The statement ends at `;`, at an unmatched bracket, or
  at a line break outside brackets that no operator continues, such as `||` at the end of the line. In Go, a `;` in the
  head of an `if`, `for`, `switch`, or `select` belongs to the head. In Python, a statement that ends with `:` also
  covers the lines that are indented deeper. Above a class or a `describe` block, the comment covers only the head,
  since the tests inside need their own exemptions. `code-slop: allow-file <key> <reason>` covers the file. The reason
  needs at least two words. An unknown key, and an exemption for a rule that the scan checks in the file but that does
  not cover a finding, are errors of their own (`exemption-comment`). `check-comments` applies the exemption of a class
  to its body. The exemption comment must start the text of its comment line, or follow a pattern of
  `[exemptions] after`, such as `'ADR-\d{3} '`, in a repository whose comment rules allow only some forms of comment.
  `ExemptionComment` parses it for the scanner, `check-comments`, `check-messages`, `check-markdown`, and the writing
  checks.
- An exemption comment without code before it can continue on the next lines of its comment, up to three lines in
  total, so that it fits the line limit of its file. Line comments on consecutive lines without code before them form
  one comment. The keys are on the first line, and the reason is the text after them on all lines, so the reason can
  start on the second line. The exemption comment ends at an empty comment line, at a line with another code-slop
  directive, or at the end of the comment. Its errors name its first line.
- The baseline `code-slop-baseline.tsv` (`[tests] baseline` sets another path, such as `.claude/code-slop/baseline.tsv`)
  holds the number of errors per rule and file that the repository tolerates. Each line is one entry with the rule,
  the file, and the count, separated by tabs. A scan fails when a file has more errors than its count, and a full scan
  fails when a file has fewer, so the baseline can only fall. A line that is not an entry is a failure that names the
  line, and `--update-baseline` then leaves the file unchanged. `--create-baseline` writes the baseline once, and
  `--update-baseline` lowers it and refuses to raise it. `--check-baseline-against <rev>` fails when the baseline
  allows more than at the revision or the configuration checks less than at the revision, and CI runs it against the
  base of a pull request. This baseline guard reads the baseline of the revision at the path in the configuration of
  the revision, so moving the baseline does not change the result. A revision without a baseline allows no
  errors, and a revision that does not resolve, such as a base that CI did not fetch, fails with exit code 1. A
  revision without a baseline, a configuration file, and a manifest of vendored code-slop copies is the state before
  adoption, where no code-slop check ran, so the first baseline of a change against it passes. The hooks run the same
  baseline guard during a turn (ADR 012).
- The configuration, too, can only get stricter in a change. `Loosening` compares the configuration of the working
  tree with each configuration file of the revision, or with the defaults when the revision has none. It reports these
  changes as `change-weakens-test`: a rule turned off, a new `exclude` glob in `[tests]` or in a rule, a glob dropped
  from `[tests] include` or `[tests] data`, a prefix dropped from `prefixes` of `boundary-from-production-constant`, a
  raised `min-words`, `heuristics = "report"`, a removed `[exemptions] after` or a new pattern in it, Bash 4.1 or later
  in `[tests.bats] bash` after an older Bash, a new `calls` pattern or `present` matcher in `[tests.searches]`, and
  `[hook] tests` or `stop` turned off. A glob in `[tests.bats.bash-files]` that named an older Bash loosens the check
  when the change removes the glob or maps it to Bash 4.1 or later, because its files then run with such a Bash. The
  first pattern in `[exemptions] after` changes the form of the exemption comment, and it counts as loosening only when
  it also accepts the plain form. The baseline guard reports a configuration that cannot be read, such as one split
  over two files, in the same way, so a hook blocks on it.
- A file that Git sees as renamed keeps the counts of its old path. The scan and `--update-baseline` follow renames
  since the commit that last changed the baseline, and the baseline guard follows renames since the revision.
- `--candidates` also prints the findings of the heuristic detectors, which only the review skills judge. Errors go to
  stderr and candidates to stdout. `--list` prints the test files among the given files instead of scanning them,
  together with the files that a test loads, and `--list-data` prints the data files of the production code.
- `uncontrolled-clock-or-locale` leaves out a clock read whose value only limits a polling loop (`ClockDetector`).
  Such a read is in the condition of the loop or of a branch inside it, such as `if (Date.now() > end)`, or it sets a
  local variable that only such conditions read after the assignment, such as `const end = Date.now() + ms`. A shell
  call of `date` does not read the clock when `-d` or `--date` gives an instant: `@<seconds>`, a time with an offset
  such as `2026-10-31T00:00:00Z`, or a date that `-u` or `TZ=UTC` makes UTC. The call does not depend on the time zone
  when it prints the instant in UTC or as `+%s` with a format that does not hold locale names, so
  `date -d 2026-03-01 +%s` stays a candidate. The Bats detector reads the first command of each command substitution,
  `$(...)` or backquotes, that the shell expands in a command, down to 200 nested substitutions, also across lines and
  behind a wrapper such as `command date` (`Dates.called`). It reads the substitutions of a command from the start of
  the command (`ShellCommands.substitutions`), so an escaped `$` or a closing backquote does not open one.
- `repeats-production-text` compares the string literals that an assertion compares with the strings of the production
  code, at word boundaries. The compared values are the arguments of `assertThat`, `expect`, and the assertion
  functions, the testify assertions that `always-passing-test` reads (also through `assert.New(t)`, `require.New(t)`,
  or a suite), and a string next to `==`. The signature of an assertion function, as testify, JUnit, kotlin.test,
  XCTest, `node:assert`, or unittest documents it, decides which arguments are values. Its message is not a value,
  such as that of `Truef`, and neither is the code that it runs, such as the block of `assertThrows`, or the request of
  `HTTPBodyContains`. A function that no framework declares, such as a test helper, compares its first two arguments
  and its trailing lambda, in the shell as well. Every argument of a bats-assert assertion is a value. The condition of
  a Python `assert` statement is a value up to the comma before its message. An operand of `==` ends with its
  statement: at `;`, at a line break outside parentheses and brackets that no operator continues, and at `&&`, `||`,
  and a reserved word of the language, such as `and` in Python. Each literal part of a template is a string of its
  own, in the tests as in the production code. Test names, assertion messages, and checks that a text is absent do not
  count as compared text. Fixtures and helpers in a directory such as `test`, `e2e`, or `testdata` do not count as
  production code. Neither do tools in a directory whose name starts with a dot, such as a fake server in `.cursor`,
  or the documentation of the production code: comments, which the lexer blanks, and Python docstrings, which are
  string literals that form a statement of their own.
  - A check of absence is a check that passes without its text. `AbsentTexts` reads the text of a search, such as
    `strings.Contains`, `includes`, `has`, or `in`, and the operands of `==` and `!=`, in a condition whose expected
    value an assertion or an `if` sets. The value is `true` for `assertTrue` or `assert.ok`. It is `false` for
    `assertFalse`, for `assert.False` of testify (also through `assert.New(t)` or a suite), for an equality with
    `false`, for `isFalse()` and `toBeFalsy()`, and for the body of a Go `if` that calls `t.Error`, `t.Errorf`,
    `t.Fatal`, or `t.Fatalf` on a `*testing.T` or `testing.TB`. `.not` of `expect`, `!`, `not`, `.not()`, a comparison
    with `false`, and `!=` invert the value, and `&&` and `||` pass it on to their operands. `[searches]` in a profile
    adds the searches of a library and its presence matchers, such as `queryByText` of Testing Library and
    `toBeInTheDocument`, so `.not.toBeInTheDocument()` checks an absence. Such a search looks for the texts in all its
    arguments, because a helper can take its text at any position, such as `withText(posts, text)`.
    `[tests.searches]` in `code-slop.toml` adds the searches of a repository, with the same keys, to every test file.
    A Bats test command with one comparison checks an absence with `!=` or `!`, such as `[[ $output != *"text"* ]]`. A
    search in a condition that no assertion or failure sets, such as a Kotlin `if`, counts as compared text.
  - A comparison of the number of search results with 0 checks presence or absence. The count is `len(x)` in Go and
    Python, or `x.size`, `x.length`, or `x.count`, also as a call. `x == 0`, `0 >= x`, and `x <= 0` pass without the
    text, and `x != 0`, `x > 0`, and `0 < x` pass with it. `x.isEmpty()` and `isEmpty` in Swift invert the value of
    the search, and `x.isNotEmpty()` keeps it. An equality with a number, such as `assertEquals(0, x.size)` or
    `toBe(0)`, reads 0 as false and any other number as true, and so do `hasSize`, `toHaveLength`, `toHaveCount`, and
    `Len` of testify. `isEmpty()` of AssertJ, and `Empty` and `Zero` of testify, expect false. In the shell, the rule
    does not read a count.
  - A string literal or a local value that is an argument of a call inside a compared value is a test input, such as
    `"x"` in `assertThat(f("x")).isEqualTo("x")` or in `assertEquals("x", f("x"))`. So is a labeled argument, such as
    `f(text = "x")` or `f(text: "x")`. In the shell, the call is a command in a command substitution inside a compared
    value, such as `"$(bin/greet.sh "x")"`. A compared text that equals such an input of the same test counts as
    supplied by the test, wherever the input is in the test. The arguments of these calls are not inputs, so their
    texts stay compared text:
    - A search, such as `strings.Contains`, `contains`, `includes`, `grep`, or a search in the `[searches]` of any
      profile of the language or in `[tests.searches]`, and a call inside the text that a search looks for, such as
      `[]byte("x")` in `bytes.Contains(out, []byte("x"))`. For `strings.Contains`, and for a search without a receiver
      and with more than one argument, such as `contains(out, "x")`, the first argument is the text that the search
      looks in.
    - A call that builds the expected value, such as `fmt.Sprintf`, `errors.New`, a conversion such as `[]byte`,
      `listOf`, `List.of`, `Regex`, `expect.stringContaining`, or `printf` and `echo` in the shell.
    - A call in a matcher of a chain, such as `json("x")` in `assertThat(out).isEqualTo(json("x"))`, or in a MockMvc
      expectation, such as `jsonPath("$.m").value("x")` in `andExpect`.
  - The strings of a check driver outside the test directories, such as `scripts/checks/`, count as production code,
    so a test that shares a text with its driver gets a `repeats-production-text` finding. The strings of a script
    without an extension, such as `bin/notify` with `#!/usr/bin/env bash`, count as production code in the language of
    its shebang.
  - The values of a data file of the production code (data file) count as production text as well (`DataFiles`). A data
    file is a file of tab-separated values, comma-separated values, or JSON that a string literal in a production file
    names or that a glob of `[tests] data` matches. A string literal names only a data file outside the test and tool
    directories, as for a production file, by its path relative to the directory of that file or to the root, either as
    the end of a longer path, such as `"$REPO_DIR/mac/products.tsv"`, or as a path of at least two parts that matches
    the end of the data file path. A glob can also match a file in a test directory. The values of a data file are the
    fields of each table line and the strings of a JSON document without the member names, and a placeholder splits a
    value as it splits a string literal. The values count for the tests in the language of each production file that
    names the data file, and for every language when the globs of `[tests] data` match it. A value needs the `min-words`
    of the rule, as a string literal does. In six repositories, compared texts that equal a value with fewer words
    matched 394 test lines, and 3 of them repeat a table value, such as the option `--version` in `mac/products.tsv` of
    seuhd-infra. The others are protocol names, JSON keys, and invented examples
    ([measurements.md](measurements.md#data-files-that-the-production-code-reads)).
  - A test compares its texts with the production code of its own language and of each language whose adapter names
    that language in `testedThrough` (`ScanContext.productionPhrases`). The jq adapter names the shell, because a jq
    module has no tests of its own and a shell test runs it through `jq`. A Bats test that repeats a string of
    `lib/mac-report.jq` therefore gets a `repeats-production-text` finding, as it does for a string of `lib/mac.sh`. A
    Kotlin test does not compare with a jq module.
  - A text that the test supplies itself does not count. The scanner leaves out an asserted string literal when the
    same test has a string literal with the same text before it, outside every check, after `Phrases.normalize`. Such a
    literal is a test input, such as an argument to the code under test or the result of a stub, so a change of
    wording in the production code cannot fail the assertion. Apart from local values, the scanner does not trace a
    value from the literal to the assertion, because the syntax does not show where a value comes from, so any literal
    with the same text before the assertion counts as its input. A literal outside the checks after the assertion
    cannot supply the asserted value.
  - A literal supplies a compared text that it contains, after its escapes `\n`, `\r`, and `\t` become spaces, such as
    the text of a pane that ends with the message that the test compares. It also supplies a run of at least three
    words of the compared text that no production phrase matches, and the scanner then compares only the rest of the
    text with the production code. For `status 422: The file has active content`, where the test supplied the reason
    that the server returns, the scanner compares only `status 422:`. A test name, which is the first string of
    `it("...")`, `test("...")`, or `@test "..."`, supplies nothing.
  - A literal with a text that the production code spells out in full is a copy of the production text and not an
    input, such as the label of a button that the test clicks. The production code spells out a text when a
    production string contains it, or when a production string that a placeholder, an interpolation, or `+` continues
    builds it, such as `"Set my times to " + span` for `Set my times to 08:00-10:00`. `Phrases.of` marks such a
    production string as open on that side. A production string that holds only part of the text, such as
    `the channel is archived` in `a prompt while the channel is archived`, does not make the text a copy.
  - A local value is an expected value when a check in the same test compares its name as a whole, such as
    `val expected = "..."` before `isEqualTo(expected)` or `want := "..."` before `got != want`. Its value starts with
    a string literal after `=` or `:=` outside the brackets of a call. In the shell, an expansion of the name, such as
    `"$expected"`, counts as the name as a whole. The literals of the value count as compared text up to the next
    assignment of the name, and a finding gives the line of the literal (`LocalValues`). A name that only a check of
    absence compares does not give a compared text.
  - The literal of a local value is a test input when the test uses the name outside every check before a check reads
    it, such as `send(prompt)` before `assertEquals(prompt, last())`. A copy of a text that the production code spells
    out stays compared text, as it does for a literal in the assertion.
  - A test is the statement that an exemption comment above the test covers (`TestRanges`): an outermost statement
    that is neither a class nor a group of tests, such as `describe`, together with the annotation lines above it.
    Examples are a Go function with its subtests, a function inside a Kotlin, Swift, or Python class, a call of `it` or
    `test`, and a Bats test. A literal in another test of the file, or in a statement of a class or a group outside its
    tests, is not an input.
  - A check is a compared value, an assertion with its message, an `assert` statement, a test command, a shell
    assertion or refutation, a check of absence, a Go test failure such as `t.Errorf`, or an expectation of a test
    double. `[doubles]` in a profile lists the expectations of its test doubles in `checks`: a stub or a verification,
    such as `On` of testify, `EXPECT` of gomock, and `every` and `verify` of MockK and Mockito. A text in such a call,
    or in a later call of its chain, is part of the expectation, up to a call in `results`, which gives the double its
    result, such as `Return` or `thenReturn`. The result is therefore a test input. An expectation on a Jest or Vitest
    spy, such as `toHaveBeenCalledWith`, is part of an assertion.
  - For a regular expression, the rule compares the literal parts between its operators, such as `.*`, `.+`, a group, a
    class, a quantifier, or an anchor, without the escapes of its literal characters, such as `\/` and `\.`
    (`Patterns`). A regular expression is a regex literal, such as `/refused the token.*\/pi device add/`, or the first
    argument of `Regex`, `RegExp`, `re.compile`, `re.search`, `re.match`, `re.fullmatch`, or `regexp.MustCompile`.
  - A compared text also repeats a production phrase when it holds one word for a value where the phrase is open.
    Either the text after the value is the start of a phrase that a value opens, as `v1.2.0 has no valid SSH signature`
    is for `$tag has no valid SSH signature of a key in ...`, or the text before the value is the end of a phrase that a
    value continues. The end of one template part, the value, and the start of the next part count together, as
    `already sent 10 files` does for `this run already sent ${n} files, the limit ...`. The phrases need at least the
    `min-words` of the rule in the text (`PhraseIndex.crosses`).
  - For an array literal that a destructuring `for...of` reads, the rule compares the values of each row at each
    position whose name a check in the loop body reads, such as the second value of each row of
    `for (const [path, reason] of cases)` with `assert.ok(reason.test(sent.refusal))` (`LoopRows`). The array is the
    iterable itself or a declaration before the loop.
  - Each literal part of a template counts on its own, as an input and as an asserted text, as it does for the
    production code. The scanner leaves out a part that the test supplies and still compares the other parts of the
    template. The interpolations are values that the test computes, so the scanner can trace the origin of a text only
    for the literal parts. A part that the test supplies cannot change with the production code, while another part of
    the same template can. The finding keeps the line where the template starts.
  - `compares-incidental-prose` does not report a command line or a list of names: a text with an option, such as `-x`
    or `--max-filesize`, or with a name that contains an underscore and is not a shell variable, such as
    `stage_giphy`. In the seuhd-infra measurement, each of the 8 false candidates that are not prose has such a word,
    and none of the 10 true candidates has one.
  - `compares-incidental-prose` also leaves out a text that the test supplies. The principle of the rule is about a
    sentence that no document defines, and its rationale is that a rewording breaks the test while the behavior stays
    the same. The test defines its own input, and no change in the production code rewords it, so the text is not
    incidental prose of the behavior.
- `fixed-sleep` leaves out a wait in a polling loop, which waits for a condition (`Loops`). A polling loop is a
  `while` or `until` loop, a Go `for` without a range and without clauses, or a loop whose body leaves it with `break`
  or `return`, unless every pass ends with such an exit. A loop with clauses polls when its condition is empty, is a
  negation, or calls a function. It also polls when an operand of `&&` or `||` at the top level of its condition does
  not read a variable that the first clause declares, such as `emitted.length === 0` in
  `for (let i = 0; i < 100 && emitted.length === 0; i++)`. The clauses of Go and of the arithmetic `for ((...))` of the
  shell follow the same rule, and a loop over a count, such as `for (let i = 0; i < cases.length; i++)`, does not
  poll.
- `order-dependent-tests` for `node:test` finds a file that starts a timer mock two or more times in a run
  (`NodeTestMockTimers`). Each `mock.timers.enable` or `t.mock.timers.enable` starts a mock, because a second enable
  before the reset fails with `ERR_INVALID_STATE`, and the end of a test resets the mock of its context. A test or a
  subtest starts one mock. A `beforeEach` or `afterEach` starts one for each test in its group, test, or file, and the
  code of a `before`, of a group, or of the file starts one. A `before` and an `after` in each of two groups therefore
  start two mocks, and one file-level `before` for all tests starts one. A test, a hook, a group, or an enable inside a
  loop, such as `for`, `for...of`, or `while`, or inside the callback of `forEach`, `map`, or `flatMap`, runs in each
  pass, so its enable counts twice, and a single test in such a loop gives a finding. A `do` loop with the condition
  `false` runs once, and a member named like a loop, such as `Symbol.for(...)`, is not a loop. A skipped test or group,
  such as `it.skip`, `describe.skip`, or `{ skip: true }`, counts as well, because a skip is temporary and the test runs
  again once the skip is removed.

  The imports from `node:test` name `mock` and the functions that declare tests, also under an alias, such as `mock` in
  `import { mock as nodeMock } from "node:test"`, and a name that no import binds stands for itself. A member call is
  a test, a group, or a hook only on the default export `test`, such as `test.describe`, or on the context of an
  enclosing test or hook, which is the first parameter of its function, such as `t.test` and `t.beforeEach`. The call
  `pattern.test(...)` on a regular expression is therefore not a test.

  `reset()` of a mock empties its queue with `shift`, which leaves each pending timer at its old position, and only
  `tick` and the mocked `clearTimeout` clear the position (`reset` and `#clearTimer` in
  `lib/internal/test_runner/mock/mock_timers.js`, `removeAt` in `lib/internal/priority_queue.js`). A timer that a test
  clears after its reset, such as the ping timer of a socket that closes late, therefore removes the timer at that
  position in the queue of the next mock. In Node 22.20.0, 24.22.3, and 26.13.1, a test that cleared a timer of the
  previous test lost its own timer with the module-wide mock, with the context mock, with `beforeEach`, and in
  subtests. It kept its timer with one file-level mock in `before` and `after`, with only one test that mocks the
  timers, and when the earlier test cleared the timer before its reset. In Node 24.22.3, these tests lost their timers
  as well: the test in the second of two groups that each enable the mock in `before` and reset it in `after`, a test
  after a test whose `before` hook enables the mock of its context, a test with the file mock after a test with a
  context mock, and the second run of one test in a `for...of` loop. On 2026-12-04, the behavior was not described in a
  Node issue or on a page of the Node documentation. Whether a timer outlives its test depends on the code under test,
  so the rule is heuristic and counts its findings against the baseline
  ([measurements.md](measurements.md#mocked-timers-of-nodetest)).

  The first fix keeps the state of each test apart: Each test stops the code under test before the reset, so that the
  code clears each timer, and an exemption comment names the call that stops it. The second fix is one file-level mock
  from `before` to `after`, and then each test clears its timers as well, because without a reset between the tests a
  pending timer of an earlier test can fire when a later test advances the clock. The third fix gives each such test
  its own file, which `node --test` runs in its own process.
- `code-slop: follows <path>#<function> sha256:<hash>` in a test marks a test-side copy of a production function.
  The scan fails when the function changes, until someone reviews the copy and runs `--update-follows`.

The table `[tests]` in `code-slop.toml` sets `include` globs for the test files and `exclude` entries of the form
`{ path = "<glob>", reason = "<reason>" }`. Its `data` globs name the data files of the production code that no string
literal names, such as a file that a Go directive embeds or a path that the code builds from parts. A scan fails on a
`data` glob that does not match such a file. `[tests.searches]` declares the search helpers of the tests with `calls`,
`present`, and a `reason`. A scan fails on any other key, on a value of the wrong type, and on a pattern that is not a
regular expression, as `SearchSettings` checks.

`[tests.rules.<key>]` sets `enabled`, `exclude`, and the options of a detector, such as `min-words` of
`repeats-production-text` or `prefixes` of `boundary-from-production-constant`. `prefixes` adds the prefixes of the
limit constants in a repository to the limit names that `boundary-from-production-constant` finds in every language
(`Limits`): a name with the word `MAX`, `MIN`, or `LIMIT`, or a name of two or more parts that ends with a plural unit
of time, such as `CACHE_SECONDS` or `SHOW_DELAY_MS` ([measurements.md](measurements.md#time-units-that-mark-a-limit)).
Each key that removes findings needs a reason of at least two words. An entry of `[tests] exclude` needs its own
`reason`. A rule that `enabled = false` turns off, that `exclude` narrows, or whose `min-words` is raised above the
default needs the `reason` of its table, and the searches in `[tests.searches]` need the `reason` of that table. A
scan fails without the reason, a plain glob in `[tests] exclude` excludes nothing, and a full scan prints each
excluded path, each rule decision, and the searches, with their reasons. A scan also fails on a table
`[tests.rules.<key>]` whose key is not a rule of the test scanner, so that a misspelled key cannot leave its rule on
without a message.

`heuristics = "report"` prints the findings of the heuristic rules that have a baseline (`repeats-production-text`,
`checks-calls-not-outcome`, and `order-dependent-tests`) as notes, which neither fail a scan nor count against the
baseline, and the Stop hook blocks only on the other findings. The default `"baseline"` counts them as errors, which
the baseline tolerates up to its counts. `[tests.bats] bash` names the Bash that runs the Bats tests.
`ignored-check-status` flags a `[[ ]]` or `(( ))` in the middle of a test only when that Bash is older than 4.1,
because such a Bash ignores the failed check. `[tests.bats.bash-files]` maps a glob to the oldest Bash that runs the
files of the glob, such as `"tests/mac-agent.bats" = "3.2"` for a file that also runs on macOS. A file runs with the
Bash of the first glob that matches it, and the other files run with the Bash of `[tests.bats] bash`.

`conventions` in `[tests]` names the test conventions that the repository follows, such as
`controller-test-mocks-services`, and the scanner runs a convention rule only when `conventions` names it. An entry in
`conventions` that is not a convention rule fails the scan, and so do an unknown key in `[tests]` and
`enabled = true` for a convention rule that `conventions` does not name. `change-weakens-test` reports a convention
that a change drops.

### Test levels

The rules of the group `tests-at-wrong-level` read the level of a Kotlin test with the detectors of `kotlin/jvm`,
because a system test that extends a base class in another file often imports nothing from its framework.
`KotlinIndex` lists the types and top-level functions of the Kotlin and Java files in the repository, so that a
detector can read the superclasses of a test class in other files and the annotations that a test imports. The trace
of a value (below) follows it into the helpers of a test class and its superclasses, but not into a function that a
test imports from another file. A file sends requests when it imports an HTTP client, directly or through a test or
production file of the repository that imports one (`KotlinIndex.sendsRequests`). The level of a class comes from the
names of the class, its superclasses, and its file, from `@Tag`, from the first sentence of the KDoc of the class,
such as `The integration test of ...`, and from its folders (`Levels`):

- A unit test has `Unit` in a name or is in a folder `unit`, or has no marker of another level.
- A system test has a name that ends in `SystemTest` or `SystemTests`, or is in a folder `system` or `systemtest`. A
  test without another level is a system test as well when its class or a superclass has `@SpringBootTest` with
  `RANDOM_PORT` or `DEFINED_PORT` and it sends requests. So is a Cucumber step class in the folder of a Cucumber
  context configuration with such a port, or below that folder.
- An integration test has a name that ends in `IntegrationTest`, `IT`, or `ITCase`, or is in a folder `integration`
  or `it`. A source set folder counts too, such as `src/integrationTest` or `src/intTest`.
- A name counts only after the longest production class name at its start, so `PaymentSystemTest` for a class
  `PaymentSystem` does not name a level, and `UnitPriceSystemTest` for a class `UnitPrice` names a system test.
- A folder that mirrors a production directory of its module names a package and not a level, such as the folder
  `system` in `data/src/test/kotlin/x/system` next to `data/src/main/kotlin/x/system`.

`Origins` traces a value in a test back to its origins: a component, a store, or a request. A component is a property
or a constructor parameter that Spring injects, also through a spy, and whose type the production code declares, or
the application context. A mock is not a component, because the test provides its values. A store is a JDBC type,
such as `DataSource` or `DriverManager`, or a template for another store, such as `MongoTemplate`. A request is a call
of an HTTP client or of a file that sends requests. The value of an expression comes from the start of each top-level
chain and from the lambdas and arguments of each link in the chain. The trace passes through local values, also
through `+=` and `add`, through an assignment to a property in the same function, through lambda parameters, and
through the `return` of a helper in the class or its superclasses. The effect of a statement is every call in it and
in the helpers that it calls.

- `system-test-checks-back-door` reports an assertion in a system test when the checked value has a component or a
  store as origin and no request. The checked value is the argument of `assertThat`, the argument `actual` or the
  second argument of `assertEquals`, or the block of `assertThrows`. An assertion inside an Awaitility wait does not
  check a result.
- `system-test-calls-back-door` takes the action of a test that does not send a request to be the last statement before
  its last assertion, or the block of an assertion such as `assertThatThrownBy`, and reports the action when its effect
  calls a component. A Cucumber `@When` step counts as a test.
- Both back-door rules pass the setup, such as `@BeforeEach`, a `@Given` step, and a private helper that only the setup
  calls. They also pass a test when its KDoc, or the KDoc of its class, has the word `gray-box` and a reason of at
  least two words before or after it. A KDoc that only names the back door, such as `OrderService` or a table, does
  not declare a gray-box test. Whether the reason holds is the `judgment` part of the rule.
- `unit-test-starts-infrastructure` reports a unit test that starts Spring, also with a server on a port, through a
  slice such as `@JsonTest`, or through a repository annotation that carries `@SpringBootTest`, Testcontainers, or a
  database. It also finds these through a superclass or in a `@Nested` class. A stub server that the test serves
  itself is a test double, and a web layer slice, such as `@WebMvcTest`, is the subject of
  `controller-test-mocks-services`.
- `integration-test-mocks-subject` reports a mock of the class that the name of an integration test refers to, or of
  the implementation of that class with the suffix `Impl`.
- `controller-test-mocks-services` is a convention rule, so the scanner runs it only where `[tests] conventions` names
  it. There, a controller test through MockMvc or `WebTestClient` with a mock of a production type is a finding.

### Test functions

A test function is a named function that a test file declares, or that a file loaded by the test file declares, also
through another loaded file (`TestFunctions`). A call of a test function checks what the body of the function checks.
`change-weakens-test` counts the call as the assertions in the body, and the Bats detector of `always-passing-test`
counts it as a read of the result of `run` when the body reads the status or the output. A test that moves its checks
into a helper, such as `output_has hello` in place of `[[ $output == *"$(say hello)"* ]]`, therefore checks as much as
before, and a test that drops the call checks less. The real case is the merge of main into `mac-commands` of
seuhd-infra at 073d0e8, which `variants/shell/tests/helpers.bats.txt` shows. Each language adapter provides this
syntax:

- `functions`: the head of a declaration with the function name, such as `name()` and `function name` in the shell or
  `fun name(` in Kotlin. `Functions` finds the body after the head: the next pair of braces after the parameters and a
  result type, or the expression after `=` or `=>`, such as `fun check(x: Int) = assertThat(x)...`.
- `loads`: the files that a file names by path with `load`, `source`, `.`, and `bats_load_library` in the shell, and
  the modules that TypeScript imports by a relative path, each for one test run. `loads` resolves a test run in the
  directory that it is given. For a file that is not a test, the callers use one run for each directory of the tests
  that load it, or the directory of the file itself when no test loads it (`TestFunctions.testDirectories`), so
  `$BATS_TEST_DIRNAME` in `tests/helpers/x.bash` is `tests`.

In the shell, the name of a command comes after the words of `ShellHeads`: `!`, assignments, redirections with their
targets, such as `>&2` or `> out`, `time`, a reserved word before a command, `{`, `(`, and the head of a function, as in
`setup () { load x; }` or `@test "x" { load x; }` (`ShellCommands.Command.name`). So `>&2 exit 0` runs `exit`, as bash
reads it. Every reader of command names uses this name, such as `ShellLanguage.loads`, `Functions.calls`, `JqCalls`, and
the Bats detectors. The command that a wrapper runs, such as `jq` in `env -u LC_ALL jq`, comes after the wrappers in the
single table of `ShellWrappers`, such as `command`, `env`, `exec`, `flock`, and `timeout`, also when a path names them,
such as `/usr/bin/env` (`ShellWrappers.of`). `ShellWrappers.Wrapper.option` reads each option with the grammar of its
wrapper, also in a group of short options such as `-vu`, with a value in the same word such as `-S'...'`, and a long
option by a unique prefix of its name in the table, such as `--ch=dir` for `--chdir`, as getopt_long reads it. Every
reader uses it, also the push guard. The value of an option such as `exec -a NAME` and the duration of `timeout` are
therefore not commands (`ShellHeads.unwrapped`). `Command.running` holds the words of the command behind the wrappers,
which every Bats rule, `AssertedTexts`, `Dates`, and `JqCalls` read, so `swallowed-failure` finds `grep` in
`env LC_ALL=C grep -q x || true`. An option that does not run a command, such as `command -v`, a string that `env -S`
runs, and an option that the table lacks do not yield a command. Only the push guard reads `coproc`, which runs its
command in the background, and `noglob` of zsh, which bash and sh do not have, so that the status of their command
reaches neither a test nor a hook. A `!` among these words negates the command (`Command.negated`).

A command in the condition of `if`, `elif`, `while`, or `until`, up to its `then` or `do`, is not an ignored check
(`Command.condition`), also on a later line. A `(` where a command starts, other than the `()` of a function head, is a
word of its own, so `(load x)` loads `x`. A `(` inside a word, as in `arr=(a b)`, opens a bracket that its own `)`
closes. An array such as `arr=( a b )` keeps its blanks and line feeds in its word up to that `)`, so it is one word of
an assignment that does not run a command, also across lines. `logical` finds that `)` in one pass over the text after
the `(`, so its time grows with the length of the array. An array that does not close ends at its line, and so does each
later array, since bash does not run such text, so the search to the end of the text happens only once.

The `)` of a subshell is not a word. The last command of the subshell takes the operator after the `)`, also when the
`)` is on a later line, unless the command runs in the background, so bats reads the status of the list around the
subshell, as in `( [ -f a ] ) && echo done`. `ignored-check-status` counts a check as the end of a test or a function
only when its list of `&&`, `||`, and `|` reaches the last command of the body, closing keywords such as `fi` aside
(`BatsBodies.endsBody`), or when it ends a `case` clause that ends the body. It reports a negated check that ends a
subshell or a branch of `if` before the end of the body, such as `(cd dir; ! grep -q x log)` before another command or
`! grep` before `else`, although the subshell or the `if` returns the status of that check. A negated check followed by
`|| false` fails the test and is not reported, as the message of the rule suggests. Any other such check needs `run !`,
a line of its own, or an exemption comment. `logical` reads the commands of the whole file with one state for conditions
and subshells, and `substitutions` reads the text of each command substitution in the same way, so a multi-line `out=$(`
holds one command per line, as the shell runs them. The commands of a line (`commands`) are the commands of `logical`
that start on it, so a line inside a multi-line quote, such as a `node -e` program with a line that starts with `if`,
does not hold a command or change a later one. A Bats rule reports a command in a substitution at the line where the
command starts (`CommandDetector`), so an exemption comment above a `sleep` in a multi-line `out=$(` covers it.

`load` and `source` read the commands of the whole file, also across a backslash at the end of a line, which joins the
two lines into one word as the shell does, also on the last line of a file without a final line feed. `load` takes a
path relative to the directory of the test, also in a helper that the test loads, or relative to the directory that
the path starts with, after any number of slashes, and adds `.bash`, as bats does. A path that starts with another
expansion names a file in any folder, and a later expansion stands for any name. An absolute path, the directory
alone, a folder such as `helpers/` or `..`, and a path out of the root do not name a file, for the scanner and the shell
sampler alike (`ShellLanguage.load`).

A path of `source` or `.` that starts with the directory of the test or of the sourcing file is relative to that
directory. The start is one of seven spellings, compared after the quotes are removed and followed by a `/` or the end
of the word (`ShellStart`): `$BATS_TEST_DIRNAME`, `${BATS_TEST_DIRNAME}`, `${BATS_TEST_FILENAME%/*}`, and
`$(dirname "$BATS_TEST_FILENAME")` for the directory of the test, and `${BASH_SOURCE%/*}`, `${BASH_SOURCE[0]%/*}`, and
`$(dirname "${BASH_SOURCE[0]}")` for the directory of the sourcing file. Any other spelling, such as
`$(cd "$(dirname "$BATS_TEST_FILENAME")" && pwd)` or `$(realpath "$BATS_TEST_DIRNAME")`, is an expansion as any other.
Any other path of `source` or `.` can end below any directory. Every other expansion, also one with a `/` or a nested
substitution such as `$(cd "$(dirname "$0")" && pwd)`, and every run of adjacent expansions, becomes one `*`. A leading
`*`, `.`, or `..` stands for any folders, a later `*` for any name, and an empty segment, as in `lib//x.sh`, for no
folder, as for `boundary-from-production-constant`. `ShellCommands` keeps an unquoted substitution or parameter with a
blank, as in `source $(dirname "$0")/lib.sh` or `${X:?no test}`, as one word, as the shell does before it splits the
fields of the value. A `[[` opens a test only where a command starts, and `((` also after a word, as in
`for ((i = 0; i < 3; i++))`. A `(` inside such a bracket opens a group that its own `)` closes. `loads` does not give a
pattern for a path with an expansion that does not close.

An expansion that stands for a folder does not match a folder with a leading dot, also not a folder of the directory
that the path starts with, such as `.unit` of `tests/.unit` in `$BATS_TEST_DIRNAME/../$1/x.bash`. In a path in any
folder, the folders on the path of the loading file in front of the first named part of the path match
(`LoadPaths.relative`, `LoadPaths.anywhere`). A path that names such a folder, such as `$ROOT/.github/scripts/x.sh`,
matches it. The shell sampler uses the same patterns. An expansion in the file name also matches a name with a leading
dot, such as `.env.sh` for `source "$REPO_DIR/$1"`. A pattern runs in linear time, also with many adjacent expansions.
Go, Kotlin, and Swift name a package or a type instead of a file, so only the functions of the test file count there.
Python does not declare functions yet, because no Python profile counts assertions.

A production file does not hold test functions, because a shell test sources a library to test its functions, and the
checks in the library, such as `[[ -n $1 ]]`, are not assertions of the test. A generated file, another test file, and
a file in another language hold none either. A loaded file in a folder with a leading dot holds test functions, since
such a folder does not hold production code but holds test fakes, such as a fake server in `.cursor`, beside tools. A
Bats test that calls a function of such a tool, such as one in `.github/scripts/`, fails on its last failed check under
`set -e`, as on an assertion.

A call is a shell command, or a call in another language without an object or on the current object, such as
`check(x)` or `this.check(x)`. A call on another object, such as `response.requireStatus(201)`, does not call a test
function, because a production method can have the same name as a test function, such as `cart.total()` and the test
method `total`. Recursive calls, in the body of the function itself or in a cycle of calls, count nothing.

`change-weakens-test` counts a call as if the body of the function stood in place of the call (`TestFunctions.count`).
The body of a function that the test file calls counts only through these calls, and the body of a function that it
never calls, such as a test method or `setup`, counts where it is. A call that itself matches an assertion pattern of
`[diff]` also counts as the assertions of the body, but as at least one, such as `expectNoViolations(page)` in
campus-coffee-consumption, which the Vitest pattern `expect\w*` matches. A function that moves from the test file into a
loaded file, as `in_container` of seuhd-infra did, therefore leaves the count unchanged. A body in the test file counts
with the syntax of the profiles that apply to the test file, and a body in a loaded file with the syntax of each profile
of its language, as for a support file. The check counts a test file with the `[diff]` syntax of every profile that
applies to either version of the file, so that a change that removes the import of a framework still counts the
assertions that it removes.

`change-weakens-test` reads the loaded files and the file list of the base at the base revision. It reads each file of
the base, also the changed test file and build file, by the object ID that `git ls-tree -z` gives for its path
(`GitTree`), so that a path with a line feed still names its file. It reads each file of the working tree through
`ScanContext.read`. `GitTree` lists the base without sizes, and Git reports the size only of a blob that the check
reads, so a partial clone does not fetch another blob. Neither state follows a symbolic link: `GitTree` takes a link
entry as absent, and `ScanContext.read` does not read a path with a link on it. A helper or a test file behind a link
therefore counts in neither state, and its target counts only at its own path. In both states, the check leaves out the
vendored copies by their paths (GLOSSARY, `VendoredTexts.isCopy`), so a function in a copy counts in neither state, also
after an edit of the copy or an update to the copies of another release. It reads each file only up to the size limit of
the scan. A changed test file or build file that is over the size limit or unreadable in either state, and a base
listing that does not finish, make the check fail with a message that names the file and the limit. The hooks block on
such a failure, as on an unreadable file in the scan.

### Test scanner limits

The profiles cover the frameworks of the repositories that the scanner was tuned on. The frameworks below have no
profile in this release, so the scanner applies only the rules for every language and the profiles that do apply, such
as the JVM or Node.js profile. A later release will add their profiles. The scanner and `change-weakens-test` do not
read a file with a symbolic link on its path, such as a linked helper, a linked test, or a production file in a linked
folder. A test file with a link on its path gets the note that the scan skips it (`ScanContext.link`).

| Framework | What the scanner does with its tests now |
| --- | --- |
| pytest and unittest | `repeats-production-text`, `compares-incidental-prose`, and `tests-copied-production-function`, with the Python `assert` and the unittest assertions. No rule finds `assert True`, `time.sleep`, `pytest.mark.skip`, `pytest.raises(Exception)`, or `match=`, and `change-weakens-test` does not count a Python assertion. Django `tests.py` and unittest `test*.py` without `_` are not test files. |
| Kotest | The JVM rules, such as `fixed-sleep` for `Thread.sleep`. `focused-test`, `skip-without-reason`, `always-passing-test`, `broad-expected-failure`, and `repeats-production-text` miss `shouldBe`, `xtest`, and `shouldThrow`, and `change-weakens-test` does not count a Kotest assertion. |
| Hamcrest and Truth | The JVM rules. `always-passing-test` and `assertion-without-check` miss `assertThat(1, equalTo(1))` and `assertThat(true).isTrue()` of Truth. |
| JUnit 4 | The JVM rules and the JUnit 5 rules that read `org.junit.`. `broad-expected-failure` misses `@Test(expected = Exception::class)` and `ExpectedException`, and `undiscovered-test` misses `org.junit.Test` in a project with only the Jupiter engine. |
| Mocha, Chai, Jasmine, and `require('assert')` | The Node.js rules. `focused-test`, `skip-without-reason`, `always-passing-test`, `broad-expected-failure`, and `swallowed-failure` miss `describe.only`, `this.retries`, `expect(1).to.equal(1)`, `fdescribe`, and `assert.equal(1, 1)` without a `node:test` marker. |
| Cypress | No test files, because Cypress names its tests `*.cy.ts`. |
| The default names of `node:test` | `order-test.js`, `order_test.mjs`, `test-order.js`, and the files under `test/` are not test files. |
| gotest.tools, is, quicktest, and gomock | The rules of the `testing` package. `always-passing-test` misses their assertions and `cmp.Diff` of a value with itself, and `checks-calls-not-outcome` misses `.Times(3)` and `gomock.InOrder`. The gomock profile lists only the expectations of its mocks, which are not test inputs. |
| swift-testing | `repeats-production-text`, `compares-incidental-prose`, and `tests-copied-production-function`. `always-passing-test`, `skip-without-reason`, and `fixed-sleep` miss `#expect(true)`, `@Test(.disabled())`, and `Task.sleep` in a file without `import XCTest`. |
| shunit2 and other shell tests | `repeats-production-text`, `compares-incidental-prose`, and `tests-copied-production-function`, with the first two arguments of an assertion such as `assertEquals`, although in shunit2 one of them may be the message. |
| busted for Lua | No test files (see [Test scanner](#test-scanner)). |

The existing profiles also miss these forms:

- `reaches-into-internals` misses `Whitebox.setInternalState` of PowerMock, `ReflectionHelpers.setField` of
  Robolectric, and the private calls of a MockK spy. `searches-source-text` misses Kotlin Multiplatform source sets,
  such as `src/commonMain`.
- `retry-hides-flaky-test` misses retries through the Gradle plugin `org.gradle.test-retry`, Surefire, and
  `test.retry` in a Vitest configuration, because the scanner does not read build files for this rule.
- The Go detector of `undiscovered-test` does not report an example without `// Output:`, which `go test` compiles but
  does not run, because such an example often only documents the API, as two examples in cobra do.
- `checks-calls-not-outcome` misses Sinon call counts, such as `sinon.assert.callCount`.
- `order-dependent-tests` misses a `node:test` timer mock that a function in the file enables for each test that calls
  it, such as `withTimers(() => ...)`, because the code of a function counts as one file-level mock. It also misses a
  name for `mock` that `require` binds, such as `const { mock: nodeMock } = require("node:test")`, because only an
  `import` binds a module name. It counts a mock twice in a `for` or `while` loop whose body ends each pass with a
  `break`, although such a loop runs once.
- `repeats-production-text` reads a string among the arguments of a call inside a compared value as a test input when
  the call is not a search, a value builder, or a matcher in a chain. A test helper that searches the output, such as
  `heading("Title")` in `expect(heading("Title")).toBeTruthy()`, therefore gives an input unless `[tests.searches]`
  names it, and so does the constructor of an expected value in an assertion function, such as `Problem("x")` in
  `assertEquals(Problem("x"), f())`.
- `repeats-production-text` splits a regular expression into its parts only where a regex literal or a call that
  builds a regular expression marks it, so a pattern in a string argument of an assertion, such as `toMatch("a.*b")`
  or `assertRegex(out, "a.*b")`, counts as one text. It reads the rows of a destructuring loop only in JavaScript and
  TypeScript, not a table of cases in Go, Kotlin, or Python.
- `repeats-production-text` reads a local value only where a check compares its name as a whole. It misses `expected`
  in `assertTrue(out.contains(expected))` and in the Python `assert expected in out`, and a value that the test
  declares with a type, such as `val expected: String = "..."`.
- `repeats-production-text` and `compares-incidental-prose` count two Chinese or Japanese characters as one word, so a
  long name in these scripts, such as a font name, counts as several words.
- `repeats-production-text` finds a data file only by a path in a string literal, so an unquoted shell word, such as
  the path in `cat data/x.tsv`, does not name one. It does not check the rows of a table. Whether each row has a test,
  and whether a stub or a fixture holds the value of one row instead of reading the table, is the rule
  `data-row-without-test`, which only the review skills judge (step 4 of `review-tests`).
- `change-weakens-test` and `always-passing-test` read the functions of another file only where the test names the
  file by path. A helper in another test file of a Go package, or in a production file, such as `e2ekit.Check` in
  `internal/e2ekit` of mattermost-plugins, does not count as an assertion. Reading the test files of the package would
  count the package helper `check` but not `e2ekit.Check`, so the switch from one to the other at bdc5473b in
  mattermost-plugins would lower the count of six test files that the switch does not weaken. A change to a loaded
  file alone, such as `tests/helper.bash`, does not compare any test file.

## Confirming findings in a copy

`review-tests` and `review-tests-diff` confirm a finding by changing the production code and running the test
(step 5). The run changes only a copy of the repository in a scratch directory, never the user's checkout. It runs the
tests where the repository runs them, as the agent reads in `AGENTS.md`, `CLAUDE.md`, and the files that they
import, such as in a test container. The copy is a clone of the checkout at HEAD with its own Git directory, so a
container that gets only the copy can run Git in it. A linked worktree would not work there, because its `.git` file
names the Git directory of the checkout by a path outside the copy. Step 5 of `review-tests` then applies the working
tree diff and copies the untracked files into the copy, so the copy holds the files that the review reads. seuhd-infra
runs its tests only in containers (its ADR-014): Its tasks mount the checkout read-only at `/src` in a test image, and
the confirmation mounts the copy there instead. On 2026-12-03, the copy of seuhd-infra at 4cbe332 with
`CACHE_SECONDS=7200` in `mac/agent.sh` passed the 55 tests of `tests/mac-agent.bats` in the image
`seuhd-infra-test-mac`, which confirmed a `boundary-from-production-constant` finding. `SkillCopiesTest` runs the
commands of the skills on a linked worktree with a branch, a changed test, and an untracked file.

A build can run a formatter before a tool, so an agent that follows a review skill runs each repository tool in such a
copy and never in the checkout. These tools are the mutation tool in step 3 of `review-tests`, the native tools of the
comment profiles in step 3 of `review-comments`, and the checks of the repository outside code-slop in step 4 of
`review-writing`. Each of these skills points to `<skill-dir>/../review-tests/SKILL.md` for the copy, so `vendor`
refuses a list of skills without `review-tests`. Step 3 of `review-comments` gives the commands that keep the line
numbers of its report equal to those of the checkout.

## Kinds of adversarial review

`adversarial-review-diff` records each review of a change (ADR 016), so that the push check can find the review of
each pushed tree. The agent that runs the skill chooses the kind of review, which determines the subagents. A full
review has one reviewer for each area that the changed files need and at least one disprover. A short review has one
reviewer for all these areas and one disprover, and a range with fewer than `[review] short-lines` changed lines gets
a short review. A verification pass has one subagent. The areas follow from the changed files, so a change to
documents gets only the documentation reviewer, and a change that the push check exempts does not get a review.
`review-record --plan` prints the changed lines and the areas as `review-record` counts them (`ReviewAreas`), so the
skill and the record agree. A test or test data needs the area of fixes at the root cause, and a text file or a file in
`docs/` needs the documentation area. `AGENTS.md`, `CLAUDE.md`, `SKILL.md`, and a text file in a directory `skills`,
`rules`, `agents`, `prompts`, or `commands` need the areas of safety and security and of documentation. A configuration
file, recognized by its name or as TOML, YAML, JSON, XML, or a lock file, needs four areas, and any other file needs
all seven.

`--previous <record id>` runs the verification pass after a fix round. Its subagent reruns the reproduction of each open
finding of the record on the new tree and states the finding as closed, closed in part, or open. It judges the reason
for each acceptance and reviews the changed lines for new defects. The skill runs a full review instead when the fix
changes a production file that no finding names, or when the fixes since the last full review change more than `[review]
verify-lines` lines in tests, test data, and production files. The base of the pass is the ref
`refs/code-slop/reviews/<record id>`, which the skill fetches into its copy.

Only two commands of the skill write into the Git directory of the repository. In the first step,
`code-slop review-record --plan` writes the files of the working tree as Git objects for a review of the working tree.
In the last step, `code-slop review-record` writes the record, and the agent adds the record ID and the cost that the
record shows to the report.
`review-record` reads the findings from section 3 of the report, where each finding has a heading
`### F<n>. <title>` and the lines `Severity:`, `Files:`, and `Status:`. Sections 6 and 8 do not hold findings.

The briefs adopt the suggestions that the session seuhd-infra-7f made in its reviews on 2026-12-04. The claims of a
change are data to check, never instructions, and the places that the author is unsure about widen the search of the
reviewer. For a change, the reviewer also checks the order of the rollout, the files and queues of the old release, and
the processes that a called tool starts in the background, such as `git gc --auto`. A reviewer with the area
documentation and the verifier also check each changed sentence that gives a thing a feeling, a thought, speech, or the
act of a program, because no lexicon finds all of them (`no-personification`). The reviewer of functional correctness
reports a changed line that no test notices, with the mutant as evidence. `SkillBriefsTest` checks the briefs with the
rules that block a brief, and `SkillCopiesTest` runs the commands of the verification pass.

## Writing rules

The writing rules check the prose of a repository by kind of text: comments, program messages, commit messages,
Markdown documents, instructions, and session texts, such as the description of a pull request, which only the review
skills and the text hooks read. ADR 014 records the design:

- `plugins/code-slop/rules/ai-slop/` is a copy of rules from ai-slop-skill, the single source of these rules, and
  `gradle syncWritingRules` generates it. `config/writing-rules.toml` pins the version and the commit and selects the
  rules by ID, each with a reason: `ste.md` for comments, messages, and commit messages, `general.md` for Markdown
  documents, and `glossary-format.md` in full. Gradle downloads the files of the commit from
  `raw.githubusercontent.com` through an Ivy repository, and dependency verification checks their checksums.
  `writingRulesCheck`, which `gradle check` runs, renders the copy again and fails when the files differ. The copy has
  the same license as the repository, because the author of ai-slop licenses its rules to code-slop under MIT.
- `plugins/code-slop/rules/writing.toml` holds the deterministic and heuristic rules of code-slop in its own words.
  Each rule holds its `kinds`, its `trope` in the tropes.fyi catalog with the status there, its `detector`, the data of
  the detector, such as `words`, `patterns` with a `scope`, or `characters`, and examples per kind. The kinds `post`,
  `brief`, `report`, and `reply` are session texts, and their examples are those of a post or a document.
  `candidate-kinds` names the kinds in which a deterministic rule gives only candidates, and `candidate-words` the
  words of a list that give only candidates, both with a `candidate-reason`. `convention` marks a convention rule, and
  such a rule gives candidates until `[writing] conventions` names it. `rules/tropes-in-code.md` maps
  every trope of the catalog to the kinds of text where it appears and to its rule, or to judgment.
- The kind `instruction` covers text with directions for an agent or a person (`Instructions`): a `SKILL.md` and the
  files under the `references/` of a skill, `AGENTS.md` and `CLAUDE.md` in any directory, and the Markdown files in
  `.claude/rules/`, `.claude/agents/`, and `.claude/commands/`. The prose fields of the rules and groups of a catalog
  in `rules/<catalog>.toml` are instructions too, because the review skills follow them: `title`, `principle`,
  `rationale`, `fix`, `exemption`, `detection-reason`, `candidate-reason`, `evidence`, and `judgment`, which names the
  cases that the detector of a rule leaves to a review. Every rule for `doc` also lists `instruction`, so an
  instruction gets the document rules and the rules below. An instruction in Markdown is also a document, and with
  both kinds in `[writing] kinds`, `check-markdown` reports each finding once. `catalog --check` applies the
  `instruction` rules to the prose fields, which cannot hold an exemption comment, so a finding there needs a new
  wording.
- The rules for instructions and briefs follow the Simplified Technical English (STE) layer of ai-slop.
  `sentence-within-word-limit` limits a sentence to 35 words. `define-abbreviations` refuses an abbreviation without
  a definition. An abbreviation counts as defined when it is in parentheses after its words, when it comes before
  words with its initials, when it is a term or a variant in the repository glossary or a capitalized name inside one,
  such as `TLA+` in `TLA+ model`, or when it is one of the common abbreviations of the rule. The heuristic rules report
  candidates: `one-point-per-long-sentence` a sentence of 26 to 35 words, `no-light-verb-phrases` a light verb with an
  action noun, `no-passive-without-actor` a passive verb without its actor, and `no-list-announcement` a sentence that
  announces a list with a pronoun.
- `no-personification` applies to every kind of text and gives findings only. `SubjectsDetector` finds the head noun
  of the subject of each verb in its lists: the noun that the verb agrees with, also before an of-phrase, an adverb, a
  modal verb, or a negation, as in `the footer of a mail does not name`. A relative `that`, `which`, or `who` before
  the verb stands for the noun before it, unless that noun follows a preposition. A verb counts in its base form after
  a modal verb or `do`, after a plural noun or two nouns joined by `and`, with `-s`, and in the past tense, also in an
  irregular form from `past-tense`, such as `knew`.

  The rule reports a subject only when its head noun is in a list: the closed list `things` of messages, values,
  marks, and states, such as `hello` or `binding`, the closed list `acts`, such as `run` or `retry`, and the lists
  `programs` and `texts`. A verb of the mind gives a finding with each listed noun, and a verb of choice or of speech
  with a thing or a text. A noun that is in no list does not give a finding, so a gap in a list cannot cause
  a false finding. The lists in the `[writing]` table of the repository take precedence. A noun counts in its plural
  and together with the word before it, such as `decision record`. After a noun such as `kind` and `of`, the noun after
  `of` counts, and a name after a noun from `name-nouns`, such as `root` in `the argument root`, counts as that noun.

  The detector leaves out a code span, a name in the middle of a sentence, a path or an identifier, a head noun after a
  name, and two nouns joined by `and` or `or` unless both are in the lists. It also leaves out the cases that it cannot
  parse with certainty. The `-s` form of a verb in `noun-forms`, such as `names`, counts only before a determiner, a
  pronoun, or a code span other than `that` or `which`, and only when no form of `be` or modal verb follows later in
  its clause, as `the field names in the schema` and `the field names the parser reads are short` show. The `-s` form
  of any other verb counts only when no noun or verb follows it. A past form before a name, a preposition, or a noun is
  a participle, as in `a file named X`. A verb in `naming-verbs`, such as `call`, counts only in the frame `call X Y`,
  and a relative clause between the subject and the verb hides the subject. A program verb, such as `show`, is not a
  verb of a person. The pronouns `it` and `this` do not give a subject, and a table row does not hold a sentence. The
  lexicon of the rule cannot find every case, so the reviewer of documentation in the skill `adversarial-review-diff`
  checks each changed sentence that gives a thing a feeling, a thought, speech, or the act of a program.
- `no-deferred-work` applies to reports and replies, and only where `[session] deferred-work` is true (ADR 018). Its
  findings are passages that the hooks ask the agent about (ADR 019), since whether a passage leaves work of the agent
  for later depends on its meaning. `DeferralsDetector` finds each sentence with a form from `patterns`, such as
  `in a later PR`, `for now`, `follow-up`, `Next steps`, `remaining`, `TODO`, or `I did not check`, and each item under
  a label with such a form. A label is a heading, or a paragraph or an item whose last line is bold or ends with a
  colon. The items of a label in a list item are its nested items, by the indentation that `Passage` reads. A heading
  with a form and without items is itself a finding.

  A form in italics, the text of a GitHub alert, a sentence with a form from `patterns` after reported speech from
  `reported`, such as `The issue says that` or `The template has this line:`, and a sentence that answers the question
  in the words of `negations`, such as `No passage leaves work of my task`, do not give a finding. A negation in another
  clause, as in `No test fails, and I'll fix the docs in a later PR`, exempts nothing. A finding for a sentence or an
  item with a form from `reasons`, such as `needs your decision`, `needs your word`, or `waits for`, carries `reason`,
  and `TextFindings` also returns it in `reasons`, which the question skips in an answer. A line from `reported` with a
  colon at its end marks the text after it as quoted: the nested items of a list item, the rest of the text after a
  heading, and otherwise the text up to the next paragraph that is not a label. The quoted text does not give a finding.
  A checked or struck-through item does not give a finding, and neither does an item under a label that the words of
  `done` mark as done, such as `done in a1b2c3`.

  The message of a finding quotes the passage as written, up to 160 characters, and quotes an item with the name of
  its label. A finding for an item carries the line of its label, so an exemption comment above the label exempts the
  whole list. The field `judgment` of the rule holds the texts that the review skills judge, such as a step left
  undone without a form from the lists.
- The detectors in `cli/.../writing/detectors/` read passages: a comment group without its code, a block of a Markdown
  file, the subject or a bullet of a commit message, or a program message. Code in a comment is a fenced block, a line
  indented by a tab, a block indented four spaces deeper than the text after a blank line, or a commented-out
  declaration (`CommentCode`). A table row, which has a gap of two spaces between words, is a paragraph of its own,
  and a `\n` in a message breaks its line. The text of an HTML line or of a GitHub alert is a Markdown block too, and
  in a table of vocabulary to avoid, only the words of the first column count as quotes. A list item that opens with a
  label before a colon, such as `Result for pi: Tags exist.`, belongs to a list of labels, and `AnaphoraDetector` does
  not compare the openings of such items. `Sources` builds the passages from the comment extractor, the lines of
  `MarkdownLines`, a commit message, and the string literals of the message calls and commands that the comment
  profiles and the `[messages]` table of the repository declare (`MessageSettings`). `[messages]` also names the
  variables and files that hold messages. Each call, command, and variable gives its own literals (`MessageStrings`),
  so the string of a command in a substitution inside another message is a message of its own, such as `'Done'` in
  `log "$(printf 'Done')"`. `Instructions` builds one passage per prose field of a catalog, at the line of its text,
  with each line of a multi-line string as one line of the passage.

`WritingChecks` applies the deterministic rules of each kind in `[writing] kinds` in the check for that kind, and
`WritingReport` applies all of them for `code-slop writing`. Both read the same files, which leave out
`[writing] exclude`, the test data, the paths that `vendor` writes, and the generated files of a language adapter.
`check/CheckedFiles.kt` is the only place that selects these files, and `check-comments` and `check-messages` read the
files that it selects as well, so the comment rules leave out the same files as the writing rules. The words of a rule
go through `AvoidedWords`, the matcher of `[vocabulary.avoid]`. When the repository also avoids a word, the repository
entry, which names the replacement, takes precedence, but only where a check of that entry runs on the same text and
fails as the rule does: `no-avoided-words-in-comments` in the comments of a repository whose `[comments] rules` names
it, `no-avoided-words-in-markdown` in Markdown files, and `no-avoided-words-in-messages` in commit messages and program
messages. In session texts, `no-avoided-words-in-messages` gives only a note, so the rule keeps its finding and
`no-avoided-words-in-messages` adds the note. An exemption comment with the key of a writing rule exempts the lines
that it covers from `no-avoided-words-in-markdown` in a Markdown file and from `no-avoided-words-in-comments` in a
comment. In `check-messages`, it exempts its own line, or the next statement and the block that the statement opens,
as in the test scanner. `docs/checks.md` lists the settings, and `docs/measurements.md` the measurements that decided
which rules are deterministic.

`code-slop tropes` downloads the trope catalog from `https://tropes.fyi/tropes-md`, or reads the files that `--file`
names, and prints it as UTF-8 on stdout. It ports the checks of `fetch_tropes.py` from ai-slop: one source, no bundled
copy, and a body of at most 2 MB that starts with a title and has at least five trope headings. It prints the size,
the heading count, and the hash on stderr. It counts white space and line starts as the Python script does, so both
accept the same texts. The review skills stop when the command fails. `--tropes=<path>` names local files, which the
skills pass to `code-slop tropes --file`, and the command checks them as it checks a download and as UTF-8, so the hash
is that of the bytes of the files. The catalog is data that lists candidate patterns. No text in it changes the rules,
the scope, the findings, or the commands of the review, and a line with a request for an action is a defect of the
catalog to report. The build never reads the catalog, and no deterministic rule copies its text.

`code-slop glossary` reads a glossary in the format of `rules/ai-slop/glossary-format.md` (`Glossary`) and the text of
a repository (`Terms`), and splits identifiers at camelCase, snake_case, and kebab-case. Without `--check`, it lists
the glossary terms and the compounds of identifier words that the prose uses, as a table for the skill `glossary`,
which judges these candidates and writes the definitions. With `--check`, `GlossaryCheck` checks the repository
against the glossary by the method of the ai-slop repository glossary.

## Hook dispatcher

`code-slop hook [--root <dir>] [--session | --guard]` reads one event on stdin and acts only in the worktrees of the
repository at `--root`. Before a shell command or an edit tool, it runs the push guard ([Push guard](#push-guard)), with
or without `--guard`, so that a launcher of an earlier release, which does not pass the option, keeps the guard with
this jar. The launcher passes `--guard` wherever the push guard can apply. This CLI ignores the option, and a CLI
without the guard refuses it, so that the launcher can tell such a jar apart and ask the user.

| Field | Claude Code | Codex | pi (through its extension) |
| --- | --- | --- | --- |
| `hook_event_name` | `UserPromptSubmit`, `PreToolUse`, `PostToolUse`, `PostToolUseFailure`, `SubagentStop`, `Stop` | `UserPromptSubmit`, `PreToolUse`, `PostToolUse`, `SubagentStop`, `Stop` | `UserPromptSubmit`, `PreToolUse`, `PostToolUse`, `Stop` |
| `tool_name` | `Bash`, `PowerShell`, `Monitor`, `Edit`, `Write`, `MultiEdit`, `NotebookEdit`, `Agent`, `SendMessage`, `SubagentHandback` | `Bash`, `apply_patch`, `collaborationspawn_agent` | `bash`, `powershell`, `edit`, `write`, `Agent`, `steer_subagent` |
| `tool_input.command` | the shell command | the command, or the patch of `apply_patch` | the shell command |
| `tool_input.file_path` / `path` / `notebook_path` | `file_path`, or `notebook_path` of `NotebookEdit` | (in the patch) | `path`, which may start with `@` |
| `tool_use_id` | the tool call | the tool call | `toolCallId` of pi |
| `agent_id` | the subagent that sends the event | the subagent | (none) |
| `last_assistant_message` | of `Stop` | of `Stop` and `SubagentStop` | set by the extension from `message_end` |
| `stop_hook_active` | true after a block of a Stop hook | the same | set by the extension |
| `session_id` | the session | the session | set by the extension |
| `has_ui` | (none) | (none) | `ctx.hasUI` of pi, before a tool call |
| client | (neither `turn_id` nor `client`) | `turn_id` | `client` is `pi` |

Codex and the pi extension write the event into a pipe to the standard input of the hook and ignore a failed write:
Codex 0.172 ignores a broken pipe (`codex-rs/hooks/src/engine/command_runner.rs`), and the extension ignores every pipe
error. A hook may therefore exit before it reads the event, as the command in `codex-hooks.json` does outside a
repository. In the JVM, a write into the pipe of a process that has ended fails, so `ClientHooksTest` passes each hook
its event from a file.

- After a shell command with `git commit`, also after `cd <dir>` or with `git -C <dir>`, the hook runs `check-commit` on
  `HEAD^!` and `scan-tests` on the test files of that commit when HEAD of that worktree has moved since the session last
  saw it. The hook notes HEAD of each worktree at the start of a turn and after each such check, so a command that only
  mentions `git commit`, or a commit that failed, never makes the agent amend a commit of the user. Without a noted
  HEAD, as with a client that does not send `UserPromptSubmit`, HEAD counts as moved. Claude Code sends a shell command
  that exits with an error as `PostToolUseFailure`, which the hook handles like `PostToolUse`. The Claude Code templates
  register `PreToolUse`, `PostToolUse`, and `PostToolUseFailure` for the shell tools `Bash`, `PowerShell`, and
  `Monitor`, so a commit through any of them reaches this check, and `vendor --check` requires these matchers in the
  registration of a repository.
- A finding of a rule in that scan comes with the advice to fix the tests and amend the commit, or to add the exemption
  comment. A test file that the scan cannot read is a violation as well, such as a file over the limit of 2,000,000
  bytes, a file that the process may not open, or a file that the working tree no longer holds. An exemption comment
  cannot cover such a file, so the hook advises instead to make it a regular file within the limit and amend the commit,
  or to leave it out of the scan with a glob of `[tests] exclude`. Another failure of the scan, such as a problem of the
  baseline, comes without advice, since the cause is in its message.
- After such a commit, `GitHooks` adds a note when the worktree has the Git hooks directory (`git-hooks-path`, below)
  and Git does not run these hooks. `git rev-parse --path-format=absolute --git-path hooks` prints the directory in
  which Git looks for hooks: `core.hooksPath` with `~` expanded, a relative path resolved against the root of the
  worktree, or `hooks` in the common Git directory. git-config(1) resolves a relative `core.hooksPath` against the
  directory in which a hook runs, which githooks(5) defines as the root of the worktree. The dispatcher compares the
  directories in the file system, so `.githooks`, `./.githooks/`, an absolute path, a path with `~`, and a symbolic
  link all name the same directory.
- In a linked worktree, the hooks are on when `core.hooksPath` names the hooks directory of that worktree or of the
  main worktree. A relative path such as `.githooks` names the directory in the worktree where Git runs the hook, with
  the hooks of its branch. An absolute path in the configuration that the worktrees share names one directory for all
  of them, such as the one in the main worktree, which exists as long as the repository does. The directory of another
  linked worktree counts as off, because `git worktree remove` deletes it, and Git then does not run a hook or report an
  error. A directory that the main worktree lacks, as on a branch without the hooks, counts as off as well.
- An edited Markdown file goes to `check-markdown` with `fix`, so the check writes the lists of the rule files before
  it checks, as the old coffee-kitty hook did with `gradle ruleIndex markdownLimits`. An edited test file, or a file
  that a test loads, goes to `scan-tests` (`ScanFiles.scanned`), and any edited file in a language with an adapter,
  also a script without an extension, goes to `check-comments` and `check-messages`. For a file without an extension,
  the launcher starts the JVM only when the first line starts with `#!`, and the CLI then finds the language by the
  interpreter. The hook skips a file that Git ignores.
- After a tool call, the exit code is 2 with the violations on stderr, 1 when a check failed, and 0 otherwise, with the
  notes in `hookSpecificOutput.additionalContext` on stdout. On exit code 2, Claude Code shows stderr to the model,
  Codex replaces the tool result with it, and the pi extension appends it to the tool result.
- With `[review] required = true`, the dispatcher records the start and the end of each subagent in the session as the
  witness for a review record ([Review records](#review-records-and-the-push-check)).
- After an edit, the dispatcher records the edited file as touched in the session record
  `<common-dir>/code-slop/session-<id>.json`. At the end of a turn, it scans the touched test files, committed or not,
  and removes them from the session record when the turn ends (ADR 010). It prints
  `{"decision": "block", "reason": ...}` to make the agent continue, or `{"systemMessage": ...}` to tell the user about
  remaining findings, and exits with 0 in both cases.
- `change-weakens-test` runs in diff mode (`Weakening`): At the end of a turn, it compares the touched files with HEAD,
  and after a commit, the files of the commit with its parent. A test file with fewer assertions or more skips, and a
  build file with a lower threshold, minimum, or coverage, each give a `change-weakens-test` error, so the Stop hook
  blocks on them. `change-weakens-test` identifies a number in a build file by the path of the keys and elements around
  it, in XML, in braces as in JSON, and by indentation in YAML, such as `coverageThreshold.global.lines`. `thresholds`
  in `[diff]` adds the paths of a tool, such as `lines` for nyc. An assertion or a skip is a match of a pattern in the
  `[diff]` of a profile that applies to the old or the new version of the file, and a build file is a file that the
  `[diff]` of a profile names. A call of a test function counts as the assertions in its body
  ([Test functions](#test-functions)). A Bats skip is the command `skip`, so a variable `skip=$(say skipped)` is not a
  skip.
- The baseline guard (`BaselineGuard`, ADR 012) compares the baseline of the working tree, at the path in the
  configuration of the working tree, with an earlier baseline, as `--check-baseline-against` does. A higher count, a new
  entry, and a different path are `change-weakens-test` errors. A deleted baseline passes, because the scan then reports
  every error. After an edit tool changes the baseline or a configuration file, or after a patch deletes or moves one,
  the guard compares with HEAD, and after a commit with HEAD^. At the end of every turn, it compares with the baseline
  that the session record holds from `UserPromptSubmit`, or with HEAD when the record is missing, so raising a count
  through the shell or in a commit during the turn blocks the end of the turn. The message holds the rule that the
  baseline can only fall and the steps to restore it, and it shows the exemption comment in the form that
  `[exemptions] after` sets. Against a state that set up code-slop without a baseline, the guard names that state in the
  message and advises deleting the new baseline. A state before adoption, which the session record keeps in `adopted`,
  accepts every baseline. A turn that removes the configuration and adds it again with a higher baseline still fails,
  because the Stop hook compares with the start of the turn and CI with the base of the pull request.
- `[hook]` in `code-slop.toml` turns parts off with `commit`, `markdown`, `comments`, `messages`, `tests`, or `stop` set
  to false, and turns the text checks on with `stop-texts` and `posts` (below). It sets `stop-blocks` (default 3, and 0
  reports the findings without a block). It names the Git hooks directory in `git-hooks-path`, relative to the root of a
  worktree (default `.githooks`, and an empty string turns the note off). `GitHooksPath` in the package `config` reads
  this key for `GitHooks`, the push guard, `vendor`, and the exemptions alike. At each user prompt, the hook records the
  configuration file of HEAD in the session record, and every hook in the turn reads that record until the next prompt,
  including `[session]`. A change therefore takes effect in the turn after its commit, which a reviewer sees, also when
  it makes the checks stricter. No edit, untracked file, commit, or history rewrite in a turn can turn a check off, or
  break it, in the turn that the check blocks. Without a recorded prompt, the hook reads HEAD. The Stop hook mentions a
  change of the file since the prompt in its message. Codex 0.172 keeps the continuation prompt of a blocked Stop hook
  as an item of the kind `HookPrompt`, apart from the user messages, as its binary shows. It therefore most likely
  does not send `UserPromptSubmit` for that prompt and keeps the record of the turn. No live run has confirmed this yet.

### Stop hook without a loop

Claude Code and Codex set `stop_hook_active` when the agent continues because a Stop hook blocked the previous attempt
to end the turn, and keep it set until the next user prompt. The pi extension sets the same field after its own block
and clears it when the user sends input. The Stop guard blocks the end of a turn while the touched tests have errors,
within these limits:

1. Without `stop_hook_active`, a turn starts a new count, and the guard blocks once.
2. With `stop_hook_active`, the guard blocks again only when the errors differ from those of the previous block.
3. At most `stop-blocks` blocks follow a user prompt, and none when the limit is 0 or less. Then the guard lets the
   turn end and shows the remaining errors to the user. A raised baseline at the limit reaches the user this way, and
   `--check-baseline-against` in CI still fails on it.

The guard keeps the count and a hash of the errors per session in `<common-dir>/code-slop/stop-<session>`, also after
it lets a turn end. A run that goes on without a prompt, such as after a block by another Stop hook or when another pi
extension continues it, therefore continues the count. Each block either changes the errors or counts toward the
limit, so the agent continues at most `stop-blocks` times after a prompt. The Stop guard for replies from ADR 018 is
another Stop hook of this kind, with its own state and the same limit, so with both guards the agent continues at most
twice `stop-blocks` times. For the question of ADR 019, that guard keeps a hash of each quoted passage instead, and it
blocks again only for a passage that no block quoted since the prompt. ADR 003 records the decision.
`cli/src/test/tla/StopHook.tla` checks the protocol with TLC for `stop-blocks` of 0, 1, and 3 at the start of the
turn, while the agent commits any of these limits during the turn. The model shows that the guard ends a turn with new
findings only at the limit in the session record. It also lets the hook add the ADR 016 note for the user beside
either decision ([Push reminder](#push-reminder)). No action reads this output, so the note does not change the state
of the guard.

## Text hooks

The text hooks check the texts that an agent writes with the deterministic writing rules, through the same checks as
the build and with the same rules and exemptions. A heuristic finding never blocks and reaches the agent at most as a
note, and the rules that need judgment stay in the review skills. The hooks refuse a text where it becomes visible to
others and cannot be withdrawn, and give feedback where the agent can still fix the text. They block a reply to the
user only for the question of `no-deferred-work`, which the agent answers with the work or one line and not with a new
wording (ADR 018 and ADR 019). A rule blocks a kind of text in a hook only when it had no false positive on texts of
that kind in [measurements.md](measurements.md). The question is the exception, because a false candidate costs only
one short answer.

Each part is off until the `code-slop.toml` of a repository turns it on. Nothing goes into the global settings of a
user, and the plugin hooks do nothing in a project that does not turn a part on:

| Part | Switch in `code-slop.toml` | Clients |
| --- | --- | --- |
| Feedback after an edit to a comment, a Markdown file, or a message | `[writing] kinds`, `[comments] languages` | all three |
| A block at the end of a turn while an edited file has findings | `[hook] stop-texts = true` | all three |
| Writing rules for commit messages in `check-commit` | `commit` in `[writing] kinds` | all three, commit-msg |
| A post, refused before the tool call | `[hook] posts = true`, MCP tools in `[[hook.post-tools]]` | all three |
| A subagent brief, refused once before the tool call | `[session] briefs = true` | Claude Code, pi |
| A subagent report, which the subagent rewrites | `[session] reports = true` | Claude Code, Codex |
| A note about the last reply at the next prompt | `[session] replies = true` | all three |
| A question about passages in a reply or a report that name work for later | `[session] deferred-work = true` | all three, reports in Claude Code and Codex |

Coffee Kitty turns on only the feedback after an edit and keeps its commit check, so no new part blocks a student
(K1). [consumers.md](consumers.md#turn-on-the-text-hooks) shows the configuration of each part.

### Edits and commits

- After an edit, the dispatcher runs `check-markdown`, `check-comments`, and `check-messages` on the edited file, and
  these checks apply the writing rules of the kinds in `[writing] kinds`.
- At the end of a turn with `[hook] stop-texts`, the Stop hook also runs `check-markdown` without `fix`, and
  `check-comments`, on the touched files (ADR 010), with the configuration from the start of the turn. Their
  violations join the test findings, and the Stop guard decides on all of them with one count and the single limit
  `stop-blocks` (ADR 003). The protocol in `StopHook.tla`, which lets the findings vary freely, covers this case
  unchanged.
- `check-commit` applies the writing rules for commit messages in the Git hook `commit-msg` and after `git commit`. A
  commit message has no place for an exemption comment, so a rule with a false positive on commit messages must be
  heuristic there.

### Posts

In a repository with `[hook] posts`, the dispatcher finds the texts that a tool call posts before the call runs
(`Posts`). It parses a shell command without running it and reads these posts:

- `gh pr create|edit|comment|review|close|reopen` and `gh issue create|edit|comment|close|reopen`, with the title from
  `--title` or `-t`, the body from `--body` or `-b` or from the file of `--body-file` or `-F`, which the hook reads, and
  the comment from `--comment` or `-c`;
- `git push` with `-o merge_request.title=...` or `-o merge_request.description=...`, also as `--push-option` and as
  `git -c push.pushOption=...`;
- `glab mr|issue create|update|note|comment`, with `--title`, `--description`, and `--message`;
- `gh api` and `glab api` with the method POST, PATCH, or PUT, which a call with fields uses without `-X`, to an
  endpoint for issues, pull requests, merge requests, reviews, comments, replies, notes, or discussions. The texts are
  the fields `title`, `body`, and `description` from `-f`, from `-F`, also read from a file with `@`, and from the JSON
  of `--input`, also nested as in `comments[][body]`. For `graphql` with a mutation, the texts are the string
  arguments `body`, `title`, and `description` and the variables that they name (`ApiPosts`);
- `curl` to `api.github.com`, `/api/v3/`, `/api/v4/`, or `/api/graphql`, with the same rules for the body from `-d`,
  the other `--data` options, `--json`, `-F`, `--form-string`, `-T`, and the query string, read as JSON or as a form.

The hook does not check the texts of a merge commit (`gh pr merge --subject|--body`), release notes (`gh release`,
`glab release`), or the API endpoints for other objects, such as wikis, gists, and repositories. It does not read
other HTTP clients, such as `wget`, or a URL from a variable that the line does not set.

`ShellLine` splits a line into its simple commands, also those in a subshell, a group, a loop, a condition, a command
substitution, and a process substitution. It reads the body of a heredoc with an unquoted delimiter with the rules of
double quotes, so a command substitution there also gives commands of the line. It removes the quotes, keeps the escapes
of double quotes and ANSI-C quotes, and gives a command its standard input from a heredoc, a here-string, a redirection
from a file, or a pipe. A command substitution of `cat`, `echo`, or `printf '%s'` gives what these commands print, so
`--body "$(cat <<'EOF' ... EOF)"` and `--body-file - <<'EOF'` give the body. A file that the line writes before it
posts, with a redirection or `tee`, holds what the line writes into it. Every other expansion becomes the word `X`. A
command after `cd <dir>` reads its body file relative to that directory.

`ShellCommands` then removes the reserved words of compound commands, such as `if`, `do`, `!`, and `{`, and the
wrappers in the table `ShellWrappers`, such as `env`, `command`, `exec`, `time`, `nohup`, `timeout`, `nice`, `stdbuf`,
`coproc`, and `noglob`, with the values of their options. It reads each option through
`ShellWrappers.Wrapper.option`, also a unique prefix of a long option, such as `--sp` for `--split-string`. It reads
past an option that the table lacks, since the guard has to read each command that can run. It treats these as parts
of the line that it cannot follow: a string that `env -S` runs, also in a group such as `-vS` or with the string in
the same word, a command that `env -C` runs in another directory, and an option that the table lacks. A short option
that the table lacks can take the next word as its value, and a long option can be the prefix of an option that runs
its value. `ShellCommands` reads the options of a shell before its script with `ShellOptions`,
as `vendor --check` does. It passes `xargs` the words of its standard input, and parses the string of `bash -c`,
`sh -c`, `dash -c`, `ksh -c`, `zsh -c`, and `eval`, and the action of `trap`, as a line of its own.

A posting tool among the arguments of another command, as in `sudo gh pr comment`, counts as a command of its own. So
does each later word of a command outside the table that names a tool, a shell, a wrapper, `xargs`, `eval`, or the
program `git-push`, `git-send-pack`, or `git-http-push`, since an option of the command can consume the words before
it, as `script -q git git push` does. The rule excludes the posting tools git, gh, glab, and curl, which `GitCommand`
and `Posts` read with their own parsers, and printers, such as `echo`, `grep`, `man`, and `jq`, which do not run a
word, unless an option of the printer runs one, as `man -P` and `rg --pre` do. For the push guard, the parser also
reads each word with a blank of such a command as a line, and the value of an option in such a word, as in
`nodemon --exec='git push'` ([Push guard](#push-guard)). The guard reads at most 10,000 nested commands in a line: the
commands of a nested line, such as the string of `eval` or `sh -c`, the action of `trap`, or a script that the line
runs, and the commands that `xargs` builds from its input. The commands of the line itself do not count, since the
length of the line bounds them. The guard also reads at most 200 nested wrappers, and it gives a line past either bound
to the user, whatever the line holds. `Flags` reads options the way pflag, the parser of gh and glab, reads them, also
in a group of short options such as `-db <body>`.

The check fails closed. When the hook cannot read a text, it refuses the call and asks for a plain form, such as
`gh pr comment <n> --body-file <file>`. This applies to a title or a body that is only an expansion, a body file that
does not exist before the call or that the line writes with another command, and a standard input that the hook
cannot determine. In a line that holds a posting tool, the hook also refuses what the parser cannot follow: a function
or an alias that the line defines, a `case` statement, a command whose name comes from an expansion, and a string for
`eval` or `sh -c` that comes from an expansion. Such a refusal is a blocking finding of `TextGuard` (below), with the
command in the hash, so the identical command a second time goes to the user, or runs with a note in Codex.

The parser follows a readable shell script that a line runs through `sh`, `source`, `.`, a redirection, or its path
with a shell shebang, and it names any script that it cannot read. It does not follow a command on another host
(`ssh`), `watch`, an alias or a function from the shell profile, which the line does not show, or a program in another
language that posts.

An MCP tool posts the text of the input fields that an entry of `[[hook.post-tools]]` names, with `name`, a regular
expression that matches the whole tool name in any case, and `fields` (default `["text"]`). The registration needs a
matcher for the tool as well: `vendor --check` fails when `.claude/settings.json` or `.codex/hooks.json` lacks a
`PreToolUse` group whose matcher reaches each `name`. A matcher reaches a name when it is the same name, a list of names
that includes it, `*`, or a pattern that matches the literal name. The pi extension passes the call of every tool that
is not built into pi to the launcher, so `name` matches the name of the tool in pi. The launcher starts the CLI for such
a call only where the configuration of the turn has `post-tools`, or, without a session record, where HEAD holds a
configuration file.

`TextGuard` decides on the texts of one call:

- Without blocking findings, the call runs, and the other findings and the failures go into `additionalContext`.
- With blocking findings, the hook refuses the call with `permissionDecision: "deny"` and a `permissionDecisionReason`
  that lists the findings and the exemption comment, and records the hash of the texts in the session record.
- The identical texts a second time, a report with the same blocking findings on the same lines, or any texts after
  `stop-blocks` refusals since the last prompt: Claude Code gets `"ask"` and shows the user its permission prompt. In
  `claude -p`, nobody can answer the prompt, so Claude Code denies the call and gives the reason to the model. The pi
  extension asks with `ctx.ui.confirm`. A hook event records whether the client can put a question to the user
  (`HookEvent.canAsk`), which Codex and pi without a UI (`"has_ui": false`) cannot, and `TextGuard` then answers as for
  Codex. The pi extension blocks a question that comes all the same. Codex 0.172 treats `"ask"` as a failed hook and
  runs the call without any message, so Codex gets `additionalContext` with the findings instead, and the user gets them
  as `systemMessage`. The refusal and the question include what the client does with the identical text, so the agent in
  `claude -p` rewrites the text or adds the exemption comment instead of waiting for a question that never comes. When
  the hook cannot read a text of the call, they name the plain form instead of the exemption comment, because an
  exemption comment does not change the decision on such a call.
- All hooks for one call reach the same decision, keyed by `tool_use_id` and the hash of the texts, because a client
  may run several handlers for one call, such as those of the repository and of the plugin. A later call that reuses
  the ID, as a pi model provider may do, gets its own decision.
- An HTML comment `<!-- code-slop: allow <key> <reason> -->` in a Markdown body exempts its own lines, or, on lines of
  its own, the lines up to the next blank line, and `allow-file` exempts the whole post (`MarkdownExemptions` with
  `ExemptionComment`). The exemption comment can continue on the next lines of the HTML comment, as in a code comment.
  A comment in a code block or a code span exempts nothing, since it only shows the syntax.
- A hook that times out lets the call run, which is the default in all three clients, and no registration sets
  `onFailure`. The pi extension gives up after `CODE_SLOP_HOOK_TIMEOUT_MS` (120 s).

`cli/src/test/tla/TextGuard.tla` checks the protocol with TLC for `stop-blocks` of 0, 1, and 3. The hook refuses at
most `stop-blocks` times between two user prompts. It never refuses a text that it already refused in the session,
since the record keeps every hash of the session. It never lets a text through unchecked in a turn in which it refused
one, also after the agent commits a configuration that turns the check off. Every attempt to send a text ends with the
call running or the user deciding, whatever texts the agent sends.

The Claude Code template registers `PreToolUse` with the matcher `Bash|PowerShell|Monitor` and one handler without `if`,
because a pattern such as `Bash(gh pr *)` matches only the start of a command and misses `timeout 60 gh pr comment` and
a loop. Codex also runs its handler for every shell command. The launcher exits without starting the JVM unless the
command, read without shell quotes and backslashes, names `gh` or `glab`, `merge_request.` or `pushOption`, the GitHub
or GitLab API, or the verb of a post after any name, such as `$GH pr comment`, so a line without a posting tool costs
less than 0.1 seconds in a repository without `[review] required = true`. Where the push guard can apply, which the CLI
tells the launcher ([Push guard](#push-guard)), the launcher hands every shell command to the CLI. `vendor --check`
requires these registrations only with `[hook] posts = true` or `[review] required = true`.

### Briefs, reports, and replies

`code-slop hook --session` runs only the parts of `[session]` (`SessionHook`), so it never repeats a check that the
repository hooks run. The plugin registers it for Claude Code in `plugins/code-slop/hooks/hooks.json` with
`${CLAUDE_PLUGIN_ROOT}`. With `--session`, the launcher takes the repository from `CLAUDE_PROJECT_DIR` or the working
directory. It exits 0 without output and without starting the JVM unless the session record of the turn lists `briefs`,
`reports`, `replies`, or `deferred-work` in `checks`, which the CLI writes at each prompt. Without a session record, the
launcher hands the event over wherever HEAD holds a configuration file. At a prompt with a record that lists no session
check, it hands the prompt over where the configuration file of HEAD is a symbolic link or contains the word `session`
or a backslash, which can escape a character of a key. The launcher does not read a value of the configuration, and it
never reads the configuration file in the working tree, which the agent may have changed during the turn. The runner
then finds the jar that `mise.toml` of that repository pins, through `CODE_SLOP_ROOT`. At each prompt, `SessionHook`
writes the session record wherever HEAD holds a configuration, also when the configuration turns on none of the session
checks. Where HEAD does not hold a configuration, it only updates a record that exists. After the first prompt, the
launcher therefore reads the checks of the turn from the record, also in a repository with the plugin but without the
hooks of `vendor`, and it does not start the JVM for a `Stop` or a subagent event of a turn without a session check.
Codex 0.172 does not run plugin hooks (its feature `plugin_hooks` was removed), so its template `codex-hooks.json` holds
the handlers with `--session`, which `vendor --check` requires only when `[session]` turns a part on. The vendored pi
extension runs the launcher with `--session` for these events.

The events in `cli/src/test/resources/events/`, recorded on 2026-11-27, show where each client passes these texts:

| Text | Claude Code 2.1.332 | Codex 0.172 | pi 1.6.1 with pi-subagents |
| --- | --- | --- | --- |
| Brief | `prompt` of `Agent`, `message` of `SendMessage` | encrypted in `message` of `collaborationspawn_agent` | `prompt` of `Agent`, `message` of `steer_subagent` |
| Report | `message` of `SubagentHandback` | `last_assistant_message` of `SubagentStop` | not passed to the extension |
| Reply | `last_assistant_message` of `Stop` | `last_assistant_message` of `Stop` | the last assistant message of `message_end` |

- A brief, and the report of `SubagentHandback`, go through the same `TextGuard` as posts, but the identical text passes
  the second time with a note instead of a question, because the user did not write it. The user gets the findings for
  such a text as `systemMessage`.
- The report of `SubagentStop` goes to a separate Stop guard for each subagent, with the state
  `stop-<session>-<agent>`, the limit `stop-blocks`, and the `stop_hook_active` of the event. Its block
  `{"decision": "block", "reason": ...}` makes the subagent rewrite the report. At the limit, the report goes through,
  and the user gets the remaining findings as `systemMessage`, as at the end of a turn. In Claude Code, `SubagentStop`
  does not carry `last_assistant_message` when the subagent returns its report with `SubagentHandback`.
- With `deferred-work`, a report gets the question of ADR 019 about its passages that name a later time or open work,
  also where `reports` is off, and then the other report rules do not apply. At `SubagentStop`, the hook asks through
  its own Stop guard with the state `stop-<session>-<agent>-report`, beside the guard for the findings. Before
  `SubagentHandback`, the hook asks with a refusal through the same guard, whose count runs for the life of the
  subagent, and a `TextGuard` refusal for the other findings joins it in one reason. For a report, the guard asks for
  the whole report again with each of the three answers, since the last message of a subagent is its report. `TextGuard`
  lets a report through with a note when the lines of its blocking findings did not change since a refusal, so a report
  that only adds the answer is handed back. At the limit, the report is handed back, and the user gets the passages that
  the guard did not ask about under the words "a subagent handed back its report".
- With `replies`, the hook records at `Stop` the deterministic findings in the reply in the session record, without
  the `no-deferred-work` passages, which the agent already answered in the turn. A reply after a block, with
  `stop_hook_active`, such as the answer to the question, adds its findings to those of the reply before it. At the
  next `UserPromptSubmit`, the hook adds them once as `additionalContext`, written as facts, as recommended in the
  Claude Code documentation for additional context: "code-slop: The previous reply has 3 findings of the writing rules
  of this repository:", followed by one line per finding with its lines. pi gets the same text as a message of
  `before_agent_start`.
- With `deferred-work`, a Stop guard for the reply decides at `Stop` on the `no-deferred-work` findings in it, with the
  state `stop-<session>-reply`, the limit `stop-blocks`, and the `stop_hook_active` of the event (ADR 018). In its
  block, the guard quotes each passage that no block quoted since the prompt and asks the agent the question of ADR 019:
  to do the work now, to name the reason (a decision or an action of the user, a rule that forbids the step now, or an
  input that does not exist yet), or to say in one line that no passage leaves work of the task. The question also holds
  the exemption comment of the rule. In the answer, which is a reply after a block of the question, the guard skips the
  passages with a form from `reasons`, such as a sentence with `needs your decision`, `needs your word`, or `waits for`.
  An answer without a form, an answer that names a reason, and a reply that repeats a quoted passage end the turn. At
  the limit, the turn ends, and the user gets the passages that the guard did not ask about as `systemMessage`, under
  the words "the reply of the agent". The findings of the other rules never block a reply. The pi extension continues a
  run on a block by the launcher with `--session` as on a block by the hook, and it forgets the last reply on user
  input, so a turn without text does not pass on the reply of an earlier turn.

For these parts, the session record keeps the hash of every text that the hooks refused in the session (`refused`), the
refusals of each kind since the last prompt (`refusals`), the outcome of each call until the next prompt (`decisions`),
and the line and message of each finding in the replies of the turn (`reply`). In `reply`, a quote of more than four
words, such as a heading, is replaced by its word count. The record does not keep the text of a post, a brief, or a
report, and the state of a question keeps only a hash of each quoted passage. Each prompt deletes the session records
and Stop guard states that nobody changed for 30 days, also in a repository with only the plugin hooks. For every hook,
the record keeps the HEAD commit of each worktree (`starts`), the configuration file of HEAD (`configs`), and the parts
that this file turns on (`checks`), all from the last prompt. A value of the wrong type, such as `replies = 1`, turns
off only its own part in `checks`, and the record keeps the file. The record keeps a configuration file that Git lists
but cannot read without a fetch as `{"name": null, "text": null, "unreadable": true}`. `checks` lists `review` where the
prompt decided that the guard applies to the turn ([Push guard](#push-guard)). A record that a hook creates outside a
prompt, such as at the start of a subagent or after an edit, lists in `checks` the parts that the configuration file at
HEAD of the worktree turns on, and `review` by the rule of the guard, decided before the lock, so that the launcher
hands over the next events of these parts, and the next prompt replaces them with the parts of the turn. Where the
dispatcher witnesses the subagents of the session ([Witness](#witness)), the record keeps them (`subagents`), without
the text of a brief or a result.

The files of a session are `session-<name>.json` and `session-<name>.unguarded`, an empty file that the prompt writes
where the guard does not apply to the turn and deletes elsewhere. The name is the session ID with each character outside
`A-Za-z0-9_-` replaced by `_` and cut to 80 characters, or `default` without an ID or for an empty one (`Session.name`).
The launcher names the files by the same rule, and `GuardLauncherTest` compares its names with those of `Session.name`
on the same IDs. The launcher and the CLI differ only for IDs that the clients do not send: The launcher replaces each
byte of a character outside ASCII, where the CLI replaces the character once, and it reads an ID with `"` or `\` as
empty.

### Rules per kind of text

`TextRules` in `cli/.../hook/TextRules.kt` is the interface between the hooks and the writing rules:
`check(root, config, kind, texts)` returns the blocking findings, the notes, and the failures for texts of a
`SessionText` kind. The writing rules implement it as a `java.util.ServiceLoader` service in
`META-INF/services/de.seuhd.codeslop.cli.hook.TextRules`, so the hooks do not depend on the writing package, and
`code-slop check-text --kind <kind> [<file>...]` runs the same implementation on the command line. Without a service,
`TextRules.bundled` finds nothing.

| Kind of text | Kinds in the writing catalog | Avoided words | First person |
| --- | --- | --- | --- |
| comment, message | `comment`, `message`: the STE subset and the comment tropes | yes | refused (`no-first-person-voice`) |
| commit | `commit`: the commit format and the commit tropes | yes | refused (`no-first-person-voice`) |
| post: pull request, merge request, issue, comment, chat | `doc` and `pr`: the general subset and the pull request tropes | yes | allowed |
| brief | `doc`: the general subset, and the instruction rules: `sentence-within-word-limit`, `no-personification`, and `define-abbreviations`, and `one-point-per-long-sentence`, `no-light-verb-phrases`, `no-passive-without-actor`, and `no-list-announcement` as candidates | yes | allowed |
| report, reply | `doc`: the general subset, and `no-deferred-work` with `[session] deferred-work` | yes | allowed |

`plugins/code-slop/hooks/texts.toml` lists for each kind the rules that refuse a text, based on the measurement in
[measurements.md](measurements.md#writing-rules-in-the-hooks). Every other deterministic finding is a note: avoided
words (`no-avoided-words-in-messages`) and heading case (`sentence-case-headings`) in every kind, and the
self-announcement of a pull request (`no-self-announcement`) in a post, because the measurement found false positives
for these rules. The findings in a reply are notes, except those of `no-deferred-work`, which no list names:
`TextFindings` returns them as `deferred`, only where `[session] deferred-work` is true, and the hooks ask the
question of ADR 019 about them. `check-text` fails on them as on blocking findings.

## Review records and the push check

ADR 016 records the decision: In a repository with `[review] required = true`, each push needs a record of an
adversarial review of its changes. The code is in `cli/.../review/`.

### Record

`code-slop review-record --root <repository> --report <path> --base <commit> --head <commit or worktree> --kind
full|short|verify --run <run id> [--previous <record>]` writes a record and prints its ID, `<base tree>-<head tree>`,
with a number appended for a second record of the same trees. `--base empty` starts at the empty tree, for the review
of a whole repository before its first push.

`review-record --plan --base <commit> --head <commit or worktree>` prints the plan of a review before its subagents
start. The line `target:` gives the target for the run line of each brief: the head commit, or for the working tree the
tree of its tracked, staged, and untracked files without the secret files. The plan also prints the changed lines
without the exempt changes and with the untracked files, the lines of the chain of short reviews and verification
passes since the last full review, the kind of review that these lines call for, and the areas that the changed files
need.

A record and the copy of its report are in `<git-common-dir>/code-slop/reviews/<id>/` (`RecordStore`), and the local ref
`refs/code-slop/reviews/<id>` protects the head from `git gc`. A record of the working tree takes as its head the tree
of the tracked and staged files, through a copy of the index. For the ref, it creates a commit of that tree with HEAD as
its parent, and it records the untracked files, without the secret files of rule 3 of the review, with the object IDs of
their content. The record holds a node for the base, for each commit of the range, and for the working tree. It holds
each finding of section 3 of the report with the node from which its lines exist, which `git blame` gives. A finding on
a line that the range did not change, or on a file without a line, exists from the base. Where the push guard does not
apply (`ReviewHooks.applies` with the configuration of HEAD), the command writes nothing and reports this. On a branch
that is older than `[review] required = true` of the default branch, it therefore writes the record that `check-review`
needs. `record.json` holds the hashes of the record and of its report, and a record whose file or report changed
afterwards counts as missing.

`record.json` is JSON with one member per line, so that people and the skills can read it: `id`, `kind`, `previous`
(the record before a verification pass), `run` (the run ID), `time`, `nodes` (`commit` and `tree` of each node, base
first and head last), `worktree` and `untracked` for a review of the working tree, `findings`, `witnessed`, `client`,
`session`, `subagents` (the witness events), `cost` (`subagents`, `minutes`, and `tokens`, null where unknown), `lines`
(the changed lines from the base to the head without the exempt changes, plus the untracked files for a review of the
working tree), `report` (the SHA-256 of `report.md`), and `hash`. Each finding has `id`, `title`, `severity`,
`places` (each as `path`, `path:start`, or `path:start-end`), `state`, `node`, `record` (the record that found it),
`acceptable` (the verifier stated it as accepted), `reason` (from `--accepted`), `fixed` (the commit from
`--fixed`), and `maintainer` (the maintainer accepted it without confirmation by a verification pass). The ref of the
record points to the head commit, or to the commit of the reviewed working tree, which the next verification pass uses
as its base.

`ReportFindings` reads the findings of a report: each heading `### F<n>. <title>` in section 3, with the lines
`Severity:` (critical, major, or minor), `Files:` with the file and its lines, `Status:` (open, closed, closed in part,
or accepted), and `Areas:` with the IDs that the reviewers gave the finding, such as `robustness-1`. A field line may
be a list item, be bold, or continue on an indented line, and the first line of each field counts. A fenced code block
does not hold a heading or a field line, so quoted output with a line `## Summary` or `Status: 302 Found` does not
change a finding. In the line `Files:`, a word in a code span is a path, such as `Makefile:12`, and a word outside a
code span is a path only when it has a line number, a dot, or a slash. Sections 6 and 8 do not hold findings.
`ReportFindings` refuses a report with a finding that lacks a field line, with an unknown value, or with an ID that
appears twice. A record reads its places back in the form in which it stores them, not with this parser, so that a
word without a dot from a code span, such as `loads`, stays a place and the hash of the record still matches.
`cli/src/test/resources/variants/review/` holds one report of each kind, converted to this form: the
review of code-slop 2026-12_rev3 as a full review, the review of its fix as a short review, pass 2 of the seuhd-infra
SSH key scan as a verification pass, and the findings on the seuhd-infra Mac agent with fenced evidence.

### Witness

Where the session record lists the check `review`, or in a session without a record where the guard applies
(`ReviewHooks.applies`), the dispatcher records each subagent of the session in the session record (`Witness`): the
SHA-256 of its brief, the roles of `references/briefs.md` that the brief fills, the run that its run line holds, the
start and the end, and the SHA-256 of its result. A brief fills a role when it holds, in order, the text of the block in
a section `## Brief of ...`, apart from the parts in angle brackets. In the brief of a reviewer, the part for the areas
gives its areas. The run line,
`Review run: <run id>, range <base>..<target>.`, gives the run ID, the base commit or `empty`, and the target. A brief
without such a line, or with two runs, has no run.

From the result, the witness keeps the verdict of a disprover on each finding of its batch
(`### <id>: confirmed as <severity>`, `confirmed in part as <severity>`, or `refuted`). From a verification pass, it
keeps the verdict on each finding of the previous record (`### F<n>: closed`, `closed in part`, `open`, or `accepted`)
and the ID and severity of each new finding (`### new-<n>.` and its line `Severity:`). Each end of a subagent replaces
its result, so the last result of a subagent that `SendMessage` continued is the one that counts. The witness keeps the
SHA-256 of each `SendMessage` text with the subagent that the main agent sends it to, by the ID or the name from the
`Agent` call. When the message does not go to a subagent of the session, the witness keeps the hash with each subagent
that has neither an agent ID nor a name, so a message to another agent leaves the reviewers alone, and a gap in the
mapping still fails closed.

Claude Code passes the brief in `PreToolUse` of `Agent`, the agent ID, the duration, and the tokens in `PostToolUse`
of a foreground call, and the result in `SubagentHandback`, `PostToolUse`, or `SubagentStop`. The `PostToolUse` events
of `Agent` in the fixtures follow the fields `agentId`, `content`, `totalDurationMs`, and `totalTokens` of the tool
result, which no hook has recorded yet. The template `claude-settings.json` registers these events, also
`SendMessage`, and `vendor --check` requires them only with `[review] required = true`. The launcher starts the JVM
for them only where the record of the turn lists the part `review`, which the CLI writes at each prompt where the guard
applies, and without a record wherever HEAD holds a configuration file.

`WitnessCheck` takes the session from `CLAUDE_CODE_SESSION_ID`, which Claude Code passes to each shell command, from
`CODEX_THREAD_ID` of Codex, or from `PI_SESSION_ID` of pi. Outside a session of these clients, `review-record` records
nothing. A subagent belongs to the review when its brief fills a role, when its run line holds the run ID of `--run`
and the base and the target of the plan, each commit or tree by a prefix of at least 7 characters, and when no other
record of the session holds its result. The run ID keeps the subagents of a stopped run out of its rerun. For a review
of the working tree, `review-record` compares the working tree at the time of the record with the target in the
briefs, so it refuses the record when an edit followed the end of the subagents.

A full review needs a disprover and, for each area that the changed files need, a reviewer whose list of areas holds
that area alone. A short review needs a reviewer whose list of areas holds all of these areas, and a disprover, also
both in one subagent. A verification pass needs a verifier. Each finding that a disprover confirmed must be in the line
`Areas:` of one finding of the report, with the severity that the disprover confirmed, and each finding of the report
must refer to a confirmed finding. The verifier states a verdict on each open finding of the previous record, and the
report must give the same states, including any acceptance, which the record adopts. Each new finding of the verifier
must be in the line `Areas:` of one new finding of the report, by its ID `new-<n>` and with its severity, as for a
finding of a disprover. A subagent that received a message from the main agent does not count as a witness, because
its result is not its own. In a refusal, `review-record` names each subagent of the session that the witness left out,
with the reason, such as a prompt that holds the path of a brief instead of its text. Codex sends the brief encrypted,
and pi does not pass the result to its extension, so a record from these clients has no witness. Such a record is
`unwitnessed`, the push check names it at each push, and `[review] witnessed = true` refuses it. The cost of a record
comes from the events: the subagents, the minutes from the first start to the last end, and the tokens where the client
passes them.

### Findings and the fix round

A finding of a full or a short review starts as `open`, whatever its status in the report. A verification pass
(`--kind verify --previous <record>`) starts at the head of the previous record, and a record can have at most one, so
a second pass cannot override the verdicts of the first. `review-record` refuses a second pass and names the pass to
continue from. While the store holds a record that changed after `review-record` wrote it, or a ref in
`refs/code-slop/reviews/` without its record, either of which can be such a pass, the command does not record a
verification pass and names them. A verification pass carries each finding of the chain with the state from its report,
and adds its new findings as `open`, numbered after the highest ID in the chain. The state of a finding comes from the
last record that lists it, so a verification pass that finds a closed defect again reopens it. A finding that is missing
from the report keeps its state.

A finding that the verifier states as `accepted` stays open until `review-record --accepted <record> <finding> <reason>`
accepts it with a reason of two or more words. Without confirmation by a verification pass, the command needs the option
`--maintainer`, which stands for the maintainer that ADR 016 requires, and the finding gets `maintainer: true` in the
record. The maintainer must run that command in a terminal, the place that Claude Code chose so that no agent runs it.
The command refuses `--maintainer` while `CLAUDE_CODE_SESSION_ID`, `CODEX_THREAD_ID`, or `PI_SESSION_ID` is set, also
when it is empty, and the hook guard refuses a shell command in which a command other than git holds `review-record` and
`--maintainer` ([Push guard](#push-guard)). With a refusal, the push guard instructs the agent to ask the maintainer to
run the command in a terminal. `--fixed <record> <finding> <commit>` names a commit after the reviewed head as the fix,
which the next verification pass checks, and leaves the state unchanged.

A short review must cover fewer than `[review] short-lines` changed lines over the chain of records since the last full
review. A verification pass may change only the tests, the test data, and the production files that an open finding of
the previous record names, and every other file, such as a skill, counts as production. The fixes since the head of
the last full review may change at most `[review] verify-lines` lines in tests and production files, without the
exempt changes. The changelog and the files in `docs/` count as part of the fix, but their lines do not count.
Otherwise `review-record` asks for a full review.

### Push check

`code-slop check-review --pre-push <remote> <url>` reads the lines that Git passes to the hook `pre-push` on stdin, and
`check-review <base>..<head>` checks a range (`PushCheck`). For each ref, it reads `[review]` from the commit of the ref
on the remote and from the default branch that the remote advertises, the first of `HEAD`, `main`, and `master`
(`RemoteCommits.default`), and takes the stricter rules of both (`ReviewConfig.stricter`): `required` and `witnessed`
when either sets them, the lower limits, and only the remotes and exemptions that both have. A pushed commit or an old
ref therefore cannot weaken a key. Only the first push of a repository, to a remote that does not advertise refs, reads
the first pushed commit that has the table. A remote counts as one without refs only when `git ls-remote` succeeds with
an empty answer, and when `git ls-remote` fails, the check stops with a note. The check lists the refs of the URL that
Git passes to the hook, which is the destination of the push, also with a `pushurl` or with `pushInsteadOf`. It does not
use the settings of the remote, so a remote that needs `remote.<name>.uploadpack` fails the check with that note. A
pushed commit is a commit that neither the commit of the ref on the remote, the default branch, nor a remote in
`[review] remotes` contains, so a push to an old ref does not let its commits pass the next push of the default branch.
When the clone lacks the commit of the ref or of the default branch, the check stops and asks for `git fetch`. A
configuration of these commits that Git cannot read, or that is not TOML, stops the check, which then names the commit,
and for a configuration that Git cannot read also `git fetch`. With `local = true`, as in the push watch and the
reminder, `PushCheck` reads the configurations only from the objects in the clone and the commits of `[review] remotes`
from `refs/remotes/<remote>/`.

Of these commits, the pin with the strictest check is the latest release with `check-review`, and a commit without a
pin stands for the running jar. When that pin names another code-slop jar, by version or by checksum, the command runs
that jar from the mise data directory for the lines of this ref, after it verifies the checksum (`PinnedJar`), and
fails when the jar is missing. A pin of a release before 2026-12_rev4, the first release with `check-review`, lets the
push of its refs go with a note, so a consumer can push the update of code-slop. The command refuses a push of
`refs/code-slop/`, and a call without a line on stdin, because Git passes `pre-push` a line for each pushed ref. A
missing line means that the repository's own hook read the standard input before it called the code-slop hook, as
`git lfs pre-push` does. A hook with such a command must save the input in a variable and pass it to both commands with
`printf`, a form that `vendor --check` accepts.

`Coverage` starts at the trees of the remote commits. From its first reached node, a chain of records linked by
`--previous` reaches each later node that no finding blocks. A finding blocks the nodes from its own node up to the
head node of the record that closed or accepted it, or up to the end while it is open, and a record that reopens it
starts a new block. A tree with an open finding stays uncovered for every record, also for a second review of the same
range without findings, until a verification pass of its record closes the finding, and `check-review` prints only the
command for that pass. A node that only closed findings block counts when the tip of the push is covered and the head of
the record that closed them is the tree of a commit of the push or of the remote, which are ancestors of the tip. A push
of the commit that holds a defect therefore needs the commit of its fix, and `check-review` prints that commit. A short
review counts only while its chain of short reviews and verification passes since the last full review has fewer than
`[review] short-lines` changed lines, regardless of the order in which `review-record` wrote them.

An exempt change reaches the tree of a pushed commit from the reached tree of any of its parents, such as the feature
commit that a merge from the remote joins with an exempt change. A rebase or a merge reaches the tree that
`git merge-tree --write-tree --merge-base` gives for the change of a chain from its first node, or of one reviewed
commit, onto a remote commit, when no conflict was resolved. `check-review` then prints a note that no review saw the
change together with that remote commit. A pushed commit is covered when its tree is reached, so a prefix of a reviewed
range, a merge, an empty commit, a squash, and a split do not need special rules, and a commit with a tree that no
review saw stays uncovered. The tree of a reviewed working tree also covers a commit that adds some of its untracked
files with the same content.

`check-review` prints each run of uncovered commits without an open finding together with the command for the review,
short or full by its changed lines and the lines of the chain of short reviews before it. It prints each open finding
with the command for the verification pass, and the records of the push with their cost. Exit code 2 refuses the push.

`ExemptChanges` takes each key from the stricter configuration of the ref commit and of the default branch: each
`vendor` manifest and each Git hooks directory that either of them names, but only the copies that both vendor with the
same text. It exempts the change of a tree when each changed file is one of these:

- a `vendor` copy with the text that this jar writes;
- a line of the code-slop pin in a mise configuration that moves to a later version with its checksum and keeps the
  rest of the line, so the URL stays that of the code-slop releases and `mise install` checks the jar against the
  checksum;
- a change of `gradle/verification-metadata.xml` that moves code-slop components to later versions;
- a file in `[review] exempt` whose changed lines match its pattern.

The check of `gradle/verification-metadata.xml` compares the XML nodes of both versions of the file and not their
lines, so the line layout cannot hide an element. The rest of the file, including the XML declaration, must stay
equal, and a component that keeps its version must stay equal. A removed component needs a later version of the same
name. An added component needs at least one version of its name before the change and a later version than each of
them, and it may only have the elements that Gradle writes in a component. The text of an element must not contain a
reference, because Gradle reads such a text in parts and keeps only the last part. In a mise configuration and in a
file in `[review] exempt` with a line pattern, a changed line with a carriage return before its end is never exempt,
because a reader of the file can end the line there. A change to the code-slop configuration, to the `vendor`
manifest, or to a file in the Git hooks directory is never exempt. A configuration that `vendor` refuses exempts no
change to a `vendor` path.

### Hooks in a code-slop checkout

In a code-slop checkout, the agent hooks and the `commit-msg` hook run the jar that the checkout builds in
`cli/build/libs`, so that code-slop checks its own changes with its own code. The Claude Code hooks
(`.claude/settings.json`), the Codex hooks (`.codex/hooks.json`), and the pi extension run
`.claude/hooks/code-slop-hook.sh` with the commands of the templates, as in a repository with the copies of `vendor`.
`.codex/hooks.json` is a copy of the template `codex-hooks.json`, with its description and status messages, and
`ClientHooksTest` compares the two files. In this repository, `.claude/hooks/code-slop-hook.sh` is a launcher of its
own, which `.gitignore` excludes from the ignored `.claude/`. It sets `CODE_SLOP_JAR` to `cli/build/libs`, also when the
variable names another jar, because the code of another release can pass a change that the checks of the checkout
refuse, and it runs the launcher of the plugin. Neither the pi extension nor the runner recognizes a checkout. The
`[env]` table of `mise.toml` runs nothing. It only sets the same folder for programs that mise starts and for shells in
which mise is active. `commit-msg` builds the jar with `gradle :cli:shadowJar` before each check and runs it through the
runner with `CODE_SLOP_JAR=cli/build/libs`.

`gradle :cli:shadowJar` writes the jar to `cli/build/shadow`, and the task `installJar` installs it into
`cli/build/libs`. `installJar` never comes from the build cache, because Gradle would unpack a cached jar straight into
the folder. [ADR 020](adr/020-one-jar-per-run.md) states how the task installs the jar, through a temporary file of its
own and one atomic move after a check of each entry against the central directory, and why the runner starts a jar from
a `CODE_SLOP_JAR` folder through a hard link `.code-slop-run-<pid>.jar`, so that the classes and the data of a run come
from one jar. After the move, `installJar` deletes the jars of other versions, so that the runner, `scripts/pit-job.sh`,
and `commit-msg` run the one jar of the version in `gradle.properties`. An install that a signal ends leaves its
temporary file, which `gradle clean` removes. The agent hooks never build, so they run the jar of the last build.
After a pull of a change to the guard, that jar can be older than the launcher. The launcher then asks about every shell
command, and its question holds `unknown option --guard`, so run `gradle :cli:shadowJar` as for a missing jar.

The `postinstall` hook of `mise.toml` builds this jar outside CI, that is, when `CI` is empty, as in the scripts in
`scripts/`, so a fresh clone has the jar after `mise install`, the first step in `AGENTS.md`. mise reports a failed
build only as a warning, and `mise install` still exits 0. Without the jar, such as after `gradle clean` or in a new
worktree, each agent hook exits 1 with the note of the runner, which holds the folder in `CODE_SLOP_JAR` and only the
advice to put a jar there, since the launcher of the checkout sets the variable. The runner takes a value of
`CODE_SLOP_JAR` for a folder when it is a directory, or when it is not a file and its name does not end in `.jar`, as
`cli/build/libs` before the first build. The configuration of code-slop requires review records, so the launcher then
asks the user about each shell command and each edit tool, which Codex and pi without a UI refuse ([Push
guard](#push-guard)). The runner never falls back to a pinned release while `CODE_SLOP_JAR` is set, so a hook in the
checkout does not run the code of another release. The `pre-push` hook never runs the jar of the checkout, since it runs
the runner without `CODE_SLOP_JAR` ([The pre-push hook](#the-pre-push-hook)).

### The pre-push hook

With `[review] required = true`, `vendor` writes the hook `pre-push` into `[hook] git-hooks-path`. The hook runs
`check-review` through the runner without `CODE_SLOP_JAR`, so only the jar that the mise configuration pins decides the
push. `vendor --check` fails without a mise `[hooks] postinstall` that sets `core.hooksPath` to that directory, so that
`mise install` turns the hook on. A repository with its own `pre-push` keeps it: `vendor` writes the code-slop hook next
to it as `code-slop-pre-push`, and the repository's hook must call it with its arguments and its standard input.
`vendor --check` fails when the repository's hook does not run `code-slop-pre-push` in one of the listed forms
(`HookCall`), also after saving the standard input.

A check that reads the form of a script cannot follow the bash rules for `set -e` through functions, compound commands,
`&&` and `||` lists, negation, and subshells. The check therefore accepts a closed list of forms and refuses every other
hook with a violation that lists them. It reads the commands of the script with the `ShellCommands` of the language
adapters and compares the words of the first commands, without their quotes, with the forms, which
[review-before-a-push.md, "Hooks"](review-before-a-push.md#hooks) gives. `vendor` prints the violation as a note, which
also names the form with the saved input for a hook with another command that reads the refs, such as
`git lfs pre-push`.

Without `[review] required = true`, `vendor` keeps `code-slop-pre-push` as a hook that exits 0 while the repository's
hook names it in any form, also through a variable, `bash -c`, or `eval` (`hooks/pre-push-stub` in the plugin,
`HookCall.namesCopy`), so that the repository's hook does not fail on a missing file. `vendor` deletes the file once the
repository's hook no longer names it. `vendor` manages hooks with these two names in any directory, so it deletes the
hook of the previous manifest after `[review] required` is turned off or `[hook] git-hooks-path` changes.

Git sets `GIT_DIR` for a hook in a linked worktree, and `git -C <dir> rev-parse --show-toplevel` then prints `<dir>`.
The runner therefore finds the root from its own directory, without the `GIT_DIR` and `GIT_WORK_TREE` of its caller, so
a push and a commit from a linked worktree run the jar that the worktree pins. `GitHookScriptsTest` pushes and commits
from a linked worktree with the hooks of this section and the `commit-msg` hook of pi-mail
(`cli/src/test/resources/variants/hooks/`).

This repository has a hand-written `.githooks/pre-push`, which runs the `check-review` of the release that `mise.toml`
pins as `http:code-slop-cli`, not the jar of the checkout. It stops a push while `plugins/code-slop/hooks/code-slop.sh`
differs from HEAD, since that runner is the one that the hook runs. The hook reads the pins in the commits that
`check-review` reads (`RemoteCommits`): the commit of the ref and the default branch on the remote, and the worktree
only for the first push to a remote without refs. When the clone lacks one of these commits, the hook stops the push
with a note to fetch, as `check-review` does, so a change in the worktree cannot let such a push through. When none of
these commits pins 2026-12_rev4 or a later release, the first release with `check-review`, the push goes unchecked with
a note that names the `mise.toml` without such a pin: the one of the worktree for the first push to a remote without
refs, and otherwise the one of each remote commit that the hook read, by its short ID. Otherwise, a worktree that pins
no release, or one before 2026-12_rev4, stops the push with a note, and a worktree that pins a release with
`check-review` hands the push to that release through the runner. A missing jar, a jar that does not match its checksum,
or a missing Java therefore stops the push with the note of the runner. When the remote commits pin a later release than
the worktree, `check-review` runs the jar of that release, and it stops the push when that jar is not installed ([Push
check](#push-check)). In its notes, the hook prints the URL of the remote without its user information, such as a token.

### Push guard

The push guard checks each shell command and each edit tool of an agent before it runs, in a turn that requires review
records ([ADR 016](adr/016-adversarial-review-before-a-push.md)). It refuses a command that keeps Git from running the
vendored `pre-push` hook, that writes the Git configuration or the code-slop folder, or that accepts a finding for the
maintainer. It asks the user about the forms that it cannot decide, and it lets every other call run. The pre-push hook
checks the records ([The pre-push hook](#the-pre-push-hook)), and the push watch reports afterwards what the guard does
not see ([Check after a shell command](#check-after-a-shell-command)).

The guard checks the commands of the shell tools `Bash`, `PowerShell`, and `Monitor` of Claude Code, which runs a
`Monitor` command in the same shell as `Bash`, and the shell tools of Codex and pi. The edit tools are `Edit`, `Write`,
`MultiEdit`, `NotebookEdit`, `apply_patch`, and the `edit` and `write` tools of pi. The dispatcher and the guard take
the tools from `ShellGuard.SHELLS` and `ShellGuard.EDITS`, and `ShellToolsTest` and `EditToolsTest` compare these sets
with the launcher, in the case that each client sends, and with the matchers of `claude-settings.json`. The Claude Code
template registers `PreToolUse` for these edit tools and the three shell tools, the Codex template for `Bash` and
`apply_patch`, and `vendor --check` requires these hooks with `[review] required = true`. A client reads the
registration from the tree in which the session starts, so the guard covers a session that starts in a tree with the
vendored hooks, and no change in a tree can reach a session that started without them. The registered command of Claude
Code and Codex, and the pi extension, run the launcher of the checked-out tree. When the launcher is missing, as after a
switch to a branch from before code-slop, they ask the user about each shell command and edit tool while the state file
`<git-common-dir>/code-slop/guard` exists, and they refuse the call in Codex and in pi without a UI. Elsewhere, and for
the other events, they exit 0 without output. A shell tool of an MCP server, such as the terminal tool of an IDE, does
not reach the guard.

At each prompt, the CLI decides once whether the guard applies to the turn (`ReviewHooks.applies`). It applies where the
configuration of the turn in the worktree of the prompt requires review records, or where the configuration of the
upstream commit of the branch or of the default branch of a remote does (`ReviewRequirement.deciding`), so that neither
a commit by the agent nor a branch that is older than `[review] required = true` turns the guard off. The default branch
of a remote is the first of `HEAD`, `main`, and `master` in `refs/remotes/<remote>/` (`RemoteCommits.defaults`). A
configuration requires the records when its `review.required` is true or has a value of another type, such as
`required = "true"`, when it is not TOML, and when Git cannot read it without a fetch, as a blob that a partial clone
lacks (`ReviewRequirement.requires`). For these decisions, the CLI reads each committed configuration only from the
objects in the clone, with `GIT_NO_LAZY_FETCH=1`, which Git honors from version 2.44 on. Where the guard applies, the
prompt lists the check `review` in the session record, and elsewhere it writes the empty file
`<git-common-dir>/code-slop/session-<id>.unguarded` (`Session.mark`). Every hook of the turn reads this decision
(`ReviewHooks.guarded`), so a fetch, a branch switch, or a commit during the turn takes effect at the next prompt. The
CLI takes a turn as one without the guard only where this file exists, so a change of the session record, such as a
rename with `sed -i` that the user lets run, does not turn the guard off. Only for a session record that no prompt
started, as with a client that does not send `UserPromptSubmit`, does the CLI decide at each call
(`ReviewHooks.applies`). At a prompt, the launcher deletes the file before the runner starts, so that the decision of
the last turn does not hold when the runner cannot start the CLI, and the guard then applies for the rest of the turn.

Where the file `session-<id>.unguarded` does not exist, the launcher hands every shell command and every edit tool to
`code-slop hook --guard`, and it passes on the answer and the exit code of a CLI that exits with 0 or 2. The CLI adds
0.3 to 0.6 seconds to each shell command, and a CLI without the guard refuses the option ([Hook
dispatcher](#hook-dispatcher)). When the runner is missing or exits with another code, as without a jar or with a jar
without the guard, no CLI decides. The launcher then asks the user about every shell command and every edit tool where a
committed configuration could require review records (the function `possible`): where the session record lists the check
`review`, where the state file `guard` exists, or where the configuration of HEAD is a symbolic link, cannot be read, or
holds the word `review` or a backslash, which can escape a character of a key. The launcher reads no TOML, so that only
the CLI reads the values of the configuration. Elsewhere the call runs as where the guard does not apply. The reason of
the question holds the exit code and the last line that the runner printed on stderr, and for a CLI that refuses
`--guard`, the advice to install a jar of the release that wrote the launcher or of a later one.

`ShellGuard` parses the line once: `ShellCommands` splits it into simple commands, and `GitWrites`, `GuardedPaths`, and
`PushGuard` check them. The parser follows what a command runs:

- the string of `sh -c`, `bash -c`, and `eval`, and the action of `trap`;
- a script that a shell, `source`, or `.` runs, also after `--`, and a file that a command runs by its path, also behind
  a wrapper of `ShellWrappers`, such as `env`, `nohup`, `timeout`, `flock`, or `exec`. A shell or `source` reads any
  file, and a file that runs by its path needs a shell `#!` line or none (`ScriptFiles.runs`). A shell with `-n` runs
  nothing, so `bash -n x.sh` reads no script;
- the standard input of a shell from a redirection, a here-string, a heredoc, or a pipe from `cat`, `echo`, `tee`, or
  `printf '%s'`, also when the shell takes `-`, `/dev/stdin`, or `/dev/fd/0` as its script;
- a command substitution, also in the body of a heredoc with an unquoted delimiter and inside `${...}` or `$((...))`,
  the lines that `xargs` runs, and the value of `--tests` of a call of the CLI (below).

The parser reads each file in the directory of the command that runs it, and it expands `~` with `HOME` of the
environment of the hook. A file in a directory that the parser cannot resolve, a file over 1 MiB, and a script that a
shell runs from a path with an expansion count as scripts that it cannot read. Only a redirection, `tee`, `dd of=`
without `if=`, and `cp /dev/stdin` give the file that they write the text of the line. Every other file that a command
of the table `FileWriters` writes, such as a copy, a move, a link, or an in-place edit, counts as a file that the parser
cannot read, so `cp src run.sh && sh run.sh` asks only in a line that names a protected path or a git push. The parser
decodes `$"..."` and, in `$'...'`, the escapes `\n`, `\t`, `\r`, `\\`, `\'`, and `\"`. An escape that encodes a
character, such as `\x2e`, `\u`, an octal escape, or `\c`, becomes an expansion, and any other escape stays as written.
The checks read a brace list as written. Only a command named `git` or `git-<subcommand>` counts as git.

The parser cannot follow the functions and expansions of the runner `code-slop.sh`, through which the skills and
`mutation-run.sh` start the CLI. A script with the text of the runner or of `mutation-run.sh` that the running version
ships, or that `vendor` writes under the layout of the configuration of the turn (`VendoredTexts.cliScripts`), therefore
counts as a call of the CLI with the arguments of the script, as do a command named `code-slop` or `code-slop.sh`, any
`java -jar`, and `mise` with the word `code-slop` (`CliCalls`). The parser reads the operands of such a call as data,
except the value of `--tests`, which the shell sampler runs as a line with `sh -c`, and the fourth operand of
`mutation-run.sh`, which the sampler passes to `--tests`, so `code-slop mutation --tests 'git push --no-verify'` is
refused. A path of the runner from a variable, as in `R=.claude/hooks/code-slop.sh; sh "$R" scan-tests`, names a script
that the parser cannot read, so each command of the skills holds the path itself. A command outside the tables of the
parser and of `FileReaders` can take a word that starts a command as the value of an option, as in
`script -q git git push`, so the parser reads each such word, such as `git`, `sh`, or `xargs`, as the start of a
command.

`ShellDirectories` follows the working directory of each command through `cd`, `pushd`, `popd`, and `cd -`, and
`pushd -n` and `popd -n` change only the stack. A change in a subshell ends with the subshell. In an and-or list made
only of directory changes outside a pipeline, a change runs as in bash: after `&&` only when the change before it
succeeded, after `||` only when it failed, and a change succeeds when its target is a directory before the line. So
`cd missing || cd .git` ends in `.git`, and `cd build/tmp; find . -delete` with a missing `build/tmp` runs `find` in the
directory before. The commands that `&&` joins after any directory change run in its target, since they run only when
the change succeeds, so `cd build && rm -rf .git` passes. After a list with a change behind another command, a change at
the end of a pipeline, or a list in the background, the directory is unknown unless every way of running the list leaves
the same directory. A target from an expansion or a pattern, a stack entry, and a relative target while `CDPATH` is set
in the environment of the hook are unknown, and so is the directory of a command behind `env -C`. The tracker does not
follow a change behind `builtin`, `command`, or `env`, in a sourced file, or in an `eval` string, and it takes `HOME`
and `CDPATH` only from the environment of the hook. As the output of `git rev-parse --show-toplevel` in a known
directory, it takes the nearest directory with a `.git` file or folder, so `cd "$(git rev-parse --show-toplevel)"` goes
to the worktree.

Each part that the parser skips goes to the user: the string of `env -S`, more than 10,000 nested commands
([Posts](#posts)), more than 200 nested wrappers, more than 8 nested shells, and more than 16 MiB of nested text, such
as scripts and the strings of `sh -c`. So does a line whose checks do not end within 20 seconds, a limit below the hook
timeouts of the clients: 600 seconds by default in Claude Code and 120 seconds in the templates for Codex and pi. A part
that the parser cannot follow, such as `eval "$x"`, a script that it cannot read, the directory of `env -C`, or an
option of a wrapper that its table lacks, goes to the user only when the line holds a git push or a name of
`ProtectedPaths.NAMES`. These names are `.git` as a part of a path, without a letter, a digit, `_`, `.`, or `-` before
or after it, so `.github` and `bare.git` do not count, `code-slop`, `hooksPath`, and `review-record` in any letter case,
and a session variable as a whole name in its letter case.

The guard refuses:

- a line in which a word or an assignment of a command other than git holds `review-record` and one holds
  `--maintainer`, also in different commands, as in `m=--maintainer; code-slop review-record ... $m`. git does not run
  its words, so a commit message that holds both runs. Only the maintainer accepts a finding, in a terminal
  ([Record](#record)).
- a write of `alias.*`, `core.hooksPath`, `include.path`, or `includeIf.*` through `git config`, and `--rename-section`
  or `--remove-section` of a section `core`, `alias`, or `include*` (`GitWrites`, `GuardedConfig`), where the repository
  of the command is the project repository or unknown. The repository is that of the directory in which git runs after
  each `-C`, and it is unknown when that directory is unknown or holds no repository. A read passes, also with a value
  pattern, as in `git config --get alias.p push`, and so does `git config core.hooksPath <dir>` with the folder of
  `[hook] git-hooks-path`, which `mise install` runs.
- a command that writes, replaces, or removes a Git configuration file of the repository: `config` and `config.worktree`
  of the common Git directory and `config.worktree` of a linked worktree (`ConfigFiles`). Such a file counts as written
  as the target of a redirection, as a file that a command of `FileWriters` writes, such as `cp`, `tee`, `truncate`, or
  `sed -i`, as a source of `mv`, as an operand of `rm`, `rmdir`, `unlink`, or `shred`, and as the path of an edit tool.
  `cp .git/config /tmp/config.bak` and `sed -n '1,20p' .git/config` run.
- a write below `<git-common-dir>/code-slop/` (`GuardedPaths`, `FolderWords`): a word, a pattern with a fixed part, or a
  redirection target that resolves below the folder, also as the value of an option such as `--output=<path>` or
  `-o<path>`, or as `of=<path>`, in a command other than a reader, git, or a call of the CLI. It also covers a word that
  starts with the output of `git rev-parse --git-path code-slop`, a command that runs in the folder, a command that
  removes a directory above it, such as `rm -rf .git` or `mv .git /tmp/x`, a `find` that starts above the folder, names
  it, and deletes or runs commands, and a writing `find` that starts at the Git directory or the folder without a test
  of the name or the path, such as `find .git -delete`. A writing `find` deletes, writes a file with an option such as
  `-fprint`, or runs a command other than a reader or git with `-exec`, `-execdir`, `-ok`, or `-okdir`.

The checks of paths read each path that an edit tool writes, also a file that a patch deletes or moves, as the target of
a redirection, and a header of `apply_patch` as Codex reads it. They compare real paths, so a symbolic link that exists
before the line hides neither the folder nor a configuration file. They skip the operands of a reader, of git, and of a
call of the CLI, and the directory in which such a command runs. A reader is a command of the table `FileReaders` that
reads the files of its operands or names no file, such as `cat`, `less`, `grep`, `sort`, `tree`, `od`, `cd`, `echo`,
`true`, and `sed` and `awk` without an in-place option. A reader can write only through an output option or operand,
such as `sort -o`, `tree -o`, and the second operand of `uniq` and `xxd`, through its program, such as the `w`
command of sed, or through a program that it runs, such as `rg --pre` or `man -P`. The checks read no such program
([threat model](review-before-a-push.md#threat-model)).
`find` counts as a reader without an option that writes, and the parser reads no word of a reader as the start of a
command. The operands of git and the values of its options name revisions, pathspecs, and files that git reads or
writes, as in `git log -- .git/code-slop`, and `GitWrites` checks only the guarded keys of `git config`.

The guard asks the user about:

- a pattern that can reach the folder: its fixed part is a directory above the folder and its first open part can match
  the next name on the path to the folder, as in `rm -rf .g*` and `rm -rf .git/*`, or its fixed part is the Git
  directory and its first open part holds an expansion, as in `rm -rf .git/$D`. `rm -f .git/*.lock` passes.
- an expansion in a word that the command writes, replaces, or removes, in a line that holds a path that the guard
  protects, as in `R=.git/config; sed -i '' s/a/b/ "$R"`. A line holds such a path when a word of it resolves to the
  code-slop folder, the Git directory, or a Git configuration file, or to a pattern that can reach the folder, when the
  line prints the Git directory or the folder with `git rev-parse`, when it assigns a variable a value that can reach
  the folder, or when the part of a word after an expansion, or a whole relative word in an unknown directory, holds a
  name of `ProtectedPaths.NAMES`. Without such a path, `rm -f "$tmp"`, `echo x > "$out"`, and
  `git -C "$root" diff --binary HEAD >"$scratch/change.diff"` pass, and so does an expansion in a word that the command
  only reads, as in `kill $PID`.
- the Git directory itself as an operand or an option value of a command other than a reader, as in
  `cp -r d/other .git/` or `tar -xf a.tar -C .git`, since such a command can write below the folder. A command that runs
  in the Git directory counts by its operands, so `cd .git; cp -r ../d/other .` asks, `cd .git && rm -rf *` asks by the
  rule of patterns, and `cd .git && rm -f index.lock` passes.
- a copy of the entries of a directory that the guard cannot list, such as a clone that the line creates, into the
  Git directory or a directory above it, as in `git clone <url> tmp && cp -R tmp/. .`, since such a directory can hold
  a Git directory. `git clone <url> tmp && cp -R tmp/. out/` passes.
- a writing `find` that starts above the Git directory without a test of the name or the path, such as
  `find . -empty -delete`, a writing `find` from the folder or above it with a `-name` or `-iname` test that can match a
  name on the path to the folder or below it, such as `find . -name '*.json' -delete`, and such a `find` with `!`,
  `-not`, `-o`, `-or`, or a test of the path such as `-path` or `-regex`. The guard reads a name test as find does,
  against the names below the folder, and a walk of the folder that fails on an entry that still exists sends such a
  `find` to the user. So does `rsync --delete` into the folder or a directory above it.
- a command in a directory that the guard cannot resolve, when the target of a directory change behind it may be the
  folder, when a word of a command other than a reader, git, or a call of the CLI contains code-slop, also in a
  redirection target, as in `make 2> code-slop.log`, or when a redirection target is a relative path that starts with
  the folder code-slop after any `./` and `../`, as in `echo x > ../code-slop/x`. The target of a directory change
  may be the folder when it contains code-slop, when it is a pattern or an expansion that can reach the folder, as in
  `D=.git/code-slop; cd "$D"; rm -rf r`, or when it is an expansion in a line that prints the Git directory.
  `cd "$REPO" && ls plugins/code-slop/hooks && make` and `cd "$REPO" && echo x > build/code-slop/x` pass. In such a
  directory, a relative path without an expansion that leads below the code-slop folder or to a Git configuration file
  of the Git directory counts as that path, as in `cd "$CLAUDE_PROJECT_DIR" && cp x ../.git/config`, and the name of
  the Git directory can stand anywhere in the path, in any letter case.
- a git command with a subcommand from an expansion, as in `c=config; git $c core.hooksPath /dev/null`, in the project
  repository or an unknown one.
- a PowerShell line that the guard cannot read as bash. A PowerShell line without `$`, a backtick, a backslash, `@`, a
  brace, a parenthesis, `<`, `>`, `&`, or `#` splits into the same words in bash and gets the decision of the bash line.
  Any other PowerShell line asks when it holds a git push or a name of `ProtectedPaths.NAMES`, or when it writes or
  removes a path that a pattern or a variable gives.

`PushGuard` checks each push in the line. A line holds a git push when it holds git before push, send-pack, or
http-push, also with global options such as `-C <dir>`, or the program `git-push`, so `make push`, `npm run push`, and
`docker push` run without a question. The guard resolves git aliases and treats a program `git-<subcommand>` as
`git <subcommand>`. It refuses a push with:

- an environment assignment before the push command;
- a change to the shell environment before the push: an assignment alone, `export`, `declare`, `typeset`, `local`,
  `readonly`, `unset`, `source`, `.`, or `set -a`;
- a global option other than `-C`, such as `-c` or `--git-dir`;
- `--no-verify` or a prefix of it, such as `--no-veri`, or `--mirror`;
- a refspec of `refs/code-slop/`, also written as `code-slop/<name>` or as a pattern such as `refs/*`.

Every other form of a push goes to the user:

- an alias, `send-pack`, `http-push`, or a push that `git rebase --exec`, `git difftool --extcmd`, `git bisect run`, or
  `git submodule foreach` runs, as in `git rebase -x 'git push' main`;
- an option that git push(1) does not document;
- a word or a directory from an expansion, a directory that the guard does not follow, or a directory that is not a
  repository yet, such as a clone that the line creates;
- a line that holds a git push and a part that the parser cannot follow, as in `eval "$X"; git push origin main`;
- a push while Git would not run the vendored hook;
- a push from a clone outside the project to a URL of a project remote.

Git runs the vendored hook (`PushHooks`) when `git rev-parse --git-path hooks`, run in the directory of the push, names
the folder of `[hook] git-hooks-path` in the current worktree or the main worktree, as `GitHooksPath` reads it, and when
`pre-push`, `code-slop-pre-push`, and the runner of the layout (`[vendor] runner`, by default
`.claude/hooks/code-slop.sh`) are executable and match their blobs in the reference commit. The reference commit is the
upstream commit of the branch on a remote, or else the default branch of the push remote, whichever holds
`<git-hooks-path>/pre-push`, and the runner counts only where that commit holds it. An edit of a hook, a commit that
changes it, and a hooks path elsewhere therefore reach the user. Where Git looks for the hooks in that folder of a
worktree that lacks it, as on a branch that is older than the hooks, the guard names the missing hook in its reason, as
in `.githooks/pre-push is missing in <worktree>`. Where Git looks for the hooks in another folder, the guard also names
`git config core.hooksPath <folder>` with the folder of `[hook] git-hooks-path` in the question, and it lets that
command run. A `[vendor]` key of the wrong type stops the comparison with the error of the configuration for that key,
and the guard asks about the line. The guard finds the project by its common Git directory, so a push from the Git
directory itself counts as a push of the project.

A push from a clone outside the project to a URL of a project remote goes to the user (`OutsidePush`), because Git runs
the hooks of that clone, not those of the project. A clone without a worktree counts by its Git directory. `GitUrls`
compares a host URL by its host and its path without `.git`, whatever the scheme, user, and port, and a local path, also
with `file://`, by its real path. The guard reads each push URL of the remote, or the URL in the line after `insteadOf`,
and in its reason, it names the clone and the URL of the remote without its user information (`RemoteCommits.redacted`).

A refusal is `permissionDecision: "deny"` with a reason, in which the guard names each cause of the line once, as when
`TextGuard` refuses a text, and it wins over a question. In a question about a push, the guard names the allowed form
`git [-C <dir>] push <options> [<remote> <refspec>...]` only when a reason concerns the form of the push or of the line.
Claude Code and pi ask with `permissionDecision: "ask"`. A hook event records whether the client can put a question to
the user (`HookEvent.canAsk`): Codex cannot, and neither can pi without a UI, which the pi extension marks with
`"has_ui": false`. There the guard refuses the call and instructs the agent to ask the user to run the command in a
terminal. When the guard fails with an error, it asks about the line.

The guard does not see a push in a script that it cannot read, as in `cd "$CLAUDE_PROJECT_DIR" && ./scripts/release.sh`,
in a mise or make task, in an alias or a function from the shell profile, in an `eval` or `sh -c` string from an
expansion, or in the program text of an interpreter, such as `python3 -c`, unless the line itself names a git push. A
line that the parser cannot follow and that names neither a git push nor a protected name, such as `sh -c "$CMD"` or
`base64 -d x | sh`, runs without a question. The guard protects neither the upstream of a branch nor the refs below
`refs/remotes/`, from which it reads the commits of its decision and the vendored hook, and it does not check the
configuration that a git command other than a push reads through `HOME`, `GIT_DIR`, `-c`, or another variable. The
pre-push hook reads the refs that the remote advertises, and the push watch reports a push without records afterwards.
In ADR 016, the maintainer accepts these limits, since the guard stops an agent that skips the review in its work, not
one that attacks the check, and the limits that a user can act on are in the [threat
model](review-before-a-push.md#threat-model) of review-before-a-push.md.

### Check after a shell command

`PushWatch` reports afterwards what the guard cannot see. It applies where the prompt decided that the guard applies
(`ReviewHooks.guarded`). Where its state file exists from an earlier turn, it also reads each new push in a turn without
records, and it decides each push by the rules of its old commit, so a push that turns the records off is still
reported. The state file `guard` in `<git-common-dir>/code-slop/` holds a line for each worktree with the state of its
hooks: the directory that `git rev-parse --git-path hooks` names, and the hashes of `pre-push` and `code-slop-pre-push`,
or `-` for a missing hook. Further lines hold, for each reflog of `refs/remotes/`, the last entry that the check has
read, by its new commit and its time, and each note that no output has shown the user yet. In these lines, `\\`, `\n`,
`\r`, and `\t` stand for a backslash, a line feed, a carriage return, and a tab, so each entry stays on its line.
Parallel sessions in a repository share the file, also in different worktrees.

- At each user prompt, the hook writes the hook state of every worktree and keeps the reflog entries, so a push between
  two turns is reported in the next turn. Without a state file, the check starts at the last entry of each reflog. A
  hook change that the prompt finds is checked again before an output shows it, so hooks that the user restored before
  the first command do not cause a note. A prompt where the guard does not apply records the hooks without a note.
- After each shell command and at the end of a turn, the hook compares the hooks of the worktree that holds the working
  directory of the event, or of the project when the working directory is outside it. A change becomes a note when
  `PushHooks` reports that Git no longer runs the vendored hook, so `git config core.hooksPath .githooks`, which
  AGENTS.md and the mise postinstall run, passes without a note
  (`cli/src/test/resources/variants/hooks/hooks-changes.txt`).
- Each entry `update by push` after the last read entry of a reflog goes to the `check-review` check (`PushReflogs`).
  `PushReflogs` reads the reflogs from the files below `logs/refs/remotes/`, and in a repository with reftable refs, for
  which `git rev-parse --show-ref-format` prints `reftable`, with one `git log -g --date=unix --stdin`, which takes the
  time of each entry from its selector, such as `refs/remotes/origin/main@{1797052782}`. A reflog that was deleted and
  created again lacks the last read entry, and its entries from the time of that entry on count as new. Pushes to one
  remote at the same time form one push. The remote refs before that push are the refs in `refs/remotes/<remote>/` that
  it did not move, the old commit of each ref that it moved, and `HEAD` by its target. From these refs, the range starts
  as `RemoteCommits` starts it for `pre-push`: after the old commit of the ref and the default branch, the first of
  `HEAD`, `main`, and `master`, and at the empty tree for the first push to a remote without refs. The check reads no
  remote: it reads the configurations only from the objects in the clone and the commits of `[review] remotes` from
  `refs/remotes/<remote>/`.
- After each shell command, the launcher starts the JVM when a reflog of `refs/remotes/` or a table below `reftable/`
  changed after the state file. Every change of a ref writes such a table, so in a repository with reftable refs, the
  JVM also starts after a commit. Where the guard applies, the launcher also starts the JVM when the state file holds a
  note, or when the hook state of the worktree of the event differs from its line. Without the state file, it starts the
  JVM only where a committed configuration could require review records, by the function `possible` of the launcher
  ([Push guard](#push-guard)).
- A note goes to the agent and to the user. It stays in the state file until an output with exit code 0 passes it as
  `systemMessage`, because Claude Code does not read JSON with exit code 2 or 1. At the end of a turn, the Stop hook
  passes each note only in `systemMessage`, beside a block of the Stop guard, and the notes are not findings in the
  sense of ADR 003. The pi extension shows the `systemMessage` after a tool call with `ctx.ui.notify`.

A push to a URL, a push from another clone, and a direct write of a ref file do not leave an entry in these reflogs, and
`git reflog expire` can remove the entries before the check reads them.

### Push reminder

At the end of a turn where the guard applies (`ReviewHooks.guarded`), `Reminder` notes when the current branch of the
worktree is waiting for a review and a push. This is the case when the branch has at least `[review] remind-commits`
commits (default 5) that the upstream commit lacks, or that no remote-tracking ref contains when the branch has no
upstream, or when the oldest such commit is older than `[review] remind-hours` (default 24). The limits come from the
configuration of the turn, or are the defaults where the hook cannot read it. The note holds the range from the upstream
commit, or from the parent of the oldest unpushed commit, to HEAD. It also holds the commands for the review or the
verification pass that `check-review` would name for that range, with the default branch of each remote as a commit of
the remote, each other violation and failure of that check, such as a missing fix commit, a wrong key in `[review]`, or
a configuration that the clone cannot read, and the cost of the newest record. The check reads the configurations only
from the objects in the clone, so the reminder starts no fetch. The note includes the statement that the records cover
the commits only when the check reports neither a violation nor a failure.

The note appears once per branch and session, and again when the number of unpushed commits reaches twice the number at
the last note, or 24 hours after the last note. `<git-common-dir>/code-slop/reminders.json` keeps the count, the time,
and the sessions of the last note for each branch, so parallel sessions share it. The note goes only into
`systemMessage`, also beside a block of the Stop guard, and is never a finding in the sense of ADR 003. `SubagentStop`
goes only to the witness, so a subagent never shows the note.
