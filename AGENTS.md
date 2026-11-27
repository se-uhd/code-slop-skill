# AGENTS.md

Maintainer guidance for code-slop. The plugin catches tests that cannot fail and tests coupled to implementation
details, and it runs the checks of commit messages, Markdown files, and comments for the repositories that use it.

## Build

- `mise install` installs Java and Gradle and enables the Git hooks of `.githooks/`.
- `gradle build` compiles, tests, and checks every subproject. `gradle :cli:jar` writes the self-contained jar
  `cli/build/libs/code-slop-cli-<version>.jar`.
- The subprojects are `cli` (the hook dispatcher, the checks, the test scanner, and `vendor`) and `models` (the TLC
  and Alloy runners and the PlantUML rendering).

## Conventions

- Commit messages follow Conventional Commits. Every commit of an agent ends with the `Co-Authored-By:` trailer.
- The writing rules of the general layer of ai-slop apply to all prose, code comments, and commit messages.
- Markdown lines have at most 120 characters.
- Every check, every rule of the test scanner, and the dispatcher have tests, and the hook tests use events of Claude
  Code, Codex, and pi as fixtures. The tests themselves pass the test scanner.
- The changelog lists every change under `[Unreleased]` until a release.
- `docs/design.md` records the design decisions and the interface between the dispatcher and the checks.
