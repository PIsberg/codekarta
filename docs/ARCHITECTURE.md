# Architecture

code-karta is a compiler-style Java architecture mapping pipeline. Each stage does one job and exchanges only the shared `Graph` intermediate representation from `code-karta-core`.

```text
Java source
   |
   v
code-karta-input
   JavaParser-based source analysis
   Graph with nodes, edges, groups
   |
   v
code-karta-layout
   coordinate assignment
   same Graph with x, y, width, height
   |
   v
code-karta-render
   SVG generation
   |
   v
code-karta-cli
   command-line orchestration and file output
```

The dependency rule is strict: lower-level modules do not depend on higher-level modules, and sibling tiers do not call each other. `input` does not import `layout` or `render`; `layout` does not import `render`; `render` does not import parsers. The CLI is the composition layer.

## Modules

| Module | Responsibility | Depends on |
|---|---|---|
| `code-karta-core` | Graph IR model: `Graph`, `Node`, `Edge`, `Group`, node/edge enums, dimensions | none |
| `code-karta-input` | Parse Java source into a graph | `core`, JavaParser |
| `code-karta-layout` | Assign node coordinates and sizes | `core`, optional ELK |
| `code-karta-render` | Convert a laid-out graph to SVG | `core` |
| `code-karta-cli` | Parse flags, select parser/layout mode, write SVG files | all modules |

## Core IR

`code-karta-core` is the shared contract between every tier. It intentionally contains data only.

| Type | Purpose |
|---|---|
| `Graph` | Container for `nodes`, `edges`, and `groups`; includes helpers such as `addNodeIfAbsent` and `findNode`. |
| `Node` | A vertex with `id`, `type`, `label`, optional layout fields, and optional `properties`. |
| `Edge` | Directed relationship with `id`, `sourceId`, `targetId`, `type`, and optional `label`. |
| `Group` | Named cluster of node IDs, used for module/package boundaries and try/catch regions. A try/catch group sets `properties.owner` to the METHOD holding the `try` block (`Group.OWNER_PROPERTY`). |
| `NodeDimensions` | Central default dimensions used by layout/render code. |

Jackson omits null fields with `@JsonInclude(NON_NULL)`, so raw parser output stays compact until layout coordinates are assigned.

Example graph:

```json
{
  "nodes": [
    { "id": "shipping.Cargo", "type": "CLASS", "label": "Cargo", "x": 20, "y": 150, "width": 150, "height": 50 },
    { "id": "shipping.ShippingUnit", "type": "INTERFACE", "label": "ShippingUnit", "x": 220, "y": 20, "width": 150, "height": 50 }
  ],
  "edges": [
    { "id": "shipping.Cargo-implements-shipping.ShippingUnit", "sourceId": "shipping.Cargo", "targetId": "shipping.ShippingUnit", "type": "IMPLEMENTS" }
  ],
  "groups": [
    { "id": "package-shipping", "label": "shipping", "memberIds": ["shipping.Cargo", "shipping.ShippingUnit"] }
  ]
}
```

In a class diagram a type's node `id` is its qualified name (`shipping.Cargo`; just `Cargo` in the
default package) and its `label` is the simple name, so two `Config` classes in different
packages stay two nodes. A field or supertype reference resolves the way `javac` would: a
qualified name, then a single-type import, then the file's own package, then on-demand imports.
A simple name none of those settle resolves only if exactly one type in the input carries it;
otherwise no edge is drawn rather than a guessed one.

## Input Tier

`code-karta-input` uses JavaParser to analyze source files and populate the IR. `JavaSourceInputParser` is the facade used by the CLI and by most library users.

