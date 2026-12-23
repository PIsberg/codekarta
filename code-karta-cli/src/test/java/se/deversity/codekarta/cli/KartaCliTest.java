package se.deversity.codekarta.cli;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import se.deversity.codekarta.core.model.Graph;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class KartaCliTest {

    // --- run() end-to-end tests ---

    @Test
    void generatesModuleDiagram(@TempDir Path inputDir, @TempDir Path outputDir) throws Exception {
        Path moduleInfo = inputDir.resolve("module-info.java");
        Files.writeString(moduleInfo, "module com.test { requires java.base; }");

        Path result = KartaCli.run(moduleInfo, outputDir);

        assertEquals("module-diagram.svg", result.getFileName().toString());
        assertTrue(Files.exists(result), "output file must exist");
        String svg = Files.readString(result);
        assertTrue(svg.contains("<svg "),   "output must be SVG");
        assertTrue(svg.endsWith("</svg>\n"), "SVG must be closed, and the file must end with a newline");
    }

    @Test
    void generatesClassDiagram(@TempDir Path inputDir, @TempDir Path outputDir) throws Exception {
        Files.writeString(inputDir.resolve("Animal.java"),  "public class Animal {}");
        Files.writeString(inputDir.resolve("Dog.java"), "public class Dog extends Animal {}");

        Path result = KartaCli.run(inputDir, outputDir);

        assertEquals("class-diagram.svg", result.getFileName().toString());
        assertTrue(Files.exists(result));
        assertTrue(Files.readString(result).contains("<svg "));
    }

    @Test
    void generatesSequenceDiagram(@TempDir Path inputDir, @TempDir Path outputDir) throws Exception {
        Path javaFile = inputDir.resolve("OrderProcessor.java");
        Files.writeString(javaFile, """
                public class OrderProcessor {
                    void submit() { process(); }
                    void process() {}
                }
                """);

        Path result = KartaCli.run(javaFile, outputDir);

        assertEquals("orderprocessor-sequence-diagram.svg", result.getFileName().toString());
        assertTrue(Files.exists(result));
    }

    @Test
    void multiFileSequenceModeStitchesDirectory(@TempDir Path inputDir, @TempDir Path outputDir) throws Exception {
        Files.writeString(inputDir.resolve("Alpha.java"), "public class Alpha { void a() {} }");
        Files.writeString(inputDir.resolve("Beta.java"),  "public class Beta  { void b() {} }");

        Path result = KartaCli.run(inputDir, outputDir, true);

        assertEquals("sequence-diagram.svg", result.getFileName().toString(),
                "directory + sequence-only must produce sequence-diagram.svg");
        String svg = Files.readString(result);
        assertTrue(svg.contains("<svg "),  "output must be SVG");
        assertTrue(svg.contains("Alpha") || svg.contains("Beta"),
                "SVG must reference at least one parsed class");
    }

    @Test
    void sequenceOnlyFlagProducesValidSvg(@TempDir Path inputDir, @TempDir Path outputDir) throws Exception {
        Path javaFile = inputDir.resolve("Service.java");
        Files.writeString(javaFile, """
                public class Service {
                    void handle() throws Exception { execute(); }
                    void execute() {}
                }
                """);

        Path result = KartaCli.run(javaFile, outputDir, true);

        assertEquals("service-sequence-diagram.svg", result.getFileName().toString());
        assertTrue(Files.exists(result));
        String svg = Files.readString(result);
        assertTrue(svg.contains("<svg "), "output must be SVG");
        // sequence-only uses CallSequenceParser — no EXCEPTION nodes should appear
        assertFalse(svg.contains("=\"exception:"), "sequence-only must not emit exception-type nodes");
    }

    @Test
    void createsOutputDirectoryIfAbsent(@TempDir Path inputDir, @TempDir Path baseDir) throws Exception {
        Path moduleInfo = inputDir.resolve("module-info.java");
        Files.writeString(moduleInfo, "module com.test {}");
        Path newDir = baseDir.resolve("deep/nested/dir");
        assertFalse(Files.exists(newDir), "directory must not exist before run");

        KartaCli.run(moduleInfo, newDir);

        assertTrue(Files.isDirectory(newDir), "output directory must be created");
    }

    @Test
    void svgContainsXmlDeclarationAndRootElement(@TempDir Path inputDir, @TempDir Path outputDir) throws Exception {
        Files.writeString(inputDir.resolve("A.java"), "public class A {}");

        Path result = KartaCli.run(inputDir, outputDir);
        String svg = Files.readString(result);

        assertTrue(svg.startsWith("<?xml"), "must start with XML declaration");
        assertTrue(svg.contains("<svg "),   "must contain <svg> open tag");
        assertTrue(svg.endsWith("</svg>\n"), "must end with </svg> and a trailing newline");
    }

    @Test
    void svgContainsNodeLabel(@TempDir Path inputDir, @TempDir Path outputDir) throws Exception {
        Files.writeString(inputDir.resolve("MyService.java"), "public class MyService {}");
        Files.writeString(inputDir.resolve("MyRepo.java"),
                "public class MyRepo { private MyService svc; }");

        Path result = KartaCli.run(inputDir, outputDir);
        String svg = Files.readString(result);

        assertTrue(svg.contains("MyService"), "node label must appear in SVG");
    }

    @Test
    void elkLayoutProducesValidSvg(@TempDir Path inputDir, @TempDir Path outputDir) throws Exception {
        Files.writeString(inputDir.resolve("Dog.java"),    "public class Dog extends Animal {}");
        Files.writeString(inputDir.resolve("Animal.java"), "public class Animal {}");

        Path result = KartaCli.run(inputDir, outputDir, false, "elk");

        assertEquals("class-diagram.svg", result.getFileName().toString());
        String svg = Files.readString(result);
        assertTrue(svg.contains("<svg "), "ELK output must be SVG");
        assertTrue(svg.contains("Dog") || svg.contains("Animal"),
                "SVG must reference parsed class labels");
    }

    @Test
    void stateMachineModeGeneratesStateTransitionDiagram(@TempDir Path inputDir, @TempDir Path outputDir) throws Exception {
        Path javaFile = inputDir.resolve("Workflow.java");
        Files.writeString(javaFile, """
                public class Workflow {
                    enum State { OPEN, CLOSED }
                    void configure() { transition(State.OPEN, State.CLOSED, "close"); }
                }
                """);

        Path result = KartaCli.run(javaFile, outputDir, false, "simple", true);

        assertEquals("workflow-state-machine-diagram.svg", result.getFileName().toString());
        String svg = Files.readString(result);
        assertTrue(svg.contains("OPEN"), "state node label must appear");
        assertTrue(svg.contains("close"), "transition label must appear");
    }

    @Test
    void stateMachineModeOnKartaCliItself(@TempDir Path outputDir) throws Exception {
        // KartaCli.java contains PipelineStage — this test is self-referential:
        // the tool generates a state-transition diagram of its own pipeline.
        Path kartaCliSrc = Path.of("src/main/java/se/deversity/codekarta/cli/KartaCli.java");
        assumeTrue(Files.exists(kartaCliSrc),
                "Skipping: KartaCli.java not found at " + kartaCliSrc.toAbsolutePath());

        Path result = KartaCli.run(kartaCliSrc, outputDir, false, "simple", true);

        assertEquals("kartacli-state-machine-diagram.svg", result.getFileName().toString());
        assertTrue(Files.exists(result));
        String svg = Files.readString(result);
        assertTrue(svg.contains("<svg "),      "output must be SVG");
        assertTrue(svg.contains("PARSING"),    "PARSING stage must appear as a state node");
        assertTrue(svg.contains("LAYOUT"),     "LAYOUT stage must appear as a state node");
        assertTrue(svg.contains("RENDERING"),  "RENDERING stage must appear as a state node");
        assertTrue(svg.contains("WRITING"),    "WRITING stage must appear as a state node");
        assertTrue(svg.contains("DONE"),       "DONE stage must appear as a state node");
    }

    // --- deriveOutputName unit tests ---

    @Test
    void deriveOutputNameForModuleInfo() {
        assertEquals("module-diagram.svg",
                KartaCli.deriveOutputName(Path.of("module-info.java")));
    }

    @Test
    void deriveOutputNameForJavaFileLowercases() {
        assertEquals("orderprocessor-sequence-diagram.svg",
                KartaCli.deriveOutputName(Path.of("OrderProcessor.java")));
    }

    @Test
    void deriveOutputNameForDirectoryUsesActualDir(@TempDir Path dir) {
        assertEquals("class-diagram.svg", KartaCli.deriveOutputName(dir));
    }

    @Test
    void deriveOutputNameForStateMachineFile() {
        assertEquals("workflow-state-machine-diagram.svg",
                KartaCli.deriveOutputName(Path.of("Workflow.java"), false, true));
    }

    @Test
    void deriveOutputNamePreservesLowercaseName() {
        assertEquals("service-sequence-diagram.svg",
                KartaCli.deriveOutputName(Path.of("service.java")));
    }

    // ------------------------------------------------------------------
    // Oversize warning
    // ------------------------------------------------------------------

    /** A graph laid out beyond the readable bound must be reported, not written in silence. */
    @Test
    void warnsWhenTheLaidOutCanvasExceedsTheReadableBound() {
        java.util.List<java.util.logging.LogRecord> records = new java.util.ArrayList<>();
        java.util.logging.Logger log = java.util.logging.Logger.getLogger(KartaCli.class.getName());
        java.util.logging.Handler capture = captureInto(records);
        log.addHandler(capture);
        try {
            KartaCli.warnIfOversized(svgOfSize(22600, 42988), graphWithNodeAt(10, 10),
                                     Path.of("wide.svg"));

            assertTrue(records.stream().anyMatch(r ->
                            r.getLevel() == java.util.logging.Level.WARNING
                                    && r.getMessage().contains("--packages-only")),
                    "an oversize canvas must warn and name the flags that narrow it");
        } finally {
            log.removeHandler(capture);
        }
    }

    /** The advice was --max-depth whatever was drawn, and that only does something to a call sequence. */
    @ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
        "CLASS,   --packages-only --focus --split-packages --exclude, --max-depth",
        "METHOD,  --max-depth --split-packages --exclude,             --focus",
        "PACKAGE, --focus --exclude,                                  --split-packages",
        "MODULE,  --focus --exclude,                                  --max-depth",
        "STATE,   --split-packages --exclude,                         --focus",
    })
    void theAdviceFitsTheKindOfDiagram(String nodeType, String named, String notNamed) {
        String advice = KartaCli.howToNarrow(nodeGraph(nodeType));

        for (String flag : named.split(" ")) {
            assertTrue(advice.contains(flag), advice);
        }
        assertFalse(advice.contains(notNamed), advice);
    }

    private static Graph nodeGraph(String type) {
        Graph graph = new Graph();
        graph.addNode(new se.deversity.codekarta.core.model.Node("A", type, "A"));
        return graph;
    }

    /** A graph inside the bound must stay silent, or the warning degrades into noise. */
    @Test
    void doesNotWarnForANormalSizedCanvas() {
        java.util.List<java.util.logging.LogRecord> records = new java.util.ArrayList<>();
        java.util.logging.Logger log = java.util.logging.Logger.getLogger(KartaCli.class.getName());
        java.util.logging.Handler capture = captureInto(records);
        log.addHandler(capture);
        try {
            KartaCli.warnIfOversized(svgOfSize(1200, 800), graphWithNodeAt(10, 10), Path.of("normal.svg"));

            assertTrue(records.stream()
                            .noneMatch(r -> r.getLevel() == java.util.logging.Level.WARNING),
                    "a diagram that fits on a screen must not warn");
        } finally {
            log.removeHandler(capture);
        }
    }

    // ------------------------------------------------------------------
    // --split-packages
    // ------------------------------------------------------------------

    /**
     * A tree of three packages must yield three diagrams laid out to mirror the packages, not one
     * diagram of everything. This is the readable-at-scale path: a wide tree stays wide whatever
     * --max-depth says, so the split is what makes the output usable.
     */
    @Test
    void splitPackagesEmitsOneDiagramPerPackageMirroringTheTree(@TempDir Path dir) throws Exception {
        Path src = dir.resolve("src");
        writeClass(src.resolve("com/example/core"), "Engine");
        writeClass(src.resolve("com/example/core"), "Piston");
        writeClass(src.resolve("com/example/io"), "Reader");
        Files.createDirectories(src.resolve("com/example/empty"));

        Path out = dir.resolve("out");
        java.util.List<Path> written = KartaCli.runPerPackage(src, out, RunOptions.defaults());

        assertFalse(written.isEmpty(), "a tree with sources must produce diagrams");
        assertTrue(Files.exists(out.resolve("com/example/core")),
                "output must mirror the package structure for com.example.core");
        assertTrue(Files.exists(out.resolve("com/example/io")),
                "output must mirror the package structure for com.example.io");
        assertFalse(Files.exists(out.resolve("com/example/empty")),
                "a package with no sources must not produce an output directory");
    }

    /** A directory holding no Java at all is a no-op, not a failure. */
    @Test
    void splitPackagesOnAnEmptyTreeWritesNothing(@TempDir Path dir) throws Exception {
        Path src = dir.resolve("src");
        Files.createDirectories(src.resolve("com/example/nothing"));

        java.util.List<Path> written = KartaCli.runPerPackage(
                src, dir.resolve("out"), RunOptions.defaults());

        assertTrue(written.isEmpty(), "no sources means no diagrams, and no exception");
    }

    /** Pointed at a single file, the split path falls back to rendering that file. */
    @Test
    void splitPackagesOnAFileFallsBackToASingleDiagram(@TempDir Path dir) throws Exception {
        Path pkg = dir.resolve("src/com/example");
        writeClass(pkg, "Solo");

        java.util.List<Path> written = KartaCli.runPerPackage(
                pkg.resolve("Solo.java"), dir.resolve("out"), RunOptions.defaults());

        assertEquals(1, written.size(), "a single file input must still produce its one diagram");
    }

    /** The CLI parsed --exclude but never passed it to the state-machine or module parsers (#266). */
    @Test
    void excludeReachesTheStateMachineAndModuleModes(@TempDir Path dir) throws Exception {
        Path src = dir.resolve("Workflows.java");
        Files.writeString(src, """
                public class Workflows {
                    enum Order { NEW, PAID }
                    enum Light { RED, GREEN }
                    private Order order = Order.NEW;
                    private Light light = Light.RED;
                    void advance() {
                        switch (order) { case NEW -> order = Order.PAID; default -> {} }
                        switch (light) { case RED -> light = Light.GREEN; default -> {} }
                    }
                }
                """);
        RunOptions options = new RunOptions(false, "simple", true, java.util.Set.of("Light"),
                Integer.MAX_VALUE, false, null,
                se.deversity.codekarta.input.parser.ClassDiagramParser.DEFAULT_MAX_MEMBERS,
                RunOptions.FORMAT_JSON, false);

        String json = Files.readString(KartaCli.run(src, dir.resolve("out"), options));

        assertTrue(json.contains("Workflows.Order.NEW"));
        assertFalse(json.contains("Workflows.Light"), "--exclude must reach --state-machine");

        Path reactor = Files.createDirectories(dir.resolve("reactor"));
        Files.writeString(reactor.resolve("pom.xml"),
                "<project><artifactId>parent</artifactId><modules><module>alpha</module><module>beta</module></modules></project>");
        writeFile(reactor.resolve("alpha/pom.xml"), "<project><artifactId>alpha</artifactId></project>");
        writeFile(reactor.resolve("beta/pom.xml"), "<project><artifactId>beta</artifactId></project>");

        assertNull(KartaCli.parseModules(reactor, false, java.util.Set.of("beta")).findNode("beta"),
                "--exclude must reach --modules-only");
    }

    /**
     * SequenceDiagramRenderer computes its own geometry and ignores Node x/y, so laying out an
     * interaction graph for an SVG was wasted work (ELK layered layout, with --layout elk) (#272).
     * JSON keeps the coordinates it documents.
     */
    @Test
    void anInteractionGraphIsLaidOutForJsonButNotForSvg(@TempDir Path dir) throws Exception {
        Path input = Files.writeString(dir.resolve("A.java"), "class A {}");

        Graph forSvg = interactionGraph();
        KartaCli.run(input, dir.resolve("svg"), RunOptions.defaults().withOutputName("a.svg"), forSvg);
        assertNull(forSvg.findNode("A.a").getX(), "a sequence SVG must not pay for a layout it discards");

        Graph forJson = interactionGraph();
        KartaCli.run(input, dir.resolve("json"),
                RunOptions.defaults().withFormat(RunOptions.FORMAT_JSON).withOutputName("a.json"), forJson);
        assertNotNull(forJson.findNode("A.a").getX(), "JSON output documents layout coordinates");
    }

    private static Graph interactionGraph() {
        Graph graph = new Graph();
        graph.addNode(new se.deversity.codekarta.core.model.Node("A.a", "METHOD", "a"));
        graph.addNode(new se.deversity.codekarta.core.model.Node("B.b", "METHOD", "b"));
        se.deversity.codekarta.core.model.Edge call = new se.deversity.codekarta.core.model.Edge("c1", "A.a", "B.b", "CALLS");
        call.setLabel("1");
        graph.addEdge(call);
        return graph;
    }

    // --- execute(): exit status and console output (#273) ---

    private record Console(int status, String out, String err) {}

    private static Console execute(String... args) {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        java.io.ByteArrayOutputStream err = new java.io.ByteArrayOutputStream();
        int status = KartaCli.execute(args, new java.io.PrintStream(out, true, java.nio.charset.StandardCharsets.UTF_8),
                new java.io.PrintStream(err, true, java.nio.charset.StandardCharsets.UTF_8));
        return new Console(status, out.toString(java.nio.charset.StandardCharsets.UTF_8).replace("\r\n", "\n"),
                err.toString(java.nio.charset.StandardCharsets.UTF_8).replace("\r\n", "\n"));
    }

    /**
     * The help text is the CLI's user-facing reference, so it is pinned whole: a flag dropped
     * from it, or a line lost, fails here. After a deliberate change, copy the actual text from
     * target/usage-actual.txt over src/test/resources/usage.txt.
     */
    @Test
    void helpPrintsTheDocumentedUsageAndExitsZero() throws Exception {
        Console console = execute("--help");

        String expected = new String(KartaCliTest.class.getResourceAsStream("/usage.txt").readAllBytes(),
                java.nio.charset.StandardCharsets.UTF_8).replace("\r\n", "\n");
        if (!expected.equals(console.out())) {
            Files.writeString(Path.of("target", "usage-actual.txt"), console.out());
        }
        assertEquals(0, console.status());
        assertEquals(expected, console.out());
        assertEquals("", console.err());
    }

    /** Every flag the parser accepts is documented in the help text. */
    @Test
    void theHelpTextNamesEveryFlagTheParserAccepts() {
        String usage = execute("--help").out();
        for (String flag : java.util.List.of("--batch", "--version", "--exclude", "--focus", "--focus-depth", "--format", "--help", "--include-tests", "--input", "--layout", "--max-depth", "--max-members", "--modules-only", "--output", "--output-name", "--packages-only", "--sequence-only", "--split-packages", "--state-machine")) {
            assertTrue(usage.contains(flag), flag + " is accepted but not in --help");
        }
    }

    /** A bug report needs the version, and the jar had no way to say it (#278). */
    @Test
    void versionPrintsTheBuiltVersionAndExitsZero() {
        Console console = execute("--version");
        Console shortForm = execute("-V");

        assertEquals(0, console.status());
        assertTrue(console.out().matches("code-karta \\d+\\.\\d+\\.\\d+(-[\\w.]+)?\\n"),
                "the version is filled in at build time, not left as a placeholder: [" + console.out() + "]");
        assertEquals("", console.err());
        assertEquals(console.out(), shortForm.out());
        assertEquals(0, shortForm.status());
    }

    @Test
    void anUnknownFlagExitsOneWithTheErrorOnStderrAndTheUsageOnStdout() {
        Console console = execute("--input", ".", "--sequnce-only");

        assertEquals(1, console.status());
        assertTrue(console.err().startsWith("Error: "), console.err());
        assertTrue(console.err().contains("--sequnce-only"), "the error names the bad argument");
        assertTrue(console.out().startsWith("Usage: karta"), "the usage follows the error");
    }

    @Test
    void aSuccessfulRunPrintsTheAbsolutePathOfTheDiagram(@TempDir Path dir) throws Exception {
        writeClass(dir.resolve("src/com/example"), "Alpha");
        Path out = dir.resolve("out");

        Console console = execute("--input", dir.resolve("src").toString(), "--output", out.toString());

        assertEquals(0, console.status());
        assertEquals("Generated: " + out.resolve("class-diagram.svg").toAbsolutePath() + "\n", console.out());
        assertTrue(Files.exists(out.resolve("class-diagram.svg")));
    }

    @Test
    void aDeclinedDiagramIsReportedAsSkippedAndStillExitsZero(@TempDir Path dir) throws Exception {
        Path src = Files.writeString(dir.resolve("Plain.java"), "public class Plain { enum E { A, B } }");

        Console console = execute("--input", src.toString(), "--output", dir.resolve("out").toString(), "--state-machine");

        assertEquals(0, console.status());
        assertEquals("Skipped generating a diagram; see the log message above for why.\n", console.out());
    }

    @Test
    void splitPackagesReportsEveryDiagramAndTheCount(@TempDir Path dir) throws Exception {
        writeClass(dir.resolve("src/com/example/alpha"), "Alpha");
        writeClass(dir.resolve("src/com/example/beta"), "Beta");
        Path out = dir.resolve("out");

        Console console = execute("--input", dir.resolve("src").toString(), "--output", out.toString(), "--split-packages");

        assertEquals(0, console.status());
        java.util.List<String> lines = console.out().lines().toList();
        assertEquals(3, lines.size(), console.out());
        assertTrue(lines.get(0).startsWith("Generated: ") && lines.get(1).startsWith("Generated: "));
        assertEquals("Generated 2 diagrams under " + out.toAbsolutePath(), lines.get(2));
    }

    @Test
    void splitPackagesWithNothingToDrawSaysSo(@TempDir Path dir) throws Exception {
        Path empty = Files.createDirectories(dir.resolve("empty"));

        Console console = execute("--input", empty.toString(), "--output", dir.resolve("out").toString(), "--split-packages");

        assertEquals(0, console.status());
        assertEquals("Skipped: no package under " + empty + " produced a diagram.\n", console.out());
    }

    /** A misspelt path used to exit 0 with "Skipped generating a diagram", so a build script went on without one. */
    @ParameterizedTest
    @ValueSource(strings = {"", "--split-packages", "--sequence-only", "--state-machine", "--modules-only", "--packages-only", "--viewer"})
    void anInputThatDoesNotExistFails(String mode, @TempDir Path dir) {
        Path out = dir.resolve("out");
        for (String input : new String[] {"srcc/main/java", "Shpo.java"}) {
            java.util.List<String> args = new java.util.ArrayList<>(java.util.List.of(
                    "--input", dir.resolve(input).toString(), "--output", out.toString()));
            if (!mode.isEmpty()) {
                args.add(mode);
            }

            Console console = execute(args.toArray(String[]::new));

            assertEquals(2, console.status(), console.err());
            assertTrue(console.err().contains("does not exist") && console.err().contains(dir.resolve(input).toString()), console.err());
            assertFalse(Files.exists(out), "nothing is written for a mistyped input");
        }
    }

    /** There is no reading a pom.xml or a README.md as Java: an argument the CLI does not understand. */
    @Test
    void anInputFileThatIsNotJavaIsAUsageError(@TempDir Path dir) throws Exception {
        Path readme = Files.writeString(dir.resolve("README.md"), "# Shop");

        Console console = execute("--input", readme.toString(), "--output", dir.resolve("out").toString());

        assertEquals(1, console.status(), console.err());
        assertTrue(console.err().contains(".java") && console.err().contains("README.md"), console.err());
    }

    /** An output directory that cannot be created is an I/O failure: exit 2, the reason on stderr. */
    @Test
    void anUnwritableOutputExitsTwo(@TempDir Path dir) throws Exception {
        writeClass(dir.resolve("src/com/example"), "Alpha");
        Path blocker = Files.writeString(dir.resolve("not-a-directory"), "x");

        Console console = execute("--input", dir.resolve("src").toString(), "--output", blocker.toString());

        assertEquals(2, console.status());
        assertTrue(console.err().startsWith("Error: "), console.err());
        assertEquals("", console.out());
    }

    // --- --format mermaid and dot (#275) ---

    @Test
    void mermaidAndDotAreWrittenWithTheirOwnExtensions(@TempDir Path dir) throws Exception {
        writeClass(dir.resolve("src/com/example"), "Alpha");

        Path mmd = KartaCli.run(dir.resolve("src"), dir.resolve("out"), RunOptions.defaults().withFormat("mermaid"));
        Path dot = KartaCli.run(dir.resolve("src"), dir.resolve("out"), RunOptions.defaults().withFormat("dot"));

        assertEquals("class-diagram.mmd", String.valueOf(mmd.getFileName()));
        assertTrue(Files.readString(mmd).startsWith("classDiagram\n"));
        assertEquals("class-diagram.dot", String.valueOf(dot.getFileName()));
        assertTrue(Files.readString(dot).startsWith("digraph karta {\n"));
    }

    /** Text formats carry no coordinates, so laying the graph out first would be wasted work. */
    @Test
    void textFormatsAreNotLaidOut(@TempDir Path dir) throws Exception {
        Path input = Files.writeString(dir.resolve("A.java"), "class A {}");
        Graph graph = new Graph();
        graph.addNode(new se.deversity.codekarta.core.model.Node("A", "CLASS", "A"));
        graph.addNode(new se.deversity.codekarta.core.model.Node("B", "CLASS", "B"));
        graph.addEdge(new se.deversity.codekarta.core.model.Edge("e", "A", "B", "HAS"));

        KartaCli.run(input, dir.resolve("out"), RunOptions.defaults().withFormat("mermaid").withOutputName("a.mmd"), graph);

        assertNull(graph.findNode("A").getX());
    }

    @Test
    void anUnknownFormatNamesEveryFormatThereIs() {
        Console console = execute("--input", ".", "--format", "png");
        assertEquals(1, console.status());
        assertTrue(console.err().contains("'svg', 'json', 'mermaid' or 'dot'"), console.err());
    }

    // --- --batch (#279) ---

    /** One JVM, many diagrams: each line of the file is one command line, run in order. */
    @Test
    void batchRunsEveryLineInOrderSkippingCommentsAndBlankLines(@TempDir Path dir) throws Exception {
        writeClass(dir.resolve("src/com/a"), "Alpha");
        writeClass(dir.resolve("src/com/b"), "Beta");
        Path out = dir.resolve("out");
        Path batch = Files.writeString(dir.resolve("diagrams.txt"), String.join("\n",
                "# the two packages, one file each",
                "",
                "--input " + dir.resolve("src/com/a") + " --output " + out + " --output-name a.svg",
                "   # indented comment",
                "--input " + dir.resolve("src/com/b") + " --output " + out + " --output-name b.svg",
                "--output " + out + " --viewer",
                ""));

        Console console = execute("--batch", batch.toString());

        assertEquals(0, console.status(), console.err());
        assertTrue(Files.exists(out.resolve("a.svg")) && Files.exists(out.resolve("b.svg")));
        assertTrue(Files.exists(out.resolve("viewer.html")), "a viewer line runs after the diagrams above it");
        java.util.List<String> lines = console.out().lines().toList();
        assertEquals(3, lines.size(), console.out());
        assertTrue(lines.get(0).endsWith("a.svg") && lines.get(1).endsWith("b.svg"), "in file order");
    }

    @Test
    void batchStopsAtTheFirstFailingLineAndNamesIt(@TempDir Path dir) throws Exception {
        writeClass(dir.resolve("src/com/a"), "Alpha");
        Path out = dir.resolve("out");
        Path batch = Files.writeString(dir.resolve("diagrams.txt"), String.join("\n",
                "--input " + dir.resolve("src/com/a") + " --output " + out + " --output-name a.svg",
                "--input " + dir.resolve("src/com/a") + " --sequnce-only",
                "--input " + dir.resolve("src/com/a") + " --output " + out + " --output-name never.svg"));

        Console console = execute("--batch", batch.toString());

        assertEquals(1, console.status());
        assertTrue(console.err().contains("line 2"), console.err());
        assertTrue(console.err().contains("--sequnce-only"), console.err());
        assertTrue(Files.exists(out.resolve("a.svg")), "lines before the failure ran");
        assertFalse(Files.exists(out.resolve("never.svg")), "lines after it did not");
    }

    @Test
    void aBatchCannotNestOrBeCombinedWithOtherArguments(@TempDir Path dir) throws Exception {
        Path inner = Files.writeString(dir.resolve("inner.txt"), "--version\n");
        Path outer = Files.writeString(dir.resolve("outer.txt"), "--batch " + inner + "\n");

        Console nested = execute("--batch", outer.toString());
        Console combined = execute("--batch", inner.toString(), "--viewer");
        Console missing = execute("--batch", dir.resolve("absent.txt").toString());

        assertEquals(1, nested.status());
        assertTrue(nested.err().contains("line 1") && nested.err().contains("--batch"), nested.err());
        assertEquals(1, combined.status());
        assertTrue(combined.err().contains("--batch"), combined.err());
        assertEquals(2, missing.status(), "an unreadable batch file is an I/O failure");
    }

    // --- --viewer (#274) ---

    @Test
    void viewerIndexesEveryDiagramUnderTheOutputIncludingNestedPackages(@TempDir Path dir) throws Exception {
        writeClass(dir.resolve("src/com/example/alpha"), "Alpha");
        writeClass(dir.resolve("src/com/example/beta"), "Beta");
        Path out = dir.resolve("out");

        Console console = execute("--input", dir.resolve("src").toString(), "--output", out.toString(),
                "--split-packages", "--viewer");

        assertEquals(0, console.status(), console.err());
        Path viewer = out.resolve("viewer.html");
        assertTrue(console.out().endsWith("Generated viewer: " + viewer.toAbsolutePath() + "\n"), console.out());
        String html = Files.readString(viewer);
        java.util.List<String> titles = titlesIn(html);
        assertEquals(2, titles.size(), html.substring(0, Math.min(400, html.length())));
        assertTrue(titles.get(0).endsWith("alpha/class-diagram") && titles.get(1).endsWith("beta/class-diagram"),
                "nested diagrams are listed by their path under --output, in sorted order: " + titles);
    }

    /** --viewer without --input rebuilds the viewer from whatever an earlier run left in --output. */
    @Test
    void viewerAloneIndexesTheDiagramsAlreadyInTheOutput(@TempDir Path dir) throws Exception {
        Path out = Files.createDirectories(dir.resolve("out"));
        Files.writeString(out.resolve("b.svg"), "<svg xmlns=\"http://www.w3.org/2000/svg\"/>");
        Files.writeString(out.resolve("a.svg"), "<svg xmlns=\"http://www.w3.org/2000/svg\"/>");
        Files.writeString(out.resolve("graph.json"), "{}");

        Console console = execute("--output", out.toString(), "--viewer");

        assertEquals(0, console.status(), console.err());
        assertEquals(java.util.List.of("a", "b"), titlesIn(Files.readString(out.resolve("viewer.html"))),
                "SVGs only, sorted; JSON output is not a diagram to show");
        byte[] first = Files.readAllBytes(out.resolve("viewer.html"));
        execute("--output", out.toString(), "--viewer");
        assertArrayEquals(first, Files.readAllBytes(out.resolve("viewer.html")), "regenerating gives the same bytes");
    }

    @Test
    void aDirectoryNamedLikeADiagramIsNotOne(@TempDir Path dir) throws Exception {
        Path out = Files.createDirectories(dir.resolve("out"));
        Files.createDirectories(out.resolve("folder.svg"));
        Files.writeString(out.resolve("real.svg"), "<svg xmlns=\"http://www.w3.org/2000/svg\"/>");

        Console console = execute("--output", out.toString(), "--viewer");

        assertEquals(0, console.status(), console.err());
        assertEquals(java.util.List.of("real"), titlesIn(Files.readString(out.resolve("viewer.html"))));
    }

    @Test
    void viewerWithNoDiagramsSaysSoAndWritesNothing(@TempDir Path dir) throws Exception {
        Path out = Files.createDirectories(dir.resolve("out"));

        Console console = execute("--output", out.toString(), "--viewer");

        assertEquals(0, console.status());
        assertEquals("Skipped: no .svg diagrams under " + out + " to build a viewer from.\n", console.out());
        assertFalse(Files.exists(out.resolve("viewer.html")));
    }

    @Test
    void withoutViewerTheInputIsStillRequired() {
        Console console = execute("--output", "out");
        assertEquals(1, console.status());
        assertTrue(console.err().contains("--input is required"), console.err());
    }

    /**
     * An SVG that is a link to a file elsewhere would carry that file's content into a page meant
     * to be shared. The viewer reads only regular files inside --output.
     */
    @Test
    void viewerDoesNotFollowALinkedDiagramOutOfTheOutput(@TempDir Path dir) throws Exception {
        Path out = Files.createDirectories(dir.resolve("out"));
        Files.writeString(out.resolve("real.svg"), "<svg xmlns=\"http://www.w3.org/2000/svg\"/>");
        Path secret = Files.writeString(dir.resolve("secret.svg"), "<svg>top-secret</svg>");
        symlinkOrAbort(out.resolve("linked.svg"), secret);

        execute("--output", out.toString(), "--viewer");

        String html = Files.readString(out.resolve("viewer.html"));
        assertEquals(java.util.List.of("real"), titlesIn(html));
        assertFalse(html.contains("top-secret"));
    }

    private static java.util.List<String> titlesIn(String html) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\{\"title\":\"([^\"]*)\"").matcher(html);
        java.util.List<String> titles = new java.util.ArrayList<>();
        while (m.find()) {
            titles.add(m.group(1));
        }
        return titles;
    }

    // --- --output-name ---

    /**
     * Without this, N diagrams need N output directories, because every class diagram is
     * called class-diagram.svg. One real consumer ended up with an out/, out/runner/,
     * out/spi/ and out/report/ purely to work around the fixed name.
     */
    @Test
    void outputNameOverridesTheDerivedFileName(@TempDir Path dir) throws Exception {
        Path src = dir.resolve("src/com/example");
        writeClass(src, "Alpha");
        Path out = dir.resolve("out");

        Path written = KartaCli.run(src, out, RunOptions.defaults().withOutputName("alpha-classes.svg"));

        assertEquals("alpha-classes.svg", String.valueOf(written.getFileName()));
        assertTrue(Files.exists(written));
    }

    @Test
    void twoRunsWithDifferentOutputNamesShareOneDirectory(@TempDir Path dir) throws Exception {
        Path alpha = dir.resolve("src/com/example/alpha");
        Path beta = dir.resolve("src/com/example/beta");
        writeClass(alpha, "Alpha");
        writeClass(beta, "Beta");
        Path out = dir.resolve("out");

        KartaCli.run(alpha, out, RunOptions.defaults().withOutputName("alpha.svg"));
        KartaCli.run(beta, out, RunOptions.defaults().withOutputName("beta.svg"));

        assertTrue(Files.exists(out.resolve("alpha.svg")));
        assertTrue(Files.exists(out.resolve("beta.svg")), "the second run must not overwrite the first");
    }

    /** --output-name is caller data, not a path: it must not be able to escape --output. */
    @Test
    void outputNameCannotWriteOutsideTheOutputDirectory(@TempDir Path dir) throws Exception {
        Path src = dir.resolve("src/com/example");
        writeClass(src, "Alpha");
        Path out = dir.resolve("out");

        Path written = KartaCli.run(src, out, RunOptions.defaults().withOutputName("../escaped.svg"));

        assertEquals(out.normalize(), written.getParent().normalize(),
                "a traversing name must fall back to the derived one, inside --output");
        assertFalse(Files.exists(dir.resolve("escaped.svg")), "nothing may be written outside --output");
    }

    /**
     * {@code --output .} normalises {@code ./alpha.svg} to the bare {@code alpha.svg}, whose
     * parent is null, so a parent-equals-output check silently dropped a perfectly plain name.
     */
    @Test
    void outputNameIsHonouredWhenOutputIsTheCurrentDirectory() {
        RunOptions options = RunOptions.defaults().withOutputName("alpha.svg");

        assertEquals(Path.of(".").resolve("alpha.svg"),
                KartaCli.resolveOutputFile(Path.of("Alpha.java"), Path.of("."), options));
        assertEquals(Path.of("alpha.svg"),
                KartaCli.resolveOutputFile(Path.of("Alpha.java"), Path.of(""), options));
    }

    /**
     * A link already sitting in --output, under the name the diagram is about to take, would
     * otherwise carry the write to wherever it points. The output directory is the boundary.
     */
    @Test
    void aSymlinkInTheOutputDirectoryIsNotWrittenThrough(@TempDir Path dir) throws Exception {
        Path src = dir.resolve("src/com/example");
        writeClass(src, "Alpha");
        Path out = Files.createDirectories(dir.resolve("out"));
        Path victim = Files.writeString(dir.resolve("victim.txt"), "untouched");
        symlinkOrAbort(out.resolve("class-diagram.svg"), victim);

        assertThrows(java.io.IOException.class, () -> KartaCli.run(src, out, RunOptions.defaults()));
        assertEquals("untouched", Files.readString(victim), "the link's target must not be overwritten");
    }

    /** A dangling link is the worse case: following it would create a file outside --output. */
    @Test
    void aDanglingSymlinkInTheOutputDirectoryDoesNotCreateItsTarget(@TempDir Path dir) throws Exception {
        Path src = dir.resolve("src/com/example");
        writeClass(src, "Alpha");
        Path out = Files.createDirectories(dir.resolve("out"));
        Path victim = dir.resolve("created-outside.svg");
        symlinkOrAbort(out.resolve("alpha.svg"), victim);

        assertThrows(java.io.IOException.class,
                () -> KartaCli.run(src, out, RunOptions.defaults().withOutputName("alpha.svg")));
        assertFalse(Files.exists(victim), "nothing may be created outside --output");
    }

    @Test
    void outputNameWithASubdirectoryIsRefused(@TempDir Path dir) throws Exception {
        Path src = dir.resolve("src/com/example");
        writeClass(src, "Alpha");
        Path out = dir.resolve("out");

        Path written = KartaCli.run(src, out, RunOptions.defaults().withOutputName("nested/alpha.svg"));

        assertEquals("class-diagram.svg", String.valueOf(written.getFileName()));
    }

    @Test
    void aBlankOutputNameFallsBackToTheDerivedName(@TempDir Path dir) throws Exception {
        Path src = dir.resolve("src/com/example");
        writeClass(src, "Alpha");

        Path written = KartaCli.run(src, dir.resolve("out"), RunOptions.defaults().withOutputName("  "));

        assertEquals("class-diagram.svg", String.valueOf(written.getFileName()));
    }

    // --- --modules-only over a build reactor ---

    /**
     * --modules-only understood JPMS and nothing else, so it returned "Graph is empty" for
     * every Maven or Gradle reactor without a module-info.java — which is most of them.
     */
    @Test
    void modulesOnlyReadsAMavenReactorWhenThereIsNoModuleInfo(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("pom.xml"),
                "<project><artifactId>parent</artifactId><modules>"
              + "<module>alpha</module><module>beta</module></modules></project>\n");
        for (String module : new String[]{"alpha", "beta"}) {
            Files.createDirectories(dir.resolve(module));
            Files.writeString(dir.resolve(module).resolve("pom.xml"),
                    "<project><artifactId>" + module + "</artifactId></project>\n");
        }

        Path written = KartaCli.run(dir, dir.resolve("out"),
                new RunOptions(false, "simple", false, java.util.Set.of(),
                        Integer.MAX_VALUE, true, null, 6));

        assertNotNull(written, "a Maven reactor is a module structure");
        assertEquals("modules-diagram.svg", String.valueOf(written.getFileName()));
        String svg = Files.readString(written);
        assertTrue(svg.contains("alpha") && svg.contains("beta"), "both modules must appear");
    }

    @Test
    void modulesOnlyReadsAGradleReactorWhenThereIsNoModuleInfo(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("settings.gradle.kts"),
                "rootProject.name = \"demo\"\ninclude(\"alpha\", \"beta\")\n");

        Path written = KartaCli.run(dir, dir.resolve("out"),
                new RunOptions(false, "simple", false, java.util.Set.of(),
                        Integer.MAX_VALUE, true, null, 6));

        assertNotNull(written, "a Gradle reactor is a module structure");
        assertTrue(Files.readString(written).contains("alpha"));
    }

    @Test
    void modulesOnlyStillPrefersModuleInfoWhenBothExist(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("pom.xml"),
                "<project><artifactId>parent</artifactId><modules>"
              + "<module>alpha</module><module>beta</module></modules></project>\n");
        for (String module : new String[]{"alpha", "beta"}) {
            Files.createDirectories(dir.resolve(module));
            Files.writeString(dir.resolve(module).resolve("pom.xml"),
                    "<project><artifactId>" + module + "</artifactId></project>\n");
        }
        Files.writeString(dir.resolve("alpha").resolve("module-info.java"),
                "module com.example.alpha { requires java.logging; }\n");

        se.deversity.codekarta.core.model.Graph graph = KartaCli.parseModules(dir);

        assertNotNull(graph.findNode("com.example.alpha"), "JPMS is the more precise answer");
        assertNull(graph.findNode("parent"), "and it is used instead of, not alongside, the reactor");
    }

    // --- --max-members ---

    @Test
    void maxMembersRaisesTheCompartmentCap(@TempDir Path dir) throws Exception {
        Path src = dir.resolve("src/com/example");
        Files.createDirectories(src);
        StringBuilder wide = new StringBuilder("package com.example;\n\npublic class Wide {\n");
        for (int i = 0; i < 10; i++) {
            wide.append("    public void m").append(i).append("() { }\n");
        }
        Files.writeString(src.resolve("Wide.java"), wide.append("}\n").toString());

        Path capped = KartaCli.run(src, dir.resolve("capped"), RunOptions.defaults());
        Path full = KartaCli.run(src, dir.resolve("full"),
                new RunOptions(false, "simple", false, java.util.Set.of(),
                        Integer.MAX_VALUE, false, null, 0));

        assertTrue(Files.readString(capped).contains("more)"), "the default cap still truncates");
        assertFalse(Files.readString(full).contains("more)"), "--max-members all shows every member");
        assertTrue(Files.readString(full).contains("m9()"), "including the last one");
    }

    private static void writeClass(Path packageDir, String name) throws java.io.IOException {
        Files.createDirectories(packageDir);
        String pkg = packageDir.toString().replace('\\', '/');
        pkg = pkg.substring(pkg.indexOf("com/")).replace('/', '.');
        Files.writeString(packageDir.resolve(name + ".java"),
                "package " + pkg + ";\n\npublic class " + name + " {\n"
                        + "    public void work() { }\n}\n");
    }

    /** Minimal SVG root carrying the canvas dimensions the warning reads back. */
    private static String svgOfSize(int width, int height) {
        return """
            <?xml version="1.0" encoding="UTF-8"?>
            <svg xmlns="http://www.w3.org/2000/svg" width="%d" height="%d" viewBox="0 0 %d %d">
            </svg>
            """.formatted(width, height, width, height);
    }

    private static java.util.logging.Handler captureInto(java.util.List<java.util.logging.LogRecord> sink) {
        return new java.util.logging.Handler() {
            @Override public void publish(java.util.logging.LogRecord record) { sink.add(record); }
            @Override public void flush() { /* nothing is buffered */ }
            @Override public void close() { /* nothing to release */ }
        };
    }

    private static se.deversity.codekarta.core.model.Graph graphWithNodeAt(double x, double y) {
        se.deversity.codekarta.core.model.Graph graph = new se.deversity.codekarta.core.model.Graph();
        se.deversity.codekarta.core.model.Node node =
                new se.deversity.codekarta.core.model.Node("A", "CLASS", "A");
        node.setX(x);
        node.setY(y);
        node.setWidth(180.0);
        node.setHeight(70.0);
        graph.addNode(node);
        return graph;
    }

    // --- --format json ---

    @Test
    void jsonFormatWritesTheGraphInsteadOfAPicture(@TempDir Path inputDir, @TempDir Path outputDir)
            throws Exception {
        Files.writeString(inputDir.resolve("Animal.java"), "public class Animal {}");
        Files.writeString(inputDir.resolve("Dog.java"), "public class Dog extends Animal {}");

        Path result = KartaCli.run(inputDir, outputDir,
                RunOptions.defaults().withFormat(RunOptions.FORMAT_JSON));

        assertEquals("class-diagram.json", result.getFileName().toString(),
                "the derived name takes the format's extension");
        String json = Files.readString(result);
        assertFalse(json.contains("<svg"), "json output must not be SVG");
        assertTrue(json.contains("\"nodes\""));
        assertTrue(json.contains("\"Animal\""));
        assertTrue(json.contains("\"EXTENDS\""), "the edge must survive into the JSON");
    }

    @Test
    void jsonFormatIncludesLayoutCoordinates(@TempDir Path inputDir, @TempDir Path outputDir)
            throws Exception {
        Files.writeString(inputDir.resolve("Animal.java"), "public class Animal {}");

        Path result = KartaCli.run(inputDir, outputDir,
                RunOptions.defaults().withFormat(RunOptions.FORMAT_JSON));

        String json = Files.readString(result);
        assertTrue(json.contains("\"x\""),
                "layout runs before rendering, so coordinates are in the JSON: " + json);
        assertTrue(json.contains("\"width\""));
    }

    @Test
    void jsonOutputIsIdenticalAcrossRuns(@TempDir Path inputDir, @TempDir Path outputDir)
            throws Exception {
        Files.writeString(inputDir.resolve("Animal.java"),
                "public class Animal { private String name; private int age; }");

        RunOptions options = RunOptions.defaults().withFormat(RunOptions.FORMAT_JSON);
        String first = Files.readString(KartaCli.run(inputDir, outputDir, options));
        String second = Files.readString(KartaCli.run(inputDir, outputDir, options));

        // Same invariant as the SVG path: a repository can commit this file, and the CI step that
        // diffs regenerated output would fail on any instability.
        assertEquals(first, second, "json output must be byte-identical across runs");
    }

    @Test
    void explicitOutputNameIsUsedAsGivenEvenForJson(@TempDir Path inputDir, @TempDir Path outputDir)
            throws Exception {
        Files.writeString(inputDir.resolve("Animal.java"), "public class Animal {}");

        Path result = KartaCli.run(inputDir, outputDir,
                RunOptions.defaults()
                        .withFormat(RunOptions.FORMAT_JSON)
                        .withOutputName("graph.txt"));

        assertEquals("graph.txt", result.getFileName().toString(),
                "a caller who names the file has already decided what to call it");
    }

    @Test
    void svgStaysTheDefault(@TempDir Path inputDir, @TempDir Path outputDir) throws Exception {
        Files.writeString(inputDir.resolve("Animal.java"), "public class Animal {}");

        Path result = KartaCli.run(inputDir, outputDir, RunOptions.defaults());

        assertEquals("class-diagram.svg", result.getFileName().toString());
        assertTrue(Files.readString(result).contains("<svg "));
    }

    @Test
    void formatDefaultsToSvgWhenNull() {
        assertEquals(RunOptions.FORMAT_SVG,
                new RunOptions(false, "simple", false, null, 1, false, null, 6, null).format());
    }

    @Test
    void withFormatExtensionOnlyRewritesSvgNames() {
        RunOptions json = RunOptions.defaults().withFormat(RunOptions.FORMAT_JSON);

        assertEquals("class-diagram.json", KartaCli.withFormatExtension("class-diagram.svg", json));
        assertEquals("report.json", KartaCli.withFormatExtension("report", json));
        assertEquals("class-diagram.svg",
                KartaCli.withFormatExtension("class-diagram.svg", RunOptions.defaults()));
    }

    // --- a whole repository as --input ---

    /** A Maven checkout: production code, a test, and generated code under target/. */
    private static Path repository(Path root) throws Exception {
        write(root, "pom.xml", "<project/>");
        write(root, "src/main/java/shop/Order.java", "package shop; public class Order {}");
        write(root, "src/main/java/shop/billing/Invoice.java",
                "package shop.billing; public class Invoice { shop.Order order; }");
        write(root, "src/test/java/shop/OrderTest.java", "package shop; class OrderTest {}");
        write(root, "src/test/java/shop/support/Fixtures.java", "package shop.support; class Fixtures {}");
        write(root, "target/generated-sources/shop/OrderMapper.java",
                "package shop; class OrderMapper {}");
        return root;
    }

    private static void write(Path root, String relative, String content) throws Exception {
        Path file = root.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    @Test
    void repositoryRootDrawsProductionCodeOnly(@TempDir Path dir, @TempDir Path outputDir) throws Exception {
        Path repo = repository(dir);

        String svg = Files.readString(KartaCli.run(repo, outputDir));

        assertTrue(svg.contains(">Order<"), "production class must be drawn");
        assertTrue(svg.contains(">Invoice<"), "production class in a subpackage must be drawn");
        assertFalse(svg.contains("OrderTest"), "test class must not be drawn by default");
        assertFalse(svg.contains("OrderMapper"), "generated class under target/ must not be drawn");
    }

    @Test
    void includeTestsFlagDrawsTestSources(@TempDir Path dir, @TempDir Path outputDir) throws Exception {
        Path repo = repository(dir);

        KartaCli.main(new String[] {
                "--input", repo.toString(), "--output", outputDir.toString(), "--include-tests"});

        String svg = Files.readString(outputDir.resolve("class-diagram.svg"));
        assertTrue(svg.contains("OrderTest"), "--include-tests must bring test classes back");
        assertFalse(svg.contains("OrderMapper"), "build output stays out even with --include-tests");
    }

    @Test
    void splitPackagesOverARepositorySkipsTestOnlyPackages(@TempDir Path dir, @TempDir Path outputDir)
            throws Exception {
        Path repo = repository(dir);

        java.util.List<Path> written = KartaCli.runPerPackage(repo, outputDir, RunOptions.defaults());

        java.util.List<String> relative = written.stream()
                .map(p -> outputDir.relativize(p).toString().replace('\\', '/'))
                .toList();
        assertEquals(java.util.List.of(
                "src/main/java/shop/class-diagram.svg",
                "src/main/java/shop/billing/class-diagram.svg"), relative);
    }

    // --- argument parsing (#231) ---

    private static String errorFor(String... args) {
        return assertThrows(IllegalArgumentException.class, () -> KartaCli.parseArgs(args)).getMessage();
    }

    @Test
    void anUnknownFlagIsAnErrorRatherThanIgnored() {
        String message = errorFor("--input", "src", "--sequnce-only");

        assertTrue(message.contains("--sequnce-only"), "the message names the argument: " + message);
    }

    @Test
    void aValuedFlagWithNoValueIsAnError() {
        assertTrue(errorFor("--input", "src", "--max-depth").contains("--max-depth"));
        assertTrue(errorFor("--input", "src", "--format").contains("--format"));
        assertTrue(errorFor("--input", "--sequence-only").contains("--input"),
                "a flag where the value should be is a missing value, not a path called --sequence-only");
    }

    @Test
    void anUnknownLayoutOrFormatIsAnError() {
        assertTrue(errorFor("--input", "src", "--layout", "elkk").contains("elkk"));
        assertTrue(errorFor("--input", "src", "--format", "png").contains("png"));
    }

    @Test
    void aNumberFlagWithANonNumberIsAnError() {
        assertTrue(errorFor("--input", "src", "--max-depth", "abc").contains("abc"));
        assertTrue(errorFor("--input", "src", "--max-members", "lots").contains("lots"));
    }

    @Test
    void inputIsRequired() {
        assertTrue(errorFor("--output", "out").contains("--input"));
    }

    @Test
    void validArgumentsAreParsed() {
        KartaCli.Invocation call = KartaCli.parseArgs("--input", "src", "--output", "out",
                "--sequence-only", "--layout", "ELK", "--format", "json", "--max-depth", "3",
                "--max-members", "all", "--exclude", "Foo, *Test", "--split-packages", "--include-tests",
                "--output-name", "x.json");

        assertEquals(Path.of("src"), call.inputPath());
        assertEquals(Path.of("out"), call.outputDir());
        assertTrue(call.splitPackages());
        assertFalse(call.help());
        RunOptions options = call.options();
        assertTrue(options.sequenceOnly());
        assertEquals("elk", options.layout());
        assertEquals(RunOptions.FORMAT_JSON, options.format());
        assertEquals(3, options.maxDepth());
        assertEquals(se.deversity.codekarta.input.parser.ClassDiagramParser.UNLIMITED_MEMBERS, options.maxMembers());
        assertEquals(java.util.Set.of("Foo", "*Test"), options.customExcludes());
        assertTrue(options.includeTests());
        assertEquals("x.json", options.outputName());
    }

    @Test
    void defaultsApplyWhenOnlyInputIsGiven() {
        KartaCli.Invocation call = KartaCli.parseArgs("--input", "src");

        assertEquals(KartaCli.DEFAULT_OUTPUT, call.outputDir());
        assertEquals(RunOptions.defaults(), call.options());
    }

    @Test
    void helpNeedsNoInput() {
        assertTrue(KartaCli.parseArgs("--help").help());
        assertTrue(KartaCli.parseArgs("-h").help());
    }

    @Test
    void runOptionsRejectsAnUnknownLayoutOrFormat() {
        RunOptions defaults = RunOptions.defaults();
        IllegalArgumentException layout = assertThrows(IllegalArgumentException.class, () -> new RunOptions(
                false, "elkk", false, null, 1, false, null, 6, "svg", false));
        assertTrue(layout.getMessage().contains("elkk"));
        IllegalArgumentException format = assertThrows(IllegalArgumentException.class, () -> defaults.withFormat("png"));
        assertTrue(format.getMessage().contains("png"));
        assertEquals("elk", new RunOptions(false, "ELK", false, null, 1, false, null, 6, "JSON", false).layout(),
                "known values are accepted in any case and stored lower-case");
    }

    // --- --split-packages draws each package once (#232) ---

    @Test
    void splitPackagesDrawsEachPackageWithoutItsSubpackages(@TempDir Path dir) throws Exception {
        Path src = dir.resolve("src");
        writeFile(src.resolve("top/T.java"), "package top; public class T {}");
        writeFile(src.resolve("top/sub/U.java"), "package top.sub; public class U {}");
        Path out = dir.resolve("out");

        java.util.List<Path> written = KartaCli.runPerPackage(src, out, RunOptions.defaults().withFormat(RunOptions.FORMAT_JSON));

        assertEquals(java.util.List.of(out.resolve("top/class-diagram.json"), out.resolve("top/sub/class-diagram.json")), written);
        String top = Files.readString(out.resolve("top/class-diagram.json"));
        assertTrue(top.contains("\"top.T\""), top);
        assertFalse(top.contains("top.sub.U"), "the top diagram must not draw its subpackage again: " + top);
    }

    @Test
    void splitPackagesKeepsACrossPackageReferenceAsAStub(@TempDir Path dir) throws Exception {
        Path src = dir.resolve("src");
        writeFile(src.resolve("top/T.java"), "package top; import top.sub.U; public class T { U u; }");
        writeFile(src.resolve("top/sub/U.java"), "package top.sub; public class U { int size; }");
        Path out = dir.resolve("out");

        KartaCli.runPerPackage(src, out, RunOptions.defaults().withFormat(RunOptions.FORMAT_JSON));

        String top = Files.readString(out.resolve("top/class-diagram.json"));
        assertTrue(top.contains("\"targetId\" : \"top.sub.U\"") || top.contains("\"targetId\":\"top.sub.U\""),
                "the edge to the other package is kept: " + top);
        assertFalse(top.contains("size"), "the other package's type is a stub, without its members: " + top);
    }

    @Test
    void splitPackagesInSequenceModeResolvesCallsIntoOtherPackages(@TempDir Path dir) throws Exception {
        Path src = dir.resolve("src");
        writeFile(src.resolve("a/A.java"), "package a; import b.B; public class A { void go() { B.run(); } }");
        writeFile(src.resolve("b/B.java"), "package b; public class B { public static void run() { } }");
        Path out = dir.resolve("out");
        RunOptions sequence = new RunOptions(true, "simple", false, null, Integer.MAX_VALUE, false, null,
                6, RunOptions.FORMAT_JSON, false);

        KartaCli.runPerPackage(src, out, sequence);

        String a = Files.readString(firstJson(out.resolve("a")));
        assertTrue(a.contains("b.B.run"), "the call into package b resolves against the whole tree: " + a);
        assertFalse(a.contains("\"b.B\""), "package b's own class is not drawn in package a's diagram as a type of a: " + a);
    }

    @Test
    void splitPackagesDrawsEachPackagesStateMachineOnceEvenWhenItsEnumLivesElsewhere(@TempDir Path dir) throws Exception {
        Path src = dir.resolve("src");
        writeFile(src.resolve("model/OrderStatus.java"), "package model; public enum OrderStatus { NEW, PAID }");
        writeFile(src.resolve("service/Orders.java"), """
                package service;
                import model.OrderStatus;
                public class Orders {
                    private OrderStatus status = OrderStatus.NEW;
                    void pay() { status = OrderStatus.PAID; }
                }
                """);
        writeFile(src.resolve("service/sub/Lamp.java"), """
                package service.sub;
                public class Lamp {
                    enum Light { ON, OFF }
                    private Light light = Light.ON;
                    void off() { light = Light.OFF; }
                }
                """);
        Path out = dir.resolve("out");
        RunOptions stateMachine = new RunOptions(false, "simple", true, null, Integer.MAX_VALUE, false, null,
                6, RunOptions.FORMAT_JSON, false);

        KartaCli.runPerPackage(src, out, stateMachine);

        String service = Files.readString(firstJson(out.resolve("service")));
        assertTrue(service.contains("OrderStatus.PAID"), "the enum from package model still resolves: " + service);
        assertFalse(service.contains("Lamp.Light"), "the subpackage's machine is not drawn again: " + service);
        assertTrue(Files.readString(firstJson(out.resolve("service/sub"))).contains("Lamp.Light.OFF"));
    }

    @Test
    void splitPackagesWithModulesOnlyIsRejected(@TempDir Path dir) {
        assertTrue(errorFor("--input", "src", "--modules-only", "--split-packages").contains("--split-packages"));
        RunOptions modules = new RunOptions(false, "simple", false, null, Integer.MAX_VALUE, true, null,
                6, RunOptions.FORMAT_SVG, false);
        assertThrows(IllegalArgumentException.class, () -> KartaCli.runPerPackage(dir, dir.resolve("out"), modules));
    }

    // --- --packages-only ---

    @Test
    void packagesOnlyDrawsWhichPackageUsesWhich(@TempDir Path dir) throws Exception {
        writeFile(dir.resolve("src/shop/order/Order.java"), "package shop.order; class Order { shop.item.Item item; }");
        writeFile(dir.resolve("src/shop/item/Item.java"), "package shop.item; public class Item { }");

        Console console = execute("--input", dir.resolve("src").toString(), "--output", dir.resolve("out").toString(),
                "--packages-only", "--format", "mermaid");

        assertEquals(0, console.status(), console.err());
        assertEquals("""
                flowchart TD
                    n0["shop.item"]
                    n1["shop.order"]
                    n1 -->|"1 use"| n0
                """, Files.readString(dir.resolve("out/package-diagram.mmd")));
    }

    @Test
    void packagesOnlyHonoursExcludesAndIncludeTests(@TempDir Path dir) throws Exception {
        writeFile(dir.resolve("src/main/java/a/A.java"), "package a; public class A { }");
        writeFile(dir.resolve("src/test/java/t/T.java"), "package t; class T { a.A a; b.B b; }");
        writeFile(dir.resolve("src/main/java/b/B.java"), "package b; public class B { }");
        RunOptions options = RunOptions.builder().packagesOnly(true).includeTests(true)
                .customExcludes(java.util.Set.of("b")).format("mermaid").build();

        String drawn = Files.readString(KartaCli.run(dir, dir.resolve("out"), options));

        assertTrue(drawn.contains("\"t\"") && drawn.contains("\"a\"") && !drawn.contains("\"b\""), drawn);
    }

    @Test
    void splitPackagesWithPackagesOnlyIsRejected(@TempDir Path dir) {
        assertTrue(errorFor("--input", "src", "--packages-only", "--split-packages").contains("--packages-only"));
        assertTrue(errorFor("--input", "src", "--packages-only", "--sequence-only").contains("--packages-only"));
        RunOptions packages = RunOptions.builder().packagesOnly(true).build();
        assertThrows(IllegalArgumentException.class, () -> KartaCli.runPerPackage(dir, dir.resolve("out"), packages));
    }

    // --- --focus ---

    private static Path chain(Path dir) throws Exception {
        writeFile(dir.resolve("src/a/A.java"), "package a; public class A { b.B b; }");
        writeFile(dir.resolve("src/b/B.java"), "package b; public class B { c.C c; }");
        writeFile(dir.resolve("src/c/C.java"), "package c; public class C { d.D d; }");
        writeFile(dir.resolve("src/d/D.java"), "package d; public class D { }");
        return dir.resolve("src");
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
        "--focus A,                                  A B",
        "--focus A --focus-depth 2,                  A B C",
        "'--focus A,D --focus-depth 0',              A D",
        "--focus c.* --exclude D,                    B C",
        "--focus b --packages-only,                  a b c",
    })
    void focusDrawsOnlyWhatIsNear(String flags, String expected, @TempDir Path dir) throws Exception {
        java.util.List<String> args = new java.util.ArrayList<>(java.util.List.of("--input", chain(dir).toString(),
                "--output", dir.resolve("out").toString(), "--format", "mermaid", "--output-name", "x.mmd"));
        args.addAll(java.util.List.of(flags.split(" ")));

        Console console = execute(args.toArray(String[]::new));

        assertEquals(0, console.status(), console.err());
        assertEquals(expected, java.util.regex.Pattern.compile("n\\d+\\[\"(\\w+)\"]").matcher(Files.readString(dir.resolve("out/x.mmd")))
                .results().map(m -> m.group(1)).sorted().collect(java.util.stream.Collectors.joining(" ")));
    }

    /** A mistyped class name must not write an empty diagram, nor the whole one. */
    @Test
    void aFocusThatMatchesNothingFails(@TempDir Path dir) throws Exception {
        Console console = execute("--input", chain(dir).toString(), "--output", dir.resolve("out").toString(), "--focus", "Ordr");

        assertEquals(1, console.status());
        assertTrue(console.err().contains("Ordr"), console.err());
        assertFalse(Files.exists(dir.resolve("out/class-diagram.svg")));
    }

    @Test
    void focusIsRejectedWhereItMeansNothing(@TempDir Path dir) throws Exception {
        String src = chain(dir).toString();
        assertTrue(errorFor("--input", src, "--focus", "A", "--sequence-only").contains("--focus"));
        assertTrue(errorFor("--input", src, "--focus", "A", "--split-packages").contains("--focus"));
        assertTrue(errorFor("--input", src, "--focus", ",").contains("--focus"));
        assertTrue(errorFor("--input", src, "--focus-depth", "2").contains("--focus-depth"));
        assertTrue(errorFor("--input", src, "--focus", "A", "--focus-depth", "x").contains("--focus-depth"));

        Console file = execute("--input", dir.resolve("src/a/A.java").toString(), "--output", dir.resolve("out").toString(), "--focus", "A");
        assertEquals(1, file.status());
        assertTrue(file.err().contains("--focus"), file.err());
    }

    private static Path firstJson(Path dir) throws Exception {
        try (var files = Files.list(dir)) {
            return files.filter(p -> p.toString().endsWith(".json")).findFirst().orElseThrow();
        }
    }

    /**
     * Creating a symlink needs a privilege Windows withholds by default, so the symlink cases run
     * on CI (Linux) and report as aborted, not passed, where the link cannot be made.
     */
    private static void symlinkOrAbort(Path link, Path target) throws java.io.IOException {
        try {
            Files.createSymbolicLink(link, target);
        } catch (UnsupportedOperationException | java.nio.file.FileSystemException e) {
            org.junit.jupiter.api.Assumptions.abort("cannot create a symbolic link here: " + e.getMessage());
        }
    }

    private static void writeFile(Path file, String content) throws Exception {
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }
}
