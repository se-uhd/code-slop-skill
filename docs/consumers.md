# CI of a repository that uses code-slop

A repository that uses code-slop, such as Coffee Kitty or campus-coffee-consumption, pins one version in its
`mise.toml` and reads that version in `settings.gradle.kts`
([design.md](design.md#version-of-code-slop-in-a-repository)). Its build does not check the vendored copy, and a
local build may verify the jars of the release leniently. CI should therefore run `vendor --check` with the pinned jar,
and it must run every Gradle call that resolves a jar of code-slop with strict dependency verification and without a
configuration cache entry of a lenient run.

## Check the vendored copy

Add this step after `jdx/mise-action`, in a job in which mise installs every tool of `mise.toml`, that is, a job
without `install_args` or with `http:code-slop-cli` among them:

```yaml
      # The skills, catalogs, and launchers of code-slop in .claude/ are the copy that code-slop vendor wrote with the
      # version that mise.toml pins (docs/consumers.md of se-uhd/code-slop-skill).
      - name: Check the vendored copy of code-slop
        run: |
          version=$(mise current http:code-slop-cli)
          jar="$(mise where http:code-slop-cli)/code-slop-cli-$version.jar"
          [ "$(java -jar "$jar" --version)" = "code-slop $version" ] || { echo "::error::$jar is not $version"; exit 1; }
          java -jar "$jar" vendor --check
```

The step fails in these cases:

- a vendored file was edited, deleted, renamed, or added to a vendored directory, or the launcher is not executable;
- Git ignores a vendored file, so that a clone lacks it, which `vendor` also notes when it writes the file;
- the manifest names a path that `vendor` does not manage or that leads out of the repository, or a vendored path is a
  symbolic link;
- the manifest comes from another version of code-slop than the one that `mise.toml` pins, because `vendor` writes its
  version into the first line of the manifest;
- the URL of `http:code-slop-cli` in `mise.toml` names another version than its `version` key, because the jar then
  has another name or prints another version;
- the jar that runs is not the version or the checksum that `mise.toml` pins;
- with `[review] required = true`, the hook `pre-push` of `vendor` is missing, an own `pre-push` does not run the copy
  `code-slop-pre-push` next to it as a command, or no `[hooks] postinstall` of mise sets `core.hooksPath` to
  `[hook] git-hooks-path` ([design.md](design.md#hook-of-git));
- `.claude/settings.json` or `.codex/hooks.json` lacks a registration of the launcher for an event that it needs, or
  registers it for an event that it does not handle. The message holds the snippet to add, and `[vendor]
  registrations` names the agents whose files the repository keeps, `["claude", "codex"]` by default.

Gradle reads the version from the same line of `mise.toml`, so the step also ties the library `code-slop-models` to the
vendored copy.

In Coffee Kitty, run the step only in `se-uhd/coffee-kitty`, as the build step already does for `-Pmodels`:

```yaml
        if: github.repository == 'se-uhd/coffee-kitty'
```

The fork of a student then builds as before, also after the student edits a vendored skill (ADR 013).

## Run a check from a script or a Git hook

`vendor` copies the runner `.claude/hooks/code-slop.sh` next to the hook launcher. It runs a command of code-slop with
Java 17 or later and the jar that the mise configuration of the repository pins, and passes the exit code on. The
runner reads the pin of `http:code-slop-cli` from the first of `mise.toml`, `.mise.toml`, `mise/config.toml`,
`.mise/config.toml`, `.config/mise.toml`, and `.config/mise/config.toml` that names the tool, as an inline table or as
a table `[tools."http:code-slop-cli"]` of its own. It finds the jar and the pinned Java in the data directory of mise,
so a commit from the dialog of an IDE without mise on the `PATH` checks its message as well. It finds the repository
from its own directory without the `GIT_DIR` that Git sets for a hook in a linked worktree, so a commit or a push from
a linked worktree runs the jar that this worktree pins.

The runner takes the first Java of version 17 or later: the Java that mise pins, then the Java of `mise which java`,
then `JAVA_HOME`, then the `java` of the `PATH`. It skips a Java that the file `release` of its home names as older.
When the check cannot run, the runner prints a note that names the cause and exits 1. The causes are a missing Java 17,
a missing jar, a jar that differs from the checksum of the pin, and a machine without `sha256sum` and `shasum`. A Git
hook then stops the commit, and Claude Code, Codex, and the pi extension show the note to the user. CI runs the same
check. Without mise, set `CODE_SLOP_JAR` to the jar or to the directory that holds it, and `JAVA_HOME` to a Java 17 or
later. A script of the repository should keep its name and usage and delegate to the runner:

```bash
#!/usr/bin/env bash
# scripts/check-commit-message.sh <message file> | --range <a>..<b>, as .githooks/commit-msg and CI call it.
root=$(git rev-parse --show-toplevel)
if [[ ${1:-} == --range && $# -eq 2 ]]; then target=(--range "$2"); else target=(--message-file "$1"); fi
"$root/.claude/hooks/code-slop.sh" check-commit --root "$root" "${target[@]}"
```

mise checks the checksum of a jar only when it installs a version. The runner compares the installed jar with the
checksum in `mise.toml` before each run, and `vendor --check` compares the jar that runs with the version and the
checksum of the pin, so a stale jar fails CI with the command that reinstalls it. A checksum never changes without a
new version ([release.md](release.md)).

## Take the avoided words from the glossary

A glossary in the format of ai-slop can join the configuration in `code-slop.toml`, so that the checks refuse the
words of its table of vocabulary to avoid whose scope starts with `Retired` ([checks.md](checks.md)):

```toml
[vocabulary]
glossary = "GLOSSARY.md"
```

The table itself quotes these words, so `no-avoided-words-in-markdown` refuses its rows as well. Put an exemption
comment on the line above the table, which covers the table up to the next blank line:

```markdown
<!-- code-slop: allow no-avoided-words-in-markdown the table lists the words that the repository avoids -->
| Avoid | Use instead | Scope and reason |
```

## Verify the jars of the release strictly

Gradle checks the jars of the release against the checksums in `gradle/verification-metadata.xml`. Pass
`--dependency-verification strict` to every Gradle call in CI that resolves a jar of code-slop, as campus does for all
of its calls. Coffee Kitty sets no `org.gradle.dependency.verification`, so Gradle verifies strictly by default.

A strict run verifies nothing when it reuses a configuration cache entry of a lenient run, because the entry holds the
resolved classpath and the verification mode is not part of its key. With Gradle 9.9.2, in a project with
`org.gradle.dependency.verification=lenient` and `org.gradle.configuration-cache=true`, a run with a tampered jar only
warns, a following run with `--dependency-verification strict` prints `Configuration cache entry reused.` and exits 0,
and the same run with `--no-configuration-cache` fails. CI is safe as long as each job starts from a fresh checkout and
no cache step restores `.gradle/configuration-cache`, which holds for both consumers on 2026-11-27. Keep it that way,
and pass `--no-configuration-cache` to a strict call in a workspace that an earlier build used, such as a local check:

```sh
gradle check --dependency-verification strict --no-configuration-cache
```

Once a Gradle task of the repository runs `code-slop-cli` with `JavaExec`, Gradle resolves it from the release as well.
Add its checksum next to `code-slop-models` in `gradle/verification-metadata.xml`. The file of Coffee Kitty trusts every
group except `de.seuhd.codeslop`, so the build fails until the entry exists.

## Switch on the hooks of the texts

Each hook of the texts is off until `code-slop.toml` of the repository switches it on, and the hooks read the
configuration that HEAD held at the last prompt of the user, so a switch takes effect in the turn after its commit.
[design.md](design.md#hooks-of-the-texts) describes the parts.

```toml
[writing]
# Feedback after an edit, and the writing rules of commit messages in check-commit (the commit-msg hook and CI). The
# kind instruction adds the rules of the skills, AGENTS.md, CLAUDE.md, and the rules of .claude/ to check-markdown.
kinds = ["comment", "commit", "doc", "message", "instruction"]

[hook]
# The Stop hook blocks the end of a turn while a file that the turn edited has findings of check-markdown or
# check-comments, under the limit stop-blocks.
stop-texts = true
# A pull request, a merge request, an issue, or a comment that gh, glab, git push -o, or a call of the API of GitHub
# or GitLab is about to post.
posts = true
# The tools of MCP servers that post a text, with the input fields that hold it.
post-tools = [{ name = "mcp__chat__post_message", fields = ["text"] }]

[session]
# The brief of a subagent, refused once with its findings.
briefs = true
# The report of a subagent, which it rewrites while it has findings.
reports = true
# A note about the findings in the last reply, at the next prompt. No finding in a reply blocks, apart from the
# question of deferred-work below.
replies = true
# The rule no-deferred-work in the reports and the replies: before a report goes back or a turn ends, the agent answers
# a question about each passage that names a later time or open work, under the limit stop-blocks (ADR 019). It works
# without reports and replies.
deferred-work = true
```

The registrations follow the parts. `vendor --check` needs the group `Bash` of `PreToolUse` of `claude-settings.json`
and `codex-hooks.json` only with `posts = true` or `[review] required = true`, the groups of the edit tools of
`PreToolUse` (`Edit|Write|MultiEdit` and `apply_patch`) only with `[review] required = true`, for the guard of a push,
and the handlers of Codex with `--session` only when `[session]` switches a part on. Claude Code runs the parts of
`[session]` from the hooks of the plugin, so a repository with the plugin adds nothing to `.claude/settings.json` for
them. A repository that does not install the plugin, such as code-slop itself, must add the groups of
`plugins/code-slop/hooks/hooks.json` with its launcher and `--session` for the parts that it switches on:
`UserPromptSubmit` for each part, `Stop` for `replies` and `deferred-work`, and `PreToolUse` with the matcher
`Agent|SendMessage` for `briefs` and `SubagentHandback` for `reports` and `deferred-work`. `vendor --check` accepts
these groups next to those of `claude-settings.json`. A tool of `post-tools` also needs a `PreToolUse` group with a
matcher for the tool, such as `"matcher": "mcp__chat__post_message"`, in `.claude/settings.json` and
`.codex/hooks.json`, and `vendor --check` fails without it. In pi, `name` matches the name under which the extension of
the MCP server registers the tool.

Coffee Kitty sets none of `stop-texts`, `posts`, and `[session]`, and keeps the commit check that it has, so the agent
of a student gets feedback after an edit and nothing new blocks (K1 of the architecture).

## Change the version

[release.md](release.md#update-of-a-consumer) lists the steps, which must go into one commit. A release that comes
from a later commit changes the checksums, so each consumer must pin and vendor again. `scripts/update-consumer.py
<repository> <release directory>` sets the checksums of `mise.toml` and `gradle/verification-metadata.xml` to the
jars of the directory, such as `build/release` of `gradle localRelease` or the downloaded assets, and runs `vendor` of
that jar. `vendor` names each file that it writes or deletes, refuses to replace a copy that someone edited, and
replaces a file that it did not write only with `--force`.

## Test a consumer branch before the release

Merge a branch that pins a version of code-slop only after the release with the pinned checksums exists. Until then,
`mise install` fails with `404 Not Found` and exit 1, although mise installs the other tools and runs the `postinstall`
hook. To test a branch earlier with mise as well as with Gradle, serve the jars of `gradle localRelease` in the layout
of a release, and use isolated directories for mise, because mise keeps a downloaded jar by its checksum and would
install it again later without downloading it from GitHub.

```sh
# In code-slop-skill: the jars in build/release/<version>/, served on a local port.
gradle localRelease
mise exec -- jwebserver -d "$PWD/build/release" -b 127.0.0.1 -p 8767 &

# In the consumer, with the checksums of build/release/<version>/*.jar in mise.toml and verification-metadata.xml.
tmp=$(mktemp -d)
export MISE_DATA_DIR=$tmp/data MISE_CACHE_DIR=$tmp/cache MISE_STATE_DIR=$tmp/state
export MISE_URL_REPLACEMENTS='{"https://github.com/se-uhd/code-slop-skill/releases/download":"http://127.0.0.1:8767"}'
mise install
mise exec -- gradle build -Pmodels -PcodeSlopReleases="file://<path of code-slop-skill>/build/release"
```

## Effect on the students of Coffee Kitty

Measured on 2026-11-29 on the branch `code-slop` of Coffee Kitty (`d811316`) from a fresh clone, with empty directories
for mise and Gradle and the jars of the release served from a local mirror:

- `mise install` installs three more tools and prints no warning: `http:code-slop-cli@2026-11`, a jar of 4.3 MB, and
  actionlint and zizmor, which check the workflows of the repository.
- `gradle build` without `-Pmodels` runs 150 tasks where `main` runs 179 (`gradle build --dry-run`). The subproject
  `detekt-rules` and the tests of `build-logic` are gone, because code-slop provides them, and `scanTests` is new. The
  tests drop from 366 to 345, the 21 tests of `detekt-rules`, and the coverage stays at 783 of 806 lines and 195 of
  238 branches.
- Claude Code offers the new skill `/domain-model` and the general version of `/statechart`, and asks for nothing.
- The fork of a student builds as before when the step above runs only in `se-uhd/coffee-kitty`.
