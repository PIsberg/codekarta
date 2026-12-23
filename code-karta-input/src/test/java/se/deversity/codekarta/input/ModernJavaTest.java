package se.deversity.codekarta.input;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import se.deversity.codekarta.core.model.Edge;
import se.deversity.codekarta.core.model.Graph;
import se.deversity.codekarta.input.parser.CallSequenceParser;
import se.deversity.codekarta.input.parser.ClassDiagramParser;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * What newer syntax than Java 21's means for a diagram. That it is not taken for a syntax error is
 * {@link UnreadableSourceTest}'s to check.
 */
class ModernJavaTest {

    @TempDir
    Path dir;

    @ParameterizedTest
    @ValueSource(strings = {
        "Shop(Repo repo) { if (repo == null) { throw new IllegalArgumentException(); } super(); }", // Java 25
        "void parse() { try { check(); } catch (IllegalStateException _) { } }",                    // Java 22
        "int size(Object o) { return o instanceof Item(var _, int n) ? n : 0; }",                   // Java 22
    })
    void aFileWithNewerSyntaxIsStitchedLikeAnyOther(String member) throws IOException {
        write("Shop.java", "class Shop { " + member + " void go(Repo repo) { repo.save(); } void check() { } }");
        write("Repo.java", "class Repo { void save() { } }");

        assertEquals(List.of("Repo.save"), callsFrom("Shop.go", new MultiFileSequenceParser().parse(dir)));
    }

    /** Java 25: a file of methods without a class. The compiler names the class after the file. */
    @Test
    void aCompactSourceFileIsNamedAfterItsFile() throws IOException {
        Path file = write("Hello.java", "void main() { greet(); }\nvoid greet() { }\n");

        Graph classes = new ClassDiagramParser().parse(dir);
        assertEquals("Hello", classes.getNodes().get(0).getLabel());
        assertEquals(1, classes.getNodes().size());
        assertEquals(List.of("Hello.greet"), callsFrom("Hello.main", new CallSequenceParser().parse(file)));
        assertEquals(List.of("Hello.greet"), callsFrom("Hello.main", new MultiFileSequenceParser().parse(dir)));
    }

    /** Java 25. Only the types of the module that is named, so a Button is not taken for java.desktop's. */
    @Test
    void aModuleImportBringsInTheTypesOfThatModule() throws IOException {
        Path file = write("Shop.java", """
                import module java.base;
                import module java.sql;
                class Shop { void go(Properties p, Connection c, Button b) throws Exception { p.load(null); c.commit(); b.press(); } }
                """);

        assertEquals(List.of("Button.press"), callsFrom("Shop.go", new CallSequenceParser().parse(file)));
    }

    /** Types come and go between JDK versions; source of any age is drawn, so the list has them all. */
    @Test
    void typesOfOlderAndNewerJdksAreBothKnown() throws IOException {
        Path file = write("Shop.java", """
                import java.applet.*;
                import java.util.stream.*;
                class Shop { void go(Applet old, Gatherer fresh, Repo repo) { old.showStatus(""); fresh.integrator(); repo.save(); } }
                """);

        assertEquals(List.of("Repo.save"), callsFrom("Shop.go", new CallSequenceParser().parse(file)));
    }

    @Test
    void aModuleImportIsNotATypeImport() throws IOException {
        write("Shop.java", "import module java.base; class Shop { base field; }");
        write("Base.java", "package other; class base { }");

        Graph graph = new ClassDiagramParser().parse(dir);

        assertNotNull(graph.findNode("Shop"));
        assertNull(graph.findNode("java.base"));
        assertEquals(List.of("other.base"), graph.getEdges().stream().map(Edge::getTargetId).toList());
    }

    private static List<String> callsFrom(String method, Graph graph) {
        return graph.getEdges().stream().filter(e -> e.getSourceId().equals(method)).map(Edge::getTargetId).toList();
    }

    private Path write(String name, String source) throws IOException {
        return Files.writeString(dir.resolve(name), source);
    }
}
