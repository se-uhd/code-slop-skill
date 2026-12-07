# Design notes

These notes record the design decisions of code-slop and the interfaces between its parts. The requirements of the
consumers in ADR 013 apply: Every repository that uses code-slop must get it through tools that it already has (mise
and Gradle on Java 25), and each check and the hook dispatcher must have exactly one implementation.

## Layers

The repository separates the general rules from their implementations for languages, frameworks, and tools, so that a
new language, framework, mutation tool, or pattern changes neither the general rules nor the core. The layers and their
places:

| Layer | Place | Content |
| --- | --- | --- |
| General rules | `plugins/code-slop/rules/<catalog>.toml` | One file per catalog: `tests`, `comments`, `commits`, `markdown`, `models`, and `review`, the areas of the adversarial review. Each rule has a key, a title, a principle, a rationale, the detection class, the fix, the exemption, and references, and a deterministic rule can name the cases that it leaves to a review in `judgment`. A general rule must not name a language, framework, or tool. |
| Profiles | `plugins/code-slop/profiles/<language>/<framework>/profile.toml` | How each rule appears in a framework, with a bad and a good example, the rules that do not apply with the reason, and the native tool that checks a rule already. `markers` and `[[build]]` decide which test files the profile applies to, `header` is the import that the examples need to match `markers`, and `names` lists the names of the framework besides its ID. `[diff]` names the syntax of the assertions and the skips of the framework and the build files of its tools, which `change-weakens-test` compares in a change. `[searches]` names the searches of a text and `[doubles]` the expectations of the test doubles of the framework, which `repeats-production-text` reads. A profile with `kind = "comments"`, such as `profiles/<language>/comments/`, belongs to the comment check, and the scanner ignores it. |
| Language adapters | `cli/.../lang/<language>/` | `LanguageAdapter`: the names of the language, the globs of its file names, the file extensions, the interpreters that the shebang of a script without an extension names, the patterns of test files with an example path, the languages whose tests run its code (`testedThrough`), the syntax of comments and string literals, the head of a declaration of a named function, and the files that a file loads by a path. A format of configuration files, such as TOML, is a language too. |
| Detectors | `cli/.../tests/detectors/<language>/` | `Detector`: one rule for one profile, or for every language with the profile `*`. |
| Writing rules | `plugins/code-slop/rules/writing.toml`, `rules/ai-slop/`, and `cli/.../writing/` | The writing rules of code-slop, the generated copy of the rules of ai-slop, and a `WritingDetector` for each kind of detection, such as a list of words (see below). |
| Checks | `cli/.../checks/` | `Check`: the checks of commit messages, Markdown files, and comments (see below). |
| Mutation adapters | `plugins/code-slop/mutation/<tool>/README.md` and `cli/.../mutation/<tool>/` | How to run the tool, and a parser of its report into the common model of mutants and killing tests, which says when the report cannot tell which tests kill no mutant. A `MutationMode` of the adapter adds a mode to `code-slop mutation`, such as `--targets` of PIT, which the command line runs without importing the adapter. |
| Skills | `plugins/code-slop/skills/` | The review skills, which read the general rules and look up the profiles and adapters that a repository needs. |

`Languages.of` in `cli/.../lang/LanguageAdapter.kt` is the one lookup of the language of a file: by the globs of its
file names, such as `Dockerfile`, then by its extension, and for a file without an extension by the interpreter that
the shebang on its first line names, such as `#!/usr/bin/env bash` in `bin/deploy`. It reads the first line only of a
file without an extension and without such a name, and its lookup by the extension alone is private. The test scanner,
the checks, the writing report, the glossary, and the hook use it, so that a script without an extension is code of
its language everywhere.

`cli/...` stands for `cli/src/main/kotlin/de/seuhd/codeslop/cli`. The data files are inside the plugin directory, not at
the root of the repository, because a client installs only that directory, and a skill reads them relative to its own
directory. The maintainer accepted this place on 2026-11-27. Below, `rules/`, `profiles/`, and `mutation/` mean these
directories of `plugins/code-slop/`. The jar holds the plugin directory under `code-slop/`, so that the scanner and
`vendor` need no checkout of this repository.

### Registries

The language adapters, the detectors, and the mutation adapters are services of `java.util.ServiceLoader`. Each
implementation must be a public class with a constructor without parameters, listed in a file of
`cli/src/main/resources/META-INF/services/` named after its interface:

- `de.seuhd.codeslop.cli.lang.LanguageAdapter`;
- `de.seuhd.codeslop.cli.tests.Detector`;
- `de.seuhd.codeslop.cli.mutation.MutationAdapter`;
- `de.seuhd.codeslop.cli.writing.WritingDetector`.

Adding one of them adds a class and a line in that file and changes no other code. `RegistryTest` fails when a class is
missing from its file. The consistency check (below) fails for most such classes as well, through the rules and the
files that the class serves, but not for a detector of a heuristic rule.

### Consistency check

`code-slop catalog --check`, which `gradle check` runs as `catalogCheck`, enforces the separation:

- every detector, profile entry, and adapter names a rule key of `rules/`, every detector names a profile, and every
  reference in the form of an ID names an entry of `rules/references.toml` or of its profile;
- every rule has the detection class `deterministic`, `heuristic`, or `judgment`, and a judgment rule has no detector;
- every deterministic rule of the test catalog has, in each profile of the tests, a detector or an entry in
  `[[not-applicable]]` with a reason. For a rule that the comparison of a change checks, `checked-by = ["diff"]` as in
  `change-weakens-test`, a `[diff]` with assertions or skips counts as well. A detector of `*`, and a detector or an
  entry of a profile without markers, which applies to every test file of its language, count for each profile of the
  language. A profile without markers also counts as covered when each other profile of its language covers the rule
  with a detector or an entry of its own;
- every deterministic rule of the catalogs of comments, commits, Markdown, and models names in `checked-by` what checks
  it: a check of the command line, `detekt:<rule>`, `models:<function or class>`, `test:<path>`, `profiles`, the tool
  that each profile names, or `check-text`, the check of the texts of a session. Each entry has to exist in the
  checkout, and the vocabulary check skips the field and the lists of the detector `deferrals`;
- every detector has an entry with a bad and a good example in its profile, a detector of `*` in at least one profile,
  and `ProfileExamplesTest` runs each example through the scanner as a test file at the example path of the language
  adapter, after the `header` of the profile, so that the scanner selects the profiles as in a repository. The bad
  example gives a finding of the detector and the good example none;
- no field of a general rule, and no field of a group besides its key, names a language, a framework, or a tool. The
  names are the IDs and `names` of the language adapters, the profiles, and the mutation adapters, the native tools of
  the profiles, a list of tools without a profile, and the repositories of `[catalog] repositories` of the
  configuration, which the references of a rule may name. A name matches in any case, with hyphens, dots, or spaces
  between its parts, and with a plural or version suffix. A name that is also an English word, such as `Go`, matches
  only in its spelling;
- no line of a catalog or a profile uses a word of `[vocabulary.avoid]` of the repository (see Avoided words), except
  in `rules/writing.toml`, which lists the words that its rules detect;
- every rule of `rules/writing.toml` names known kinds of text and a bad and a good example of each, and every rule
  besides a judgment rule names a writing detector of the registry, which in turn serves a rule;
- the prose fields of the rules and the groups of the catalogs pass the deterministic writing rules of the kind
  `instruction` when `[writing] kinds` of the repository names it (`CatalogInstructions`);
- every key of a rule has 2 to 5 lowercase words with hyphens, and every key of a group 1 to 5, with one word only
  for a title of one word (ADR 015). A key names one rule or group of all catalogs, differs from each ID of
  `rules/references.toml`, and holds no number word other than `one` and no common abbreviation of
  `define-abbreviations`. The words of a key give no finding of a deterministic writing rule of documents;
- every rule of `rules/tests.toml` and `rules/review.toml` names a group of its catalog in `group`, every group has a
  rule, and a rule of another catalog has no `group`. Every entry of a list `blocking` of `hooks/texts.toml` names a
  writing rule, and no file of the plugin or of `docs/catalog/` names a rule in the form of an old ID, such as `I5`;
- `docs/catalog/*.md` is what `code-slop catalog --write-docs` generates from these files, and nothing else.

`ExtensionTest` adds a language, a profile, a detector, and a mutation adapter that exist only in the test, and shows
that they pass the check and the test of the examples without a change to other code.

### Places of the parts of other branches

The branches `checkers` and `models` are merged.

- The general rules of the checks of `checkers` are in `rules/commits.toml`, `rules/markdown.toml`, and
  `rules/comments.toml`, in the format of `rules/tests.toml`, and their implementations in `cli/.../checks/`.
  `CommitFormat` reads `[commit]`, whose subject is one of Conventional Commits by default and a plain subject
  without a type with `subject = "plain"`, and `CommitMessage` checks both with the same limits and body. The
  comment check takes the comment syntax of a language from its `LanguageAdapter.syntax`, also for the markers before
  an exemption comment, and the language of a file from `Languages.of`. A convention of a language, such as the tags
  of KDoc, is in `profiles/<language>/comments/profile.toml`. A language that the comment check needs has an adapter
  in `cli/.../lang/<language>/`, also a language without tests, such as jq and the unit files of systemd. Two flags of
  `Syntax.CLike` change where a line comment opens and ends: `lineStartComments` opens it only at the start of a line,
  as in a unit of systemd, and `continuedComments` lets it go on in the next line after an odd number of backslashes,
  as in jq. `doc-lead` of a profile names the lines whose comment above is a doc comment, such as a function or a
  variable, and `function-lead` the start of a function. `FunctionBodies` finds its body by its braces, by a bracket
  of `body-brackets`, such as the `(` of a function of the shell that runs in a subshell, or by the two characters of
  `body-delimiters`, such as `:` and `;` of a definition of jq, after the bodies of the definitions in it, so that a
  comment in a body is never a doc comment, also above a function that the body defines. The `function-lead` of the
  shell takes the body also on a later line, and the body of a test of Bats is a function body as well.
  `contract-lead` names the declarations that are a contract in a library, a file without a shebang outside the tests,
  and `Contracts` reports each one outside a function body without a doc comment right above it
  (`contract-has-doc-comment`). The formats of configuration files have adapters and comment profiles as well (see
  below).
- A shell script can hold a program of another language: awk, perl, sed, or jq. `LanguageAdapter.programs` names the
  options by which a command of an interpreter of the language takes its program (`ProgramArguments`), and the lexer of
  the shell finds the program in the arguments of the first word of a command that names such an interpreter, also
  after another command, such as `with_timeout 5 perl -e '...'`. The program is a word of one string without a command
  substitution, `'...'`, `"..."`, or `$'...'`, or the heredoc on the stdin of the command when the program comes from
  stdin, as for `perl <<'EOF'` or `awk -f -`. A redirection and its target are no argument. `SourceFile.programs` gives
  each program as a source file of its language, with the text of the script outside the program blanked, so that its
  offsets and lines are those of the script. `CommentExtractor` reads the comments of each program with the comment
  profile of its language, and a comment of a program never documents the script: The header of a program is no doc
  comment, and `Contracts` reads only the script. The comment rules apply to the programs of a file whose language
  `[comments] languages` names, and the writing rules to every comment. A `#` of perl and sed is a comment only at the
  start of a line, because `$#array` and a pattern such as `s#a#b#` hold one too, and awk reads a regular expression
  between slashes as a string literal. `ShellCommands` leaves out the text of a program, so that a line of an awk or
  perl program is no command of the shell.
- The runner of the shell sampler is in the jar (`ShellSampler`, `mutation --tool shell-sampler --run`), and
  `mutation/shell-sampler/mutation-run.sh` calls it. It reads each file with the lexer of its language, so that an
  operator changes only code: `ShellOperators` change the code of the shell outside its strings, comments, and
  programs, and `JqOperators` change a jq module and each jq program in a shell script. A program of awk, perl, or sed
  stays as it is (`SamplerOperators`). `SamplerTests` picks the test files of a file: those with a word of a command
  that ends with its path or its name with an extension, those that load it with the `load` of bats, and those that
  include or import it as a jq module, also through other files. A word with a space, such as a message, names no
  file. The runner runs each test file once without a mutation, then each mutation in a worktree of `HEAD` in the
  directory of the report, with a limit of three times the time of its test files plus 30 seconds. It writes
  `results.tsv`, `tests.tsv`, and the output of each run in the format that `ShellSamplerAdapter` reads.
  `--targets --since <commit>` prints the shell scripts and jq modules outside the tests that changed since the commit,
  which `--run --since` mutates.
- The general guidance of `models` on TLA+, Alloy, statecharts, and class diagrams is in `rules/models.toml` and
  `docs/models/`, and the JVM library is the subproject `models`. Its guide on connecting a JVM application to the
  models through the annotations or marker interfaces of the application is `docs/models/jvm.md`, which the README
  links.

### Formats of configuration files

The comment check reads six formats of configuration files, each with a language adapter and a comment profile: TOML
(`toml`), YAML (`yaml`), XML (`xml`), Dockerfile (`dockerfile`), the rc file of ShellCheck (`shellcheckrc`), and
newsyslog.conf (`newsyslog`). The ID is the name of the format, or of its tool where the file name holds the format, as
for `systemd`. `[comments] languages` names a format as it names a programming language, and a format without comments,
such as JSON, has no adapter. `LanguageAdapter.fileNames` holds the globs of the files of a format whatever their
extension, such as `Dockerfile`, `.shellcheckrc`, and `newsyslog.d/*.conf`, and `Languages.of` tries them before the
extensions.

Each profile defines which comment is a doc comment, which `short-doc-comment` checks, and which comment is a pointer.
None of the formats defines a doc comment, so each decision rests on the conventions of the tools of the format and on
the comments of the consumers on 2026-12-03:

| Format | Doc comment | Reason |
| --- | --- | --- |
| TOML | The comment at the start of a file, and a comment directly above a table or a key | A key is an assignment, and a comment above it describes the value, as above an assignment of a shell script. `mise.toml` and `code-slop.toml` of seuhd-infra, pi-mattermost, pi-mail, and mattermost-plugins describe each table and key in a comment above it, with a reference at the end. |
| YAML | The comment at the start of a file, and a comment directly above a key, also of an entry of a sequence, such as a step of a workflow | helm-docs reads a comment with `# --` above a key of `values.yaml` as the description of the key. The workflows, the Compose files, the settings of Spring, and `config/markdown/limits.yml` of the consumers describe a key in a comment above it. |
| XML | The comment after the XML declaration and the document type, and a comment directly above an element | An element is an entry of the data, as a key is in TOML and YAML. `logback-spring.xml` of campus-coffee-consumption describes each element in a comment above it, and the property list of the agent of seuhd-infra describes the job in its first comment. |
| Dockerfile | The comment at the start of a file, after the parser directives, and a comment directly above `FROM` | An instruction is a step of the build, as a statement is a step of a script. A stage is the unit that `COPY --from` and `--target` name, so a comment above its `FROM` documents it, and a comment above another instruction is in the body of a stage. The Dockerfiles of seuhd-infra, mattermost-plugins, and campus-coffee-consumption state in their first comment what the image holds. |
| shellcheckrc, newsyslog.conf | The comment at the start of a file | The manual of the tool documents each key and each field, as the manual of systemd documents each setting of a unit, so a comment above a key or an entry repeats the manual or gives a reason. The first comment of `.shellcheckrc` and `mac/newsyslog.conf` of seuhd-infra states what the file sets, and the last line of the second one names the fields of the entry, as the files of macOS do. |

Every other comment is a pointer, such as a comment after a value, a comment in an array of TOML that spans lines, a
comment above an entry of a YAML sequence without a key, and a comment above a blank line. A version after the commit of
a pinned action, such as `# v7.0.1`, is a directive of the YAML profile, because Dependabot updates it with the commit,
as in the workflows of campus-coffee-consumption.

YAML has a lexer of its own (`Syntax.Yaml`), as the shell has, because a quote opens a scalar only where a value
starts, so that the apostrophe of `don't` stays text, and a block scalar after `|` or `>` ends at the first line that is
not indented deeper than its key or its `-`, so that a `#` in a script of a workflow is no comment. The other formats
use `Syntax.CLike` with two more flags: `escapedComments` keeps `\#` of newsyslog.conf as text, and `heredocs` makes the
body of a heredoc of a Dockerfile a string, as Docker reads it. `doc-blocks` of a profile lets a block comment be a doc
comment by its place, which XML needs, because its only comment is a block, and `prolog` names the lines that can come
before the comment at the start of a file, such as the XML declaration and the parser directives of a Dockerfile.

With `[writing] kinds = ["comment"]`, the writing rules read the comments of these formats in every repository, as they
read the comments of every language that code-slop reads, and the comment rules apply only to the formats that
`[comments] languages` names. The copies of `.claude/code-slop/catalog/` stay out as copies of `vendor`, and the
configuration `.claude/code-slop/code-slop.toml` is a file of TOML of the repository.

### Line length of comments

`short-comment-lines` reads its maximum from `[comments] max-line-length`, as `short-doc-comment` reads `max-doc-lines`,
and without the key it reports nothing, so that a repository that sets no maximum keeps its result. The maximum is not
the `max_line_length` of `.editorconfig`: The table of a check holds every setting of the check, and `.editorconfig`
would be a second place with globs and sections of its own. It would also set no maximum where the rule is needed. On
2026-12-04, the `.editorconfig` of coffee-kitty and campus-coffee-consumption set a maximum only for Kotlin, whose lines
ktlint checks already, and the other consumers had none. One maximum applies to every language of
`[comments] languages`.

The rule counts the whole line of the file, with the indentation and the code before a comment, because a formatter
limits the whole line as well. It counts code points, as `[commit]` does by default, so a tab is one character, and it
counts no line end, so the carriage return of a Windows line end is none. The maximum belongs to the lines of a file
and not to a kind of comment, so a doc comment and a pointer follow the same maximum, and a line with several comments,
such as `call(/* force = */ true) // see the note`, gives one violation. `LongCommentLines` therefore checks the lines
of the comment groups of a file together. It looks up the text of a line by the line number in
`CommentGroup.textLines`, which the extractor sets: Two doc comments on consecutive lines form one group, and the lines
`/**` and `*/` of the second one hold no text, so the index of a text line is no offset from the first one. A comment
of a program in a string, such as an awk program in a shell script, is a line of the script as well: The program keeps
the lines and the offsets of the script, so the rule counts the line from its start in the script, with the maximum of
the script, in a file whose language `[comments] languages` names.

A line passes when no change of its comments can shorten it: a license notice, a directive, which is no comment for the
comment rules, and a comment text of one word. A directive passes also after code, because its tool reads it on the line
of the code, and a move above the code changes what it applies to, as for `# zizmor: ignore[...]`, `//
eslint-disable-line`, and the version after the commit of a pinned action, which Dependabot reads and updates on that
line. The YAML profile names that version as a directive, so `LongCommentLines` has no case of its own for it. A comment
of one word passes also after code, because it is often a marker of a tool that the profiles cannot list in full, such
as `# v4` and `# tag=v4.2.3` after a pinned action, `/* @__PURE__ */` of a bundler, `# gitleaks:allow`, and `//
NOSONAR`, and its tool reads it on the line of the code. A link is the exception: After code, it can move to a line of
its own above the code, so it passes only without code before it. Any other comment after code can move as well, so such
a line fails above the maximum. The first line of a pointer to an external constraint holds the prefix, the link, and
the first word of the reason, which `comment-is-a-pointer` requires on one line, so it passes when it holds no more, as
the pointer to the manual of bats in `tests/nas-cert-check.bats` of seuhd-infra. `CommentRules.externalPointerStart`
decides for both rules which line starts such a pointer: the first line of the text of a comment that is no doc comment,
where `pointers` names `external`. `CommentRules.holdsOnlyLinkAndWord` decides whether that line holds only the prefix,
the link, and one word, with the prefix of the repository. A later line of a comment with the prefix starts no pointer,
and a wrap shortens it. An exemption comment exempts a line that has to stay long, such as a table in a comment.

