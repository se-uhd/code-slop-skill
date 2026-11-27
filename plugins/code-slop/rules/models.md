# Rules for models of the code

These rules cover formal models that a build checks against the code: a behavior model of one flow, which a model
checker explores and which a statechart shows, and a structure model of the stored classes, which a model finder checks
and which a class diagram shows. A rule names no language, framework, or tool. The profiles in `profiles/` state how
each rule shows in a toolchain, such as `profiles/jvm/models/` for a build on the JVM.

Each rule has an ID, the principle, its rationale, the detection class, the fix, and the escape hatch. The detection
class is `build` when a check of the build fails on a violation, and `judgment` when only a review can find it.

## M1: Model a flow whose correctness depends on the order of its steps

- Principle: When the behavior of a feature depends on the order of the steps of one or more actors, such as adding,
  undoing, and correcting a count, write a behavior model of the flow and let a model checker explore every state that
  the steps reach. One model covers one flow, and its header names the requirements and the code that it follows.
- Rationale: A reviewer reads one function at a time. The code does not show which states a user can reach and which
  steps lead between them, and a test covers only the orders that its author thought of.
- Detection: judgment.
- Fix: Write a model of the flow with the steps as named actions (M3) and the rules as invariants (M2).
- Escape hatch: A flow of one step without shared state needs no model.

## M2: State each accepted rule as an invariant, and treat a broken rule as a finding

- Principle: Each rule that the stakeholder accepts is an invariant that the checker checks in every state. A rule
  about information that the model does not hold needs a new variable. A state without a next step breaks a rule unless
  the model marks it as a correct end. An assertion of a structure model is checked in the same way.
- Rationale: A rule that is weakened until it holds hides the fault that the checker found.
- Detection: build. The build fails when a rule breaks.
- Fix: Compare the shortest path to the broken state with the requirement. Change the code or, with the stakeholder,
  the requirement, and keep the rule.
- Escape hatch: A rule that the stakeholder rejects leaves the model, and the commit names the decision.

## M3: Keep the model small and name every step

- Principle: The next-state relation is a choice between named actions, so that a view labels each step by its action
  and a replay test maps each action to a function. Each check of the code is a named predicate whose comment names the
  function that it follows. Small constants and an order of events in place of a clock keep the number of states small.
- Rationale: An anonymous step cannot be labeled or replayed. A model with millions of states gives a chart that nobody
  can review and a check that slows the build.
- Detection: judgment.
- Fix: Split the relation into named actions, and replace a clock or a large domain by the order of events or by a few
  classes of values, such as "recent" and "old".
- Escape hatch: A model of concurrent requests that only a rule checks, without a chart, can be larger.

## M4: Derive each diagram from its model, and fail the build when a committed diagram differs

- Principle: A statechart is derived from the state graph that the checker writes, and a class diagram from the
  structure model, including the multiplicities that the model finder derives. The repository commits the source and
  the rendering of each diagram, and the build regenerates both and fails when one differs. The comparison of a
  rendering uses its embedded source, because the rendering depends on the fonts of the platform.
- Rationale: A diagram that nobody checks becomes wrong when the code changes, as an outdated comment does.
- Detection: build.
- Fix: Regenerate the diagram with the model and commit both together.
- Escape hatch: None.

## M5: Label a statechart in the words of its reader

- Principle: The reader judges the behavior: the stakeholder of a requirement, a student, or a reviewer.
  - A state label states the property that defines the state, in the terms of the glossary, not the names of
    variables. Model states with the same label form one chart state.
  - A step label names the actor in the third person with an indefinite article, such as "a user adds a coffee", and
    never says "you". A view may hide a step.
  - The title names the flow and its requirements, and the caption names the model as the source of the chart.
  - Each rule has the sentence that the stakeholder accepted, and the chart marks each state that breaks a rule.
  - A chart with more than about 20 arrows is split into panels or merges the states that behave the same for the
    reader. Two states that break different rules stay apart.
- Rationale: The stakeholder reviews the chart, not the model. A label in the words of the code asks the stakeholder to
  read the code.
- Detection: judgment.
- Fix: Rewrite the labels of the view, merge states, or split the chart into panels by actor.
- Escape hatch: None.

