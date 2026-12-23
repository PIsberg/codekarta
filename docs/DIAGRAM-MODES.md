# Diagram Modes

The input path decides the diagram type; flags refine it.

| Input | Mode | Output file |
|---|---|---|
| `module-info.java` | JPMS module diagram | `module-diagram.svg` |
| Directory | Class diagram | `class-diagram.svg` |
| Single `.java` file | Exception-flow sequence diagram | `<lowercase-classname>-sequence-diagram.svg` |
| Single `.java` file plus `--sequence-only` | Call-only sequence diagram | `<lowercase-classname>-sequence-diagram.svg` |
| Directory plus `--sequence-only` | Multi-file stitched sequence diagram | `sequence-diagram.svg` |
| File or directory plus `--state-machine` | State transition diagram | `<lowercase-classname>-state-machine-diagram.svg` or `state-machine-diagram.svg` |
| Directory plus `--modules-only` | Cross-module diagram | `modules-diagram.svg` |
| Directory plus `--packages-only` | Package dependency diagram | `package-diagram.svg` |

For rendered examples of each, see [`DIAGRAM-GALLERY.md`](DIAGRAM-GALLERY.md).

## Module Diagram

Parses a JPMS module descriptor into module and package nodes with `REQUIRES` and `EXPORTS` edges.

```bash
java -jar code-karta-cli/target/code-karta-cli-0.5.0-all.jar \
  --input example-shipping-system/src/main/java/module-info.java \
  --output example-shipping-system/diagrams
```

With `--modules-only` on a directory, the parser falls back to the build reactor — Maven
`<modules>` or Gradle `include(...)` — when the project declares no JPMS modules. Reactor
membership comes from the build files, never the directory layout: a directory holding a
`pom.xml` is not a module unless some aggregator lists it.

A Gradle composite build is drawn as one diagram. A build included with `includeBuild("shared")` is a
box `shared` with its projects as `shared:core`, and a dependency on `"com.acme:core:1.0"` becomes a
`REQUIRES` edge to it when `com.acme` is the project's group. The group is read from the project's build
script, from `allprojects` or `subprojects` in the included build's root script, or from its
`gradle.properties`; when it is set anywhere else, in a convention plugin for example, the boxes are
drawn without the edge. Dependencies through the build's version catalog, `gradle/libs.versions.toml`,
count too (`libs.acme.core`, `libs.bundles.shared`); a catalog declared in the settings script does not.
An included build outside the input directory is left out.

## Package Diagram

`--packages-only` draws a box for each package that declares a type and a `REQUIRES` edge to each
package it uses, labelled with how many times its code names a type of that package: a field, a
supertype, a `new`, an annotation, a static call. Packages that depend on each other, directly or in a
longer circle, share a frame titled `dependency cycle`.

```bash
java -jar code-karta-cli/target/code-karta-cli-0.5.0-all.jar \
  --input . --output docs/diagrams \
  --packages-only --layout elk --exclude se.deversity.codekarta.shipping.*,JdkTypes
```

The uses are read from the code, not from the imports, so an unused import does not count and a name
written in full does. A name that the source does not settle is left out, for example a member type
inherited from a class in another package. Types outside the input (the JDK, libraries) are not
drawn. With `--exclude`, a pattern can match a package (`com.example.util`) or types (`*Test`), whose
uses are then not counted either way.

## Class Diagram

Parses a directory of Java files into class and interface nodes with `EXTENDS`, `IMPLEMENTS`, and
`HAS` edges. Standard library types such as `String`, primitives, and common collections are
filtered out so diagrams focus on domain types.

Records and enums are drawn as classes marked `«record»` or `«enum»`: record components are their
fields and the source of their `HAS` edges, and both get `IMPLEMENTS` edges. Nested types are
nodes of their own, labelled with the enclosing type (`Calc.Inner`). Methods declared in records
and enums also appear in the sequence diagrams.

Classes are **automatically grouped by Java package** into nested compound blocks. Filter out
specific classes, packages, or frameworks with `--exclude`.

