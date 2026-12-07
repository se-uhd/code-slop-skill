# AGENTS.md

Maintainer guidance for code-slop. The plugin catches tests that cannot fail and tests coupled to implementation
details, and it runs the checks of commit messages, Markdown files, and comments for the repositories that use it.
`docs/design.md` describes the design, `GLOSSARY.md` the terms, and `docs/adr/` the decisions.

## Build

- `mise install` installs Java, Gradle, and TLC in the exact versions of `mise.toml` and enables the Git hooks of
  `.githooks/`. A version must never be a prefix such as `9.9`, and `gradle/wrapper/gradle-wrapper.properties` must
  name the same Gradle for IntelliJ and Qodana (`scripts/check-toolchain-versions.sh`). As an agent, run
  `git config core.hooksPath .githooks` before your first commit unless `git config core.hooksPath` already prints
  `.githooks`.
- Never run `gradle --stop`, and never end a process that you did not start. The agents on a machine share the daemons
  of `~/.gradle`, and `--stop` ends the builds of all of them. Give a long run, such as PIT, a daemon registry of its
  own with `-Dorg.gradle.daemon.registry.base=<directory>`, so that a `--stop` elsewhere cannot end it.
- `gradle build` compiles with warnings as errors. It runs ktlint, detekt with type resolution, the tests, the check of
  the coverage minimums, and CPD. It also runs `scanTests` (the test scanner over the tests of the repository),
  `checkMarkdown`, `checkComments`, `checkMessages`, `writingRulesCheck`, `catalogCheck`, and `checkModels` (TLC). Run
  it before every commit. `gradle ktlintFormat` applies the fixes of ktlint. The test classes run in one JVM for every
  second processor, and `-PtestForks=<n>` sets the number (ADR 017).
- CI also runs PIT in parallel jobs with the thresholds of `gradle.properties` (ADR 011). PIT runs each night over every
  class, and for a change over the classes that the change can affect (`scripts/pit-job.sh`). Each job runs in shards of
  about the same cost, which `PIT_SHARD=<index>/<count>` of `scripts/pit-job.sh` selects. During the shards of the
  night, the job `reads` runs the tests once more in the task `testReads`, which records the files that each test class
  reads. A change of a file outside the sources then counts as a change of the tests that read it, and PIT runs only the
  test classes that load a chosen class (ADR 020). For a local run over some classes, `scripts/pit-job.sh local
  ":cli:pitest" "<globs>"` records the reads first and runs only the test classes that load them, and `PIT_GRADLE_ARGS`
  passes `-PpitThreads` and the daemon registry. The jobs of PIT run Gradle offline from the dependencies that one job
  of the run downloads, so a dependency that only PIT reads has to be on a classpath of the task
  `downloadPitDependencies`. Further jobs of CI run the check of the workflows, `scripts/check-toolchain-versions.sh`,
  the check of the commit messages, and Qodana. Run `scripts/run-qodana.sh` before a push when Docker is available.
- After a change of a rule or a profile, run `gradle :cli:catalogDocs`, which writes `docs/catalog/`.
- After a change of a dependency or a plugin, write `gradle/verification-metadata.xml` from an empty Gradle home:
  `GRADLE_USER_HOME=$(mktemp -d) gradle --write-verification-metadata pgp,sha256 --export-keys build`, and the same
  for the PIT tasks and `localRelease`. Gradle checks the parent POM (Project Object Model) of a dependency only
  when it downloads the POM, so a full cache hides a missing entry until CI fails. Remove an ignored key that the
  keyring now holds, and give a trusted key no version. Then run `gradle build --dependency-verification strict` from
  another empty Gradle home.
- ADR 002, ADR 007, and ADR 011 give the reason for each threshold. Never lower a threshold to make a build pass; raise
  it with a new measurement.

## Layers

The general rules must stay apart from their implementations (ADR 004), and each layer must meet these requirements:

- A general rule in `plugins/code-slop/rules/<catalog>.toml` names no language, framework, or tool.
- A profile in `plugins/code-slop/profiles/<language>/<framework>/profile.toml` shows each rule of a detector with a bad
  and a good example, and lists the deterministic rules without a detector that do not apply in it with a reason. A
  profile with `markers` has a `header` that matches them.
- A detector, a language adapter, or a mutation adapter is a class with a constructor without parameters, listed in its
  file of `cli/src/main/resources/META-INF/services/`. `RegistryTest` fails when the line is missing.
- A new detector needs its profile entry with both examples, which `ProfileExamplesTest` runs through the scanner. A
  new language adapter names its `names` and an `exampleTestPath`.
- A new mutation tool needs `plugins/code-slop/mutation/<tool>/README.md` and its adapter.
- `plugins/code-slop/rules/ai-slop/` is a copy of the rules of ai-slop-skill. Change the selection in
  `config/writing-rules.toml` and run `gradle syncWritingRules`, and never edit the copy (ADR 014).

## Conventions

- Commit messages must follow Conventional Commits. The subject must have the form `type(scope): description` with at
  most 72 characters, and a blank line and 1 to 5 bullets of at most 2 lines of 72 characters must follow. Before the
  bullets, one sentence of at most 25 words on at most 2 lines may summarize the change, followed by a blank line. The
  trailers, such as `Co-Authored-By:`, must come last. The scope, such as `cli`, `hooks`, `review-tests`, or
  `mutation`, is optional.
- All prose, code comments, and commit messages must follow the writing rules of the general layer of ai-slop.
- Markdown lines must have at most 120 characters, outside tables and code blocks.
- KDoc may appear only on public declarations, also in tests, and must have at most 6 lines on a type, 3 on another
  declaration, and one line per tag. The detekt rules `PrivateKDoc` and `KDocLength` of `code-slop-detekt` check these
  limits. A line comment must be an `// ADR-NNN` pointer or `// External: <url> <reason>`.
- Every check, every detector, and the dispatcher must have tests, and the hook tests must use events of Claude Code,
  Codex, and pi as fixtures (`cli/src/test/resources/events/`). The tests must pass the test scanner, and a test should
  assert what a message means, such as a rule key and a line, not its wording.
- The changelog must list every change under `[Unreleased]` until a release.

## Releases

Releases use CalVer: `YYYY-MM`, then `YYYY-MM_rev1`, and so on. The version is in `gradle.properties`,
`plugins/code-slop/.claude-plugin/plugin.json`, `.claude-plugin/marketplace.json`, and the `metadata.version` of each
`SKILL.md`. A release commit must have the subject `chore(release): <version>` and move `[Unreleased]` of the changelog
under the version. The tag of the version triggers `.github/workflows/release.yml`, which publishes the three jars
with their checksums, as `docs/release.md` describes. Ask the maintainer before a release commit, a tag, or a push.
