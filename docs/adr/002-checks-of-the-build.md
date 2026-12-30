# Which checks does the build of code-slop run?

## Decision Metadata

### Status

Accepted

### Date

2026-12-27

### Involved

* Sebastian Baltes (decision)
* Claude Opus 5.5 (implementation)

## Context

The consumers fail their builds on a Kotlin compiler warning, on a finding of ktlint or detekt, and when the coverage or
the mutation score drops (ADR 010 of Coffee Kitty, ADRs 075 and 082 of campus-coffee-consumption). code-slop checks the
tests and the comments of these consumers, so its own build must meet the same rules. The consumers also pin its jars
by their checksums ([ADR 001](001-one-jar-for-the-hooks-and-checks.md)), so the build of a commit must give the same
jars on every machine.

## Considered Options

* The checks of the consumers, with a baseline of each tool that accepts the findings that exist when the tool is added.
* The checks of the consumers, without a baseline.
* The checks of the consumers without a baseline, plus checks that the consumers lack: CPD, Qodana, the checks of
  code-slop on its own files, and checks of the pinned inputs of the build.

## Decision(s)

The third option. A baseline would accept in code-slop the findings on which its consumers fail. The added checks find
defects that the checks of the consumers miss: CPD finds duplicated code, Qodana runs the inspections of IntelliJ IDEA,
the checks of code-slop hold this repository to the rules that code-slop applies in a consumer, and the checks of the
pins keep the inputs of a build from changing without a commit.

`gradle build` runs these checks:

* The Kotlin compiler treats warnings as errors in every compilation, the Gradle scripts and `build-logic` included.
* ktlint checks every Kotlin file and Gradle script against the official style without trailing commas, with lines of at
  most 120 characters, the right margin of IntelliJ IDEA and the default of the detekt rule `MaxLineLength`
  (`.editorconfig`). ktlint and detekt skip the lines inside a string by default, so `config/detekt/detekt.yml` sets
  `excludeRawStrings: false` for `MaxLineLength`. `check-comments` holds the lines of comments in Kotlin, shell, Python,
  TypeScript, TOML, and YAML to the same limit (`config/code-slop.toml`).
* detekt applies its default rules and `config/detekt/detekt.yml` to `src/main` and `src/test` of each subproject, and
  `detektBuildLogic` applies them to `build-logic` and the Gradle scripts. `detektMain` and `detektTest` apply the rules
  of `config/detekt/type-resolution.yml` with type resolution. No detekt baseline accepts existing findings.
* ktlint and detekt each run on a Kotlin compiler of their own, `ktlint-kotlin` and `detekt-kotlin` in the version
  catalog, because detekt 2.0 alpha runs only on the compiler that it was built with.
* `StringShouldBeRawString` stays off. A raw string holds a line break or a tab only as a literal one, and the tests
  write their one-line records and fixtures with `\n` and `\t`.
* CPD fails on duplicated code in `src/main/kotlin` of `cli`, `detekt`, and `pitest-changed-lines-plugin`, at the
  default limit of maven-pmd-plugin ([ADR 023](023-a-source-for-each-number.md)).
* `scanTests`, `checkMarkdown`, and `checkComments` run `scan-tests`, `check-markdown`, and `check-comments` on this
  repository. `lintMarkdownFiles` runs markdownlint-cli2 with `.markdownlint-cli2.yaml`, and Vale with the word limits
  of [ADR 013](013-word-limits-for-markdown-files.md).
* `CatalogCheckoutTest` checks the rule sets and the profiles ([ADR 004](004-layers-of-the-catalog.md)), `checkModels`
  runs TLC ([ADR 003](003-end-of-a-turn-without-a-loop.md)), and the coverage check applies the minimums of
  [ADR 007](007-coverage-and-mutation-minimums.md).

These checks run beside `gradle build`:

* Qodana runs in CI with the profile `qodana.recommended` on the code and the tests, without a baseline, and fails at
  the first problem. `scripts/run-qodana.sh` runs it locally with Docker. `publish-release.yml` scans the commit of a
  version tag in the same way and publishes no release when the scan fails. The inspection `DestructuringDeclaration`
  is off, because it reports a block that reads the sixth property of a data class, while detekt allows 5 entries in a
  destructuring declaration, its default (ADR 023).
* A ruleset of the GitHub repository requires the checks `Qodana` and `Build and check` on `main`. Administrators can
  bypass it, because the maintainer commits a release directly to `main`, before a check has run on the commit.
* git-sumi checks the subject and the line lengths of each commit message with `config/sumi.toml`, in CI for the
  commits of a push or a pull request and in `.githooks/commit-msg` for a new commit.
* The copy of the commit format check of ai-slop in `.ai-slop/` checks the bullets and the summary of each commit
  message with `.ai-slop/commit-format.json`, in CI for the commits of a pull request and in `.githooks/commit-msg`
  after git-sumi.
* actionlint and zizmor check the workflows in CI.
* PIT runs in CI once a week over every class ([ADR 007](007-coverage-and-mutation-minimums.md)), and
  `scripts/check-mutation-score.sh` runs it over the changed lines of a change before its pull request
  ([ADR 012](012-mutants-on-the-changed-lines.md)).

Each of these scripts in `scripts/` checks a pinned input of the build and fails CI:

* `check-action-commit-pins.sh`: each action is pinned to the full commit SHA of a release, with the release in a
  comment.
* `check-tool-version-pins.sh`: each mise file pins each tool to an exact version, never a prefix such as `9.9`, because
  mise takes the newest version that matches a prefix. `gradle/wrapper/gradle-wrapper.properties` names the Gradle
  version of `mise.toml`.
* `check-java-versions.sh`: `gradle/libs.versions.toml`, `mise.toml`, and `gradle/gradle-daemon-jvm.properties` name
  one Java major version.
* `check-detekt-kotlin-version.sh`: `detekt-kotlin` is the version of the Kotlin Analysis API in the Gradle module
  metadata of detekt-core.
* `check-qodana-linter-version.sh`: the tag of the linter in `qodana.yaml` is that of the release of qodana-action that
  the workflow pins. The line also holds the checksum of the image, because JetBrains can replace the image of a tag.
  Docker takes the image from the checksum, and `report-outdated-version-pins.yml` opens an issue when the tag has
  another one.
* `check-dependency-verification.sh`: Gradle verifies the signatures and checksums of the dependencies against
  `gradle/verification-metadata.xml`. `gradle.properties` may set no other mode than strict, the default of Gradle, so
  a local build fails on a changed or unknown library as CI does, and the library does not run on the machine of the
  developer. The maintainer rejected the lenient mode for a local build, which only warns. Each Gradle call of a
  workflow passes `--dependency-verification strict`, which overrides a setting in the Gradle home of the machine.

## Consequences

* Code that the default rules of detekt reject, such as a class with more than 11 functions, has to be split.
* After an update of a library, a local build fails until `gradle/verification-metadata.xml` holds the checksum of the
  new version or trusts the key that signed it. AGENTS.md names the call that writes both.
* An update of Gradle, Java, detekt, or the Qodana action changes each place that a script compares, such as
  `detekt` and `detekt-kotlin` in the version catalog.
* An inspection of Qodana can report code that does not use the syntax of a new version of Kotlin, which fails the CI
  job. The code can use this syntax only after the releases of ktlint and detekt that read it.
* Qodana does not run in `gradle build`, so a finding of Qodana fails only CI unless `scripts/run-qodana.sh` ran before
  the push.
