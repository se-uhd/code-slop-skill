#!/usr/bin/env bash
# Finds the report of PIT in the cache of GitHub Actions for .github/workflows/pitest.yml (ADR 011). A run restores a
# cache of its own ref first, then one of the base branch of a pull request, then one of the default branch. A pull
# request can write caches of its own merge ref. A report counts only when every cache of its key belongs to main.
#
#   scripts/pit-cache.sh newest <prefix>    prints the key of the newest cache of main that starts with <prefix>,
#                                           unless a cache of another ref has the same key. The job find of
#                                           pitest.yml calls it once for all shards of a group (ADR 011).
#   scripts/pit-cache.sh only-main <key>    fails when a cache of another ref than main has the key <key>.
#
# GH_TOKEN needs the permission `actions: read`, GITHUB_REPOSITORY names the repository, and MAIN_REF the branch
# (default refs/heads/main). When GitHub does not answer, the script prints no key or fails.
set -euo pipefail

main=${MAIN_REF:-refs/heads/main}

# The caches whose key starts with $1, one per line: the ref, the key, and the time of creation, separated by tabs.
caches() {
    gh api --paginate -X GET "repos/$GITHUB_REPOSITORY/actions/caches" -f key="$1" -f per_page=100 \
        --jq '.actions_caches[] | [.ref, .key, .created_at] | @tsv'
}

# Reads the caches on stdin and fails when one of another ref has the key $1.
only_main() {
    awk -F '\t' -v key="$1" -v main="$main" '$2 == key && $1 != main { found = 1 } END { exit found }'
}

case "${1:-}" in
    newest)
        list=$(caches "$2")
        key=$(awk -F '\t' -v main="$main" '$1 == main { print $3 "\t" $2 }' <<< "$list" | sort -r | head -n 1 | cut -f 2)
        if [ -n "$key" ] && only_main "$key" <<< "$list"; then
            echo "$key"
        fi
        ;;
    only-main)
        caches "$2" | only_main "$2"
        ;;
    *)
        echo "pit-cache.sh: newest <prefix> or only-main <key>" >&2
        exit 64
        ;;
esac
