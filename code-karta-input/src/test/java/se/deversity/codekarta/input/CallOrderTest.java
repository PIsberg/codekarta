package se.deversity.codekarta.input;

import org.junit.jupiter.api.Test;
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
import java.util.Comparator;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The order in which each sequence parser numbers the calls of one method (issue #338). All three
 * used JavaParser's visitor, which goes through a statement's parts by name, not by position: an
 * else branch before its then branch, a loop's body before its condition, catch before try.
 */
class CallOrderTest {

    enum Parser {
        CALLS_ONLY, EXCEPTION_FLOW, DIRECTORY;

        Graph parse(Path file) {
            return switch (this) {
                case CALLS_ONLY     -> new CallSequenceParser().parse(file);
                case EXCEPTION_FLOW -> new ExceptionFlowParser().parse(file);
                case DIRECTORY      -> new MultiFileSequenceParser().parse(file.getParent());
            };
        }
    }

    @TempDir
    Path dir;

    @ParameterizedTest
    @EnumSource
    void branchesAreInTheOrderWritten(Parser parser) throws IOException {
        assertOrder(parser, "if (s.a()) { s.b(); } else if (s.c()) { s.d(); } else { s.e(); }", "a", "b", "c", "d", "e");
        assertOrder(parser, "int x = s.a() ? s.b() ? 1 : 2 : s.c() ? 3 : 4;", "a", "b", "c");
        assertOrder(parser, "switch (s.n()) { case 1: s.a(); break; default: s.b(); }", "n", "a", "b");
        assertOrder(parser, "int x = switch (s.n()) { case 1 -> s.m(); default -> { s.a(); yield 2; } };", "n", "m", "a");
    }

    @ParameterizedTest
    @EnumSource
    void aLoopsHeaderComesBeforeItsBody(Parser parser) throws IOException {
        assertOrder(parser, "while (s.a()) { s.b(); }", "a", "b");
        assertOrder(parser, "do { s.a(); } while (s.b());", "a", "b");
        assertOrder(parser, "for (Object o : s.all()) { s.a(); }", "all", "a");
        assertOrder(parser, "for (int i = s.n(); s.a(); i = s.m()) { s.b(); }", "n", "a", "m", "b");
    }

    @ParameterizedTest
    @EnumSource
    void aTryBlockComesBeforeItsHandlers(Parser parser) throws IOException {
        assertOrder(parser, "try { s.a(); } catch (RuntimeException e) { s.b(); } finally { s.c(); }", "a", "b", "c");
        assertOrder(parser, "try (Res r = s.res()) { s.a(); } catch (Exception e) { s.b(); }", "res", "a", "b");
    }

    /** The receiver exists before the arguments are evaluated; the call itself is numbered before both its arguments. */
    @ParameterizedTest
    @EnumSource
    void aReceiverComesBeforeTheCallAndTheCallBeforeItsArguments(Parser parser) throws IOException {
        assertOrder(parser, "own().use(s.n() + s.m());", "own", "use", "n", "m");
        assertOrder(parser, "own().run(s::d);", "own", "run", "d");
        assertOrder(parser, "s.run(() -> { s.a(); s.b(); });", "run", "a", "b");
        assertOrder(parser, "s.run(new Runnable() { public void run() { s.a(); s.b(); } });", "run", "a", "b");
    }

    /** Only the symbol solver knows what a call on another call's result reaches. */
    @Test
    void aChainIsInTheOrderItRuns() throws IOException {
        assertOrder(Parser.DIRECTORY, "s.self().self2().use(s.n());", "self", "self2", "use", "n");
        assertOrder(Parser.DIRECTORY, "s.run(s.self()::d);", "run", "self", "d");
    }

    private void assertOrder(Parser parser, String body, String... expected) throws IOException {
        Path file = dir.resolve("Order.java");
        Files.writeString(file, """
                class Order {
                    private final Svc s = new Svc();
                    Svc own() { return s; }
                    void go() throws Exception { %s }
                }
                class Svc {
                    boolean a() { return true; }
                    boolean b() { return true; }
                    boolean c() { return true; }
                    void d() { }
                    void e() { }
                    int n() { return 1; }
                    int m() { return 1; }
                    void use(int n) { }
                    void run(Runnable r) { }
                    Svc self() { return this; }
                    Svc self2() { return this; }
                    Object[] all() { return null; }
                    Res res() { return null; }
                }
                class Res implements AutoCloseable { public void close() { } }
                """.formatted(body));

        List<String> calls = parser.parse(file).getEdges().stream()
                .filter(e -> e.getType().equals("CALLS") && e.getSourceId().equals("Order.go"))
                .sorted(Comparator.comparingInt(e -> Integer.parseInt(e.getLabel())))
                .map(Edge::getTargetId)
                .map(id -> id.substring(id.lastIndexOf('.') + 1))
                .toList();

        assertEquals(List.of(expected), calls, body);
    }
}
