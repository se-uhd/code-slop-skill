# Repositories that use code-slop

A repository that uses code-slop, such as Coffee Kitty or campus-coffee-consumption, pins one version in its
`mise.toml` and reads that version in `settings.gradle.kts`
([design.md](design.md#version-of-code-slop-in-a-repository)). Its build does not check the vendored copy, and a
local build may verify the release jars leniently. CI should therefore run `vendor --check` with the pinned jar. CI
must also run every Gradle call that resolves a code-slop jar with strict dependency verification and without a
configuration cache entry from a lenient run.

## Check the vendored copy

Add this step after `jdx/mise-action`, in a job in which mise installs `http:code-slop-cli`, that is, a job without
`install_args` or with `http:code-slop-cli` among them:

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

The step fails when:

- a vendored file was edited, deleted, renamed, or added to a vendored directory, or the launcher is not executable;
- Git ignores a vendored file, so that a clone lacks it. `vendor` also notes this when it writes the file;
- the manifest names a path that `vendor` does not manage or that leads out of the repository, or a vendored path is a
  symbolic link;
- the manifest comes from another version of code-slop than the one that `mise.toml` pins, because `vendor` writes its
  version into the first line of the manifest;
- the URL of `http:code-slop-cli` in `mise.toml` names another version than its `version` key, because the jar then
  has another name or prints another version;
- the running jar does not have the version or the checksum that `mise.toml` pins;
- with `[review] required = true`, the `pre-push` hook that `vendor` writes is missing, a repository's own `pre-push`
  does not run the copy `code-slop-pre-push` next to it in one of the listed forms of [review-before-a-push.md,
  "Hooks"](review-before-a-push.md#hooks), or no `[hooks] postinstall` of mise sets `core.hooksPath` to
  `[hook] git-hooks-path` ([design.md](design.md#the-pre-push-hook));
- `.claude/settings.json` or `.codex/hooks.json` does not register the launcher for an event that it needs, or
  registers it for an event that it does not handle. The message holds the snippet to add, and `[vendor]
  registrations` names the agents whose hook files the repository keeps, `["claude", "codex"]` by default.

Gradle reads the version from the same line of `mise.toml`, so the step also ties the library `code-slop-models` to the
vendored copy.

In Coffee Kitty, run the step only in `se-uhd/coffee-kitty`, as the build step already does for `-Pmodels`:

```yaml
        if: github.repository == 'se-uhd/coffee-kitty'
```

The fork of a student then builds as before, even after the student edits a vendored skill (ADR 013).

## Run a check from a script or a Git hook

`vendor` copies the runner `.claude/hooks/code-slop.sh` next to the hook launcher. The runner runs a code-slop command
with Java 17 or later and the jar that the mise configuration of the repository pins, and passes on the exit code. It
reads the pin of `http:code-slop-cli` from the first of `mise.toml`, `.mise.toml`, `mise/config.toml`,
`.mise/config.toml`, `.config/mise.toml`, and `.config/mise/config.toml` that names the tool, as an inline table or as
a separate table `[tools."http:code-slop-cli"]`. It finds the jar and the pinned Java in the data directory of mise, so
a commit from the dialog of an IDE without mise on the `PATH` gets its message checked as well. It finds the repository
from its own directory and not from the `GIT_DIR` that Git sets for a hook in a linked worktree, so a commit or a push
from a linked worktree runs the jar that this worktree pins.

The runner takes the first Java 17 or later in this order: the Java that mise pins, the Java of `mise which java`,
`JAVA_HOME`, and the `java` on the `PATH`. It skips a Java whose `release` file names an older version. When the check
cannot run, the runner prints a note that names the cause and exits 1. The causes are a missing Java 17, a missing jar,
a jar that does not match the pinned checksum, and a machine without `sha256sum` and `shasum`. A Git hook then stops
the commit, and Claude Code, Codex, and the pi extension show the note to the user. CI runs the same check.

Without mise, set `CODE_SLOP_JAR` to the jar or to its directory, and `JAVA_HOME` to a Java 17 or later. For a
directory, the runner starts the jar through a hard link `.code-slop-run-<pid>.jar` next to it and removes the link
after the run, so that a build that replaces the jar does not end a run. Where the runner cannot write the directory or
create the link, it starts the jar by its path, and a build during the run can then give the run the data of the new
jar ([ADR 020](adr/020-one-jar-per-run.md)). Git should ignore that directory. A script of the repository should keep
its name and usage and delegate to the runner:

```bash
#!/usr/bin/env bash
# scripts/check-commit-message.sh <message file> | --range <a>..<b>, as .githooks/commit-msg and CI call it.
root=$(git rev-parse --show-toplevel)
if [[ ${1:-} == --range && $# -eq 2 ]]; then target=(--range "$2"); else target=(--message-file "$1"); fi
"$root/.claude/hooks/code-slop.sh" check-commit --root "$root" "${target[@]}"
```

The skills and `mutation-run.sh` of the shell sampler run the CLI through the same runner, and `vendor` writes the path
of the runner relative to each copy into them. `vendor` therefore refuses `[vendor] runner = ""`. It also refuses a
`skills` list that names `review-tests-diff` or `adversarial-review-diff` without `review-tests` or
`adversarial-review`, whose files these skills read when they run. In a repository with `[review] required = true`, the
push guard takes a run of the runner with the text that the running version or `vendor` writes, by `sh <runner>` or by
its path, for a call of the CLI with the arguments of the runner ([design.md](design.md#push-guard)). When a line gives
`sh` the path of the runner in a variable, as in `R=.claude/hooks/code-slop.sh; sh "$R" scan-tests`, the guard cannot
read the script, so it asks the user about the line in Claude Code and refuses it in Codex.

mise checks the checksum of a jar only when it installs a version. The runner therefore compares the installed jar with
the checksum in `mise.toml` before each run, and `vendor --check` compares the running jar with the pinned version and
checksum. A stale jar then fails CI with a message that names the command to reinstall it. A checksum never changes
without a new version ([release.md](release.md)).

## Take the avoided words from the glossary

`code-slop.toml` can add a glossary in the format of ai-slop to the configuration, so that the checks refuse the words
in its table of vocabulary to avoid whose scope starts with `Retired` ([checks.md](checks.md)):

```toml
[vocabulary]
glossary = "GLOSSARY.md"
```

The glossary itself may use the words of its table, because it defines them. A word of `[vocabulary.avoid]` that the
table does not list still needs an exemption comment on the line above the table, which covers the table up to the
next blank line:

```markdown
<!-- code-slop: allow no-avoided-words-in-markdown the table lists the words that the repository avoids -->
| Avoid | Use instead | Scope and reason |
```

## Verify the release jars strictly

Gradle checks the release jars against the checksums in `gradle/verification-metadata.xml`. Pass
`--dependency-verification strict` to every Gradle call in CI that resolves a code-slop jar, as campus does for all of
its calls. Coffee Kitty does not set `org.gradle.dependency.verification`, so Gradle verifies strictly by default.

A strict run verifies nothing when it reuses a configuration cache entry from a lenient run, because the entry holds
the resolved classpath and the verification mode is not part of its key. With Gradle 9.9.2, in a project with
`org.gradle.dependency.verification=lenient` and `org.gradle.configuration-cache=true`, a run with a tampered jar only
warns. A following run with `--dependency-verification strict` prints `Configuration cache entry reused.` and exits 0,
and the same run with `--no-configuration-cache` fails. CI is safe as long as each job starts from a fresh checkout and
no cache step restores `.gradle/configuration-cache`, as was the case for both consumers on 2026-11-27. Keep it that
way, and pass `--no-configuration-cache` to a strict call in a workspace that an earlier build used, such as a local
check:

```sh
gradle check --dependency-verification strict --no-configuration-cache
```

When a Gradle task of the repository runs `code-slop-cli` with `JavaExec`, Gradle resolves that jar from the release as
well. Add its checksum next to `code-slop-models` in `gradle/verification-metadata.xml`. The verification metadata of
Coffee Kitty trusts every group except `de.seuhd.codeslop`, so the build fails until the entry exists.

## Turn on the text hooks

Each text hook is off until the `code-slop.toml` of the repository turns it on. The hooks read the configuration that
HEAD held at the last prompt of the user, so a change takes effect in the turn after its commit.
[design.md](design.md#text-hooks) describes each hook.

```toml
[writing]
# Feedback after an edit, and the writing rules for commit messages in check-commit (the commit-msg hook and CI). The
# kind instruction adds the rules for the skills, AGENTS.md, CLAUDE.md, and the rules of .claude/ to check-markdown.
kinds = ["comment", "commit", "doc", "message", "instruction"]

[hook]
# The Stop hook blocks the end of a turn while a file that the turn edited has findings of check-markdown or
# check-comments, under the limit stop-blocks.
stop-texts = true
# Checks a pull request, a merge request, an issue, or a comment before gh, glab, git push -o, or a call of the API of
# GitHub or GitLab posts it.
posts = true
# The tools of MCP servers that post a text, with the input fields that hold it.
post-tools = [{ name = "mcp__chat__post_message", fields = ["text"] }]

[session]
# Refuses the brief of a subagent once, with its findings.
briefs = true
# Makes a subagent rewrite its report while the report has findings.
reports = true
# Adds a note about the findings of the last reply at the next prompt. A finding in a reply never blocks, except for
# the question of deferred-work below.
replies = true
# Applies the rule no-deferred-work to the reports and the replies: before a report goes back or a turn ends, the agent
# answers a question about each passage that names a later time or open work, under the limit stop-blocks (ADR 019).
# It works without reports and replies.
deferred-work = true
```

The required registrations depend on the hooks that are on (`Registrations.needs`). `vendor --check` always requires the
groups `UserPromptSubmit` and `Stop` without `--session`, the `PostToolUse` group of the shell and edit tools, and in
`claude-settings.json` the `PostToolUseFailure` group of the shell tools. In `claude-settings.json`, the groups
`PostToolUse` and `PostToolUseFailure` name `PowerShell` and `Monitor` besides `Bash`, so that a commit through any
shell tool reaches the check of commits. `vendor --check` requires the `PreToolUse` group of the shell tools,
`Bash|PowerShell|Monitor` in `claude-settings.json` and `Bash` in `codex-hooks.json`, only with `posts = true` or
`[review] required = true`. Only with `[review] required = true`, it requires the `PreToolUse` groups of the edit tools
(`Edit|Write|MultiEdit|NotebookEdit` and `apply_patch`) for the push guard, and the groups of `claude-settings.json`
that the witness of a review record needs: `PreToolUse` with `Agent|SendMessage|SubagentHandback`, `PostToolUse` with
`Agent`, and `SubagentStop`. Every group that registers the launcher must run a command that the template uses for its
event and mode. Before a shell command or an edit tool, that command asks the user, or refuses the call in Codex, when
the checked-out branch lacks the launcher and the push guard ran in the repository. In the other groups, it exits 0
without output when the branch lacks the launcher, so that the client does not show a hook error on a branch from before
code-slop. `vendor --check` names each group with another command together with the group of the template, so a
repository that registered `"$CLAUDE_PROJECT_DIR"/.claude/hooks/code-slop-hook.sh` must replace it with the command of
the template. `vendor --check` requires the Codex handlers with `--session` only when `[session]` turns a hook on.
Claude Code runs the `[session]` hooks from the plugin, so a repository with the plugin adds nothing to
`.claude/settings.json` for them.

A repository that does not install the plugin, such as code-slop itself, must add the groups of
`plugins/code-slop/hooks/hooks.json` with its launcher and `--session` for the hooks that it turns on:
`UserPromptSubmit` for each hook, `Stop` for `replies` and `deferred-work`, and `PreToolUse` with the matcher
`Agent|SendMessage` for `briefs` and `SubagentHandback` for `reports` and `deferred-work`. `vendor --check` accepts
these groups next to those of `claude-settings.json` and does not compare their commands. `.claude/settings.json` of
code-slop runs `f="$CLAUDE_PROJECT_DIR/.claude/hooks/code-slop-hook.sh"; [ -f "$f" ] || exit 0; exec sh "$f" --session`
in them, which exits 0 without output on a branch without the launcher. Each tool of `post-tools` also needs a
`PreToolUse` group with a matcher for the tool, such as `"matcher": "mcp__chat__post_message"`, in
`.claude/settings.json` and `.codex/hooks.json`, and `vendor --check` fails without it. In pi, `name` matches the name
under which the extension of the MCP server registers the tool.

Coffee Kitty sets none of `stop-texts`, `posts`, and `[session]`, and keeps its existing commit check, so the agent of
a student gets feedback after an edit and nothing new blocks it (K1 of the architecture).

## Change the version

[release.md](release.md#update-a-consumer) lists the steps, which must go into one commit. A release built from a
later commit has other checksums, so each consumer must pin and vendor again. `scripts/update-consumer.py <repository>
<release directory>` sets the checksums in `mise.toml` and `gradle/verification-metadata.xml` to those of the jars in
the directory, such as `build/release` of `gradle localRelease` or the downloaded assets, and runs `vendor` of that
jar. `vendor` names each file that it writes or deletes, refuses to replace a copy that someone edited, and replaces a
file that it did not write only with `--force`. It also notes each hook registration that `.claude/settings.json` or
`.codex/hooks.json` lacks, with the snippet that `vendor --check` reports.

## Test a consumer branch before the release

Merge a branch that pins a version of code-slop only after the release with the pinned checksums exists. Until then,
`mise install` fails with `404 Not Found` and exit code 1, although mise installs the other tools and runs the
`postinstall` hook. To test a branch earlier with both mise and Gradle, serve the jars of `gradle localRelease` in the
layout of a release, and use isolated directories for mise. mise keeps a downloaded jar by its checksum, and it would
later install that jar again without downloading it from GitHub.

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

Measured on 2026-11-29 on the branch `code-slop` of Coffee Kitty (`d811316`) in a fresh clone, with empty directories
for mise and Gradle and the release jars served from a local mirror:

- `mise install` installs three more tools without a warning: `http:code-slop-cli@2026-11`, a jar of 4.3 MB, and
  actionlint and zizmor, which check the workflows of the repository.
- `gradle build` without `-Pmodels` runs 150 tasks where `main` runs 179 (`gradle build --dry-run`). The subproject
  `detekt-rules` and the tests of `build-logic` are gone, because code-slop provides them, and `scanTests` is new. The
  number of tests drops from 366 to 345, by the 21 tests of `detekt-rules`, and the coverage stays at 783 of 806 lines
  and 195 of 238 branches.
- Claude Code offers the new skill `/domain-model` and the general version of `/statechart`, and asks for nothing.
- The fork of a student builds as before when the step above runs only in `se-uhd/coffee-kitty`.
