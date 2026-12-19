package se.deversity.codekarta.input;

import se.deversity.codekarta.core.model.EdgeType;
import se.deversity.codekarta.core.model.Graph;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class MultiFileSequenceParserTest {

    private final MultiFileSequenceParser parser = new MultiFileSequenceParser();

    @Test
    void parsesNodesFromMultipleFiles(@TempDir Path sourceRoot) throws Exception {
        write(sourceRoot, "Service.java", "public class Service { void run() {} }");
        write(sourceRoot, "Repo.java",    "public class Repo    { void find() {} }");

        Graph graph = parser.parse(sourceRoot);

        assertNotNull(graph.findNode("Service"), "Service class node must exist");
        assertNotNull(graph.findNode("Repo"),    "Repo class node must exist");
    }

    @Test
    void stitchesCallEdgeAcrossFiles(@TempDir Path sourceRoot) throws Exception {
        write(sourceRoot, "Repo.java", """
                public class Repo {
                    public void find() {}
                }
                """);
        write(sourceRoot, "Service.java", """
                public class Service {
                    private Repo repo = new Repo();
                    public void run() {
                        repo.find();
                    }
                }
                """);

        Graph graph = parser.parse(sourceRoot);

        // Symbol solver resolves repo.find() → Repo.find; if resolution fails,
        // fall-back produces repo.find — both are valid stitched outcomes.
        boolean stitched = graph.getEdges().stream()
                .filter(e -> EdgeType.CALLS.equals(e.getType()))
                .filter(e -> "Service.run".equals(e.getSourceId()))
                .anyMatch(e -> e.getTargetId().contains("find"));

        assertTrue(stitched, "Service.run must have a CALLS edge targeting Repo.find (resolved or scope-based)");
    }

    /**
     * A call with an argument the solver cannot type falls back to the name in the source. That
     * was the simple name, so one class had two lifelines, demo.util.Ids and Ids (#314).
     */
    @Test
    void anUnresolvedStaticCallLandsOnTheQualifiedLifelineOfItsClass(@TempDir Path sourceRoot) throws Exception {
        Files.createDirectories(sourceRoot.resolve("demo/util"));
        Files.createDirectories(sourceRoot.resolve("demo/one"));
        Files.createDirectories(sourceRoot.resolve("demo/two"));
        write(sourceRoot.resolve("demo/util"), "Ids.java", """
                package demo.util;
                public class Ids {
                    public static String of(String a) { return a; }
                    public static String of(String a, int b) { return a; }
                    public static String plain(Object a) { return ""; }
                }
                """);
        write(sourceRoot.resolve("demo/one"), "Twin.java", "package demo.one; public class Twin { public static void go(Object o) {} }");
        write(sourceRoot.resolve("demo/two"), "Twin.java", "package demo.two; public class Twin { public static void go(Object o) {} }");
        write(sourceRoot, "App.java", """
                import demo.util.Ids;
                import demo.one.Twin;
                import org.missing.Lib;
                public class App {
                    void run(Lib lib) {
                        Ids.of("x");
                        Ids.of(lib.name());
                        Ids.of(lib.name(), 1);
                        Ids.plain(lib.name());
                        Twin.go(lib.name());
                        Lib.each(Ids::plain);
                        Lib.each(Twin::go);
                    }
                }
                """);

        Graph graph = parser.parse(sourceRoot);

        assertEquals(java.util.List.of("demo.util.Ids.of(String)", "demo.util.Ids.of(String)",
                        "demo.util.Ids.of(String,int)", "demo.util.Ids.plain", "Twin.go", "demo.util.Ids.plain"),
                graph.getEdges().stream().filter(e -> "App.run".equals(e.getSourceId())).map(e -> e.getTargetId()).toList(),
                "Twin is declared twice in the project, so its simple name is left as written");
    }

    /**
     * Solving App::check needs the overload of the method it is handed to, which can fail, or on a
     * library class depend on the JVM's reflection order: CI drew one call more than the committed
     * diagram (#295). The reference names its class, so the call is there either way.
     */
    @Test
    void aReferenceToTheClassesOwnMethodIsACallEvenWhenItsTargetCannotBeSolved(@TempDir Path sourceRoot) throws Exception {
        write(sourceRoot, "App.java", """
                import org.missing.Lib;
                public class App {
                    void run() {
                        Lib.each(App::check);
                        Lib.each(String::trim);
                    }
                    static boolean check(String s) { return true; }
                }
                """);

        Graph graph = parser.parse(sourceRoot);

        assertEquals(java.util.List.of("App.run -> App.check"), graph.getEdges().stream()
                .map(e -> e.getSourceId() + " -> " + e.getTargetId()).toList());
    }

    @Test
    void callEdgesCarrySequenceLabel(@TempDir Path sourceRoot) throws Exception {
        write(sourceRoot, "A.java", """
                public class A {
                    B b = new B();
                    void go() { b.first(); b.second(); }
                }
                """);
        write(sourceRoot, "B.java", """
                public class B {
                    public void first()  {}
                    public void second() {}
                }
                """);

        Graph graph = parser.parse(sourceRoot);

        long labeled = graph.getEdges().stream()
                .filter(e -> EdgeType.CALLS.equals(e.getType()) && "A.go".equals(e.getSourceId()))
                .filter(e -> e.getLabel() != null)
                .count();

        assertEquals(2, labeled, "both CALLS edges from A.go must carry sequence labels");
    }

    @Test
    void skipsModuleInfoJava(@TempDir Path sourceRoot) throws Exception {
        write(sourceRoot, "module-info.java", "module com.test {}");
        write(sourceRoot, "App.java",         "public class App {}");

        Graph graph = parser.parse(sourceRoot);

        assertNull(graph.findNode("module"), "module-info.java must be excluded");
        assertNotNull(graph.findNode("App"),  "App.java must still be parsed");
    }

    @Test
    void returnsEmptyGraphForEmptyDirectory(@TempDir Path sourceRoot) {
        Graph graph = parser.parse(sourceRoot);
        assertNotNull(graph);
        assertTrue(graph.getNodes().isEmpty());
    }

    @Test
    void returnsEmptyGraphForNonExistentDirectory() {
        Graph graph = parser.parse(Path.of("no-such-dir-xyzzy"));
        assertNotNull(graph);
        assertTrue(graph.getNodes().isEmpty());
    }

    @Test
    void excludesTypesAndMethods(@TempDir Path sourceRoot) throws Exception {
        write(sourceRoot, "A.java", """
                public class A {
                    B b = new B();
                    void go() { b.first(); b.second(); }
                }
                """);
        write(sourceRoot, "B.java", """
                public class B {
                    public void first()  {}
                    public void second() {}
                }
                """);

        MultiFileSequenceParser customParser = new MultiFileSequenceParser(java.util.Set.of("B.second"));
        Graph graph = customParser.parse(sourceRoot);

        assertNotNull(graph.findNode("A.go"));
        assertNotNull(graph.findNode("B.first"));
        assertNull(graph.findNode("B.second"), "B.second should be excluded");
    }

    @Test
    void limitsCallSequenceDepth(@TempDir Path sourceRoot) throws Exception {
        write(sourceRoot, "A.java", """
                public class A {
                    B b = new B();
                    void go() { b.first(); }
                }
                """);
        write(sourceRoot, "B.java", """
                public class B {
                    C c = new C();
                    public void first()  { c.second(); }
                }
                """);
        write(sourceRoot, "C.java", """
                public class C {
                    public void second() {}
                }
                """);

        MultiFileSequenceParser customParser = new MultiFileSequenceParser(java.util.Set.of(), 1);
        Graph graph = customParser.parse(sourceRoot);

        assertNotNull(graph.findNode("A.go"));
        assertNotNull(graph.findNode("B.first"));
        assertNull(graph.findNode("C.second"), "C.second should be pruned at depth 2");
    }

    private Path write(Path dir, String name, String content) throws Exception {
        Path file = dir.resolve(name);
        Files.writeString(file, content);
        return file;
    }

    @Test
    void repositoryRootDoesNotStitchTestCallers(@TempDir Path repo) throws Exception {
        Files.writeString(repo.resolve("pom.xml"), "<project/>");
        Path main = Files.createDirectories(repo.resolve("src/main/java"));
        Path test = Files.createDirectories(repo.resolve("src/test/java"));
        write(main, "Repo.java", "public class Repo { public void find() {} }");
        write(main, "Service.java", """
                public class Service {
                    private Repo repo = new Repo();
                    public void run() { repo.find(); }
                }
                """);
        write(test, "ServiceTest.java", """
                public class ServiceTest {
                    void runs() { new Service().run(); }
                }
                """);

        Graph production = parser.parse(repo);
        Graph withTests = new MultiFileSequenceParser(java.util.Set.of(), Integer.MAX_VALUE, true).parse(repo);

        assertNotNull(production.findNode("Service"));
        assertNull(production.findNode("ServiceTest"), "test callers must not be stitched by default");
        assertNotNull(withTests.findNode("ServiceTest"), "includeTests must stitch test callers");
    }

    @Test
    void methodsDeclaredInRecordsAndEnumsTakePartInTheSequence(@TempDir Path sourceRoot) throws Exception {
        write(sourceRoot, "Priced.java", """
                public interface Priced { int price(); }
                """);
        write(sourceRoot, "Customer.java", """
                public class Customer { String name; }
                """);
        write(sourceRoot, "Order.java", """
                public record Order(Customer customer, Status status) implements Priced {
                    public int price() { return customer.hashCode() + helper(); }
                    int helper() { return Calc.twice(2); }
                }
                """);
        write(sourceRoot, "Status.java", """
                public enum Status implements Priced { NEW, PAID; public int price() { return Calc.twice(1); } }
                """);
        write(sourceRoot, "Calc.java", """
                public class Calc { static int twice(int x) { return 2*x; }
                    public static class Inner { Customer owner; } }
                """);
        write(sourceRoot, "Service.java", """
                public class Service { Calc calc; int run(Order o) { return o.price() + Calc.twice(3); } }
                """);

        Graph graph = parser.parse(sourceRoot);

        java.util.Set<String> calls = graph.getEdges().stream()
                .filter(e -> EdgeType.CALLS.equals(e.getType()))
                .map(e -> e.getSourceId() + " -> " + e.getTargetId())
                .collect(java.util.stream.Collectors.toSet());
        assertEquals(java.util.Set.of(
                "Service.run -> Order.price",
                "Service.run -> Calc.twice",
                "Order.price -> Order.helper",
                "Order.helper -> Calc.twice",
                "Status.price -> Calc.twice"), calls);
        assertNotNull(graph.findNode("Order"), "a record is a participant");
        assertNotNull(graph.findNode("Status"), "an enum is a participant");
    }

    /**
     * The class javadoc and @AIContext both say catch-boundary groups belong to
     * ExceptionFlowParser, and --sequence-only on a directory added them anyway (#267).
     */
    @Test
    void stitchedSequencesCarryNoCatchBoundaryGroups(@TempDir Path sourceRoot) throws Exception {
        write(sourceRoot, "Svc.java", """
                public class Svc {
                    void guarded() {
                        try { helper(); } catch (IllegalStateException e) { }
                    }
                    void helper() { }
                }
                """);

        Graph graph = parser.parse(sourceRoot);

        assertTrue(graph.getGroups().isEmpty(), "multi-file sequence diagrams draw no try/catch frames");
    }

    // --- deterministic overload choice (#276) ---

    /**
     * Same-arity overloads are told apart by the arguments' static types, so each call names the
     * overload it reaches. On guava the solver's choice is not stable between runs (#276's corpus
     * gate found it, see the issue linked there); this pins the choice where it is.
     */
    @Test
    void sameArityOverloadsAreChosenByTheArgumentsStaticTypes(@TempDir Path sourceRoot) throws Exception {
        Path pkg = Files.createDirectories(sourceRoot.resolve("p"));
        write(pkg, "Maps.java", """
                package p;
                import java.util.*;
                public class Maps {
                    static void transform(Map<String, String> m) {}
                    static void transform(SortedMap<String, String> m) {}
                    static void transform(NavigableMap<String, String> m) {}
                }
                """);
        write(pkg, "Caller.java", """
                package p;
                import java.util.*;
                public class Caller {
                    void plain(Map<String, String> m) { Maps.transform(m); }
                    void sorted(SortedMap<String, String> m) { Maps.transform(m); }
                    void navigable(TreeMap<String, String> m) { Maps.transform(m); }
                }
                """);

        java.util.Set<String> first = callEdges(parser.parse(sourceRoot));
        java.util.Set<String> second = callEdges(new MultiFileSequenceParser().parse(sourceRoot));

        assertTrue(first.contains("p.Caller.plain -> p.Maps.transform(Map)"), first.toString());
        assertTrue(first.contains("p.Caller.sorted -> p.Maps.transform(SortedMap)"), first.toString());
        assertTrue(first.contains("p.Caller.navigable -> p.Maps.transform(NavigableMap)"),
                "a TreeMap goes to the most specific overload that accepts it: " + first);
        assertEquals(first, second, "two parses of the same sources agree");
    }

    // --- method references and constructors (#271) ---

    @Test
    void methodReferencesAndConstructorsAreCallsAcrossFiles(@TempDir Path sourceRoot) throws Exception {
        Path pkg = Files.createDirectories(sourceRoot.resolve("p"));
        write(pkg, "R.java", "package p;\n" + """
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
                """.replace("    void convert(String s) {}",
                        "    void convert(String s) {}\n    java.util.function.Supplier<Processor> make() { return Processor::new; }"));
        write(pkg, "Order.java", "package p;\n" + """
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
                """);

        Graph graph = parser.parse(sourceRoot);

        java.util.Set<String> calls = callEdges(graph);
        java.util.List<String> expected = java.util.List.of(
                "p.R.run -> p.R.convert", "p.R.run -> p.Processor.handle", "p.R.run -> p.Util.canonical",
                "p.R.make -> p.Processor.new",
                "p.Order.new(String) -> p.Validator.new", "p.Order.new(String) -> p.Validator.check",
                "p.Order.new(String) -> p.Order.audit", "p.Order.create -> p.Order.new(String,int)");
        assertEquals(java.util.List.of(), expected.stream().filter(c -> !calls.contains(c)).toList(),
                "calls missing from the stitched graph");
        assertTrue(calls.stream().noneMatch(c -> c.contains("ArrayList")), "stdlib constructors stay out");
    }

    // --- nested types, anonymous classes and overloads (#265) ---

    @Test
    void methodsOfNestedAndAnonymousClassesAreNotAttributedToTheEnclosingClass(@TempDir Path sourceRoot) throws Exception {
        write(Files.createDirectories(sourceRoot.resolve("p")), "Outer.java", "package p;\n" + """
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
                """);

        Graph graph = parser.parse(sourceRoot);

        assertNotNull(graph.findNode("p.Outer.Inner.innerMethod"), "a nested class keeps its own methods");
        assertNull(graph.findNode("p.Outer.innerMethod"), "Outer does not declare innerMethod");
        assertNull(graph.findNode("p.Outer.run"), "Outer does not declare the anonymous Runnable's run");
        assertTrue(callEdges(graph).contains("p.Outer.start -> p.Outer.helper"),
                "a call inside an anonymous class belongs to the method that declares it");
    }

    @Test
    void overloadedMethodsAreSeparateNodesAndDelegationIsNotASelfCall(@TempDir Path sourceRoot) throws Exception {
        Path pkg = Files.createDirectories(sourceRoot.resolve("p"));
        write(pkg, "K.java", "package p;\n" + """
                public class K {
                    void run(String a) { run(a, 1); }
                    void run(String a, int b) { work(); }
                    void work() {}
                }
                """);
        write(pkg, "Caller.java", """
                package p;
                public class Caller {
                    void go(K k) { k.run("x"); k.run("x", 2); }
                }
                """);

        Graph graph = parser.parse(sourceRoot);

        assertNotNull(graph.findNode("p.K.run(String)"));
        assertNotNull(graph.findNode("p.K.run(String,int)"));
        assertNull(graph.findNode("p.K.run"), "no merged node for both overloads");
        assertEquals(java.util.Set.of(
                "p.K.run(String) -> p.K.run(String,int)",
                "p.K.run(String,int) -> p.K.work",
                "p.Caller.go -> p.K.run(String)",
                "p.Caller.go -> p.K.run(String,int)"), callEdges(graph),
                "each call reaches the overload it resolves to, and none is a self-call");
    }

    // --- recursion and cycles under --max-depth (#229) ---

    private static java.util.Set<String> callEdges(Graph graph) {
        return graph.getEdges().stream()
                .filter(e -> EdgeType.CALLS.equals(e.getType()))
                .map(e -> e.getSourceId() + " -> " + e.getTargetId())
                .collect(java.util.stream.Collectors.toSet());
    }

    @Test
    void maxDepthKeepsTheCallTreeOfARecursiveEntryMethod(@TempDir Path sourceRoot) throws Exception {
        write(sourceRoot, "Walker.java", """
                public class Walker {
                    void walk(int n) { visit(n); if (n > 0) walk(n - 1); }
                    void visit(int n) { Helper.log(n); }
                }
                """);
        write(sourceRoot, "Helper.java", "public class Helper { static void log(int n) { } }");

        Graph graph = new MultiFileSequenceParser(java.util.Set.of(), 3).parse(sourceRoot);

        assertEquals(java.util.Set.of("Walker.walk -> Walker.visit", "Walker.walk -> Walker.walk",
                "Walker.visit -> Helper.log"), callEdges(graph), "the real depth is 2, so depth 3 keeps everything");
    }

    @Test
    void maxDepthCountsFromTheFirstMethodOfACycleWithNoOutsideCaller(@TempDir Path sourceRoot) throws Exception {
        write(sourceRoot, "A.java", "public class A { static void ping() { B.pong(); } }");
        write(sourceRoot, "B.java", "public class B { static void pong() { A.ping(); C.log(); } }");
        write(sourceRoot, "C.java", "public class C { static void log() { D.sink(); } }");
        write(sourceRoot, "D.java", "public class D { static void sink() { } }");

        Graph graph = new MultiFileSequenceParser(java.util.Set.of(), 2).parse(sourceRoot);

        assertEquals(java.util.Set.of("A.ping -> B.pong", "B.pong -> A.ping", "B.pong -> C.log"), callEdges(graph),
                "A.ping is depth 0, B.pong 1, C.log 2; D.sink at depth 3 is pruned rather than restarting at 0");
    }

    @Test
    void anInterfaceIsTypedInterface(@TempDir Path sourceRoot) throws Exception {
        write(sourceRoot, "Priced.java", "public interface Priced { int price(); }");
        write(sourceRoot, "Order.java", "public class Order implements Priced { public int price() { return 1; } }");

        Graph graph = parser.parse(sourceRoot);

        assertEquals("INTERFACE", graph.findNode("Priced").getType());
        assertEquals("CLASS", graph.findNode("Order").getType());
    }
}
