---
name: statechart
description: "Model a flow of an app in TLA+, check its rules with TLC, and draw it as a PlantUML statechart for a stakeholder to review. Use when the user asks to model, check, or draw a flow, a workflow, or a state machine of an app, such as an order or a booking, to review a requirement as states and steps, to check a rule in every state, to show a bug as a path through states, or to find out why the replay test of a model fails, also when the user asks only for a chart of the states. The commands that write and check a chart need the JVM library code-slop-models in any JVM build, and without it, the skill runs TLC by hand. For the stored classes and the limits of their values, use domain-model."
license: MIT
metadata:
  version: "2026-12_rev4"
  homepage: https://github.com/se-uhd/code-slop-skill
---

# Statechart

A statechart shows one flow of an app as states and steps, labeled in the words of the person who judges the behavior:
the stakeholder of a requirement, a student, or a reviewer. TLC checks the rules of the flow in every state of a TLA+
model, and the chart marks the states in which a rule breaks. The rules of
[`rules/models.toml`](https://github.com/se-uhd/code-slop-skill/blob/main/plugins/code-slop/rules/models.toml) of
code-slop, except `structure-model-matches-classes` and `value-rules-match-model`, state the principles, and a copy that
`code-slop vendor` wrote has them in `<skill-dir>/../../code-slop/catalog/rules/models.toml`. This skill applies them
with TLA+, TLC, and PlantUML.

## Settings and files

The table `[models]` of `code-slop.toml` (or `.code-slop.toml`, `config/code-slop.toml`, or
`.claude/code-slop/code-slop.toml`) names each path. Without a key, use the files that the repository already has. For
a new model, propose the default to the user, and record the path in `[models]` when the user changes it.

| Key | Default | Content |
| --- | --- | --- |
| `readme` | the existing README of the models, else `models/README.md` | the models, the commands that check them, and what they leave out |
| `tla` | the folder of the existing `.tla` files, else `models/tla` | `<Model>.tla`, the TLA+ module, and `<Model>.cfg`, its constants and INVARIANTS |
| `views` | the folder of the existing views | `<Model>View`, the words of the chart |
| `statecharts` | the folder of the existing charts, else `docs/statecharts` | `<Model>.puml` and `<Model>.svg`, the chart |
| `reports` | a folder that Git ignores, such as the build output of the repository | `<Model>/report.txt`, the report, next to the output of each run of TLC |

Read the file `readme` first. It names each model with the requirements that it covers, the commands of the
repository, the replay tests, and what the models leave out. The repository lists the view of each model that has a
chart in one place, such as a map `VIEWS` in the `main` function of the models on the JVM.

## Run

Run the commands that the file `readme` names. A JVM build with the library `code-slop-models` has the command
`statechart <write|check> <tla> <statecharts> <reports>`, which the `main` function of the views of the repository runs
([`models/README.md`](https://github.com/se-uhd/code-slop-skill/blob/main/models/README.md) of code-slop):

- A Gradle build runs it as a task, such as `gradle statecharts` and `gradle checkStatecharts`.
- Another build runs it with `java -cp`, with the jars of the library, PlantUML, the Kotlin standard library, and the
  classes of the views on the classpath.
- The environment variable `TLA2TOOLS` names the jar of TLC. Without it, the library takes the jar that mise pins as
  `http:tla2tools`.

The mode `write` checks each model and writes the chart of each model with a view. The mode `check` fails when a rule
breaks, or when a view has a sentence for a rule that the configuration does not check. It also fails when a chart
differs from its model, or when a chart has no model with a view (`rules-as-invariants`, `diagrams-derived-from-model`).
Commit the `.puml` and the `.svg` together with the model. PlantUML lays out the chart with Smetana, its port of
Graphviz dot, so the build needs no Graphviz.

Without the library, run TLC by hand, which writes the state graph:

```shell
java -cp tla2tools.jar tlc2.TLC -config <Model>.cfg -dump dot,actionlabels <reports>/<Model>.dot <Model>.tla
```

Then write the PlantUML chart from the state graph in the words of the view, and render it with PlantUML. Tell the
user that no check compares the chart with the model (`diagrams-derived-from-model`).

## Write the model

- One model must cover one flow (`model-order-dependent-flows`). The comment at the top of the module must name the
  requirements and the classes that it follows.
- For a model of existing code, give each check of the code a named operator and name the function in a comment, such as
  `CanCancel` for the function `cancel` of an order service (`small-model-named-steps`).
- Each rule that the stakeholder accepts must be an INVARIANT in the `.cfg`. A rule about information that the model
  does not hold needs a new variable. A broken rule is a finding, so do not change the rule to make it hold
  (`rules-as-invariants`).
- `Next` must be a disjunction of named actions, such as `Place \/ Pay \/ Cancel`, because the view labels each step
  by its action and the replay test maps each action to a function (`small-model-named-steps`).
- Use small constants, such as `MaxItems = 2`, and an order of events instead of a clock to keep the number of states
  small. For example, a model of a time window can store the age of each payment as "recent" or "old" and close the
  windows in the order of the payments (`small-model-named-steps`).
- The command reports a state without a next step as the broken rule `NoDeadlock`. When such a state is a correct end,
  add an action that only this state enables and that changes no variable. The command does not support a CONSTRAINT,
  with which TLC leaves out the steps from the states at the bound, or a PROPERTY.

## Write the view

The view gives the chart the words of its reader (`statechart-in-reader-words`). On the JVM, it must implement
`ChartView` of the library `code-slop-models`.

- `state()` maps a model state to its label, after the labels of its parent states, such as
  `listOf("The order is paid", "A customer can cancel the order")`. A label must state the property that defines the
  state, with the terms of `GLOSSARY.md`, not the names of variables. Model states with the same label become one chart
  state.
- `title` must name the flow and its requirements in the words of the stakeholder, such as "Order of a customer (FR-2,
  FR-5)". The caption names the TLA+ model as the source of the chart, so that a reader knows that TLC derived
  every state and step and that a test checks the model against the code.
- `step()` maps a step to the label of its arrow, or returns null to hide the step. A label must name the actor in the
  third person, such as "a customer cancels an order" or "a clerk refunds an order". The reader of the chart is a
  stakeholder or a reviewer, not an actor in the model, so a label must never say "you". A label must say "a customer",
  not "the customer", because no label refers to a customer that the reader already knows.
- `rules` maps each INVARIANT to the sentence that the stakeholder accepted.
- `panels` splits the chart into panels side by side, such as one for the steps of a customer and one for the steps of a
  clerk. Each panel draws every state and the arrows of the actions that it lists. The command fails unless exactly one
  panel lists the action of an arrow. Use panels when the steps of one actor lead between almost all states and hide the
  flow of another actor.
- A chart with more than about 20 arrows is hard to review. Merge states that behave the same for the stakeholder, and
  keep two states apart when they break different rules.
- A step that stays in one chart state has no arrow. The report lists such steps, and a finer label of the state makes
  such a step visible.

## Read the report

- TLC names only the first rule that a state breaks, so the command checks each rule in a run of its own, after a
  run that writes the complete state graph. A state of the graph without a step out breaks the rule `NoDeadlock`.
  The report gives the shortest path to a state that breaks each rule, in the words of the chart.
- Red marks a chart state in which every model state breaks a rule, and orange one in which only some do. The legend
  names the rules.
- The run that writes the state graph checks no rule, so the chart also contains the states after a state that breaks
  a rule.

## Link the model to the code

A model of existing code must get a replay test (`replay-model-steps-on-code`), which the file `readme` names for each
model:

- The test runs TLC with a larger bound than the chart, in a configuration of its own, such as `<Model>Replay.cfg`. For
  each step, it builds the state before the step in the code in several ways. Examples are other orders of the earlier
  steps and, in a flow with a time window, its last instant. Then it calls the function of the action and compares the
  result with the state after the step.
- Random walks start at the initial state and let the code build its own state. In a flow with a clock, they move the
  clock between the steps.
- A mapping names the function of each action and the functions that change nothing. Two tests fail when an action of
  the model or a function of the port has no counterpart (`map-actions-to-functions`).
- An input class of the model becomes a concrete value at its limit, such as a note of the largest length for the class
  "longest" and one character more for the class "too long" (`replay-model-bounds-at-limits`).
- The test replays a bound of the model that stands for a limit of the code at that limit. A bound for the largest
  count that the code stores means that the test builds each state a second time with each count raised to that limit
  (`replay-model-bounds-at-limits`).

A model of concurrent requests has no chart. It must extend the model of one request and compute the result of each
request with its operators, which the replay test of the model of one request checks against the code. Its rule
`Serializable` requires that the requests end in a state that some order of the same requests reaches one after
another. When the code uses transactions, locks, or versions, its test must check the model with and without each of
these mechanisms. The test must also check each assumption of the model in the code, such as the transaction of each
function and the function that reads a row with a lock (`test-model-assumptions`).

[`docs/models/jvm.md`](https://github.com/se-uhd/code-slop-skill/blob/main/docs/models/jvm.md) of
code-slop shows how a JVM app connects its functions to the actions and how the tests find them.

## Hand off

Give the stakeholder the SVG, and for each broken rule its sentence and its shortest path from the report. Name what the
model leaves out (`report-model-to-stakeholder`). When the replay test fails, compare the step with the requirement
before you change the model or the code.
