package se.deversity.codekarta.input;

import se.deversity.codekarta.core.model.Edge;
import se.deversity.codekarta.core.model.Graph;
import se.deversity.codekarta.input.parser.CallSequenceParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CallSequenceParserTest {

    private final CallSequenceParser parser = new CallSequenceParser();

    @Test
    void parsesClassNode(@TempDir Path dir) throws Exception {
        Path file = write(dir, "Greeter.java", "public class Greeter {}");
        Graph graph = parser.parse(file);
        assertNotNull(graph.findNode("Greeter"));
        assertEquals("CLASS", graph.findNode("Greeter").getType());
    }

    @Test
    void parsesMethodNode(@TempDir Path dir) throws Exception {
        Path file = write(dir, "Greeter.java", """
                public class Greeter {
                    void hello() {}
                }
                """);
        Graph graph = parser.parse(file);
        assertNotNull(graph.findNode("Greeter.hello"));
        assertEquals("METHOD", graph.findNode("Greeter.hello").getType());
    }

    @Test
    void parsesCallEdge(@TempDir Path dir) throws Exception {
        Path file = write(dir, "Processor.java", """
                public class Processor {
                    private Service svc = new Service();
                    void process() {
                        svc.execute();
                    }
                }
                class Service {
                    void execute() {}
                }
                """);
        Graph graph = parser.parse(file);

        assertTrue(hasCallEdge(graph, "Processor.process", "Service.execute"),
                "process() must have a CALLS edge to Service.execute(), typed by svc's declaration");
    }

    @Test
    void callEdgeCarriesSequenceLabel(@TempDir Path dir) throws Exception {
        Path file = write(dir, "A.java", """
                public class A {
                    B b = new B();
                    void run() {
                        b.first();
                        b.second();
                    }
                }
                class B {
                    void first() {}
                    void second() {}
                }
                """);
        Graph graph = parser.parse(file);

        List<Edge> callEdges = graph.getEdges().stream()
                .filter(e -> "CALLS".equals(e.getType()) && "A.run".equals(e.getSourceId()))
                .sorted((a, b2) -> Integer.compare(
                        Integer.parseInt(a.getLabel()), Integer.parseInt(b2.getLabel())))
                .toList();

        assertEquals(2, callEdges.size());
        assertEquals("1", callEdges.get(0).getLabel());
        assertEquals("2", callEdges.get(1).getLabel());
    }

    @Test
    void parsesThisCallWithNoScope(@TempDir Path dir) throws Exception {
        Path file = write(dir, "Calc.java", """
                public class Calc {
                    int compute() {
                        return add(1, 2);
                    }
                    int add(int a, int b) { return a + b; }
                }
                """);
        Graph graph = parser.parse(file);

        // add() has no scope but is declared locally, so it is qualified with the
        // owning class and joins Calc's lifeline instead of a phantom "add" lane
        assertTrue(hasCallEdge(graph, "Calc.compute", "Calc.add"),
                "compute() must have a CALLS edge to Calc.add");
    }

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

    // --- helpers ---


    /** forEachIncludedClass tested only the simple name, so a package pattern never matched (#266). */
    @Test
    void aPackageExcludeDropsTheClassesOfThatPackage(@TempDir Path dir) throws Exception {
        Path file = write(dir, "Greeter.java", """
                package com.example.util;
                public class Greeter {
                    void hello() {}
                }
                """);

        Graph graph = new CallSequenceParser(java.util.Set.of("com.example.util.*")).parse(file);

        assertTrue(graph.getNodes().isEmpty(), "every class of the excluded package is dropped");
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

    // --- receivers typed by declaration (#268) ---

    /**
     * Without symbol resolution, a call on a variable used the variable's name as the receiver,
     * so requested.isBlank() or matcher.find() drew lifelines called requested and matcher even
     * though their types (String, Matcher) are filtered as stdlib.
     */
    @Test
    void stdlibTypedVariablesAndFieldsDoNotBecomeParticipants(@TempDir Path dir) throws Exception {
        Graph graph = parser.parse(write(dir, "P.java", """
                import java.util.regex.Matcher;
                import java.util.regex.Pattern;
                public class P {
                    private static final Pattern SVG = Pattern.compile("x");
                    void run(String requested) {
                        requested.isBlank();
                        Matcher matcher = SVG.matcher(requested);
                        matcher.find();
                        for (String part : requested.split(",")) { part.isBlank(); }
                        helper();
                    }
                    void helper() {}
                }
                """));

        assertEquals(java.util.Set.of("P.run -> P.helper"), callEdges(graph),
                "only the domain call remains; String, Pattern and Matcher receivers are stdlib");
    }

    /** Three variables of one type drew three lifelines, one per variable name. */
    @Test
    void variablesOfOneTypeShareThatTypesLifeline(@TempDir Path dir) throws Exception {
        Graph graph = parser.parse(write(dir, "Q.java", """
                public class Q {
                    private Repo field = new Repo();
                    void go(Repo param) {
                        Repo local = new Repo();
                        var inferred = new Repo();
                        param.find();
                        local.find();
                        inferred.find();
                        field.find();
                    }
                }
                class Repo { void find() {} }
                """));

        // The two new Repo() inside go() are constructor calls since #271; the field initialiser's is not in a method.
        assertEquals(java.util.Set.of("Q.go -> Repo.find", "Q.go -> Repo.new"), callEdges(graph));
        assertEquals(6, graph.getEdges().size(), "one CALLS edge per call: four to Repo.find, two to Repo.new");
        for (String var : java.util.List.of("param", "local", "inferred", "field")) {
            assertNull(graph.findNode(var + ".find"), var + " must not become a participant");
        }
    }

    /** An untyped lambda parameter must not borrow the type of a field that happens to share its name. */
    @Test
    void anUntypedLambdaParameterIsNotGivenAFieldsType(@TempDir Path dir) throws Exception {
        Graph graph = parser.parse(write(dir, "L.java", """
                public class L {
                    private Repo repo = new Repo();
                    void go(java.util.List<Other> others) {
                        others.forEach(repo -> repo.touch());
                    }
                }
                class Repo { void touch() {} }
                class Other { void touch() {} }
                """));

        assertFalse(callEdges(graph).contains("L.go -> Repo.touch"),
                "the lambda's repo is an Other, not the Repo field");
    }

    // --- variable names and inline JDK types are not participants (#313) ---

    /** p -> p.touch() drew a lifeline called p. The element type of the receiver names it instead. */
    @Test
    void anUntypedLambdaParameterTakesTheElementTypeOfItsReceiver(@TempDir Path dir) throws Exception {
        Graph graph = parser.parse(write(dir, "L.java", """
                import java.util.List;
                import java.util.Map;
                import java.util.Optional;
                public class L {
                    private final List<? extends Order> orders = List.of();
                    private Book book;
                    void field() { orders.forEach(o -> o.ship()); }
                    void viaThis() { this.orders.forEach(o -> o.ship()); }
                    void pipeline() { orders.stream().filter(o -> o.isOpen()).sorted().forEach(o -> o.ship()); }
                    void localMethod() { latest().ifPresent(o -> o.ship()); }
                    void fileMethod() { book.entries().forEach(o -> o.ship()); }
                    void map(Map<Customer, Order> m) { m.forEach((c, o) -> { c.greet(); o.ship(); }); }
                    void mapValues(Map<Customer, Order> m) { m.values().forEach(o -> o.ship()); }
                    void nested(List<Customer> cs) { cs.forEach(c -> c.orders().forEach(o -> o.ship())); }
                    Optional<Order> latest() { return Optional.empty(); }
                }
                class Order { void ship() {} boolean isOpen() { return true; } }
                class Customer { void greet() {} List<Order> orders() { return List.of(); } }
                class Book { List<Order> entries() { return List.of(); } }
                """));

        assertEquals(List.of("1 L.field -> Order.ship"), orderedCallsFrom(graph, "L.field"));
        assertEquals(List.of("1 L.viaThis -> Order.ship"), orderedCallsFrom(graph, "L.viaThis"));
        assertTrue(hasCallEdge(graph, "L.pipeline", "Order.isOpen"));
        assertTrue(hasCallEdge(graph, "L.pipeline", "Order.ship"));
        assertTrue(hasCallEdge(graph, "L.localMethod", "Order.ship"));
        assertTrue(hasCallEdge(graph, "L.fileMethod", "Order.ship"));
        assertEquals(List.of("1 L.map -> Customer.greet", "2 L.map -> Order.ship"), orderedCallsFrom(graph, "L.map"));
        assertEquals(List.of("1 L.mapValues -> Order.ship"), orderedCallsFrom(graph, "L.mapValues"));
        assertTrue(hasCallEdge(graph, "L.nested", "Customer.orders"));
        assertTrue(hasCallEdge(graph, "L.nested", "Order.ship"));
        assertEquals(java.util.Set.of("L", "Order", "Customer", "Book"), participants(graph));
    }

    /** When nothing in the file tells the type, the call is left out rather than drawn on a lane named after the variable. */
    @Test
    void aCallOnAnUntypedLambdaParameterOfUnknownTypeIsSkipped(@TempDir Path dir) throws Exception {
        Graph graph = parser.parse(write(dir, "U.java", """
                import java.util.List;
                public class U<T> {
                    private List<T> items;
                    void go(Registry registry) {
                        registry.each(p -> p.getType());
                        registry.all().forEach(v -> v.render());
                        items.forEach(t -> t.render());
                        Handler h = e -> e.render();
                        helper();
                    }
                    void helper() {}
                }
                """));

        assertEquals(java.util.Set.of("U.go -> Registry.each", "U.go -> Registry.all", "U.go -> U.helper"), callEdges(graph));
    }

    /** instanceof, switch and record patterns declare variables too; record.price() drew a lifeline called record. */
    @Test
    void patternVariablesTakeTheirDeclaredType(@TempDir Path dir) throws Exception {
        Graph graph = parser.parse(write(dir, "T.java", """
                public class T {
                    private Order s;
                    void test(Object x) {
                        if (x instanceof Circle c && c.isRound()) { c.draw(); }
                    }
                    void early(Object x) {
                        if (!(x instanceof Circle c)) { return; }
                        c.draw();
                    }
                    void choose(Object x) {
                        switch (x) {
                            case Circle s -> s.draw();
                            case Square s -> s.paint();
                            case Pair(Circle left, var right) -> { left.draw(); right.paint(); }
                            default -> s.ship();
                        }
                    }
                }
                record Pair(Circle left, Square right) {}
                class Circle { boolean isRound() { return true; } void draw() {} }
                class Square { void paint() {} }
                class Order { void ship() {} }
                """));

        assertEquals(List.of("1 T.test -> Circle.isRound", "2 T.test -> Circle.draw"), orderedCallsFrom(graph, "T.test"));
        assertEquals(List.of("1 T.early -> Circle.draw"), orderedCallsFrom(graph, "T.early"));
        assertEquals(List.of("1 T.choose -> Circle.draw", "2 T.choose -> Square.paint", "3 T.choose -> Circle.draw",
                        "4 T.choose -> Order.ship"), orderedCallsFrom(graph, "T.choose"),
                "each case sees its own s, default sees the field, and right has no readable type");
    }

    /** A nested class reads the fields of the classes around it; commandSpec.validate() drew a lifeline called commandSpec. */
    @Test
    void aFieldOfAnEnclosingClassKeepsItsTypeInANestedClass(@TempDir Path dir) throws Exception {
        Graph graph = parser.parse(write(dir, "O.java", """
                public class O {
                    private Repo repo;
                    private Repo shadowed;
                    class Inner {
                        private Clock shadowed;
                        void go() { repo.find(); shadowed.tick(); }
                    }
                }
                class Repo { void find() {} }
                class Clock { void tick() {} }
                """));

        assertEquals(List.of("1 Inner.go -> Repo.find", "2 Inner.go -> Clock.tick"), orderedCallsFrom(graph, "Inner.go"));
    }

    /** java.util.Properties written in place has no import to be recognised by, and Map.Entry is imported as Map. */
    @Test
    void jdkTypesNamedInPlaceAreNotParticipants(@TempDir Path dir) throws Exception {
        Graph graph = parser.parse(write(dir, "J.java", """
                import java.util.Map;
                public class J {
                    private static final java.util.regex.Pattern P = java.util.regex.Pattern.compile("x");
                    void go(Map<String, String> m, java.io.InputStream in) throws Exception {
                        java.util.Properties props = new java.util.Properties();
                        props.load(in);
                        P.matcher("x").find();
                        P.asPredicate();
                        new java.util.Properties().load(in);
                        defaults().load(in);
                        for (Map.Entry<String, String> e : m.entrySet()) { e.getKey(); }
                        first(m).getValue();
                        m.forEach(java.util.Objects::requireNonNullElse);
                        helper();
                    }
                    java.util.Properties defaults() { return new java.util.Properties(); }
                    Map.Entry<String, String> first(Map<String, String> m) { return null; }
                    void helper() {}
                }
                """));

        assertEquals(List.of("1 J.go -> J.defaults", "2 J.go -> J.first", "3 J.go -> J.helper"),
                orderedCallsFrom(graph, "J.go"));
        assertEquals(java.util.Set.of("J"), participants(graph));
    }

    /** A JDK type is written in full precisely when a project type has its simple name: that one must stay. */
    @Test
    void aProjectTypeSharingAnInlineJdkTypesNameIsStillDrawn(@TempDir Path dir) throws Exception {
        Graph graph = parser.parse(write(dir, "D.java", """
                import com.example.calendar.Date;
                public class D {
                    void go(Date ours, java.util.Date theirs, com.example.other.Clock clock) {
                        ours.advance();
                        theirs.toInstant();
                        clock.tick();
                    }
                }
                """));

        assertEquals(List.of("1 D.go -> Date.advance", "2 D.go -> Clock.tick"), orderedCallsFrom(graph, "D.go"));
    }

    /** Participants carry simple names, so a package pattern could not reach an imported library type. */
    @Test
    void aPackageExcludeDropsReceiversImportedFromThatPackage(@TempDir Path dir) throws Exception {
        Path file = write(dir, "X.java", """
                import org.lib.ast.Expr;
                import com.example.Repo;
                public class X {
                    void go(Expr expr, Repo repo) { expr.render(); repo.find(); }
                }
                """);

        assertEquals(java.util.Set.of("X.go -> Expr.render", "X.go -> Repo.find"), callEdges(parser.parse(file)));
        assertEquals(java.util.Set.of("X.go -> Repo.find"),
                callEdges(new CallSequenceParser(java.util.Set.of("org.lib.*")).parse(file)));
    }

    /** The lifelines the renderer would draw: class nodes, and the owner part of every method id. */
    private static java.util.Set<String> participants(Graph graph) {
        return graph.getNodes().stream()
                .map(n -> "METHOD".equals(n.getType()) ? n.getId().replaceFirst("\\.[^.]*$", "") : n.getId())
                .collect(java.util.stream.Collectors.toSet());
    }

    private static java.util.Set<String> callEdges(Graph graph) {
        return graph.getEdges().stream()
                .filter(e -> "CALLS".equals(e.getType()))
                .map(e -> e.getSourceId() + " -> " + e.getTargetId())
                .collect(java.util.stream.Collectors.toSet());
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

    private boolean hasCallEdge(Graph graph, String caller, String callee) {
        return graph.getEdges().stream().anyMatch(e ->
                "CALLS".equals(e.getType())
                        && caller.equals(e.getSourceId())
                        && callee.equals(e.getTargetId()));
    }

    private Path write(Path dir, String name, String content) throws Exception {
        Path file = dir.resolve(name);
        Files.writeString(file, content);
        return file;
    }

    @Test
    void methodsOfARecordAreSequenced(@TempDir Path dir) throws Exception {
        Path file = write(dir, "Order.java", """
                public record Order(int amount) {
                    public int price() { return helper(); }
                    int helper() { return amount; }
                }
                """);

        Graph graph = parser.parse(file);

        assertNotNull(graph.findNode("Order"), "a record is a participant");
        assertNotNull(graph.findNode("Order.price"));
        assertTrue(graph.getEdges().stream().anyMatch(e ->
                "Order.price".equals(e.getSourceId()) && "Order.helper".equals(e.getTargetId())));
    }

    @Test
    void methodsOfAnEnumAreSequenced(@TempDir Path dir) throws Exception {
        Path file = write(dir, "Status.java", """
                public enum Status {
                    NEW, PAID;
                    public Status next() { return advance(); }
                    Status advance() { return PAID; }
                }
                """);

        Graph graph = parser.parse(file);

        assertTrue(graph.getEdges().stream().anyMatch(e ->
                "Status.next".equals(e.getSourceId()) && "Status.advance".equals(e.getTargetId())));
    }

    @Test
    void anInterfaceIsTypedInterface(@TempDir Path dir) throws Exception {
        Path file = write(dir, "Api.java", """
                public interface Api {
                    default int twice(int x) { return helper(x) * 2; }
                    int helper(int x);
                }
                """);

        Graph graph = parser.parse(file);

        assertEquals("INTERFACE", graph.findNode("Api").getType());
    }
}
