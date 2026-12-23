#!/usr/bin/env bash
# Fails when an action in a workflow is not pinned to a full commit SHA, with its release in a trailing `# vX.Y.Z`
# comment, except a reusable workflow of this repository (ADR 002). The SHA must be the commit of that tag in the
# repository of the action. If GitHub cannot be reached, the comparison is skipped locally and fails in CI. It prints
# GitHub Actions error annotations.
set -euo pipefail
cd "$(dirname "$0")/.."

fail() {
    echo "::error::$*" >&2
    exit 1
}

unreachable() {
    [ -z "${CI:-}" ] || fail "the check did not run, because the script could not fetch $1"
    echo "::warning::the check did not run, because the script could not fetch $1"
}

# A reusable workflow of this repository (uses: ./.github/workflows/...) comes from the same commit and needs no pin.
unpinned=$(grep -En '^[[:space:]]*(- )?uses:' .github/workflows/*.yml | grep -Ev 'uses: *[^@[:space:]]+@[0-9a-f]{40} # v[0-9][0-9.]*$' |
    grep -Ev 'uses: *\./\.github/workflows/' || true)
[ -z "$unpinned" ] || fail "actions not pinned as '@<full commit SHA> # vX.Y.Z': $(printf '%s' "$unpinned" | tr '\n' ' ')"
# GitHub also resolves a commit of a fork under the name of the repository, so a SHA counts only when the release tag
# points to it. For an annotated tag, the line for `<tag>^{}` holds the commit.
pins=$(grep -Eh '^[[:space:]]*(- )?uses:' .github/workflows/*.yml |
    sed -n 's|.*uses: *\([^@[:space:]]*\)@\([0-9a-f]\{40\}\) # \(v[0-9][0-9.]*\)$|\1 \2 \3|p' | sort -u)
checked=0
while read -r action sha version; do
    [ -n "$action" ] || continue
    repository=$(printf '%s' "$action" | cut -d/ -f1,2)
    if ! tags=$(git ls-remote --tags "https://github.com/$repository" "refs/tags/$version" "refs/tags/$version^{}" 2>/dev/null); then
        unreachable "the tags of $repository"
        continue
    fi
    commit=$(printf '%s\n' "$tags" | awk '$2 ~ /\^\{\}$/ { peeled = $1 } { plain = $1 } END { print (peeled != "" ? peeled : plain) }')
    [ -n "$commit" ] || fail "$repository has no tag $version, which the pin $action@$sha names"
    [ "$commit" = "$sha" ] || fail "$action@$sha is not the commit of $version, which is $commit"
    checked=$((checked + 1))
done <<< "$pins"
echo "Every action is pinned to a commit, and $checked commit pins match the tags of their releases."
