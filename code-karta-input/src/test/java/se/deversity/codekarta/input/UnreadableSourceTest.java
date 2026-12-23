package se.deversity.codekarta.input;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import se.deversity.codekarta.core.model.Graph;
import se.deversity.codekarta.input.parser.CallSequenceParser;
import se.deversity.codekarta.input.parser.ClassDiagramParser;
import se.deversity.codekarta.input.parser.ExceptionFlowParser;
import se.deversity.codekarta.input.parser.ModuleInfoParser;
import se.deversity.codekarta.input.parser.StateMachineParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Source that cannot be read in full. The contract is a warning and a partial graph; five of the
 * six parsers drew the partial graph without the warning, so code went missing in silence, and the
 * sixth warned but threw the whole file away.
 */
class UnreadableSourceTest {

    enum Parser {
        CLASS("Shop.java", file -> new ClassDiagramParser().parse(file.getParent())),
        STITCHED("Shop.java", file -> new MultiFileSequenceParser().parse(file.getParent())),
        CALLS("Shop.java", file -> new CallSequenceParser().parse(file)),
        EXCEPTIONS("Shop.java", file -> new ExceptionFlowParser().parse(file)),
        STATES("Shop.java", file -> new StateMachineParser().parse(file)),
        MODULE("module-info.java", file -> new ModuleInfoParser().parse(file)),
        MODULES("module-info.java", file -> new ModuleInfoParser().parseDirectory(file.getParent()));

        private final String fileName;
        private final Function<Path, Graph> parse;

        Parser(String fileName, Function<Path, Graph> parse) {
            this.fileName = fileName;
            this.parse = parse;
        }
    }

    @TempDir
    Path dir;

    private final List<String> warnings = new CopyOnWriteArrayList<>();
    // Held in a field: LogManager keeps loggers weakly.
    private final Logger inputTier = Logger.getLogger("se.deversity.codekarta.input");
    private final Handler capture = new Handler() {
        @Override public void publish(LogRecord record) {
            // Other test classes may log at the same time; theirs name other directories.
            if (record.getMessage().contains(dir.toString())) {
                warnings.add(record.getLevel() + " " + record.getMessage());
            }
        }
        @Override public void flush() { /* nothing is buffered */ }
        @Override public void close() { /* nothing to release */ }
    };

    @BeforeEach
    void captureTheLog() {
        inputTier.addHandler(capture);
    }

    @AfterEach
    void releaseTheLog() {
        inputTier.removeHandler(capture);
    }

    @ParameterizedTest
    @EnumSource
    void aSyntaxErrorIsReportedOnceWithItsFileAndLine(Parser parser) throws IOException {
        Path file = write(parser.fileName, parser.fileName.startsWith("module")
                ? "module shop {\n    requires ;\n}\n"
                : "class Shop {\n    void go() { int x = ; }\n}\n");

        parser.parse.apply(file);

        List<String> located = warnings.stream().filter(w -> w.contains("line 2")).toList();
        assertEquals(1, located.size(), warnings::toString);
        String warning = located.get(0);
        assertTrue(warning.startsWith("WARNING ") && warning.contains(parser.fileName), warning);
        assertTrue(warning.lines().count() == 1 && warning.length() < 400 + dir.toString().length(),
                () -> "JavaParser lists every token it expected: " + warning);
    }

    @ParameterizedTest
    @EnumSource
    void readableSourceIsNotReported(Parser parser) throws IOException {
        parser.parse.apply(write(parser.fileName, parser.fileName.startsWith("module")
                ? "module shop { requires java.sql; }" : "class Shop { void go() { } }"));

        assertEquals(List.of(), warnings);
    }

    /** The parser was held at Java 21, so 18 files of JDK 25's java.base were taken for broken. */
    @ParameterizedTest
    @ValueSource(strings = {
        "import module java.base; class Shop { }",                                                          // Java 25
        "class Shop { Shop(Object o) { if (o == null) { throw new IllegalStateException(); } super(); } }", // Java 25
        "class Shop { void go() { try { go(); } catch (IllegalStateException _) { } } }",                   // Java 22
        "record Shop(int n) { static int of(Object o) { return o instanceof Shop(var _) ? 1 : 0; } }",      // Java 22
    })
    void syntaxNewerThanJava21IsNotASyntaxError(String source) throws IOException {
        Path file = write("Shop.java", source);

        Parser.CLASS.parse.apply(file);
        Parser.STITCHED.parse.apply(file);

        assertEquals(List.of(), warnings);
    }

    /** One such byte in a comment used to lose every type in the file: "Input length = 1". */
    @ParameterizedTest
    @EnumSource
    void aFileThatIsNotUtf8IsRead(Parser parser) throws IOException {
        String source = parser.fileName.startsWith("module") ? "/** för */ module shop { }" : "/** för */ class Shop { }";

        parser.parse.apply(Files.write(dir.resolve(parser.fileName), source.getBytes(StandardCharsets.ISO_8859_1)));

        assertEquals(List.of(), warnings);
    }

    @Test
    void namesInALatin1FileAreDecoded() throws IOException {
        Files.write(dir.resolve("Shop.java"), "class Färg { }".getBytes(StandardCharsets.ISO_8859_1));

        assertNotNull(new ClassDiagramParser().parse(dir).findNode("Färg"));
    }

    @Test
    void aUtf8FileStaysUtf8() throws IOException {
        write("Shop.java", "class Färg中 { }");

        assertNotNull(new ClassDiagramParser().parse(dir).findNode("Färg中"));
    }

    @Test
    void theRestOfAFileWithASyntaxErrorIsStillStitched() throws IOException {
        write("Shop.java", """
                class Shop {
                    void go(Repo repo) { repo.save(); }
                    void broken() { int x = ; }
                }
                """);
        write("Repo.java", "class Repo { void save() { } }");

        Graph graph = new MultiFileSequenceParser().parse(dir);

        assertNotNull(graph.findNode("Shop.go"));
        assertTrue(graph.getEdges().stream().anyMatch(e -> e.getSourceId().equals("Shop.go")
                && e.getTargetId().equals("Repo.save")), () -> "call lost: " + graph.getNodes().size() + " nodes");
    }

    private Path write(String name, String source) throws IOException {
        return Files.writeString(dir.resolve(name), source);
    }
}
