# AGENTS.md

Maintainer guidance for code-slop. The plugin catches tests that cannot fail and tests coupled to implementation
details, and it checks commit messages, Markdown files, and comments in the repositories that use it. The design is in
`docs/design.md`, the terms are in `GLOSSARY.md`, and the decisions are in `docs/adr/`.

## Build

- `mise install` installs the exact versions of Java, Gradle, and TLC that `mise.toml` pins, and enables the Git hooks
  in `.githooks/`. Outside CI, it also builds the jar of the checkout into `cli/build/libs`, which the agent hooks run.
  mise reports a failed build only as a warning, so run `gradle :cli:shadowJar` when a hook exits 1 with a note about a
  missing jar. Without the jar, the launcher asks the user about every shell command in this repository, this build
  included. Codex and pi without a UI refuse each such command, so in Codex or in pi without a UI, ask the user to run
  the build in a terminal. A version must never be a prefix such as `9.9`. `gradle/wrapper/gradle-wrapper.properties`
  must name the same Gradle version for IntelliJ and Qodana (`scripts/check-toolchain-versions.sh`). As an agent, run
  `git config core.hooksPath .githooks` before your first commit unless `git config core.hooksPath` already prints
  `.githooks`. No test checks the `[hooks] postinstall` of `mise.toml`, so keep its build of the jar outside CI when you
  change the file.
  Run the build also when the launcher asks about each command and the question holds `unknown option --guard`, as
  after a pull that changes the guard, because the jar in `cli/build/libs` is older than the launcher.
- Never run `gradle --stop`, and never end a process that you did not start. All agents on a machine share the Gradle
  daemons in `~/.gradle`, and `--stop` ends the builds of all of them. Give a long run, such as PIT, its own daemon
  registry with `-Dorg.gradle.daemon.registry.base=<directory>`, so that a `--stop` elsewhere cannot end it.
- `gradle build` compiles with warnings as errors. It runs ktlint, detekt with type resolution, the tests, the coverage
  check, and CPD. It also runs `scanTests` (the test scanner on the tests in this repository), `checkMarkdown`,
  `checkComments`, `checkMessages`, `writingRulesCheck`, `catalogCheck`, and `checkModels` (TLC). Run it before every
  commit. `gradle ktlintFormat` applies the ktlint fixes. The test classes run in one JVM per two processors, and
  `-PtestForks=<n>` sets the number of JVMs (ADR 017).
- Once a week, CI runs PIT over every class in parallel jobs with the thresholds in `gradle.properties` (ADR 011,
  ADR 021). Each job runs in shards of about equal cost, and `PIT_SHARD=<index>/<count>` selects a shard in
  `scripts/pit-job.sh`. The PIT jobs run Gradle offline with the dependencies that one job of the same run downloads. A
  dependency that only PIT reads therefore has to be on a classpath of the task `downloadPitDependencies`. Other CI
  jobs run the workflow check, `scripts/check-toolchain-versions.sh`, the commit message check, and Qodana. Run
  `scripts/run-qodana.sh` before a push when Docker is available.
- Before a pull request, run `scripts/pit-lines.sh`, which must pass: At least 90% of the mutants on the changed lines
  must be killed, and their test strength must be at least 90% (ADR 021). First remove the code that a surviving mutant
  shows to be redundant. A change may then stay below 90% only when the surviving mutants that keep it there are
  equivalent and sit in inlined Kotlin library code or in class initialization. The pull request must list the scores,
  and each such mutant with its reason.
- After you change a rule or a profile, run `gradle :cli:catalogDocs`, which writes `docs/catalog/`.
- After you change a dependency or a plugin, write `gradle/verification-metadata.xml` from an empty Gradle home with
  `GRADLE_USER_HOME=$(mktemp -d) gradle --write-verification-metadata pgp,sha256 --export-keys build`. Do the same for
  the PIT tasks and `localRelease`. Gradle checks the parent POM (Project Object Model) of a dependency only when it
  downloads the POM, so a full cache hides a missing entry until CI fails. Remove each ignored key that the keyring now
  holds, and do not give a trusted key a version. Then run `gradle build downloadPitDependencies localRelease
  --dependency-verification strict` from another empty Gradle home. Gradle never removes an entry, so delete each
  component whose files this run did not download into `caches/modules-2/files-2.1/` of that home, such as the parent
  POMs of a replaced version.
