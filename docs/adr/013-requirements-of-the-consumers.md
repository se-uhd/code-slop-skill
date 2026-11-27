# Which requirements do the repositories that use code-slop set?

## Decision Metadata

### Status

Accepted

### Date

2026-11-27

### Involved

* Sebastian Baltes (decision)
* Claude Code (analysis)

## Context

code-slop replaces the hooks and the checks of coffee-kitty, campus-coffee-consumption, mattermost-plugins, and pi-mail
(ADR 001). The plan of the repository stated their requirements as K1 to K5, outside of the repository, and the design
pointed to the plan. A requirement that the code has to keep belongs in the repository, next to the decisions that
follow from it.

## Considered Options

* Keep the requirements in the plan, and point to it from the design.
* Record the requirements in a decision record, which the design and the other records cite.

## Decision(s)

The second option. Every change of code-slop keeps these requirements:

* The students of Coffee Kitty notice nothing. Their setup stays mise, with Java 25, Gradle 9.9, and TLC, and Docker.
  They install no plugin and no marketplace, no prompt asks them to install anything, and the fork of a student still
  builds after the student edits a vendored skill.
* Every tool is pinned through mise: Java, Gradle, and each jar through the `http:` backend with a SHA-256 checksum, as
  `mise.toml` of coffee-kitty pins `tla2tools`.
* Each check and the hook dispatcher have one implementation, the jar of ADR 001, and no repository keeps a copy of its
  own.
* The three clients Claude Code, Codex, and pi run the same hooks and skills, in the layout of ai-slop-skill: the
  manifests of the plugin and the marketplace, `package.json` with the skills of pi, `.codex/`, and `.pi/extensions/`.
* A repository registers the hooks in its own configuration, such as `.claude/settings.json` and `.codex/hooks.json`,
  and no global configuration of an agent registers them, so a repository without code-slop is unaffected.

The date by which Coffee Kitty switched to code-slop was a constraint of the plan, not of the code, and this record
leaves it out.

## Consequences

* `docs/design.md` and `docs/consumers.md` cite this record instead of the plan.
* A change that a consumer would notice, such as a new runtime or a hook outside the repository, needs a new record
  that supersedes this one.
