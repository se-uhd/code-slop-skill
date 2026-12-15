# How does a run of the CLI read one jar while a build replaces it?

## Decision Metadata

### Status

Accepted

### Date

2026-12-11

### Involved

* Sebastian Baltes (decision)
* Claude Code (measurement and implementation)

## Context

`mise install` and `gradle :cli:shadowJar` move a new jar onto the path of the old one while a hook or a Git hook can
run the old one, because `CODE_SLOP_JAR` names a folder such as `cli/build/libs`. The JVM keeps the file of its classes
open, so the classes of a run stay those of the old jar. A run also reads resources: the catalogs and profiles below
`code-slop/` and the service lists of `META-INF/services`, which name the detectors and adapters of
[ADR 004](004-layers-of-the-catalog.md).

A measurement with Temurin 25 on macOS ran a jar, moved a new jar onto its path, and then read three resources that
the run had not read before. `ClassLoader.getResourceAsStream`, `getResources().openStream()`, and a URL connection
without caches returned the content of the new jar, while a class loaded after the move came from the old one. The
review c22 measured `ServiceLoader` and `FileSystems.newFileSystem` on the path with the same result. The review c23
repeated the measurement with one resource read before the move. The two reads through the class loader then returned
the content of the old jar, also for resources that the run had not read before, and only the URL connection without
caches returned the new content. `ServiceLoader`, which reads without caches, read the service list of the new jar and
failed to load the class that the list named. The class loader thus opens the jar by path at the first read of a
resource and takes every later resource from that file, while a read without caches opens the path again each time. A
build between the start of the JVM and the first read, or before a read without caches, gives a run the classes of one
jar and the data of another, whatever API of the CLI reads the data.

In review c22, the reviewers also asked whether the hard link of the runner works around a defect of the CLI, since no
decision record covered it.

## Considered Options

* Read every resource through the class loader, with an index that the build writes. The class loader opens the jar by
  path at its first read of a resource, so a build between the start of the JVM and that read still gives a run the
  data of another jar, and `ServiceLoader` opens the path at each read. This option therefore does not give a run one
  jar.
* Read through the class loader and check each resource against a SHA-256 that the build compiles into the classes.
  A run detects a replaced jar and fails with a note to run the command again. This needs a build task, a generated
  constant, and a loader of services in place of `ServiceLoader`, and it turns a build during a hook into a failed
  hook.
* Read all resources at the start of a run. A build can still replace the jar between the start of the JVM and the
  first read, and every run pays for catalogs that it does not need.
* Start the jar through a hard link of the run. The link points to the old file after a move, so the classes and the
  resources of a run come from one file. The runner removes the link after the run, also on a signal, and the links of
  ended runs.

## Decision(s)

The runner starts a jar from a `CODE_SLOP_JAR` folder through a hard link `.code-slop-run-<pid>.jar` next to it. The
link is the only option of the four that gives a run the classes and the data of one jar, and it does not change the
code of the CLI. The CLI keeps `ServiceLoader` and its readers of the catalogs.

## Consequences

* A build that replaces the jar does not end or fail a run that started before it.
* Where the runner cannot write the folder, or cannot create the link in 20 attempts, such as on a file system without
  hard links, it starts the jar by its path without a note, and the run does not have this protection.
* The runner removes the link of a run that `SIGKILL` ended at the start of a later run.
* The task `installJar` copies the Shadow jar into `cli/build/libs/` through a temporary file of its own and one atomic
  move, so that a run that starts during a build opens either the old or the new jar (added on 2026-12-13). It then
  deletes the jars of other versions, but no temporary file, since another install of the checkout can be writing it.
  An install that is killed leaves its temporary file, which `gradle clean` removes. Two builds of one checkout can
  therefore install at the same time, and each moves a complete jar.
* Before the move, `installJar` checks each entry of the jar against the checksum that the central directory records
  for it. Two builds of one checkout can write the Shadow jar at the same time and leave the central directory of one
  build with the entries of the other. A check of the central directory alone does not find such a jar.
* The skills and `mutation-run.sh` of the shell sampler start the jar through the runner, as the hooks do, so their runs
  have this protection.
* A jar that a command runs by its path, without the runner, does not have this protection, as in
  `scripts/pit-job.sh` with `cli/build/libs/*.jar`. Such a command must run while no build replaces the jar.
