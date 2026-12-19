package se.deversity.codekarta.input;

import se.deversity.codekarta.core.model.EdgeType;
import se.deversity.codekarta.core.model.Graph;
import se.deversity.codekarta.core.model.Group;
import se.deversity.codekarta.input.parser.ExceptionFlowParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class ExceptionFlowParserTest {

    private final ExceptionFlowParser parser = new ExceptionFlowParser();

    // ── CALLS edges (superset of CallSequenceParser) ─────────────────────────

    @Test
    void parsesClassNode(@TempDir Path dir) throws Exception {
        Path file = write(dir, "Svc.java", "public class Svc {}");
        Graph graph = parser.parse(file);
        assertNotNull(graph.findNode("Svc"));
        assertEquals("CLASS", graph.findNode("Svc").getType());
    }

    @Test
    void parsesCallEdgesWithSequenceLabels(@TempDir Path dir) throws Exception {
        Path file = write(dir, "A.java", """
                public class A {
                    B b = new B();
                    void run() {
                        b.first();
                        b.second();
                    }
                }
                """);
        Graph graph = parser.parse(file);

        assertTrue(hasCallEdge(graph, "A.run", "B.first"),  "CALLS edge to first() must exist");
        assertTrue(hasCallEdge(graph, "A.run", "B.second"), "CALLS edge to second() must exist");

        graph.getEdges().stream().filter(e -> EdgeType.CALLS.equals(e.getType())).forEach(e ->
            assertNotNull(e.getLabel(), "every CALLS edge must carry a sequence label"));
    }

    /** Both single-file parsers resolve receivers the same way: no lane for a variable name or an inline JDK type (#313). */
    @Test
    void lambdaPatternAndInlineJdkReceiversAreResolvedAsInCallSequences(@TempDir Path dir) throws Exception {
        Graph graph = parser.parse(write(dir, "E.java", """
                import java.util.List;
                public class E {
                    void go(List<Repo> repos, Object x, java.util.Properties props) throws Exception {
                        repos.forEach(r -> r.fetch());
                        if (x instanceof Repo found) { found.fetch(); }
                        props.load(System.in);
                    }
                }
                class Repo { void fetch() {} }
                """));

        assertEquals(java.util.Set.of("Repo.fetch"), graph.getEdges().stream()
                .filter(e -> EdgeType.CALLS.equals(e.getType()))
                .map(e -> e.getTargetId())
                .collect(java.util.stream.Collectors.toSet()));
    }

    // ── Catch boundary groups ────────────────────────────────────────────────

    @Test
    void createsCatchBoundaryGroupForTryCatch(@TempDir Path dir) throws Exception {
        Path file = write(dir, "Svc.java", """
                public class Svc {
                    Repo repo = new Repo();
                    void handle() {
                        try {
                            repo.fetch();
                        } catch (RuntimeException e) {
                            // handled
                        }
                    }
                }
                """);
        Graph graph = parser.parse(file);

        assertFalse(graph.getGroups().isEmpty(), "catch boundary group must be created");
        Group g = graph.getGroups().get(0);
        assertEquals("catch(RuntimeException)", g.getLabel());
        assertTrue(g.getMemberIds().stream().anyMatch(m -> m.contains("fetch")),
                "group must contain the call inside the try block");
    }

    @Test
    void groupLabelContainsAllCatchTypes(@TempDir Path dir) throws Exception {
        Path file = write(dir, "Multi.java", """
                public class Multi {
                    Repo repo = new Repo();
                    void go() {
                        try {
                            repo.call();
                        } catch (IllegalArgumentException | IllegalStateException e) {
                            // multi-catch
                        }
                    }
                }
                """);
        Graph graph = parser.parse(file);

        assertFalse(graph.getGroups().isEmpty());
        assertTrue(graph.getGroups().get(0).getLabel().contains("IllegalArgumentException"),
                "label must mention first catch type");
    }

    @Test
    void noGroupCreatedWhenTryBlockHasNoMethodCalls(@TempDir Path dir) throws Exception {
        Path file = write(dir, "Empty.java", """
                public class Empty {
                    void go() {
                        try {
                            int x = 1 + 2;
                        } catch (Exception e) {}
                    }
                }
                """);
        Graph graph = parser.parse(file);
        assertTrue(graph.getGroups().isEmpty(), "empty try block must not produce a group");
    }

    // ── EXCEPTION_PROPAGATION edges ──────────────────────────────────────────

    @Test
    void propagatesExceptionToInScopeCaller(@TempDir Path dir) throws Exception {
        Path file = write(dir, "Proc.java", """
                public class Proc {
                    void run() throws Exception {
                        // declares throws
                    }
                    void driver() {
                        run();
                    }
                }
                """);
        Graph graph = parser.parse(file);

        assertTrue(hasExceptionEdge(graph, "Proc.run", "Proc.driver"),
                "run() must propagate exception to its caller driver()");
    }

    @Test
    void createsExceptionTypeNodeWhenNoCallerInScope(@TempDir Path dir) throws Exception {
        Path file = write(dir, "Thrower.java", """
                public class Thrower {
                    void doIt() throws IllegalStateException {
                    }
                }
                """);
        Graph graph = parser.parse(file);

        assertNotNull(graph.findNode("exception:IllegalStateException"),
                "exception-type node must be created when no caller is in scope");
        assertEquals("EXCEPTION", graph.findNode("exception:IllegalStateException").getType());
        assertTrue(hasExceptionEdge(graph, "Thrower.doIt", "exception:IllegalStateException"),
                "EXCEPTION_PROPAGATION edge to exception-type node must exist");
    }

    @Test
    void propagatesMultipleDeclaredExceptionsIndependently(@TempDir Path dir) throws Exception {
        Path file = write(dir, "Multi.java", """
                public class Multi {
                    void doIt() throws IllegalArgumentException, IllegalStateException {
                    }
                }
                """);
        Graph graph = parser.parse(file);

        assertTrue(hasExceptionEdge(graph, "Multi.doIt", "exception:IllegalArgumentException"),
                "edge to IllegalArgumentException must exist");
        assertTrue(hasExceptionEdge(graph, "Multi.doIt", "exception:IllegalStateException"),
                "edge to IllegalStateException must exist");
    }

    @Test
    void propagatesChainThroughTwoMethods(@TempDir Path dir) throws Exception {
        Path file = write(dir, "Chain.java", """
                public class Chain {
                    void inner() throws Exception {
                    }
                    void outer() throws Exception {
                        inner();
                    }
                }
                """);
        Graph graph = parser.parse(file);

        // inner propagates to outer (its in-scope caller)
        assertTrue(hasExceptionEdge(graph, "Chain.inner", "Chain.outer"),
                "inner() must propagate to outer()");
        // outer has no caller → propagates to exception-type node
        assertTrue(hasExceptionEdge(graph, "Chain.outer", "exception:Exception"),
                "outer() must propagate to exception-type node");
    }

    /** The arrow back to the caller said only "throws", once per call, and two exception types shared one edge id (#314). */
    @Test
    void propagationToACallerNamesEachExceptionTypeOnce(@TempDir Path dir) throws Exception {
        Graph graph = parser.parse(write(dir, "Twice.java", """
                public class Twice {
                    void load() throws java.io.IOException, IllegalStateException {
                    }
                    void run() {
                        load();
                        load();
                    }
                }
                """));

        java.util.List<se.deversity.codekarta.core.model.Edge> thrown = graph.getEdges().stream()
                .filter(e -> EdgeType.EXCEPTION_PROPAGATION.equals(e.getType())).toList();
        assertEquals(java.util.List.of("throws IOException", "throws IllegalStateException"),
                thrown.stream().map(e -> e.getLabel()).toList());
        assertEquals(2, thrown.stream().map(e -> e.getId()).distinct().count(), "edge ids are unique");
    }

    // ── Fault tolerance ──────────────────────────────────────────────────────

    @Test
    void returnsEmptyGraphOnMalformedInput(@TempDir Path dir) throws Exception {
        Path file = write(dir, "Bad.java", "not java code %%%");
        Graph graph = parser.parse(file);
        assertNotNull(graph);
    }

    @Test
    void returnsEmptyGraphForNonExistentFile() {
        Graph graph = parser.parse(Path.of("no-such-file.java"));
        assertNotNull(graph);
        assertTrue(graph.getNodes().isEmpty());
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private boolean hasCallEdge(Graph graph, String caller, String callee) {
        return graph.getEdges().stream().anyMatch(e ->
                EdgeType.CALLS.equals(e.getType())
                        && caller.equals(e.getSourceId())
                        && callee.equals(e.getTargetId()));
    }

    private boolean hasExceptionEdge(Graph graph, String source, String target) {
        return graph.getEdges().stream().anyMatch(e ->
                EdgeType.EXCEPTION_PROPAGATION.equals(e.getType())
                        && source.equals(e.getSourceId())
                        && target.equals(e.getTargetId()));
    }


    // --- nested types, anonymous classes and overloads (#265) ---

    /**
     * {@code findAll(MethodDeclaration.class)} on a type reaches into its nested and anonymous
     * classes, so Inner's method was drawn a second time on Outer's lifeline and the anonymous
     * Runnable's run() became a method Outer never declared.
     */
    @Test
    void methodsOfNestedAndAnonymousClassesAreNotAttributedToTheEnclosingClass(@TempDir Path dir) throws Exception {
        Graph graph = parser.parse(write(dir, "Outer.java", """
                public class Outer {
                    void start() {
                        Runnable r = new Runnable() {
                            public void run() { helper(); }
                        };
                        r.run();
                    }
                    void helper() {}
                    static class Inner {
                        void innerMethod() {}
                    }
                }
                """));

        assertNotNull(graph.findNode("Inner.innerMethod"), "a nested class keeps its own methods");
        assertNull(graph.findNode("Outer.innerMethod"), "Outer does not declare innerMethod");
        assertNull(graph.findNode("Outer.run"), "Outer does not declare the anonymous Runnable's run");
        assertTrue(hasCallEdge(graph, "Outer.start", "Outer.helper"),
                "a call inside an anonymous class belongs to the method that declares it");
    }

    /**
     * Every overload shared the id {@code K.run}, so delegation from one overload to another
     * drew as a self-call and the overloads' call sequences were merged into one.
     */
    @Test
    void overloadedMethodsAreSeparateNodesAndDelegationIsNotASelfCall(@TempDir Path dir) throws Exception {
        Graph graph = parser.parse(write(dir, "K.java", """
                public class K {
                    void run(String a) { run(a, 1); }
                    void run(String a, int b) { work(); }
                    void work() {}
                }
                """));

        assertNotNull(graph.findNode("K.run(String)"));
        assertNotNull(graph.findNode("K.run(String,int)"));
        assertEquals("run", graph.findNode("K.run(String)").getLabel(), "the label stays the plain name");
        assertNull(graph.findNode("K.run"), "no merged node for both overloads");
        assertNotNull(graph.findNode("K.work"), "a method that is not overloaded keeps the plain id");
        assertTrue(hasCallEdge(graph, "K.run(String)", "K.run(String,int)"), "delegation targets the other overload");
        assertTrue(hasCallEdge(graph, "K.run(String,int)", "K.work"));
        assertTrue(graph.getEdges().stream().noneMatch(e -> e.getSourceId().equals(e.getTargetId())),
                "overload delegation is not a self-call");
    }


    // --- method references and constructors (#271) ---

    /** this::convert, processor::handle and Util::canonical are calls; they drew nothing. */
    @Test
    void methodReferencesAreCallsInSourceOrder(@TempDir Path dir) throws Exception {
        Graph graph = parser.parse(write(dir, "R.java", """
                public class R {
                    private Processor processor = new Processor();
                    void run(java.util.List<String> items) {
                        items.forEach(this::convert);
                        items.forEach(processor::handle);
                        items.forEach(Util::canonical);
                    }
                    void convert(String s) {}
                }
                class Processor { void handle(String s) {} }
                class Util { static void canonical(String s) {} }
                """));

        assertEquals(java.util.List.of("1 R.run -> R.convert", "2 R.run -> Processor.handle",
                "3 R.run -> Util.canonical"), orderedCallsFrom(graph, "R.run"));
    }

    /**
     * A constructor's body is a sequence like any method's, and new of a type declared in the
     * file is a call to its constructor; both were invisible. new of a stdlib type stays out.
     */
    @Test
    void constructorsAndInstantiationsOfFileTypesAreCalls(@TempDir Path dir) throws Exception {
        Graph graph = parser.parse(write(dir, "Order.java", """
                public class Order {
                    private final Validator validator;
                    Order(String id) {
                        java.util.List<String> notes = new java.util.ArrayList<>();
                        validator = new Validator();
                        validator.check(id);
                        audit();
                    }
                    Order(String id, int priority) { this(id); }
                    void audit() {}
                    static Order create() { return new Order("x", 1); }
                }
                class Validator { void check(String id) {} }
                """));

        assertEquals("new", graph.findNode("Order.new(String)").getLabel());
        assertEquals(java.util.List.of("1 Order.new(String) -> Validator.new",
                "2 Order.new(String) -> Validator.check", "3 Order.new(String) -> Order.audit"),
                orderedCallsFrom(graph, "Order.new(String)"));
        assertEquals(java.util.List.of("1 Order.create -> Order.new(String,int)"),
                orderedCallsFrom(graph, "Order.create"), "new picks the constructor by argument count");
    }

    /** "seq source -> target" of the CALLS edges leaving {@code source}, in sequence order. */
    private static java.util.List<String> orderedCallsFrom(Graph graph, String source) {
        return graph.getEdges().stream()
                .filter(e -> "CALLS".equals(e.getType()) && source.equals(e.getSourceId()))
                .sorted(java.util.Comparator.comparingInt(e -> Integer.parseInt(e.getLabel())))
                .map(e -> e.getLabel() + " " + e.getSourceId() + " -> " + e.getTargetId())
                .toList();
    }

    /** A constructor that declares a checked exception propagates it like a method does. */
    @Test
    void aConstructorsDeclaredExceptionPropagatesToItsCreator(@TempDir Path dir) throws Exception {
        Graph graph = parser.parse(write(dir, "Conn.java", """
                public class Conn {
                    Conn() throws java.io.IOException { }
                    static Conn open() throws java.io.IOException { return new Conn(); }
                }
                """));

        assertTrue(graph.getEdges().stream().anyMatch(e -> EdgeType.EXCEPTION_PROPAGATION.equals(e.getType())
                && "Conn.new".equals(e.getSourceId()) && "Conn.open".equals(e.getTargetId())));
    }

    /** Same receiver typing as CallSequenceParser: the variable's declared type, not its name (#268). */
    @Test
    void callsOnTypedVariablesUseTheDeclaredType(@TempDir Path dir) throws Exception {
        Graph graph = parser.parse(write(dir, "Q.java", """
                public class Q {
                    void go(Repo param, String text) {
                        Repo local = new Repo();
                        param.find();
                        local.find();
                        text.isBlank();
                    }
                }
                class Repo { void find() {} }
                """));

        assertTrue(hasCallEdge(graph, "Q.go", "Repo.find"));
        assertNull(graph.findNode("param.find"));
        assertNull(graph.findNode("local.find"));
        assertNull(graph.findNode("text.isBlank"), "a String receiver is stdlib");
    }

    /** The renderer scopes a frame to the method holding the try block, so the group must name it (#267). */
    @Test
    void aCatchBoundaryGroupNamesTheMethodThatOwnsTheTryBlock(@TempDir Path dir) throws Exception {
        Graph graph = parser.parse(write(dir, "Svc.java", """
                public class Svc {
                    void guarded() {
                        try { helper(); } catch (IllegalStateException e) { }
                    }
                    void plain() { helper(); }
                    void helper() { }
                }
                """));

        assertEquals(1, graph.getGroups().size());
        assertEquals("Svc.guarded", graph.getGroups().get(0).getProperties().get(Group.OWNER_PROPERTY));
    }

    /** The catch-boundary resolver must name the overload the call reaches, not a merged id. */
    @Test
    void aTryBlockCallingAnOverloadNamesThatOverload(@TempDir Path dir) throws Exception {
        Graph graph = parser.parse(write(dir, "K.java", """
                public class K {
                    void run(String a) {
                        try { run(a, 1); } catch (IllegalStateException e) { }
                    }
                    void run(String a, int b) { }
                }
                """));

        Group frame = graph.getGroups().get(0);
        assertEquals(java.util.List.of("K.run(String,int)"), frame.getMemberIds());
    }

    private Path write(Path dir, String name, String content) throws Exception {
        Path file = dir.resolve(name);
        Files.writeString(file, content);
        return file;
    }
}
