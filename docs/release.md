# Release

A release publishes the jars `code-slop-cli` and `code-slop-detekt` as the assets of a GitHub
release, each with a file of its SHA-256 checksum and an attestation of its build provenance. A consumer pins the
version once in `mise.toml`, and the checksums in `mise.toml` and `gradle/verification-metadata.xml`
([install.md](consumers/install.md#version-of-code-slop-in-a-repository)).

The repository uses immutable releases: A published release, its tag, and its assets never change. Never delete or
re-publish a release. When a release has a wrong asset, publish a successor with the next suffix, such as
`2026-11_rev2`.

## Steps

1. On an up-to-date `main` with a clean working tree, run `gradle build`, which has to pass. The run of
   `run-qodana.yml` on the head of `main` has to have passed too ([ADR 002](adr/002-checks-of-the-build.md)). The newest
   weekly run of `run-pitest.yml` on `main` has to have passed, and each pull request since then has passed
   `scripts/check-mutation-score.sh` or listed with its table the equivalent mutants that keep it below 90%
   ([ADR 012](adr/012-mutants-on-the-changed-lines.md)). The skill `review-tests` has to have run on all tests of this
   repository since the last release, because `scan-tests` decides only some of the test rules, and the review of a
   change reads only the changed tests. Each of its findings must be fixed or accepted with a reason.
2. Choose the version: `YYYY-0M` for the first release of a month, then `YYYY-0M_rev1`, `YYYY-0M_rev2`, and so
   on.
3. Set the version in `gradle.properties`, `plugins/code-slop/.claude-plugin/plugin.json`,
   `.claude-plugin/marketplace.json`, the `metadata.version` of each `SKILL.md`, and the pin example of `README.md`.
   Rename `## [Unreleased]` in `CHANGELOG.md` to `## [<version>] - <date>` above a new empty `## [Unreleased]`.
   `VersionTest` fails while one of these places or the newest version heading of `CHANGELOG.md` differs from
   `gradle.properties`.
4. Commit these files as `chore(release): <version>`. This commit is the release commit. Ask the maintainer before
   this commit, the tag, and the push ([AGENTS.md](../AGENTS.md)).
5. Build the jars of the release commit locally and keep their checksums:

   ```shell
   gradle clean copyReleaseJars
   shasum -a 256 build/release/<version>/*.jar
   ```

6. Tag the release commit and push `main` and the tag:

   ```shell
   git tag -m <version> <version>
   git push origin main <version>
   ```

   The workflow `.github/workflows/publish-release.yml` checks that the tag equals the version in `gradle.properties`
   and runs `gradle build` with strict dependency verification and the Qodana scan of the tagged commit. When both pass,
   it attests the build provenance of the two jars and creates the release with the jars, their `.sha256` files, and the
   section of the version in `CHANGELOG.md` as the release notes. It fails when the version already has a release.
7. Compare the `.sha256` files of the release with the checksums of step 5, and check the provenance of each jar with
   `gh attestation verify <jar> --repo se-uhd/code-slop-skill`. The archives are reproducible (fixed order and
   timestamps of the entries), so a build of the release commit with the tool versions of `mise.toml` gives the same
   bytes. A difference means that the build depends on the machine. Keep the release, find the cause, and publish the
   fix as the next revision of the version (step 2).
8. In the `mise.toml` of this repository, set the pin of `http:code-slop-cli` to the new version and to the checksum of
   `code-slop-cli`, so that the Git hook `.githooks/pre-push` checks the next pushes with the new release
   ([ADR 009](adr/009-adversarial-review-before-a-push.md)). The hook runs the push check of the pinned release, so in
   the same commit, call that check in the hook by its name in the new release, such as `check-push`.

   The push of this commit needs a review, because a change to a Git hook is never exempt. Where the remote `main`
   pins 2026-12_rev5 or an earlier release, the push check of the new release runs the jar of that release, which lacks
   the command `check-push`, prints its usage, and refuses the push. The maintainer then takes the path of step 7 of
   [Update a consumer](#update-a-consumer), with the range `origin/main..HEAD`.

   The hook is hand-written and never runs the jar of the checkout. It stops a push while
   `plugins/code-slop/hooks/run-code-slop.sh` differs from HEAD, since that wrapper script is the one that the hook
   runs. The hook reads the pins in the commits that the push check reads (`RemoteCommits`): the commit of the ref and
   the default branch on the remote, and the worktree only for the first push to a remote without refs. When the clone
   lacks one of these commits, the hook stops the push with a note to fetch, as the push check does, so a change in the
   worktree cannot let such a push through. When none of these commits pins a release, the push goes unchecked with a
   note that names the `mise.toml` without a pin: the one of the worktree for the first push to a remote without refs,
   and otherwise the one of each remote commit that the hook read, by its short ID. Otherwise, a worktree that pins no
   release stops the push with a note, and for a worktree that pins a release, the hook runs the wrapper script, which
   starts the jar of that release. A missing jar, a jar that does not match its checksum, or a missing Java therefore
   stops the push with the note of the wrapper script. When the latest release that the remote commits pin is not the
   release of the worktree, the push check runs the jar of that release, and it stops the push when that jar is not
   installed ([push-check.md](reviews/push-check.md)). In its notes, the hook prints the URL of the remote without its
   user information, such as a token.

## Update a consumer

The commit that moves a repository to a new release is its upgrade commit. In each repository that uses code-slop:

1. Set the version of `http:code-slop-cli` in `mise.toml` to the new version, and its checksum to the checksum of
   `code-slop-cli`.
2. Set the version and the checksum of each jar that the build uses in `gradle/verification-metadata.xml`.
3. From 2026-12_rev5, apply each step of [Upgrade from 2026-12_rev5](consumers/upgrade-from-2026-12_rev5.md), which ends
   at 2026-12_rev7. Then, and from a later release, apply each entry marked "Breaking:" in the sections of
   `CHANGELOG.md` after 2026-12_rev7 or the pinned version. code-slop reads no file, key, rule
   ID, or format of an earlier release, and no message names the successor of an old name ([ADR
   025](adr/025-no-code-for-an-earlier-release.md)). The upgrade commit therefore renames and converts everything by
   hand, in one step, and these commands name what is left:
   - Each command that reads the configuration file fails with exit code 2 and names each key that no reader takes
     with its table, so a run of `code-slop scan-tests` lists the keys that are left.
   - `code-slop scan-tests` names a key of `[rules]` that is no rule ID and a suppression comment with an unknown rule
     ID.
   - Without a file at the path of `[tests] baseline`, `code-slop update-baseline` writes a baseline with the counts of
     the current findings in the rule IDs of this release. Compare them with the old counts.
4. Run `mise install`, then `code-slop install-vendored-copy` (the jar of `mise where http:code-slop-cli`), which
   replaces the copied skills and the copy of the plugin and deletes every other file in their directories. Without
   `--force`, it changes nothing when HEAD lacks the content of such a file
   ([Vendored copy](consumers/install.md#vendored-copy)). Name the folders of the vendored copy in
   `[install] plugin-dir` and `skills-dir`, which have no default, and give `plugin-dir` a folder of its own
   ([Vendored copies](consumers/upgrade-commands-from-2026-12_rev5.md#vendored-copies)).
5. Run `<plugin-dir>/hooks/run-code-slop.sh check-vendored-copy`, which must exit 0. In the hook configurations of the
   repository, call the commands of the new release for the hooks with the arguments that [Commands and configurations
   of the hooks](consumers/upgrade-commands-from-2026-12_rev5.md#commands-and-configurations-of-the-hooks) names
   ([agent-clients.md](consumers/agent-clients.md#call-the-commands-from-an-agentic-coding-tool)).
6. Run `gradle build`, and commit the changed files as one commit. The checks that compare a change with its parent read
   the parent in its old form, so they report the upgrade commit: the baseline check of `check-files` and
   `check-changed-files` and the Git hook `post-commit` (`scan-commit-tests HEAD`) report the converted baseline as
   moved and its rows as raises, and a renamed switch of a rule, such as `[tests.rules.<old ID>]` to
   `[rules.<rule ID>]`, as a loosening. Before the commit, `check-files` and `check-changed-files` also name each key of
   `[tests]`, `[rules]`, and `[suppressions]` of HEAD that no reader takes. The maintainer therefore commits the upgrade
   from a terminal, where no agent hook runs, and `post-commit` only reports. Its findings must name only the
   conversions of step 3. In CI, `check-baseline` fails on this commit for the same reasons, and the maintainer reads
   its output the same way before the merge.
7. With `[review] required = true`, the push of this commit needs a review, because a change to the configuration
   file or to a Git hook is never exempt ([ADR 009](adr/009-adversarial-review-before-a-push.md)). Where the remote
   commit pins 2026-12_rev5 or an earlier release, `check-push` runs the jar of that release, which lacks the command
   `check-push`, prints its usage, and refuses the push. After `write-review-record` recorded the review, the
   maintainer runs `code-slop check-push <remote>/<branch>..HEAD` with the jar of the new release, which checks that a
   record covers the tip that goes out. Only when it exits with 0, the maintainer pushes the commit from a terminal
   with `git push --no-verify`, which the push guard refuses only to an agent
   ([ADR 015](adr/015-refusals-that-protect-the-push-check.md)). From then on, the remote pins the new release, and its
   `check-push` checks each push. The push check ignores a record of an earlier release with a note, so a commit that
   only such a record covers needs a new review before its push. To end these notes, the maintainer moves the records
   of earlier releases out of `<git-common-dir>/code-slop/reviews/` and deletes their refs
   `refs/code-slop/reviews/<id>`, from a terminal, because the push guard refuses this change to an agent.

`scripts/update-consumer.py <repository> <release directory>` sets the checksums of steps 1 and 2 and runs the
install of step 4. The release directory is `build/release` after `gradle copyReleaseJars`, or a folder that holds the
downloaded assets in a subfolder named by the version. For the version that `mise.toml` of the repository pins, the
script sets the checksums in `mise.toml` and `gradle/verification-metadata.xml` to those of the jars in that subfolder.
It then runs `install-vendored-copy` of that jar without `--force`, which names each file that it writes, deletes, or
refuses to change, and `--no-install` skips this run.

## Test a consumer branch before the release

Merge a branch that pins a version of code-slop only after the release with the pinned checksums exists. Until then,
`mise install` fails with `404 Not Found` and exit code 1, although mise installs the other tools and runs the
`postinstall` hook. To test a branch earlier with both mise and Gradle, serve the jars of `gradle copyReleaseJars` in
the layout of a release, and use isolated directories for mise. mise keeps a downloaded jar by its checksum, and it
would later install that jar again without downloading it from GitHub. The settings in
[install.md](consumers/install.md#version-of-code-slop-in-a-repository) resolve the jars from the download URL of the
releases, so for the test, the `settings.gradle.kts` of the consumer must take the URL of its Ivy repository from a
Gradle property, such as `codeSlopReleases`, with the download URL as its default.

```sh
# In code-slop-skill: the jars in build/release/<version>/, served on a local port.
gradle copyReleaseJars
mise exec -- jwebserver -d "$PWD/build/release" -b 127.0.0.1 -p 8767 &

# In the consumer, with the checksums of build/release/<version>/*.jar in mise.toml and verification-metadata.xml.
tmp=$(mktemp -d)
export MISE_DATA_DIR=$tmp/data MISE_CACHE_DIR=$tmp/cache MISE_STATE_DIR=$tmp/state
export MISE_URL_REPLACEMENTS='{"https://github.com/se-uhd/code-slop-skill/releases/download":"http://127.0.0.1:8767"}'
mise install
mise exec -- gradle build -PcodeSlopReleases="file://<path of code-slop-skill>/build/release"
```