## M6: Hand the stakeholder the chart, each broken rule with its shortest path, and what the model leaves out

- Principle: A review of a model gets the chart, the sentence of each broken rule with the shortest path to a state
  that breaks it in the words of the chart, and the parts of the behavior that the model leaves out, such as its bounds.
- Rationale: A stakeholder can judge a path of five steps but not a state graph, and a model that hides its bounds
  claims more than it checks.
- Detection: judgment.
- Fix: Add the missing paths and the list of left-out behavior to the hand-off.
- Escape hatch: None.

## M7: Replay every step of the model on the code

- Principle: A model of existing code has a replay test. The checker writes the complete state graph, with a larger
  bound than the chart. For each step, the test builds the state before the step in the code in several ways, such as
  at the last instant of a period, calls the function that the action names, and compares the state of the code with
  the state after the step. A refused request must fail with the error of its action and change nothing. Random walks
  start at an initial state and let the code build its own state.
- Rationale: Without a replay, the model checks a design that the code may not follow, and the diagram shows behavior
  that the code does not have.
- Detection: build.
- Fix: Write the replay test, and when it fails, compare the step with the requirement before changing the model or
  the code.
- Escape hatch: A model of a design that has no code yet has no replay test until the code exists.

## M8: Map each action to a function, and each function to an action or a reason

- Principle: The mapping between the model and the code is complete in both directions. Each action of the next-state
  relation names the function that takes the step. Each function of the interface of the modeled unit is an action, a
  query that changes nothing, or left out with a reason. Two tests fail when either side has no counterpart.
- Rationale: A new function that the model does not know escapes the replay, and so does an action that no function
  takes.
- Detection: build.
- Fix: Add the action to the model, or add the function to the queries or to the left-out functions with the reason.
- Escape hatch: None.

## M9: Replay the bounds of the model at the limits of the code

- Principle: A class of input values in the model becomes a concrete value at its limit in the replay, such as a note
  of the largest length for "longest" and one character more for "too long". A bound of the model that stands for a
  limit of the code is replayed at that limit, such as each count raised to the largest value that the code stores.
- Rationale: The bounds keep the model small (M3), and a fault that needs larger values stays hidden unless the replay
  moves the states to the limits.
- Detection: judgment.
- Fix: Build each state a second time at the limits of the code.
- Escape hatch: A bound without a counterpart in the code, such as the number of users, is replayed as it is.

## M10: Test each assumption that a model makes about the code

- Principle: A model of concurrent requests assumes transactions, locks, versions, and an order of reads. A test checks
  each assumption in the code, and the checker shows that a rule breaks without each mechanism. Such a test may check an
  implementation detail, because the verdict of the model depends on it.
- Rationale: A model that holds only with a lock proves nothing when the code does not take the lock.
- Detection: build.
- Fix: Add a test for the assumption, and a configuration of the model without the mechanism that breaks a rule.
- Escape hatch: None.

## M11: Check a structure model against the classes in both directions

- Principle: A structure model has an entity for each stored class, a field for each property except the metadata of
  storage, and an enumeration for each enum of a property. The test fails for a class without an entity and for an
  entity without a class, unless a list names the class with the reason, such as a view that a service computes. The
  multiplicity of a field matches the property: a required value, an optional value, or a collection.
- Rationale: A class diagram of a model that the code no longer follows documents a design that does not exist.
- Detection: build.
- Fix: Add the entity or the field to the model, or add the class to the list with the reason.
- Escape hatch: None.

## M12: Check every place that states a value rule against the model

- Principle: The structure model states each value rule once: a predicate for the accepted values of a property and a
  named bound for each limit, such as a largest length. The test reads every place in the code that states a bound,
  such as a constant, an annotation of the API, a constraint of a domain class, the width of a column, or a constraint
  of the database, and compares it with the bound of the model. It sends a value at each limit to the code and compares
  the refusal with the predicate.
- Rationale: A value that one layer accepts and another refuses passes every test of a single layer and fails in
  production.
- Detection: build.
- Fix: Compare the differing place with the requirement, and change the model or the code.
- Escape hatch: A place that states a looser bound on purpose, such as a wider column, names the reason in the test.
