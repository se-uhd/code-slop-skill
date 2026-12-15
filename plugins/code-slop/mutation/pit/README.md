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
code-slop mutation --tool pit build/reports/pitest/mutations.xml
```

Without the full matrix, PIT names only the first test that kills a mutant, so the summary prints
`Tests that do not kill a mutant: unknown`. The mutation score is the share of killed mutants, and the test strength
is that share without the mutants that no test covers. PIT does not mutate the arguments of annotations or inlined
constants, so it cannot find the cases of the rule `boundary-from-production-constant`.

## Choose the classes for a change

After a full run at a commit, a later change needs PIT only over the classes that the change can affect. The full run
lists the classes of the job in which PIT did not make a mutant:

```sh
code-slop mutation --tool pit --list-unmutated --project cli --include 'de.example.*' \
    build/pit-reports/cli.xml > build/pit-reports/cli.unmutated
```

Then print the classes of a change:

```sh
code-slop mutation --tool pit --targets --since <commit of the full run> --base origin/main --project cli \
    --include 'de.example.*' --ignore 'docs/**,README.md' --unmutated build/pit-reports/cli.unmutated \
    build/pit-reports/cli.xml
```

The command reads the class files of the project in `build/classes` for Gradle and in `target/classes` and
`target/test-classes` for Maven, so the classes of the change have to be compiled first. It prints the classes as a
list for `-PpitTargets`:

- the classes of each main file that changed since the commit, including the classes that Kotlin generates there for
  an inlined lambda;
- the classes in which a changed or deleted test killed a mutant in the report. A test counts by the name of its
  class, so it can move to another file, and a change to a test class also changes its subclasses;
- the classes with a mutant that no test covers in the report, when a changed or new test names the class.

It prints `none` when the change does not affect a class. It prints `all`, with the reason on stderr, when the change
needs the full run, such as a change to a resource, a build file, or a test file with a class that other tests can use.
It also prints `all` when it cannot trust the report: when the commit of the full run is not an ancestor of `--base`
(default `HEAD`), when the report does not hold a mutant, or when a class of the job whose file did not change has no
mutant in the report and is missing from the list of `--unmutated`. `--include` and `--exclude` take the globs of PIT
for the classes of the job, and `--ignore` takes the globs of the files that no class or test reads.
