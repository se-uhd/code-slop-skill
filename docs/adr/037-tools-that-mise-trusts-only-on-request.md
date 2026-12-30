# Where does a plugin repository pin a tool with a URL?

## Decision Metadata

### Status

Accepted

### Date

2026-12-30

### Involved

* Sebastian Baltes (decision to fix the updates of the plugins)
* Claude Opus 5.6 (choice of the folder, implementation)

## Context

A repository pins the jar of code-slop with mise, as a tool with a URL and a checksum. mise refuses a file with such a
tool, a hook, or a variable until someone runs `mise trust` or `mise install` there. Where the `git` on the `PATH` is a
shim of mise, each Git call in the folder of the file then fails.

Claude Code and pi keep a clone of a plugin repository and call Git in it for each update. Nobody runs one of these
commands in such a clone. On 2026-12-30, with mise 2026.12.16 and a shim for Git, Claude Code could not add
code-slop-skill as a marketplace. In a trial with ai-slop-skill, a `mise.toml` with the pin at the root stopped each
update by Claude Code, and each update by pi after the first one. Without this file, or with the Git of the system, each
update passed.

## Considered Options

* Keep the pin in the `mise.toml` at the root, and ask each user of the plugin to run `mise trust` in the clone.
* Pin only the version at the root, which needs no trust, without the URL and the checksum.
* Ignore the file in Git, so that each contributor creates it from a template.
* Pin the tool in `.config/code-slop/mise.toml`, which mise reads only when it runs in that folder or below it.

## Decision(s)

The last option, for a repository that is a plugin of Claude Code or a package of pi. Any other repository can pin the
tool in the `mise.toml` at its root, because each of its clones belongs to someone who runs `mise install` there.

* With the first option, an update fails before its user knows of the file, and the folder of the clone is an internal
  detail of Claude Code and pi.
* With the second option, mise has no address to download the jar from, and nothing compares the jar with a checksum.
* With the third option, a pull does not move the pin, so a contributor keeps an old release of code-slop unnoticed.

code-slop-skill keeps its tools with a plain version, such as Java and Gradle, in the `mise.toml` at the root, so that
they work in each folder of the repository. The tools with a URL and the `postinstall` hook are in the other file.

## Consequences

* `mise -C .config/code-slop install` installs the tools of both files, because mise also reads the files of the parent
  folders. `mise install` at the root installs only the tools with a plain version.
* The wrapper script, the push check, and `scripts/update-consumer.py` read the pin in both places.
* The wrapper script finds the root of the repository by its `.git` and not with Git, so that it does not name the wrong
  folder when Git fails.
* No variable of mise sets `CODE_SLOP_JAR` in a checkout of code-slop-skill. The hook at the start of a session sets it
  for Claude Code, and in another program, a skill runs the pinned release until someone sets it.
