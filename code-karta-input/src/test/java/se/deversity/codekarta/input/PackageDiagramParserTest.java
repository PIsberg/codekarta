package se.deversity.codekarta.input;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import se.deversity.codekarta.core.model.Graph;
import se.deversity.codekarta.core.model.Group;
import se.deversity.codekarta.core.model.Node;
import se.deversity.codekarta.input.parser.PackageDiagramParser;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PackageDiagramParserTest {

    @TempDir
    Path dir;

    @Test
    void anEdgeSaysHowOftenOnePackageUsesAnother() throws IOException {
        write("shop.order", "Order", "import shop.item.Item; class Order { Item first; java.util.List<Item> rest; Line line; }");
        write("shop.order", "Line", "class Line { }");
        write("shop.item", "Item", "public class Item { }");

        Graph graph = parse();

        assertEquals(List.of("PACKAGE shop.item", "PACKAGE shop.order"),
                graph.getNodes().stream().map(n -> n.getType() + " " + n.getId()).toList());
        assertEquals(List.of("shop.order -REQUIRES-> shop.item (2 uses)"), edges(graph));
        assertEquals(List.of(), graph.getGroups());
    }

    /** Whatever makes the compiler need b.B, once each. */
    @ParameterizedTest
    @ValueSource(strings = {
        "import b.B; class A extends B { }",
        "import b.B; class A { B field; }",
        "import b.*; class A { void go(B b) { } }",
        "import b.B; class A { Object o = new B(); }",
        "import b.B; class A { Object o = (Runnable) B::run; }",
        "import b.B; class A { int n = B.SIZE; }",
        "import b.B; class A { void go() { B.run(); } }",
        "import b.B; @B class A { }",
        "import b.B; class A { void go() { try { } catch (B e) { } } }",
        "import b.B; class A { B.Inner inner; }",
        "import b.B; class A { void go() { B.Inner.run(); } }",
        "import static b.B.run; class A { void go() { run(); } }",
        "import static b.B.*; class A { void go() { run(); } }",
        "import b.B; class A { void go(int B) { B.run(B); } }",
        "class A { b.B field; }",
        "class A { void go() { b.B.run(); } }",
        "class A { int n = b.B.Inner.SIZE; }",
        "import module java.base; import b.B; class A { B field; }",
    })
    void everyKindOfUseIsCountedOnce(String source) throws IOException {
        write("a", "A", source);
        write("b", "B", "public class B { public static class Inner { } }");

        assertEquals(List.of("a -REQUIRES-> b (1 use)"), edges(parse()));
    }

    /**
     * The class diagram links a name it cannot place to the only type that has it. Between packages
     * that would be a dependency nobody wrote: java.awt.List is not b.List.
     */
    @ParameterizedTest
    @ValueSource(strings = {
        "class A { List field; }",
        "import java.awt.List; class A { List field; }",
        "import java.util.*; class A { List field; }",
        "import b.List; class A { }",                           // an unused import, or one for javadoc
        "import b.List; class A { static class List { } List field; }",
        "import b.List; class A { void go() { String list = \"b.List\"; list.trim(); } }",
    })
    void nothingIsGuessed(String source) throws IOException {
        write("a", "A", source);
        write("b", "List", "public class List { }");

        assertEquals(List.of(), edges(parse()));
    }

    @Test
    void packagesThatDependOnEachOtherAreFramed() throws IOException {
        write("a", "A", "class A { b.B b; }");
        write("b", "B", "public class B { c.C c; }");
        write("c", "C", "public class C { a.A a; d.D d; }");
        write("d", "D", "public class D { }");
        write("x", "X", "public class X { y.Y y; }");
        write("y", "Y", "public class Y { x.X x; a.A a; }");

        List<Group> cycles = parse().getGroups();

        assertEquals(List.of(List.of("a", "b", "c"), List.of("x", "y")), cycles.stream().map(Group::getMemberIds).toList());
        assertEquals(List.of("dependency cycle", "dependency cycle"), cycles.stream().map(Group::getLabel).toList());
        assertEquals(2, cycles.stream().map(Group::getId).distinct().count());
    }

    @Test
    void excludesDropPackagesAndTheUsesOfSingleTypes() throws IOException {
        write("a", "A", "class A { b.B b; b.Util util; c.C c; }");
        write("a", "ATest", "class ATest { b.B b; }");
        write("b", "B", "public class B { }");
        write("b", "Util", "public class Util { }");
        write("c", "C", "public class C { }");
        write("d.e", "E", "public class E { a.A a; }");

        assertEquals(List.of("a -REQUIRES-> b (1 use)"), edges(parse("*Test", "Util", "c", "d.*")));
        assertEquals(List.of("a", "b"), parse("*Test", "Util", "c", "d.*").getNodes().stream().map(Node::getId).toList());
    }

    @Test
    void filesWithoutAPackageShareABox() throws IOException {
        Files.writeString(dir.resolve("Main.java"), "class Main { void main() { a.A.run(); } }");
        write("a", "A", "public class A { }");

        assertEquals(List.of("(default package) -REQUIRES-> a (1 use)"), edges(parse()));
    }

    @Test
    void testSourcesAreReadOnlyWhenAskedFor() throws IOException {
        Files.createDirectories(dir.resolve("src/test/java/t"));
        Files.writeString(dir.resolve("src/test/java/t/T.java"), "package t; class T { a.A a; }");
        write("a", "A", "public class A { }");

        assertEquals(List.of(), edges(parse()));
        assertEquals(List.of("t -REQUIRES-> a (1 use)"), edges(new PackageDiagramParser(Set.of(), true).parse(dir)));
    }

    @Test
    void whatCannotBeReadGivesAPartialGraph() throws IOException {
        write("a", "A", "class A { b.B b; void broken( }");
        write("b", "B", "public class B { }");

        assertTrue(parse().getNodes().stream().anyMatch(n -> n.getId().equals("b")));
        assertEquals(List.of(), new PackageDiagramParser().parse(dir.resolve("absent")).getNodes());
    }

    private Graph parse(String... excludes) {
        return new PackageDiagramParser(Set.of(excludes), false).parse(dir);
    }

    private static List<String> edges(Graph graph) {
        return graph.getEdges().stream()
                .map(e -> e.getSourceId() + " -" + e.getType() + "-> " + e.getTargetId() + " (" + e.getLabel() + ")").toList();
    }

    private void write(String packageName, String type, String source) throws IOException {
        Path directory = Files.createDirectories(dir.resolve(packageName.replace('.', '/')));
        Files.writeString(directory.resolve(type + ".java"), "package " + packageName + "; " + source);
    }
}
