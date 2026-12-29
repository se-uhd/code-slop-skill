# Comments and strings of each language

A language with test files is a class, and a language without test files is a row of `CommentLanguages`
([ADR 029](../adr/029-files-of-a-language.md)). [Layers](../design.md#layers) lists what an adapter declares. As there,
`cli/...` stands for `cli/src/main/kotlin/de/seuhd/codeslop/cli`, and `profiles/` for `plugins/code-slop/profiles/`.

## Comment syntax of a language

The comment check takes the comment syntax of a language from `LanguageAdapter.syntax`, also for the markers before a
suppression comment, and the language of a file from `Languages.of`. Language conventions, such as the KDoc tags, are in
`profiles/<language>/comments/profile.toml`. Every language that the comment check reads has an adapter, a class in
`cli/.../lang/<language>/` or, for a language without tests, such as jq and systemd unit files, a row of
`CommentLanguages`. Two flags of `Syntax.CLike` change where a line comment starts and ends: `lineStartComments` starts
one only at the start of a line, as in a systemd unit, and `continuedComments` continues it on the next line after an
odd number of backslashes, as in jq.

In a comment profile, `doc-lead` matches the lines, such as a function or a variable declaration, whose comment above
counts as a doc comment, and `function-lead` matches the start of a function. `FunctionBodies` finds the body of a
function by its braces, by a bracket of `body-brackets`, such as the `(` of a shell function that runs in a subshell, or
by the two characters of `body-delimiters`, such as `:` and `;` of a jq definition, skipping the bodies of the
definitions inside it. A comment in a body is therefore never a doc comment, also when it is above a function that the
body defines. In the shell, `function-lead` also finds a body that starts on a later line, and the body of a Bats test
counts as a function body as well. `contract-lead` names the declarations that form the contract of a library, which is
a file without a shebang outside the tests. `Contracts` reports each such declaration outside a function body that has
no doc comment right above it (`contract-has-doc-comment`).

## Configuration file formats

The comment check reads configuration files in TOML (`toml`), YAML (`yaml`), XML (`xml`), Dockerfile (`dockerfile`), the
ShellCheck rc file (`shellcheckrc`), and newsyslog.conf (`newsyslog`), each with a row of `CommentLanguages` and a
comment profile. The ID is the name of the format, or the name of its tool where the file name identifies the format.
`[comments] languages` names a format in the same way as a programming language. The rows of Groovy, JSON, and
properties files (`CommentLanguages.buildFiles`) serve only the comparison of the thresholds, so `[comments] languages`
does not name them. `LanguageAdapter.fileNames` holds the globs for the files of a format regardless of their extension,
such as `Dockerfile`, `.shellcheckrc`, and `**/newsyslog.d/*.conf`, and `Languages.of` tries them before the extensions.

Each profile defines which comments are doc comments, which `short-doc-comment` checks, and which are references. None
of the formats defines doc comments itself, so each profile follows the conventions of the tools for the format:

| Format | Doc comment | Reason |
| --- | --- | --- |
| TOML | The comment at the start of a file, and a comment directly above a table or a key | A key is an assignment, and the description of its value is in a comment above it, as in a shell script. |
| YAML | The comment at the start of a file, and a comment directly above a key, also a key in a sequence entry, such as a workflow step | helm-docs reads a comment with `# --` above a key in `values.yaml` as the description of the key. |
| XML | The comment after the XML declaration and the document type, and a comment directly above an element | An element is a data entry, as a key is in TOML and YAML. |
| Dockerfile | The comment at the start of a file, after the parser directives, and a comment directly above `FROM` | An instruction is a build step, as a statement is a step of a script. A stage is the unit that `COPY --from` and `--target` refer to, so a comment above its `FROM` documents the stage, and a comment above any other instruction is in the body of a stage. |
| shellcheckrc, newsyslog.conf | The comment at the start of a file | The manual of the tool documents each key and field, as the systemd manual documents each unit setting, so a comment above a key or an entry repeats the manual or gives a reason. The `newsyslog.conf` files of macOS list the fields of an entry in their first comment. |

Every other comment is a reference, such as a comment after a value, a comment inside a multi-line TOML array, a comment
above a YAML sequence entry without a key, and a comment above a blank line. The version comment after the commit of a
pinned action, such as `# v7.0.1`, is a directive in the YAML profile, because Dependabot updates it together with the
commit.

YAML has its own lexer (`Syntax.Yaml`). In YAML, a quote opens a scalar only where a value starts, so the apostrophe in
`don't` stays text. A block scalar after `|` or `>` ends at the first line that is not indented deeper than its key or
its `-`, so a `#` in a workflow script is not a comment. The other formats use `Syntax.CLike` with two more flags:
`escapedComments` keeps `\#` in newsyslog.conf as text, and `heredocs` makes the body of a Dockerfile heredoc a string,
as Docker reads it. The shell uses `Syntax.CLike` as well ([Shell lexer](#shell-lexer)). `doc-blocks` in a profile lets
a block comment be a doc comment by its position, which XML needs because its only comment form is a block. `prolog`
names the lines that can come before the comment at the start of a file, such as the XML declaration and the parser
directives of a Dockerfile.

The comment rules apply only to the formats that `[comments] languages` names. The copies that `install-vendored-copy`
writes stay out, while the configuration file of code-slop counts as a TOML file of the repository.

## Comment line length

`short-comment-lines` reads its maximum from `[comments] max-line-length`, as `short-doc-comment` reads `max-doc-lines`.
Without the key, it reports nothing, so a repository that does not set a maximum keeps its results. The rule does not
use `max_line_length` from `.editorconfig`, whose specification does not define this property. On 2026-12-27, the
repositories of the maintainer set a number there only for Kotlin, where the detekt rule `MaxLineLength` already reports
a comment line that is too long. One maximum applies to every language in `[comments] languages`.

The rule measures the whole line, including the indentation and any code before the comment, because a formatter limits
the whole line as well, and it counts a tab as one code point. The maximum applies to the lines of a file and not to a
kind of comment, so doc comments and references have the same maximum, and a line with several comments, such as
`call(/* force = */ true) // see the note`, gives one finding. `LongCommentLines` therefore checks the lines of all
comment groups in a file together. It looks up the text of a line by its line number in `CommentGroup.textLines`, which
the extractor sets. The index of a text line is not an offset from the first line, because two doc comments on
consecutive lines form one group, and the lines `/**` and `*/` of the second comment hold no text.

[check-comments.md](../consumers/check-comments.md#comment-line-length) lists the lines that pass, such as a directive
after code and the first line of a reference to an external constraint. `CommentRules.externalReferenceStart` decides
for `short-comment-lines` and `comment-is-a-reference` which line starts such a reference: the first text line of a
comment that is not a doc comment, where `references` includes `external`. `CommentRules.holdsOnlyLinkAndWord` decides
whether that line holds only the prefix of the repository, the link, and one word. A later line with the prefix in the
same comment does not start a reference, and wrapping shortens it.

## Lexers of the test files

`scan-tests` reads a test file as UTF-8 and replaces each byte that is not valid UTF-8 with the replacement character.
The lexer of the file language blanks the comments and the text of string literals, so the detectors match only code.
The code of a template interpolation stays code, such as `Thread.sleep(100)` in `"${Thread.sleep(100)}"` or `"$name"` in
Kotlin, `` `${...}` `` in TypeScript, `"\(...)"` in Swift, the replacement fields `{...}` of a Python f-string or
t-string, and `$(...)` in a double-quoted shell string. Each literal part of the template is a string literal. In a
Kotlin string with an interpolation prefix, such as `$$"$x $${y}"`, only a run of as many dollars as the prefix has
interpolates. A shell expansion of a variable in double quotes, such as `"${x:-y}"`, stays text. In a Python replacement
field, the code ends at a conversion such as `!r`, at the `=` of the debug form, or at the `:` of a format spec, which
is text except for its nested fields, and `{{` and `}}` are text. A Python string prefix, such as `rf`, opens a string
only where a word starts. The body of a heredoc in a shell script or a Dockerfile ends at the line that is its
delimiter, after the leading tabs for `<<-`, and it is one string token, also with a substitution in it.

## Shell lexer

The comment check and the suppression comments read shell code with the lexer of `ShellLanguage`, a `Syntax.CLike`
without shfmt, while the shell detectors of `scan-tests` read the syntax tree of shfmt
([Shell files](detectors.md#shell-files)). A `#` starts a comment at the start of a word, after a blank or one of
`|&;()<>` (`wordComments`). A backslash outside quotes escapes the next character (`escapes`). Single quotes, `$'...'`,
and double quotes delimit strings, and a `$(...)` in double quotes is code. `<<WORD` opens a heredoc whose body is one
string (`heredocs`).

The lexer misses these forms in the comment check: `<<` before a name opens a heredoc also in arithmetic, as in
`$((1 << bits))`, so the rest of the file becomes the body of that heredoc and holds no comment. The `)` of a `case`
pattern closes an open `(`, so a function body in parentheses that holds such a pattern, as in
`f() ( case $1 in a) :;; esac )`, ends early. A `${...}` in double quotes that holds a double quote, as in
`"${x:-"y"}"`, ends the string at that quote.
