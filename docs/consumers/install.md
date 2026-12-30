# Install code-slop in a repository

A consumer, a repository that uses code-slop, pins one version in its `mise.toml` and reads that version in
`settings.gradle.kts` ([Version of code-slop in a repository](#version-of-code-slop-in-a-repository)). Its build does
not check the vendored copy, and a local build may verify the release jars leniently. CI should therefore run
`check-vendored-copy` with the pinned jar ([Check the vendored copy](#check-the-vendored-copy)). CI must also run every
Gradle call that resolves a code-slop jar with strict dependency verification and without a configuration cache entry
from a lenient run ([Verify the release jars strictly](#verify-the-release-jars-strictly)). The repository then calls
the commands from its hooks ([agent-clients.md](agent-clients.md)), and
[Update a consumer](../release.md#update-a-consumer) lists the steps of a move to a new release.

## Version of code-slop in a repository

A repository should pin one version in one place: the tool `http:code-slop-cli` in its `mise.toml`, with the URL and the
checksum of the release jar, as [README.md](../../README.md) shows. A plugin of Claude Code or a package of pi must pin
it in `.config/code-slop/mise.toml` instead, and keep every other tool with a URL, the `[hooks]` table, and the `[env]`
table there too. Otherwise, an update of the plugin fails where mise provides Git ([ADR
037](../adr/037-tools-that-mise-trusts-only-on-request.md)). Such a repository installs the tools with
`mise -C .config/code-slop install`. Everything else reads the version from the pin:

- The wrapper script runs the jar of the pinned version from the mise data directory, and `check-vendored-copy` fails
  when the vendored files come from another version.
- A Gradle build reads the version from `mise.toml` in `settings.gradle.kts`, declares the jars `code-slop-cli` and
  `code-slop-detekt` in its own version catalog, and resolves them from an Ivy repository with the release download
  URL as its pattern. Gradle reads the file itself instead of calling mise, so the build also works in an IDE that
  starts Gradle without mise on the `PATH`. Dependency verification checks the checksums of the jars in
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
            library("cli", "de.seuhd.codeslop", "code-slop-cli").version(codeSlopVersion)
            library("detekt", "de.seuhd.codeslop", "code-slop-detekt").version(codeSlopVersion)
        }
    }
}
```

A build task then runs `codeSlop.cli` with `JavaExec`, and detekt loads `codeSlop.detekt` with `detektPlugins`. The
build needs the version of detekt that `gradle/libs.versions.toml` of code-slop names at the tag of the release. The
regular expression `pin` accepts both TOML quote styles and the keys in any order. It reads only an inline table in
`mise.toml`. The wrapper script also reads the other mise configuration files and a table `[tools."http:code-slop-cli"]`
([Run a check from a script or a Git hook](agent-clients.md#run-a-check-from-a-script-or-a-git-hook)), so a repository
that pins the version in such a place must adapt the expression and the path.

The pattern of the Ivy repository contains the classifier, so IntelliJ, when it looks for a sources jar, requests a file
that the release does not have. Without the classifier, the request would return the jar under the name of the sources
jar, which fails dependency verification. `gradle copyReleaseJars` in code-slop-skill writes a repository in this layout
with the two jars to `build/release`, from which a consumer can build before the release
([Test a consumer branch before the release](../release.md#test-a-consumer-branch-before-the-release)). The jars are
reproducible, so a build of a release commit has the checksum of the release asset.

## Pin shfmt

`scan-tests` reads shell files, Bats tests included, through the syntax tree of [shfmt](https://github.com/mvdan/sh)
([Shell files](../design/detectors.md#shell-files), [ADR 029](../adr/029-files-of-a-language.md)). A repository with
shell files therefore pins it in `[tools]` of `mise.toml`, beside the jar, or puts shfmt 3.15.0 on the `PATH`:

```toml
shfmt = '3.15.0'
```

Without shfmt, a scan that needs to read a shell test or a stub script in shell fails with the row `unread-shell-file`,
and `update-baseline` fails without a write. The commands for the hooks print this row as a note, so that a missing
shfmt does not block an agent.

## Vendored copy

`install-vendored-copy` copies the plugin that the jar contains, without its skills, into `[install] plugin-dir`, a
folder of its own, such as `.claude/code-slop`. The copy keeps the layout of the plugin, with `hooks/run-code-slop.sh`,
`hooks/pre-push`, `rules/`, `profiles/`, `mutation/`, and `vale/`, so each script of the copy finds the wrapper script
at the path that it names in the plugin. It holds every profile and every mutation guide, whatever the languages of the
repository. Each skill of `[install] skills` (default `review-tests` and `review-tests-diff`) goes to each folder of
`[install] skills-dir`, a list of the folders from which the agentic coding tools of the repository read the skills of a
project. The code of code-slop names no agentic coding tool, so `plugin-dir` and `skills-dir` have no default, and
`install-vendored-copy` refuses a layout without them (`VendoredCopy.problems`). `skills-dir` may be missing only with
`skills = []`. `install-vendored-copy` runs no other command, so a repository runs `suggest-tools` on its own
([`[tools]`](configuration.md#tools)).

A skill of the plugin names the root of the plugin as `<skill-dir>/../../`, such as in
`<skill-dir>/../../hooks/run-code-slop.sh`. In each skill copy, `install-vendored-copy` replaces this prefix with the
path from the skill copy to `plugin-dir`, such as `<skill-dir>/../../code-slop/` for `skills-dir = [".claude/skills"]`
and `plugin-dir = ".claude/code-slop"` (`VendoredCopy.files`). A line of a skill copy can therefore exceed the 120
characters of the plugin. `review-comments` holds the steps of its scratch copy itself, so it works without
`review-tests`. A skill reads the files of other skills when it runs: `review-tests-diff` those of `review-tests`,
`review-comments-diff` those of `review-comments`, `review-diff` those of `review-repo`, and `review-rework` those of
`review-diff` and `review-repo`. `install-vendored-copy` refuses a `skills` list that names such a skill without each
skill that it reads (`VendoredCopy.READS`), and a skill that the release does not have. `SkillPathsTest` checks that
the table `READS` holds every skill that names a file of another skill.

The skills and the script `hooks/pre-push` run the jar through the wrapper script, which finds Java 25 or later and,
in the mise data directory, the jar that the mise configuration pins. In `plugin-dir`, `install-vendored-copy` writes a
`.gitattributes` that keeps the LF line endings of the files in `hooks/` and of each `.sh` file. Git for Windows
checks out files with CRLF by default, and `sh` fails on CRLF with exit code 2. `install-vendored-copy` writes no
hook configuration and no Git hook, so each repository calls the commands from its own
([Commands for the hooks](agent-clients.md#commands-for-the-hooks)) and writes its own `pre-push`
([The pre-push hook](agent-clients.md#the-pre-push-hook)).

The directories of the copy are `hooks/`, `rules/`, `profiles/`, `mutation/`, and `vale/` in `plugin-dir`, and the
folder of each skill of `[install] skills` in each skills folder. The folder of another skill of the plugin is no
directory of the copy, because a repository can keep a skill of the same name from another plugin, such as `review-diff`
of ai-slop. Of two skills folders that lead to the same directory through a symbolic link, only the first counts, so
that one file does not get two texts. `install-vendored-copy` writes each file of this version that differs, also an
edited one, and deletes every other file in the directories of the copy. The command resolves each path before the first
change, so a symbolic link out of the root stops it before it deletes a file. The files follow from `[install]` and the
jar, so `Scanner`, `Weakening`, `CheckedFiles`, and the exempt changes of the push check take the copies from the same
class without the command (`VendoredCopy`). The command notes each copy that Git ignores, with the rule that ignores it.

When HEAD does not hold the content of a file that `install-vendored-copy` would overwrite or delete, the command
changes nothing, reports each such file as `uncommitted-file`, and exits with 2. The ways out are to commit the file, to
move it out of the copy, or to call the command with `--force`, which overwrites and deletes these files and lifts no
other refusal. HEAD holds the content when its blob equals the file, as it is or as Git would store it, such as with LF
line endings, and the content of a symbolic link is its target (`GitTree.held`). An untracked, an ignored, or a staged
file therefore stops the command, as does a file with other content in a repository without a commit or outside Git. An
upgrade needs `--force` in a repository that ignores its copy or has not committed it.

`install-vendored-copy` cannot tell a file of the project from a file of an earlier copy, so `plugin-dir` must be a
folder of its own. With `plugin-dir = ".claude"`, the command would delete the hook scripts of a project in
`.claude/hooks/`. Before the first install, while `<plugin-dir>/hooks/run-code-slop.sh` is missing, both commands
therefore refuse a `plugin-dir` whose directories of the copy or whose `.gitattributes` hold a file that is not a copy,
and they report each such file as `foreign-file`.

`check-vendored-copy` writes nothing. It reports `differing-copy` for a file of the copy that is missing, differs, or
lacks the executable bit, and `extra-file` for another file in a directory of the copy. In a fresh clone, a copy that
Git ignores is missing, so the check fails there. Both commands report a problem of the layout as `unsafe-path` or
`invalid-setting` and exit with 2, and `install-vendored-copy` notes `written-file`, `deleted-file`, and `ignored-copy`.
It keeps the folder of a skill of the plugin outside `[install] skills` without a note.

## Check the vendored copy

Add this step after `jdx/mise-action`, in a job in which mise installs `http:code-slop-cli`, that is, a job without
`install_args` or with `http:code-slop-cli` among them:

```yaml
      # The skills, rule sets, and wrapper script of code-slop are the copy that code-slop install-vendored-copy wrote
      # with the version that mise.toml pins (docs/consumers/install.md of se-uhd/code-slop-skill).
      - name: Check the vendored copy of code-slop
        run: |
          version=$(mise current http:code-slop-cli)
          jar="$(mise where http:code-slop-cli)/code-slop-cli-$version.jar"
          [ "$(java -jar "$jar" --version)" = "code-slop $version" ] || { echo "::error::$jar is not $version"; exit 1; }
          java -jar "$jar" check-vendored-copy
```

With the pin in `.config/code-slop/mise.toml`, mise-action needs `working_directory: .config/code-slop`, and the two
calls of mise need `-C .config/code-slop`.

The step fails when:

- a vendored file was edited, deleted, renamed, or added to a directory of the copy, or a script of the copy is not
  executable;
- Git ignores a vendored file, so that a clone lacks it. `install-vendored-copy` also notes this when it writes the
  file;
- `[install]` names no valid layout, such as a path that leads out of the repository through a symbolic link;
- the jar does not print the pinned version. This also happens when the URL of `http:code-slop-cli` names another
  version than its `version` key, because the jar then has another name or prints another version.

Gradle reads the version from the same pin, so the step also ties the jars that Gradle resolves, such as
`code-slop-detekt`, to the vendored copy. A repository whose forks must build after an edit of a vendored skill runs
the step only in its own repository ([ADR 001](../adr/001-one-jar-for-the-hooks-and-checks.md)), with a condition
such as this one:

```yaml
        if: github.repository == '<owner>/<repository>'
```

## Verify the release jars strictly

Gradle checks the release jars against the checksums in `gradle/verification-metadata.xml`. Pass
`--dependency-verification strict` to every Gradle call in CI that resolves a code-slop jar. A repository that does not
set `org.gradle.dependency.verification` verifies strictly by default.

A strict run verifies nothing when it reuses a configuration cache entry from a lenient run, because the entry holds
the resolved classpath and the verification mode is not part of its key. CI is safe as long as each job starts from a
fresh checkout and no cache step restores `.gradle/configuration-cache`. Keep CI without such a cache step, and pass
`--no-configuration-cache` to a strict call in a workspace that an earlier build used, such as a local check:

```sh
gradle check --dependency-verification strict --no-configuration-cache
```

When a Gradle task of the repository runs `code-slop-cli` with `JavaExec`, Gradle resolves that jar from the release as
well. Add its checksum next to `code-slop-detekt` in `gradle/verification-metadata.xml`.