```bash
java -jar code-karta-cli/target/code-karta-cli-0.5.0-all.jar \
  --input example-shipping-system/src/main/java/com/karta/shipping/domain \
  --output example-shipping-system/diagrams
```

`--focus` draws the part around one class instead of the whole directory: the classes that match,
what they use and what uses them. It works on package and module diagrams too.

```bash
java -jar code-karta-cli/target/code-karta-cli-0.5.0-all.jar \
  --input . --output output --focus ParserSupport --focus-depth 1
```

Only the relationships that the diagram draws count as steps: in a class diagram a supertype or a
field, not a local variable or a call.

## Exception-Flow Sequence Diagram

Parses one Java file into method nodes and ordered call edges. The default file mode also includes
exception propagation and try/catch regions when the parser can identify them.

Read it from the top: each call tree opens with the name of its entry method, a bar on a lifeline
shows how long a method is active, and a red dashed `throws` arrow follows the call it comes out of.

```bash
java -jar code-karta-cli/target/code-karta-cli-0.5.0-all.jar \
  --input code-karta-cli/src/main/java/se/deversity/codekarta/cli/KartaCli.java \
  --output docs/diagrams
```

## Call-Only Sequence Diagram

Use `--sequence-only` when you want a cleaner call graph without exception-flow annotations.

```bash
java -jar code-karta-cli/target/code-karta-cli-0.5.0-all.jar \
  --input code-karta-input/src/main/java/se/deversity/codekarta/input/parser/CallSequenceParser.java \
  --output docs/diagrams \
  --sequence-only --exclude com.github.javaparser.*
```

## Multi-File Stitched Sequence Diagram

Directory input plus `--sequence-only` parses all `.java` files below the directory and uses
JavaParser symbol solving to stitch calls across files. The key difference from single-file mode:
a call like `inventoryService.checkStock()` resolves to `InventoryService.checkStock` and connects
to the node created when `InventoryService.java` is parsed, rather than dangling as an unowned node.

Point `--input` at a source root such as `src/main/java` when you need cross-package resolution.

```bash
java -jar code-karta-cli/target/code-karta-cli-0.5.0-all.jar \
  --input example-shipping-system/src/main/java/com/karta/shipping/core \
  --output docs/diagrams \
  --sequence-only
```

## State Transition Diagram

Use `--state-machine` for enum-backed workflow code. Enum constants become `STATE` nodes. The
parser recognizes switch cases that assign, return, or yield another enum constant, the arrow rules
of a switch expression (`return switch (s) { case NEW -> Status.PAID; ... }`, both branches of a
`?:` result included), plus explicit `transition(from, to, event)` calls.

A state variable is any field, local or parameter whose declared type is one of the input's enums,
whatever it is called (`status`, `phase`, `mode`); for `var` and other untyped cases, a name
containing `state` still counts. Given a directory, the parser reads every enum in the tree before
looking for transitions, so the enum can live in a file of its own. Both ends of a transition must
be constants of the same enum: a switch that maps one enum onto another is a conversion, not a
state change, and draws nothing.

A state's id is its enum, named relative to the package, plus the constant (`OrderStatus.PAID`,
`Shipment.State.CREATED`); the box shows the constant. Two enums that share a constant name stay
two machines. A bare constant (a switch label, a string in `transition(...)`) belongs to the enum
that declares both ends of the transition; when several do, the switch selector's or assigned
variable's declared type decides, then an enum declared in the same file, and otherwise nothing is
drawn.

```java
class Workflow {
  enum State { OPEN, REVIEW, CLOSED }

  void configure() {
    transition(State.OPEN, State.REVIEW, "submit");
    transition(State.REVIEW, State.CLOSED, "approve");
  }
}
```

```bash
java -jar code-karta-cli/target/code-karta-cli-0.5.0-all.jar \
  --input code-karta-cli/src/main/java/se/deversity/codekarta/cli/KartaCli.java \
  --state-machine --output docs/diagrams
```

The shipping fixture carries one file per detection pattern — see
[`EXAMPLE-PROJECT.md`](EXAMPLE-PROJECT.md).
