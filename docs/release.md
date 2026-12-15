# Release

A release publishes the jars `code-slop-cli`, `code-slop-detekt`, and `code-slop-models` as the assets of a GitHub
release, each with a file of its SHA-256 checksum and an attestation of its build provenance. A consumer pins the
version once in `mise.toml`, and the checksums in `mise.toml` and `gradle/verification-metadata.xml`
([design.md](design.md#version-of-code-slop-in-a-repository)).

The repository uses immutable releases: A published release, its tag, and its assets never change. Never delete or
re-publish a release. When a release has a wrong asset, publish a successor with the next suffix, such as
`2026-11_rev2`.

## Steps

1. On an up-to-date `main` with a clean working tree, run `gradle build`, which has to pass. The newest weekly run of
   `pitest.yml` on `main` has to have passed, and each pull request since then has passed `scripts/pit-lines.sh` or
   listed with its table the equivalent mutants that keep it below 90% (ADR 021).
2. Choose the version: `YYYY-MM` for the first release of a month, then `YYYY-MM_rev1`, `YYYY-MM_rev2`, and so on.
3. Set the version in `gradle.properties`, `plugins/code-slop/.claude-plugin/plugin.json`,
   `.claude-plugin/marketplace.json`, the `metadata.version` of each `SKILL.md`, and the pin example of `README.md`.
   Rename `## [Unreleased]` in `CHANGELOG.md` to `## [<version>] - <date>` above a new empty `## [Unreleased]`.
   `VersionTest` fails while one of these places or the newest version heading of `CHANGELOG.md` differs from
   `gradle.properties`.
4. Commit these files as `chore(release): <version>`. This commit is the release commit. Ask the maintainer before
   this commit, the tag, and the push (AGENTS.md).
5. Build the jars of the release commit locally and keep their checksums:

   ```shell
   gradle clean localRelease
   shasum -a 256 build/release/<version>/*.jar
   ```

6. Tag the release commit and push `main` and the tag:

   ```shell
   git tag <version>
   git push origin main <version>
   ```

   The workflow `.github/workflows/release.yml` checks that the tag equals the version in `gradle.properties` and runs
   `gradle build` with strict dependency verification. It then attests the build provenance of the three jars and
   creates the release with the jars, their `.sha256` files, and the section of the version in `CHANGELOG.md` as the
   release notes. It fails when the version already has a release.
7. Compare the `.sha256` files of the release with the checksums of step 5, and check the provenance of each jar with
   `gh attestation verify <jar> --repo se-uhd/code-slop-skill`. The archives are reproducible (fixed order and
   timestamps of the entries), so a build of the release commit with the tool versions of `mise.toml` gives the same
   bytes. A difference means that the build depends on the machine. Keep the release, find the cause, and publish the
   fix as the next revision of the version (step 2).
8. In the `mise.toml` of this repository, set the pin of `http:code-slop-cli` to the new version and to the checksum of
   `code-slop-cli`, so that the Git hook `.githooks/pre-push` checks the next pushes with the new release (ADR 016).

## Update a consumer

In each repository that uses code-slop:

1. Set the version of `http:code-slop-cli` in `mise.toml` to the new version, and its checksum to the checksum of
   `code-slop-cli`.
2. Set the version and the checksum of each jar that the build uses in `gradle/verification-metadata.xml`.
3. Run `mise install`, then `code-slop vendor` (the jar of `mise where http:code-slop-cli`), which replaces the copied
   skills, hooks, and catalogs and fails when someone edited a copy.
4. Add the hook registrations that `vendor` prints as notes to `.claude/settings.json` and `.codex/hooks.json`, then
   run `code-slop vendor --check`, which must exit 0. A new release can need a registration that the files of the
   repository lack, such as a new matcher of a template ([consumers.md](consumers.md#turn-on-the-text-hooks) lists the
   required registrations). Replace a registered group whose command differs from the template, because
   `vendor --check` fails on every command of the launcher that the template does not use for its event and mode.
5. Run `gradle build`, and commit the changed files as one commit. With `[review] required = true`, the push of this
   commit needs a review, because a change to `vendor.tsv` or to a Git hook is never exempt (ADR 016).

To test a build before its release, run `gradle localRelease` in code-slop-skill, set `CODE_SLOP_JAR` to
`build/release/<version>/code-slop-cli-<version>.jar`, and pass
`-PcodeSlopReleases=file:///<path>/code-slop-skill/build/release` to the build of the consumer, with the checksums of
these jars.
