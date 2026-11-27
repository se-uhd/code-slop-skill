# Stryker

StrykerJS mutates JavaScript and TypeScript and writes a report in the mutation testing report schema, which other
tools of the Stryker family write as well.

## Run

Add the `json` reporter, and set `coverageAnalysis` to `perTest` so that the report names the tests of each mutant:

```sh
npx stryker run --reporters json,html --coverageAnalysis perTest
```

The report is `reports/mutation/mutation.json`. Stryker is a dependency of the repository, so a review does not add it
without asking.

## Read

```sh
code-slop mutation --tool stryker reports/mutation/mutation.json
```

The adapter reads `killedBy` and `coveredBy` of each mutant and the test names of `testFiles`. With the test runner of
Node.js, Stryker runs the whole suite per mutant and has no data per test. When a killed mutant has no `killedBy` or
the report has no `testFiles`, the summary says that it cannot tell which tests kill no mutant.
