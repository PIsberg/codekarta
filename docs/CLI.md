# CLI Reference

```bash
java -jar code-karta-cli/target/code-karta-cli-0.5.0-all.jar \
  --input <path> \
  --output <dir> \
  [--output-name <file>] \
  [--format svg|json|mermaid|dot] \
  [--sequence-only] \
  [--state-machine] \
  [--modules-only] \
  [--packages-only] \
  [--split-packages] \
  [--include-tests] \
  [--viewer] \
  [--layout simple|elk] \
  [--exclude <patterns>] \
  [--focus <patterns>] \
  [--focus-depth <n>] \
  [--max-depth <depth>] \
  [--max-members <n>] \
  [--version]

java -jar code-karta-cli/target/code-karta-cli-0.5.0-all.jar --batch <file>
```

## Flags

| Flag | Default | Description |
|---|---|---|
| `--input <path>` | required, unless `--viewer` alone | Java source path to parse. The path determines the diagram type. A directory can be a source root, a module, or a whole repository checkout; see [Running against a whole repository](#running-against-a-whole-repository). |
| `--version`, `-V` | | Prints `code-karta <version>` and exits 0. Paste it into a bug report. |
| `--batch <file>` | | Runs every line of `<file>` as one command line, in order, in one JVM, and stops at the first line that fails, naming it (exit 1 for a bad line, 2 when the file cannot be read). Blank lines and `#` comments are skipped; arguments split on whitespace. Use it alone: it cannot be combined with other flags or nested. The repository regenerates its own diagrams this way from [`code-karta-cli/diagrams.txt`](../code-karta-cli/diagrams.txt). |
| `--output <dir>` | `./output` | Directory where the SVG file is written. Created if missing. |
| `--viewer` | off | Also writes `viewer.html` into `--output`: one self-contained page browsing every `.svg` under it, nested `--split-packages` trees included, with search, edge-type toggles, zoom and pan. The diagrams are embedded in the page, so it works opened from disk and offline. Without `--input` it rebuilds the viewer from what `--output` already holds. See [`VIEWER.md`](VIEWER.md). |
| `--output-name <file>` | derived | File name to write inside `--output`, instead of the name derived from the input (`class-diagram.svg` and friends). Lets several runs share one output directory. Must be a plain file name — a name with separators or `..` is refused. The run fails rather than write through a symbolic link already in `--output` under that name. |
| `--format svg\|json\|mermaid\|dot` | `svg` | `json` writes the parsed graph itself instead of a picture of it: nodes, edges, groups and layout coordinates, for feeding into your own tooling. `mermaid` writes Mermaid text (`.mmd`) to paste into a fenced `mermaid` block in Markdown, where GitHub, GitLab and MkDocs draw it inline and a change diffs as text; `dot` writes Graphviz DOT (`.dot`). Neither is laid out: Mermaid and Graphviz do that. CI parses every diagram kind in both formats with Mermaid 13.0.0 and Graphviz 16.1.2 (the `@hpcc-js/wasm-graphviz` 1.32.1 build); see [`QUALITY.md`](QUALITY.md). The derived file name takes the format's extension; an explicit `--output-name` is used as given. |
| `--sequence-only` | off | Emits only `CALLS` edges. For directory input, parses all Java files together into one stitched sequence graph. On a large code base a few calls can resolve differently from run to run, so the output is not always byte-identical: JavaParser's symbol solver breaks ties between equally applicable methods in an order that varies (#295). A single file, and code-karta-sized trees, are stable. |
| `--state-machine` | off | Emits `STATE` nodes and `TRANSITION` edges from enum constants, switch cases (including `case A -> B` arrow rules of a switch expression), state assignments, and `transition(from, to, event)` calls. |
| `--modules-only` | off | Cross-module diagram. Reads `module-info.java` when the project declares JPMS modules, and otherwise the build reactor — Maven `<modules>` (including those declared inside `<profiles>`) or Gradle `include(...)` — with `HAS` for aggregation and `REQUIRES` for intra-reactor dependencies, from `project(":x")` and type-safe accessors such as `projects.coreModel` alike. A build that Gradle includes with `includeBuild` is drawn too when it lies inside the input directory; see [`DIAGRAM-MODES.md`](DIAGRAM-MODES.md#module-diagram). |
| `--packages-only` | off | Package dependency diagram: one box per package, an edge to each package it uses, labelled with how many times its code names a type of the other, and a frame around packages that depend on each other in a cycle. See [`DIAGRAM-MODES.md`](DIAGRAM-MODES.md#package-diagram). Cannot be combined with `--sequence-only`, `--state-machine`, `--modules-only` or `--split-packages`. |
| `--split-packages` | off | Emits one diagram per package instead of one for the whole tree, mirroring the package structure under `--output`. Each diagram draws only the types declared directly in its package, not its subpackages; a reference into another package is kept, drawn as a plain stub box (class diagrams) or a call to that package's method (`--sequence-only`). With `--state-machine`, each package draws the transitions found in its own files, resolving enums declared anywhere in the tree. Cannot be combined with `--modules-only`, `--packages-only` or `--focus`. |
| `--include-tests` | off | Also read test source sets (`src/test`, `src/integrationTest`, `src/testFixtures`, `src/it`, any `src/*test*`) when `--input` is a project or repository root. Build output and VCS directories stay skipped. |
| `--layout simple\|elk` | `simple` | `simple` is the pure-Java BFS grid. `elk` uses Eclipse Layout Kernel layered layout and is better for larger graphs. Needs a Java 21 runtime: ELK's transitive `xtext.xbase.lib` is compiled for 21, so on Java 17 this falls back to `simple` and logs a warning. |
| `--exclude <patterns>` | off | Comma-separated patterns of classes or methods to exclude (e.g. `*Test,se.deversity.codekarta.util.*,Order*Service,Map`) to reduce visual clutter. A pattern is tested against both the simple and the qualified name; `*` matches any run of characters anywhere in it, and a pattern with no `*` matches the name or its trailing segments (`Map` matches `java.util.Map`). In single-file sequence diagrams it also drops calls on types imported from a matching package, such as a library's (`com.github.javaparser.*`). Applies in every mode: with `--state-machine` it drops enums or single states, with `--modules-only` modules. |
| `--focus <patterns>` | off | Draws only the classes, packages (`--packages-only`) or modules (`--modules-only`, `module-info.java`) that match, and what is next to them: what they use and what uses them. Patterns are comma-separated and match as for `--exclude`, so `Order*Service` and `com.example.order.*` both work. A focus that matches nothing is an error, exit 1. Not for sequence and state diagrams, or with `--split-packages`. |
| `--focus-depth <n>` | `1` | How many edges away from `--focus` to draw; `0` draws the matches alone. |
| `--max-depth <depth>` | off | Maximum call sequence depth to parse or stitch. |
| `--max-members <n>` | `6` | Field/method lines per class box before the rest collapse into `…(+N more)`. Constructors are listed first, but only in rows the methods leave free. Pass `all` or `0` to show every member. |
| `--help` | off | Prints CLI usage. |

The flag set here, `KartaCli.printUsage()`, and the `RunOptions` record are three copies of the
same list. `RunOptions` carries an `@AIKeepInSync` guardrail naming the other two, because
nothing in the build catches a flag that was added to one and not the others.

## Mistyped arguments

The CLI rejects what it does not understand instead of falling back to a default. An unknown flag,
a flag that needs a value and has none (or has another flag in its place), a `--layout` other than
`simple`/`elk`, a `--format` other than `svg`/`json`/`mermaid`/`dot`, and a non-number for `--max-depth`, `--focus-depth` or
`--max-members` each print `Error:` naming the argument, then the usage line, and exit with code 1.
Nothing is written. Layout and format names are case-insensitive.

An `--input` that does not exist is an error too, with exit code 2, and one that is a file other than a
`.java` source exits 1. A directory that holds nothing to draw is not: the run says that it skipped the
diagram and exits 0.

```
$ java -jar code-karta-cli-0.5.0-all.jar --input src --sequnce-only
Error: unknown argument '--sequnce-only'.
Usage: karta --input <path> ...
```

## Choosing flags

- `--packages-only` with a repository root as `--input` for a first look at an unfamiliar codebase: one
  diagram of how its packages depend on each other, and where they do so in a circle.
- `--split-packages` for the next look: one class diagram per production package, tests and generated
  code left out.
- `--focus OrderService` when the question is about one class: it, what it uses and what uses it. Add
  `--focus-depth 2` for one step more.
- `--include-tests` when the tests are what you want to see, for example which fixtures a suite
  shares.
- `--layout elk` for large graphs; the simple grid gets very wide.
- `--sequence-only` when exception propagation and try/catch regions are noise.
- `--state-machine` for enum-backed workflow code.
- `--exclude` to drop noisy types and methods at scale.
- `--output-name` to write several diagrams into one directory — derived names otherwise collide,
  forcing one output directory per diagram.
- `--max-members` to raise or disable the six-member compartment cap; the default suits a diagram
  of a large package, not one of five classes.
- `--format json` when the output is going into a tool rather than onto a page: an architecture
  rule that fails a build, a diff between two revisions, a report, or your own renderer. The schema
  is the IR itself, so it is the shape [`ARCHITECTURE.md`](ARCHITECTURE.md) documents, and it
  round-trips back into a `Graph`. Output is byte-identical across runs, so it can be committed and
  diffed the way the SVGs are.

## Running against a whole repository

`--input` accepts any directory, including the root of a checkout you did not write:

```bash
java -jar code-karta-cli-0.5.0-all.jar --input ~/src/some-project --output out --split-packages
java -jar code-karta-cli-0.5.0-all.jar --input ~/src/some-project --output out --modules-only
```

Every directory walk, for every diagram type, reads what ships and skips the rest:

| Skipped below `--input` | Why |
|---|---|
| `src/test`, `src/integrationTest`, `src/testFixtures`, `src/it`, any `src/*test*` | Test source sets. Pass `--include-tests` to keep them. |
| `target`, `build`, `out` | Build output, including generated sources. Only when a `pom.xml`, `build.gradle`, `build.gradle.kts` or `build.xml` sits beside it, so a Java package named `build` is still read. |
| any directory starting with `.` | `.git`, `.gradle`, `.idea` and similar. |
| `node_modules` | Vendored JavaScript dependencies. |

The `--input` directory itself is never skipped: `--input src/test/java` draws the tests.

Without this, pointing the CLI at this repository's own root drew 72 classes, roughly half of them
tests, test fixtures, and `HelpMojo` from `target/generated-sources`.

## Development invocation

Running from source instead of a built JAR: see [`BUILD.md`](BUILD.md).

## Output

SVG files are written to `--output`, or to `./output` when `--output` is omitted.

```text
output/
├── module-diagram.svg
├── class-diagram.svg
├── package-diagram.svg
├── kartacli-sequence-diagram.svg
├── kartacli-state-machine-diagram.svg
└── sequence-diagram.svg
```

The SVGs are self-contained and open directly in a browser or IDE. Rendered elements use stable
CSS classes such as `.node-rect`, `.edge-line`, and `.group-rect`; library users can pass a custom
stylesheet to `SvgRenderer.render(graph, css)` — see [`LIBRARY.md`](LIBRARY.md).

Recommended local ignore rules:

```gitignore
output/
target/diagrams/
build/diagrams/
```
