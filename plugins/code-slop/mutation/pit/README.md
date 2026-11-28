# PIT

PIT mutates the bytecode of JVM classes and runs the JUnit tests that cover each mutant.

## Run

- Gradle: apply `info.solidsoft.pitest`, set `outputFormats` to `XML` (and `HTML` for people), and set
  `fullMutationMatrix` to true, so that PIT runs every covering test of a mutant and lists all killing tests.
- Maven: `mvn org.pitest:pitest-maven:mutationCoverage -DoutputFormats=XML -DfullMutationMatrix=true`.

The report is `build/reports/pitest/mutations.xml` (Gradle) or `target/pit-reports/mutations.xml` (Maven).

## Read

```sh
code-slop mutation --tool pit build/reports/pitest/mutations.xml
```

Without the full matrix, PIT names only the first killing test of a mutant, so the summary reports the tests that kill
no mutant as unknown. The mutation score is the share of killed mutants, and the test strength leaves out the mutants
that no test covers. PIT does not mutate the arguments of annotations or inlined constants, so it cannot find the cases
of rule T2b.

## Choose the classes of a change

After a full run at a commit, a change needs PIT only over the classes that it can affect:

```sh
code-slop mutation --tool pit --targets --since <commit of the full run> --project cli \
    --include 'de.example.*' --ignore 'docs/**,README.md' build/pit-reports/cli.xml
```

The command reads the class files of `build/classes` of the project, so the classes of the change have to be compiled
first. It prints the classes as a list for `-PpitTargets`: those of each main file that changed since the commit, and
those in which a changed or deleted test killed a mutant in the report. It prints `none` when the change affects no
class, and `all` with the reason on stderr when a change needs the full run, such as a resource, a build file, or a
changed test file with a class that other tests can use. `--include` and `--exclude` take the globs of PIT for the
classes of the job, and `--ignore` the globs of the files that no class or test reads. An added test cannot lower the
score, so it needs no run.
