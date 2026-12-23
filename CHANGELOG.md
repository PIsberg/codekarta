# Changelog

All notable changes to code-karta are documented here.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project
adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

Entries before 0.3.0 were backfilled from git history and the GitHub release notes, so they
summarise each release rather than reproducing every commit. The `Full changelog` compare link on
each version heading is the complete record.

## [Unreleased]

### Added

- **`--focus <patterns>` draws the part of a diagram around some classes, packages or modules**: what matches,
  what it uses and what uses it, `--focus-depth` steps away (1 unless given). A focus that matches nothing is an
  error. Both plugins have it as `focus` and `focusDepth`.
- **`--packages-only` draws which package uses which.** One box per package, an edge to each package it uses with
  the number of uses, and a frame around packages that depend on each other in a cycle. For a code base too large for a
  class diagram: all of the JDK's `java.base` is 2699x4248px, where its class diagram is 2789x233605px. Both plugins
  have it as `packagesOnly`. Mermaid flowcharts draw groups as subgraphs. `RunOptions` gains a component; its
  previous constructor still compiles, deprecated in favour of the builder.
- **Source written for Java 22 to 27 is read in full.** The parsers stopped at Java 21, so a module
  import, a statement before `super(...)` or an unnamed `_` was a syntax error. A compact
  source file (methods without a class) is drawn as the class the compiler makes of it, named after the file,
  and single-file sequence diagrams recognise JDK types behind `import module java.base;`, as well as those
  added after Java 21.