| Parser | Input | Nodes | Edges and groups |
|---|---|---|---|
| `ModuleInfoParser` | `module-info.java` | `MODULE`, `PACKAGE` | `REQUIRES`, `EXPORTS` |
| `ClassDiagramParser` | directory | `CLASS`, `INTERFACE` | `EXTENDS`, `IMPLEMENTS`, `HAS` edges, and `Group` (package clusters) |
| `ExceptionFlowParser` | one `.java` file | `CLASS`, `METHOD`, `EXCEPTION` | `CALLS`, `EXCEPTION_PROPAGATION`, try/catch `Group`s |
| `CallSequenceParser` | one `.java` file | `CLASS`, `METHOD` | ordered `CALLS` |
| `MultiFileSequenceParser` | source directory | `CLASS`, `METHOD` | ordered `CALLS`, cross-file callee IDs when symbol solving succeeds, or when the source names a type whose simple name is unique in the project |
| `StateMachineParser` | file or directory plus `--state-machine` | `STATE` | `TRANSITION` |
| `PackageDiagramParser` | directory plus `--packages-only` | `PACKAGE` | `REQUIRES` labelled with the number of uses, and a `Group` per dependency cycle |

The three sequence parsers share `METHOD` ids through `MethodIds`: `Owner.name`, or `Owner.name(String,int)` when the owner declares that name more than once; a constructor is `Owner.new` (label `new`, a keyword so no method can clash), suffixed the same way when there are several. A call is a method call, a method reference (`this::convert`, `processor::handle`, `Type::new`), or `new Type(...)` of a project type (declared in the same file for the single-file parsers, anywhere in the input for `MultiFileSequenceParser`). Parameter types are reduced to simple raw names so the id holds no dot after the owner's, and the label stays the plain name. Each type contributes only the methods and constructors it declares itself; a call made inside an anonymous class or a lambda counts for the method that declares it.

All three sequence parsers number calls through `CallOrder`: in the order they are written, with a call before the calls in its own arguments and after its receiver, so `open().use(arg())` is `open`, `use`, `arg`. JavaParser's own visitors go through a statement's parts by name instead, which put `else` before `then`, a loop's body before its condition and `catch` before `try`.

The single-file parsers have no symbol solver, so `ReceiverTypes` types a call's receiver from declarations, scoped as Java scopes them: a field (an enclosing class's included), record component, parameter, local, catch, for-each or pattern variable (`x instanceof Circle c`, `case Circle c`) gives its declared raw type, and `var` takes the type of `new T(...)`, of the method declared in the file it is assigned from, or of the elements it loops over. An untyped lambda parameter takes the element type when the lambda is handed to a collection, stream, optional or map whose type arguments the file declares (`orders.forEach(o -> o.ship())` with `List<Order> orders`). `matcher.find()` is then a call on `Matcher`, which the stdlib filter drops, and every `Repo` variable lands on one `Repo` lifeline. JDK types are recognised by their import, or by their package when written in full (`java.util.Properties`). For `import java.util.*;`, `import module java.base;` and the implicit `java.lang`, `JdkTypes` supplies the names from a committed list of the public types of Java 21, 25 and 27 together, so the result does not depend on the JDK that runs code-karta; a type the file declares, imports by name or has beside it in its package wins, as in Java. A call on a lambda parameter or pattern variable whose type cannot be read is left out; a `var` whose type cannot be read is drawn by its name.

`ClassDiagramParser` and `PackageDiagramParser` resolve type names through the same `TypeIndex` and `TypeScope`, with one difference. A class diagram links a name that the file's imports and package do not settle to the only type that carries it, since it is often drawn from part of a source tree; between packages that would be a dependency nobody wrote, so there the name is left out.

Dispatch rules:

```text
module-info.java              -> ModuleInfoParser
directory                     -> ClassDiagramParser
single .java file             -> ExceptionFlowParser
single .java file + sequence  -> CallSequenceParser
directory + sequence          -> MultiFileSequenceParser, selected by KartaCli
file/directory + state        -> StateMachineParser, selected by KartaCli
directory + packages          -> PackageDiagramParser, selected by KartaCli
```

The parsers are fault tolerant. Parse failures are logged and produce partial or empty graphs rather than crashing the pipeline.

