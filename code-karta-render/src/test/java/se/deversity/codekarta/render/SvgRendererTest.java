package se.deversity.codekarta.render;

import se.deversity.codekarta.core.model.Edge;
import se.deversity.codekarta.core.model.Graph;
import se.deversity.codekarta.core.model.Group;
import se.deversity.codekarta.core.model.Node;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SvgRendererTest {

    private final SvgRenderer renderer = new SvgRenderer();

    @Test
    void outputStartsWithXmlDeclaration() {
        Graph graph = new Graph();
        String svg = renderer.render(graph);
        assertTrue(svg.startsWith("<?xml"), "output must start with XML declaration");
    }

    @Test
    void outputContainsSvgRootElement() {
        Graph graph = new Graph();
        String svg = renderer.render(graph);
        assertTrue(svg.contains("<svg "), "output must contain <svg> element");
        assertTrue(svg.endsWith("</svg>\n"), "output must end with </svg> and a newline");
    }

    /**
     * Generated diagrams get committed, so they meet the same repository hygiene hooks as
     * hand-written files. A file without a final newline is rewritten by every
     * end-of-file-fixer, producing a diff on every regeneration that nobody made — which in
     * one real consumer cost an exclusion entry in .pre-commit-config.yaml.
     */
    @Test
    void outputEndsWithExactlyOneTrailingNewline() {
        Graph graph = new Graph();
        graph.addNode(nodeAt("A", 10, 10));
        String svg = renderer.render(graph);
        assertTrue(svg.endsWith("</svg>\n"), "output must end with a newline");
        assertFalse(svg.endsWith("\n\n"), "output must not end with a blank line");
    }

    /** Same reason as above, for the trailing-whitespace hook rather than the newline one. */
    @Test
    void noEmittedLineCarriesTrailingWhitespace() {
        Graph graph = new Graph();
        Node a = nodeAt("A", 10, 10);
        Node b = nodeAt("B", 300, 200);
        graph.addNode(a);
        graph.addNode(b);
        graph.addEdge(new Edge("a-b", "A", "B", "EXTENDS"));
        Group group = new Group("g", "pkg");
        group.getMemberIds().add("A");
        group.getMemberIds().add("B");
        graph.addGroup(group);

        String[] lines = renderer.render(graph).split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            assertEquals(line.stripTrailing(), line,
                    "line " + (i + 1) + " has trailing whitespace: [" + line + "]");
        }
    }

    private static Node nodeAt(String id, double x, double y) {
        Node node = new Node(id, "CLASS", id);
        node.setX(x);
        node.setY(y);
        node.setWidth(160.0);
        node.setHeight(86.0);
        return node;
    }

    @Test
    void rendersLaidOutNodeAsRect() {
        Graph graph = new Graph();
        Node node = new Node("A", "CLASS", "MyClass");
        node.setX(20.0); node.setY(20.0); node.setWidth(150.0); node.setHeight(50.0);
        graph.addNode(node);

        String svg = renderer.render(graph);

        assertTrue(svg.contains("class=\"node-rect\""), "node rect must carry the contract CSS class");
        assertTrue(svg.contains("MyClass"), "node label must appear in output");
    }

    @Test
    void rendersNodeTooltip() {
        Graph graph = new Graph();
        Node node = new Node("A", "CLASS", "MyClass");
        node.setX(20.0); node.setY(20.0); node.setWidth(150.0); node.setHeight(50.0);
        graph.addNode(node);

        String svg = renderer.render(graph);

        assertTrue(svg.contains("<title>"), "<title> tooltip must be present");
        assertTrue(svg.contains("MyClass"), "tooltip must contain the node label");
    }

    @Test
    void skipsNodeWithoutLayoutCoordinates() {
        Graph graph = new Graph();
        graph.addNode(new Node("Unlaid", "CLASS", "Unlaid"));

        String svg = renderer.render(graph);

        assertFalse(svg.contains("Unlaid"), "nodes without coordinates must be skipped");
    }

    @Test
    void rendersEdgePath() {
        Graph graph = new Graph();
        Node src = laid("src", "Source", 20, 20);
        Node tgt = laid("tgt", "Target", 20, 200);
        graph.addNode(src);
        graph.addNode(tgt);
        graph.addEdge(new Edge("e1", "src", "tgt", "EXTENDS"));

        String svg = renderer.render(graph);

        assertTrue(svg.contains("class=\"edge-line\""), "edge must carry the contract CSS class");
    }

    @Test
    void skipsEdgeWhenSourceNotLaidOut() {
        Graph graph = new Graph();
        graph.addNode(new Node("src", "CLASS", "Source")); // no coordinates
        Node tgt = laid("tgt", "Target", 20, 150);
        graph.addNode(tgt);
        graph.addEdge(new Edge("e1", "src", "tgt", "EXTENDS"));

        String svg = renderer.render(graph);

        assertFalse(svg.contains("class=\"edge-line\""), "edge with unlaid source must not produce an edge-line element");
    }

    @Test
    void rendersEdgeLabelWhenPresent() {
        Graph graph = new Graph();
        Node src = laid("src", "A", 20, 20);
        Node tgt = laid("tgt", "B", 20, 200);
        graph.addNode(src);
        graph.addNode(tgt);
        Edge edge = new Edge("e1", "src", "tgt", "CALLS");
        edge.setLabel("1");
        graph.addEdge(edge);

        String svg = renderer.render(graph);

        assertTrue(svg.contains(">1<"), "edge label text must appear in output");
    }

    @Test
    void rendersGroupRectForLaidOutMembers() {
        Graph graph = new Graph();
        Node n = laid("n1", "A", 40, 40);
        graph.addNode(n);
        Group group = new Group("g1", "se.deversity.codekarta");
        group.addMember("n1");
        graph.addGroup(group);

        String svg = renderer.render(graph);

        assertTrue(svg.contains("group-rect"), "group must render a rect with group-rect class");
        assertTrue(svg.contains("se.deversity.codekarta"), "group label must appear");
    }

    @Test
    void escapesXmlSpecialCharsInLabel() {
        Graph graph = new Graph();
        Node node = new Node("id", "CLASS", "<Alert & 'test'>");
        node.setX(10.0); node.setY(10.0); node.setWidth(150.0); node.setHeight(50.0);
        graph.addNode(node);

        String svg = renderer.render(graph);

        assertFalse(svg.contains("<Alert"), "raw < must be escaped");
        assertTrue(svg.contains("&lt;Alert"), "< must be escaped as &lt;");
        assertTrue(svg.contains("&amp;"), "& must be escaped");
    }

    @Test
    void acceptsCustomCssStyle() {
        Graph graph = new Graph();
        Node node = laid("n1", "X", 20, 20);
        graph.addNode(node);

        String customCss = ".node-rect { fill: red; }";
        String svg = renderer.render(graph, customCss);

        assertTrue(svg.contains("fill: red"), "custom CSS must be injected");
    }

    @Test
    void rendersClickableAttributionInBottomRightOutsideContent() {
        Graph graph = new Graph();
        Node node = laid("n1", "X", 20, 20);
        graph.addNode(node);

        String svg = renderer.render(graph);

        assertTrue(svg.contains("Created with https://github.com/PIsberg/codekarta"),
                "attribution text must be rendered");
        assertTrue(svg.contains("href=\"https://github.com/PIsberg/codekarta\""),
                "attribution must link to the project repository");
        assertTrue(svg.contains("class=\"diagram-attribution\""),
                "attribution must expose a stable CSS class");
        assertTrue(svg.contains("text-anchor=\"end\""),
                "attribution must be anchored to the right edge");
        assertTrue(svg.contains("text-decoration=\"underline\""),
                "attribution must be visibly underlined");
        assertTrue(svg.indexOf("Created with https://github.com/PIsberg/codekarta") > svg.indexOf("class=\"node-rect\""),
                "attribution must be rendered after diagram content");
    }

    @Test
    void rendersPerColorArrowMarker() {
        Graph graph = new Graph();
        Node src = laid("src", "A", 20, 20);
        Node tgt = laid("tgt", "B", 20, 200);
        graph.addNode(src);
        graph.addNode(tgt);
        graph.addEdge(new Edge("e1", "src", "tgt", "IMPLEMENTS"));

        String svg = renderer.render(graph);

        // IMPLEMENTS → color #1d4ed8, hollow triangle marker
        assertTrue(svg.contains("marker-hollow-1d4ed8"), "per-color hollow marker must be generated for IMPLEMENTS");
        assertTrue(svg.contains("url(#marker-hollow-1d4ed8)"), "edge must reference its per-color marker");
    }

    @Test
    void rendersStateTransitionDiagrams() {
        Graph graph = new Graph();
        Node open = new Node("OPEN", "STATE", "OPEN");
        open.setX(20.0); open.setY(20.0); open.setWidth(150.0); open.setHeight(50.0);
        Node closed = new Node("CLOSED", "STATE", "CLOSED");
        closed.setX(240.0); closed.setY(20.0); closed.setWidth(150.0); closed.setHeight(50.0);
        graph.addNode(open);
        graph.addNode(closed);
        Edge edge = new Edge("open-to-closed", "OPEN", "CLOSED", "TRANSITION");
        edge.setLabel("close");
        graph.addEdge(edge);

        String svg = renderer.render(graph);

        assertTrue(svg.contains("«state»"), "state nodes must use the state stereotype");
        assertTrue(svg.contains("rx=\"28.0\""), "state nodes should render as rounded state pills");
        assertTrue(svg.contains(">close<"), "transition labels should be rendered");
        assertTrue(svg.contains("marker-filled-0369a1"), "transition edges should use the state transition marker");
    }

    @Test
    void rendersCompartmentsForNodeWithProperties() {
        Graph graph = new Graph();
        Node node = new Node("W", "CLASS", "Widget");
        node.setX(20.0); node.setY(20.0); node.setWidth(180.0); node.setHeight(70.0);
        node.setProperties(Map.of(
            "fields", "name: String\ncount: int",
            "methods", "getName(): String"
        ));
        graph.addNode(node);

        String svg = renderer.render(graph);

        assertTrue(svg.contains("name<tspan fill=\"#4b5563\">: String</tspan>"), "fields compartment must appear");
        assertTrue(svg.contains("getName"), "methods compartment must appear");
        // Divider line between header and fields
        assertTrue(svg.contains("stroke-width=\"0.8\""), "compartment divider line must be present");
    }

    @Test
    void doesNotDetectClassGraphAsInteraction() {
        Graph graph = new Graph();
        Node a = laid("A", "ClassA", 20, 20);
        Node b = laid("B", "ClassB", 20, 200);
        graph.addNode(a);
        graph.addNode(b);
        graph.addEdge(new Edge("e1", "A", "B", "EXTENDS"));

        assertFalse(renderer.isInteractionGraph(graph), "CLASS/EXTENDS graph must not be detected as interaction");
    }

    @Test
    void detectsInteractionGraph() {
        Graph graph = new Graph();
        Node caller = methodNode("A.doThing", "doThing", 20, 20);
        Node callee = methodNode("B.helper", "helper", 20, 200);
        graph.addNode(caller);
        graph.addNode(callee);
        Edge e = new Edge("c1", "A.doThing", "B.helper", "CALLS");
        e.setLabel("1");
        graph.addEdge(e);

        assertTrue(renderer.isInteractionGraph(graph), "METHOD graph with integer CALLS labels must be detected as interaction");
    }

    @Test
    void rendersCustomStereotypeFromNodeProperties() {
        Graph graph = new Graph();
        Node node = new Node("Status", "CLASS", "Status");
        node.setX(20.0); node.setY(20.0); node.setWidth(180.0); node.setHeight(70.0);
        node.setProperties(Map.of(
            "fields",     "ACTIVE: String\nINACTIVE: String",
            "stereotype", "«constants»"
        ));
        graph.addNode(node);

        String svg = renderer.render(graph);

        assertTrue(svg.contains("«constants»"),
                "custom stereotype property must be rendered in SVG output");
    }

    @Test
    void rendersStdlibModulesWithMutedPalette() {
        Graph graph = new Graph();
        Node stdlibMod = new Node("java.base", "MODULE", "java.base");
        stdlibMod.setX(20.0); stdlibMod.setY(20.0); stdlibMod.setWidth(180.0); stdlibMod.setHeight(86.0);
        graph.addNode(stdlibMod);

        String svg = renderer.render(graph);

        assertFalse(svg.contains("fill=\"url(#grad-MODULE)\""),
                "java.* module must not use the default purple MODULE fill");
        assertTrue(svg.contains("fill=\"#f3f4f6\" stroke=\"#9ca3af\""),
                "java.* module must use the muted gray fill");
    }

    // --- helpers ---

    private Node laid(String id, String label, double x, double y) {
        Node n = new Node(id, "CLASS", label);
        n.setX(x); n.setY(y); n.setWidth(150.0); n.setHeight(50.0);
        return n;
    }

    private Node methodNode(String id, String label, double x, double y) {
        Node n = new Node(id, "METHOD", label);
        n.setX(x); n.setY(y); n.setWidth(150.0); n.setHeight(50.0);
        return n;
    }

    // ------------------------------------------------------------------ parallel edges (#272)

    /**
     * The bow was computed from the two centres alone, so two fields from Order to Address drew
     * the same path and the second label painted over the first.
     */
    @Test
    void parallelEdgesBetweenTheSameNodesDrawDistinctPathsAndLabels() {
        Graph graph = new Graph();
        Node order = new Node("Order", "CLASS", "Order");
        order.setX(0.0); order.setY(0.0); order.setWidth(160.0); order.setHeight(60.0);
        Node address = new Node("Address", "CLASS", "Address");
        address.setX(400.0); address.setY(0.0); address.setWidth(160.0); address.setHeight(60.0);
        graph.addNode(order);
        graph.addNode(address);
        Edge billing = new Edge("e1", "Order", "Address", "TRANSITION");
        billing.setLabel("billing");
        Edge shipping = new Edge("e2", "Order", "Address", "TRANSITION");
        shipping.setLabel("shipping");
        graph.addEdge(billing);
        graph.addEdge(shipping);

        String svg = new SvgRenderer().render(graph);

        java.util.List<String> paths = matches(svg, "data-source=\"Order\"[^>]*? d=\"([^\"]+)\"");
        java.util.List<String> labels = matches(svg, "class=\"edge-label\" data-source=\"Order\"[^>]*? x=\"([-0-9.]+\" y=\"[-0-9.]+)\"");
        assertEquals(2, paths.size());
        assertNotEquals(paths.get(0), paths.get(1), "parallel edges must not share one path");
        assertEquals(2, labels.size());
        assertNotEquals(labels.get(0), labels.get(1), "parallel edge labels must not share one position");
    }

    private static java.util.List<String> matches(String text, String regex) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(regex).matcher(text);
        java.util.List<String> found = new java.util.ArrayList<>();
        while (m.find()) {
            found.add(m.group(1));
        }
        return found;
    }
}