- **`--modules-only` draws Gradle composite builds.** A build included with `includeBuild` inside the input
  directory is drawn with its projects, and a dependency on its `group:name` coordinates as an edge, written
  out or through `gradle/libs.versions.toml`. A
  single-project build that includes others now has a diagram. (#299, #351)
- **Class boxes show visibility, static, abstract and constructors.** `+`, `#`, `~` and `-` before a member,
  static underlined and abstract in italics, in SVG, and Mermaid's own marks for them. Constructors
  come first, in rows the methods leave free, so they never push a method into "+N more". JSON keeps its
  `fields` and `methods` lines, apart from the constructors, and gains `fieldModifiers` and
  `methodModifiers` with one line per member. (#345)
- **A Gradle plugin**, `se.deversity.codekarta`, with the Maven plugin's settings, up-to-date checks and
  configuration cache support. It is not published yet: `docs/GRADLE-PLUGIN.md` shows how to install it
  from a checkout. (#298)
- **Dark diagrams.** Every colour is a CSS variable (`--karta-bg`, `--karta-text`, ...) with a dark value,
  used inside an element of class `dark` and, for an SVG opened on its own or shown through `<img>`,
  when the reader's system is dark. The viewer's dark theme uses them instead of inverting the
  diagram. (#316)
- **State diagrams mark where a machine starts and ends**, with a dot and a double border. When several
  enums are drawn, each has its own frame, which is a `Group` in JSON and a cluster in DOT. (#316)
- **The legend names the kinds of boxes too**, and is one strip instead of a box of at least 76px.
  Sequence diagrams with exceptions or try/catch frames have one. (#316)

### Changed

- **The warning about an oversized diagram gives advice that works.** It named `--max-depth` whatever was drawn, which
  only does something to a call sequence. It now names the flags that narrow the kind of diagram at hand.
- **An `--input` that does not exist fails the run.** The CLI said "Skipped generating a diagram" and exited 0,
  so a script with a mistyped or moved path went on without its diagram. It now exits 2, and 1 for a file that is
  not `.java`. A directory with nothing to draw still exits 0, and `KartaCli.run` is unchanged.
- **Members in class boxes are easier to scan**: a monospace font, types in a softer colour than names,
  and the whole line as a tooltip where it is shortened. (#316)
- **Sequence diagrams show who is calling.** Each call tree starts with the name of its entry method and
  is separated from the one before, and an activation bar spans everything a method does instead of
  26px at each callee. Diagrams over 1,500px tall repeat the participant headers at the bottom. (#314)
- **`throws` arrows sit next to the call they come out of**, instead of after the last call of the
  diagram, in SVG and Mermaid. An arrow back to a caller names the exception: the
  `EXCEPTION_PROPAGATION` edge now carries `throws IOException` as its label in every format, its id
  includes the exception type, and a caller that calls twice gets one edge, not two. (#314)
- **Class, module and state diagrams are as large as their content**, with a minimum width of 320px
  instead of 960x560. The `viewBox` can start below zero, where a package frame or an edge does. (#315)
- **`--layout elk` leaves room for edges and package titles**: 60px between boxes and 90px between
  layers, instead of ELK's 20px. (#315)

### Fixed

- **Java files that are not UTF-8 are drawn.** One Latin-1 letter in a comment lost every type in the file. A
  file that is not valid UTF-8 is now read as Latin-1.
- **Code left out because of a syntax error is reported.** Class, state, module and single-file sequence
  diagrams were drawn from the part of a file that parsed, without a word about the rest; now a warning names the
  file and the line. `--sequence-only` on a directory did warn, but threw the whole file away; it now draws
  the part that parsed too.
- **Windows directory junctions are not followed**, like symbolic links. One that pointed back up the tree
  made the run go round without end, and one that led out of the input directory was read. (#354)
- **JDK types from a wildcard import are left out of single-file sequence diagrams**, like those imported
  by name: `Properties` with `import java.util.*;`. So is every type of `java.lang`, where a short list
  was used before. A project type of the same name that the file declares, imports by name or has in
  its package is drawn, `Process` for example, which was always dropped. (#339)
- **Calls in sequence diagrams are numbered in the order they are written.** An `else` branch was drawn
  before its `then` branch, a loop's body before its condition, `catch` and `finally` before `try`,
  `switch` cases before the value they switch on, and the receiver of a call after its arguments. This
  held for single files and directories. A call still comes before the calls in its own arguments. (#338)
- **Edges go around boxes instead of through them** in class, module and state diagrams, with both
  layout engines. Edges sharing a side of a box attach at separate points, a single edge to the next
  box is a straight line, and a transition from a state to itself is a loop. On picocli's class diagram
  12 of 22 edges crossed an unrelated box (5 with `--layout elk`); now none does. (#315)
- **Edge labels no longer overlap each other or a box**, and a package title has its own band above
  the first class. (#315)

- **A class has one lifeline in directory sequence diagrams.** A static call the symbol solver could
  not resolve was drawn under the simple name, next to the qualified one. (#314)
- **Long message labels no longer run through the next lifeline.** Lanes widen to fit, and a label
  over 40 characters is shortened, with the full text as a tooltip. (#314)
- **Single-file sequence diagrams no longer draw lifelines for variable names or inline JDK types.**
  An untyped lambda parameter (`o -> o.ship()`) takes the element type of the collection, stream,
  optional or map it comes from when the file declares it, and the call is left out otherwise.
  `instanceof`, `switch` and record pattern variables take their declared type. JDK types written in
  full (`java.util.Properties`) and nested ones (`Map.Entry`) are filtered like imported ones, while a
  project type of the same simple name stays. Two variables of one name in different blocks or
  `case` branches keep their own types, and a nested class sees the fields of the classes around it. (#313)
- **`Owner::method` is drawn as a call in directory sequence diagrams even when the symbol solver cannot
  resolve it**, as `this::method` already was. Resolving a reference handed to a library method could
  succeed in one JVM and fail in another, so the same sources drew one call more or less. (#313, #295)
- **`--exclude` with a package pattern reaches imported types in single-file sequence diagrams.**
  `--exclude com.github.javaparser.*` had no effect there, because participants carry simple names. (#313)

## [0.5.0] - 2026-12-18

### Known issues

- **`--sequence-only` on a directory of a large code base is not always byte-identical between
  runs.** JavaParser (3.29.0 included) builds a type's method candidates in a `HashSet` of fresh,
  identity-hashed declarations, and breaks ties between equally applicable methods by that order,
  so a few calls (an override against the method it overrides, same-arity overloads, an ambiguous
  call that sometimes resolves) can land differently from run to run: 1 to 8 of about 7,900 calls
  on guava's `collect` package. Single files and code-karta-sized trees are stable. The fix
  belongs upstream; see #295.

### Fixed

- **`--format mermaid` state diagrams draw their labels literally in Mermaid 13.** Mermaid 13 reads
  state names and transition labels as Markdown, so `__INIT__` was drawn `INIT` and `[s](p)` as a
  link, `s`. `*`, `[`, a backtick, a backslash and an underscore at the edge of a word are now entity
  codes there; `IN_TRANSIT` is written as before. Found by the parse check when Mermaid was bumped.
- **The release key check accepts the key as keys.openpgp.org serves it.** That server withholds an
  unverified user ID, which gpg reports as an invalid key, so `check-signing-key.sh --public`
  failed on a key Maven Central accepts. A revoked key served that way still fails.
- **`--format mermaid` class diagrams parse.** Every field line (`n0 : id: long`) was rejected
  by Mermaid 11 and 12: Mermaid reads the first colon as the member separator and fails on a
  second, so any class diagram with a field failed to render in Markdown. A colon in member text is
  now the entity code `#58;`, drawn as a colon. Found by the new parse check (below). In the same
  pass: a method's return type is written as Mermaid expects (`run() void`, drawn `run() : void`,
  where it was drawn `run() : : void`); generics are entity-coded angle brackets instead of `~T~`,
  which cannot carry the comma of `Map<K, V>`; a `(` in a field line (the `…(+N more)` overflow
  line) no longer moves it under methods; and flowchart edge labels are quoted, so a bracket in one
  no longer opens a node shape. (#293)

### Added

- **CI parses `--format mermaid` and `--format dot` output with the real parsers.** The job
  "Mermaid and DOT output parse" runs Mermaid 13.0.0 and Graphviz 16.1.2
  (`@hpcc-js/wasm-graphviz` 1.32.1, pinned in `scripts/format-check/package-lock.json`) over every
  diagram kind: `TextFormatSamplesTest`'s fixtures, each also with labels full of quotes,
  semicolons, hashes, brackets, pipes and colons, and the CLI's output for every line of
  `diagrams.txt` plus whole-tree class, sequence and module runs, 48 files in all. It fails when a
  file is rejected, when nothing was found, or when one of the four Mermaid kinds is missing.
  Dependabot bumps the parsers weekly. (#293) The fixtures are also drawn (Mermaid in jsdom,
  Graphviz to SVG), and each must show every label a reader should see, such as `run() : void` and
  `Map<String, List<Item>>`: two of the defects fixed above parsed cleanly and only showed when
  drawn. (#305)
- **`--batch <file>`: many diagrams from one JVM.** Each line of the file is one command line, run
  in order; the batch stops at the first failing line and names it. The repository's own
  regeneration uses it: `code-karta-cli/diagrams.txt` is now the single list of the 13 runs that
  `mvn verify` and Gradle's `generateDiagrams` each used to copy by hand (about 230 lines of
  exec executions and a second Kotlin list), run in one JVM instead of 13. (#279)
- **`--version` / `-V` and `RunOptions.builder()`.** The CLI prints `code-karta <version>`, filled in at
  build time by both builds, so a bug report can say which jar it was. `RunOptions.builder()` and
  `toBuilder()` are the recommended way to construct options: a new option adds a builder method,
  where each one so far added a canonical-constructor component and a deprecated overload. The
  builder validates through the constructor, so it accepts and rejects the same values. (#278)
- **The corpus gates cover every diagram mode.** `run-corpus.py` ran only the default class
  diagram over the four pinned projects; `corpus.json` now gives each project extra modes with their
  own floors (`--sequence-only`, `--state-machine`, `--split-packages`, `--layout elk`, where each
  has something to find), each checked for exit 0, no parser warnings, its floor and byte-identical
  reruns, and `--modes` runs a subset. `JdkCorpusTest` adds an ELK run and a `--sequence-only` run
  over 24 core collection files on every build. The first run found that sequence output is not
  stable between runs on the larger projects (#295); those combinations wait for the fix. Class-mode
  floors rose to the measurement. (#276)
- **`--format mermaid` and `--format dot`.** Mermaid text (`.mmd`) for diagrams that live in
  Markdown, where GitHub, GitLab and MkDocs draw a fenced `mermaid` block inline and a change diffs
  as text; Graphviz DOT (`.dot`) for Graphviz pipelines. The Mermaid kind follows the graph:
  `sequenceDiagram` (in the order the SVG draws), `stateDiagram-v2`, `flowchart TD` for modules,
  `classDiagram` with members otherwise; DOT boxes packages as clusters. Neither is laid out.
  Also in the Maven plugin's `<format>`; new library API `MermaidRenderer`, `DotRenderer`. (#275)
- **`--viewer` writes a self-contained HTML viewer over the diagrams.** `viewer.html` in
  `--output` browses every `.svg` under it, nested `--split-packages` trees included, with search,
  edge-type toggles, zoom and pan, and a dark theme. Each SVG is embedded in the page, so it works
  opened from disk and offline: the hand-written viewer read sibling files, which browsers block
  over `file://`, listed six fixed diagrams, and loaded Google Fonts. `--viewer` without
  `--input` rebuilds the viewer from what `--output` holds; the Maven plugin takes
  `<viewer>true</viewer>`. Each SVG is rebuilt from an allowlist of SVG drawing elements before it
  is shown, and a Content-Security-Policy lets only the viewer's own script (by SHA-256) run and
  nothing load; links are not followed when collecting the SVGs. `docs/diagrams/viewer.html` is now generated.
  New library API: `HtmlViewerRenderer`, `KartaCli.writeViewer`. (#274)

- **A repository root works as `--input`.** Every directory walk, for every diagram type and for
  `--split-packages`, now goes through one walker (`SourceTree`) that skips test source sets
  (`src/test`, `src/integrationTest`, `src/testFixtures`, `src/it`, any `src/*test*`), build
  output (`target`, `build`, `out`, only when a build file sits beside it), hidden directories
  such as `.git`, and `node_modules`. Pointed at this repository's root, the class diagram
  previously drew 72 classes, roughly half of them tests, fixtures and generated `HelpMojo`.
  The `--input` directory itself is never skipped, so `--input src/test/java` still draws tests.
- `--include-tests` (CLI), `includeTests` / `karta.includeTests` (Maven plugin, goal level and per
  `<diagram>`) to read test source sets as well. `RunOptions` gains an `includeTests` component;
  the nine-component constructor is kept and deprecated.

### Changed

- **JavaParser 3.28.2 to 3.29.0 resolves more calls, so sequence diagrams can change.** In
  `docs/diagrams/sequence-diagram.svg` calls that landed on a stand-in `MethodIds` lifeline now
  reach the real class. A committed `--sequence-only` diagram may regenerate with a diff.
- **Dependencies at their latest stable releases.** Shipped: JavaParser 3.29.0, Jackson 2.23.1, ELK
  0.12.2, Xtext 2.45.0. Build and test only: VibeTags 1.5.0, Error Prone 2.54.0, PMD 7.30.0,
  Checkstyle 14.5.0, SpotBugs plugin 4.10.5.0, JaCoCo 0.8.16, PIT 1.31.0, Surefire 3.7.0,
  exec-maven-plugin 3.8.0, Groovy 6.0.1, ArchUnit 1.5.1, HtmlUnit 5.10.0, Gradle 9.9.4, and Maven
  3.9.16 in `./mvnw`. The Maven plugin still runs on Maven 3.9.11 and newer.
- **The HTML viewer is tested in a browser.** `HtmlViewerBrowserTest` opens a generated viewer
  from a `file://` URL in headless HtmlUnit and drives it: diagram switching, search, edge-type
  toggles, deep links, and the SVG sanitizer against a hostile diagram, with every alert collected.
  Removing the sanitizer, or only its event-handler check, fails it. HtmlUnit 5.10.0 is a new
  test-scope dependency of `code-karta-render`, in both builds and in the parity check. (#291)
- **The CLI rejects arguments it does not understand, and exits 1.** An unknown flag (a misspelt
  `--sequnce-only` used to produce a class diagram), a valued flag with no value, an unknown
  `--layout` (`elkk` became `simple`) or `--format`, and a non-number for `--max-depth` or
  `--max-members` (previously a warning) now print an error naming the argument and the usage
  line, and exit 1 without writing anything. `RunOptions` rejects an unknown layout or format with
  `IllegalArgumentException` and stores both lower-case, so the Maven plugin fails the build on
  `<layout>elkk</layout>` or `<format>png</format>` instead of drawing something else. Anyone
  passing extra arguments that used to be ignored will see the run fail. (#231)
- **Sequence diagrams type interfaces as `INTERFACE`.** Both sequence parsers typed every
  declaration `CLASS`, so `--sequence-only --format json` disagreed with the class diagram about
  what an interface is. An interface's lifeline now keeps its place and is drawn with the
  interface header (`«interface»`, blue) the class diagram already uses. (#237)
- **State-machine node ids carry their enum.** A state's id is now `OrderStatus.PAID` (the enum
  named relative to its package, so a nested one is `Shipment.State.PAID`) instead of `PAID`; the
  label is still the constant. Two enums sharing a constant name (`OrderStatus.ACTIVE`,
  `Mode.ACTIVE`) were one node joining two machines; they are now two. This changes the ids in
  `--state-machine --format json` output and the `<g id>` attributes of state-machine SVGs. A
  bare reference that two enums could both explain, and that neither the switch selector's type
  nor the file settles, now draws nothing instead of an arbitrary edge. (#239)
- **Class diagram node ids are qualified names.** A type in a named package now has the id
  `a.Config` instead of `Config` (default-package types keep the simple name); the label is still
  the simple name. This changes the `id`, `sourceId`, `targetId` and group `memberIds` values in
  `--format json` output and the `<g id>` attributes in class-diagram SVGs, so a committed diagram
  regenerates with a diff. Ids now match the qualified ids `MultiFileSequenceParser` already
  emitted for sequence diagrams. (#226)
- A directory input no longer reads test source sets, generated sources under `target/` or
  `build/`, or anything under a hidden directory. Inputs that were already a source root such as
  `src/main/java`, which is the Maven plugin's default, draw exactly what they drew before.
- **Coverage floors raised to what the tests now measure.** The render module killed 24% of its
  mutants while executing 95% of its lines; new geometry tests for both renderers pin computed
  coordinates and markup and take it to 90.0%. The CLI's `main` now delegates to
  `KartaCli.execute(args, out, err)`, which returns the exit status, and its tests cover every
  branch, taking the module from 45.7% to 96.7% line coverage and 92.7% of mutants killed. Floors
  are raised for render (line 0.95, mutation 85), cli (0.92, 88), input (0.82, 72) and the Maven
  plugin (0.88, 65); measurements are in `docs/QUALITY.md`. (#273)

### Fixed

- **Repository hygiene.** Seven build outputs under `example-shipping-system/build/` (class files and a
  Gradle compilation cache), committed before `.gitignore` covered them, are no longer tracked, and a
  CI step fails if any `build/` or `target/` file is tracked again. `SECURITY.md` named 0.3.x as the
  supported line after 0.4.0 shipped; it now says 0.4.x, and `SecurityPolicyTest` checks the table
  against the version being built. The README's "Java 21+" badge now says what
  `docs/COMPATIBILITY.md` does: runs on Java 17+, builds with JDK 21 to 25. (#280)
- **A Maven `<diagram>` can switch a goal-level flag off.** `Diagram`'s flags were primitive
  booleans OR-ed with the goal level, so `<stateMachine>false</stateMachine>` in a `<diagram>` could
  not cancel a goal-level `true`. They are now unset-or-set: unset inherits, set wins either way, for
  `sequenceOnly`, `stateMachine`, `modulesOnly`, `splitPackages` and `includeTests`. `Diagram`'s
  getters for them are now `getX()` returning a nullable `Boolean`. (#277)
- **`--modules-only` reads type-safe Gradle accessors and Maven profile modules.** A Gradle build
  using `implementation(projects.coreModel)` drew no `REQUIRES` edges, only `project(":core-model")`
  counted; and a module listed only inside a Maven `<profile>` was not part of the reactor. (#277)
- **Parallel edges, group frames and sequence layout.** Two edges between the same nodes in the
  same direction (`billingAddress` and `shippingAddress` from `Order` to `Address`, or two
  transitions between one pair of states) drew one path with the second label painted over the
  first; each further one now bows 26px further out. `SimpleLayoutEngine` placed nodes by depth
  alone, so the frame drawn around a package swallowed other packages' classes; with groups it
  now lays out each group as a block of its own and packs the blocks side by side. And
  `--sequence-only` ran layout (ELK, with `--layout elk`) for an SVG renderer that discards
  coordinates; it now skips it, except for `--format json`. `SvgRenderer.isInteractionGraph` is
  public. (#272)
- **Sequence diagrams draw method references and constructors.** All three sequence parsers
  visited method calls only, so `items.forEach(this::convert)`, `processor::handle` and
  `Type::new` drew nothing, a constructor's own calls were invisible, and so was
  `new OrderValidator(...)`. Method references are now ordered `CALLS` like calls; a constructor
  is a method with the id `Owner.new` (label `new`, suffixed like an overload when a class has
  several); and `new` of a project type is a call to that constructor. "Project type" means
  declared in the same file for single-file diagrams and anywhere in the input for
  `--sequence-only` on a directory, so `new ArrayList<>()` stays out. A constructor's declared
  exceptions propagate in exception-flow diagrams like a method's. (#271)
- **Class diagrams draw a HAS edge for every field shape.** Field targets came from slicing the
  type string, so `List<? extends Cargo>`, `Consumer<? super Port>`, `Optional<List<Port>>` and
  `Map<OrderId, List<Cargo>>` produced no edge at all (or, for the map, none to the key), and
  `Berth primary, secondary;` produced one edge for `primary` only. Targets now come from the
  declared type's syntax tree: array components, wildcard bounds and every type argument at any
  depth, one edge per variable. A domain container such as `Repository<Order>` now also gets an
  edge to `Order`. `rawType` and `innerGenericType` stay public. (#270)
- **`--state-machine` reads switch-expression arrow rules.** `return switch (s) { case NEW ->
  Status.PAID; ... }` and `s = switch (s) { ... }`, the idiomatic Java 14+ transition table,
  produced no transitions: the rule's value is neither a return, a yield nor an assignment, so the
  CLI declined the diagram with "No state transitions found". Arrow rules of a switch expression
  are now transitions, both branches of a `?:` result included. (#269)
- **Single-file sequence diagrams name receivers by type.** `CallSequenceParser` and
  `ExceptionFlowParser` used a variable's name as the receiver of a call on it, so
  `requested.isBlank()` and `matcher.find()` drew lifelines called `requested` and `matcher`
  (the stdlib filter knows type names, not variable names), and `options` and `RunOptions`, or
  `graph` and `jpms`, split one type over several lifelines. Receivers now take the declared
  type of the field, parameter, local, catch or for-each variable, or of a `var` assigned from
  `new T(...)` or a local method. Call targets change accordingly, from `svc.execute` to
  `Service.execute`, in SVG and `--format json` alike. (#268)
- **Try/catch frames stay around the try block.** A frame listed the methods called inside one
  method's `try`, and the renderer framed every call to those methods from anywhere in the
  diagram, so a shared helper stretched frames across unrelated classes: 10,118px tall in
  `docs/diagrams/sequence-diagram.svg`. Try/catch groups now carry `properties.owner`, the method
  holding the `try`, and only that method's calls are framed; a group without one, from older
  JSON, is drawn as before. `--sequence-only` on a directory no longer adds try/catch frames at
  all, as its documentation already said; single-file exception-flow diagrams keep them. (#267)
- **`--exclude` works as documented.** The package form from `--help`,
  `se.deversity.codekarta.util.*`, excluded nothing: class diagrams and single-file sequence
  diagrams tested only a type's simple name. Both names are tested now, so package patterns and
  qualified names (`a.Node` without `b.Node`) work, and an edge to an excluded type goes with it.
  A `*` inside a pattern (`Order*Service`, `com.example.*.internal.*`) used to fall through to
  exact equality; it now matches anywhere, without a regular expression. `--state-machine` and
  `--modules-only` ignored `--exclude` altogether; it now drops enums or states, and modules.
  (#266)
- **Sequence diagrams keep overloads apart and leave nested classes' methods where they are.**
  All three sequence parsers collected methods with a recursive search, so a nested class's
  methods were drawn a second time on the enclosing class's lifeline and an anonymous class's
  methods (the `visit` of a `VoidVisitorAdapter`) appeared as methods the enclosing class never
  declared. Every overload also shared one `Owner.name` id: their call sequences merged, sequence
  numbers collided, and delegation between overloads (`run(a, b)` to `run(a, b, c)`) drew as a
  self-call. An overloaded method's id now carries its parameter types, `Owner.run(Path,Path)`
  (the label stays `run`); a type contributes only the methods it declares; calls inside an
  anonymous class or lambda still count for the enclosing method. Anyone matching `METHOD` ids
  in `--format json` output will see the suffix on overloaded names. (#265)
- **`--modules-only` no longer reads build files outside `--input`.** The Gradle reader followed
  `include("../x")` and `include(":..:x")` out of the root (a crafted `settings.gradle.kts` drew,
  and read the build file of, a directory beside the checkout), and both the Maven and Gradle
  readers checked containment lexically, so a module directory that is a symbolic link out of the
  tree passed. Paths are now checked as spelled and after following links, and an escaping one is
  skipped with a warning. (#264)
- **`--output-name` is honoured with `--output .`.** The name was checked by comparing the
  normalised file's parent with `--output`, and `./alpha.svg` normalises to `alpha.svg`, which
  has no parent, so a plain name fell back to the derived one. (#264)
- **The CLI and Maven plugin refuse to write a diagram through a symbolic link.** A link already in
  `--output` under the diagram's name redirected the write, or for a dangling link created a file,
  wherever it pointed. The run now fails with an `IOException` naming the link. (#264)
- **`--sequence-only` no longer searches `node_modules`, `.git` or build output for source
  roots.** The symbol solver's roots came from a raw directory walk, the last one in the input
  tier that did not go through `SourceTree`. It now prunes the same directories every other walk
  does, test source roots kept so calls into test-only types still resolve. On this repository's
  root the walk went from a median 152 ms to 5 ms, and 3 roots, copies under
  `code-karta-maven-plugin/target`, are no longer handed to the solver. (#198)
- **`--split-packages` draws each package once.** Each package's diagram parsed its directory
  recursively, so a parent package's diagram repeated every subpackage, and the top-level one was
  the whole tree again. Each diagram now draws only the types declared directly in its package;
  the tree is parsed once, so a reference into another package becomes a stub box, and in
  `--sequence-only` the symbol solver is anchored at the input root, so calls into other packages
  resolve instead of being dropped. With `--state-machine`, each package draws the transitions
  found in its own files, with enums resolved across the whole tree (#246).
  `--split-packages --modules-only`, which had no meaning, is now rejected. (#232, #246)
- **Maven plugin: a relative `<input>` or `<output>` in `<diagram>` is relative to the module.**
  It resolved against the directory `mvn` was started in, so in a reactor build run from the root
  the input was not found and output went under the reactor root, a directory the configuration
  never named. Relative values now resolve against the module's basedir, as the goal-level
  `input` and `outputDirectory` always did. (#233)
- **Parallel builds (`mvn -T`) no longer corrupt diagrams.** The class diagram, state machine,
  module and single-file sequence parsers each shared one static `JavaParser`, which is not safe
  for concurrent use, while the Maven plugin declares `threadSafe = true`. Two modules parsed at
  once could throw an `AssertionError` out of JavaParser, past the parsers' own fault tolerance,
  or return a partial or empty graph with no warning. In a test that runs 32 parses on 8 threads,
  32 of 32 went wrong for every one of those parsers; each parse run now creates its own
  parser, and all 32 match the serial result. (#225)
- **Types that share a simple name across packages are no longer merged.** `a.Config` and
  `b.Config` used to become one box with the later file's members, sitting in both package
  groups, with every edge to either type landing on it and nothing logged. They are now separate
  nodes, and a field or supertype reference resolves through the file's package and imports; a
  simple name that two input types share and nothing disambiguates draws no edge rather than a
  wrong one. (#226)
- **Records, enums and nested types are drawn.** The class diagram showed a record or enum as an
  empty box with no relationships, and never showed nested types at all. Records now list their
  components as fields, with `HAS` edges from them; records and enums get `IMPLEMENTS` edges,
  their methods, and a `«record»` / `«enum»` stereotype; fields in an enum body get `HAS` edges;
  and member types are nodes with the id `pkg.Outer.Inner` and the label `Outer.Inner`, resolved
  from inside and outside their outer type. The sequence parsers (`--sequence-only`, the
  single-file and stitched multi-file modes) now visit methods declared in records and enums,
  so calls into and out of them are no longer dropped. On the issue's six-file fixture the class
  diagram went from 1 edge to 7 and the stitched sequence from 1 call to 5. (#227)
- **State machines are found in the two most common layouts.** A field named `status`, `phase` or
  anything else without "state" in it was never treated as a state variable, and in directory
  mode a file was skipped unless it declared the enum itself, so an `OrderStatus.java` beside an
  `Order.java` holding the transitions gave "No state transitions found". State variables are
  now recognised by declared enum type (the name rule stays as the fallback for `var`), and a
  directory is read in two passes: every enum first, then every file. Both ends of a transition
  must now be constants of one enum, so a switch that maps one enum onto another no longer
  draws edges between two machines. (#228)
- **A recursive method no longer erases its call tree.** Sequence diagrams and `--max-depth`
  both start from "methods with no incoming call", and a method that calls itself has one, so a
  tree reachable only through a recursive method rendered as headers with 0 messages, and
  `--max-depth 3` on a depth-2 tree kept 0 edges. Self-calls no longer count, and a cycle
  nothing outside calls (`a -> b -> a`) starts from its first method in graph order. (#229)
- **`--layout elk` no longer stacks class boxes on top of each other.** ELK reserved a fixed 70px
  for every node while `SvgRenderer` draws a class with member compartments as tall as its
  members need, so three 505px boxes were laid out on a 90px pitch. ELK now reserves the rendered
  height, from the same estimate `SimpleLayoutEngine` already used (now shared, in one place).
  Package groups also lay their members out top to bottom: `DIRECTION = DOWN` was set on the root
  only, so a chain inside a package came out as one row. (#230)

## [0.4.0] - 2026-08-30

### Changed

- Dependency updates: PMD 7.26.0 to 7.27.0, maven-enforcer-plugin 3.6.2 to 3.6.3, Maven plugin
  tools 3.15.1 to 3.15.2, maven-invoker-plugin 3.9.0 to 3.10.1, Groovy 4.0.28 to 5.0.8 (a major
  bump; it only runs the invoker integration-test scripts, which pass unchanged), and PIT 1.25.9
  to 1.30.0. Jackson, JavaParser, JUnit, ELK, Xtext, Checkstyle, Error Prone, JaCoCo, SpotBugs,
  ArchUnit, JSpecify and VibeTags were already at their latest stable releases; the pre-release
  lines offered for the compiler, source, surefire and plugin plugins (4.0.0-beta/3.6.0-M1) and
  Maven 4.0.0-rc are not taken, and the Maven 3.9.x API pin is deliberate and documented in the
  parent pom.
- `COMPATIBILITY.md` moved to `docs/COMPATIBILITY.md`, joining the rest of the documentation;
  only the GitHub community-health files, the agent briefings and `llms.txt` stay in the root.
  All links and mentions were updated, and `docs/README.md` now indexes it.

### Added

- **`code-karta-maven-plugin`, with a `karta:generate` goal.** Diagram generation now binds into
  a consumer's Maven build instead of requiring a hand-run jar. The parameters and a copyable
  `<plugin>` block are in `docs/MAVEN-PLUGIN.md`, and `PluginDescriptorTest` compares the
  version documented there against the generated plugin descriptor, so the docs cannot name a
  stale version without failing `mvn verify`. The goal is exercised by `maven-invoker-plugin`
  integration tests that run it from real Maven builds, including an aggregator-skip and a
  fail-on-empty case.

- A parser evaluation suite that runs against Java nobody here wrote. Parsers never crash by
  contract, which makes a parsing regression silent: the graph gets smaller and every test still
  passes. `JdkCorpusTest` now parses the building JDK's own `src.zip` on every build (135 files
  of `java.util`, measured 138 nodes on JDK 21, floor at 110), and a weekly workflow runs
  `scripts/run-corpus.py` over four projects pinned by commit (guava, picocli, junit5,
  jackson-databind) with per-project node floors.

- **`--format json`, and `JsonRenderer` for library callers.** code-karta could only produce SVG,
  which is a dead end for tooling: an architecture rule that should fail a build, a diff between
  two revisions, a report, or a consumer's own renderer all need the graph, not a drawing of it.
  `JsonRenderer` writes the IR verbatim, including layout coordinates when a layout engine has
  run, and it round-trips back into a `Graph`. Output is byte-identical across runs, which two
  tests pin: `HashMap` iteration order and `DefaultPrettyPrinter`'s platform line separator would
  each have broken it silently, and `KartaCli.run`'s idempotence rests on it.

  This also puts the Jackson dependency to work. All four model classes carried Jackson
  annotations and no `ObjectMapper` existed anywhere in `src/main`, so until now the dependency
  was pure supply-chain surface with nothing behind it.

- `RunOptions` gained a `format` component and `withFormat`. The previous eight-argument
  constructor is kept and delegates with the format defaulted to `svg`, so existing callers
  compile and link unchanged.

- Javadoc on the public API of `code-karta-core`. It had none: zero `/**` blocks across all seven
  model classes, in the module every library consumer imports, while the release profile published
  a javadoc jar built with `doclint=none`. `Graph`, `Node`, `Edge`, `Group` and the package
  documentation now state the things the signatures do not, including the null-coordinate contract
  between layout and render, that duplicate node ids are permitted and the first wins, that edge
  endpoints need not resolve, and what `Edge.label` means per edge type. `InputParser` and
  `JavaSourceInputParser` document the fault-tolerance contract and its consequence: an empty
  graph does not distinguish "nothing to draw" from "nothing parsed".
- `doclint` is now `all,-missing` instead of `none`, so a broken `@link`, a wrong `@param` name or
  malformed HTML fails the release build. Confirmed by breaking a reference deliberately: the
  build fails with "reference not found". `-missing` is deliberate, so the gate does not demand a
  comment on every accessor and get switched off again.

- Both build wrappers now pin the distribution they will run by SHA-256
  (`distributionSha256Sum`). Without it a wrapper executes whatever bytes come back from its
  distribution URL, on every developer machine and every CI runner. The Maven value was derived
  by fetching `apache-maven-3.9.11-bin.zip`, checking it against the SHA-512 that
  `downloads.apache.org` publishes over TLS, and hashing the file that matched; the Gradle value
  is the one Gradle publishes at `<distributionUrl>.sha256`. Verified in both directions: a wrong
  sum fails with "Failed to validate Maven distribution SHA-256", and a fresh download with the
  correct sum succeeds. CI also runs `gradle/actions/wrapper-validation` against the committed
  `gradle-wrapper.jar`, which is a binary every build executes before any other check.

- **All five modules now compile for Java 17** instead of 21, so an application still on 17 can
  both depend on the library and run the CLI jar. Nothing in the codebase used a language or API
  feature past 17; the 21 floor was inherited rather than required. Verified end to end rather
  than by the compiler flag alone: a new `java17` CI job compiles a consumer with JDK 17 and runs
  it on JDK 17, runs the shipped fat jar on JDK 17, and asserts every jar carries class file major
  version 61. Locally the same consumer ran on JDK 17.0.5 and produced the same 11170-byte SVG as
  on 21.

  One runtime caveat, documented in `docs/COMPATIBILITY.md` and `docs/CLI.md`: ELK's transitive
  `org.eclipse.xtext.xbase.lib` is compiled for Java 21 in every published version, so on a Java
  17 runtime `--layout elk` falls back to the simple layout and logs a warning.

- A Maven wrapper (`./mvnw`, pinned to 3.9.11). `mvn clean verify` on Maven 3.8.6 fails with a
  bare `PluginIncompatibleException`, because the SpotBugs plugin declares a 3.8.9 prerequisite
  and nothing in this repository declared a minimum. CI and the docs now use the wrapper, so
  contributors and CI run the same Maven.
- A `maven-enforcer-plugin` toolchain gate. `requireMavenVersion [3.8.9,)` and
  `requireJavaVersion [21,26)` fail in `validate` with a message naming the toolchain, instead
  of surfacing later as a SpotBugs plugin error or a JaCoCo instrumentation error that both read
  like defects in this repository. Verified in both directions: green on JDK 21, and red on
  JDK 26 with the intended message. This closes the follow-up noted in the 0.3.0 entry below.

- `LICENSE` (MIT). The repository had no license file at all. GitHub reported the license as
  `null` and an automated OSS review had nothing to read, which is a hard stop for adoption in
  most companies regardless of what the README badge claimed.
- `SECURITY.md`, with a threat model, supported versions and private vulnerability reporting.
- `CONTRIBUTING.md`, `CODE_OF_CONDUCT.md` (Contributor Covenant 2.1), issue forms and a pull
  request template.
- `COMPATIBILITY.md` (now `docs/COMPATIBILITY.md`), stating what counts as public API, what does not, and what a version bump
  is allowed to break. Previously a consumer had to infer the boundary from the source.

### Fixed

- **Graph construction was O(n²).** `Graph.findNode` and `Graph.addNodeIfAbsent` were
  `nodes.stream()` linear scans, and they are called once per class, method and call site by every
  parser and once per node by both layout engines, at 24 sites. Both are now backed by an id
  index. Measured on the same machine, JDK 21, 20,000 nodes:

  | | scan | indexed |
  |---|---|---|
  | 20,000 `addNodeIfAbsent` | 1417 ms | 9 ms |
  | 20,000 `findNode` | 7492 ms | 1 ms |

  Scaling matters more than the absolute numbers: doubling 10k to 20k took `findNode` from 407 ms
  to 7492 ms, an 18x rise for 2x the input. The index is derived state, rebuilt whenever the node
  list length changes, so nodes added or removed through `getNodes()` are still found. Replacing
  an element in place, or removing one and adding another between lookups, is not covered and is
  documented as unsupported.

- **`ElkLayoutEngine` did not fall back on the failures ELK actually produces.** Its javadoc
  promises a transparent fallback to `SimpleLayoutEngine` "for any reason", but it caught only
  `Exception`. ELK resolves its algorithms through `ServiceLoader`, so its two realistic failures
  are `ServiceConfigurationError` (a shaded jar that did not merge `META-INF/services`) and
  `LinkageError` (a dependency built for a newer JDK than the runtime) and both are `Error`s that
  went straight through. On a Java 17 runtime this is the normal case, not an edge case, because
  `org.eclipse.xtext.xbase.lib` is compiled for 21. The catch is now
  `Exception | LinkageError | ServiceConfigurationError`; `OutOfMemoryError` and other Errors
  still propagate, which a test pins. Three regression tests were written first and confirmed red
  before the fix.

- **The published `code-karta-cli` artifact could not be used as a dependency.** The shade
  plugin was generating a dependency-reduced pom that replaced the real one, and because the
  shaded jar is an attached `all` classifier rather than the main artifact, the reduced pom
  stripped the four compile dependencies the unshaded main jar actually needs. Verified against
  Maven Central: `code-karta-cli-0.3.0.pom` declares three dependencies, all of them `test` or
  `provided` scope, and none of `code-karta-core`, `-input`, `-layout` or `-render`. Declaring
  `code-karta-cli` as a Maven dependency therefore resolved a jar of three classes with nothing
  to run them against. `createDependencyReducedPom` is now `false`, the generated file is
  untracked and ignored, and a CI step fails if it returns. Affects 0.1.0, 0.2.0 and 0.3.0; the
  fat jar (`-all` classifier) was never affected.

- The declared license disagreed with itself. `pom.xml` declared Apache-2.0 while the README
  badge showed MIT, so the three artifacts published to Maven Central (0.1.0, 0.2.0, 0.3.0)
  carry an Apache-2.0 declaration that was never the intent. The project is MIT; `pom.xml` now
  says so, and the next release corrects the published metadata.
- The Maven Central badge linked to the 0.1.0 artifact page rather than the artifact.

## [0.3.0] - 2026-08-23

### Changed

- VibeTags annotation processor 1.0.3 to 1.1.1. 1.0.4 was prepared upstream but never tagged or
  published, so this repository moves from 1.0.3 straight to the 1.1.x line and picks up both sets
  of changes. 1.1.1 fixes a missing `Platform.GEMINI_GRANULAR` arm in the upstream renderer
  registry, which matters here because this repository opted into Gemini granular rules in #75.
  1.1.1 changes generated output, so the committed guardrail files under `.claude/rules/`,
  `CLAUDE.md` and `GEMINI.md` are regenerated in the same change.
- VibeTags 1.1.1 to 1.2.5 (#97 and this release). Generated output is byte-identical to 1.2.0:
  `mvn clean verify` regenerated `CLAUDE.md`, `GEMINI.md`, `llms.txt`, `.claude/rules/` and
  `docs/diagrams/` with no diff, and the Gradle regeneration matched.
- Dependency updates over the whole 0.2.0 to 0.3.0 range: Checkstyle 13.9.0 to 14.0.0 (#105,
  #110), Jackson 2.22.1 to 2.22.2 (#106, #109), JUnit 6.1.2 to 6.1.3 (#82), JaCoCo 0.8.13 to
  0.8.15 (#88), SpotBugs Maven plugin 4.10.3.0 to 4.10.4.0, JSpecify 1.0.0 to 1.0.1 (#76),
  PIT 1.25.8 to 1.25.9 (#80), ArchUnit (#78, #90), CycloneDX Maven plugin (#77), the Shadow
  Gradle plugin 9.6.0 to 9.6.1 (#91), and the GitHub Actions: cache (#93), setup-java (#94),
  CodeQL to v4.37.8 (#70, #104), Scorecard (#69), harden-runner (#102).
- The Gradle wrapper moves from 9.5.1 to 9.7.1. `./gradlew wrapper` rewrites
  `gradle-wrapper.properties` from its own defaults, which resets `retries` to 0. That is the
  single-CDN-blip failure this file's own Fixed entry below describes, so the bump restores
  `retries=3` and `retryBackOffMs=2000` explicitly.
- SpotBugs Maven plugin 4.10.4.0 requires Maven 3.8.9 or newer. Nothing in this repository
  declares a minimum Maven version, so on an older Maven the build now fails with the plugin's
  own message rather than a version check. See the follow-up issue linked from the release PR.
- PMD 7.26.0, Error Prone 2.50.0, JavaParser 3.28.2 and ELK 0.12.0 were already at their latest
  releases. Xtext stays at 2.43.0: the only newer version published is the 2.44.0.M3 milestone.

### Added

- An indexed VibeTags root (#74), so an agent session no longer loads every module's guardrails
  up front. A `.vibetags-root-index` marker keeps the always-on safety tier (`@AILocked`,
  `@AICore`, `@AIAudit`) inline in `CLAUDE.md` and indexes the rest into 26 per-module files
  under `<module>/.claude/rules/`, which load when a matching source file is opened. Root
  `CLAUDE.md`: 537 lines to 137. Verified against the tree: 137 lines, marker present, 26 rule
  files.
- This changelog. Release history previously lived only in GitHub Releases.
- `scripts/check-build-parity.py`, run as its own CI job, fails the build when `pom.xml` and
  `build.gradle.kts` name different versions. They had already drifted on `main`: the Gradle
  build resolved jspecify 1.0.0 and junit 6.1.2 against a pom that said 1.0.1 and 6.1.3, so the
  two CI jobs were testing different dependency sets. A version that cannot be read from either
  file fails too, so a rename cannot pass as agreement.
- A `gradle` ecosystem entry in `dependabot.yml`. Only `maven` and `github-actions` were declared,
  which is why the Gradle build had no way to keep up.
- JaCoCo line-coverage reporting and a per-module floor. Measured: core 100%, layout 96.1%,
  render 95.8%, input 82.7%, cli 45.0%, overall 83.5%.
- A mutation-score floor per module, and a CI job that runs PIT. The `mutation` profile had
  existed for months with no workflow referencing it. Measured: core 100%, layout 76.4%,
  input 68.1%, cli 34.5%, render 24.1%, overall 49.7% of 1203 mutants.
- A CI step asserting that regeneration is idempotent and committed. `KartaCli.run` is documented
  as producing byte-identical SVG, and downstream repositories commit its output, but nothing
  checked it.
- `.gitattributes`, so generated files have the same bytes regardless of which OS built them.

### Fixed

- `build.gradle.kts` no longer puts `mavenLocal()` ahead of Maven Central unconditionally; it is
  opt-in via `-PuseMavenLocal`. An artifact present only because it was built on the local
  machine could satisfy the build, which is how a bump to an unpublished VibeTags 1.0.4 passed
  locally while being unresolvable from Central.
- CI ran `mvn clean test` and then `mvn clean verify -DskipTests`, so the second clean discarded
  the first run's output and no run ever executed the tests and the static-analysis gate
  together. It is now one `mvn -B clean verify`.
- The push trigger now includes `chore/**` and `docs/**`; branches with those prefixes got no CI
  until a pull request opened.
- Source files walked from disk are sorted. `Files.walk` returns entries in a filesystem-defined
  order — NTFS by name, ext4 with `dir_index` by hash — and no walk site sorted, so the same
  source tree produced one node order on Windows and another on Linux. `KartaCli.run` was
  idempotent per machine, not across machines, which is the case that matters when downstream
  repositories commit the generated SVGs. Found by the new idempotency step on its first run.
- `gradlew` and `example-shipping-system/gradlew` are committed executable. CI was running
  `chmod +x` to compensate, which is also a papercut when cloning on Linux or macOS.
- The Gradle wrapper retries its distribution download (`retries=0` meant a single CDN blip
  failed the job) and the example job caches the distribution instead of fetching it every run.

## [0.2.0] - 2026-07-31

Five defects reported by a downstream repository that generates and commits code-karta diagrams,
plus one found while verifying the fix against it.

No published signature changed. `KartaCli.run(...)` gained a `RunOptions` overload; the existing
overloads remain and delegate to it.

### Added

- `--modules-only` reads Maven `<modules>` and Gradle `include(...)`, not just JPMS. A reactor
  without a `module-info.java` previously produced `Graph is empty`. `HAS` edges carry
  aggregation, `REQUIRES` carries dependencies on siblings inside the same reactor;
  dependencies outside it are dropped. `module-info.java` still wins when both are declared.
  Poms are parsed with entity resolution off, since the input is somebody else's build file.
- `--output-name <file>` names the output file. Every class diagram was previously called
  `class-diagram.svg`, so N diagrams needed N output directories. The name is treated as data
  rather than as a path: anything that would land outside `--output` is refused and the derived
  name is used instead.
- `--max-members <n>|all` exposes the `...(+N more)` compartment cap, previously a private
  constant fixed at 6.
- `--split-packages` emits one diagram per package.
- A warning when the rendered diagram is too large to read, measured against the rendered canvas.

### Fixed

- Generated SVGs end with a newline and carry no trailing whitespace, so `end-of-file-fixer` and
  `trailing-whitespace` hooks no longer rewrite every regenerated file. Both renderers assert this
  line by line. **This changes the bytes of every generated diagram**: regenerating after
  upgrading shows one diff per file, and is stable after that.
- A relative `--input` normalised the root pom to the bare path `pom.xml`, whose parent is `null`,
  so every `<module>` looked unreadable and the Gradle fallback quietly produced a
  plausible-looking diagram instead.
- The layout wraps a depth level instead of emitting one unbounded row.
- A state-machine diagram with no transitions is declined rather than rendered empty.
- Labels fit inside diagram boxes, and diagrams stay project-only.

## [0.1.0] - 2026-07-23

First published release, under the `se.deversity.codekarta` group on Maven Central.

### Added

- The three-tier pipeline: `code-karta-core` (IR), `code-karta-input`, `code-karta-layout`,
  `code-karta-render`, wired by `code-karta-cli`. `ArchitectureRulesTest` enforces the tier
  boundaries with ArchUnit.
- Java source parsers for class, sequence, and multi-file stitched sequence graphs, with symbol
  resolution and a stdlib and logging noise filter.
- Two layout engines: a simple built-in engine and an ELK layered engine behind `--layout`.
- SVG rendering with UML compartments, sequence lifelines, and consumer-themeable CSS classes.
- The `mvn verify` quality gate: Checkstyle, PMD with CPD, SpotBugs, Error Prone, PIT mutation
  testing behind a profile, JSpecify nullness annotations, and CycloneDX SBOM generation.
- VibeTags annotations across all modules, generating the guardrail regions in `CLAUDE.md` and
  the per-module rules.
- GitHub Actions for build, test, and Maven Central publishing.

[Unreleased]: https://github.com/PIsberg/codekarta/compare/v0.5.0...HEAD
[0.5.0]: https://github.com/PIsberg/codekarta/compare/v0.4.0...v0.5.0
[0.4.0]: https://github.com/PIsberg/codekarta/compare/v0.3.0...v0.4.0
[0.3.0]: https://github.com/PIsberg/codekarta/compare/v0.2.0...v0.3.0
[0.2.0]: https://github.com/PIsberg/codekarta/compare/v0.1.0...v0.2.0
[0.1.0]: https://github.com/PIsberg/codekarta/releases/tag/v0.1.0