Class diagrams filter obvious JDK types and primitives so associations stay focused on project types. Class and interface nodes can include `fields` and `methods` entries in `Node.properties`; the SVG renderer uses those properties for UML compartments. `fieldModifiers` and `methodModifiers` hold one line per member drawn, such as `private static` or `public abstract`: a visibility (`public`, `protected`, `package`, `private`), then `static` and `abstract` where they apply, with what an interface or an enum leaves implicit spelled out.

### Diagram Scaling Features
To support clean diagramming in large codebases, several architectural scaling constraints are supported:
*   **Package-Based Visual Clustering:** `ClassDiagramParser` automatically extracts package declarations and groups class nodes into nested `Group` blocks. These clusters are cleanly rendered by the compound routing engine, avoiding monolithic flat "hairballs".
*   **Configurable Filtering:** Dynamic class and method filtering is supported via `FilterMatcher`. Users can exclude unwanted frameworks, utility classes, or test classes using wildcard patterns (e.g. `*Test`, `se.deversity.codekarta.util.*`, `Order*Service`), tested against both simple and qualified names. `*` may appear anywhere and is matched without regular expressions, so a pattern cannot make matching backtrack. Every parser takes the patterns, including `StateMachineParser` (enums and states) and the two module parsers.
*   **Sequence Depth Limiting:** `MultiFileSequenceParser` supports depth-limited stitching. It performs a post-processing BFS from sequence entry points and prunes any nodes/edges exceeding a user-defined `--max-depth`. An entry point is a method no *other* method calls, so a recursive method still starts its tree; a cycle nothing outside calls starts from its first method in graph order. `SequenceDiagramRenderer` orders messages from the same entry points, and the two are kept in step with `@AIKeepInSync`.
*   **Focus:** `GraphFocus` cuts a class, package or module graph down to the nodes that match `--focus` and those at most `--focus-depth` edges away, in either direction. `KartaCli` runs it between parsing and layout.

State-machine parsing targets enum-backed workflow code. Enum constants become `STATE` nodes. Switch entries, state assignments, returns/yields, switch-expression arrow rules (`case A -> B`), and explicit `transition(from, to, event)` calls become `TRANSITION` edges. A directory is read in two passes, every enum first and then every file's transitions against all of them; state variables are recognised by declared enum type, and both ends of a transition must belong to one enum. When the graph holds states of several enums, each enum is a `Group`.

## Layout Tier

`LayoutEngine` is the layout contract:

```java
Graph layout(Graph graph);
```

Implementations mutate the same `Graph` instance and return it for chaining. They should set `x`, `y`, `width`, and `height` on every positioned node. The renderer skips nodes with missing coordinates, which lets partial graphs fail softly.

| Engine | Use case |
|---|---|
| `SimpleLayoutEngine` | Default pure-Java layout. Uses root discovery plus breadth-first depth levels and a row/column grid. With groups, each group is laid out as its own block and the blocks are packed side by side, so package frames never overlap. Predictable and dependency-light. |
| `ElkLayoutEngine` | Large or dense graphs. Uses Eclipse Layout Kernel layered layout for crossing reduction. Only its node positions are used; `SvgRenderer` routes the edges. Falls back to simple layout if ELK fails. |

Both engines size nodes for what the renderer will draw. `SvgRenderer` draws a class or interface with member compartments as tall as its members need, whatever height layout assigned, so each engine reserves `RenderedSize.estimateHeight(node)` (package-private in `code-karta-layout`): the compartment height for a node with `fields` or `methods`, otherwise `NodeDimensions.DEFAULT_HEIGHT`. `SimpleLayoutEngine` uses it as the row pitch, and `ElkLayoutEngine` gives it to ELK as the node height. Layout may not reference render, so the formula mirrors `SvgRenderer.computeCompartmentHeight`; `@AIKeepInSync` names the pair, and `RenderedOverlapTest` lays out the same wide classes with both engines and fails if any two boxes overlap at their rendered height.

