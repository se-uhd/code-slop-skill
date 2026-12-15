# code-slop-models

The library `code-slop-models` runs TLC and the Alloy Analyzer and draws statecharts and class diagrams with PlantUML,
so that a JVM build follows the rules of `plugins/code-slop/rules/models.toml`. A Gradle build runs its commands as
tasks, and any other build runs them with `java -cp` (below). A repository that uses the library keeps its models, the
views of its charts, a `main` function that passes the views to the library, and the tests that check the models
against its code. `docs/models/jvm.md` shows how such a test finds the code for each part of a model, and ADR 008
records how a repository gets the library.

The build checks the rules as follows:

- `rules-as-invariants`: `checkStatecharts` fails when an INVARIANT breaks or when a view has a sentence for a rule that
  the configuration does not check, and `checkClassDiagrams` fails when the Alloy Analyzer finds a counterexample to an
  assertion.
- `diagrams-derived-from-model`: `checkStatecharts` and `checkClassDiagrams` regenerate each diagram and fail when a
  committed one differs or has no model. Each command has its own directory of diagrams.
- `statechart-in-reader-words`: The view of a chart implements `ChartView`.
- `replay-model-steps-on-code` and `map-actions-to-functions`: The replay test runs `Tlc.check` and replays each step of
  the `StateGraph`. `nextActions`, `functionNames`, and `annotatedActions` read both sides of the mapping.
- `structure-model-matches-classes` and `value-rules-match-model`: The conformance test reads the model with
  `AlloyModel` and compares its sigs, fields, and `bounds` with the code.

## Contents

- `de.seuhd.codeslop.models.statechart`:
  - `runStatecharts(args, views)` checks each model of `views` with TLC, writes its report, and writes or checks its
    chart;
  - `ChartView`, which holds the words of a chart, and `TlaValue` with `int`, `bool`, `string`, and `items`, which
    read the variables of a `ModelState`;
  - `Tlc`, `javaCommand()`, and `tla2tools()`, which run TLC in a separate JVM and return the state graph and the broken
    rules, and `nextActions`, `functionNames`, and `annotatedActions` for the mapping of a replay test.
- `de.seuhd.codeslop.models.alloy`:
  - `main` (`ClassDiagramKt`) writes or checks the class diagram of each Alloy model in a directory;
  - `AlloyModel` reads a model with its class sigs, abstract class sigs, enum sigs, and `bounds`, and runs its commands.
- `de.seuhd.codeslop.models`: `renderSvg`, which fails when PlantUML cannot parse a source, `isCurrent`, which compares
  a committed diagram by the source that its SVG embeds, and `unknownDiagrams`, which finds each diagram without a
  model.

A repository should pin TLC in its `mise.toml` with the `http:` backend and a checksum. `tla2tools()` takes the jar from
the environment variable `TLA2TOOLS`, from the directory where mise installed the version of `http:tla2tools` that the
nearest `mise.toml` pins, or from `mise where http:tla2tools`. The second way does not need mise on the `PATH`, so the
tasks also run in a build that IntelliJ starts.

## Commands and options

```text
statechart <write|check> <model directory> <chart directory> <work directory> [--write-command=<command>]
class-diagram <write|check> <model directory> <diagram directory> [--write-command=<command>]
    [--model-name-in=title|caption] [--value-sigs=<sig>,<sig>]
```

- `--write-command` names the command that writes the diagrams, such as `mvn -q exec:java@diagrams`, which the message
  about a diagram that differs quotes. `--write-task=<task>` names a Gradle task instead, as in
  `--write-task=:models:statecharts`. Without either option, the message holds the mode `write` of the same command.
- `class-diagram` fails for a class sig without an instance in the scope of the derivation runs, and writes no
  diagram, because the multiplicities at the source ends would be wrong. A field of the built-in sig `String` causes
  this, because the Alloy Analyzer has no string atom without a literal, so a text property must use a value sig.
- The title of a class diagram comes from the first block comment `/* ... */` of the model.
- `--model-name-in=caption`, the default, names the file of the Alloy model in the caption of the class diagram, and
  `title` puts it after the title, as in Coffee Kitty.
- `--value-sigs` names the sigs that stand for values rather than classes. The default is `Text,Number,Bool,Instant`.

## Gradle

A repository should pin the version of code-slop once, as the tool `http:code-slop-cli` in its `mise.toml`
(`docs/design.md`). `settings.gradle.kts` reads the version from there, declares the library in a version catalog
`codeSlop`, and declares the Ivy repository next to Maven Central. A repository with optional models should do this
only when it includes the subproject, so that a build without the models neither reads the pin nor resolves anything
from the release:

