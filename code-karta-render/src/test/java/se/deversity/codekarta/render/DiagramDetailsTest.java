package se.deversity.codekarta.render;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import se.deversity.codekarta.core.model.Edge;
import se.deversity.codekarta.core.model.Graph;
import se.deversity.codekarta.core.model.Group;
import se.deversity.codekarta.core.model.Node;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What a reader can tell from a drawn diagram without knowing code-karta: full member signatures,
 * where a state machine starts and ends, what the colours mean, and all of it in the dark
 * (issue #316).
 */
class DiagramDetailsTest {

    private final SvgRenderer renderer = new SvgRenderer();

    // ------------------------------------------------------------------ members

    @Test
    void aShortenedMemberHasItsFullTextAsATooltip() {
        String svg = drawMembers("fields", "properties: Map<String,String>");

        // (180 - 16) / 6 = 27 characters: 26 kept plus the ellipsis
        assertTrue(svg.contains("<title>properties: Map&lt;String,String&gt;</title>"), svg);
        assertTrue(svg.contains("properties<tspan fill=\"#4b5563\">: Map&lt;String,Str…</tspan></text>"), svg);
    }

    @Test
    void aMemberShownInFullNeedsNoTooltip() {
        assertFalse(drawMembers("fields", "name: String").contains("<title>name"));
    }

    @Test
    void aMembersNameStandsOutFromItsType() {
        String svg = drawMembers("methods", "find(String): Order\nclose()\n…(+2 more)");

        assertTrue(svg.contains("fill=\"#1f2937\" dominant-baseline=\"central\">find(String)<tspan fill=\"#4b5563\">: Order</tspan></text>"), svg);
        assertTrue(svg.contains(">close()</text>"), "no type, nothing to set apart");
        assertTrue(svg.contains(">…(+2 more)</text>"));
    }

    @Test
    void membersAreSetInAMonospaceFont() {
        assertTrue(drawMembers("fields", "name: String").contains("<text class=\"member\" x=\"8.0\" y=\"57.5\" font-family=\"monospace\""));
        assertTrue(renderer.defaultCss().contains(".member { font-family: 'JetBrains Mono'"), "over the stylesheet's own font for text");
    }

    /** UML's marks (#345): + # ~ - before the name, static underlined, abstract in italics. */
    @Test
    void membersShowTheirModifiers() {
        Node node = node("Order", "CLASS", 0, 0);
        node.setProperties(Map.of(
                "fields", "id: long\ncount: int\n…(+2 more)",
                "fieldModifiers", "private\npackage static",
                "methods", "Order()\ntotal(): int",
                "methodModifiers", "protected\npublic abstract"));

        String svg = renderer.renderNode(node);

        assertTrue(svg.contains("dominant-baseline=\"central\">-id<tspan"), svg);
        assertTrue(svg.contains("dominant-baseline=\"central\" text-decoration=\"underline\">~count<tspan"), svg);
        assertTrue(svg.contains("dominant-baseline=\"central\">…(+2 more)</text>"), "the summary line has none");
        assertTrue(svg.contains("dominant-baseline=\"central\">#Order()</text>"), svg);
        assertTrue(svg.contains("dominant-baseline=\"central\" font-style=\"italic\">+total()<tspan"), svg);
    }

    private String drawMembers(String section, String lines) {
        Node node = node("Order", "CLASS", 0, 0);
        node.setProperties(Map.of(section, lines));
        return renderer.renderNode(node);
    }

    // ------------------------------------------------------------------ states

    /** NEW -> PAID -> SHIPPED, with PAID also reached from itself, and UNUSED in no transition. */
    private static Graph machine() {
        Graph graph = new Graph();
        for (String state : List.of("NEW", "PAID", "SHIPPED", "UNUSED")) {
            graph.addNode(node("S." + state, "STATE", 0, graph.getNodes().size() * 150));
        }
        graph.addEdge(new Edge("t1", "S.NEW", "S.PAID", "TRANSITION"));
        graph.addEdge(new Edge("t2", "S.PAID", "S.PAID", "TRANSITION"));
        graph.addEdge(new Edge("t3", "S.PAID", "S.SHIPPED", "TRANSITION"));
        return graph;
    }

    @Test
    void theStateAMachineStartsInHasADot() {
        String svg = renderer.render(machine());

        assertTrue(drawn(svg, "S.NEW").contains("<circle class=\"state-initial\" cx=\"90.0\" cy=\"14.0\" r=\"5.0\""), svg);
        assertEquals(List.of("S.NEW"), marked(svg, "state-initial"));
    }

    @Test
    void theStateAMachineEndsInHasADoubleBorder() {
        String svg = renderer.render(machine());

        assertTrue(drawn(svg, "S.SHIPPED").contains("<rect class=\"state-final\" x=\"4.0\" y=\"304.0\" width=\"172.0\" height=\"78.0\""), svg);
        assertEquals(List.of("S.SHIPPED"), marked(svg, "state-final"));
    }

    @Test
    void aStateThatOnlyReturnsToItselfNeitherStartsNorEndsAnything() {
        Graph graph = new Graph();
        graph.addNode(node("S.IDLE", "STATE", 0, 0));
        graph.addEdge(new Edge("t1", "S.IDLE", "S.IDLE", "TRANSITION"));

        String svg = renderer.render(graph);

        assertFalse(svg.contains("class=\"state-"), svg);
    }

    private static List<String> marked(String svg, String mark) {
        return machine().getNodes().stream().map(Node::getId).filter(id -> drawn(svg, id).contains(mark)).toList();
    }

    private static String drawn(String svg, String id) {
        int start = svg.indexOf("<g id=\"" + id + "\">");
        return svg.substring(start, svg.indexOf("</g>", start));
    }

    // ------------------------------------------------------------------ legend

    @Test
    void theLegendNamesNodeKindsAndEdgeKindsInOneStrip() {
        Graph graph = new Graph();
        graph.addNode(node("a", "CLASS", 0, 0));
        graph.addNode(node("b", "INTERFACE", 400, 0));
        graph.addEdge(new Edge("e1", "a", "b", "IMPLEMENTS"));
        graph.addEdge(new Edge("e2", "a", "b", "HAS"));

        String svg = renderer.render(graph);

        assertEquals(List.of("class", "interface", "implements", "has"), legend(svg));
        assertEquals(1, legendRows(svg), "one row");
        assertTrue(legendPart(svg).contains("fill=\"url(#grad-INTERFACE)\" stroke=\"#1d4ed8\""), "the swatch is drawn like the box");
    }

    @Test
    void aNarrowDiagramWrapsItsLegend() {
        Graph graph = new Graph();
        List<String> kinds = List.of("CLASS", "INTERFACE", "MODULE", "METHOD", "PACKAGE", "EXCEPTION", "STATE");
        kinds.forEach(kind -> graph.addNode(node(kind, kind, 0, graph.getNodes().size() * 150)));

        String svg = renderer.render(graph);

        assertEquals(kinds.stream().map(kind -> kind.toLowerCase(java.util.Locale.ROOT)).toList(), legend(svg));
        assertTrue(legendRows(svg) > 1);
        Matcher box = Pattern.compile("<rect x=\"([-0-9.]+)\" y=\"[-0-9.]+\" width=\"([0-9.]+)\"").matcher(legendPart(svg));
        Matcher canvas = Pattern.compile("viewBox=\"([-0-9]+) [-0-9]+ ([0-9]+)").matcher(svg);
        assertTrue(box.find() && canvas.find());
        double right = Double.parseDouble(box.group(1)) + Double.parseDouble(box.group(2));
        assertTrue(right <= Double.parseDouble(canvas.group(1)) + Double.parseDouble(canvas.group(2)), "inside the canvas");
    }

    @Test
    void theLegendExplainsTheStateMarks() {
        assertEquals(List.of("state", "initial state", "final state", "transition"), legend(renderer.render(machine())));
    }

    @Test
    void theMutedJdkModulesAreNamedApart() {
        Graph graph = new Graph();
        graph.addNode(node("com.acme", "MODULE", 0, 0));
        graph.addNode(node("java.sql", "MODULE", 0, 200));
        graph.addEdge(new Edge("r", "com.acme", "java.sql", "REQUIRES"));

        assertEquals(List.of("module", "java.* module", "requires"), legend(renderer.render(graph)));
    }

    @Test
    void boxesOfOneKindWithNothingBetweenThemNeedNoLegend() {
        Graph graph = new Graph();
        graph.addNode(node("a", "CLASS", 0, 0));
        graph.addNode(node("b", "CLASS", 400, 0));

        assertFalse(renderer.render(graph).contains("class=\"legend\""));
    }

    @Test
    void aSequenceDiagramWithExceptionsExplainsItsArrowsAndFrames() {
        String svg = renderer.render(sequence(true));

        assertEquals(List.of("call", "exception", "try/catch"), legend(svg));
        Matcher box = Pattern.compile("<rect x=\"[-0-9.]+\" y=\"([0-9.]+)\"").matcher(legendPart(svg));
        Matcher lifeline = Pattern.compile("y2=\"([0-9.]+)\" stroke=\"#9ca3af\"").matcher(svg);
        assertTrue(box.find() && lifeline.find());
        assertTrue(Double.parseDouble(box.group(1)) > Double.parseDouble(lifeline.group(1)), "below the lifelines");
    }

    @Test
    void aSequenceDiagramOfCallsOnlyHasNoLegend() {
        assertFalse(renderer.render(sequence(false)).contains("class=\"legend\""));
    }

    private static Graph sequence(boolean withException) {
        Graph graph = new Graph();
        graph.addNode(new Node("A.run", "METHOD", "run"));
        graph.addNode(new Node("B.load", "METHOD", "load"));
        Edge call = new Edge("c1", "A.run", "B.load", "CALLS");
        call.setLabel("1");
        graph.addEdge(call);
        if (withException) {
            graph.addNode(new Node("exception:IOException", "EXCEPTION", "IOException"));
            graph.addEdge(new Edge("x1", "B.load", "exception:IOException", "EXCEPTION_PROPAGATION"));
            Group frame = new Group("try1", "catch(IOException)");
            frame.addMember("B.load");
            graph.addGroup(frame);
        }
        return graph;
    }

    private static String legendPart(String svg) {
        int start = svg.indexOf("<g class=\"legend\">");
        assertTrue(start >= 0, "no legend");
        return svg.substring(start, svg.indexOf("</g>", start));
    }

    private static List<String> legend(String svg) {
        return Pattern.compile("<text[^>]*>([^<]*)</text>").matcher(legendPart(svg)).results().map(m -> m.group(1)).toList();
    }

    private static long legendRows(String svg) {
        return Pattern.compile("<text[^>]* y=\"([-0-9.]+)\"").matcher(legendPart(svg)).results().map(m -> m.group(1)).distinct().count();
    }

    // ------------------------------------------------------------------ dark

    /** A colour the stylesheet does not know would stay light on a dark page. */
    @Test
    void everyColourDrawnCanBeThemed() {
        String css = renderer.defaultCss();
        Set<String> unthemed = new TreeSet<>();
        for (Graph graph : List.of(everyKind(), machine(), sequence(true))) {
            String svg = renderer.render(graph);
            Matcher colour = Pattern.compile(" (fill|stroke|stop-color|flood-color)=\"(#[0-9a-f]{6})\"").matcher(svg);
            while (colour.find()) {
                String rule = "[" + colour.group(1) + "=\"" + colour.group(2) + "\"] { " + colour.group(1) + ": var(--karta-";
                if (!css.contains(rule)) {
                    unthemed.add(colour.group(1) + " " + colour.group(2));
                }
            }
        }
        assertEquals(Set.of(), unthemed);
    }

    private static Graph everyKind() {
        Graph graph = new Graph();
        for (String type : SvgRenderer.NODE_STROKE.keySet().stream().sorted().toList()) {
            graph.addNode(node(type, type, 0, graph.getNodes().size() * 150));
        }
        graph.addNode(node("java.sql", "MODULE", 300, 0));
        graph.findNode("CLASS").setProperties(Map.of("fields", "name: String"));
        for (String type : SvgRenderer.EDGE_COLOR.keySet().stream().sorted().toList()) {
            graph.addEdge(new Edge(type, "CLASS", "METHOD", type));
        }
        graph.addEdge(new Edge("other", "CLASS", "METHOD", "OTHER"));
        Group group = new Group("g", "g");
        group.addMember("CLASS");
        graph.addGroup(group);
        return graph;
    }

    @Test
    void theDarkColoursApplyInADarkPageAndToAFileOpenedOnItsOwn() {
        String css = renderer.defaultCss();

        assertTrue(css.contains(".dark svg, svg.dark { --karta-bg: #0f172a;"), css);
        assertTrue(css.contains("@media (prefers-color-scheme: dark) { svg:root { --karta-bg: #0f172a;"), css);
    }

    /** WCAG AA for text, 4.5:1, for what is written on each surface. */
    @ParameterizedTest
    @CsvSource({
        "text,       bg surface surface-alt",
        "text-soft,  surface surface-alt",
        "ink,        bg surface surface-alt",
        "text-muted, bg surface surface-alt",
        "line,       surface-alt",
        "interface,  bg interface-top interface-fill",
        "module,     bg module-top module-fill",
        "method,     bg method-top method-fill",
        "package,    bg package-top package-fill",
        "exception,  bg exception-top exception-fill",
        "state,      bg state-top state-fill",
        "frame-text, frame-tab"
    })
    void darkTextIsReadable(String text, String surfaces) {
        for (String surface : surfaces.split(" ")) {
            double ratio = contrast(dark(text), dark(surface));
            assertTrue(ratio >= 4.5, text + " on " + surface + ": " + ratio);
        }
    }

    private String dark(String name) {
        Matcher value = Pattern.compile("svg\\.dark \\{[^}]*--karta-" + name + ": (#[0-9a-f]{6});").matcher(renderer.defaultCss());
        assertTrue(value.find(), "no dark value for " + name);
        return value.group(1);
    }

    private static double contrast(String a, String b) {
        double[] lights = Arrays.stream(new String[] {a, b}).mapToDouble(DiagramDetailsTest::luminance).sorted().toArray();
        return (lights[1] + 0.05) / (lights[0] + 0.05);
    }

    private static double luminance(String hex) {
        double[] weights = {0.2126, 0.7152, 0.0722};
        double sum = 0;
        for (int i = 0; i < 3; i++) {
            double c = Integer.parseInt(hex.substring(1 + 2 * i, 3 + 2 * i), 16) / 255.0;
            sum += weights[i] * (c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4));
        }
        return sum;
    }

    private static Node node(String id, String type, double x, double y) {
        Node node = new Node(id, type, id);
        node.setX(x);
        node.setY(y);
        node.setWidth(180.0);
        node.setHeight(86.0);
        return node;
    }

    /** A package diagram says how often one package uses another; a module diagram has nothing to add. */
    @Test
    void aRequiresEdgeShowsItsOwnLabelWhenItHasOne() {
        Graph graph = new Graph();
        for (String name : new String[] {"a", "b", "c"}) {
            Node node = new Node(name, "PACKAGE", name);
            node.setX(200.0 * graph.getNodes().size());
            node.setY(0.0);
            graph.addNode(node);
        }
        Edge counted = new Edge("e1", "a", "b", "REQUIRES");
        counted.setLabel("2 uses");
        graph.addEdge(counted);
        graph.addEdge(new Edge("e2", "b", "c", "REQUIRES"));

        String svg = renderer.render(graph);

        assertEquals(List.of("2 uses", "requires"), java.util.regex.Pattern.compile("class=\"edge-label\"[^>]*>([^<]*)<")
                .matcher(svg).results().map(m -> m.group(1)).toList());
    }
}
