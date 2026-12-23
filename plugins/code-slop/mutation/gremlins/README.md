# Gremlins

Gremlins mutates Go code and runs `go test` for each mutant.

## Run

```sh
gremlins unleash --output gremlins.json ./...
```

Pin the tool through mise or as a tool of the Go module, and run it as a separate task, not in every build, since a
run takes minutes per package. An agent must not add Gremlins to a repository, or to a copy of a repository, before the
user agrees. Without that agreement, the agent must skip the mutation step and state the reason.

## Read

```sh
code-slop summarize-mutants --tool gremlins gremlins.json
```

Gremlins reports `KILLED`, `LIVED`, `NOT COVERED`, `TIMED OUT`, or `NOT VIABLE` for each mutation, and it leaves the
mutants that are not viable out of its numbers. It does not name the tests, so the summary prints
`[unknown-mutant-killing-tests] Tests that pass with every mutant: unknown`. To find the tests that pass with every
mutant, run the tests of one package per mutant.
