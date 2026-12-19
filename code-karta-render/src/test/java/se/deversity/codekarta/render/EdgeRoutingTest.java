package se.deversity.codekarta.render;

import org.junit.jupiter.api.Test;
import se.deversity.codekarta.core.model.Edge;
import se.deversity.codekarta.core.model.Graph;
import se.deversity.codekarta.core.model.Group;
import se.deversity.codekarta.core.model.Node;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Where the edges, labels and frames of class, module and state diagrams are drawn (issue #315).
 * Every assertion reads the SVG: paths are flattened to points and compared with the node boxes.
 */
class EdgeRoutingTest {

    private static final double W = 180;
    private static final double H = 86;

    private final SvgRenderer renderer = new SvgRenderer();

    // ------------------------------------------------------------------ paths

    /** The shape of PaymentWorkflow: AUTHORIZING -> DECLINED ran through AUTHORIZED. */
    @Test
    void anEdgeGoesAroundTheBoxesBetweenItsEnds() {
        Graph graph = new Graph();
        box(graph, "PENDING", 60, 60);
        box(graph, "AUTHORIZING", 60, 250);
        box(graph, "AUTHORIZED", 60, 440);
        box(graph, "CAPTURING", 60, 630);
        box(graph, "CAPTURED", 60, 820);
        box(graph, "DECLINED", 320, 820);
        edge(graph, "PENDING", "AUTHORIZING", "initiate");
        edge(graph, "AUTHORIZING", "AUTHORIZED", "authOk");
        edge(graph, "AUTHORIZING", "DECLINED", "authDenied");
        edge(graph, "AUTHORIZED", "CAPTURING", "capture");
        edge(graph, "CAPTURING", "DECLINED", "captureFailed");
        edge(graph, "CAPTURING", "CAPTURED", "captureOk");

        assertNoEdgeCrossesAnotherBox(graph);
    }

    /** One module over five packages, as in module-diagram.svg: the far ones were reached through the near ones. */
    @Test
    void edgesToAWideRowBelowReachEachBoxDirectly() {
        Graph graph = new Graph();
        box(graph, "shipping", 60, 60);
        for (int i = 0; i < 5; i++) {
            box(graph, "p" + i, 60 + i * 260, 250);
            edge(graph, "shipping", "p" + i, null);
        }

        assertNoEdgeCrossesAnotherBox(graph);
    }

    /** A cycle's closing edge points back up, past everything between. */
    @Test
    void anEdgeBackUpAColumnGoesAroundIt() {
        Graph graph = new Graph();
        for (int i = 0; i < 4; i++) {
            box(graph, "s" + i, 60, 60 + i * 190);
        }
        edge(graph, "s3", "s0", "reset");

        assertNoEdgeCrossesAnotherBox(graph);
    }

    @Test
    void anEdgeAlongARowGoesAroundTheBoxBetween() {
        Graph graph = new Graph();
        for (int i = 0; i < 3; i++) {
            box(graph, "s" + i, 60 + i * 260, 60);
        }
        edge(graph, "s0", "s2", "skip");
        edge(graph, "s2", "s0", "back");

        assertNoEdgeCrossesAnotherBox(graph);
    }

    /** A tall class next to the source reaches into the gap between the rows. */
    @Test
    void anEdgeClearsATallerNeighbourOfItsSource() {
        Graph graph = new Graph();
        box(graph, "small", 60, 60);
        box(graph, "tall", 320, 60).setHeight(500.0);
        box(graph, "target", 580, 680);
        edge(graph, "small", "target", null);

        assertNoEdgeCrossesAnotherBox(graph);
    }

    /** Boxes too close together for a way round still get their edge, rather than none. */
    @Test
    void anEdgeWithNoWayRoundIsStillDrawn() {
        Graph graph = new Graph();
        box(graph, "a", 60, 60);
        box(graph, "wall", 60, 150);
        box(graph, "b", 60, 240);
        edge(graph, "a", "b", null);

        List<double[]> path = paths(renderer.render(graph)).get(0);

        assertEquals(146.0, path.get(0)[1], "leaves the bottom of a");
        assertEquals(240.0, path.get(path.size() - 1)[1], "enters the top of b");
    }

    @Test
    void alignedNeighboursAreJoinedByAStraightLine() {
        Graph graph = new Graph();
        box(graph, "a", 60, 60);
        box(graph, "b", 60, 250);
        edge(graph, "a", "b", "run");

        for (double[] p : paths(renderer.render(graph)).get(0)) {
            assertEquals(150.0, p[0], 0.01, "a single edge down a column stays on its centre");
        }
    }

    /** Graph in class-diagram.svg: four HAS edges left one pixel, (410, 310). */
    @Test
    void edgesSharingASideOfABoxAttachAtDifferentPoints() {
        Graph graph = new Graph();
        box(graph, "top", 320, 60);
        for (int i = 0; i < 4; i++) {
            box(graph, "b" + i, 60 + i * 260, 250);
        }
        for (int i = 3; i >= 0; i--) { // declared right to left, attached left to right
            edge(graph, "top", "b" + i, null);
        }

        List<List<double[]>> paths = paths(renderer.render(graph));

        for (int i = 1; i < paths.size(); i++) {
            double left = paths.get(i).get(0)[0];
            double right = paths.get(i - 1).get(0)[0];
            assertTrue(right - left >= 10, "ports " + left + " and " + right + " should follow their targets' order");
        }
    }

    /**
     * Both sources stand in one column, so the order of their boxes said nothing and the edge that
     * came round from further up crossed the direct one just above DECLINED.
     */
    @Test
    void anEdgeFromFurtherUpAColumnEntersOutsideTheNearerOne() {
        for (double target : new double[] {320, 60}) {
            double column = target > 60 ? 60 : 320;
            Graph graph = new Graph();
            box(graph, "far", column, 60);
            box(graph, "between", column, 250);
            box(graph, "near", column, 440);
            box(graph, "target", target, 630);
            edge(graph, "far", "target", null);
            edge(graph, "near", "target", null);

            List<List<double[]>> paths = paths(renderer.render(graph));
            double far = paths.get(0).get(paths.get(0).size() - 1)[0];
            double near = paths.get(1).get(paths.get(1).size() - 1)[0];

            assertTrue(target > column ? far > near : far < near, "far enters at " + far + ", near at " + near);
        }
    }

    @Test
    void aSelfTransitionIsALoopBesideItsBox() {
        Graph graph = new Graph();
        box(graph, "RETRYING", 60, 60);
        edge(graph, "RETRYING", "RETRYING", "retry");

        List<double[]> loop = paths(renderer.render(graph)).get(0);

        assertEquals(240.0, loop.get(0)[0], "starts on the right side");
        assertEquals(240.0, loop.get(loop.size() - 1)[0], "and returns to it");
        assertTrue(loop.stream().allMatch(p -> p[0] >= 240.0), "without crossing the box");
        assertTrue(loop.stream().anyMatch(p -> p[0] > 260.0), "far enough out to see");
    }

    // ------------------------------------------------------------------ labels

    /** Graph.nodes and Graph.nodeIndex both lead to Node; their labels were 7px apart. */
    @Test
    void labelsOfParallelEdgesDoNotOverlap() {
        Graph graph = new Graph();
        box(graph, "Graph", 320, 60);
        box(graph, "Node", 580, 250);
        edge(graph, "Graph", "Node", "nodes");
        edge(graph, "Graph", "Node", "nodeIndex");
        edge(graph, "Graph", "Node", "nodesByName");

        assertLabelsAreClear(graph);
    }

    @Test
    void labelsStayOffTheBoxesTheyPass() {
        Graph graph = new Graph();
        for (int i = 0; i < 4; i++) {
            box(graph, "s" + i, 60, 60 + i * 190);
        }
        edge(graph, "s0", "s3", "aRatherLongTransitionName");
        edge(graph, "s3", "s0", "another");

        assertLabelsAreClear(graph);
    }

    // ------------------------------------------------------------------ frames and canvas

    /** The title's baseline was 1px above the first box, so its descenders ran into the border. */
    @Test
    void aFramesTitleHasItsOwnBandAboveTheFirstBox() {
        Graph graph = new Graph();
        box(graph, "A", 60, 60);
        group(graph, "com.example.shipping", "A");

        String svg = renderer.render(graph);
        double baseline = number(svg, "y=\"([-0-9.]+)\"[^>]*>com\\.example\\.shipping<");
        double frameTop = number(svg, "class=\"group-rect\" x=\"[-0-9.]+\" y=\"([-0-9.]+)\"");

        assertTrue(baseline <= 60 - 6, "baseline " + baseline + " leaves 3px for descenders and a gap");
        assertTrue(baseline - 11 >= frameTop, "and the 11px text starts inside the frame, which starts at " + frameTop);
    }

    /** One 180px column was drawn on a 960px canvas, its legend 480px away from it. */
    @Test
    void theCanvasFitsASingleColumn() {
        Graph graph = new Graph();
        box(graph, "a", 60, 60);
        box(graph, "b", 60, 250);
        edge(graph, "a", "b", "run");

        String svg = renderer.render(graph);
        double[] canvas = canvas(svg);

        assertTrue(canvas[2] <= 400, "width " + canvas[2]);
        assertTrue(number(svg, "<rect x=\"([-0-9.]+)\"[^>]*width=\"220\\.0\"") >= canvas[0], "the legend fits");
    }

    /** ELK puts a group's first box 12px from the origin, so the frame starts outside 0,0. */
    @Test
    void theCanvasContainsFramesAndEdgesOutsideTheBoxes() {
        Graph graph = new Graph();
        for (int i = 0; i < 4; i++) {
            box(graph, "s" + i, 12, 12 + i * 190);
        }
        edge(graph, "s0", "s3", "skip");
        edge(graph, "s3", "s0", "reset");
        group(graph, "pkg", "s0", "s1", "s2", "s3");

        String svg = renderer.render(graph);
        double[] canvas = canvas(svg);
        double frameX = number(svg, "class=\"group-rect\" x=\"([-0-9.]+)\"");
        double frameY = number(svg, "class=\"group-rect\" x=\"[-0-9.]+\" y=\"([-0-9.]+)\"");

        assertTrue(frameX > canvas[0] && frameY > canvas[1],
                "frame at " + frameX + "," + frameY + " on a canvas from " + canvas[0] + "," + canvas[1]);
        for (List<double[]> path : paths(svg)) {
            for (double[] p : path) {
                assertTrue(p[0] > canvas[0] && p[0] < canvas[0] + canvas[2], "x " + p[0] + " is off the canvas");
            }
        }
    }

    /** Without a frame around them, only the detours themselves reach past the canvas the boxes need. */
    @Test
    void theCanvasContainsDetoursAndTheirLabels() {
        Graph graph = new Graph();
        for (int i = 0; i < 3; i++) {
            box(graph, "s" + i, 60, 60 + i * 190);
        }
        for (int i = 0; i < 4; i++) {
            edge(graph, "s0", "s2", "aRatherLongTransitionName");
        }

        String svg = renderer.render(graph);
        double[] canvas = canvas(svg);
        Matcher m = Pattern.compile("class=\"edge-label\"[^>]*? x=\"([-0-9.]+)\"").matcher(svg);

        while (m.find()) {
            double x = Double.parseDouble(m.group(1));
            assertTrue(x - 62 > canvas[0] && x + 62 < canvas[0] + canvas[2], "a 125px label at " + x
                    + " on a canvas from " + canvas[0] + " to " + (canvas[0] + canvas[2]));
        }
    }

    // ------------------------------------------------------------------ helpers

    private static Node box(Graph graph, String id, double x, double y) {
        Node node = new Node(id, "STATE", id);
        node.setX(x);
        node.setY(y);
        node.setWidth(W);
        node.setHeight(H);
        graph.addNode(node);
        return node;
    }

    private static void edge(Graph graph, String from, String to, String label) {
        Edge edge = new Edge("e" + graph.getEdges().size(), from, to, "TRANSITION");
        edge.setLabel(label);
        graph.addEdge(edge);
    }

    private static void group(Graph graph, String label, String... members) {
        Group group = new Group("g", label);
        for (String member : members) {
            group.addMember(member);
        }
        graph.addGroup(group);
    }

    private void assertNoEdgeCrossesAnotherBox(Graph graph) {
        List<List<double[]>> paths = paths(renderer.render(graph));
        assertEquals(graph.getEdges().size(), paths.size(), "every edge is drawn");
        for (int i = 0; i < paths.size(); i++) {
            Edge edge = graph.getEdges().get(i);
            for (Node node : graph.getNodes()) {
                for (double[] p : paths.get(i)) {
                    // Its own boxes too: an edge may touch their border, not enter them.
                    assertFalse(inside(node, p[0], p[1]), edge.getSourceId() + " -> " + edge.getTargetId()
                            + " passes through " + node.getId() + " at " + p[0] + "," + p[1]);
                }
            }
        }
    }

    /** 10px text: 5px of width per character is less than any font in the stack needs. */
    private void assertLabelsAreClear(Graph graph) {
        List<double[]> boxes = new ArrayList<>();
        Matcher m = Pattern.compile("class=\"edge-label\"[^>]*? x=\"([-0-9.]+)\" y=\"([-0-9.]+)\"[^>]*>([^<]*)<")
                .matcher(renderer.render(graph));
        while (m.find()) {
            double half = m.group(3).length() * 5 / 2.0;
            double x = Double.parseDouble(m.group(1));
            double y = Double.parseDouble(m.group(2));
            boxes.add(new double[] {x - half, y - 8, x + half, y + 2});
        }
        assertEquals(graph.getEdges().size(), boxes.size());
        for (int i = 0; i < boxes.size(); i++) {
            double[] a = boxes.get(i);
            for (int j = i + 1; j < boxes.size(); j++) {
                double[] b = boxes.get(j);
                assertFalse(a[0] < b[2] && b[0] < a[2] && a[1] < b[3] && b[1] < a[3], "labels " + i + " and " + j + " overlap");
            }
            for (Node n : graph.getNodes()) {
                assertFalse(a[0] < n.getX() + W && n.getX() < a[2] && a[1] < n.getY() + H && n.getY() < a[3],
                        "label " + i + " lies on " + n.getId());
            }
        }
    }

    private static boolean inside(Node n, double x, double y) {
        return x > n.getX() + 0.1 && x < n.getX() + n.getWidth() - 0.1
                && y > n.getY() + 0.1 && y < n.getY() + n.getHeight() - 0.1;
    }

    private static double number(String svg, String regex) {
        Matcher m = Pattern.compile(regex).matcher(svg);
        assertTrue(m.find(), regex + " not found in " + svg);
        return Double.parseDouble(m.group(1));
    }

    /** The viewBox: {x, y, width, height}. */
    private static double[] canvas(String svg) {
        Matcher m = Pattern.compile("viewBox=\"(\\S+) (\\S+) (\\S+) (\\S+)\"").matcher(svg);
        assertTrue(m.find());
        return new double[] {Double.parseDouble(m.group(1)), Double.parseDouble(m.group(2)),
                Double.parseDouble(m.group(3)), Double.parseDouble(m.group(4))};
    }

    /** Every edge-line path in document order, flattened to points at most 1/60th of a segment apart. */
    private static List<List<double[]>> paths(String svg) {
        List<List<double[]>> paths = new ArrayList<>();
        Matcher m = Pattern.compile("class=\"edge-line\"[^>]*? d=\"([^\"]+)\"").matcher(svg);
        while (m.find()) {
            paths.add(flatten(m.group(1)));
        }
        return paths;
    }

    private static List<double[]> flatten(String d) {
        List<double[]> points = new ArrayList<>();
        Matcher m = Pattern.compile("([MLQC])([^MLQC]*)").matcher(d);
        while (m.find()) {
            String[] n = m.group(2).trim().split("[ ,]+");
            List<double[]> ctrl = new ArrayList<>();
            if (!points.isEmpty()) {
                ctrl.add(points.get(points.size() - 1));
            }
            for (int i = 0; i + 1 < n.length; i += 2) {
                ctrl.add(new double[] {Double.parseDouble(n[i]), Double.parseDouble(n[i + 1])});
            }
            if (points.isEmpty()) {
                points.add(ctrl.get(0));
                continue;
            }
            for (int step = 1; step <= 60; step++) {
                points.add(bezier(ctrl, step / 60.0));
            }
        }
        return points;
    }

    /** De Casteljau, for a line, a quadratic or a cubic alike. */
    private static double[] bezier(List<double[]> ctrl, double t) {
        List<double[]> level = ctrl;
        while (level.size() > 1) {
            List<double[]> next = new ArrayList<>();
            for (int i = 1; i < level.size(); i++) {
                double[] a = level.get(i - 1);
                double[] b = level.get(i);
                next.add(new double[] {a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t});
            }
            level = next;
        }
        return level.get(0);
    }
}
