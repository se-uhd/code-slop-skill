# Checking a JVM app against its TLA+ and Alloy models

A conformance test has to find the code for each part of a model: the stored classes for the sigs of an Alloy model,
the functions for the actions of a TLA+ model, and the places in the code that state each bound of a value rule. The
app marks this code with its own marker interfaces and annotations, or the test keeps a table, and the test then finds
the code by reflection. This guide covers how Coffee Kitty and campus-coffee-consumption do it, and an annotation
that the tests of `code-slop-models` show.

The app code must never depend on the library. In Coffee Kitty, the models are optional (`-Pmodels`), and the domain
module must build without them. A marker interface or an annotation of the app is ordinary app code, and only the
tests of the subproject `models` depend on the library.

The library provides:

- for the stored classes (`structure-model-matches-classes`), `AlloyModel` with `classSigs`, `abstractClassSigs`,
  `enumSigs`, `children`, and the `multiplicity` and `target` of a field;
- for the assertions (`rules-as-invariants`), `AlloyModel.execute`, which runs a command of the model;
- for the actions (`replay-model-steps-on-code`, `map-actions-to-functions`), `Tlc.check`, `StateGraph`, `ModelState`,
  `TlaValue`, `nextActions`, `functionNames`, and `annotatedActions`;
- for the bounds (`value-rules-match-model`), `AlloyModel.bounds`, the value of each function without parameters.

The app keeps the rest: the marker interface, the scan of its model package, the list of the classes that the model
leaves out, the mapping from each action to a function, the requests of a step, the app on fakes that replays them,
the table of the places of each bound, and the code that reads each place.

## Mark the stored classes with a marker interface

Both apps declare `DomainModel` in their domain module, and every stored class implements it:

```kotlin
interface DomainModel<ID> : Identifiable<ID>
```

The data ports also use the interface: It bounds their type parameter, so the compiler rejects a class that is not a
domain model, and the test reuses that bound. `DomainModelConformanceTest` lists the classes of the model package from
the classpath, in a directory or in a jar, and keeps the enums and the data classes that implement `DomainModel`:

```kotlin
private fun domainClasses(): List<KClass<*>> {
    val url = DomainModel::class.java.classLoader.getResource(MODEL_PACKAGE.replace('.', '/'))
    val files = entryNames(url) // the entries of the directory or of the jar at url
    return files
        .filter { it.endsWith(".class") && '/' !in it && '$' !in it }
        .map { Class.forName("$MODEL_PACKAGE.${it.removeSuffix(".class")}").kotlin }
        .filter { it.java.isEnum || (it.isData && it.isSubclassOf(DomainModel::class)) }
}

@Test
fun `each class of the domain model is a sig of the Alloy model`() {
    assertThat(domainClasses().filter { it.isData }.map { it.simpleName })
        .containsExactlyInAnyOrderElementsOf(MODEL.classSigs.map { it.name })
}
```

The test also compares each field of a sig with the property of the class, the multiplicity of the field with the
nullability or the collection type, and the `one` sigs of an enum sig with the constants of the enum.
campus-coffee-consumption stores only some of its domain classes, so `NOT_MODELED` maps every other class of the
package to a reason, such as "the base type of the stored classes". The test fails for a class that is neither a sig
nor in the map, so each new class needs a decision.

## Check the assertions of the Alloy model

`checkClassDiagrams` fails when the Alloy Analyzer finds a counterexample to an assertion, and the legend of the class
diagram marks the assertion as broken. The conformance test also runs each command of the model, so that a `run`
without an instance fails too, and the name of the failed test names the command (`rules-as-invariants`):

```kotlin
@TestFactory
fun `each check of the Alloy model finds no counterexample, and each run finds an instance`(): List<DynamicTest> =
    MODEL.world.allCommands.map { command ->
        dynamicTest("${if (command.check) "check" else "run"} ${command.label}") {
            assertThat(MODEL.execute(command).satisfiable()).isEqualTo(!command.check)
        }
    }
```

In both apps, `DomainModelConformanceTest` has this test and also reports the parts of an assertion that a
counterexample breaks.