`ElkLayoutEngine` sets `DIRECTION = DOWN` on the root and on every compound (package) node. ELK does not inherit the option, so without the second setting the members of a package were laid out in one row. Spacing is set on both for the same reason: 60px between nodes and 90px between layers, because ELK's default of 20px left 4px between plain boxes for an edge and its label. A compound's padding is the frame `SvgRenderer` draws around it: 28px on top for the package title and 16px on the other sides, plus 16px below because a plain box is drawn 86px tall and laid out as 70.

CLI selection:

```bash
--layout simple
--layout elk
```

## Render Tier

`SvgRenderer` converts a laid-out `Graph` into a self-contained SVG string:

```java
String svg = new SvgRenderer().render(graph);
String themed = new SvgRenderer().render(graph, cssOverride);
```

Rendering behavior:

| Graph content | Renderer behavior |
|---|---|
| Class/module graph | UML-like boxes, edges routed around them, groups, arrow markers |
| `METHOD` nodes plus integer-labelled `CALLS` edges | Delegates to `SequenceDiagramRenderer` |
| `STATE` nodes plus `TRANSITION` edges | Rounded state nodes with labelled transition arrows; a dot in a state transitions only leave, a double border on one they only enter |
| Node `properties.fields` or `properties.methods` | Renders UML compartments in a monospace font, member types in a softer colour than names; a shortened line has the whole text as a tooltip |
| Node `properties.fieldModifiers` or `properties.methodModifiers` | UML marks on the member with the same line number: `+` `#` `~` `-` before the name, static underlined, abstract in italics. Mermaid gets the same marks, with `$` for static and `*` for abstract |
| `Group` entries | Renders bounding regions |
| Several kinds of box, or any edge | A legend strip below the drawing, with a sample of each kind of box and edge drawn. A sequence diagram has one when it draws exceptions or try/catch frames |
| Missing node coordinates | Skips those nodes safely |

`EdgeRouter` decides where the edges of a class, module or state diagram run, from the boxes as they are drawn, so both layout engines get the same treatment and the IR carries no bend points. An edge attaches to the side facing the other box, and edges sharing a side are spread along it, up to 24px apart, in the order of the boxes they lead to. It is a straight line when that is clear of every other box. Otherwise `RoutingGrid` finds a way along lines beside the boxes, preferring few bends and lines no other edge uses. The search is bounded per diagram; an edge with no way round, or past the bound, is drawn straight. A label moves along its edge until it is clear of every box and earlier label, and stays in the middle when no such place exists. The canvas fits what is drawn, at least 320px wide, and its `viewBox` starts below zero when a frame or an edge does.

`SequenceDiagramRenderer` derives participant lanes from method node IDs and ignores node coordinates, so `KartaCli` skips layout for an interaction graph rendered to SVG (not for `--format json`, which carries coordinates). `MermaidRenderer` and `DotRenderer` (`--format mermaid|dot`) write diagram source text and never need layout. It renders ordered messages, self-calls, exception propagation arrows, and try/catch frames when present. Each call tree starts with a row naming its entry method, with a line between one tree and the next. An activation bar spans everything a method does, from the call that starts it to its last call, and is nested when the method's lifeline is already active. A `throws` arrow follows the call it comes out of. A label longer than 40 characters loses its last parameters and keeps the full text as a tooltip; lanes are 220px apart, or wider where a label between neighbours needs it. Above 1,500px the headers are repeated under the lifelines, marked `data-node` instead of `id`. A frame encloses the calls its `owner` method makes to the group's members; a group without an owner falls back to every call to them.

### Colours and the dark theme

