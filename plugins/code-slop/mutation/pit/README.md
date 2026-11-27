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
