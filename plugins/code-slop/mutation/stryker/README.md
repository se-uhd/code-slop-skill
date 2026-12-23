# Stryker

StrykerJS mutates JavaScript and TypeScript and writes a report in the mutation testing report schema, which other
tools of the Stryker family write as well.

## Run

Add the `json` reporter, and set `coverageAnalysis` to `perTest` so that the report lists the tests of each mutant:

```sh
npx stryker run --reporters json,html --coverageAnalysis perTest
```

The report is `reports/mutation/mutation.json`. Stryker is a dependency of the repository. An agent must not add
Stryker to a repository, or to a copy of a repository, before the user agrees. Without that agreement, the agent must
skip the mutation step and state the reason.

## Read

```sh
code-slop summarize-mutants --tool stryker reports/mutation/mutation.json
```

The adapter reads `killedBy` and `coveredBy` of each mutant and the test names in `testFiles`. With the test runner of
Node.js, Stryker runs the whole suite for each mutant and has no data per test. When a killed mutant has no `killedBy`
or the report has no `testFiles`, the summary prints
`[unknown-mutant-killing-tests] Tests that pass with every mutant: unknown`.
