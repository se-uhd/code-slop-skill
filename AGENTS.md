# AGENTS.md

Maintainer guidance for code-slop. The plugin catches tests that cannot fail and tests coupled to implementation
details, and it checks Markdown files and comments in the repositories that use it. The design is in
`docs/design.md`, the terms are in `GLOSSARY.md`, the decisions are in `docs/adr/`, and the open work is in
`docs/roadmap.md`. The section "Shared vocabulary" of `GLOSSARY.md` is a copy from ai-slop-skill. Change a term of it
there first, and then copy the section without a change (ADR 020).

## Build

- `mise -C .config/code-slop install` installs the exact versions of Java, Gradle, TLC, jq, and git-sumi that
  `mise.toml` and `.config/code-slop/mise.toml` pin (ADR 037), and enables the Git hooks in `.githooks/`. Outside CI, it
  also builds the jar of the checkout into `cli/build/libs`, which the Git hooks and the hook configurations of this
  repository run. mise reports a failed build only as a warning, so run `gradle :cli:shadowJar` when a hook prints a
  note about a missing jar. Without the jar, every command exits 2, and the hook configurations let the call run. A
  version must never be a prefix such as `9.9`. `gradle/wrapper/gradle-wrapper.properties` must name the same Gradle
  version for IntelliJ and Qodana (`scripts/check-tool-version-pins.sh`). As an agent, run `git config core.hooksPath
  .githooks` before your first commit unless `git config core.hooksPath` already prints `.githooks`. No test checks the
  `[hooks] postinstall` of `.config/code-slop/mise.toml`, so keep its build of the jar outside CI when you change the
  file.
- Never run `gradle --stop`, and never end a process that you did not start. All agents on a machine share the Gradle
  daemons in `~/.gradle`, and `--stop` ends the builds of all of them. Give a long run, such as PIT, its own daemon
  registry with `-Dorg.gradle.daemon.registry.base=<directory>`, so that a `--stop` elsewhere cannot end it.
- Keep a worktree that you need for more than a day outside a temporary folder such as `/tmp`. A cleaner of such a
  folder can delete the old files of the worktree, its `.git` file included, which cuts it off from the repository.
  Without uncommitted changes, run `git worktree repair <path>` in the main worktree, which reports the broken `.git`
  file but writes a new one, and then `git restore -- .` in the worktree.
- A command that waits for an approval stops a background agent until someone answers, without a time limit, and the
  agent that started it gets no signal. A review in this repository lost 3.5 hours that way. When you start a
  background agent, also start a check that reports when the output of the agent has not changed for 20 minutes. Give
  the agent each command that the hooks or the permission rules of the machine refuse or hold, such as `git -c` or a
  write below `.git/code-slop`, with the command to run in its place.
- `gradle build` compiles with warnings as errors. It runs ktlint, detekt with type resolution, the tests, the coverage
  check, and CPD. It also runs `scanTests` (the command `scan-tests` on the tests in this repository), `checkMarkdown`,
  `checkComments`, `checkModels` (TLC), and `lintMarkdownFiles` (markdownlint-cli2, and Vale with the word limits of
  `.vale.ini`). Run it before every commit, because CI builds only the last commit of a push, and `git bisect` cannot
  test a commit that does not build. A smaller build would save little: In 39 builds from 2026-12-24 to 2026-12-27, the
  median was 70 seconds, and 60 seconds when only the tests ran. `gradle ktlintFormat` applies the ktlint fixes. The
  test classes run in one JVM per two processors, and `-PtestForks=<n>` sets the number of JVMs (ADR 010).
- Once a week, CI runs PIT over every class in six parallel jobs with the thresholds in `gradle.properties` (ADR 007,
  ADR 012), and `scripts/run-pitest-job.sh` runs one job. The PIT jobs run Gradle offline with the dependencies that
  one job of the same run downloads. A dependency that only PIT reads therefore has to be on a classpath of the task
  `downloadPitestDependencies`. Other CI jobs run the workflow check, the six toolchain scripts such as
  `scripts/check-java-versions.sh`, the commit message check, and Qodana. Run `scripts/run-qodana.sh` before a push when
  Docker is available.
- Before a pull request, run `scripts/check-mutation-score.sh`, which must pass: At least 90% of the mutants on the
  changed lines must be killed, and their test strength must be at least 90% (ADR 012). First remove the code that a
  surviving mutant shows to be redundant. A change may then stay below 90% only when the surviving mutants that keep it
  there are equivalent and sit in inlined Kotlin library code or in class initialization. The pull request must list the
  scores, and each such mutant with its reason. Run the script once on each branch before its merge, and on independent
  branches at the same time. The run of a branch covers its lines in the merge when the other merged branches change
  none of these lines, none of the tests or test data that cover them, and none of the code that they call, and when the
  merge resolves no conflict in a Kotlin file, a test included. Otherwise run the script on the merge too. When these
  runs cover each changed line of the branch that the merges go into, they count as its run before the pull request,
  which lists each of them (ADR 012). A run over a large change can take more than an hour (ADR 012).
