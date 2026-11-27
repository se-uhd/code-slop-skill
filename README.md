# code-slop

Agent Skills and hooks that catch tests which cannot fail when the behavior breaks, tests that fail when only the
implementation changes, and further test smells. The plugin works in Claude Code, Codex, and pi.

The repository holds:

- a catalog of test smells with an ID, a detection class, the languages, and a fix for each entry;
- `code-slop-cli`, a self-contained jar with the hook dispatcher, the deterministic test scanner `scan-tests`, the
  checks of commit messages, Markdown files, and comments, and `vendor`, which copies the skills and hook launchers into
  a repository;
- `code-slop-models`, a library that runs TLC and the Alloy Analyzer and renders PlantUML diagrams;
- the review skills `/code-slop:review-tests` for a whole repository and `/code-slop:review-tests-diff` for a diff.

The project is under construction. The sections below grow with it.

## Build

The build needs only [mise](https://mise.jdx.dev):

```sh
mise install
gradle build
```

## License

MIT, see [LICENSE](LICENSE).
