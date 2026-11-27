# Gremlins

Gremlins mutates Go code and runs `go test` for each mutant.

## Run

```sh
gremlins unleash --output gremlins.json ./...
```

Pin the tool through mise or as a tool of the Go module, and run it as a task of its own, not in every build, since a
run takes minutes per package.

## Read

```sh
code-slop mutation --tool gremlins gremlins.json
```

Gremlins reports `KILLED`, `LIVED`, `NOT COVERED`, `TIMED OUT`, and `NOT VIABLE` per mutation, and it leaves the not
viable mutants out of its numbers. It does not name the tests, so the summary says that it cannot tell which tests
kill no mutant. To find them, run the tests of one package per mutant, as the shell sampler does.