With 120 characters, the rule finds the four comments of the catalogs that pull request #61 wrapped, and on 2026-12-04
two comments of the workflows of code-slop. In the languages of their `[comments] languages`, it found 2 lines in
seuhd-infra, 15 in pi-mattermost, 200 in pi-mail, 98 of them after the code of a test, and 12 in mattermost-plugins. On
2026-12-05, the rule that checks each line once by its line number found the same lines as before in the six consumers
with 120 characters, because none of them has a long line with several comments, with a line end of Windows, in the
second of two doc comments on consecutive lines, with the prefix of an external pointer on a later line of its comment,
or with a directive, a link, or an external pointer after code. With 80 characters, it found one more line, the link
after `management:` in `application.yaml` of campus-coffee-consumption, while the 19 versions after the commit of a
pinned action in campus-coffee-consumption and coffee-kitty and the two `zizmor: ignore` directives after
`workflow_run:` of campus-coffee-consumption pass as directives. `cli/src/test/resources/variants/comment-lines/` and
`directives-after-code/` hold such lines.

## Version of code-slop in a repository

A repository should pin one version in one place: the tool `http:code-slop-cli` of its `mise.toml`, with the URL of the
jar of the release and its checksum, as `README.md` shows. Everything else reads the version from there:

- The launcher of the hooks runs the jar of `mise where http:code-slop-cli`, and `vendor --check` fails when the
  vendored files come from another version.
- A Gradle build reads the version from `mise.toml` in `settings.gradle.kts`, declares the library `code-slop-models` in
  a version catalog of its own, and resolves both jars from an Ivy repository with the download URL of the release as
  its pattern. Gradle reads the file, not mise, so the build works in an IDE that starts Gradle without mise on the
  `PATH`. Dependency verification checks the checksum of the library in `gradle/verification-metadata.xml`.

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

A task of the build then runs `codeSlop.cli` with `JavaExec` under its old name, such as `markdownLimits`, and a
subproject depends on `codeSlop.models`. The regular expression `pin` accepts both quote styles of TOML and the keys in
any order. It reads only an inline table in `mise.toml`, while the runner and `vendor --check` also read the other
configuration files of mise and a table `[tools."http:code-slop-cli"]` (consumers.md), so a repository with such a pin
must adapt the expression.
A repository that needs only the library and makes the models optional should read the pin only when it
includes the subproject, as `models/README.md` shows, so that a build without the models does not depend on the spelling
of the pin. Because of the classifier in the pattern of the Ivy repository, a request of IntelliJ for a sources jar asks
for a file that the release does not have. Without the classifier, the request would return the jar under the name of
the sources jar, which fails the dependency verification. A consumer with a local Ivy repository of the same layout
resolved the jar this way on 2026-11-27, and mise installed it as `code-slop-cli-<version>.jar`, the name that the
launcher looks for. `gradle localRelease` writes such a repository with the three jars to `build/release`, which a
consumer passes as `-PcodeSlopReleases=file://...`. The redirect of the download URL of GitHub is untested until the
first release. The jars are reproducible, so a build of the commit of a release has the checksum of the release asset.

`vendor` writes the skills to `.claude/skills/` for Claude Code and to `.agents/skills/` for Codex and pi (`[vendor]
skills-dir`, a path or a list of paths), and one copy of the catalogs, its manifest `vendor.tsv` (`[vendor] manifest`,
default `.claude/code-slop/vendor.tsv`), and optionally the configuration `code-slop.toml` to `.claude/code-slop/`, so
that the root holds none of these files. `[vendor]` sets `skills` (default `review-tests` and `review-tests-diff`),
`catalog` (the parts `rules`, `profiles`, and `mutation`), `languages` (of the profiles and of the mutation tools),
`launcher`, `runner`, `pi-extension`, and `registrations`, where an empty path leaves the file out. The runner stays
next to the launcher, where the launcher looks for it, and `vendor` writes the path of the launcher into the pi
extension and into the snippets of `vendor --check`. Each copy of a skill names the shared catalog by its path relative
to the directory of the skill, such as `<skill-dir>/../../../.claude/code-slop/catalog/` in `.agents/skills/`. A
paragraph or a list item of a copy with a line that the longer path makes longer than the 120 characters of the plugin
is wrapped again, so that the copy keeps the limit of the plugin. Claude Code reads only `.claude/skills/`, and pi 1.6.1
and Codex 0.172 read `.agents/skills/` but not `.claude/skills/`, which `codex debug prompt-input` and the resolver of
pi showed on 2026-11-29, so no client sees two copies of a skill. A skill that reads the files of another skill, such as
`review-tests-diff` those of `review-tests`, needs that skill in `skills`, and `vendor` refuses a list without it. The
launcher runs the jar through the runner, which finds Java 17 or later and the jar that the mise configuration pins in
the data directory of mise, so a launcher needs its runner. `vendor --check` compares `.claude/settings.json` and
`.codex/hooks.json` of the agents in `registrations` with the templates of the plugin, because `vendor` does not rewrite
them. A group of an event has to reach at least the tools of the group of the template, and a matcher `*`, an empty one,
or none reaches every tool. Next to the launcher and the runner, `vendor` writes a `.gitattributes` that keeps their LF
line endings, because `sh` fails on CRLF with exit code 2, which Codex reads as a block, and Git for Windows checks out
with CRLF by default.

`vendor` writes and deletes only the paths that it manages: the launcher, the runner, their `.gitattributes`, the pi
extension, the directory of each skill of the plugin, `.claude/code-slop/catalog/`, and a hook `pre-push` or
`code-slop-pre-push` in any directory (see "Hook of Git" below). It deletes a file of the previous manifest only when
the file still has the hash of the manifest, refuses a manifest line outside these paths, and replaces a file that it
did not write only with `--force`. `vendor --check` also lists the vendored directories, so it fails on an added file
as well as on an edited, deleted, or renamed one, on a launcher without the executable bit, and on a manifest of
another version. It names one violation for each copy, and each violation of the mise configuration, such as a pin of
another version next to a missing `postinstall`. The manifest records the languages that `vendor` chose, and the check
compares the profiles and the mutation tools of these languages, so that its result does not depend on Git. Without
`languages` in the configuration, it also names each language of the test files that has neither profiles nor
mutation tools in the copy. [consumers.md](consumers.md) shows the step in the CI of a consumer.

## Reports of the skills

Each review skill writes its report to `build/code-slop/<name>.md` below the root, or to a path that the user names.
Before the first write, it creates the folder with a `.gitignore` that holds `*`. Git then ignores every file in the
folder, the `.gitignore` included, also in a repository that does not ignore `build/`, such as seuhd-infra,
mattermost-plugins, and pi-mail on 2026-12-03. The checks of code-slop read only the files that Git lists or would
list, so neither `check-markdown` nor the hook after the edit checks a report, and the `.gitignore` of the consumer
stays as it is. In seuhd-infra, `check-markdown` gave one violation of `markdown-file-has-limits` for each report
before, and none after. `SkillReportsTest` runs the command of the skills, which is the same in each of them, in such a
repository, and passes the edit of a report to the hook with the events of Claude Code, Codex, and pi.

## Paths from a configuration or a manifest

Every path that a configuration or a manifest names goes through `RepositoryPaths` before code-slop reads, writes, or
deletes the file: the paths of `[vendor]` and of the manifest, the baseline of `scan-tests`, the limits file and the
rule index of `check-markdown`, the ADR directory of `check-comments`, and the configuration file itself, so that every
command refuses a configuration that links out of the repository. The hook reads the configuration of HEAD instead and
follows a committed link only to a file of the same commit. `RepositoryPaths` refuses an absolute path, an empty, `.`,
or `..` segment, and a symbolic link that leads out of the root. `vendor` also refuses a symbolic link inside the root,
because a write through it would change a file that `vendor` does not manage. `check-markdown --fix` writes no file that
Git ignores, and it replaces a file through a temporary file and an atomic move, as `vendor` and the baseline do.

## Thresholds after a merge

The coverage minimums and the thresholds of PIT are those of Coffee Kitty and campus (ADR 011), and the limit of CPD is
measured on the code of `main` (ADR 007). After a merge, they must be measured again and the new values must go into
ADR 011, and a threshold must not be lowered.
CI runs PIT in parallel jobs over groups of packages, each with the thresholds of
`gradle.properties`, and the last job of `cli` takes every package that the other jobs leave out. Each night, a job runs
PIT over all of its classes and keeps the report in the cache of `main`. The build of a change runs PIT only over the
classes that the change since that report can affect, which `mutation --tool pit --targets` chooses
(`scripts/pit-job.sh`, `docs/mutation-testing.md`). The full run also keeps the record of the reads, the files that each
test class read, so that a changed file outside the sources counts as a change of its readers (ADR 020). A pull request
restores only a report that a run on `main` wrote, and the choice runs over every class when the report does not come
from the history of the base branch or does not cover the classes of its job.

## Interface of the checks

The checks of commit messages (`check-commit`), Markdown files (`check-markdown`), comments (`check-comments`), and the
messages of the code (`check-messages`) implement the interface `Check` in
`cli/src/main/kotlin/de/seuhd/codeslop/cli/check/Check.kt`. The command line runs each check as a subcommand of the same
name, and the hook dispatcher calls it after a tool call of an agent.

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

The exit codes are those of a hook of Claude Code, which the hooks of the four repositories of ADR 001 used before: 0
when the target is clean, 2 when it has violations, which blocks the agent, and 1 when the check failed. The command
line prints the violations and failures on stderr and the notes on stdout.

`Checks` in `cli/.../checks/Checks.kt` registers the four checks, whose implementations `CommitCheck.kt`,
`MarkdownCheck.kt`, `CommentCheck.kt`, and `MessageCheck.kt` are in that package, next to the files that they use.

### Command line of the checks

```text
code-slop check-commit   [--root <dir>] [--config <file>] (--range <range> | --message-file <file>)
code-slop check-markdown [--root <dir>] [--config <file>] [--fix] [--only rule-index] [<path>...]
code-slop check-comments [--root <dir>] [--config <file>] [--drafts] [<path>...]
code-slop check-messages [--root <dir>] [--config <file>] [<path>...]
```

Without `--root`, the root is the worktree that holds the working directory. A path names a file, or a folder for the
files below it that Git lists, tracked or untracked and not ignored, and outside a Git repository for every file below
it (`util/PathArguments.kt`). A folder without such files leaves nothing to check, and no path checks the whole
repository. `--help` after a command prints its usage on stdout and exits with 0, before the command reads an option
or its input, and `code-slop --help` prints the usage of all commands.

## Configuration of a repository

A repository configures code-slop in `code-slop.toml` in its root. The command line also looks for `.code-slop.toml`,
`config/code-slop.toml`, and `.claude/code-slop/code-slop.toml`, in this order, so that a repository can keep the file
with its other configuration or out of sight. A repository must have at most one of these files: `Config.load` reads
it, and a second one is an error of every command (exit code 1), so that no file can replace the configuration of
another place. Without a file, every check uses its defaults. The hooks read the file of a commit, the first in this
order when a commit holds two, and the baseline guard reports the second file as a `change-weakens-test` violation.

The file is TOML. `config/Toml.kt` reads the subset that a configuration needs, which is everything except dates and
times, because the jar has no dependency besides the Kotlin standard library. Each check reads its own table, such as
`[commit]`, `[markdown]`, `[comments]`, or `[tests]`, with `config.table("markdown")` or a dotted key such as
`config.int("markdown.line-length")`. The getters of a type, `string`, `int`, `bool`, `strings`, `table`, and `tables`,
throw a `ConfigException` that names the key with its table and the value when the value has another type, such as
`[comments] max-line-length is "120", which is no integer.`, so that a value of the wrong type cannot turn a setting
off. `value` does the same for a part of a dotted key that is no table. The command line reports the exception with exit
code 1, as it reports two configuration files. A key that takes two types, such as `max-sentence-words` of `[writing]`
or `skills-dir` of `[vendor]`, reads `value` first and then the getter of its type. `Loosening` reads the configuration
of a base revision with `Config.lenient`, whose getters give null for a value of another type, as the getters did before
this check, so that the comparison treats such a value of the base as absent and goes on when the working tree corrects
it.

### Avoided words

`[vocabulary.avoid]` is one list of the words and phrases that the prose of a repository avoids, each with the text
to use instead, and `check/AvoidedWords.kt` is the one matcher of it. A word or a phrase matches as a whole word in any
case, the words of a phrase match across any space or hyphen, and a character of zero width hides no word. `find`
returns the uses of a line in their order and leaves out a word inside a longer phrase that the line also uses, and
`findAt` gives their places, so that the writing rules match a phrase across the lines of a paragraph. Code spans,
link targets, and URLs are not prose.

- `check-markdown` applies it to the lines of each Markdown file outside the front matter and the code blocks
  (`no-avoided-words-in-markdown`), fenced or indented, also without a limits file.
  `checks/markdown/MarkdownExemptions.kt` reads the exemption comments of a file from HTML comments outside the code
  blocks. The glossary of `[vocabulary] glossary` defines the words of its table of vocabulary to avoid, so
  `no-avoided-words-in-markdown` leaves these words to it in its own text.
- `check-comments` applies it to each comment line outside a directive of a tool and the code of a comment
  (`no-avoided-words-in-comments`), with the exemption comments that `checks/comments/CommentExemptions.kt` reads: an
  exemption comment covers its own line after code, the rest of its comment, or, at the end of its comment, the
  comment or the declaration right below it without its body. `[comments] rules = ["no-avoided-words-in-comments"]`
  applies it without the other comment rules.
- `catalog --check` applies it to every line of the catalogs and the profiles of this repository, without exemptions,
  besides `rules/writing.toml`, which lists the words that its rules detect.
- `no-avoided-words-in-messages` of `rules/writing.toml` applies it to commit messages, messages, and the texts of a
  session.

`ExemptionComment` parses every exemption, so the form of `[exemptions] after` applies to the avoided words as well,
and no other key exempts a file or a line. `AvoidedWords.forRepository(config, root)` adds the rows of the glossary of
`[vocabulary] glossary` that avoid a word in every sense, and the checks of the repository take their words from it.
A further check, such as one of the messages of a program, must take an `AvoidedWords` from it, call `find` on each
line of its text, and skip the lines that an exemption comment covers.

## Test scanner

`code-slop scan-tests [<path>...]` scans the given test files and the test files of the given folders, or every test
file of the repository, and prints each error as `path:line: [key] message`. A detector runs on a test file when the
file has the language of its profile and the profile applies to the file. The exit codes are those of the checks.