- After you change a rule or a profile, run `gradle :cli:writeCatalogDocuments`, which writes `docs/catalog/rules.md`.
- After you change a dependency or a plugin, write `gradle/verification-metadata.xml` from an empty Gradle home with
  `GRADLE_USER_HOME=$(mktemp -d) gradle --write-verification-metadata pgp,sha256 --export-keys build`. Do the same for
  the PIT tasks and `copyReleaseJars`. Gradle verifies nothing while it writes the file, so these calls work without the
  new entries, and every other build fails until they exist (ADR 002). To run a single call before that, pass
  `--dependency-verification lenient --no-configuration-cache`. Without the second option, a later strict call reuses
  the configuration cache of the lenient call and verifies nothing. Gradle checks the parent POM (Project Object Model)
  of a dependency only when it downloads the POM, so a full cache hides a missing entry until CI fails. Remove each
  ignored key that the keyring now holds, and do not give a trusted key a version. Then run `gradle build
  downloadPitestDependencies copyReleaseJars --dependency-verification strict` from another empty Gradle home. Gradle
  never removes an entry, so delete each component whose files this run did not download into
  `caches/modules-2/files-2.1/` of that home, such as the parent POMs of a replaced version.
- ADR 007 and ADR 023 give the reason for each threshold. Never lower a threshold to make a build
  pass; raise it with a new measurement. A number that a source outside its file decides must name the source beside
  it, such as `// External: <url> <reason>` or `// ADR-NNN` at a Kotlin constant.

## Layers

The rules must stay separate from their implementations (ADR 004), and each layer must meet these requirements:

- A rule in `plugins/code-slop/rules/<rule set>.toml` does not contain the name of a language, a framework, or a
  tool.
- A profile in `plugins/code-slop/profiles/<language>/<framework>/profile.toml` shows each rule that has a detector with
  a bad and a good example. It lists the deterministic rules without a detector that do not apply in it, each with a
  reason. A profile with `markers` has a `header` that matches them.
- Each detector, mutation adapter, and adapter of a language with test files is a class with a constructor without
  parameters, and its service file in `cli/src/main/resources/META-INF/services/` must list it. `RegistryTest` fails
  when the line is missing. A language without test files is a row of `CommentLanguages`.
- A new detector needs its profile entry with both examples, which `ProfileExamplesTest` runs through `scan-tests`. A
  new adapter of a language with test files defines its `names` and an `exampleTestPath`.
- A new mutation tool needs `plugins/code-slop/mutation/<tool>/README.md` and its adapter.

## Conventions

- Commit messages must follow Conventional Commits. The subject must have the form `type(scope): description` and at
  most 72 characters. A blank line and 1 to 5 bullets must follow, each bullet with at most 25 words on at most 2
  lines of at most 72 characters. Before the bullets, one sentence of at most 25 words on at most 2 lines may summarize
  the change, followed by a blank line. The trailers, such as `Co-Authored-By:`, must come last. The scope, such as
  `cli`, `hooks`, `review-tests`, or `mutation`, is optional. git-sumi checks the subject and the line lengths with
  `config/sumi.toml`. The copy of the commit format check of ai-slop in `.ai-slop/` checks the bullets and the summary
  with `.ai-slop/commit-format.json`, in `.githooks/commit-msg`, which needs `python3` on the `PATH`, and in CI for
  the commits of a pull request. Never edit the copy. Run the skill `install-lint-hooks` of ai-slop again to update
  it.
- Check a commit message in a command of its own before the commit: run `.githooks/commit-msg <file>` on the message
  file, judge each warning, and commit and tag in a later command. A warning does not stop a chained `git commit`.
- All prose, code comments, and commit messages must follow the writing rules in the general rule set of ai-slop.
- Markdown lines must have at most 120 characters, outside tables and code blocks. markdownlint-cli2 checks them with
  MD013 and the other rules of `.markdownlint-cli2.yaml`. A Markdown file must stay within the word limits that
  `.vale.ini` turns on, and each rule in `plugins/code-slop/vale` names the source of its limit.
- The `name` in the front matter of a `SKILL.md` must be the name of its directory, with at most 64 lowercase letters,
  digits, and single hyphens. The `description` must have at most 1,024 characters, the limit of the Agent Skills
  format. It must not contain `<skill-dir>`, because `install-vendored-copy` rewrites that path in a copy.
  `SkillHeadersTest` reads the front matter as pi reads it. The front matter must not contain the characters U+0085,
  U+2028, or U+2029 or a YAML merge key `<<`, which pi reads differently from SnakeYAML, and no test checks that.
- KDoc may appear only on public declarations, also in tests. It must have at most 6 lines on a type, 3 on any other
  declaration, and one line per tag. The detekt rules `PrivateKDoc` and `KDocLength` of `code-slop-detekt` check these
  limits. A line comment must be an `// ADR-NNN` reference or `// External: <url> <reason>`. A reference must name the
  record that states the rule of the comment. Without such a record, add one, or delete the comment.
- Every check, every detector, and every command must have tests. The test of a command must call it with its
  arguments and assert its exit code and each finding or refusal by its kind and its place (ADR 017), where the kind
  of a finding of a detector is its rule ID. The tests must pass `scan-tests`, and a test should assert what a message
  means, such as a kind and a line, not its wording.
- The changelog must list every change under `[Unreleased]` until a release.

## Releases

Releases use CalVer: `YYYY-0M`, then `YYYY-0M_rev1`, and so on. Step 3 of `docs/release.md` lists the places of the
version, and `VersionTest` checks them. A release commit must have the subject `chore(release): <version>` and move the
`[Unreleased]` section of the changelog under the version. Pushing the version tag triggers
`.github/workflows/publish-release.yml`, which publishes the two jars with their checksums, as described in
`docs/release.md`. Ask the maintainer before a release commit, a tag, or a push.
