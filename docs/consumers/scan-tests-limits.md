# What `scan-tests` does not find

[scan-tests.md](scan-tests.md) describes the command and the files that it reads. The last section covers the
comparison of a change with its base in `check-changed-files` and `scan-commit-tests`.

## Frameworks without detectors

`scan-tests` has no detectors for the frameworks below, so it applies only the detectors for every language and those
of the profiles that do apply, such as the JVM or Node.js profile.

| Framework | What `scan-tests` does with its tests |
| --- | --- |
| pytest and unittest | `fragile-test`, with the Python `assert` and the unittest assertions. No rule finds `assert True`, `time.sleep`, `pytest.mark.skip`, `pytest.raises(Exception)`, or `match=`, and `neverfail-test` does not count a Python assertion. The comparison of a change with its base counts the assertions and the skips. Django `tests.py` and unittest `test*.py` without `_` are not test files. |
| Kotest | The JVM rules, such as `fixed-wait` for `Thread.sleep`. `neverfail-test` and `fragile-test` miss `shouldBe`, `xtest`, and `shouldThrow`, and `neverfail-test` does not count a Kotest assertion. |
| Hamcrest and Truth | The JVM rules. `neverfail-test` misses `assertThat(1, equalTo(1))` and `assertThat(true).isTrue()` of Truth. |
| JUnit 4 | The JVM rules and the JUnit 5 rules that read `org.junit.`. `neverfail-test` misses `@Test(expected = Exception::class)` and `ExpectedException`, and a test with `org.junit.Test` in a project with only the Jupiter engine. |
| Mocha, Chai, Jasmine, and `require('assert')` | The Node.js rules. `neverfail-test` and `flaky-test` miss `describe.only`, `this.retries`, `expect(1).to.equal(1)`, `fdescribe`, and `assert.equal(1, 1)` without a `node:test` marker. |
| Cypress | No test files, because Cypress names its tests `*.cy.ts`. |
| The default names of `node:test` | `order-test.js`, `order_test.mjs`, `test-order.js`, and the files under `test/` are not test files. |
| gotest.tools, is, quicktest, and gomock | The rules of the `testing` package. `neverfail-test` misses their assertions and `cmp.Diff` of a value with itself, and `overcoupled-test` misses `.Times(3)` and `gomock.InOrder`. The gomock profile lists only the expectations of its mocks, which are not test inputs. |
| swift-testing | `fragile-test`. `neverfail-test` and `fixed-wait` miss `#expect(true)`, `@Test(.disabled())`, and `Task.sleep` in a file without `import XCTest`. |
| shunit2 and other shell tests | `fragile-test`, with the first two arguments of an assertion such as `assertEquals`, although in shunit2 one of them may be the message. |
| busted for Lua | No test files ([Test files and support files](scan-tests.md#test-files-and-support-files)). |

## Forms that the profiles miss

The existing profiles miss these forms:

- `testing-implementation-details` misses `Whitebox.setInternalState` of PowerMock, `ReflectionHelpers.setField` of
  Robolectric, and the private calls of a MockK spy. It also misses Kotlin Multiplatform source sets, such as
  `src/commonMain`.
- `overcoupled-test` misses Sinon call counts, such as `sinon.assert.callCount`. In `node:test`, it misses a call count
  that the test stores in a variable before the assertion, and one in `t.assert`, `assert.notEqual`, or `!==`.
- `production-logic-in-test` misses these reads of a limit in a Go test: a constant after a dot import, a constant as
  the key of a map literal, a `var`, a string constant, and a constant of an enumeration with `iota`. It also misses a
  constant that has the name of a variable, a constant, or a parameter that the test file declares, and a constant that
  is the third or a later argument of an exported method of a testify suite.

## Losses that the comparison with the base misses

`check-changed-files` and `scan-commit-tests` count the assertions and the skips of each changed test file
([ADR 034](../adr/034-changes-that-weaken-tests.md)), so these losses pass:

- a removed assertion, when the same file gains at least as many;
- a deleted test file, when the same change deletes or renames a production file or adds a test file;
- an assertion that the change removes from a helper file, when it leaves the test files that call the helper as they
  are;
- in a Python test, a removed call of a helper that asserts, `raise unittest.SkipTest` without a reason, and a skip
  through a name that an import binds, such as `skip` of unittest;
- a threshold of a Gradle script below a slashy string that spans several lines or follows `assert`, when the string
  holds `/*` or ends in `$/`;
- a skip in a new test file, which only the scan reports, only without a reason, and not in Python.

The reviewers of `review-diff` and `review-tests-diff` look for these losses too. Outside Python, a skip in a form that
no detector reads counts as one without a reason, such as `test.skip(condition, "reason")` of Playwright. A check that
moves to another test file or into a helper that the comparison does not read gives a finding although it is not lost,
so the commands advise to have a subagent judge each finding of a count.