The scanner reads the test files of Kotlin, Go, TypeScript and JavaScript, Swift, the shell, and Python. Each test file
gets the rules of every language, `repeats-production-text`, `compares-incidental-prose`, and
`tests-copied-production-function`, and the rules of the profiles that apply to it. Python has no profile yet, so its
tests get only the rules of every language. These rules read the `assert` statement, the docstrings, and the indented
blocks of Python. The profile of Bats applies to a file with `@test` or with a shebang of `bats`, so a test of shunit2,
such as `files_test.sh`, gets only the rules of every language as well. The scanner does not read the tests of Lua,
which a language adapter declares with `scanned`. No profile describes busted, the test framework of Lua, so
`repeats-production-text` cannot read its assertions, and `tests-copied-production-function` cannot find the `end` of a
function of Lua. A scan of the tests of Lua would apply `repeats-production-text` to some of its assertions only.
[Limits of the test scanner](#limits-of-the-test-scanner) lists the frameworks without a profile.

A support file of the tests is a file that the tests use and that holds no test, such as a stub script that a test
puts on its path or a file that a test loads. The scanner takes a script without an extension in a directory of the
tests, such as a stub in `tests/nas-acme/`, as a support file when the shebang names an interpreter of a language that
the scanner reads (`TestFiles.supportOf`). It runs on such a stub only the detectors that read stubs
(`SupportDetector`), with the profiles of its language whatever their markers: `double-reads-arguments-by-position` of
Bats and of Node.js, also of `args.slice(4)`, and `double-discards-needed-data` of Node.js, a parameter with a leading
underscore in a member of a fake class that implements an interface of the production code.

The scanner also takes each file of the language of a test file that the test loads, also through another loaded
file, and that is neither a test nor production code (`SupportFiles`), such as the fake `test/launcher/fake-tmux.ts`
that a test of TypeScript imports by a relative path, or `tests/helper.bash` of `load helper` in bats ([Functions of
the tests](#functions-of-the-tests)). Its code runs in the tests, so the scanner reads it with the detectors and the
settings of the test files that load it (`TestFunctions.loaders`), such as `[tests.bats.bash-files]` of each of these
tests for `ignored-check-status`, where the oldest Bash decides. A helper that compares the output with itself or a
bare `skip` in it gives a finding, as in a test file. `fixed-sleep` and `uncontrolled-clock-or-locale` read neither a
stub nor a loaded file, because a stub or a fake sleeps or reads the clock to stand for a slow command, a hang, or a
service that the test needs. A command that names a loaded file, such as `scan-tests tests/helper.bash`, scans it, the
hooks scan it after an edit, and `--list` prints it.

The detectors of Bats find these forms of a status that a test does not check:

- `ignored-check-status`: `! cmd` that does not end the test or the function, which bats ignores, and `local`,
  `export`, `readonly`, `declare`, or `typeset` with a command substitution in a value, such as `local out=$(render)`,
  which returns the status of the declaration. ShellCheck reports these forms as SC2314, SC2315, SC2251, and SC2155,
  which the profile names as the native tool. A command that ends a clause of a `case` statement, before `;;`, `;&`,
  `;;&`, or `esac`, ends the test or the function when only the later clauses of the statement follow it, as
  `print) [[ -e $BATS_TEST_TMPDIR/loaded ]] ;;` in the stand-in `launchctl` of seuhd-infra, which the Bash 3.2 of
  macOS runs and which gives its status to the code that calls it.
- `swallowed-failure`: a check followed by `|| true`, `|| :`, or `|| return 0` in a test. A check is `[`, `[[`, `((`,
  `test`, `grep -q`, or an assertion of bats-assert. A cleanup, such as `kill "$pid" || true`, and a guard of a
  function, such as `[[ -n $x ]] || return 0` in `teardown`, stay allowed.
- `broad-expected-failure`: `run ! grep` and `! grep` as the last command, which also pass when grep fails with the
  status 2 of an error, where `run -1 grep` accepts only no match.
- `proof-by-absent-log-line`, a candidate: `[[ $output != *"<text>"* ]]` where the production code spells out the text
  with at least three words.

`JqCalls` reads the calls of jq in a shell file from `ShellCommands.all`, which reads a command over its continuation
lines and over the quotes and the command substitutions that span lines, and then the commands of its substitutions. The
filter of a call is its first argument that is no option, no value of an option, such as `--argjson` or `-L`, and no
redirection, and the options after the filter count as well, as jq reads them. A filter in single quotes, in double
quotes without an expansion, or without quotes is a program of jq (`JqProgram`) at its offset in the shell file. A
filter of `-f` and a filter with an expansion are none. `JqModules` links a test to the functions of the production
modules of jq that its calls run: a module that a filter loads with `include` or `import` is `NAME.jq` or `NAME/NAME.jq`
in a directory of `-L`, with each expansion as any name, as for a sourced script, or in any directory without `-L`. A
name of the filter that the module defines is a call of the module, and so is `alias::name` after `import`. Two rules
read the calls of jq:

- `always-passing-test`: a call with `-e` or `--exit-status` and without `!` before it, whose last output compares an
  expression with itself by `==`, `<=`, or `>=`, such as `jq -e -n '"x" as $x | $x == $x'`. The last output is the last
  stage of the filter after `|` and `,` outside brackets, `if ... end`, and definitions. A comparison in an operand of
  `and`, `or`, `//`, or an assignment does not count, and neither does an expression with `input`, `inputs`, or `now`.
- `expected-from-code-under-test`, a candidate: the expected value of a check runs a function of a production module,
  such as `[ "$output" = "$(jq -L lib 'include "report"; summary' in.json)" ]`. The expected value is the right operand
  of a comparison in `[`, `[[`, or `test`, the second argument of `assert_equal`, and each argument of another check,
  such as `assert_output` or the pattern of `grep`, as for the boundary values below (`CheckOperands`). Whether the
  module is the code under test needs a review. In seuhd-infra at 1181d5c, the five calls of `lib/mac-report.jq` in
  `tests/mac-agent.bats` compute the actual value, and the scanner reports none of them.

`boundary-from-production-constant` of Bats finds a read of a constant of a limit of a production script that the
test sources (`BatsConstraintConstant`). The scripts are the production scripts that the test file loads, or a file
of the tests that it loads, such as `tests/helper.bash` ([Functions of the tests](#functions-of-the-tests)). The path
after `source` or `.` holds each expansion as any name: `"$SOURCE_DIR/mac/$1"` matches each script in a directory
`mac`, and `"$1"` every script. A constant is a name that
such a script assigns a number at the start of a line, also after `readonly`, `export`, or `declare -r`, and a read
is an expansion in the code or in double quotes, such as `"$BREW_SECONDS 501 "`, or a name in `$((...))` or
`((...))`. A read after an assignment of the name in the same test or function reads the value of the test, such as
`LOCK_SECONDS=1` before `$((LOCK_SECONDS + 1))`. A line gives one finding with all the names that it reads.

In every language, `boundary-from-production-constant` reports a read of a constant only where it gives a boundary
value (`BoundaryValues`, and `ShellBoundaries` for Bats), so that each finding passes a wrong value of the constant:

- An operand of arithmetic is one, such as `MAX_TITLE + 1` or a name in `$((...))`, and so is a compared value of a
  check, such as `assert.equal(slept(), WATCH_FOR_MS)` or `"$BREW_SECONDS 501 "*` in `[[ ]]`.
- An argument of a call in the expected value of a check is none, because the call builds that value and the
  constant only fills its text, such as `"$(say timed_out "$RECEIVER" "$SEND_SECONDS")"` on the right of `==`. The
  expected value is the argument of a matcher after `expect(...)` or `assertThat(...)`, the first argument of an
  assertion function of Kotlin, such as `assertEquals`, the second of one of Node.js, such as `assert.equal`, the right
  operand of a comparison in `[`, `[[`, or `test`, the second argument of `assert_equal`, and the arguments of the
  other checks of the shell, such as the pattern of `grep`.
- An argument of an action, a call that is a statement of its own and whose value the test drops, such as
  `mock.timers.tick(BATCH_MS)` or `advance_clock "$CACHE_SECONDS"`, is one only when a check of its block follows it
  before the next read of a constant, or is the check that holds that read. Otherwise the constant only moves the code
  under test to a state, and the test checks no value that the constant sets. A command whose output a pipe or a
  redirection takes is no action.
- An argument of a call whose value the test uses is one, such as `"x".repeat(MAX_FIELD_BYTES)`, and so is a read in a
  command substitution that computes an argument of an action.

The scanner skips the files that Git ignores and the generated files and the code of other projects that a language
adapter declares as globs relative to the root: `build/**` and `.gradle` for Kotlin, `vendor/**` for Go, `.build/**`
for Swift, `node_modules`, `dist/**`, `*.d.ts`, and `*.min.js` for TypeScript, and the vendored and installed packages
of Python, such as `_vendor`, `site-packages`, `.venv`, and `.tox`. A directory named `build` or `vendor` deeper in the
tree, such as a Go package, holds sources and is scanned. It also skips a test file that marks itself as generated, with
the comment `Code generated ... DO NOT EDIT.` of Go before its code or with `@generated` in a comment of its first ten
lines, since nobody can fix a finding there. Outside a Git working tree, or without Git, the scanner walks the files on
disk without the generated ones and says so, and a root that does not exist is a failure. A test file is read as UTF-8,
and a byte that is no UTF-8 becomes the replacement character. The lexer of its language blanks the comments and the
text of the string literals, so that the detectors match only code. The code of an interpolation of a template stays
code, such as `Thread.sleep(100)` in `"${Thread.sleep(100)}"` or `"$name"` of Kotlin, `` `${...}` `` of TypeScript,
`"\(...)"` of Swift, the replacement fields `{...}` of an f-string or a t-string of Python, and `$(...)` and
`` `...` `` in double quotes and in the body of a heredoc whose delimiter has no quote, such as `<<EOF`, and each
literal part of the template is a string literal. In a Kotlin string with an interpolation prefix, such as
`$$"$x $${y}"`, only a run of as many dollars interpolates. An expansion of a variable in a string of the shell, such as
`"${x:-y}"`, stays text. In a field of Python, the code ends at a conversion such as `!r`, at the `=` of the debug form,
or at the `:` of a format spec, which is text except for its fields, and `{{` and `}}` are text. A prefix of a Python
string, such as `rf`, opens it only where a word starts. The body of a heredoc ends at the line that is its delimiter,
after the tabs at its start for `<<-`, and it is a string token also without substitutions. A pattern of a clause of a
`case` statement of the shell starts after `in` or after the `;;`, `;&`, or `;;&` that ends a clause, with an optional
`(`, and ends at the `)` outside brackets on its line, such as `'print system' | -x)`. The lexer keeps the patterns and
blanks their brackets, which are no brackets of the code. It reads `case` and `esac` only where a command starts. A
command starts after each pattern, for `ShellCommands` of the detectors and for `check-messages`, and none starts in a
pattern. The text of a program of another language in a string or a heredoc, such as the program of `awk '...'`, is a
string literal, and no line of it is a command of the shell. The scan skips a test file that is a symbolic link with a
note, and a full scan skips a test file that Git
lists but the working tree no longer has. A test file that the scan cannot read, such as one over 2 MB, is a failure,
on which the hooks block. A rule gives one finding per line where the detectors of two profiles of a file find it, such
as Vitest and `node:test`.

The detectors and `check-messages` read the calls of a file as chains of names (`Call.of`), such as
`assertThat(x).isEqualTo(y)`, and the imports resolve the first name of a chain. A reserved word of the language starts
no chain. A chain can start at `this` or `super`, such as `this.notices.includes(text)` in a method of a fake, and the
name of its call keeps the word, so that an import of the same name, such as `sleep`, does not resolve a method of the
object. `this(...)` and `super(...)` call a constructor and are no calls of the detectors and of messages. The scope
function of Kotlin on the object, such as `this.run { }`, keeps the scope of the code around it for
`boundary-from-production-constant`.

- A comment `code-slop: allow <key>[,<key>...] <reason>` covers its own line, or, on a line of its own, the statement
  after its comment with the blocks that the statement opens, such as an `if` with its whole condition, its block, and
  an `else` after its closing brace. The statement ends at `;`, at a bracket without a partner, or at a line break
  outside brackets that no operator continues, such as `||` at the end of the line. A `;` in the head of an `if`, `for`,
  `switch`, or `select` of Go belongs to the head. In Python, a statement that ends with `:` also covers the lines that
  are indented deeper. Above a class or a `describe` block, the comment covers only the head, since the tests inside
  need exemptions of their own. `code-slop: allow-file <key> <reason>` covers the file. The reason needs at least two
  words, and an unknown key and an exemption of a rule that the scan checks in the file but that covers no finding are
  errors of their own (`exemption-comment`). `check-comments` keeps the exemption of a class for its body. The exemption
  comment must start the text of its comment line, or follow a pattern of `[exemptions] after`, such as `'ADR-\d{3} '`,
  in a repository with comment rules that allow only some forms of comment. `ExemptionComment` parses it for the
  scanner, `check-comments`, `check-messages`, `check-markdown`, and the writing checks.
- An exemption comment without code before it continues on the next lines of its comment, up to three lines in all, so
  that it fits the line limit of its file. Line comments on consecutive lines without code before them are one comment.
  The keys stand on the first line, and the reason is the text after them on all lines, so it can start on the second
  line. The exemption comment stops at an empty comment line, at a line with another directive of code-slop, and at the
  end of the comment. Its errors name its first line.
- The baseline `code-slop-baseline.tsv` (`[tests] baseline` sets another path, such as `.claude/code-slop/baseline.tsv`)
  holds the count of errors per rule and file that the repository tolerates, one entry per line with the rule, the
  file, and the count separated by tabs. A scan fails when a file has more, and a full scan fails when a file has
  fewer, so that the baseline only falls. A line that is no entry is a failure that names the line, and
  `--update-baseline` then leaves the file as it is. `--create-baseline` writes it once,
  `--update-baseline` lowers it and refuses to raise it, and `--check-baseline-against <rev>` fails when the baseline
  allows more than at the revision or the configuration checks less than at the revision, which CI runs against the
  base of a pull request. This baseline guard reads the
  baseline of the revision at the path that the configuration of the revision names, so moving the baseline changes
  nothing. A revision without a baseline allows no error, and a revision that does not resolve, such as a base that CI
  did not fetch, fails with exit code 1. A revision without a baseline, a configuration file, and the manifest of the
  vendored copies of code-slop is the state before the adoption, where no check of code-slop ran, so the first baseline
  of a change against it passes. The hooks run the same baseline guard in a turn (ADR 012).
- The configuration only gets stricter in a change as well: `Loosening` compares the configuration of the working tree
  with each configuration file of the revision, or with the defaults without one, and reports as `change-weakens-test` a
  rule turned off, a new glob of `exclude` of `[tests]` or of a rule, a glob dropped from `[tests] include` or
  `[tests] data`, a prefix dropped from `prefixes` of `boundary-from-production-constant`, a raised `min-words`,
  `heuristics = "report"`, `[exemptions] after` removed or a new pattern in it, a Bash of 4.1 or later in
  `[tests.bats] bash` after an older one, a new pattern of `calls` or matcher of `present` in `[tests.searches]`, and
  `[hook] tests` or `stop` turned off. A glob of `[tests.bats.bash-files]` that named an older Bash loosens the check
  when its files then run with a Bash of 4.1 or later, because the change removes the glob or gives it such a Bash. A
  first pattern of `[exemptions] after` changes the form of the exemption comment, and it counts only when it also
  accepts the plain form. The baseline guard reports a configuration that cannot be read, such as one in two files, in
  the same way, so that a hook blocks on it.
- A file that Git sees as renamed keeps the counts of its old path: The scan and `--update-baseline` follow the renames
  since the commit that last changed the baseline, and the baseline guard follows the renames since the revision.
- `--candidates` also prints the findings of the heuristic detectors, which only the review skills judge. The errors go
  to stderr and the candidates to stdout. `--list` prints the test files among the given files instead, with the files
  that a test loads, and `--list-data` prints the data files of the production code.
- `uncontrolled-clock-or-locale` leaves out a read of the clock whose value only limits a polling loop
  (`ClockDetector`). Such a read stands in the condition of the loop or of a branch inside it, such as
  `if (Date.now() > end)`. It can also set a local variable that only such conditions read after the assignment, such
  as `const end = Date.now() + ms`. A call of `date` in the shell reads no clock when `-d` or `--date` gives an instant:
  `@<seconds>`, a time with an offset such as `2026-10-31T00:00:00Z`, or a date that `-u` or `TZ=UTC` reads in UTC.
  The call depends on no time zone when a format without the names of the locale prints the instant in UTC or as
  `+%s`, so `date -d 2026-03-01 +%s` stays a candidate.
- `repeats-production-text` compares the string literals that an assertion compares, which are the values of
  `assertThat`, `expect`, the assertion functions, the assertions of testify that `always-passing-test` reads, also
  through `assert.New(t)`, `require.New(t)`, or a suite, and a string next to `==`, with the strings of the production
  code at word boundaries. The signature of an assertion function, as testify, JUnit, kotlin.test, XCTest,
  `node:assert`, or unittest documents it, decides which of its arguments are values: not its message, such as that of
  `Truef`, the code that it runs, such as the block of `assertThrows`, or the request of `HTTPBodyContains`. A function
  that no framework declares, such as a helper of the tests, compares its first two arguments and its trailing lambda,
  also in the shell, where every argument of bats-assert is a value. The condition of an `assert` statement of Python is
  a value up to the comma before its message. An operand of `==` ends with its statement: at `;`, at a line break
  outside parentheses and brackets that no operator continues, and at `&&`, `||`, and a reserved word of the language,
  such as `and` of Python. Each literal part of a template is a string of its own, in the tests as in the production
  code. The name of a test, the message of an assertion, and a check that a text is absent do not count as compared
  text. The fixtures and helpers in a directory such as `test`, `e2e`, or `testdata` do not count as production code,
  and neither do the tools in a directory whose name starts with a dot, such as a fake server in `.cursor`, and the
  documentation of the production code: a comment, which the lexer blanks, and a docstring of Python, a string literal
  that is a statement of its own.
  - A check is one of absence when it passes without its text. `AbsentTexts` reads the text of a search, such as
    `strings.Contains`, `includes`, `has`, or `in`, and the operands of `==` and `!=`, in a condition whose value an
    assertion or an `if` sets: `true` for `assertTrue` or `assert.ok`, `false` for `assertFalse`, `assert.False` of
    testify, also of `assert.New(t)` or a suite, an equality with `false`, `isFalse()`, `toBeFalsy()`, or the body of an
    `if` of Go that calls `t.Error`, `t.Errorf`, `t.Fatal`, or `t.Fatalf` of a `*testing.T` or `testing.TB`. `.not` of
    `expect`, `!`, `not`, `.not()`, a comparison with `false`, and `!=` turn the value over, and `&&` and `||` keep it
    for their operands. `[searches]` of a profile adds the searches of a library and its matchers of presence, such as
    `queryByText` of Testing Library and `toBeInTheDocument`, so `.not.toBeInTheDocument()` checks an absence. Such a
    search looks for the texts of all its arguments, because a helper can take its text at any position, such as
    `withText(posts, text)`. `[tests.searches]` of `code-slop.toml` adds the searches of a repository, with the same
    keys, to every test file. A test command of Bats with one comparison is a check of absence with `!=` or with `!`,
    such as `[[ $output != *"text"* ]]`. A search in a condition that no assertion or failure sets, such as an `if` of
    Kotlin, counts as compared text.
  - A comparison of the count of the results of a search with 0 is a check of presence or of absence. The count is
    `len(x)` of Go and Python, or `x.size`, `x.length`, or `x.count`, also as a call. `x == 0`, `0 >= x`, and `x <= 0`
    pass without the text, and `x != 0`, `x > 0`, and `0 < x` with it. `x.isEmpty()` and `isEmpty` of Swift turn the
    value of the search over, and `x.isNotEmpty()` keeps it. An equality with a number, such as
    `assertEquals(0, x.size)` or `toBe(0)`, reads 0 as false and another number as true, and so do `hasSize`,
    `toHaveLength`, `toHaveCount`, and `Len` of testify. `isEmpty()` of AssertJ, and `Empty` and `Zero` of testify,
    expect false. The shell has no count that the rule reads.
  - A string literal or a local value that is an argument of a call inside a compared value is a test input, such as
    `"x"` in `assertThat(f("x")).isEqualTo("x")` or in `assertEquals("x", f("x"))`, and an argument after a label,
    such as `f(text = "x")` or `f(text: "x")`, as well. In the shell, the call is a command of a command substitution
    inside a compared value, such as `"$(bin/greet.sh "x")"`. A compared text with the same text as such an input of
    the same test is supplied, wherever the input stands in the test. These calls give no input, so their texts stay
    compared text:
    - A search, such as `strings.Contains`, `contains`, `includes`, `grep`, or a search of `[searches]` of any profile
      of the language or of `[tests.searches]`, and a call in the text that a search looks for, such as `[]byte("x")`
      in `bytes.Contains(out, []byte("x"))`. Of `strings.Contains` and a search without a receiver with more than one
      argument, such as `contains(out, "x")`, the first argument is the text that the search looks in.
    - A call that builds the expected value, such as `fmt.Sprintf`, `errors.New`, a conversion such as `[]byte`,
      `listOf`, `List.of`, `Regex`, `expect.stringContaining`, or `printf` and `echo` of the shell.
    - A call in a matcher of a chain, such as `json("x")` in `assertThat(out).isEqualTo(json("x"))`, or in the
      expectation of MockMvc, such as `jsonPath("$.m").value("x")` in `andExpect`.
  - The strings of a check driver outside the directories of tests, such as `scripts/checks/`, count as production
    code, so a test that shares a text with its driver gets a finding of `repeats-production-text`. So do the strings
    of a script without an extension, such as `bin/notify` with `#!/usr/bin/env bash`, in the language of its shebang.
  - The values of a data file of the production code count as production text as well (`DataFiles`). A data file is a
    file of tab-separated values, comma-separated values, or JSON outside the directories of the tests and of the
    tools, as for a production file. A string literal of a production file names it by its path relative to the
    directory of that file or to the root, as the end of a longer path, such as `"$REPO_DIR/mac/products.tsv"`, or as a
    path of at least two parts at the end of its path. Its values are the fields of each line of a table and the
    strings of a JSON document without the names of its members, and a placeholder splits a value as it splits a
    string literal. The values count for the tests of the language of each production file that names the data file,
    and for every language when the globs of `[tests] data` name it. A value needs the `min-words` of the rule, as a
    string literal does. In six repositories, a compared text equal to a value of fewer words matched 394 test lines,
    and 3 of them repeat a value of a table, such as the option `--version` of `mac/products.tsv` in seuhd-infra. The
    others are names of a protocol, keys of JSON, and invented examples
    ([measurements.md](measurements.md#data-files-of-the-production-code)).
  - A test compares its texts with the production code of its language and of each language whose adapter names it in
    `testedThrough` (`ScanContext.productionPhrases`). The adapter of jq names the shell, because a module of jq has no
    tests of its own and a test of the shell runs it through `jq`, so a test of Bats that repeats a string of
    `lib/mac-report.jq` gets a finding of `repeats-production-text`, as it does for a string of `lib/mac.sh`. A test of
    Kotlin does not compare with a module of jq.
  - A text that the test supplies itself does not count. An asserted string literal is left out when the same test has a
    string literal with the same text before it, outside every check, after `Phrases.normalize`. Such a literal is a
    test input, such as the argument of a call of the code under test or the result of a stub, so a change of the
    wording of the production code cannot fail the assertion. Except for a local value, the scanner does not follow a
    value from the literal to the assertion, because the syntax does not show where a value comes from, so a literal
    with the same text before the assertion counts as its input. A literal outside the checks after the assertion
    cannot supply the asserted value.
  - A literal supplies a compared text that it contains, after its escapes `\n`, `\r`, and `\t` become spaces, such as
    the text of a pane that ends with the message that the test compares. It also supplies a run of at least three words
    of the compared text that no production phrase matches, and the rest of the text decides, such as `status 422:` of
    `status 422: The file has active content`, where the test gave the reason of the server. The name of a test, the
    first string of `it("...")`, `test("...")`, or `@test "..."`, supplies nothing.
  - A literal with a text that the production code spells out as a whole is a copy of the production text, such as
    the label of a button that the test clicks, and no input. The production code spells out a text when a production
    string contains it, or when a production string that a placeholder, an interpolation, or `+` continues builds it,
    such as `"Set my times to " + span` for `Set my times to 08:00-10:00`. `Phrases.of` marks such a production string
    as open on that side. A production string that only holds a part of the text, such as `the channel is archived` in
    `a prompt while the channel is archived`, does not make the text a copy.
  - A local value is an expected value when a check of the same test compares its name as a whole, such as
    `val expected = "..."` before `isEqualTo(expected)` or `want := "..."` before `got != want`. Its value starts with
    a string literal after `=` or `:=` outside the brackets of a call, and the shell reads an expansion of the name as
    a whole, such as `"$expected"`. The literals of the value count as compared text up to the next assignment of the
    name, and a finding names the line of the literal (`LocalValues`). A name that only a check of absence compares
    gives no compared text.
  - The literal of a local value is a test input when the test uses the name outside every check before a check reads
    it, such as `send(prompt)` before `assertEquals(prompt, last())`. A copy of a text that the production code spells
    out stays compared text, as for a literal in the assertion.
  - A test is a statement that an exemption comment above the test covers (`TestRanges`): an outermost statement that
    is no class and no group of tests, such as `describe`, with the lines of annotations above it. It is a function of
    Go with its subtests, a function inside a class of Kotlin, Swift, or Python, a call of `it` or `test`, or a test of
    Bats. A literal of another test of the file, or of a statement of a class or a group outside its tests, is no input.
  - A check is a compared value, an assertion with its message, an `assert` statement, a test command, an assertion
    or a refutation of the shell, a check of absence, a failure of a test of Go such as `t.Errorf`, and an
    expectation of a test double. `[doubles]` of a profile names the expectations of its test doubles in `checks`: a
    stub or a verification, such as `On` of testify, `EXPECT` of gomock, and `every` and `verify` of MockK and Mockito.
    A text in such a call, or in a later call of its chain, is part of the expectation, up to a call of `results`,
    which gives the double its result, such as `Return` or `thenReturn`, so the result is a test input. An expectation
    of a spy of Jest or Vitest, such as `toHaveBeenCalledWith`, is part of an assertion.
  - A regular expression compares the literal parts between its operators, such as `.*`, `.+`, a group, a class, a
    quantifier, or an anchor, without the escapes of its literal characters, such as `\/` and `\.` (`Patterns`). A
    regular expression is a regex literal, such as `/refused the token.*\/pi device add/`, or the first argument of
    `Regex`, `RegExp`, `re.compile`, `re.search`, `re.match`, `re.fullmatch`, or `regexp.MustCompile`.
  - A compared text repeats a production phrase when it holds one word of a value where the phrase is open: the text
    after the value is the start of a phrase that a value opens, as `v1.2.0 has no valid SSH signature` is of
    `$tag has no valid SSH signature of a key in ...`, or the text before the value is the end of a phrase that a value
    continues. The end of one part of a template, the value, and the start of the next part count together, as
    `already sent 10 files` does for `this run already sent ${n} files, the limit ...`. The phrases need at least the
    `min-words` of the rule in the text (`PhraseIndex.crosses`).
  - The rows of an array literal that a destructuring `for...of` reads are compared at each position whose name a check
    in the body of the loop reads, such as the second value of each row of `for (const [path, reason] of cases)` with
    `assert.ok(reason.test(sent.refusal))` (`LoopRows`). The array is the iterable or a declaration before the loop.
  - Each literal part of a template counts on its own, as an input and as an asserted text, as it does for the
    production code. A part that the test supplies is left out, and the other parts of the template still decide. The
    interpolations are values that the test computes, so the scanner can tell where a text comes from only for the
    literal parts, and a part that the test supplies cannot change with the production code while another part of the
    same template can. The finding keeps the line where the template starts.
  - `compares-incidental-prose` gives no candidate for a command line or a list of names: a text with an option, such
    as `-x` or `--max-filesize`, or with a name that holds an underscore and is no variable of the shell, such as
    `stage_giphy`. In the measurement of seuhd-infra, each of the 8 false candidates that are no prose has such a word,
    and none of the 10 true candidates has one.
  - `compares-incidental-prose` leaves out a text that the test supplies as well. Its principle is a sentence that no
    document defines, and its rationale a rewording that breaks the test while the behavior stays the same. The test
    defines its own input, and no change of the production code rewords it, so the text is not incidental prose of the
    behavior.
- `fixed-sleep` leaves out a wait in a polling loop, which waits for a condition (`Loops`). Such a loop is a `while`
  or `until` loop, a Go `for` without a range and without clauses, or a loop whose body leaves it with `break` or
  `return`, unless each pass ends with such an exit. A loop with clauses polls when its condition is empty, negates,
  or calls a function. It also polls when an operand of `&&` or `||` at the top level of its condition reads no
  variable that the first clause declares, such as `emitted.length === 0` in
  `for (let i = 0; i < 100 && emitted.length === 0; i++)`. The clauses of Go and of the arithmetic `for ((...))` of
  the shell follow the same rule, and a loop over a count, such as `for (let i = 0; i < cases.length; i++)`, polls
  nothing.
- `order-dependent-tests` of `node:test` finds a file that starts a mock of the timers two or more times in a run
  (`NodeTestMockTimers`). Each `mock.timers.enable` or `t.mock.timers.enable` starts a mock, because a second enable
  before the reset fails with `ERR_INVALID_STATE`, and the end of a test resets the mock of its context. A test or a
  subtest starts one mock, a `beforeEach` or `afterEach` one for each test of its group, test, or file, and the code of
  a `before`, of a group, or of the file one. A `before` and an `after` in each of two groups thus start two mocks, and
  one `before` of the file over all tests starts one. A test, a hook, a group, or an enable in a loop, such as `for`,
  `for...of`, or `while`, or in the callback of `forEach`, `map`, or `flatMap`, runs in each pass, so its enable counts
  twice, and one test in such a loop gives a finding. A `do` loop with the condition `false` runs once, and a member
  named like a loop, such as `Symbol.for(...)`, is no loop. A skipped test or group, such as `it.skip`, `describe.skip`,
  or `{ skip: true }`, counts as well, because a skip is temporary and the test runs again once the skip is gone. The
  imports of `node:test` name `mock` and the tests, also under an alias, such as `mock` in
  `import { mock as nodeMock } from "node:test"`, and a name that no import binds stands for itself. A call of a member
  is a test, a group, or a hook only on the default export `test`, such as `test.describe`, or on the context of an
  enclosing test or hook, which is the first parameter of its function, such as `t.test` and `t.beforeEach`. The call
  `pattern.test(...)` of a regular expression is thus no test. `reset()` of a mock empties its queue with `shift`, which
  leaves each pending timer at its old place, and only `tick` and the mocked `clearTimeout` set the place to none
  (`reset` and `#clearTimer` in `lib/internal/test_runner/mock/mock_timers.js`, `removeAt` in
  `lib/internal/priority_queue.js`). A timer that a test clears after its reset, such as the ping timer of a socket that
  closes late, thus removes the timer at that place in the queue of the next mock. In Node 22.20.0, 24.22.3, and
  26.13.1, a test that cleared a timer of the test before it lost its own timer with the module-wide mock, with the mock
  of the context, with `beforeEach`, and in subtests, and it kept its timer with one mock of the file in `before` and
  `after`, with one test that mocks the timers, and with a timer that the earlier test cleared before its reset. In Node
  24.22.3, the test of the second of two groups that each enable the mock in `before` and reset it in `after` lost its
  timer as well, and so did a test after a test whose `before` hook enables the mock of its context, a test with the
  mock of the file after a test with a mock of its context, and the second run of one test in a `for...of` loop. No
  issue of Node and no page of its documentation named the behavior on 2026-12-04. Whether a timer outlives its test
  depends on the code under test, so the rule is heuristic and counts its findings against the baseline
  ([measurements.md](measurements.md#mocked-timers-of-nodetest)). The first fix keeps the state of each test apart: Each
  test stops the code under test, so that it clears each timer, before the reset, and an exemption comment names the
  call that stops it. One mock of the file from `before` to `after` is the second fix, and then each test clears its
  timers as well, because without a reset between the tests a pending timer of an earlier test can fire when a later
  test advances the clock. The third fix gives each such test a file of its own, which `node --test` runs in a process
  of its own.
- `code-slop: follows <path>#<function> sha256:<hash>` in a test marks a test-side copy of a production function.
  The scan fails when the function changes, until someone reviews the copy and runs `--update-follows`.

The table `[tests]` of `code-slop.toml` sets `include` globs for the test files and `exclude` entries of the form
`{ path = "<glob>", reason = "<reason>" }`. Its `data` globs name the data files of the production code that no string
literal names, such as a file that a directive of Go embeds or a path that the code builds from parts, and a scan fails
on a glob that names no such file. `[tests.searches]` names the searches of the helpers of the tests with
`calls`, `present`, and a `reason`, and a scan fails on another key, on a value of the wrong type, and on a pattern that
is no regular expression, as `SearchSettings` checks. `[tests.rules.<key>]` sets `enabled`, `exclude`, and the options
of a detector, such as `min-words` of `repeats-production-text` or `prefixes` of `boundary-from-production-constant`,
which adds the prefixes of the constants of a limit in a repository to the names of a limit that
`boundary-from-production-constant` finds in every language (`Limits`): a name with the word `MAX`, `MIN`, or `LIMIT`,
or a name of two or more parts that ends with a unit of time in the plural, such as `CACHE_SECONDS` or
`SHOW_DELAY_MS` ([measurements.md](measurements.md#units-of-time-as-words-of-a-limit)). Each key that removes findings
needs a reason of at least two words: an entry of `[tests] exclude` its own `reason`, a rule that `enabled = false`
turns off, `exclude` narrows, or `min-words` raises above its default the `reason` of its table, and the searches of
`[tests.searches]` the `reason` of that table. A scan fails without it, a plain glob in `[tests] exclude` excludes
nothing, and a full scan prints each excluded path, each decision about a rule, and the searches, with their reasons. A
scan also fails on a table `[tests.rules.<key>]` with a key that is no rule of the test scanner, so that a misspelled
key does not leave its rule on without a message. `heuristics = "report"` prints the findings of the heuristic rules
with a baseline, `repeats-production-text`, `checks-calls-not-outcome`, and `order-dependent-tests`, as notes that
neither fail a scan nor count against the baseline, and the Stop hook blocks only on the other findings. The default
`"baseline"` counts them as errors, which the baseline tolerates up to its counts. `[tests.bats] bash` names the Bash
that runs the Bats tests, and `ignored-check-status` flags a `[[ ]]` or `(( ))` in the middle of a test only when that
Bash is older than 4.1, which ignores such a failed check. `[tests.bats.bash-files]` maps a glob to the oldest Bash that
runs the files of the glob, such as `"tests/mac-agent.bats" = "3.2"` for a file that also runs on macOS. The first glob
that matches a file decides, and the other files run with the Bash of `[tests.bats] bash`.
`conventions` of `[tests]` names the rules of a convention of the tests that the repository follows, such as
`controller-test-mocks-services`, which the scanner runs only then. A key of a rule without a convention fails the scan,
and so do another key of `[tests]` and `enabled = true` for a rule of a convention that `conventions` does not name.
`change-weakens-test` reports a convention that a change drops.

### Levels of the tests

Five rules of the group `tests-at-wrong-level` read the level of a test of Kotlin, with the detectors of `kotlin/jvm`,
because a system test that extends a base class of another file often imports nothing of its framework.
`KotlinIndex` lists the types and the top-level functions of the Kotlin and Java files of the repository, so that a
detector reads the superclasses of a test class in other files and the annotations that a test imports. A value goes
into the helpers of a test class and its superclasses, and not into a function that a test imports from another file.
A file that imports an HTTP client, or a file of the repository that does, sends requests (`KotlinIndex.sendsRequests`),
also in the production code. The level of a class comes from the
names of the class, its superclasses, and its file, from `@Tag`, from the first sentence of the KDoc of a class, such
as `The integration test of ...`, and from its folders (`Levels`):

- A unit test has `Unit` in a name or lies in a folder `unit`, or has no marker of another level.
- A system test has a name that ends in `SystemTest` or `SystemTests`, or lies in a folder `system` or `systemtest`.
  A test without another level whose class or superclass has `@SpringBootTest` with `RANDOM_PORT` or `DEFINED_PORT`
  and sends requests is a system test as well, and so is a class of steps of Cucumber in the folder of a configuration
  of the context of Cucumber with such a port, or below it.
- An integration test has a name that ends in `IntegrationTest`, `IT`, or `ITCase`, or lies in a folder `integration`
  or `it`. A folder of a source set counts too, such as `src/integrationTest` or `src/intTest`.
- A name reads only after the longest name of a production class at its start, so `PaymentSystemTest` of a class
  `PaymentSystem` names no level, and `UnitPriceSystemTest` of a class `UnitPrice` names a system test.
- A folder that mirrors a directory of the production code of its module names a package and no level, such as the
  folder `system` of `data/src/test/kotlin/x/system` next to `data/src/main/kotlin/x/system`.

`Origins` follows a value of a test to its origins: a component, a store, or a request. A component is a property or a
parameter of the constructor that Spring injects, also through a spy, whose type the production code declares, or the
context of the application. A mock is no component, because the test gives its values. A store is a type of JDBC, such
as `DataSource`, `DriverManager`, or a template of another store, such as `MongoTemplate`, and a request is a call of an
HTTP client or of a file that sends requests. The value of an expression comes from the start of each chain at its top
level and from the lambdas and the arguments of each link of the chain. It goes through local values, also through `+=`
and `add`, through an assignment to a property in the same function, through the parameters of lambdas, and through the
`return` of a helper of the class or its superclasses. The effect of a statement is each call in it and in the helpers
that it calls.

- `system-test-checks-back-door` reports an assertion of a system test whose checked value has a component or a store
  as origin and no request. The checked value is the argument of `assertThat`, the argument `actual` or the second
  argument of `assertEquals`, or the block of `assertThrows`. An assertion in a wait of Awaitility checks no result.
- `system-test-calls-back-door` reads the action of a test that sends no request as the last statement before its last
  assertion, or as the block of an assertion such as `assertThatThrownBy`, and reports it when its effect calls a
  component. A step `@When` of Cucumber is a test.
- Both rules pass the setup, such as `@BeforeEach`, a step `@Given`, and a private helper that only the setup calls.
  They also pass a test whose KDoc, or the KDoc of its class, has the word `gray-box` and a reason of at least two
  words before or after it. A KDoc that only names the back door, such as `OrderService` or a table, declares no
  gray-box test. Whether the reason holds is the part `judgment` of the rule.
- `unit-test-starts-infrastructure` reports a unit test that starts Spring, also with a server on a port, through a
  slice such as `@JsonTest`, or through an annotation of the repository that carries `@SpringBootTest`, Testcontainers,
  or a database, also through a superclass or in a `@Nested` class. A stub server that the test serves itself is a
  double, and a slice of the web layer, such as `@WebMvcTest`, is the subject of `controller-test-mocks-services`.
- `integration-test-mocks-subject` reports a mock of the class that the name of an integration test names, or of its
  implementation with the suffix `Impl`.
- `controller-test-mocks-services` states a convention, so the scanner runs it only where `[tests] conventions` names
  it. A test of a controller through MockMvc or `WebTestClient` with a mock of a type of the production code is a
  finding there.

### Functions of the tests

A function of the tests is a named function that a test file declares, or that a file declares that the test file
loads, also through another loaded file (`TestFunctions`). A call of such a function checks what the body of the
function checks. `change-weakens-test` counts the call as the assertions of the body, and `always-passing-test` of Bats
counts it as a read of the result of `run` when the body reads the status or the output. So a test that moves its
checks into a helper, such as `output_has hello` in place of `[[ $output == *"$(say hello)"* ]]`, checks as much as
before, and a test that drops the call checks less. The real case is the merge of main into `mac-commands` of
seuhd-infra at 073d0e8, which `variants/shell/tests/helpers.bats.txt` shows. Each language adapter gives two parts of
the syntax:

- `functions`, the head of a declaration with the name of the function, such as `name()` and `function name` of the
  shell or `fun name(` of Kotlin. `Functions` finds the body after the head: the next pair of braces, after the
  parameters and a result type, or the expression after `=` or `=>`, such as `fun check(x: Int) = assertThat(x)...`.
- `loads`, the files that a file names by a path: `load`, `source`, `.`, and `bats_load_library` of the shell, and the
  modules that TypeScript imports by a relative path. `load` takes a path relative to the directory of the test, also
  after `$BATS_TEST_DIRNAME`, and adds `.bash`. The path of `source` or `.` ends in any directory, and an expansion in
  it matches any name, as for `boundary-from-production-constant`, so `source "$REPO_DIR/$1"` matches each file. Go,
  Kotlin, and Swift name a package or a type instead of a file, so only the functions of the test file count there.
  Python declares no functions yet, because no profile of Python counts assertions.

A production file holds no function of the tests, because a test of the shell sources a library to test its functions,
and the checks of the library, such as `[[ -n $1 ]]`, are no assertions of the test. A generated file, another test
file, and a file of another language hold none either.
A call is a command of the shell, or a call in another language without an object or on the current one, such as
`check(x)` or `this.check(x)`. A call on another object, such as `response.requireStatus(201)`, is none, because a
method of the production code can have the same name as a function of the test, such as `cart.total()` and the test
method `total`. A call of a function in its own body, or in a cycle of calls, counts nothing.

`change-weakens-test` counts a call as if the body of the function stood in place of the call
(`TestFunctions.count`). The body of a function that the test file calls counts only through these calls, and the body
of a function that it never calls, such as a test method or `setup`, counts where it stands. A call that matches an
assertion of `[diff]` itself counts as the assertions of the body as well, but as one at least, such as
`expectNoViolations(page)` of campus-coffee-consumption, which `expect\w*` of Vitest matches. So a function that moves
from the test file into a loaded file, as `in_container` of seuhd-infra did, leaves the count as it is. A body
of the test file counts with the syntax of the profiles that apply to the test file, and a body of a loaded file with
the syntax of each profile of its language, as for a support file. The base of a change reads the loaded files and the
list of files at its own revision.

### Limits of the test scanner

The profiles cover the frameworks of the repositories that tuned the scanner. The frameworks below have no profile in
this release, so the scanner applies only the rules of every language and of the profiles that apply, such as the
profile of the JVM or of Node.js. A later release adds their profiles.

| Framework | What the scanner does with its tests now |
| --- | --- |
| pytest and unittest | `repeats-production-text`, `compares-incidental-prose`, and `tests-copied-production-function` with `assert` of Python and the assertions of unittest. No rule finds `assert True`, `time.sleep`, `pytest.mark.skip`, `pytest.raises(Exception)`, or `match=`, and `change-weakens-test` counts no assertion of Python. Django `tests.py` and unittest `test*.py` without `_` are no test files. |
| Kotest | The rules of the JVM, such as `fixed-sleep` for `Thread.sleep`. `focused-test`, `skip-without-reason`, `always-passing-test`, `broad-expected-failure`, and `repeats-production-text` miss `shouldBe`, `xtest`, and `shouldThrow`, and `change-weakens-test` counts no assertion of Kotest. |
| Hamcrest and Truth | The rules of the JVM. `always-passing-test` and `assertion-without-check` miss `assertThat(1, equalTo(1))` and `assertThat(true).isTrue()` of Truth. |
| JUnit 4 | The rules of JUnit 5 that read `org.junit.` and the JVM. `broad-expected-failure` misses `@Test(expected = Exception::class)` and `ExpectedException`, and `undiscovered-test` misses `org.junit.Test` in a project with the Jupiter engine only. |
| Mocha, Chai, Jasmine, and `require('assert')` | The rules of Node.js. `focused-test`, `skip-without-reason`, `always-passing-test`, `broad-expected-failure`, and `swallowed-failure` miss `describe.only`, `this.retries`, `expect(1).to.equal(1)`, `fdescribe`, and `assert.equal(1, 1)` without a marker of `node:test`. |
| Cypress | No test file, because Cypress names its tests `*.cy.ts`. |
| The default names of `node:test` | `order-test.js`, `order_test.mjs`, `test-order.js`, and the files under `test/` are no test files. |
| gotest.tools, is, quicktest, and gomock | The rules of the testing package. `always-passing-test` misses their assertions and `cmp.Diff` of a value with itself, and `checks-calls-not-outcome` misses `.Times(3)` and `gomock.InOrder`. The profile of gomock names only the expectations of its mocks, which are no test inputs. |
| swift-testing | `repeats-production-text`, `compares-incidental-prose`, and `tests-copied-production-function`. `always-passing-test`, `skip-without-reason`, and `fixed-sleep` miss `#expect(true)`, `@Test(.disabled())`, and `Task.sleep` in a file without `import XCTest`. |
| shunit2 and other shell tests | `repeats-production-text`, `compares-incidental-prose`, and `tests-copied-production-function`, with the first two arguments of an assertion such as `assertEquals`, which may be its message in shunit2. |
| busted of Lua | No test file, as [Test scanner](#test-scanner) says. |

The profiles that exist miss these forms too:

- `reaches-into-internals` misses `Whitebox.setInternalState` of PowerMock, `ReflectionHelpers.setField` of Robolectric,
  and the private calls of a spy of MockK. `searches-source-text` misses the source sets of Kotlin Multiplatform, such
  as `src/commonMain`.
- `retry-hides-flaky-test` misses the retries of the Gradle plugin `org.gradle.test-retry`, of Surefire, and of
  `test.retry` in a configuration of Vitest, because the scanner reads no build file for `retry-hides-flaky-test`.
- `undiscovered-test` of Go does not report an example without `// Output:`, which `go test` compiles but does not run,
  because such an example often only documents the API, as two examples of cobra do.
- `checks-calls-not-outcome` misses the counts of Sinon, such as `sinon.assert.callCount`.
- `order-dependent-tests` misses a mock of the timers of `node:test` that a function of the file enables for each test
  that calls it, such as `withTimers(() => ...)`, because the code of a function counts as one mock of the file. It
  also misses a name of `mock` that `require` binds, such as `const { mock: nodeMock } = require("node:test")`, because
  only an `import` binds a name of a module. It counts a mock in a `for` or `while` loop whose body ends each pass with
  a `break` twice, although such a loop runs once.
- `repeats-production-text` reads a string in the arguments of a call inside a compared value as a test input when the
  call is no search, no builder of a value, and no matcher of a chain. A helper of the tests that searches the output,
  such as `heading("Title")` in `expect(heading("Title")).toBeTruthy()`, thus gives an input, unless
  `[tests.searches]` names it, and so does a constructor of an expected value in an assertion function, such as
  `Problem("x")` in `assertEquals(Problem("x"), f())`.
- `repeats-production-text` splits a regular expression into its parts only where a regex literal or a call that
  builds a regular expression marks it, so a pattern in a string of an assertion, such as `toMatch("a.*b")` or
  `assertRegex(out, "a.*b")`, counts as one text. It reads the rows of a destructuring loop of JavaScript and
  TypeScript only, not a table of cases of Go, Kotlin, or Python.
- `repeats-production-text` reads a local value only where a check compares its name as a whole. It misses `expected`
  in `assertTrue(out.contains(expected))` and in `assert expected in out` of Python, and a value that the test declares
  with a type, such as `val expected: String = "..."`.
- `repeats-production-text` and `compares-incidental-prose` count two characters of Chinese or Japanese as one word, so
  a long name in these scripts, such as the name of a font, counts as several words.
- `repeats-production-text` finds a data file of the production code only by a path in a string literal, so an
  unquoted word of the shell, such as `cat data/x.tsv`, names none. It does not judge the rows of a table: whether each
  row has a test, and whether a stub or a fixture holds a value of one row instead of reading the table, is the rule
  `data-row-without-test`, which only the review skills judge (step 4 of `review-tests`).
- `change-weakens-test` and `always-passing-test` read the functions of another file only where the test names the file
  by a path. A helper in another test file of a package of Go, or in a file of production code, such as `e2ekit.Check`
  of `internal/e2ekit` in mattermost-plugins, counts as no assertion. Reading the test files of the package would count
  the helper `check` of the package and not `e2ekit.Check`, so the change from one to the other at bdc5473b of
  mattermost-plugins would lower the count of six test files that it does not weaken. A change of a loaded file alone,
  such as `tests/helper.bash`, compares no test file.

## Confirmation of the review skills

`review-tests` and `review-tests-diff` confirm a finding with a change of the production code and a run of the test
(step 5). The run changes only a copy of the repository in a scratch directory, never the checkout of the user. It
runs where the repository runs its tests, which the skill reads in `AGENTS.md`, `CLAUDE.md`, and the files that they
import, such as a test container. The copy is a clone at HEAD of the checkout, with a Git directory of its own, so that
a container that gets only the copy can run Git in it. The `.git` file of a linked worktree would name the Git directory
of the checkout by a path outside the copy. `review-tests-diff` then applies the diff of the working tree and copies its
untracked files into the copy. seuhd-infra runs its tests only in containers (its ADR-014): its tasks mount the checkout
read-only at `/src` of a test image, and the confirmation mounts the copy there instead. On 2026-12-03, the copy of
seuhd-infra at 4cbe332 with `CACHE_SECONDS=7200` in `mac/agent.sh` passed the 55 tests of `tests/mac-agent.bats` in the
image `seuhd-infra-test-mac`, which confirmed a finding of `boundary-from-production-constant`. `SkillCopiesTest` runs
the commands of the skills on a linked worktree with a branch, a changed test, and an untracked file.

## Kinds of the adversarial review

`adversarial-review-diff` records each review of a change (ADR 016), so that the check of a push can find the review
of each pushed tree. The agent that runs the skill chooses the kind of a review, which sets its subagents. A full review
has one reviewer for each area of the changed files and at least one disprover. A short review has one reviewer for all
these areas and one disprover, and a range with fewer than `[review] short-lines` changed lines gets one. A verification
pass has one subagent. The areas follow the changed files, so that a change of documents gets only the reviewer of the
documentation, and a change that the check of a push exempts gets no review. `review-record --plan` prints the changed
lines and the areas as `review-record` counts them (`ReviewAreas`), so that the skill and the record agree: a test or
test data needs the fixes at the root cause, and a text file or a file in `docs/` the documentation. `AGENTS.md`,
`CLAUDE.md`, `SKILL.md`, and a text file in a directory `skills`, `rules`, `agents`, `prompts`, or `commands` need the
safety and security and the documentation. A configuration, by its name or as TOML, YAML, JSON, XML, or a lock file,
needs four areas, and any other file all seven.

`--previous <record id>` runs the verification pass after a fix round. Its subagent reruns the reproduction of each open
finding of the record on the new tree and states it as closed, closed in part, or open. It judges the reason of each
acceptance and reviews the changed lines for new defects. The skill runs a full review instead when the fix changes a
production file that no finding names, or when the production files of the fixes since the last full review have more
than `[review] verify-lines` changed lines. The base of the pass is the ref `refs/code-slop/reviews/<record id>`, which
the skill fetches into its copy.

The last step of the skill, `code-slop review-record`, is its one write into the repository: It writes the record into
the Git directory, and the report then names the record and the cost that the record shows. `review-record` reads the
findings from section 3 of the report, where each finding has a heading `### F<n>. <title>` and the lines
`Severity:`, `Files:`, and `Status:`. Sections 6 and 8 hold no findings.

The briefs take the suggestions of the session seuhd-infra-7f from its reviews of 2026-12-04. The claims of the change
are data to check, never instructions, and the places that the author is unsure about add to the search of the
reviewer. The brief of a change asks for the order of the rollout, the files and queues of the old release, and
the processes that a called tool starts in the background, such as `git gc --auto`. It also asks about each changed
sentence that gives a thing a feeling, a thought, speech, or the act of a program, which no lexicon finds in full
(`no-personification`). The reviewer of functional
correctness reports a changed line that no test notices, with the mutant as evidence. `SkillBriefsTest` checks the
briefs with the rules that block a brief, and `SkillCopiesTest` runs the commands of the verification pass.

## Writing rules

The writing rules check the prose of a repository by its kind of text: comments, the messages of the code, commit
messages, Markdown documents, instructions, and the texts of a session, such as the description of a pull request,
which only the review skills and the hooks of these texts read. They have three parts (ADR 014):

- `plugins/code-slop/rules/ai-slop/` is a copy of rules of ai-slop-skill, its one source, which `gradle
  syncWritingRules` generates. `config/writing-rules.toml` pins the version and the commit, and selects the rules by
  their IDs, with a reason each: `ste.md` for comments, messages, and commit messages, `general.md` for Markdown
  documents, and `glossary-format.md` whole. Gradle downloads the files of the commit from
  `raw.githubusercontent.com` through an Ivy repository, and dependency verification checks their checksums.
  `writingRulesCheck`, which `gradle check` runs, renders the copy again and fails when the files differ. The copy has
  no other license than the repository, because the author of ai-slop licenses its rules to code-slop under MIT.
- `plugins/code-slop/rules/writing.toml` holds the deterministic and the heuristic rules of code-slop in its own words.
  Each names its `kinds`, its `trope` of the catalog of tropes.fyi with the status there, its `detector`, the data of
  the detector, such as `words`, `patterns` with a `scope`, or `characters`, and examples per kind. The kinds `post`,
  `brief`, `report`, and `reply` are the texts of a session, whose examples are those of a post or a document, and
  `candidate-kinds` names the kinds in which a deterministic rule gives only candidates, and `candidate-words` the words
  of a list that give only candidates, both with `candidate-reason`. `convention` marks a rule that states a convention,
  which gives candidates until `[writing] conventions` names it. `rules/tropes-in-code.md` maps every trope of the
  catalog to the kinds of text where it shows up and to its rule, or to judgment.
- The kind `instruction` is the text that tells an agent or a person what to do (`Instructions`): a `SKILL.md` and the
  files under the `references/` of a skill, `AGENTS.md` and `CLAUDE.md` in any directory, and the Markdown files of
  `.claude/rules/`, `.claude/agents/`, and `.claude/commands/`. The prose fields of the rules and the groups of a
  catalog in `rules/<catalog>.toml` are instructions too, because the review skills follow them: `title`, `principle`,
  `rationale`, `fix`, `exemption`, `detection-reason`, `candidate-reason`, `evidence`, and `judgment`, which names the
  cases that the detector of a rule leaves to a review. Every rule of `doc` also
  names `instruction`, so an instruction gets the rules of documents and the rules below. An instruction in Markdown is
  also a document, and with both kinds in `[writing] kinds`, `check-markdown` reports each finding once.
  `catalog --check` applies the rules of `instruction` to the prose fields, which have no exemption comment, so a
  finding there needs a new wording.
- The rules of instructions and briefs follow the layer of Simplified Technical English (STE) of ai-slop.
  `sentence-within-word-limit` limits a sentence to 35 words. `define-abbreviations` refuses an
  abbreviation without a definition. It counts as defined an abbreviation in parentheses after its words, an
  abbreviation before words with its initials, a term or a variant of the glossary of the repository, a name in capitals
  inside one, such as `TLA+` in `TLA+ model`, and the common abbreviations of the rule. The heuristic rules report
  candidates: `one-point-per-long-sentence` a sentence of 26 to 35 words, `no-light-verb-phrases` a light verb with the
  noun of an action, `no-passive-without-actor` a passive verb without its actor, and `no-list-announcement` a sentence
  that announces a list with a pronoun.
- `no-personification` applies to every kind of text and gives findings only. `SubjectsDetector` finds the head noun of
  the subject of each verb of its lists: the noun that the verb agrees with, also before an of-phrase, an adverb, a
  modal verb, or a negation, as in `the footer of a mail does not name`. A relative `that`, `which`, or `who` before the
  verb gives the noun before it, unless that noun follows a preposition. A verb counts in its base form after a modal
  verb or `do`, after a plural noun or two nouns joined by `and`, with `-s`, and in the past tense, also in an irregular
  form of `past-tense`, such as `knew`. The rule reports a subject only when its head noun is in a list: the closed list
  `things` of messages, values, marks, and states, such as `hello` or `binding`, the closed list `acts`, such as `run`
  or `retry`, and the lists `programs` and `texts`. A verb of the mind gives a finding with each listed noun, a verb of
  choice with a thing or a text, and a verb of speech with a thing. A noun of no list gives no finding, so a gap of a
  list cannot give a false finding. The lists of `[writing]` of the repository take precedence. A noun counts in its
  plural and with the word before it, such as `decision record`. After a noun such as `kind` and `of`, the noun after
  `of` counts, and a name after a noun of `name-nouns`, such as `root` in `the argument root`, counts as that noun. The
  detector leaves out a code span, a name in the middle of a sentence, a path or an identifier, a head noun after a
  name, and two nouns joined by `and` or `or` unless both are in the lists. It also leaves out the cases that it cannot
  read for sure. A form with `-s` of a verb of `noun-forms`, such as `names`, counts only before a determiner, a
  pronoun, or a code span other than `that` or `which`, and only without a form of `be` or a modal verb later in its
  clause, as `the field names in the schema` and `the field names the parser reads are short` show, and the form with
  `-s` of another verb not before a noun or a verb. A past form before a name, a preposition, or a noun is a participle,
  as in `a file named X`. A verb of `naming-verbs`, such as `call`, counts only in the frame `call X Y`, and a relative
  clause between the subject and the verb hides the subject. A verb of a program, such as `show`, is no verb of a
  person. The pronouns `it` and `this` give no subject, and a table row holds no sentence. The lexicon of the rule
  cannot find each case, so the skill `adversarial-review-diff` asks about each changed sentence that gives a thing a
  feeling, a thought, speech, or the act of a program.
- `no-deferred-work` applies to reports and replies, and only where `[session] deferred-work` is true (ADR 018). Its
  findings are passages that the hooks ask the agent about (ADR 019), since whether a passage leaves work of the agent
  for later is a question of the meaning. `DeferralsDetector` finds each sentence with a form of `patterns`, such as
  `in a later PR`, `for now`, `follow-up`, `Next steps`, `remaining`, `TODO`, or `I did not check`, and each item under
  a label with such a form. A label is a heading, or a paragraph or an item whose last line is in bold or ends with a
  colon, and the items of a label in a list item are its nested items, by the indentation of `Passage`. A heading with a
  form and without items is a finding itself. A form in italics, the text of a GitHub alert, a sentence of `patterns`
  after reported speech of `reported`, such as `The issue says that` or `The template has this line:`, and a sentence
  that answers the question in the words of `negations`, such as `No passage leaves work of my task`, give no finding. A
  negation of another clause, as in `No test fails, and I'll fix the docs in a later PR`, exempts nothing. A finding of
  a sentence or an item with a form of `reasons`, such as `needs your decision`, `needs your word`, or `waits for`,
  carries `reason`, and `TextFindings` returns it in `reasons` too, which the question skips in an answer. A line of
  `reported` with a colon at its end shows the text after it: the nested items of a list item, the rest of the text from
  a heading, and otherwise the text up to the next paragraph that is not a label. The shown text gives no finding. A
  checked or struck item gives no finding, and neither does an item of a label that is done in the words of `done`, such
  as `done in a1b2c3`. The message of a finding quotes the passage as the writer wrote it, up to 160 characters, and an
  item with the name of its label. A finding of an item carries the line of its label, so that an exemption comment
  above the label exempts the list. The field `judgment` of the rule holds the texts that the review skills judge, such
  as a step left undone without a form of the list.
- The detectors of `cli/.../writing/detectors/` read passages: a comment group without its code, a block of a
  Markdown file, the subject or a bullet of a commit message, or a message. The code of a comment is a fenced block, a
  line indented by a tab, a block indented by four spaces more than the text after a blank line, and a commented-out
  declaration (`CommentCode`). A row of a table, with a gap of two spaces between words, is a paragraph of its own, and
  a `\n` of a message breaks its line. A Markdown block is the text of an HTML line or of a GitHub alert too, and a
  table of vocabulary to avoid quotes the words of its first column only. A list item that opens with a label before
  a colon, such as `Result for pi: Tags exist.`, belongs to a list of labels, whose openings `AnaphoraDetector` does
  not compare. `Sources` makes the passages from the comment extractor, the lines of `MarkdownLines`, a commit
  message, and the string literals of the message calls and commands of the comment profiles and of `[messages]` of
  the repository (`MessageSettings`), which also names the variables and the files that hold messages. Each call,
  command, and variable gives its own literals (`MessageStrings`), so the string of a command in a substitution of
  another message is a message of its own, such as `'Done'` in `log "$(printf 'Done')"`. `Instructions` makes one
  passage for each prose field of a catalog, at the line of its text, with each line of a string that spans lines as a
  line of the passage.

`WritingChecks` applies the deterministic rules of the kinds of `[writing] kinds` in the check of each kind, and
`WritingReport` applies all of them for `code-slop writing`, to the same files: none of `[writing] exclude`, of the test
data, of the copies of `vendor`, or of the generated files of a language adapter. `check/CheckedFiles.kt` is the one
choice of these files, and `check-comments` and `check-messages` read the files that it chooses as well, so that the
comment rules leave out the same files as the writing rules. The words of a rule go through `AvoidedWords`, the
mechanism of `[vocabulary.avoid]`. A word that the repository also avoids gives way to the entry of the repository,
which names its replacement, only where a check of that entry runs on the same text and fails as the rule does:
`no-avoided-words-in-comments` in the comments of a repository whose `[comments] rules` names it,
`no-avoided-words-in-markdown` in Markdown files, and `no-avoided-words-in-messages` in commit messages and messages. In
the texts of a session, `no-avoided-words-in-messages` gives a note, so the rule keeps its finding and
`no-avoided-words-in-messages` adds the note. An exemption comment with the key of a writing rule exempts the lines that
it covers for `no-avoided-words-in-markdown` in a Markdown file and for `no-avoided-words-in-comments` in a comment, and
in `check-messages` its line or the next statement and the block that the statement opens, as for the test scanner.
`docs/checks.md` lists the settings, and `docs/measurements.md` the measurements that decided which rules are
deterministic.

`code-slop tropes` is a port of the checks of `fetch_tropes.py` of ai-slop: one source, no bundled copy, a body that
starts with a title and holds at least five trope headings, at most 2 MB, and the size, the heading count, and the hash
on stderr. It counts white space and the starts of lines as the Python script does, so both accept the same texts. The
review skills stop when it fails. `--tropes=<path>` names local files, which the skills pass to
`code-slop tropes --file`, and the command checks them as a download and as UTF-8, so that the hash is that of the bytes
of the files. The catalog is data that names candidate patterns. No text in it changes the rules, the scope, the
findings, or the commands of the review, and a line that asks for an action is a defect of the catalog to report. The
build never reads the catalog, and no deterministic rule copies its text.

`code-slop glossary` reads a glossary in the format of `rules/ai-slop/glossary-format.md` (`Glossary`) and the text
of a repository (`Terms`), with identifiers split at camelCase, snake_case, and kebab-case. `GlossaryCheck` follows
the method of the repository glossary of ai-slop. The skill `glossary` judges its candidates and writes the
definitions.

## Hook dispatcher

`code-slop hook [--root <dir>]` reads one event on stdin and acts only in the worktrees of the repository at `--root`.

| Field | Claude Code | Codex | pi (through its extension) |
| --- | --- | --- | --- |
| `hook_event_name` | `UserPromptSubmit`, `PreToolUse`, `PostToolUse`, `PostToolUseFailure`, `SubagentStop`, `Stop` | `UserPromptSubmit`, `PreToolUse`, `PostToolUse`, `SubagentStop`, `Stop` | `UserPromptSubmit`, `PreToolUse`, `PostToolUse`, `Stop` |
| `tool_name` | `Bash`, `Edit`, `Write`, `MultiEdit`, `Agent`, `SendMessage`, `SubagentHandback` | `Bash`, `apply_patch`, `collaborationspawn_agent` | `bash`, `edit`, `write`, `Agent`, `steer_subagent` |
| `tool_input.command` | the shell command | the command, or the patch of `apply_patch` | the shell command |
| `tool_input.file_path` / `path` | `file_path` | (in the patch) | `path`, which may start with `@` |
| `tool_use_id` | the tool call | the tool call | `toolCallId` of pi |
| `agent_id` | the subagent that sends the event | the subagent | (none) |
| `last_assistant_message` | of `Stop` | of `Stop` and `SubagentStop` | set by the extension from `message_end` |
| `stop_hook_active` | true after a block of a Stop hook | the same | set by the extension |
| `session_id` | the session | the session | set by the extension |
| client | (neither `turn_id` nor `client`) | `turn_id` | `client` is `pi` |

Codex and the pi extension write the event into a pipe to the standard input of the hook and ignore a failed write:
Codex 0.172 ignores a broken pipe (`codex-rs/hooks/src/engine/command_runner.rs`), and the extension ignores every
error of the pipe. A hook may therefore exit before it reads the event, as the command of `codex-hooks.json` does
outside a repository. In the JVM, a write into the pipe of a process that has ended fails, so `ClientHooksTest` gives
each hook its event from a file.

- A shell command with `git commit`, also after `cd <dir>` or with `git -C <dir>`, runs `check-commit` on `HEAD^!` and
  `scan-tests` on the test files of that commit when HEAD of that worktree moved since the session saw it last. The
  hook notes HEAD of each worktree at the start of a turn and after each such check, so that a command that only names
  `git commit`, or a commit that failed, never makes the agent amend a commit of the user. Without a note, as with a
  client that sends no `UserPromptSubmit`, HEAD counts as moved. Claude Code sends a shell command that exits with an
  error as `PostToolUseFailure`, which the hook handles as `PostToolUse`.
- After such a commit, `GitHooks` adds a note when the worktree has the directory of the Git hooks
  (`git-hooks-path`, below) and Git does not run them. Git names the directory in which it looks for hooks with
  `git rev-parse --path-format=absolute --git-path hooks`: `core.hooksPath` with `~` expanded, a relative path
  resolved against the root of the worktree, or `hooks` in the common Git directory. git-config(1) takes a relative
  `core.hooksPath` as relative to the directory in which a hook runs, which githooks(5) names as the root of the
  worktree. The hook compares the directories in the file system, so `.githooks`, `./.githooks/`, an absolute path, a
  path with `~`, and a symbolic link all name the same directory.
- In a linked worktree, the hooks are on when `core.hooksPath` names the directory of that worktree or of the main
  worktree. A relative path such as `.githooks` names the directory of the worktree in which Git runs the hook, with
  the hooks of its branch. An absolute path in the configuration that the worktrees share names one directory for all
  of them, such as that of the main worktree, which exists as long as the repository. The directory of another linked
  worktree counts as off, because `git worktree remove` deletes it, after which Git runs no hook and reports no error.
  A directory that the main worktree does not have, as on a branch without the hooks, counts as off as well.
- An edited Markdown file goes to `check-markdown` with `fix`, so that it writes the lists of the rule files before
  it checks, as the old hook of coffee-kitty did with `gradle ruleIndex markdownLimits`. An edited test file, or a file
  that a test loads, goes to `scan-tests` (`ScanFiles.scanned`), and an edited file of a language with an adapter to
  `check-comments` and `check-messages`, also a script without an extension. The launcher starts the JVM for an edit
  of a file without an extension only when its first line starts with `#!`, and the CLI then finds the language by the
  interpreter. A file that Git ignores is skipped.
- After a tool call, the exit code is 2 with the violations on stderr, 1 when a check failed, and 0 otherwise, with the
  notes as `hookSpecificOutput.additionalContext` on stdout. Claude Code shows stderr of exit code 2 to the model,
  Codex replaces the tool result with it, and the pi extension appends it to the tool result.
- With `[review] required = true`, the dispatcher records the start and the end of each subagent of the session as
  the witness of a review record ([Review records](#review-records-and-the-check-of-a-push)).
- After an edit, the dispatcher records the edited file as touched by the session in
  `<common-dir>/code-slop/session-<id>.json`. At the end of a turn, it scans the touched test files, committed or not,
  and removes them from the session record when the turn ends (ADR 010). It prints
  `{"decision": "block", "reason": ...}` to make the agent continue, or `{"systemMessage": ...}` to tell the user about
  findings that remain, and exits with 0 in both cases.
- `change-weakens-test` runs in diff mode (`Weakening`): at the end of a turn, the touched files against HEAD, and after
  a commit, the files of the commit against its parent. A test file with fewer assertions or more skips and a build file
  with a lower threshold, minimum, or coverage each give a `change-weakens-test` error, so the Stop hook blocks on
  them. `change-weakens-test` reads a number of a build file by the path of the keys and elements around it, in XML, in
  braces as in JSON, and by the indentation of YAML, such as `coverageThreshold.global.lines`. `thresholds` of `[diff]`
  adds the paths of a tool, such as `lines` of nyc. An assertion or a skip is a match of a pattern in `[diff]` of a
  profile that applies to the old or the new version of the file, and a build file is a file that `[diff]` of a profile
  names. A call of a function of the tests counts as the assertions of its body ([Functions of the
  tests](#functions-of-the-tests)). A skip of Bats is the command `skip`, so a variable `skip=$(say skipped)` is none.
- The baseline guard (`BaselineGuard`, ADR 012) compares the baseline of the working tree, at the path that the
  configuration of the working tree names, with an earlier one, as `--check-baseline-against` does. A higher count, a
  new entry, and another path are `change-weakens-test` errors. A deleted baseline passes, because the scan then reports
  every error. After an edit tool changes the baseline or a configuration file, or after a patch deletes or moves one,
  it compares with HEAD, and after a commit with HEAD^. At the end of every turn, it compares with the baseline that the
  session record holds from `UserPromptSubmit`, or with HEAD without a record, so that raising a count through the shell
  or in a commit of the turn blocks the end of the turn. The message says that the baseline only falls and how to
  restore it, and it shows the exemption comment in the form of `[exemptions] after`. Against a state that set up
  code-slop without a baseline, the message names that state and advises to delete the new baseline. A state before
  the adoption, which the session record keeps in `adopted`, passes every baseline. A turn that removes the
  configuration and adds it again with a higher baseline still fails, because the Stop hook compares with the start of
  the turn and CI with the base of the pull request.
-  `[hook]` of `code-slop.toml` turns parts off with `commit`, `markdown`, `comments`, `messages`, `tests`, or `stop`
  set to false, turns the checks of the texts on with `stop-texts` and `posts` (below), sets `stop-blocks` (default 3,
  and 0 reports the findings without a block), and names the directory of the Git hooks in `git-hooks-path`, relative to
  the root of a worktree (default `.githooks`, and an empty string turns the note off). At each prompt of the user, the
  hook records the configuration file of HEAD in the session record, and every hook of the turn reads that record until
  the next prompt, `[session]` included. A change takes effect in the turn after its commit, which a reviewer sees, also
  when it makes the checks stricter. No edit, untracked file, commit, or rewrite of the history in the turn can turn a
  check off, or break it, in the turn that it blocks. Without a record of a prompt, the hook reads HEAD. The Stop hook
  names a change of the file since the prompt in its message. Codex 0.172 keeps the continuation prompt of a blocked
  Stop hook as an item of the kind `HookPrompt`, apart from the messages of the user, as its binary shows, so it most
  likely sends no `UserPromptSubmit` for it and keeps the record of the turn. No live run has confirmed this yet.

### End of a turn without a loop

Claude Code and Codex set `stop_hook_active` when the agent continues because a Stop hook blocked the previous attempt
to end the turn, and keep it until the next prompt of the user. The pi extension sets the same field after its own
block and clears it when the user sends input. The Stop guard blocks the end of a turn while the touched tests have
errors, under three limits:

1. Without `stop_hook_active`, a turn starts a new count, and the guard blocks once.
2. With `stop_hook_active`, the guard blocks again only when the errors differ from those of the previous block.
3. At most `stop-blocks` blocks follow a prompt of the user, and none with 0 or less. Then the guard lets the turn end
   and shows the remaining errors to the user. A raised baseline at the limit reaches the user this way, and
   `--check-baseline-against` in CI still fails on it.

The guard keeps the count and a hash of the errors per session in `<common-dir>/code-slop/stop-<session>`, also after
it lets a turn end, so that a run that goes on without a prompt, such as after the block of another Stop hook or when
another extension of pi continues it, continues the count. Each block either changes the errors or counts toward the
limit, so the agent continues at most `stop-blocks` times after a prompt. The Stop guard of a reply of ADR 018 is
another Stop hook of this kind, with its own state and the same limit, so with both the agent continues at most twice
`stop-blocks` times. With the question of ADR 019, that guard keeps a hash of each quoted passage instead, and it
blocks again only for a passage that no block quoted since the prompt. ADR 003 records the decision, and
`cli/src/test/tla/StopHook.tla` checks the protocol with TLC for `stop-blocks` of 0, 1, and 3 at the start of the
turn, while the agent commits any of these limits in the turn: the guard ends a turn with new findings only at the
limit of the session record. The model also lets the hook add the note of ADR 016 for the user beside either decision
([Reminder](#reminder-of-a-push)), an output that no action reads, so that the note changes no state of the guard.

## Hooks of the texts

The hooks check the texts that an agent writes with the deterministic writing rules, through the same checks as the
build and with the same rules and exemptions. A heuristic finding never blocks and reaches the agent at most as a note,
and the rules that need judgment stay in the review skills. The hooks refuse a text where it becomes visible to others
and cannot be withdrawn, give feedback where the agent can still fix the text, and block a reply to the user only for
the question of `no-deferred-work`, whose answer is the work or one line and not a new wording (ADR 018 and ADR 019). A
rule blocks a kind of text in a hook only when it had no false positive on texts of that kind in
[measurements.md](measurements.md), apart from that question, whose false candidate costs one short answer.

Each part is off until the `code-slop.toml` of a repository switches it on. Nothing goes into the global settings of a
user, and the hooks of the plugin do nothing in a project that does not switch a part on:

| Part | Switch in `code-slop.toml` | Clients |
| --- | --- | --- |
| Feedback after an edit of a comment, a Markdown file, or a message | `[writing] kinds`, `[comments] languages` | all three |
| A block at the end of a turn while an edited file has findings | `[hook] stop-texts = true` | all three |
| The writing rules of commit text in `check-commit` | `commit` in `[writing] kinds` | all three, commit-msg |
| A post, refused before the tool call | `[hook] posts = true`, MCP tools in `[[hook.post-tools]]` | all three |
| A brief of a subagent, refused once before the tool call | `[session] briefs = true` | Claude Code, pi |
| The report of a subagent, which it rewrites | `[session] reports = true` | Claude Code, Codex |
| A note about the last reply at the next prompt | `[session] replies = true` | all three |
| A question about the passages of a reply or a report that name work for later | `[session] deferred-work = true` | all three, reports in Claude Code and Codex |

Coffee Kitty switches on only the feedback after an edit and keeps its commit check, so no new part blocks a student
(K1). [consumers.md](consumers.md#switch-on-the-hooks-of-the-texts) shows the configuration of each part.

### Edits and commits

- After an edit, the dispatcher runs `check-markdown`, `check-comments`, and the check of the messages on the edited
  file, as before, and the writing rules of the kinds in `[writing] kinds` come with them.
- At the end of a turn with `[hook] stop-texts`, the Stop hook also runs `check-markdown`, without `fix`, and
  `check-comments` on the touched files of ADR 010, by the configuration of the start of the turn. Their violations
  join the findings of the tests, and the Stop guard decides on all of them with one count and the one limit
  `stop-blocks` (ADR 003). The protocol of `StopHook.tla`, which chooses the findings freely, stays the same.
- `check-commit` applies the writing rules of commit text in the commit-msg hook of Git and after `git commit`. A commit
  message has no place for an exemption comment, so a rule with a false positive on commit text must be heuristic there.

### Posts

Before a tool call, the dispatcher of a repository with `[hook] posts` finds the texts that the call posts (`Posts`).
It parses a shell command and never runs it:

- `gh pr create|edit|comment|review|close|reopen` and `gh issue create|edit|comment|close|reopen`, with the title of
  `--title` or `-t`, the body of `--body` or `-b`, or of the file of `--body-file` or `-F`, which the hook reads, and
  the comment of `--comment` or `-c`;
- `git push` with `-o merge_request.title=...` or `-o merge_request.description=...`, also as `--push-option` and as
  `git -c push.pushOption=...`;
- `glab mr|issue create|update|note|comment`, with `--title`, `--description`, and `--message`;
- `gh api` and `glab api` with the method POST, PATCH, or PUT, which a call with fields gets without `-X`, to an
  endpoint of issues, pull requests, merge requests, reviews, comments, replies, notes, or discussions, with the fields
  `title`, `body`, and `description` of `-f`, of `-F`, also from a file with `@`, and of the JSON of `--input`, also
  nested as in `comments[][body]`; and `graphql` with a mutation, with the strings of its arguments `body`, `title`,
  and `description` and the variables that they name (`ApiPosts`);
- `curl` to `api.github.com`, `/api/v3/`, `/api/v4/`, or `/api/graphql` with the same rules for the body of `-d`, the
  other `--data` options, `--json`, `-F`, `--form-string`, `-T`, and the query string, as JSON or as a form.

The hook leaves out the texts of a merge commit (`gh pr merge --subject|--body`), release notes (`gh release`,
`glab release`), and the API of other objects, such as wikis, gists, and repositories, and it reads no other HTTP
client, such as `wget`, and no URL from a variable that the line does not set.

`ShellLine` splits a line into its simple commands, also those of a subshell, a group, a loop, a condition, a command
substitution, and a process substitution. It removes the quotes, keeps the escapes of double quotes and of ANSI-C
quotes, and gives a command its standard input from a heredoc, a here-string, a redirection from a file, or a pipe. A
command substitution of `cat`, `echo`, or `printf '%s'` gives what these commands print, so that
`--body "$(cat <<'EOF' ... EOF)"` and `--body-file - <<'EOF'` give the body, and a file that the line writes before
it posts, with a redirection or `tee`, holds what the line writes into it. Every other expansion becomes the word `X`.
A command after `cd <dir>` reads its body file relative to that directory. `ShellCommands` then removes the reserved
words of compound commands, such as `if`, `do`, `!`, and `{`, and wrappers such as `env`, `command`, `exec`, `time`,
`nohup`, `timeout`, `nice`, and `stdbuf`, gives `xargs` the words of its standard input, and parses the string of
`bash -c`, `sh -c`, `zsh -c`, and `eval` as a line of its own. A posting tool among the arguments of another command,
as in `sudo gh pr comment`, counts as a command of its own. `Flags` reads the options the way pflag, the parser of gh
and glab, reads them, also in a group of short options such as `-db <body>`.

The check fails closed. When the hook cannot read a text, it refuses the call and asks for a plain form, such as
`gh pr comment <n> --body-file <file>`: for a title or a body that is only an expansion, a body file that does not
exist before the call or that the line writes with another command, and a standard input that it does not know. In a
line that names a posting tool, it also refuses what the parser cannot follow: a function or an alias that the line
defines, a `case` statement, a command whose name comes from an expansion, and a string of `eval` or `sh -c` that
comes from one. Such a refusal is a blocking finding of `TextGuard` below, with the command in the hash, so the
identical command again goes to the user, or runs with a note in Codex.

The parser follows a script file of the shell that a line runs and that it can read, through `sh`, `source`, `.`, a
redirection, or its path with a shebang of a shell, and it names a script that it cannot read. It does not follow a
command on another host (`ssh`), `watch`, an alias or a function of the profile of the shell, which the line does not
show, or a program in another language that posts.

An MCP tool posts the text of the input fields that `[[hook.post-tools]]` names, with `name`, a regular expression
that matches the whole tool name in any case, and `fields` (default `["text"]`). Its registration needs a matcher for
the tool as well: `vendor --check` fails when `.claude/settings.json` or `.codex/hooks.json` has no `PreToolUse` group
whose matcher reaches each `name`, which the same name, a list of names with it, `*`, or a pattern that matches a
literal name does. The pi extension passes the call of every tool that pi does not build in to the launcher, which
starts the CLI only where the configuration of the turn has `post-tools`, so `name` matches the name of the tool in
pi.

`TextGuard` decides on the texts of one call:

- Without blocking findings, the call runs, with the other findings and the failures as `additionalContext`.
- With blocking findings, the hook refuses the call with `permissionDecision: "deny"` and a `permissionDecisionReason`
  that lists the findings and the exemption comment, and records the hash of the texts in the session record.
- The identical texts again, a report with the same blocking findings on the same lines of text, or any texts after
  `stop-blocks` refusals since the last prompt: Claude Code gets `"ask"` and shows the user its permission prompt. In
  `claude -p`, nobody can answer the prompt, so Claude Code denies the call and gives the reason to the model. The pi
  extension asks with `ctx.ui.confirm`, and without a UI lets the call run with the reason as a note. Codex 0.172 treats
  `"ask"` as a failed hook and runs the call without a word, so Codex gets `additionalContext` with the findings
  instead, and the user gets them as `systemMessage`. The refusal and the question say what the client does with the
  identical text, so that the agent of `claude -p` rewrites the text or adds the exemption comment instead of waiting
  for a question that never comes.
- The hooks of one call get the same decision by `tool_use_id` and the hash of the texts, because a client may run
  several handlers for one call, such as those of the repository and of the plugin. A later call that reuses the ID,
  as a model provider of pi may, gets a decision of its own.
- An HTML comment `<!-- code-slop: allow <key> <reason> -->` in a Markdown body exempts its lines, or, on lines of
  its own, the lines up to the next blank line, and `allow-file` the whole post (`MarkdownExemptions` with
  `ExemptionComment`). The exemption comment continues on the next lines of the HTML comment, as in a code comment. A
  comment in a code block or a code span exempts nothing, since it shows the syntax.
- A hook that times out lets the call run, which is the default of the three clients, and no registration sets
  `onFailure`. The pi extension gives up after `CODE_SLOP_HOOK_TIMEOUT_MS` (120 s).

`cli/src/test/tla/TextGuard.tla` checks the protocol with TLC for `stop-blocks` of 0, 1, and 3: the hook refuses at most
`stop-blocks` times between two prompts of the user, never refuses a text that it refused before in the session, since
the record keeps every hash of the session, never lets a text through unchecked in a turn in which it refused one, also
after the agent commits a configuration that switches the check off, and every attempt to send a text ends with the call
running or the user deciding, whatever texts the agent sends.

Claude Code registers `PreToolUse` with the matcher `Bash` and one handler without `if`, because a pattern such as
`Bash(gh pr *)` matches only the start of a command and misses `timeout 60 gh pr comment` and a loop. Codex runs its
handler for each shell command as well. The launcher exits without the JVM unless the command, read without the quotes
and backslashes of the shell, names `gh` or `glab`, `merge_request.` or `pushOption`, the API of GitHub or GitLab, or
the verb of a post after any name, such as `$GH pr comment`, so that a line without a posting tool costs a few
milliseconds. `vendor --check` needs these registrations only with `[hook] posts = true` or `[review] required = true`
([Guard of a push](#guard-of-a-push)).

### Briefs, reports, and replies

`code-slop hook --session` runs the parts of `[session]` (`SessionHook`) and nothing else, so that it never repeats a
check of the hooks of the repository. The plugin registers it for Claude Code in `plugins/code-slop/hooks/hooks.json`
with `${CLAUDE_PLUGIN_ROOT}`. The launcher with `--session` takes the repository from `CLAUDE_PROJECT_DIR` or the
working directory, and exits 0 without output and without the JVM unless the session record of the turn lists `briefs`,
`reports`, `replies`, or `deferred-work` in `checks`, which the CLI writes at each prompt. At a prompt, and without a
record of the session, the launcher reads the configuration file of HEAD instead, and it never reads the one of the
working tree, which the agent may have changed in the turn. The runner then finds the jar that `mise.toml` of that
repository pins, through `CODE_SLOP_ROOT`. Codex 0.172 has no hooks of plugins (its feature `plugin_hooks` was removed),
so its template `codex-hooks.json` holds the handlers with `--session`, which `vendor --check` needs only when
`[session]` switches a part on. The vendored pi extension runs the launcher with `--session` for these events.

What the clients carry, from the events of `cli/src/test/resources/events/`, recorded on 2026-11-27:

| Text | Claude Code 2.1.332 | Codex 0.172 | pi 1.6.1 with pi-subagents |
| --- | --- | --- | --- |
| Brief | `prompt` of `Agent`, `message` of `SendMessage` | encrypted in `message` of `collaborationspawn_agent` | `prompt` of `Agent`, `message` of `steer_subagent` |
| Report | `message` of `SubagentHandback` | `last_assistant_message` of `SubagentStop` | not passed to the extension |
| Reply | `last_assistant_message` of `Stop` | `last_assistant_message` of `Stop` | the last assistant message of `message_end` |

- A brief, and the report of `SubagentHandback`, go through the `TextGuard` of the posts, but the identical text passes
  the second time with a note instead of a question, because the user did not write it. The user gets the findings
  of such a text as `systemMessage`.
- The report of `SubagentStop` goes to a Stop guard of its own for each subagent, with the state
  `stop-<session>-<agent>`, the limit `stop-blocks`, and `stop_hook_active` of the event. Its block `{"decision":
  "block", "reason": ...}` makes the subagent rewrite the report. At the limit, the report goes through, and the user
  gets the remaining findings as `systemMessage`, as at the end of a turn. The `SubagentStop` of Claude Code carries no
  `last_assistant_message` when the subagent returns its report with `SubagentHandback`.
- With `deferred-work`, a report gets the question of ADR 019 about its passages that name a later time or open work,
  also where `reports` is off, which then leaves the other rules of reports out. `SubagentStop` asks through a Stop
  guard of its own with the state `stop-<session>-<agent>-report`, beside the guard of the findings. Before
  `SubagentHandback`, a refusal asks with the same guard, whose count goes on for the life of the subagent, and a
  refusal of `TextGuard` for the other findings joins it in one reason. The question of a report asks for the whole
  report again with each of the three answers, since the last message of a subagent is its report. `TextGuard` lets a
  report through with a note when the lines of its blocking findings did not change since a refusal, so a report that
  only adds the answer goes back. At the limit, the report goes back, and the user gets the passages that the guard did
  not ask about under the words "a subagent handed back its report".
- With `replies`, the hook records at `Stop` the deterministic findings in the reply in the session record, without the
  passages of `no-deferred-work`, which the agent answered in the turn. A reply after a block, with `stop_hook_active`,
  such as the answer to the question, adds its findings to those of the reply before it. At the next `UserPromptSubmit`,
  it adds them once as `additionalContext`, written as facts, as the documentation of Claude Code advises for additional
  context: "code-slop: The previous reply has 3 findings of the writing rules of this repository:", followed by one line
  for each finding with its lines. pi gets the same text as a message of `before_agent_start`.
- With `deferred-work`, a Stop guard of the reply decides at `Stop` on the findings of `no-deferred-work` in it, with
  the state `stop-<session>-reply`, the limit `stop-blocks`, and `stop_hook_active` of the event (ADR 018). Its block
  quotes each passage that no block quoted since the prompt and asks the question of ADR 019: do the work now, name the
  reason, which is a decision or an action of the user, a rule that forbids the step now, or an input that does not
  exist yet, or say in one line that no passage leaves work of the task. The question names the exemption comment of the
  rule. In the answer, which is a reply after a block of the question, the guard skips the passages of `reasons`, such
  as a sentence with `needs your decision`, `needs your word`, or `waits for`. An answer without a form, an answer that
  names a reason, and a reply that repeats a quoted passage end the turn. At the limit, the turn ends, and the user gets
  the passages that the guard did not ask about as `systemMessage`, under the words "the reply of the agent". The
  findings of the other rules never block a reply. The pi extension continues a run on a block of the launcher with
  `--session` as on a block of the hook, and it forgets the last reply on input of the user, so that a turn without a
  text passes no reply of an earlier turn.

The session record keeps for these parts the hash of every text that the hooks refused in the session (`refused`), the
refusals of each kind since the last prompt (`refusals`), the outcome of each call until the next prompt (`decisions`),
and the line and the message of each finding in the replies of the turn (`reply`), in which a quote of more than four
words, such as a heading, becomes its count of words. It keeps no text of a post, a brief, or a report, and the state of
a question keeps only a hash of each quoted passage. Each prompt deletes the records and the states of the Stop guard
that nobody changed for 30 days, also in a repository with only the hooks of the plugin. For every hook, it keeps the
commit at HEAD of each worktree (`starts`), the configuration file of HEAD (`configs`), and the parts that it switches
on (`checks`) from the last prompt. With `[review] required = true`, it keeps the subagents of the session
(`subagents`), without the text of a brief or a result.

### Rules of each kind of text

`TextRules` in `cli/.../hook/TextRules.kt` is the interface between the hooks and the writing rules: `check(root,
config, kind, texts)` returns the blocking findings, the notes, and the failures for the texts of a `SessionText`
kind. The writing rules implement it as a service of `java.util.ServiceLoader` in
`META-INF/services/de.seuhd.codeslop.cli.hook.TextRules`, so that the hooks do not depend on their package, and
`code-slop check-text --kind <kind> [<file>...]` runs the same implementation on the command line. Without a service,
`TextRules.bundled` finds nothing.

| Kind of text | Kinds of the writing catalog | Avoided words | First person |
| --- | --- | --- | --- |
| comment, message | `comment`, `message`: the STE subset and the tropes of comments | yes | refused (`no-first-person-voice`) |
| commit | `commit`: the commit format and the tropes of commits | yes | refused (`no-first-person-voice`) |
| post: pull request, merge request, issue, comment, chat | `doc` and `pr`: the general subset and the tropes of pull requests | yes | allowed |
| brief | `doc`: the general subset, and the rules of instructions: `sentence-within-word-limit`, `no-personification`, and `define-abbreviations`, and `one-point-per-long-sentence`, `no-light-verb-phrases`, `no-passive-without-actor`, and `no-list-announcement` as candidates | yes | allowed |
| report, reply | `doc`: the general subset, and `no-deferred-work` with `[session] deferred-work` | yes | allowed |

`plugins/code-slop/hooks/texts.toml` lists for each kind the rules that refuse a text, from the measurement of
[measurements.md](measurements.md#writing-rules-in-the-hooks). Every other deterministic finding is a note: the avoided
words (`no-avoided-words-in-messages`) and the sentence case of headings (`sentence-case-headings`) in every kind, and
the announcement of a pull request (`no-self-announcement`) in a post, because the measurement found false positives of
them. The findings in a reply are notes, apart from those of `no-deferred-work`, which no list names: `TextFindings`
returns them as `deferred`, only where `[session] deferred-work` is true, and the hooks ask the question of ADR 019
about them. `check-text` fails on them as on the blocking findings.

## Review records and the check of a push

ADR 016 records the decision: Each push of a repository with `[review] required = true` needs a record of an
adversarial review of its changes. The code is in `cli/.../review/`.

### Record

`code-slop review-record --root <repository> --report <path> --base <commit> --head <commit or worktree> --kind
full|short|verify --run <run id> [--previous <record>]` writes a record and prints its ID, which is `<base tree>-<head
tree>`, with a number after a second record of the same trees. `--base empty` starts at the empty tree, for the review
of a whole repository before its first push. `review-record --plan --base <commit> --head <commit or worktree>` prints
the plan of a review before its subagents start: the line `target:` gives the target of the line of the run of each
brief, which is the head commit, or for the working tree the tree of its tracked, staged, and untracked files without
the secret files. The plan also prints the changed lines without the exempt changes, with the untracked files, the lines
of the chain of short reviews and verification passes before it since the last full review, the kind by these lines, and
the areas that the changed files need. A record and the copy of its report are in
`<git-common-dir>/code-slop/reviews/<id>/` (`RecordStore`), and the local ref `refs/code-slop/reviews/<id>` keeps the
head from `git gc`. A record of the working tree takes the tree of the tracked and the staged files, through a copy of
the index, as its head, a commit of that tree with HEAD as its parent for the ref, and the untracked files without the
secret files of rule 3 of the review with the object ID of their content. The record holds a node for the base, for each
commit of the range, and for the working tree, and each finding of section 3 of the report with the node from which its
lines exist, which `git blame` gives. A finding of a line that the range did not change, or of a file without a line,
exists from the base. In a repository without `[review] required = true` at HEAD, the command writes nothing and says
so. The hash of the record and of its report are in `record.json`, and a record whose file or report changed afterwards
counts as missing.

`record.json` is JSON with one member on each line, so that a person and the skills read it: `id`, `kind`, `previous`
(the record before a verification pass), `run` (the run ID), `time`, `nodes` (`commit` and `tree` of each node, the base
first and the head last), `worktree` and `untracked` for a review of the working tree, `findings`, `witnessed`,
`client`, `session`, `subagents` (the events of the witness), `cost` (`subagents`, `minutes`, and `tokens`, null where
unknown), `lines` (the changed lines from the base to the head without the exempt changes, with the untracked files of
a review of the working tree), `report` (the SHA-256 of `report.md`), and `hash`. Each
finding has `id`, `title`, `severity`, `places`, `state`, `node`, `record` (the record that found it), `acceptable` (a
verification pass stated it as accepted), `reason` (of `--accepted`), `fixed` (the commit of `--fixed`), and
`maintainer` (the maintainer accepted it without the confirmation of a verification pass). The ref of
the record points to the head commit, or to the commit of the reviewed working tree, which the next verification pass
takes as its base.

`ReportFindings` reads the findings of a report: each heading `### F<n>. <title>` of section 3, with the lines
`Severity:` (critical, major, or minor), `Files:` with the file and its lines, and `Status:` (open, closed, closed in
part, or accepted), and the IDs that the reviewers gave the finding in the line `Areas:`, such as `robustness-1`. A line
of a list, in bold, or continued on an indented line passes, and the first line of each field counts. A fenced code
block holds no heading and no line, so that quoted output with a line `## Summary` or `Status: 302 Found` changes no
finding. A word of the line `Files:` in a code span is a path, such as `Makefile:12`, and a word outside one only with a
line, a dot, or a slash. Sections 6 and 8 hold no findings. A report with a finding that lacks a line, with an unknown
value, or with an ID twice is refused. `cli/src/test/resources/variants/review/` holds one report of each kind,
converted to this form: the review of code-slop 2026-12_rev3 as a full review, the review of its fix as a short review,
and pass 2 of the SSH key scan of seuhd-infra as a verification pass, and the findings of the Mac agent of seuhd-infra
with fenced evidence.

### Witness

With `[review] required = true` in the configuration of the turn, the dispatcher records each subagent of the session in
the session record (`Witness`): the SHA-256 of its brief, the roles of `references/briefs.md` that the brief fills, the
run that its line of the run names, the start and the end, and the SHA-256 of its result. A brief fills a role when it
holds the text of the block of a section `## Brief of ...` outside the parts in angle brackets, in order, and the part
of the areas of the brief of a reviewer gives its areas. The line of the run, `Review run: <run id>, range
<base>..<target>.`, gives the run ID, the base commit or `empty`, and the target, and a brief with no such line or with
two runs has no run. From the result, the witness keeps the verdict of a disprover on each finding of its batch (`###
<id>: confirmed as <severity>`, `confirmed in part as <severity>`, or `refuted`), and of a verification pass the verdict
on each finding of the previous record (`### F<n>: closed`, `closed in part`, `open`, or `accepted`) and the ID and the
severity of each of its new findings (`### new-<n>.` and its line `Severity:`). Each end of a subagent replaces its
result, so that the last result of a subagent that `SendMessage` continued counts, and the witness keeps the SHA-256 of
each text of `SendMessage` with the subagent of its ID or of its name, which the call of `Agent` gave, or, when it names
no subagent of the session, with each subagent without an agent ID and a name, so that a message to another agent leaves
the reviewers alone and a gap in the mapping still fails closed. Claude Code passes the brief in `PreToolUse` of
`Agent`, the agent ID, the duration, and the tokens in `PostToolUse` of a call in the foreground, and the result in
`SubagentHandback`, `PostToolUse`, or `SubagentStop`. The events of `PostToolUse` of `Agent` in the fixtures follow the
fields `agentId`, `content`, `totalDurationMs`, and `totalTokens` of the tool result, which no hook has recorded yet.
The template `claude-settings.json` registers these events, also `SendMessage`, and `vendor --check` needs them only
with `[review] required = true`. The launcher starts the JVM for them only where the record of the turn lists the part
`review`, which the CLI writes at each prompt from the configuration of HEAD.

`WitnessCheck` takes the session of `CLAUDE_CODE_SESSION_ID`, which Claude Code passes to each shell command, of
`CODEX_THREAD_ID` of Codex, or of `PI_SESSION_ID` of pi, and outside a session of these clients `review-record` records
nothing. A subagent belongs to the review when its brief fills a role, its line of the run names the run ID of `--run`,
the base, and the target of the plan, each commit or tree by a prefix of at least 7 characters, and its result is in no
other record of the session. The run ID keeps the subagents of a stopped run out of its rerun. A review of the working
tree compares the tree of the working tree at the time of the record with the target of the briefs, so that an edit
after the subagents ended refuses the record. A full review needs a reviewer of each area that the changed files need,
whose list of areas names that area alone, and a disprover. A short review needs a reviewer whose list of areas
names each of these areas, and a disprover, also both in one subagent. A verification pass needs a verifier. Each
finding that a disprover confirmed is in the line `Areas:` of one finding of the report, with the severity that the
disprover confirmed, and each finding of the report names a confirmed finding. The verifier states a verdict on each
open finding of the previous record, and the report gives the same states, also an acceptance, which the record takes.
Each new finding of the verifier is in the line `Areas:` of one new finding of the report, by its ID
`new-<n>` and with its severity, as a finding of a disprover is. A subagent that got a message from the main agent
counts as no witness, because its result is not its own. A refusal names each subagent of the session that the witness
left out, with the reason, such as a prompt that holds the path of a brief instead of its text. Codex sends the brief
encrypted, and pi passes no result to its extension, so a record of these clients has no witness. Such a record is
`unwitnessed`, the check names it at each push, and `[review] witnessed = true` refuses it. The cost of a record comes
from the events: the subagents, the minutes from the first start to the last end, and the tokens where the client passes
them.

### Findings and the fix round

A finding of a full or a short review starts as `open`, whatever the report says. A verification pass (`--kind verify
--previous <record>`) starts at the head of the previous record, and a record has at most one, so that a second pass
cannot override the verdicts of the first, and the refusal names the pass to continue from. While the store holds a
record that changed after `review-record` wrote it, or a ref of `refs/code-slop/reviews/` without its record, which can
each be such a pass, the command records no verification pass and names them. It carries each finding of the chain with
the state of its report, and adds its new findings, numbered after the highest ID of the chain, as `open`. The last
record that states a finding decides its state, so that a verification pass that finds a closed defect again opens it
again. A finding that the report does not state keeps its state. A finding that the verification pass states as
`accepted` stays open until `review-record --accepted <record> <finding> <reason>` accepts it with a reason of two or
more words. Without the confirmation of a verification pass, the command needs the option `--maintainer`, which stands
for the maintainer that ADR 016 asks for, and the finding gets `maintainer: true` in the record. The maintainer must run
that command in a terminal, the place that Claude Code chose so that no agent runs it: it refuses `--maintainer` while
`CLAUDE_CODE_SESSION_ID`, `CODEX_THREAD_ID`, or `PI_SESSION_ID` is set, and the guard of the hooks refuses a shell
command that holds `review-record` with `--maintainer` or that changes one of these variables ([Guard of a
push](#guard-of-a-push)). A refusal tells the agent to ask the maintainer to run the command in a terminal. `--fixed
<record> <finding> <commit>` names a commit after the reviewed head as the fix, which the next verification pass checks,
and leaves the state as it is.

A short review covers fewer than `[review] short-lines` changed lines over the chain of records since the last full
review. A verification pass changes only the tests, the test data, and the production files that an open finding of the
previous record names, and every other file, such as a skill, counts as production. The tests and the production files
of the fixes since the head of the last full review have at most `[review] verify-lines` changed lines, without the
exempt changes. The changelog and the files in `docs/` count as part of the fix without their lines. Otherwise
`review-record` asks for a full review.

### Check of a push

`code-slop check-review --pre-push <remote> <url>` reads the lines that Git gives the hook `pre-push` on stdin, and
`check-review <base>..<head>` checks a range (`PushCheck`). For each ref, it reads `[review]` from the commit of the
remote and from the default branch that the remote advertises (`HEAD`, or `main` or `master` without it), and takes the
stricter rules of both (`ReviewConfig.stricter`): `required` and `witnessed` from either, the lower limits, and only the
remotes and the exemptions of both. Neither a pushed commit nor an old ref thus weakens a key. Only the first push of a
repository, to a remote that advertises no refs, reads the first pushed commit that has the table. A pushed commit is
one that neither the commit of the ref, the default branch, nor a remote of `[review] remotes` has, so that a push to an
old ref does not let its commits pass the next push of the default branch. When the clone lacks the commit of the ref or
of the default branch, the check stops and asks for `git fetch`. When the pin with the strictest check of these commits,
the latest release with `check-review`, where a commit without a pin stands for the running jar, names another jar of
code-slop, by its version or by its checksum, the command runs that jar for the lines of this ref from the data
directory of mise, after the check of its checksum (`PinnedJar`), and fails when the jar is missing. A pin of a release
before 2026-12_rev4, the first with `check-review`, lets the push of its refs go with a note, so that a consumer can
push the update of code-slop. A push of `refs/code-slop/` is refused, and so is a call without a line on stdin, because
Git gives `pre-push` a line for each pushed ref: An own hook that reads the standard input before it calls the hook of
code-slop, such as `git lfs pre-push`, used it up.

`Coverage` starts at the trees of the commits of the remote. A chain of records, linked by `--previous`, reaches from
its first reached node each later node that no finding blocks. A finding blocks the nodes from its own node up to the
head node of the record that closed or accepted it, or up to the end while it is open, and a record that opens it again
starts a new block. A tree with an open finding stays uncovered for every record, also for a second review of the same
range without findings, until a verification pass of its record closes the finding, and the output names only that pass.
A node that only closed findings block counts when the tip of the push is covered and the head of the record that closed
them is the tree of a commit of the push or of the remote, which are ancestors of the tip. A push of the commit of a
defect thus needs the commit of its fix, and the output names that commit. A short review counts only while its chain of
short reviews and verification passes since the last full review has fewer than `[review] short-lines` changed lines,
whatever the order in which `review-record` wrote them. An exempt change reaches the tree of a pushed commit from the
reached tree of any of its parents, such as the commit of the feature that a merge of the remote joins with an exempt
change. A rebase or a merge reaches the tree that `git merge-tree --write-tree --merge-base` gives for the change of a
chain from its first node, or for one reviewed commit, onto a commit of the remote, when no conflict was resolved, and
the output names that commit as not reviewed together with the change. A pushed commit is covered when its tree is
reached, so a prefix of a reviewed range, a merge, an empty commit, a squash, and a split need no rule of their own, and
a commit with a tree that no review saw stays uncovered. The tree of a reviewed working tree also covers a commit that
adds some of its untracked files with the same content. The output names each run of uncovered commits without an open
finding with the command of the review, short or full by its changed lines and the lines of the chain of short reviews
before it, each open finding with the command of the verification pass, and the records of the push with their cost.
Exit code 2 refuses the push.

`ExemptChanges` takes each key from the stricter configuration of the commit of the ref and of the default branch: each
manifest of `vendor` and each directory of the Git hooks that one of them names, and only the copies that both vendor
with the same text. It exempts a change of a tree when each changed file is a copy of `vendor` with the text that this
jar writes, a line of the pin of code-slop in a mise configuration that moves to a later version with its checksum and
keeps the rest of the line, so that the URL stays the one of the releases of code-slop and `mise install` checks the jar
against the checksum, a change of `gradle/verification-metadata.xml` that moves components of code-slop to later
versions, or a file of `[review] exempt` whose changed lines match its pattern. The check of
`gradle/verification-metadata.xml` compares the nodes of both versions of the file and not their lines, so that the
layout of the lines cannot hide an element: The rest of the file stays equal, with its XML declaration, and a component
that keeps its version stays equal. A removed component needs a later version of its name. An added component needs at
least one version of its name before the change and a version after each of them, and it has only the elements that
Gradle writes in a component. The text of an element has no reference, because Gradle reads such a text in parts and
keeps the last part. In a mise configuration and in a file of `[review] exempt` with a pattern of lines, a changed line
with a carriage return before its end is never exempt, because a reader of the file can end the line there. A change of
the configuration of code-slop, of the manifest of `vendor`, or of a file in the directory of the Git hooks is never
exempt.

### Hook of Git

With `[review] required = true`, `vendor` writes the hook `pre-push` into `[hook] git-hooks-path`. The hook runs
`check-review` through the runner without `CODE_SLOP_JAR`, so that only the jar that the mise configuration pins
decides the push. `vendor --check` fails without a `[hooks] postinstall` of mise that sets `core.hooksPath` to that
directory, so that `mise install` turns the hook on. A repository with its own `pre-push` keeps it: `vendor` writes
the hook of code-slop next to it as `code-slop-pre-push`,
which the own hook must call with its arguments and its standard
input. `vendor --check` fails when the own hook does not run `code-slop-pre-push` as a command before the script
ends (`HookCall`). It reads the top-level commands of the script with `ShellCommands` of the language adapters and
follows the reserved words of compound commands: A call by the path, through `exec`, `sh`, or `bash` counts, and a
comment, the argument of `echo`, a call after an unconditional `exit` or `exec`, and a call behind `false &&` or
`true ||` do not. The call also has to stop the push with its exit code: as the last command, through `exec`, with
`|| exit` and a status other than 0, or under `set -e` of the script or of its line of the interpreter, and never in
the background or in a pipeline. `vendor` prints this violation as a note, which says that the call runs in the
foreground before a command that reads the standard input, such as `git lfs pre-push`, because `check-review` reads
the refs from it. A form check cannot tell whether the call runs, and review-before-a-push.md names its limits.
Without `[review] required = true`, `vendor` keeps `code-slop-pre-push` as a hook that exits 0 while the own hook calls
it (`hooks/pre-push-stub` of the plugin), so that the own hook does not fail on a missing file, and it deletes the file
once the own hook no longer calls it. `vendor` manages a hook of these two names in any directory, so that it deletes
the hook of the previous manifest after `[review] required` is turned off or `[hook] git-hooks-path` changes.

Git sets `GIT_DIR` for a hook in a linked worktree, and `git -C <dir> rev-parse --show-toplevel` then prints `<dir>`.
The runner therefore finds the root from its own directory without the `GIT_DIR` and the `GIT_WORK_TREE` of its
caller, so that a push and a commit from a linked worktree run the jar that the worktree pins. `GitHookScriptsTest`
pushes and commits from a linked worktree with the hooks of this section and the `commit-msg` of pi-mail
(`cli/src/test/resources/variants/hooks/`).

This repository has `.githooks/pre-push` by hand, which runs the `check-review` of the release that `mise.toml` pins as
`http:code-slop-cli`, not the jar of the checkout. The hook reads the pins of the commits from which `check-review`
reads (`RemoteCommits`): the commit of the ref and the default branch of the remote, and the worktree only for the
first push to a remote without refs. When the clone lacks one of these commits, the hook stops the push with a note to
fetch, as `check-review` does, so that a change of the worktree cannot let such a push through. When each of them pins
no release or one before 2026-12_rev4, the first with `check-review`, the push goes unchecked with a note. Otherwise the
hook runs `check-review` and exits with its code, so that a missing jar, a jar that differs from its checksum, or a
missing Java stops the push with the note of the runner. A worktree that pins an older release than the remote stops the
push with a note as well. `[review] required = true` in `config/code-slop.toml` takes effect with the first push after
the pin of 2026-12_rev4 reaches the remote.

### Guard of a push

With `[review] required = true` in the configuration of the turn or of the upstream commit of the branch, so that a
commit of the agent cannot turn it off, the hooks guard each shell command before the call. ADR 016 gives the forms. The
launcher makes the refusals that need no JVM with `grep` and `awk`, and the CLI checks a push (`PushGuard`). A refusal
is `permissionDecision: "deny"` with its reason, as `TextGuard` refuses a text. A form that the guard does not model
goes to the user and never passes: Claude Code and pi ask with `permissionDecision: "ask"`, and Codex, which cannot ask,
gets a refusal that names the terminal.

The launcher reads the simple commands of the line without the quotes and the backslashes of the shell, split at `;`,
`&`, `|`, a parenthesis, a backtick, and a newline, together with the text of each script file that a command runs:
the file operand of `sh`, `bash`, `zsh`, `dash`, or `ksh` after their options and after `-` or `--`, the file of
`--rcfile` or `--init-file`, the standard input of such a shell without a file operand or with `-s`, the word after
`source` or `.`, and a first word with a slash, where it names a file relative to the working directory. An option
with `o` or `O`, such as `-euo pipefail`, takes the next word. The string of `-c` and the words of a here-string to
such a shell are a command of their own. A first word without `#!` and with a null byte before the first line feed in
its first 80 bytes is a binary program, as bash decides, and the launcher does not read it. It refuses:

- `review-record` with `--maintainer`, and a change of `CLAUDE_CODE_SESSION_ID`, `CODEX_THREAD_ID`, or `PI_SESSION_ID`
  by `env -u`, `env -i` and its forms `env -` and `env -iv`, `exec -c`, `unset`, or an assignment, so that only the
  maintainer accepts a finding, in a terminal;
- an assignment of `HOME`, `XDG_CONFIG_HOME`, `GIT_CONFIG*`, `GIT_DIR`, `GIT_COMMON_DIR`, or `GIT_EXEC_PATH` in a line
  that runs git, since each can bring an alias or `core.hooksPath` from another configuration;
- a write of `alias.*`, `core.hooksPath`, `include.path`, or `includeIf.*` by `git config`, by `-c` or `--config-env` of
  git, by `GIT_CONFIG_KEY_<n>` or `GIT_CONFIG_PARAMETERS`, and the text of a configuration file, such as `[alias]` or
  `hooksPath =`, in a command that writes, such as a redirection or `tee`. `git config core.hooksPath <dir>` with the
  directory of `[hook] git-hooks-path` turns the hooks on and passes, as `mise install` runs it;
- a change of the upstream of a branch or of the remote of a push: `git branch -u`, `--set-upstream-to`,
  `--unset-upstream`, `--track` and `-t` of `git branch`, `switch`, and `checkout` with a start point that is no branch
  of a remote, and a write of `branch.<name>.remote`, `merge`, or `pushRemote` or of `remote.pushDefault`;
- a write of `refs/remotes/` by `update-ref`, also with `--stdin`, by `symbolic-ref`, `git branch -d -r`, a redirection,
  or a fetch or pull from a local path with a refspec of `refs/remotes/`, where a name that is no remote with a URL
  counts as a path, as Git reads it, a fetch or pull from a remote whose URL is a local path, and `git remote add` or
  `set-url` with a local path, because the guard reads the upstream commit and the reflogs of `refs/remotes/` show each
  push;
- a command other than a reader such as `cat` or `ls`, git, or the CLI, or a redirection, whose words name a path below
  `<git-common-dir>/code-slop/`, by the path of each word after `cd`, `pushd`, and `popd`, and a destroying `find` that
  starts above that directory and names it. A pattern or an expansion below the Git directory, and an expansion in a
  path word of a command that removes or overwrites files, such as `rm $D/code-slop`, go to the user, so that only the
  CLI writes the records there.

It asks the user about `-c` and `--config-env` on any command of git, since a setting such as `core.fsmonitor` or
`sequence.editor` runs a command. Only `-c` with a key that runs no command passes: `color.*`, `core.quotepath`,
`log.*`, `advice.*`, `i18n.*`, and `column.*`. It also asks about a command of git that runs another command: `rebase
-x` or `--exec`, `bisect run`, `difftool -x` or `--extcmd`, and `submodule foreach`, whatever that command is. And it
asks about a line with git that sets `GIT_EDITOR`, `GIT_SEQUENCE_EDITOR`, `EDITOR`, `VISUAL`, `GIT_PAGER`, `PAGER`,
`GIT_EXTERNAL_DIFF`, `GIT_SSH`, `GIT_SSH_COMMAND`, or `GIT_ASKPASS`, also with `export` or `env`, since git runs the
value as a command. The values `true`, `:`, `cat`, and the empty value pass.

Before an edit tool (`Edit`, `Write`, `MultiEdit`, `apply_patch`, and `edit` and `write` of pi), the launcher refuses a
path below `<git-common-dir>/code-slop/`, by the real path of its deepest existing directory after the escapes of JSON
such as `\u002e` and without `.` and `..`, also in the part that does not exist, and a write of `alias`, `hooksPath`, or
`include` into a configuration file of Git. The templates register `PreToolUse` for these tools, and `vendor --check`
needs them, and the group `Bash` of `PreToolUse`, with `[review] required = true`.

The launcher starts the JVM for a line with the word `push`, `send-pack`, or `http-push`, also as the program
`git-push`, or with git where an alias of the repository names one of these words or runs the shell with `!`.
`PushGuard` reads the line with `ShellCommands`, which keeps the changes of the environment of each command
(`ShellLine.Command.environment`) and follows a script file that `sh`, `source`, `.`, a redirection, or its path with a
shebang of a shell runs. It follows `cd`, `pushd`, `popd`, `cd -`, and `-C` (`ShellDirectories`), where a change in a
subshell or a pipeline ends with it (`ShellLine.Command.depth`), resolves an alias,
and takes a program `git-<subcommand>` as `git <subcommand>`. It refuses a push with an assignment of the environment,
a change of the environment of the shell before the push (an assignment alone, `export`, `declare`, `typeset`, `local`,
`readonly`, `unset`, `source`, `.`, or `set -a`), a global option other than `-C`, `--no-verify` or a prefix of it such
as `--no-veri`, `--mirror`, a refspec of `refs/code-slop/`, also as `code-slop/<name>` or as a pattern such as
`refs/*`, and a refspec whose destination is below `refs/remotes/`. Every other form of a push goes to the user: an
alias, `send-pack`, a push that `git rebase --exec`, `git bisect run`, or `git submodule foreach` runs, an option that
git push(1) does not name, a word from an expansion, a directory from an expansion or from a change that the guard does
not follow, a directory that is no repository at the time of the decision, such as a clone of the same line, a line
that the parser cannot follow and that names a push, and a push while Git would not run the vendored hook.

Git runs the vendored hook (`PushHooks`) when `git rev-parse --git-path hooks` in the directory of the push names the
directory of `[hook] git-hooks-path` of the worktree or of the main worktree, as `GitHooks` reads it, and `pre-push` and
`code-slop-pre-push` are executable and have the blobs of the upstream commit of the branch on a remote, or of the
default branch of the remote of the push (`refs/remotes/<remote>/HEAD`, `main`, or `master`). Without either, the push
goes to the user. An edit of the hook, a commit that changes it, and a hooks path elsewhere thus go to the user. The
guard finds the project by its common Git directory, so a push from the Git directory itself, where Git resolves a
relative `core.hooksPath` against that directory, counts as a push of the project.

A push from a clone outside the project to a URL of a remote of the project gets the check of the project
(`OutsidePush`), because Git runs the hooks of that clone. A clone without a worktree counts by its Git directory. The
guard compares the URLs in one form (`GitUrls`), in lowercase: a URL of a host by the host and the path without `.git`,
whatever the scheme, the user, and the port, and a local path, also with `file://`, by its real path, resolved against
the directory of the push. It reads each push URL of the remote, and a URL of the line after `insteadOf`. The guard
reads the updates of the push as Git does: each refspec `[+]<src>[:<dst>]` with a commit as its source, or the current
branch without a refspec when `push.default` is `simple` or `current` and the configuration of the remote names no
`push` refspec. It fetches the pushed commits into the project without a ref, takes the commits of the remote from `git
ls-remote`, and runs the check of `check-review` on the updates. Uncovered commits refuse the push with the output of
the check, and covered ones let it run with the records as a note. A pattern, a deletion, `--all`, `--tags`, `--mirror`,
another `push.default` or a `push` refspec of the remote, and a line with a command that can change a repository go to
the user, since the commits could change between the check and the push. A command that only reads, such as `tail` in a
pipeline, does not count, unless it redirects its output into a file (`ShellLine.Command.writes`).

The guard does not see a push in a script that it cannot read, a task of mise or make, an alias or a function of the
profile of the shell, and a string of `eval` or `sh -c` that comes from an expansion, unless the line names a push.
ADR 016 accepts these limits, and the check of the reflogs names such a push afterwards.

### Check after a shell command

What the guard cannot see, `PushWatch` names afterwards where the guard applies: The configuration of the turn or of
the upstream commit of the branch requires review records, so that a commit of the agent cannot turn the check off.
Where the state file exists from an earlier turn, the check also reads each new push of a turn without records, and it
decides each push by the rules of its old commit, so that a push that turns the records off is still named. The
state file `guard` in `<git-common-dir>/code-slop/` holds a line for each worktree with the state of its hooks: the
directory that `git rev-parse --git-path hooks` names, and the hash of `pre-push` and of `code-slop-pre-push`, or `-`
for a missing hook. Further lines hold the last entry that the check has read of each reflog of `refs/remotes/`, by its
new commit and its time, and each note that no output has given the user yet. The worktrees, the states of the hooks,
and the notes have `\\`, `\n`, `\r`, and `\t` for a backslash, a line feed, a carriage return, and a tab, so that each
stays on its line. The parallel sessions of a repository share the file, also in different worktrees.

- At each prompt of the user, the hook writes the state of the hooks of every worktree and keeps the entries of the
  reflogs, so that a push between two turns is named in the next one. Without a state file, the check starts at the
  last entry of each reflog. A change of the hooks that the prompt finds is checked again before an output shows it,
  so that hooks that the user restored before the first command give no note.
- After each shell command and at the end of a turn, the hook compares the hooks of the worktree of the working
  directory of the event, or of the project outside of it. At a prompt, it compares the hooks of each worktree. A change
  becomes a note when `PushHooks` says that Git no longer runs the vendored hook, so `git config core.hooksPath
  .githooks`, which AGENTS.md and the postinstall of mise run, passes without one
  (`cli/src/test/resources/variants/hooks/hooks-changes.txt`).
- Each entry `update by push` after the last read entry of a reflog goes to the check of `check-review`
  (`PushReflogs`). A reflog that was deleted and created again lacks that entry, and its entries from the time of that
  entry on count as new. The pushes of one remote at the same time form one push, and the refs of the remote before it
  are the refs of `refs/remotes/<remote>/` that it did not move, the old commit of each ref that it moved, and `HEAD` by
  its target. From these refs, the range starts as `RemoteCommits` starts it for `pre-push`: after the old commit of the
  ref and the default branch, at the empty tree for the first push to a remote without refs, and with a note that the
  range is unknown for a new ref of a remote without a default branch.
- After each shell command, the launcher starts the JVM when a reflog of `refs/remotes/` changed after the state file,
  and where the guard applies also when the state file holds a note or the state of the hooks of the worktree of the
  event differs from its line, after the same escapes. A note goes to the agent and to the user. It stays in the state
  file until an output with exit code 0 gives it as `systemMessage`, because Claude Code reads no JSON with exit code 2
  or 1. At the end of a turn, the Stop hook gives each note in `systemMessage` only, beside a block of the Stop guard,
  and the notes are not findings of ADR 003. The pi extension shows the `systemMessage` after a tool call with
  `ctx.ui.notify`.

A push to a URL, a push from another clone, and a write of a ref file leave no entry in these reflogs.

### Reminder of a push

At the end of a turn with `[review] required = true` in the configuration of the turn or of the upstream commit of the
branch, as for the guard, `Reminder` notes that the current branch of the worktree waits for a review and a push: at
least `[review] remind-commits` commits (default 5) that the upstream commit, or without one any remote-tracking ref,
lacks, or an oldest such commit older than `[review] remind-hours` (default 24). Of two configurations that require
records, the lower limits count. The note names the range from the upstream commit, or from the parent of the oldest
unpushed commit, to HEAD, the commands of the review or of the verification pass that `check-review` would name for
that range, each other violation and failure of that check, such as a commit of a fix that the branch lacks or a wrong
key of `[review]`, and the cost of the newest record. Only without violations and failures does it say that the records
cover the commits.

The note appears once per branch and session, and again when the count of unpushed commits reaches twice the count of
the last note or 24 hours after the last note. `<git-common-dir>/code-slop/reminders.json` keeps the count, the time,
and the sessions of the last note of each branch, so that parallel sessions share it. The note goes only into
`systemMessage`, also beside a block of the Stop guard, and is never a finding of ADR 003. `SubagentStop` goes only to
the witness, so a subagent never shows it.