```kotlin
if (providers.gradleProperty("models").isPresent) {
    include("models")
    val pin = Regex("""^["']http:code-slop-cli["']\s*=\s*\{.*?\bversion\s*=\s*["']([^"']+)["']""")
    val codeSlopVersion =
        file("mise.toml").readLines().firstNotNullOfOrNull { pin.find(it)?.groupValues?.get(1) }
            ?: error("mise.toml pins no version of http:code-slop-cli")
    dependencyResolutionManagement {
        repositories {
            exclusiveContent {
                forRepository {
                    ivy {
                        name = "code-slop releases"
                        url =
                            uri(
                                providers
                                    .gradleProperty("codeSlopReleases")
                                    .getOrElse("https://github.com/se-uhd/code-slop-skill/releases/download")
                            )
                        patternLayout { artifact("[revision]/[artifact]-[revision](-[classifier]).[ext]") }
                        metadataSources { artifact() }
                    }
                }
                filter { includeGroup("de.seuhd.codeslop") }
            }
        }
        versionCatalogs {
            create("codeSlop") {
                library("models", "de.seuhd.codeslop", "code-slop-models").version(codeSlopVersion)
            }
        }
    }
}
```

The pattern includes the classifier, so that a request of IntelliJ for the sources jar asks for
`code-slop-models-<version>-sources.jar`, which the release does not have. Without the classifier, the request would get
the main jar under the name of the sources jar, which fails the dependency verification.

`gradle/verification-metadata.xml` must hold the SHA-256 checksum of the jar. A repository that verifies every
dependency adds a `component` for `de.seuhd.codeslop:code-slop-models`. A repository that does not verify its other
dependencies may trust every other artifact and check only this one:

```xml
<configuration>
   <verify-metadata>false</verify-metadata>
   <verify-signatures>false</verify-signatures>
   <trusted-artifacts>
      <trust group="^(?!de[.]seuhd[.]codeslop$).*$" regex="true" reason="..."/>
   </trusted-artifacts>
</configuration>
```

The jar does not contain its dependencies, and the Ivy repository does not give Gradle a list of them (ADR 008). The
repository must therefore declare PlantUML, the Alloy Analyzer, and the Kotlin standard library itself. A Kotlin build
already has the standard library, and a Java build must declare `org.jetbrains.kotlin:kotlin-stdlib` with at least the
version of `kotlin` in `gradle/libs.versions.toml` of the release. The jar runs on Java 17 or later.

## Without Gradle

The classpath must hold the jars of the library, the Alloy Analyzer, PlantUML, and the Kotlin standard library, and for
a statechart also the view classes of the repository. `TLA2TOOLS` names the jar of TLC, so the run does not need mise:

```sh
java -Djava.awt.headless=true -cp "$CLASSPATH" de.seuhd.codeslop.models.alloy.ClassDiagramKt \
    check src/main/alloy docs/class-diagrams --write-command="<the command with write>"
TLA2TOOLS=/path/to/tla2tools.jar java -cp "$CLASSPATH:target/classes" <the main class of the views> \
    check src/main/tla docs/statecharts target/statecharts --write-command="<the command with write>"
```

In `models/build.gradle.kts`, the statechart task runs the `main` function of the repository, and the class diagram task
runs the one of the library:

```kotlin
dependencies {
    implementation(codeSlop.models)
    implementation(libs.plantuml.mit)
    implementation(libs.alloy)
    // in a Java build: implementation(libs.kotlin.stdlib)
}

fun JavaExec.runClassDiagram(mode: String) {
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("de.seuhd.codeslop.models.alloy.ClassDiagramKt")
    jvmArgs("-Djava.awt.headless=true")
    args(mode, alloyModels.asFile.path, classDiagramDir.asFile.path)
}
```

The `main` function of the repository:

```kotlin
val VIEWS: Map<String, ChartView> = mapOf("Consumption" to ConsumptionView)

fun main(args: Array<String>) {
    runStatecharts(args, VIEWS)
}
```

To test a build of the library before its release, run `gradle localRelease` in code-slop-skill and pass
`-PcodeSlopReleases=file:///<path>/code-slop-skill/build/release` to the build of the repository. Put the checksum of
the local jar into `gradle/verification-metadata.xml` until the release, and then replace it with the checksum of the
release asset.
