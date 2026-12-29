# Which code reads TOML and JSON in the CLI?

## Decision Metadata

### Status

Accepted

### Date

2026-12-27

### Involved

* Sebastian Baltes (decision)
* Claude Opus 5.6 (implementation)

## Context

The CLI reads TOML in the configuration of a repository, in the rules and the profiles of its jar, and in the mise
configuration that pins the jar. It reads JSON in the syntax trees of shfmt, the mutation reports, the data files of the
tests, the review records, and the session state, and it writes the records and the state. Up to 2026-12_rev7, code-slop
had a parser of its own for each format. The TOML parser read a file that defines a table twice as if it were valid, so
no message named the mistake, and it refused a date and a hexadecimal number.

A measurement on 2026-12-27 compared the parsers with libraries on two public test suites. For TOML 1.0.0, toml-test
1.6.0 has 185 valid and 371 invalid files. The time is the median of 12 runs in which a new JVM read all rule files and
profiles, on an Apple M5 Pro with Temurin 25:

| TOML parser | Valid files accepted | Invalid files accepted | Time | License |
| --- | --- | --- | --- | --- |
| code-slop 2026-12_rev7 | 156 | 88 | 35 ms | MIT |
| tomlj 2.2.0 | 185 | 0 | 117 ms | Apache 2.0 |
| night-config 3.9.0 | 185 | 13 | 38 ms | LGPL 3.0 |
| jackson-dataformat-toml 2.23.1 | 184 | 34 | 133 ms | Apache 2.0 |

For JSON, JSONTestSuite has 95 valid and 176 invalid files that are UTF-8:

| JSON parser | Valid files accepted | Invalid files accepted | License |
| --- | --- | --- | --- |
| code-slop 2026-12_rev7 | 95 | 15 | MIT |
| jackson-core 2.23.1 | 95 | 0 | Apache 2.0 |

[ADR 001](001-one-jar-for-the-hooks-and-checks.md) requires an ADR that weighs a new dependency of the CLI jar against
code in the CLI.

## Considered Options

* A maintained library for each of the two formats.
* A library for TOML only, with the JSON parser of code-slop.
* The parsers of code-slop, with a report of a table that is defined twice.

## Decision(s)

The maintainer chose the first option on 2026-12-27: "Maintained libraries replace the own code, so invalid files are
reported." The second option keeps a parser that accepts 15 of the invalid JSON files. A table that is defined twice is
only one of the mistakes in the 88 invalid TOML files that the parser of code-slop accepted.

`config/Toml.kt` reads TOML with tomlj 2.2.0, the only TOML parser of the measurement that accepted every valid and no
invalid file. tomlj contains the ANTLR runtime that it needs, so it adds one artifact.

* tomlj reads each text as TOML 1.1.0. The 185 valid files of TOML 1.0.0 have the same values in both versions. In
  addition, TOML 1.1.0 allows a line break and a trailing comma in an inline table, a time without seconds, and the
  escapes `\e` and `\xHH`. The CLI therefore accepts 9 of the 371 files that are invalid in TOML 1.0.0.
* The message of an invalid file names the line of the first error. tomlj lists further errors, but a later one can be a
  consequence of the first, as after a string without its closing quote.
* A date or a time is a value of `java.time`. No key takes one, so the command that reads the key reports a value of the
  wrong type.

`json/Json.kt` reads and writes JSON with the streaming interface of jackson-core 2.23.1. The jar leaves out
jackson-databind, which maps JSON to classes, because the CLI needs only maps and lists.

* The limits of Jackson on the nesting and on the length of a string, a name, and a number are turned off. The text is
  in memory before Jackson reads it, and shfmt prints a deeply nested tree for a deeply nested script.
* The hash of a review record covers the text that `Json.write` returns, so each release must write the same characters
  for the same record. By default, Jackson writes a backspace, a form feed, and the hexadecimal digits of an escape
  otherwise than the releases up to 2026-12_rev7, so `Json.kt` sets these three. On 2026-12-27, both writers returned
  the same text for each of the 65,536 UTF-16 code units and for 60,000 random values, and both read the 338 stored
  records of the maintainer with a matching hash.

Shadow moves both libraries to packages below `de.seuhd.codeslop.shaded`, for the reason that ADR 001 gives. The CLI jar
holds their license as `META-INF/LICENSE-Apache-2.0.txt`, and the notice of Jackson as
`META-INF/NOTICE-jackson-core.txt` with the licenses that it names. The jar of tomlj holds no license file, so
`META-INF/NOTICE-tomlj.txt` names the license of tomlj and holds the BSD license of ANTLR.

## Consequences

* A command refuses a configuration that is not TOML with exit code 2, also one that 2026-12_rev7 read. Examples are a
  table that is defined twice, a number with a leading zero, and an unquoted key with a letter outside ASCII.
* In a commit, such a configuration counts as one that requires review records, and `check-push` stops on it
  ([ADR 009](009-adversarial-review-before-a-push.md)).
* A mutation report with a mistake such as a line break in a string is refused. A data file of the tests with such a
  mistake has no values for `scan-tests`, like every other file that is not JSON.
* On 2026-12-27, the repositories of the maintainer and their clones held 189 different TOML files and 2,769 different
  JSON files that Git tracks. The parsers of code-slop and the libraries read the same values from them, and both
  refused the same 16 JSON files, such as a `tsconfig.json` with comments.
* tomlj refuses tables and arrays with more than 128 levels of nesting. A JSON text can have any number of levels.
* The CLI jar grows from 4.5 MB to 5.8 MB.
* Every command that reads a configuration or the rules takes longer. In 15 runs of each jar in this repository, in
  alternation, the median of `check-shell-command` rose from 167 to 208 ms, that of `check-files` from 920 to 1,019 ms,
  and that of `scan-tests` from 3,167 to 3,222 ms. Other builds ran on the machine at the same time.
* An update of Jackson can change the text that it writes. `JsonTest` compares the text of each control character and of
  the indented form, and fails after such a change.
* An update of tomlj can bring another version of ANTLR. `NOTICE-tomlj.txt` must then hold the license of that version.
