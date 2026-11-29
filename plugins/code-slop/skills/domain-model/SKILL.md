---
name: domain-model
description: "Model the stored classes of an app and the rules for their values in Alloy, check the model against the code, and draw it as a PlantUML class diagram. Use for /domain-model, when a class or a property of the domain changes, to find where the layers of an app state different limits, or to review the domain as a diagram."
license: MIT
metadata:
  version: "2026-11"
  homepage: https://github.com/se-uhd/code-slop-skill
---

# Domain model

An Alloy model of the domain holds a sig for each stored class, a field for each property, and the rules for the values
of each property. The Alloy Analyzer checks its assertions, a conformance test checks the model against the classes and
against every place in the code that states a limit, and a class diagram shows the model. The rules M2, M4, M11, and M12
of [`rules/models.toml`](https://github.com/se-uhd/code-slop-skill/blob/main/plugins/code-slop/rules/models.toml) of
code-slop state the principles, and a copy that `code-slop vendor` wrote has them in
`<skill-dir>/../../code-slop/catalog/rules/models.toml`.
This skill applies them with Alloy and PlantUML.

## Settings and files

The table `[models]` of `code-slop.toml` (or `.code-slop.toml`, `config/code-slop.toml`, or
`.claude/code-slop/code-slop.toml`) can change each path. Without the file or a key, the default applies.

| Key | Default | Content |
| --- | --- | --- |
| `readme` | `models/README.md` | the models of the repository, the commands that check them, and what they leave out |
| `alloy` | `models/src/main/alloy` | `<Model>.als`, the Alloy model |
| `class-diagrams` | `doc/class-diagrams` | `<Model>.puml` and `<Model>.svg`, the class diagram |

Read the file `readme` first. It names the model, its conformance test, and the classes that the model leaves out.

## Run

```shell
gradle -Pmodels :models:classDiagrams   # writes the class diagram of each Alloy model
gradle -Pmodels :models:check           # runs the conformance test and checks each assertion and each diagram
```

These are the commands of the JVM library
([`models/README.md`](https://github.com/se-uhd/code-slop-skill/blob/main/models/README.md) of code-slop).
`-Pmodels` includes the subproject in a repository with optional models, such as Coffee Kitty, and Gradle ignores it
in a repository that always includes the subproject. The file `readme` names the commands of the repository.
`checkClassDiagrams` fails when the Alloy Analyzer finds a counterexample to an assertion, when a diagram differs from
its model, or when a diagram has no model. Commit the diagram together with the model (M4).

## Write the model

- The comment at the top of the model starts with its subject, such as "The domain model of the app.", which becomes
  the title of the class diagram.
- Each stored class is a sig, and each of its properties a field, except the metadata of storage, such as `id`,
  `createdAt`, and `updatedAt` (M11). `one` stands for a required property, `lone` for an optional one, `set` or `some`
  for a collection, and `seq` for a list in its order.
- An enum of a property is an abstract sig with a one sig for each constant, such as
  `abstract sig Role {}` and `one sig USER, ADMIN extends Role {}`.
- A field of a value sig, such as `Text`, `Number`, or `Bool`, stands for the values of a property at the limits of its
  rules. The one sigs of `Text` and `Number` name these values, such as `ShortText`, `LongestText`, `TooLongText`,
  `TextWithNul`, `BelowMin`, `Min`, `Max`, and `AboveMax`.
- The predicate `valid<Sig><Field>` states which of these values the code accepts for a property, and a function
  without parameters, such as `fun userNameMaxLength: Int { 255 }`, states a bound (M12).
- A fact states what the code keeps true, such as one consumption per user. An assertion with a `check` command
  states a rule that follows from the facts, such as that no text property accepts the null character. A broken
  assertion is a finding (M2).

## Read the class diagram

- Each class sig is a class and each enum sig an enum. A field of a value sig or an enum is an attribute, and a field of
  a class sig is an association.
- The multiplicity at the target end follows the field declaration: `one` gives 1, `lone` 0..1, `some` 1..*, and `set`
  *. An Alloy field declares no multiplicity for the source end, so two runs of the Alloy Analyzer with a scope of 4
  derive it. One run checks whether a target object can exist without a source object, and the other whether two
  source objects can refer to the same target object. A fact such as one consumption per user gives 1 at the source end.
- The legend lists the facts as assumed and whether each assertion holds or breaks.
- The diagram leaves out the value rules, which the model states with the value sigs and the requirements state in
  words.
- PlantUML puts a multiplicity on the arrowhead, so the library `code-slop-models` moves each multiplicity that
  overlaps an edge, an arrowhead, a class, or another label to the nearest free place.

## Change a class of the domain

When a property of a stored class is added or changed, change the model in the same step:

1. Give the sig of the class a field for the property, and for a text or number property a predicate
   `valid<Sig><Field>`. Add the predicate of a text property to the assertion about the null character, when the model
   has one.
2. Add the concrete values of the property to the tables of the conformance test, which fails until the model and the
   class match (M11, M12).
3. Run the command that writes the class diagram, and commit the diagram with the model (M4).

## Link the model to the code

The conformance test checks (M11, M12):

- that each class sig is a class of the domain with the same properties;
- that each stored class of the domain is a sig, or is in the list of the classes that the model leaves out with its
  reason;
- that each enum of the domain has the one sigs of its abstract sig;
- that the code accepts exactly the values that each predicate `valid<Sig><Field>` accepts, by sending each value to
  the service that stores the class;
- that a bound has the value of the function of the model in every place of the code that states it. Such a place is a
  constant, an annotation of the API, a constraint of a domain class, the width of a column, or a constraint of the
  database;
- that each check of the model finds no counterexample and each run finds an instance.

[`docs/models/jvm.md`](https://github.com/se-uhd/code-slop-skill/blob/main/docs/models/jvm.md) of
code-slop shows how a JVM app marks its stored classes and how the test reads the places of each bound.

## Hand off

A value that one place accepts and another refuses is a finding. Compare it with the requirement before you change the
model or the code, and name the classes that the model leaves out.
