# code-slop-models

The library `code-slop-models` runs TLC and the Alloy Analyzer and draws statecharts and class diagrams with PlantUML,
so that a Gradle build on the JVM follows the rules of `plugins/code-slop/rules/models.toml`. A repository that uses it
keeps its models, the views of its charts, a `main` function that passes the views to the library, and the tests that
check the models against its code. `docs/models/jvm.md` shows how such a test finds the code that belongs to each part
of a model, and ADR 008 records how a repository gets the library.

How the build follows the rules:

- M2: `checkStatecharts` fails when an INVARIANT breaks, and the conformance test runs each `check` of an Alloy model.
- M4: `checkStatecharts` and `checkClassDiagrams` regenerate each diagram and fail when a committed one differs.
- M5: The view of a chart implements `ChartView`.
- M7 and M8: The replay test runs `Tlc.check` and replays each step of the `StateGraph`. `nextActions`,
  `functionNames`, and `annotatedActions` read both sides of the mapping.
- M11 and M12: The conformance test reads the model with `AlloyModel` and compares its sigs, fields, and `bounds` with
  the code.

## What the library holds

- `de.seuhd.codeslop.models.statechart`:
  - `runStatecharts(args, views)` checks each model of `views` with TLC, writes its report, and writes or checks its
    chart;
  - `ChartView`, the words of a chart, and `TlaValue` with `int`, `bool`, `string`, and `items`, which read the
    variables of a `ModelState`;
  - `Tlc`, `javaCommand()`, and `tla2tools()`, which run TLC in a separate JVM and return the state graph and the broken
    rules, and `nextActions`, `functionNames`, and `annotatedActions` for the mapping of a replay test.
- `de.seuhd.codeslop.models.alloy`:
  - `main` (`ClassDiagramKt`) writes or checks the class diagram of each Alloy model in a directory;
  - `AlloyModel` reads a model with its class sigs, enum sigs, and `bounds`, and runs its commands.
- `de.seuhd.codeslop.models`: `renderSvg` and `isCurrent`, which render a PlantUML source and compare a committed
  diagram by the source that its SVG embeds.

`tla2tools()` takes the jar from the environment variable `TLA2TOOLS`, or else from `mise where http:tla2tools`, so the
repository pins TLC in its `mise.toml` with the `http:` backend and a checksum.

## Commands and options

```text
statechart <write|check> <model directory> <chart directory> <work directory> [--write-task=<task>]
class-diagram <write|check> <model directory> <diagram directory> [--write-task=<task>]
    [--model-name-in=title|caption] [--value-sigs=<sig>,<sig>]
```

- `--write-task` names the Gradle task in the message about a diagram that differs. The defaults are
  `:models:statecharts` and `:models:classDiagrams`.
- `--model-name-in=caption`, the default, names the file of the Alloy model in the caption of the class diagram, and
  `title` puts it after the title, as in Coffee Kitty.
- `--value-sigs` names the sigs that stand for values rather than classes. The default is `Text,Number,Bool,Instant`.

## Gradle

The jar has no dependencies, so the repository declares PlantUML and the Alloy Analyzer next to it. In
`gradle/libs.versions.toml`:

```toml
[versions]
code-slop = "2026-11"

[libraries]
code-slop-models = { module = "de.seuhd.codeslop:code-slop-models", version.ref = "code-slop" }
```

In `settings.gradle.kts`, next to Maven Central. A repository with optional models declares the repository only when it
includes the subproject:

```kotlin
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
                    patternLayout { artifact("[revision]/[artifact]-[revision].[ext]") }
                    metadataSources { artifact() }
                }
            }
            filter { includeGroup("de.seuhd.codeslop") }
        }
    }
}
```

`gradle/verification-metadata.xml` holds the SHA-256 checksum of the jar. A repository that verifies every dependency
adds a `component` for `de.seuhd.codeslop:code-slop-models`. A repository without dependency verification trusts every
other artifact and checks only this one:

```xml
<configuration>
   <verify-metadata>false</verify-metadata>
   <verify-signatures>false</verify-signatures>
   <trusted-artifacts>
      <trust group="^(?!de[.]seuhd[.]codeslop$).*$" regex="true" reason="..."/>
   </trusted-artifacts>
</configuration>
```

In `models/build.gradle.kts`, the statechart task runs the `main` function of the repository, and the class diagram task
runs the one of the library:

```kotlin
dependencies {
    implementation(libs.code.slop.models)
    implementation(libs.plantuml.mit)
    implementation(libs.alloy)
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

To test a build of the library before its release, run `gradle :models:localRelease` in code-slop-skill and pass
`-PcodeSlopReleases=file:///<path>/code-slop-skill/models/build/release` to the build of the repository. Its checksum
goes into `gradle/verification-metadata.xml` until the release, and then the checksum of the release asset replaces it.
