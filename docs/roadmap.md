# Open work after 2026-12_rev9

This list holds the work that the maintainer chose and that no release up to 2026-12_rev9 contains.

## Releases before 2026-12_rev7

The code-slop releases and tags from 2026-11 to 2026-12_rev5 are to be deleted on GitHub. [release.md](release.md)
states that a release is never deleted, so the deletion first needs an ADR that changes this rule. `mise install`
downloads the jar that a repository pins from its GitHub release, so the maintainer deletes a release only when neither
a consumer nor `main` pins it. Each commit of this repository that pins one of these releases, such as the commit of the
tag 2026-12_rev7, whose `mise.toml` pins 2026-12_rev5, then fails in `mise install` with `404 Not Found`. The release
`tla2tools-1.8.0-8650790` holds the copy of TLC that `main` pins, so it stays. Before the deletion, the maintainer
checks the list of the releases and tags. GitHub lets the owner delete an immutable release, but after the deletion, no
new release can use its tag name.

## Consumers

The consumers on 2026-12_rev4 and 2026-12_rev5 have not moved to a later release. Each of them moves directly to the
latest release. An upgrade follows [the upgrade from 2026-12_rev5](consumers/upgrade-from-2026-12_rev5.md) and adds the
ai-slop plugin with its lint hooks, since ai-slop checks the glossary, the writing rules, and the commit messages. A
consumer whose remote pins 2026-12_rev4 or 2026-12_rev5 needs the push path of step 7 of
[Update a consumer](release.md#update-a-consumer) for its upgrade commit. A consumer on 2026-12_rev4 also needs the
changes of the section 2026-12_rev5 of the `CHANGELOG.md` of commit c423c19b.
