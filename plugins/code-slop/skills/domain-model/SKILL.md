---
name: domain-model
description: "Model the stored classes of an app and the rules for their values in Alloy, check the model against the code, and draw it as a PlantUML class diagram. Use when a stored class or one of its properties changes in an app with a domain model, when the user asks where the layers of an app set different limits for a value, such as the length of a name in the API and in the database, or to review or draw the domain as a class diagram. The commands that write and check a diagram need the JVM library code-slop-models. Without the library, the skill runs the Alloy Analyzer by hand. For a flow of states and steps, use statechart."
license: MIT
metadata:
  version: "2026-12_rev4"
  homepage: https://github.com/se-uhd/code-slop-skill
---

# Domain model

An Alloy model of the domain has a sig for each stored class, a field for each property, and the rules for the values
of each property. The Alloy Analyzer checks the assertions of the model. A conformance test checks the model against
the classes and against every place in the code that sets a limit. A class diagram shows the model. The principles
are the rules `rules-as-invariants`, `diagrams-derived-from-model`, `structure-model-matches-classes`, and
`value-rules-match-model` in
[`rules/models.toml`](https://github.com/se-uhd/code-slop-skill/blob/main/plugins/code-slop/rules/models.toml) of
code-slop. A copy that `code-slop vendor` wrote has them in `<skill-dir>/../../code-slop/catalog/rules/models.toml`.
This skill applies them with Alloy and PlantUML.

## Settings and files

The `[models]` table of `code-slop.toml` (or `.code-slop.toml`, `config/code-slop.toml`, or
`.claude/code-slop/code-slop.toml`) sets each path. For a key that the table does not set, use the files that the
repository already has. For a new model, propose the default to the user, and record the path in `[models]` when the
user chooses another one.

| Key | Default | Content |
| --- | --- | --- |
| `readme` | the existing README of the models, else `models/README.md` | the models, the commands that check them, and what they leave out |
| `alloy` | the folder of the existing `.als` files, else `models/alloy` | `<Model>.als`, the Alloy model |
| `class-diagrams` | the folder of the existing diagrams, else `docs/class-diagrams` | `<Model>.puml` and `<Model>.svg`, the class diagram |

Read the `readme` file first. It names the model, its conformance test, and the classes that the model leaves out.

## Run

Run the commands that the `readme` file names. In a JVM build with the library `code-slop-models`, the class
`de.seuhd.codeslop.models.alloy.ClassDiagramKt` has the command `class-diagram <write|check> <alloy> <class-diagrams>`
([`models/README.md`](https://github.com/se-uhd/code-slop-skill/blob/main/models/README.md) of code-slop). A Gradle
build runs it as a task, such as `gradle classDiagrams`. Another build runs it with `java -cp`, with the jars of the
library, the Alloy Analyzer, PlantUML, and the Kotlin standard library on the classpath. The conformance test runs with
the tests of the repository.

The `write` mode writes the class diagram of each Alloy model. The `check` mode fails when the Alloy Analyzer finds a
counterexample to an assertion, when a diagram differs from its model, or when a diagram has no model. Both modes fail
when a class sig has no instance in the scope of the command. Commit the diagram together with the model
(`diagrams-derived-from-model`).

Without the library, check each assertion in the Alloy Analyzer, write the PlantUML class diagram from the model by
hand, and tell the user that no check compares the diagram with the model (`diagrams-derived-from-model`).

## Write the model

- The block comment `/* ... */` at the top of the model must start with its subject, such as "The domain model of the
  app.", which becomes the title of the class diagram. A line comment does not give a title.
- Each stored class must be a sig, and each of its properties a field, except storage metadata, such as `id`,
  `createdAt`, and `updatedAt` (`structure-model-matches-classes`). `one` stands for a required property, `lone` for an
  optional one, `set` or `some` for a collection, and `seq` for an ordered list.
- An enum of a property must be an abstract sig with a one sig for each constant, such as
  `abstract sig Status {}` and `one sig OPEN, PAID, CANCELED extends Status {}`.
- A field of a value sig, such as `Text`, `Number`, or `Bool`, stands for the values of a property at the limits of its
  rules. The one sigs of `Text` and `Number` name these values, such as `ShortText`, `LongestText`, `TooLongText`,
  `BelowMin`, `Min`, `Max`, and `AboveMax`. A one sig can also stand for a value that the store refuses, such as
  `TextWithNul` for a text column of PostgreSQL. Do not use the built-in sig `String` for a property: The Alloy Analyzer
  has no string atom without a literal, so the class has no instance, and the class diagram fails.
- The predicate `valid<Sig><Field>` defines which of these values the code accepts for a property. A function without
  parameters, such as `fun customerNameMaxLength: Int { 100 }`, defines a bound (`value-rules-match-model`).
- A fact is a property that the code keeps true, such as one open order per customer. An assertion with a `check`
  command is a rule that follows from the facts, such as that no text property accepts a value that the store refuses.
  A broken assertion is a finding (`rules-as-invariants`).

## Read the class diagram

- Each class sig is a class, and each enum sig an enum. A field of a value sig or an enum is an attribute, and a field
  of a class sig is an association.
- The multiplicity at the target end follows the field declaration: `one` gives 1, `lone` 0..1, `some` 1..*, and `set`
  *. An Alloy field does not declare the multiplicity of the source end, so two runs of the Alloy Analyzer with a scope
  of 4 derive it. One run checks whether a target object can exist without a source object, and the other whether two
  source objects can refer to the same target object. A fact such as one open order per customer gives 1 at the source
  end.
- The legend lists the facts as assumed, and whether each assertion holds or breaks.
- The diagram leaves out the value rules, which are in the value sigs of the model and in the words of the
  requirements.
- PlantUML puts a multiplicity on the arrowhead, so the library `code-slop-models` moves each multiplicity that
  overlaps an edge, an arrowhead, a class, or another label to the nearest free place.

## Change a domain class

When you add or change a property of a stored class, change the model in the same step:

1. Give the sig of the class a field for the property, and for a text or number property a predicate
   `valid<Sig><Field>`. When the model has assertions over all text properties, such as one about the values that the
   store refuses, add the predicate of a new text property to each of them.
2. Add the concrete values of the property to the tables of the conformance test, which fails until the model and the
   class match (`structure-model-matches-classes`, `value-rules-match-model`).
3. Run the command that writes the class diagram, and commit the diagram with the model (`diagrams-derived-from-model`).

## Link the model to the code

The conformance test must check (`structure-model-matches-classes`, `value-rules-match-model`):

- that each class sig is a class of the domain with the same properties;
- that each stored class of the domain is a sig, or is in the list of the classes that the model leaves out, with the
  reason;
- that each enum of the domain has the one sigs of its abstract sig;
- that the code accepts exactly the values that each predicate `valid<Sig><Field>` accepts, by sending each value to
  the code that stores the class, such as a service or a repository;
- that every place in the code that sets a bound has the value that the function in the model returns. Such a
  place is a constant, an annotation of the API, a constraint of a domain class, the width of a column, or a
  constraint of the database;
- that each check of the model does not find a counterexample, and that each run finds an instance.

[`docs/models/jvm.md`](https://github.com/se-uhd/code-slop-skill/blob/main/docs/models/jvm.md) of code-slop shows how
a JVM app marks its stored classes and how the test finds the places that set each bound.

## Hand off

A value that one place accepts and another refuses is a finding. Compare it with the requirement before you change the
model or the code, and name the classes that the model leaves out.