## Map each action to a function

### With a table in the test

Both apps keep the mapping in an object in the test sources, such as `MoneyMapping` in campus-coffee-consumption. The
table below names each function by its signature, in the form that the helpers of the library return, whereas campus
names it only by its name:

```kotlin
internal object MoneyMapping {
    /** The TLA+ module of the model. */
    val MODEL: Path = Path.of("src/main/tla/Money.tla")

    /** The function that each action calls, by its signature. */
    val FUNCTIONS =
        mapOf(
            "SetPrice" to "setPrice(int,User)",
            "RefuseDepositDeletion" to "deleteDeposit(UUID,UUID,User)",
            "RecordExpense" to "record(UUID,ExpenseDraft,ExpenseSplit,User)",
            // ...
        )

    /** The actions that the services refuse with a ConflictException. */
    val REFUSALS = setOf("RefuseDepositDeletion", "RefuseAdjustment", "RefuseExpense")
}
```

Two tests check that the mapping is complete in both directions (`map-actions-to-functions`). `MoneyConformanceTest`
lists the functions that the model leaves out (`LEFT_OUT`) and the functions that change nothing (`QUERIES`). With the
helpers of the library, the two tests are:

```kotlin
@Test
fun `each action of the model has a request`() {
    assertThat(nextActions(MoneyMapping.MODEL.readText())).isEqualTo(MoneyMapping.FUNCTIONS.keys)
}

@Test
fun `each function that moves money is an action of the model or is left out on purpose`() {
    val functions =
        listOf(PaymentService::class, ExpenseService::class, CoffeePriceService::class)
            .flatMap { functionNames(it.java) }
    assertThat(MoneyMapping.FUNCTIONS.values + LEFT_OUT + QUERIES).containsAll(functions)
}
```

Both apps read the disjuncts of `Next` and the names of the declared functions with a few lines of their own code,
which the helpers replace. `nextActions` reads every disjunct of `Next`, also after an empty line and below an
existential quantifier, and fails for a disjunct that is not an action. `functionNames` returns the signature of each
public function, including the functions that the type inherits, so that an overload without an action fails the
second test. It leaves out the functions of `Object` and the bridges that the compiler adds for a default argument.

### With an annotation in the app

An annotation on each function of the port can replace the table `FUNCTIONS`. The app should declare the annotation
next to the port, as Coffee Kitty declares `OpenEndpoint` for its architecture test. The annotation names the actions
that the function takes:

```kotlin
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class ModelAction(
    vararg val names: String
)

interface CoffeeConsumptionService {
    @ModelAction("AddCoffee", "RefuseCoffee", "RefuseDelta")
    fun applyDelta(
        userId: UUID,
        delta: Int
    ): CoffeeConsumption

    @ModelAction("Undo")
    fun undo(userId: UUID): CoffeeConsumption

    fun getByUserId(userId: UUID): CoffeeConsumption
}
```

The test finds the annotated functions with `annotatedActions` and checks both directions. `QUERIES` holds the
signatures of the functions that change nothing, such as `getByUserId(UUID)`:

```kotlin
private val actions =
    annotatedActions(listOf(CoffeeConsumptionService::class.java), ModelAction::class.java) { it.names }

@Test
fun `each action of the model is taken by a function of the service`() {
    assertThat(actions.keys).isEqualTo(nextActions(MODEL.readText()) - CLOCK_ACTION)
}

@Test
fun `each function of the service takes an action or is a query`() {
    val annotated = actions.values.flatten().map { it.substringAfter('.') }
    assertThat(annotated + QUERIES).containsAll(functionNames(CoffeeConsumptionService::class.java))
}
```

`MappingTest` of the library tests `annotatedActions` with such an annotation, but neither app uses one yet. The
annotation keeps the mapping next to the function, so a reviewer of the port sees which steps of the model a function
takes. In exchange, the domain code names the actions of an optional model. The function that turns a step into the
arguments of a request, such as `MoneyMapping.requests`, stays in the test either way, because it reads the variables
of the model.

## Replay the steps of a model

