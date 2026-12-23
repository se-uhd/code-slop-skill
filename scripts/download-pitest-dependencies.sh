#!/usr/bin/env bash
# Downloads the dependencies that the Gradle runs of scripts/run-pitest-job.sh read, without running PIT, and packs the
# Gradle dependency cache into an archive (ADR 007):
#
#   scripts/download-pitest-dependencies.sh <archive>
#
# One job of a CI run of .github/workflows/run-pitest.yml does this for the PIT jobs of the run. These jobs read the
# archive that PITEST_DEPENDENCIES names and run Gradle offline, so that they send no requests to Maven Central.
# PITEST_GRADLE_ARGS holds extra arguments for Gradle. When CI is set, Gradle verifies the dependencies strictly (ADR
# 002).
set -euo pipefail
# Arrays expand as ${name[@]+"${name[@]}"}, because the bash 3.2 of macOS treats an empty array as unset.

archive=$1
read -r -a gradleArgs <<< "${PITEST_GRADLE_ARGS:-}"
[ -z "${CI:-}" ] || gradleArgs+=(--dependency-verification strict)

# The classes that the PIT tasks of scripts/run-pitest-job.sh compile, and the classpaths of the PIT tasks
buildTasks=(testClasses downloadPitestDependencies)
gradle "${buildTasks[@]}" ${gradleArgs[@]+"${gradleArgs[@]}"}
# After this build, an offline build fails to verify the signatures of some POM and module files, and an online
# build requests about 200 signature files again. A second build, in a new daemon and with a new project cache,
# stores the responses in the dependency cache.
projectCache=$(mktemp -d)
gradle --no-daemon --project-cache-dir "$projectCache" "${buildTasks[@]}" ${gradleArgs[@]+"${gradleArgs[@]}"}
rm -rf "$projectCache"
mkdir -p "$(dirname "$archive")"
# According to the Gradle documentation on the read-only dependency cache, a copy of the cache leaves out the lock
# files and gc.properties.
caches=${GRADLE_USER_HOME:-$HOME/.gradle}/caches
tar -C "$caches" --exclude='*.lock' --exclude=gc.properties -cf "$archive" modules-2
