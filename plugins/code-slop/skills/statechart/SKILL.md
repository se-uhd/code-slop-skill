---
name: statechart
description: "Model a flow of an app in TLA+, check its rules with TLC, and draw it as a PlantUML statechart for a stakeholder to review. Use when the user asks to model, check, or draw a flow, a workflow, or a state machine of an app, such as an order or a booking, to review a requirement as states and steps, to check a rule in every state, to show a bug as a path through states, or to find out why the replay test of a model fails. Also use it when the user asks only for a chart of the states. The commands that write and check a chart need the JVM library code-slop-models, which works in any JVM build. Without the library, the skill runs TLC by hand. For the stored classes and the limits of their values, use domain-model."
license: MIT
metadata:
  version: "2026-12_rev5"
  homepage: https://github.com/se-uhd/code-slop-skill
---

# Statechart

A statechart shows one flow of an app as states and steps, labeled in the words of the person who judges the behavior:
the stakeholder of a requirement, a student, or a reviewer. TLC checks the rules of the flow in every state of a TLA+
model, and the chart marks the states in which a rule breaks. The principles are the rules in
[`rules/models.toml`](https://github.com/se-uhd/code-slop-skill/blob/main/plugins/code-slop/rules/models.toml) of
code-slop, except `structure-model-matches-classes` and `value-rules-match-model`. A copy that `code-slop vendor` wrote
has them in `<skill-dir>/../../code-slop/catalog/rules/models.toml`. This skill applies them with TLA+, TLC, and
PlantUML.

## Settings and files

The `[models]` table of `code-slop.toml` (or `.code-slop.toml`, `config/code-slop.toml`, or
`.claude/code-slop/code-slop.toml`) sets each path. For a key that the table does not set, use the files that the
repository already has. For a new model, propose the default to the user, and record the path in `[models]` when the
user chooses another one.

| Key | Default | Content |
| --- | --- | --- |
| `readme` | the existing README of the models, else `models/README.md` | the models, the commands that check them, and what they leave out |
| `tla` | the folder of the existing `.tla` files, else `models/tla` | `<Model>.tla`, the TLA+ module, and `<Model>.cfg`, its constants and INVARIANTS |
| `views` | the folder of the existing views | `<Model>View`, the words of the chart |
| `statecharts` | the folder of the existing charts, else `docs/statecharts` | `<Model>.puml` and `<Model>.svg`, the chart |
| `reports` | a folder that Git ignores, such as the build output of the repository | `<Model>/report.txt`, the report, next to the output of each run of TLC |

Read the `readme` file first. It lists each model with the requirements that it covers, the commands of the
repository, the replay tests, and what the models leave out. The repository lists the views of all models with a chart
in one place, such as a map `VIEWS` in the `main` function of the models on the JVM.

## Run

Run the commands that the `readme` file names. In a JVM build with the library `code-slop-models`, the repository runs
the command `statechart <write|check> <tla> <statecharts> <reports>` from the `main` function of its views
([`models/README.md`](https://github.com/se-uhd/code-slop-skill/blob/main/models/README.md) of code-slop):

- A Gradle build runs it as a task, such as `gradle statecharts` and `gradle checkStatecharts`.
- Another build runs it with `java -cp`, with the jars of the library, PlantUML, the Kotlin standard library, and the
  classes of the views on the classpath.
- The environment variable `TLA2TOOLS` holds the path of the TLC jar. Without it, the library uses the jar that mise
  pins as `http:tla2tools`.

The `write` mode checks each model and writes the chart of each model that has a view. The `check` mode fails when a
rule breaks, or when a view has a sentence for a rule that the configuration does not check. It also fails when a chart
differs from its model, or when a chart has no model with a view (`rules-as-invariants`, `diagrams-derived-from-model`).
Commit the `.puml` and the `.svg` together with the model. PlantUML lays out the chart with Smetana, its port of
Graphviz dot, so the build does not need Graphviz.

Without the library, run TLC by hand to write the state graph:

```shell
java -cp tla2tools.jar tlc2.TLC -config <Model>.cfg -dump dot,actionlabels <reports>/<Model>.dot <Model>.tla
```

Then write the PlantUML chart from the state graph in the words of the view, and render it with PlantUML. Tell the
user that no check compares the chart with the model (`diagrams-derived-from-model`).

## Write the model

- Each model must cover one flow (`model-order-dependent-flows`). The comment at the top of the module must name the
  requirements and the classes that the model follows.
- For a model of existing code, give each check in the code a named operator, and name the function in a comment, such
  as `CanCancel` for the function `cancel` of an order service (`small-model-named-steps`).
- Each rule that the stakeholder accepts must be an INVARIANT in the `.cfg`. A rule about information that the model
  does not hold needs a new variable. A broken rule is a finding, so do not change the rule to make it hold
  (`rules-as-invariants`).
- `Next` must be a disjunction of named actions, such as `Place \/ Pay \/ Cancel`, because the view labels each step
  by its action and the replay test maps each action to a function (`small-model-named-steps`).
- To keep the number of states small, use small constants, such as `MaxItems = 2`, and an order of events instead of
  a clock. For example, a model of a time window can store the age of each payment as "recent" or "old" and close the
  windows in the order of the payments (`small-model-named-steps`).
- The command reports a state without a next step as a break of the rule `NoDeadlock`. When such a state is a correct
  end, add an action that only this state enables and that leaves every variable unchanged. The command does not
  support a PROPERTY, or a CONSTRAINT, which makes TLC leave out the steps from the states at the bound.

## Write the view

The view labels the chart in the words of its reader (`statechart-in-reader-words`). On the JVM, a view must implement
`ChartView` of the library `code-slop-models`.

- `state()` maps a model state to its label, after the labels of its parent states, such as
  `listOf("The order is paid", "A customer can cancel the order")`. A label must name the property that defines the
  state in the terms of `GLOSSARY.md`, not in the names of variables. Model states with the same label become one
  chart state.
- `title` must name the flow and its requirements in the words of the stakeholder, such as "Order of a customer (FR-2,
  FR-5)". The caption names the TLA+ model as the source of the chart. A reader then knows that TLC derived every
  state and step, and that a test checks the model against the code.
- `step()` maps a step to the label of its arrow, or returns null to hide the step. A label must name the actor in the
  third person, such as "a customer cancels an order" or "a clerk refunds an order". The reader of the chart is a
  stakeholder or a reviewer, not an actor in the model, so a label must never contain "you". A label must use "a
  customer", not "the customer", because no label refers to a customer that the reader already knows.
- `rules` maps each INVARIANT to the sentence that the stakeholder accepted.
- `panels` splits the chart into panels side by side, such as one for the steps of a customer and one for the steps of
  a clerk. Each panel draws every state, and the arrows of the actions that it lists. The command fails unless the
  action of each arrow is in exactly one panel. Use panels when the steps of one actor connect almost all states and
  hide the flow of another actor.
- A chart with more than about 20 arrows is hard to review. Merge states that behave the same for the stakeholder, and
  keep two states apart when they break different rules.
- A step that stays in one chart state has no arrow. The report lists such steps, and a finer label of the state makes
  them visible.

## Read the report

- TLC reports only the first rule that a state breaks, so the command checks each rule in a separate run, after a run
  that writes the complete state graph. A state of the graph without an outgoing step breaks the rule `NoDeadlock`.
  For each rule, the report gives the shortest path to a state that breaks the rule, in the words of the chart.
- Red marks a chart state in which every model state breaks a rule, and orange a chart state in which only some do.
  The legend lists the rules.
- The run that writes the state graph does not check the rules, so the chart also contains the states that follow a
  state that breaks a rule.

## Link the model to the code

A model of existing code must have a replay test (`replay-model-steps-on-code`), and the `readme` file names the replay
test of each model:

- The test runs TLC with a larger bound than the chart, in its own configuration, such as `<Model>Replay.cfg`. For
  each step, it builds the state before the step in the code in several ways. Examples are other orders of the earlier
  steps and, in a flow with a time window, the last instant of the window. Then it calls the function of the action and
  compares the result with the state after the step.
- Random walks start at the initial state and let the code build its own state. In a flow with a clock, they move the
  clock between the steps.
- A mapping names the function of each action, and the functions that change nothing. Two tests fail when an action of
  the model or a function of the port has no counterpart (`map-actions-to-functions`).
- An input class of the model becomes a concrete value at its limit (`replay-model-bounds-at-limits`). For example, the
  class "longest" becomes a note of the maximum length, and the class "too long" a note one character longer.
- When a bound of the model stands for a limit of the code, the test replays the bound at that limit. For a bound on
  the largest count that the code stores, the test builds each state a second time, with each count raised to that
  limit (`replay-model-bounds-at-limits`).

A model of concurrent requests has no chart. It must extend the model of one request and compute the result of each
request with the operators of that model, which the replay test of that model checks against the code. Its rule
`Serializable` requires that the requests end in a state that the same requests also reach when they run one after
another in some order. When the code uses transactions, locks, or versions, the test must check the model with and
without each of these mechanisms. The test must also check each assumption of the model in the code, such as the
transaction of each function and the function that reads a row with a lock (`test-model-assumptions`).

[`docs/models/jvm.md`](https://github.com/se-uhd/code-slop-skill/blob/main/docs/models/jvm.md) of code-slop shows how
a JVM app connects its functions to the actions and how the tests find them.

## Hand off

Give the stakeholder the SVG, and for each broken rule its sentence and its shortest path from the report. Name what
the model leaves out (`report-model-to-stakeholder`). When the replay test fails, compare the step with the requirement
before you change the model or the code.
