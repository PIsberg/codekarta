# Gradle Plugin

Generates code-karta diagrams as part of a Gradle build, so a diagram is a build output rather than
something someone remembered to regenerate. It does what the [Maven plugin](MAVEN-PLUGIN.md) does,
with the same settings but one: `layout` is called `layoutEngine`.

Requires Gradle 8.5 or newer, running on Java 17 or newer. The `elk` layout needs Java 21; on 17 it
falls back to `simple` and logs a warning, exactly as the CLI does.

> **Not published yet.** The plugin is not on the Gradle Plugin Portal or Maven Central. To use it,
> install it from a checkout, and let your build look in the local Maven repository:
>
> ```bash
> ./mvnw install -DskipTests
> ./gradlew :code-karta-gradle-plugin:publishToMavenLocal
> ```
>
> ```kotlin
> // settings.gradle.kts
> pluginManagement {
>     repositories {
>         mavenLocal()
>         gradlePluginPortal()
>     }
> }
> ```

## Zero configuration

```kotlin
plugins {
    java
    id("se.deversity.codekarta") version "0.5.0"
}
```

```bash
./gradlew generateDiagrams
```

That draws a class diagram of `src/main/java` into `build/code-karta/class-diagram.svg`.

The task is not part of `build`. Add it where you want it, for example:

```kotlin
tasks.assemble { dependsOn(tasks.generateDiagrams) }
```

## Settings

Everything goes in a `codekarta { }` block. Each setting mirrors a CLI flag, so [`CLI.md`](CLI.md)
is the reference for what each one does to the diagram.

| Setting | Default | Notes |
|---|---|---|
| `input` | `src/main/java` | A file, a directory, or a `module-info.java`, as `file("...")`. The shape of the path selects the diagram type. |
| `outputDirectory` | `build/code-karta` | Created if missing. For committed diagrams, `layout.projectDirectory.dir("docs/diagrams")`. |
| `outputName` | derived | A plain file name. One with separators or `..` is ignored with a warning. |
| `format` | `svg` | `svg`, `json`, `mermaid` (`.mmd`, for Markdown) or `dot` (`.dot`, for Graphviz). |
| `layoutEngine` | `simple` | `simple` or `elk`, the CLI's `--layout`. Named differently because `layout` is Gradle's own, as in `layout.buildDirectory`. |
| `sequenceOnly` | `false` | |
| `stateMachine` | `false` | |
| `modulesOnly` | `false` | Set `input = rootDir` with it, in the root project. |
| `packagesOnly` | `false` | Which package uses which, with cycles framed. Not together with `sequenceOnly`, `stateMachine`, `modulesOnly` or `splitPackages`. |
| `splitPackages` | `false` | Mirrors the package tree under `outputDirectory`. |
| `includeTests` | `false` | Only matters when `input` is a project root rather than `src/main/java`: test source sets are skipped unless this is set. |
| `excludes` | empty | A set of patterns, `setOf("*Test")`. |
| `focus` | empty | A set of patterns, `setOf("OrderService")`: draw only what matches and what is next to it. An entry with its own replaces this one. Not for sequence and state diagrams, or with `splitPackages`. |
| `focusDepth` | `1` | How many steps away from `focus` to draw. |
| `maxDepth` | unbounded | |
| `maxMembers` | `6` | `0` shows every member, as `--max-members all` does. |
| `diagrams` | empty | Several diagrams from one task. See below. |
| `failOnEmpty` | `false` | Fail the build when a diagram has nothing to draw. Parsers never throw, so without it a source tree that failed to parse looks like an empty one. |
| `viewer` | `false` | After the diagrams, writes `viewer.html` into `outputDirectory`, browsing every `.svg` under it. See [`VIEWER.md`](VIEWER.md). |

To skip the task, use Gradle's own `enabled`, `onlyIf` or `-x generateDiagrams`.

## Several diagrams

Each entry is named after the file it writes, and takes every setting it does not set itself from the
block around it. `excludes` are the exception: an entry's own are added to those for all.

```kotlin
codekarta {
    outputDirectory = layout.projectDirectory.dir("docs/diagrams")
    excludes = setOf("*Test")
    diagrams {
        create("classes") { layoutEngine = "elk" }                       // docs/diagrams/classes.svg
        create("graph") { format = "json" }                              // docs/diagrams/graph.json
        create("domain") { input = file("src/main/java/com/example/domain") }
    }
}
```

With a `diagrams` block there is no extra default diagram.

## Up-to-date checks

The task runs again when a file it would read changes, appears or goes away, when a setting changes,
and when the output is gone or edited. It works with the configuration cache. It does not use the build cache:
the output directory may hold files of your own, which restoring from the cache would delete.

An unknown `layoutEngine` or `format`, `splitPackages` together with `modulesOnly` or `packagesOnly`, and
`packagesOnly` together with another mode, and a `focus` that matches nothing, fail the build with a message naming the diagram and the value.

## How this page is kept true

[`CodeKartaPluginTest`](../code-karta-gradle-plugin/src/test/java/se/deversity/codekarta/gradle/CodeKartaPluginTest.java)
runs real Gradle builds through TestKit, one of them on Gradle 8.5, and `GradlePluginDocTest` fails
when the table above and the extension disagree. `./gradlew test` runs both. `mvn verify` does not: the
Gradle API is not on Maven Central, so Gradle alone builds this module.

## Related

- [`CLI.md`](CLI.md) for what each flag does to the diagram.
- [`DIAGRAM-MODES.md`](DIAGRAM-MODES.md) for which input path produces which diagram.
- [`MAVEN-PLUGIN.md`](MAVEN-PLUGIN.md) for the same thing in a Maven build.
