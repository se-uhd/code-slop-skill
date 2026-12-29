# Detectors of `scan-tests`

A detector is a class that reports the findings of one rule or variation in the test files of one profile, and
`cli/src/main/resources/META-INF/services/de.seuhd.codeslop.cli.tests.Detector` lists each detector. The table
`tests` of [docs/catalog/rules.md](../catalog/rules.md) names the profiles that have a detector for each rule, and
[scan-tests.md](../consumers/scan-tests.md) describes the command and its configuration. The exact rules live in three
places:

- the code in `cli/src/main/kotlin/de/seuhd/codeslop/cli/tests/` and `cli/src/main/kotlin/de/seuhd/codeslop/cli/lang/`,
  with the detectors of each language in `tests/detectors/<language>/` and the shared readers in
  `tests/detectors/common/`, each class with a KDoc that states its rule;
- the tests in `cli/src/test/kotlin/de/seuhd/codeslop/cli/tests/`, with the fixtures of `VariantsTest` in
  `cli/src/test/resources/variants/`, in which a comment `variant <ID> <rules>` marks a line with a finding and
  `variant <ID> miss <rule>: <reason>` a form that the detectors miss;
- the bad and the good example of each rule in `plugins/code-slop/profiles/<language>/<framework>/profile.toml`, which
  `ProfileExamplesTest` runs through `scan-tests`.

## Files and calls