`Palette` holds every colour drawn. The SVG elements carry the light values as attributes, for programs that know no CSS variables, and the default stylesheet maps each to a variable such as `--karta-bg`, `--karta-surface`, `--karta-text` or `--karta-interface`. A page that inlines a diagram can set them: `svg { --karta-bg: #ffffff; }`. The dark values apply inside an element of class `dark`, and follow the reader's system when the SVG is opened on its own or through `<img>`. A CSS override passed to `render` replaces the default stylesheet, the variables and the dark theme included. `DiagramDetailsTest` fails for a colour that is drawn but missing from `Palette`, and for dark text below a 4.5:1 contrast.

### Svg Interactive Capabilities
`HtmlViewerRenderer` builds the single-page diagram viewer (`viewer.html`, written by `--viewer`) from a list of rendered SVGs, embedding each as data so the page works from disk; see [`VIEWER.md`](VIEWER.md). It relies on structured markup in every rendered SVG:
*   **Stable CSS Classes:** Elements are styled using `.node-rect`, `.edge-line`, `.group-rect`, and other standard class names.
*   **Edge Metadata:** Rendered edges carry a `data-type` attribute (e.g. `data-type="CALLS"`, `data-type="EXTENDS"`) corresponding to the `EdgeType` or relationship enum. The diagram viewer's sidebar toggles query these selectors to hide or show relationships dynamically.
*   **Node Text & Search:** Nodes contain readable labels that are queried by the viewer's real-time search engine. When a search query is active, non-matching nodes are dimmed to 15% opacity and edges that touch no match to 8%.

All user-visible text is XML escaped. SVG elements use stable CSS class names, including `.node-rect`, `.node-label`, `.edge-line`, and `.group-rect`.

## CLI

`KartaCli` wires the three tiers together:

```text
parse flags
create output directory
parse input path into Graph
layout Graph
render SVG
derive deterministic filename
write output file
```

Public API:

```java
Path run(Path inputPath, Path outputDir) throws IOException
Path run(Path inputPath, Path outputDir, boolean sequenceOnly) throws IOException
Path run(Path inputPath, Path outputDir, boolean sequenceOnly, String layout) throws IOException
Path run(Path inputPath, Path outputDir, boolean sequenceOnly, String layout, boolean stateMachine) throws IOException
```

Output naming:

| Input | Output |
|---|---|
| `module-info.java` | `module-diagram.svg` |
| directory | `class-diagram.svg` |
| directory plus `--sequence-only` | `sequence-diagram.svg` |
| `.java` file | `<lowercase-classname>-sequence-diagram.svg` |
| directory plus `--state-machine` | `state-machine-diagram.svg` |
| directory plus `--packages-only` | `package-diagram.svg` |
| `.java` file plus `--state-machine` | `<lowercase-classname>-state-machine-diagram.svg` |

## Example Diagrams

The repository keeps generated examples in `docs/diagrams/` and `example-shipping-system/diagrams/`.

![Core class diagram](diagrams/class-diagram.svg)

![KartaCli sequence diagram](diagrams/kartacli-sequence-diagram.svg)

![Module diagram](diagrams/module-diagram.svg)

Regeneration:

```bash
mvn verify -DskipTests
./gradlew :code-karta-cli:generateDiagrams
```

Skip generation:

```bash
mvn verify -DskipTests -DskipDiagrams=true
./gradlew :code-karta-cli:generateDiagrams -PskipDiagrams
```

## Extension Points

| Goal | Approach |
|---|---|
| Add a diagram type | Add or extend an input parser that emits the existing `Graph` IR. |
| Add a layout algorithm | Implement `LayoutEngine`; keep dependencies out of input/render modules. |
| Add an output format | Create a renderer that depends only on `code-karta-core`. |
| Add a language | Implement a parser that maps that language into `Node`, `Edge`, and `Group`. |
| Theme SVG output | Set the `--karta-*` variables on an inlined SVG, or pass a CSS override to `SvgRenderer.render(graph, css)`. |
| Add framework-aware grouping | Extend input parsers to emit `Group` entries from annotations or package rules. |

When extending the project, preserve the IR boundary. New analysis belongs in input, spatial decisions belong in layout, visual decisions belong in render, and orchestration belongs in cli.
