# How does a run of the CLI read one jar while a build replaces it?

## Decision Metadata

### Status

Accepted

### Date

2026-12-22

### Involved

* Sebastian Baltes (decision)
* Claude Opus 5.5 (implementation)

## Context

In a checkout of code-slop, `CODE_SLOP_JAR` names the folder `cli/build/libs`, and `gradle :cli:shadowJar` moves a new
jar onto the path of the old one there. The Git hook `post-commit` and the `postinstall` hook of `mise.toml` run this
build, while a hook of an agentic coding tool or a Git hook can run the old jar. The JVM keeps the file of its classes
open, so the classes of a run stay those of the old jar. A run also reads resources by path: the rule sets and profiles
below `code-slop/` and the service lists of `META-INF/services`, which name the detectors and adapters of
[ADR 004](004-layers-of-the-catalog.md).

The class loader opens the jar by path at the first read of a resource and takes every later resource from that file,
while `ServiceLoader` and a URL connection without caches open the path again at each read. A build between the start
of the JVM and the first read, or before a read without caches, therefore gives a run the classes of one jar and the
data of another, whatever API of the CLI reads the data. Measurements with Temurin 25 on macOS on 2026-12-11 and
2026-12-12 moved a new jar onto the path of a running jar. A class loaded after the move came from the old jar, the
class loader returned the resources of the new jar when the run had read no resource before, and `ServiceLoader` read
the service list of the new jar and failed to load a class that the list named.

## Considered Options

* Read every resource through the class loader, with an index that the build writes. The class loader opens the jar
  by path at its first read, so a build before that read still gives a run the data of another jar, and
  `ServiceLoader` opens the path at each read.
* Read through the class loader and check each resource against a SHA-256 that the build compiles into the classes. A
  run detects a replaced jar and fails with a note to run the command again. This needs a build task, a generated
  constant, and a loader of services in place of `ServiceLoader`, and it turns a build during a hook into a failed
  hook.
* Read all resources at the start of a run. A build can still replace the jar between the start of the JVM and the
  first read, and every run pays for rule sets that it does not need.
* Start the jar through a hard link of its own. After a move, the link still points to the old file, so the classes
  and the resources of a run come from one file.

## Decision(s)

The fourth option, because it is the only one that gives a run the classes and the data of one jar, and it leaves the
code of the CLI as it is. The wrapper script `run-code-slop.sh` starts a jar from a `CODE_SLOP_JAR` folder through a
hard link `.code-slop-run-<pid>.jar` next to it, and it removes the link at its exit, also on a signal. The CLI keeps
`ServiceLoader` and its readers of the rule sets.

## Consequences

* A build that replaces the jar does not end or fail a run that started before it.
* A build can replace the newest jar between its pick and the link, so the wrapper script picks again until the link
  succeeds or the same jar fails twice. When it cannot write the folder or create the link, such as on a file system
  without hard links, it starts the jar by its path without a note, and the run does not have this protection.
* At its start, the wrapper script removes the links of runs that have ended, such as a run that `SIGKILL` ended.
* A jar that mise pins lies in a folder of its version, which no build of a checkout writes, so the wrapper script
  runs it by its path.
* The task `installJar` copies the Shadow jar into `cli/build/libs/` through a temporary file of its own and one atomic
  move, so a run that starts during a build opens either the old or the new jar. It then deletes the jars of other
  versions, but no temporary file, since another install of the checkout can be writing it. An install that a signal
  ends leaves its temporary file, which `gradle clean` removes.
* Before the move, `installJar` checks each entry of the jar against the checksum that the central directory records
  for it. Two builds of one checkout can write the Shadow jar at the same time and leave the central directory of one
  build with the entries of the other, and a check of the central directory alone does not find such a jar.
* The hooks of the agentic coding tools, `post-commit`, and the skills start the jar through the wrapper script, so
  their runs have this protection. In a vendored copy, the wrapper script is `<plugin-dir>/hooks/run-code-slop.sh`.
* A command that runs the jar by its path must run while no build replaces the jar, as the step of
  `.github/workflows/run-build.yml` that runs `check-baseline` after the build does.
