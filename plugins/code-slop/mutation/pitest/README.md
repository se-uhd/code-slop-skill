# PIT

PIT mutates the bytecode of JVM classes and runs the JUnit tests that cover each mutant.

## Run

- Gradle: apply `info.solidsoft.pitest`, set `outputFormats` to `XML` (and `HTML` for people to read), and set
  `fullMutationMatrix` to true, so that PIT runs every test that covers a mutant and lists all tests that kill it.
- Maven: `mvn org.pitest:pitest-maven:mutationCoverage -DoutputFormats=XML -DfullMutationMatrix=true`.

An agent must not add PIT to a repository, or to a copy of a repository, before the user agrees. Without that
agreement, the agent must skip the mutation step and state the reason.

The report is `build/reports/pitest/mutations.xml` (Gradle) or `target/pit-reports/mutations.xml` (Maven).

## Read

```sh
code-slop summarize-mutants --tool pitest build/reports/pitest/mutations.xml
```

The summary prints the rows `mutant-count` and `mutation-score`, then a row `test-that-passes-with-every-mutant` for
each test that kills no mutant and a row `surviving-mutant` for each surviving mutant at its file and line. Without the
full matrix, PIT names only the first test that kills a mutant, so the summary prints
`[unknown-mutant-killing-tests] Tests that pass with every mutant: unknown`. The mutation score is the share of killed
mutants, and the test strength is that share without the mutants that no test covers. PIT does not mutate the arguments
of annotations or inlined constants, so it cannot show the findings of the variation of `neverfail-test` that takes a
boundary value from the constant of the production check.
