package se.deversity.codekarta.input;

import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import se.deversity.codekarta.core.model.Edge;
import se.deversity.codekarta.core.model.Graph;
import se.deversity.codekarta.input.parser.CallSequenceParser;
import se.deversity.codekarta.input.parser.ExceptionFlowParser;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Which simple names the single-file sequence parsers take for JDK types when no import names them:
 * {@code import java.util.*;} and the implicit {@code java.lang} (issue #339). They follow Java's
 * own rule, where a type the file declares, imports by name or has in its package wins.
 */
class WildcardImportTest {

    enum Parser {
        CALLS_ONLY, EXCEPTION_FLOW;

        Graph parse(Path file) {
            return this == CALLS_ONLY ? new CallSequenceParser().parse(file) : new ExceptionFlowParser().parse(file);
        }
    }

    @TempDir
    Path dir;

    @ParameterizedTest
    @EnumSource
    void aJdkTypeFromAWildcardImportIsNotDrawn(Parser parser) throws IOException {
        assertCalls(parser, """
                import java.io.*;
                import java.util.*;
                class Shop { void go(Properties p, InputStream in, Repo repo) throws Exception { p.load(in); in.readAllBytes(); repo.save(); } }
                """, "Repo.save");
    }

    @ParameterizedTest
    @EnumSource
    void everyJavaLangTypeIsLeftOutWithoutAnImport(Parser parser) throws IOException {
        assertCalls(parser, """
                class Shop { void go(StackWalker walker, ThreadGroup group, Repo repo) { walker.getCallerClass(); group.interrupt(); repo.save(); } }
                """, "Repo.save");
    }

    @ParameterizedTest
    @EnumSource
    void aTypeTheFileDeclaresWins(Parser parser) throws IOException {
        assertCalls(parser, """
                import java.util.*;
                class Shop { void go(Currency c, Process p) { c.convert(); p.start(); } }
                class Currency { void convert() { } }
                class Process { void start() { } }
                """, "Currency.convert", "Process.start");
    }

    @ParameterizedTest
    @EnumSource
    void aTypeImportedByNameWins(Parser parser) throws IOException {
        assertCalls(parser, """
                import java.util.*;
                import com.acme.Currency;
                class Shop { void go(Currency c) { c.convert(); } }
                """, "Currency.convert");
    }

    @ParameterizedTest
    @EnumSource
    void aTypeInTheSamePackageWins(Parser parser) throws IOException {
        Files.writeString(dir.resolve("Currency.java"), "class Currency { void convert() { } }");
        assertCalls(parser, """
                import java.util.*;
                class Shop { void go(Currency c, Properties p) throws Exception { c.convert(); p.load(null); } }
                """, "Currency.convert");
    }

    /** Nothing in one file says what such a package holds, so its types stay. */
    @ParameterizedTest
    @EnumSource
    void aWildcardImportOfAnotherPackageHidesNothing(Parser parser) throws IOException {
        assertCalls(parser, """
                import com.acme.*;
                class Shop { void go(Properties p) { p.load(null); } }
                """, "Properties.load");
    }

    private void assertCalls(Parser parser, String source, String... expected) throws IOException {
        Path file = dir.resolve("Shop.java");
        Files.writeString(file, source);

        List<String> calls = parser.parse(file).getEdges().stream()
                .filter(e -> e.getType().equals("CALLS") && e.getSourceId().equals("Shop.go"))
                .map(Edge::getTargetId)
                .toList();

        assertEquals(List.of(expected), calls);
    }
}