- ADR 002, ADR 007, and ADR 011 give the reason for each threshold. Never lower a threshold to make a build pass; raise
  it with a new measurement.

## Layers

The general rules must stay separate from their implementations (ADR 004), and each layer must meet these requirements:

- A general rule in `plugins/code-slop/rules/<catalog>.toml` does not contain the name of a language, a framework, or a
  tool.
- A profile in `plugins/code-slop/profiles/<language>/<framework>/profile.toml` shows each rule that has a detector with
  a bad and a good example. It lists the deterministic rules without a detector that do not apply in it, each with a
  reason. A profile with `markers` has a `header` that matches them.
- Each detector, language adapter, and mutation adapter is a class with a constructor without parameters, and its
  service file in `cli/src/main/resources/META-INF/services/` must list it. `RegistryTest` fails when the line is
  missing.
- A new detector needs its profile entry with both examples, which `ProfileExamplesTest` runs through the scanner. A
  new language adapter defines its `names` and an `exampleTestPath`.
- A new mutation tool needs `plugins/code-slop/mutation/<tool>/README.md` and its adapter.
- `plugins/code-slop/rules/ai-slop/` is a copy of the rules of ai-slop-skill. Never edit the copy. Change the selection
  in `config/writing-rules.toml` and run `gradle syncWritingRules` instead (ADR 014).

## Conventions

- Commit messages must follow Conventional Commits. The subject must have the form `type(scope): description` and at
  most 72 characters. A blank line and 1 to 5 bullets must follow, each bullet with at most 2 lines of at most 72
  characters. Before the bullets, one sentence of at most 25 words on at most 2 lines may summarize the change,
  followed by a blank line. The trailers, such as `Co-Authored-By:`, must come last. The scope, such as `cli`, `hooks`,
  `review-tests`, or `mutation`, is optional.
- All prose, code comments, and commit messages must follow the writing rules in the general layer of ai-slop.
- Markdown lines must have at most 120 characters, outside tables and code blocks.
- The `name` in the front matter of a `SKILL.md` must be the name of its directory, with at most 64 lowercase letters,
  digits, and single hyphens. The `description` must have at most 1,024 characters, the limit of the Agent Skills
  format. It must not contain `<skill-dir>`, because `vendor` rewrites that path in a copy. `SkillHeadersTest` reads
  the front matter as pi reads it. The front matter must not contain the characters U+0085, U+2028, or U+2029 or a
  YAML merge key `<<`, which pi reads differently from SnakeYAML, and no test checks that.
- KDoc may appear only on public declarations, also in tests. It must have at most 6 lines on a type, 3 on any other
  declaration, and one line per tag. The detekt rules `PrivateKDoc` and `KDocLength` of `code-slop-detekt` check these
  limits. A line comment must be an `// ADR-NNN` pointer or `// External: <url> <reason>`. A pointer must name the
  record that states the rule of the comment. Without such a record, add one, or delete the comment.
- Every check, every detector, and the dispatcher must have tests. The hook tests must use events of Claude Code,
  Codex, and pi as fixtures (`cli/src/test/resources/events/`). The tests must pass the test scanner, and a test should
  assert what a message means, such as a rule key and a line, not its wording.
- The changelog must list every change under `[Unreleased]` until a release.

## Releases

Releases use CalVer: `YYYY-MM`, then `YYYY-MM_rev1`, and so on. Step 3 of `docs/release.md` lists the places of the
version, and `VersionTest` checks them. A release commit must have the subject `chore(release): <version>` and move the
`[Unreleased]` section of the changelog under the version. Pushing the version tag triggers
`.github/workflows/release.yml`, which publishes the three jars with their checksums, as described in `docs/release.md`.
Ask the maintainer before a release commit, a tag, or a push.