`scan-tests` runs a detector on a test file when the profile of the detector applies to the file. It also reads each
file that a test loads, such as `tests/helper.bash` for `load helper` in Bats, with the detectors and settings of the
tests that load it (`TestFunctions.loaders`), unless the file is production code, generated, excluded, or a vendored
copy (`SupportFiles`). [scan-tests.md](../consumers/scan-tests.md#test-files-and-support-files) names the detectors that
also read a stub (`SupportDetector`). The detectors of a sleep and of the clock read neither stubs nor loaded files
(`Detector.standIn`). A stub sleeps or reads the clock to stand in for a slow command. The detectors read a call as a
chain of names (`Call.of`), such as `assertThat(x).isEqualTo(y)`, and the imports resolve its first name.

A detector tests each call of a file, and the arguments of a call hold the tokens of every call inside them. A detector
must therefore check the name of a call before it reads the arguments, and it must take the length of a range from
`IntRange.size` (`Ranges.kt`), because `count()` visits each token. Otherwise, the scan takes time quadratic in the
depth of nested calls.

The commas of type arguments do not separate the arguments of a call (`Tokens.pairAngles`). In formatted
code, a `<` directly after a name starts type arguments, as in `Map<String, Int>`, and a `<` after a blank is a
comparison. In TypeScript, a `<` also starts them directly after `!`, `)`, or `]`, after a symbol that cannot end a
value, such as `(`, and after a keyword such as `async` if no blank follows (`typeArgumentWords`). `<<` is a shift.

### Test functions

A test function is a named function that a test file or a file that it loads declares (`TestFunctions`). A call of a
test function checks what its body checks, so `neverfail-test` counts the call as the assertions of the body, and a
test that moves its checks into a helper checks as much as before. A call on another object, such as `cart.total()`,
calls no test function, and a production file holds no test functions, because the checks of a sourced library are
no assertions of the test. The shell adapter resolves the paths of `load`, `source`, and `.` with the spellings of
`ShellStart` and the patterns of `LoadPaths`.

## Shell files

`scan-tests` reads shell and Bats files through the syntax tree that `shfmt --to-json` prints (`ShellTree`, `Shfmt`).
The dialect is `bats` for a `.bats` file or a bats shebang, `zsh` for a `.zsh` file or a zsh shebang, and `bash`
otherwise. The CLI runs the shfmt on the PATH. A file that shfmt cannot parse gets the note `unread-shell-file`, and the
shell and Bats detectors read nothing there. `scan-tests` fails when shfmt is missing or fails
([ADR 029](../adr/029-files-of-a-language.md)). Without the memory for a tree, the scan exits with 2. The comment check
reads shell code with its own lexer ([languages.md](languages.md#shell-lexer)).

The Bats detectors judge each statement by its place in the tree. They report a check whose failure errexit ignores,
such as a check before `&&` that does not end its body or a check before `|| true`, a declaration that hides the status
of its command substitution, a `! grep` that also passes on an error of grep, and a `run` whose result the test never
reads. ShellCheck decides the other forms of these checks, and the Bats profile names it as the tool
([ADR 022](../adr/022-tools-that-the-profiles-name.md)). `JqCalls` reads the jq calls of a shell file, and
`JqModules` links them to the functions of the production jq modules. `neverfail-test` reports a `jq -e` call that
compares an expression with itself, and `production-logic-in-test` warns when the expected value of a check runs a
production jq module.

## Levels and origins of a Kotlin test

The detectors of `kotlin/jvm` read the level of a test class (`Levels`) from the names of the class, its superclasses,
and its file, from `@Tag`, from the first sentence of its KDoc, and from its folders. `KotlinIndex` lists the types of
the repository, because a system test that extends a base class in another file often imports nothing from its
framework. `Origins` traces a checked value back to a component that Spring injects, a store such as a `DataSource`, or
a request of an HTTP client. The variations of `back-door-manipulation` report a system test that checks a result or
runs its action through a component or a store without a request, and they pass the setup and a test whose KDoc names
`gray-box` with a reason. `neverfail-test` reports an integration test that mocks the class that its name refers to.

## Boundary values, clocks, and waits

`production-logic-in-test` reports a read of a limit constant of the production code where the read supplies a
boundary value, so that the check still passes when the constant has a wrong value (`BoundaryValues`, and
`BatsBoundaryConstant` for a sourced script). The name of a constant decides whether it is a limit (`Limits`,
[Options of a rule](../consumers/scan-tests.md#options-of-a-rule)). Boundary values include an operand of arithmetic, a
value that a check compares, and the argument of an action that a check follows, while an argument of a call that builds
the expected value is none. `GoBoundaryConstant` only warns, and it leaves out log lines and failure messages.

`flaky-test` warns on a clock read, except a read that only limits a polling loop (`ClockDetector`), and
`fixed-wait` reports a sleep outside a polling loop (`Loops`), except in a Go file with an exempt build tag (`GoBuild`).
A polling loop waits for a condition, such as a `while` loop, while a loop over a count or a collection does not poll.
`order-dependent-test` reports a `node:test` file that enables the timer mock two or more times in a run
(`NodeTestMockTimers`). A reset keeps each pending timer in the queue, so a timer that a test clears after the reset
removes a timer of a later mock. Whether a timer outlives its test depends on the system under test, so the rule is
heuristic and counts its findings against the baseline.

## Compared texts of fragile-test

`fragile-test` reports a string literal that an assertion compares when the production code spells out the same text
with at least the `min-words` of the rule (`TextSpelledTwice`), and it warns on prose in an assertion that no production
string holds (`ProseInAssertion`). The signature of an assertion function decides which of its arguments are compared
values (`AssertionSignatures`). A test name, an assertion message, and a text that the test expects to be absent are no
compared text. The production text comes from the production code, from a check driver or a script without an extension
outside the test directories, from the languages that the adapter names in `alsoRuns`, such as jq for the shell, and
from the data files of the production code (`DataFiles`).

### Checks of absence

A check of absence passes without its text, such as `.not.toBeInTheDocument()` or `assertFalse(out.contains(x))`
(`AbsentTexts`), and a comparison of the number of results of a query with 0 checks presence or absence. `[queries]`
in a profile and `[tests.queries]` in `code-slop.toml` add the queries of a library or a repository.

## Texts that a test supplies

`fragile-test` leaves out a text that the test supplies, because no change of the production code rewords it
(`Inputs`). A literal outside every check before the assertion supplies the compared text that it contains, or a run of
at least three words of it that no production phrase matches. A literal that copies a text that the production code
spells out in full supplies nothing. A test is the outermost statement that a suppression comment above it covers
(`TestRanges`). The rule also reads these texts:

- the literal of a local variable that a check compares by its name (`LocalVariables`);
- the arguments of a call inside a compared value, which are inputs unless the call searches the output, builds the
  expected value, or is a matcher of a chain (`CallInputs`);
- the literal parts of a regular expression (`Patterns`) and of a template, each on its own;
- a text that fills one value into an open production phrase, which repeats the phrase (`PhraseIndex.crosses`);
- the rows of an array that a destructuring `for...of` reads (`LoopRows`).

It leaves out a text with an option or with a name that holds an underscore and is no shell variable, which is a
command line or a list of names.

## Changes that weaken the tests

`workaround` compares a change with its base (`Weakening`), which is the start of the session in `check-changed-files`
and the parent of the commit in `scan-commit-tests` ([hook-checks.md](hook-checks.md)). Over all changed test files, it
adds up the assertions and the skips whose reason no `SkipDetector` accepts, and it compares each threshold
(`Thresholds`). [ADR 034](../adr/034-losses-over-all-changed-tests.md) lists the kinds of its findings. The `[diff]`
table of each profile that applies to either version of a file names the assertions and the skips. The build files of
every profile and its keys of tools (`[[diff.thresholds]]`, `KeyPaths`) count in each repository. A call of a test
function counts as the assertions of its body, so a helper that moves into a loaded file leaves the count unchanged. The
check reads the base by object ID (`GitTree`) and leaves out symbolic links and vendored copies.

`Loosening` reports a configuration that checks less than that of the base, such as a rule turned off or a new
`exclude` glob, with the kind `loosened-configuration`. `BaselineGuard` reports a raised count, a new entry, or a moved
baseline as `raised-baseline-count` or `moved-baseline` ([ADR 008](../adr/008-baseline-counts-that-only-fall.md)), and
it follows the files that Git detects as renamed (`Renames`).

## Limits

The detectors miss these forms, among others that the fixtures mark with `miss`:

- The shell and Bats detectors have no model of errexit across compounds, functions, and calls, and they follow no
  wrapper, such as `env` or `command`.
- `fragile-test` takes the arguments of a test helper that searches the output as inputs unless `[tests.queries]` names
  the helper, and it reads the rows of a loop only in JavaScript and TypeScript.
- `workaround` reads the functions of another file only where the test names the file by path, so a helper in another
  test file of a Go package does not count as an assertion.
- `order-dependent-test` misses a timer mock that a function enables for each test that calls it.