A replay test (`replay-model-steps-on-code`) runs TLC on a configuration with a larger bound than the configuration of
the chart, and replays each step of the state graph on the services:

```kotlin
val RESULT: CheckResult by lazy {
    val work = Path.of("build/statecharts-test/Money").also { it.toFile().deleteRecursively() }
    Tlc(javaCommand(), tla2tools()).check(MODEL, CONFIG, work)
}

val graph: StateGraph get() = RESULT.graph

@TestFactory
fun `each step of the model leads the money services to the state after the step`(): List<DynamicTest> =
    graph.steps.map { step ->
        val from = graph.states.getValue(step.from)
        val to = graph.states.getValue(step.to)
        dynamicTest("${step.action}: $from -> $to") {
            for (scale in SCALES) {
                for (request in MoneyMapping.requests(step.action, from, to)) {
                    val app = MoneyApp(from, scale)
                    assertThat(app.modelState()).isEqualTo(from)
                    replay(app, step.action, request)
                    assertThat(app.modelState()).isEqualTo(to)
                }
            }
        }
    }
```

- `MoneyApp` builds the services on fakes of their data ports in the state `from`, and `modelState()` reads the state
  of the code back as a `ModelState` with the variables of the model. The first assertion checks that the app can
  build the state, and the second that the step leads to the state after it.
- A refused action, which `REFUSALS` lists in campus, must throw the exception of its action and change nothing.
- Each state is built several times at the limits of the code (`replay-model-bounds-at-limits`): Coffee Kitty raises
  each count by `Int.MAX_VALUE - MaxCount`, and campus multiplies each amount by 1,000 cents.
- Random walks start at an initial state and pick a step from `graph.steps` with a seeded `Random`, so that the app
  builds its own state over 30 steps.
- A test asserts that `RESULT.broken` is empty, because the replay checks the code only against a model that holds.

## Read the places of a bound

In the Alloy model, a function without parameters states a bound, such as `fun moneyApiMax: Int { 100000 }`.
`AlloyModel.bounds` returns each such function with its value. The table `BOUNDS` of campus-coffee-consumption lists
the places in the code that state each bound, and each kind of place reads its value by reflection or from the
migrations:

```kotlin
val BOUNDS: Map<String, List<Place>> =
    mapOf(
        "userLoginNameMaxLength" to
            listOf(
                Place.Constant("User.MAX_LOGIN_NAME_LENGTH", User.MAX_LOGIN_NAME_LENGTH),
                Place.Annotation(UserDto::class, "loginName", Place.Attribute.MAX_LENGTH),
                Place.Column("users", "login_name"),
                Place.Constraint(User::class, "loginName", Place.ConstraintAttribute.SIZE_MAX)
            ),
        // ...
    )
```

- `Place.Annotation` reads an attribute, such as `maxLength` or `maximum`, of the OpenAPI annotation `@Schema` on a
  property of a request DTO, with `field.getAnnotation(Schema::class.java)`. The DTO takes the value from a constant
  of the domain, such as `maximum = "${MoneyLimits.MAX_MONEY_CENTS}"`, and the test checks the value that the API
  documents. This table is on the branch `value-rules-in-domain` of campus-coffee-consumption, and the table on its
  `main` reads the Bean Validation annotations on the DTOs.
- `Place.Constraint` reads a Bean Validation constraint on a property of a domain class, such as `@Size(max = ...)`.
- `Place.Column` and `Place.Check` read the width of a column and a CHECK constraint from the Flyway migrations.

Two tests use the table (`value-rules-match-model`). The first checks that the bounds of the model are exactly the
bounds of the table and of the value rules. The second checks that each place states the value of the model:

```kotlin
@TestFactory
fun `each place in the code states the bound of the Alloy model`(): List<DynamicTest> =
    BOUNDS.flatMap { (bound, places) ->
        places.map { place ->
            dynamicTest("$bound: $place") {
                assertThat(place.read(SCHEMA)).isEqualTo(MODEL.bounds.getValue(bound))
            }
        }
    }
```

The annotations at these places already exist for the API and for the validation, so the table names which of them
states each bound instead of adding an annotation of its own.
